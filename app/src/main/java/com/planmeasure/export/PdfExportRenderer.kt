package com.planmeasure.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.planmeasure.R
import com.planmeasure.plans.PlanCalculation
import com.planmeasure.plans.PlanCalculationKind
import com.planmeasure.plans.PlanDocument
import com.planmeasure.plans.PlanMeasurements
import com.planmeasure.plans.PlanPoint
import com.planmeasure.plans.PlanScale
import com.planmeasure.projects.ProjectObjectKind
import com.planmeasure.survey.SURVEY_PHOTOS_DIRECTORY
import com.planmeasure.survey.SurveyDocument
import com.planmeasure.survey.SurveyGeometry
import com.planmeasure.survey.SurveyPoint
import com.planmeasure.survey.surveyPhotoFile
import com.planmeasure.ui.components.areaLabelRes
import com.planmeasure.ui.components.labelRes
import com.planmeasure.units.Area
import com.planmeasure.units.Length
import com.planmeasure.units.LengthUnit
import java.io.File
import java.io.OutputStream
import java.math.BigDecimal
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Writes an [ExportDocument] as an A4 portrait PDF.
 *
 * The renderer uses the platform [PdfDocument]: no dependency is added, vector walls and text stay
 * sharp at any zoom, and photos are embedded as images. It draws directly with the Android canvas;
 * the format-independent composition lives in [ExportComposer] (ADR 0028).
 *
 * Every object starts on a new page. Folder headings and kind headings are drawn at the top of the
 * first page of their content, so a folder reads as a section without an extra divider page.
 */
class PdfExportRenderer(private val context: Context) : ExportRenderer {

    override val format: ExportFormat = ExportFormat.PDF

    override fun supports(scope: ExportScope): Boolean = true

    override fun render(document: ExportDocument, output: OutputStream) {
        val pdf = PdfDocument()
        try {
            PdfWriter(context, pdf, document).write()
            pdf.writeTo(output)
        } finally {
            pdf.close()
        }
    }
}

private data class Heading(
    val text: String,
    val level: Int,
    val group: Boolean = false,
)

private data class TableColumn(
    val title: String,
    val weight: Float,
    val align: Paint.Align = Paint.Align.LEFT,
)

private class PdfWriter(
    private val context: Context,
    private val pdf: PdfDocument,
    private val document: ExportDocument,
) {
    private val locale: Locale = context.resources.configuration.locales[0]
    private val pageWidth = 595f
    private val pageHeight = 842f
    private val margin = 40f
    private val contentLeft = margin
    private val contentRight = pageWidth - margin
    private val contentWidth = contentRight - contentLeft
    private val contentBottom = pageHeight - margin - 20f
    private val bodyTop = margin + 4f

    private var page: PdfDocument.Page? = null
    private var canvas: Canvas? = null
    private var pageNumber = 0
    private val headings = mutableListOf<Heading>()

    private val titlePaint = textPaint(19f, bold = true)
    private val continuationTitlePaint = textPaint(16f, bold = true)
    private val coverTitlePaint = textPaint(26f, bold = true)
    private val coverSubtitlePaint = textPaint(13f, color = GRAY)
    private val bodyPaint = textPaint(10f)
    private val smallPaint = textPaint(8.5f, color = GRAY)
    private val boldPaint = textPaint(10f, bold = true)
    private val groupHeadingPaint = textPaint(10.5f, bold = true, color = DARK_GRAY)
    private val dimensionPaint = textPaint(8f)
    private val markerTextPaint = textPaint(7.5f, bold = true)
    private val rulePaint = strokePaint(DARK_GRAY, 0.8f)
    private val lightRulePaint = strokePaint(LIGHT_GRAY, 0.6f)
    private val wallPaint = strokePaint(Color.BLACK, 1.4f, cap = Paint.Cap.ROUND)
    private val nodePaint = fillPaint(Color.BLACK)
    private val areaFillPaint = fillPaint(AREA_FILL)
    private val holeFillPaint = fillPaint(Color.WHITE)
    private val lengthHighlightPaint = strokePaint(LENGTH_HIGHLIGHT, 8f, cap = Paint.Cap.ROUND)
    private val headerFillPaint = fillPaint(TABLE_HEADER)
    private val labelBackgroundPaint = fillPaint(Color.WHITE)
    private val markerFillPaint = fillPaint(Color.WHITE)
    private val markerStrokePaint = strokePaint(Color.BLACK, 0.9f)
    private val photoPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val photoPlaceholderPaint = fillPaint(PLACEHOLDER)
    private val sketchHaloPaint = strokePaint(Color.WHITE, 4f, cap = Paint.Cap.ROUND)
    private val sketchPaint = strokePaint(Color.BLACK, 1.6f, cap = Paint.Cap.ROUND)

    fun write() {
        when (document.kind) {
            ExportDocumentKind.PROJECT, ExportDocumentKind.FOLDER -> {
                drawCover()
                document.sections.forEach { renderSection(it) }
            }

            ExportDocumentKind.OBJECT -> document.items.forEach { renderItem(it) }
        }
        finishPage()
    }

    private fun renderSection(section: ExportSection) {
        if (section.title.isNotBlank()) headings += Heading(section.title, section.depth)
        if (section.groups.isEmpty() && section.children.isEmpty()) {
            drawEmptySectionPage(
                if (section.title.isBlank() && document.kind == ExportDocumentKind.PROJECT) {
                    R.string.export_empty_project
                } else {
                    R.string.export_empty_folder
                },
            )
            return
        }
        section.groups.forEach { group ->
            if (group.items.isEmpty()) return@forEach
            headings += Heading(groupTitle(group.kind), section.depth + 1, group = true)
            group.items.forEach { renderItem(it) }
        }
        section.children.forEach { renderSection(it) }
    }

    private fun renderItem(item: ExportItem) {
        when (item) {
            is ExportItem.Measurements -> renderMeasurementList(item)
            is ExportItem.Plan -> renderPlan(item)
            is ExportItem.Survey -> renderSurvey(item)
        }
    }

    private fun drawEmptySectionPage(messageRes: Int) {
        startPage()
        val canvas = canvas()
        val top = drawHeadings(canvas, bodyTop)
        drawTextBlock(
            canvas,
            context.getString(messageRes),
            bodyPaint,
            contentLeft,
            top,
            contentWidth,
        )
        finishPage()
    }

    private fun renderMeasurementList(item: ExportItem.Measurements) {
        val list = item.document
        val columns = listOf(
            TableColumn(context.getString(R.string.export_number), 0.08f, Paint.Align.RIGHT),
            TableColumn(
                context.getString(R.string.export_value_unit, unitLabel(list.unit)),
                0.23f,
                Paint.Align.RIGHT,
            ),
            TableColumn(context.getString(R.string.export_comment), 0.69f),
        )
        val widths = columnWidths(columns)
        var top = beginObjectPage(item)
        top = drawTableHeader(canvas(), columns, widths, top, boldPaint)
        if (list.measurements.isEmpty()) {
            drawTextBlock(
                canvas(),
                context.getString(R.string.export_no_measurements),
                bodyPaint,
                contentLeft,
                top + 8f,
                contentWidth,
            )
            finishPage()
            return
        }
        list.measurements.forEachIndexed { index, measurement ->
            val cells = listOf(
                (index + 1).toString(),
                Length.format(measurement.valueMm, list.unit),
                measurement.comment,
            )
            val height = tableRowHeight(cells, widths, bodyPaint)
            if (top + height > contentBottom) {
                top = beginObjectPage(item, continuation = true)
                top = drawTableHeader(canvas(), columns, widths, top, boldPaint)
            }
            top = drawTableRow(canvas(), columns, widths, cells, top, bodyPaint)
        }
        finishPage()
    }

    private fun renderPlan(item: ExportItem.Plan) {
        val plan = item.document
        var top = beginObjectPage(item)
        top = drawTextBlock(
            canvas(),
            planScaleText(plan),
            smallPaint,
            contentLeft,
            top + 2f,
            contentWidth,
        ) + 4f

        val contentTop = top + 6f
        val availableHeight = (contentBottom - contentTop).coerceAtLeast(0f)
        val columns = calculationColumns()
        val widths = columnWidths(columns)
        val hasCalculations = plan.calculations.isNotEmpty()
        val headingHeight = if (hasCalculations) lineHeight(boldPaint) + 6f else 0f
        val headerHeight = if (hasCalculations) {
            tableHeaderHeight(columns, widths, boldPaint)
        } else {
            0f
        }
        val rowHeights = if (hasCalculations) {
            plan.calculations.indices.map { index ->
                tableRowHeight(calculationCells(plan, index), widths, bodyPaint)
            }
        } else {
            emptyList()
        }

        // The drawing is never squeezed below its minimum: the table gets the rest of the sheet,
        // and rows that still do not fit continue on the next page.
        val layout = PlanPageLayoutCalculator.calculate(
            availableHeight = availableHeight,
            headingHeight = headingHeight,
            headerHeight = headerHeight,
            rowHeights = rowHeights,
            minDrawingHeight = max(
                MIN_PLAN_DRAWING_HEIGHT,
                availableHeight * MIN_PLAN_DRAWING_SHARE,
            ),
            gap = PLAN_SECTION_GAP,
        )
        val visibleCalculations = layout.visibleRows
        val drawingRect = RectF(
            contentLeft,
            contentTop,
            contentRight,
            contentTop + layout.drawingHeight,
        )

        val canvas = canvas()
        val drawn = drawPlanDrawing(canvas, plan, drawingRect)
        if (!drawn) {
            drawTextBlock(
                canvas,
                context.getString(R.string.export_plan_empty),
                bodyPaint,
                drawingRect.left,
                drawingRect.centerY() - 8f,
                drawingRect.width(),
                Paint.Align.CENTER,
            )
        }

        if (visibleCalculations > 0) {
            var y = drawingRect.bottom + PLAN_SECTION_GAP
            y = drawTextBlock(
                canvas,
                context.getString(R.string.export_calculations),
                boldPaint,
                contentLeft,
                y,
                contentWidth,
            ) + 4f
            y = drawTableHeader(canvas, columns, widths, y, boldPaint)
            repeat(visibleCalculations) { index ->
                y = drawTableRow(
                    canvas,
                    columns,
                    widths,
                    calculationCells(plan, index),
                    y,
                    bodyPaint,
                )
            }
        }
        finishPage()
        if (visibleCalculations < plan.calculations.size) {
            renderCalculationsContinuation(item, visibleCalculations)
        }
    }

    private fun renderCalculationsContinuation(item: ExportItem.Plan, startIndex: Int) {
        val plan = item.document
        if (startIndex >= plan.calculations.size) return
        val columns = calculationColumns()
        val widths = columnWidths(columns)
        val subtitle = context.getString(R.string.export_calculations)
        var top = beginObjectPage(item, continuation = true, subtitle = subtitle)
        top = drawTableHeader(canvas(), columns, widths, top, boldPaint)
        for (index in startIndex until plan.calculations.size) {
            val cells = calculationCells(plan, index)
            val height = tableRowHeight(cells, widths, bodyPaint)
            if (top + height > contentBottom) {
                top = beginObjectPage(item, continuation = true, subtitle = subtitle)
                top = drawTableHeader(canvas(), columns, widths, top, boldPaint)
            }
            top = drawTableRow(canvas(), columns, widths, cells, top, bodyPaint)
        }
        finishPage()
    }

    private fun calculationColumns(): List<TableColumn> = listOf(
        TableColumn(context.getString(R.string.export_number), 0.06f, Paint.Align.RIGHT),
        TableColumn(context.getString(R.string.export_name), 0.26f),
        TableColumn(context.getString(R.string.export_kind), 0.13f),
        TableColumn(context.getString(R.string.export_result), 0.26f),
        TableColumn(context.getString(R.string.export_comment), 0.29f),
    )

    private fun calculationCells(plan: PlanDocument, index: Int): List<String> {
        val calculation = plan.calculations[index]
        return listOf(
            (index + 1).toString(),
            calculation.name,
            calculationKindLabel(calculation.kind),
            calculationResult(plan, calculation),
            calculation.comment,
        )
    }

    private fun renderSurvey(item: ExportItem.Survey) {
        val survey = item.document
        val top = beginObjectPage(item)
        drawSurveyPhoto(
            canvas(),
            survey,
            RectF(contentLeft, top + 8f, contentRight, contentBottom),
        )
        finishPage()
        if (survey.segments.any { it.dimension != null }) {
            renderSurveyLabels(item)
        }
    }

    private fun renderSurveyLabels(item: ExportItem.Survey) {
        val survey = item.document
        val columns = listOf(
            TableColumn(context.getString(R.string.export_number), 0.08f, Paint.Align.RIGHT),
            TableColumn(
                context.getString(R.string.export_value_unit, unitLabel(survey.unit)),
                0.23f,
                Paint.Align.RIGHT,
            ),
            TableColumn(context.getString(R.string.export_comment), 0.69f),
        )
        val widths = columnWidths(columns)
        val dimensions = survey.segments.mapNotNull { segment ->
            segment.dimension?.let { segment to it }
        }
        val subtitle = context.getString(R.string.export_survey_labels)
        var top = beginObjectPage(item, subtitle = subtitle)
        top = drawTableHeader(canvas(), columns, widths, top, boldPaint)
        dimensions.forEachIndexed { index, (_, dimension) ->
            val cells = listOf(
                (index + 1).toString(),
                Length.format(dimension.valueMm, survey.unit),
                dimension.comment,
            )
            val height = tableRowHeight(cells, widths, bodyPaint)
            if (top + height > contentBottom) {
                top = beginObjectPage(item, continuation = true, subtitle = subtitle)
                top = drawTableHeader(canvas(), columns, widths, top, boldPaint)
            }
            top = drawTableRow(canvas(), columns, widths, cells, top, bodyPaint)
        }
        finishPage()
    }

    private fun beginObjectPage(
        item: ExportItem,
        continuation: Boolean = false,
        subtitle: String? = null,
    ): Float {
        startPage()
        val canvas = canvas()
        val top = drawHeadings(canvas, bodyTop)
        return drawObjectHeader(canvas, item, top, continuation, subtitle)
    }

    private fun drawObjectHeader(
        canvas: Canvas,
        item: ExportItem,
        top: Float,
        continuation: Boolean,
        subtitle: String?,
    ): Float {
        val titleText = if (continuation) {
            context.getString(R.string.export_continued_title, item.name)
        } else {
            item.name
        }
        val kindText = context.getString(kindLabel(item.kind))
        val kindBaseline = top - smallPaint.fontMetrics.ascent
        canvas.drawText(
            kindText,
            contentRight - smallPaint.measureText(kindText),
            kindBaseline,
            smallPaint,
        )
        var y = drawTextBlock(
            canvas,
            titleText,
            if (continuation) continuationTitlePaint else titlePaint,
            contentLeft,
            top,
            contentWidth - 90f,
        )
        y = drawTextBlock(
            canvas,
            itemMeta(item),
            smallPaint,
            contentLeft,
            y + 2f,
            contentWidth,
        )
        if (subtitle != null) {
            y = drawTextBlock(canvas, subtitle, boldPaint, contentLeft, y + 2f, contentWidth)
        }
        canvas.drawLine(contentLeft, y + 5f, contentRight, y + 5f, rulePaint)
        return y + 13f
    }

    private fun drawHeadings(canvas: Canvas, top: Float): Float {
        if (headings.isEmpty()) return top
        var y = top
        headings.forEach { heading ->
            val paint = if (heading.group) {
                groupHeadingPaint
            } else if (heading.level == 0) {
                textPaint(14f, bold = true)
            } else {
                textPaint(12f, bold = true)
            }
            val indent = if (heading.group) {
                (heading.level).coerceAtLeast(0) * 10f
            } else {
                heading.level * 12f
            }
            y = drawTextBlock(
                canvas,
                heading.text,
                paint,
                contentLeft + indent,
                y,
                contentWidth - indent,
            )
            if (!heading.group) {
                canvas.drawLine(contentLeft, y + 2f, contentRight, y + 2f, rulePaint)
                y += 8f
            } else {
                y += 2f
            }
        }
        headings.clear()
        return y + 4f
    }

    private fun drawCover() {
        startPage()
        val canvas = canvas()
        canvas.drawText(
            context.getString(R.string.app_name),
            contentLeft,
            margin + 12f,
            smallPaint,
        )
        val kindText = context.getString(
            if (document.kind == ExportDocumentKind.PROJECT) {
                R.string.export_cover_project
            } else {
                R.string.export_cover_folder
            },
        )
        canvas.drawText(
            kindText,
            contentRight - smallPaint.measureText(kindText),
            margin + 12f,
            smallPaint,
        )

        var y = 140f
        y = drawTextBlock(canvas, document.title, coverTitlePaint, contentLeft, y, contentWidth)
        y += 10f
        val subtitle = when (document.kind) {
            ExportDocumentKind.FOLDER ->
                (listOfNotNull(document.projectName) + document.folderPath.dropLast(1))
                    .joinToString(" / ")

            else -> ""
        }
        if (subtitle.isNotBlank()) {
            y = drawTextBlock(
                canvas,
                subtitle,
                coverSubtitlePaint,
                contentLeft,
                y,
                contentWidth,
            )
            y += 6f
        }
        y = drawTextBlock(
            canvas,
            context.getString(
                R.string.export_generated_at,
                formatDate(document.generatedAt),
            ),
            smallPaint,
            contentLeft,
            y + 8f,
            contentWidth,
        )
        y += 20f
        canvas.drawLine(contentLeft, y, contentRight, y, rulePaint)
        y += 18f
        y = drawTextBlock(
            canvas,
            context.getString(R.string.export_composition),
            boldPaint,
            contentLeft,
            y,
            contentWidth,
        )
        val counts = countByKind(document.sections)
        y += 4f
        listOf(
            ProjectObjectKind.MEASUREMENT_LIST to R.string.section_measurements,
            ProjectObjectKind.PLAN to R.string.section_plans,
            ProjectObjectKind.SURVEY to R.string.section_capture,
        ).forEach { (kind, titleRes) ->
            y = drawTextBlock(
                canvas,
                "${context.getString(titleRes)}: ${counts[kind] ?: 0}",
                bodyPaint,
                contentLeft,
                y,
                contentWidth,
            )
        }
        if (document.skippedObjects > 0) {
            y += 12f
            drawTextBlock(
                canvas,
                context.resources.getQuantityString(
                    R.plurals.export_skipped_objects,
                    document.skippedObjects,
                    document.skippedObjects,
                ),
                smallPaint,
                contentLeft,
                y,
                contentWidth,
            )
        }
        finishPage()
    }

    private fun drawPlanDrawing(canvas: Canvas, plan: PlanDocument, rect: RectF): Boolean {
        if (plan.nodes.isEmpty() || rect.width() <= 0f || rect.height() <= 0f) return false
        val minX = plan.nodes.minOf { it.x }
        val maxX = plan.nodes.maxOf { it.x }
        val minY = plan.nodes.minOf { it.y }
        val maxY = plan.nodes.maxOf { it.y }
        val width = max(maxX - minX, 1e-6)
        val height = max(maxY - minY, 1e-6)
        val scale = min(rect.width() / width.toFloat(), rect.height() / height.toFloat()) * 0.92f
        val left = rect.left + (rect.width() - width.toFloat() * scale) / 2f
        val top = rect.top + (rect.height() - height.toFloat() * scale) / 2f
        val toPage: (PlanPoint) -> PointF = { point ->
            PointF(
                left + (point.x - minX).toFloat() * scale,
                top + (point.y - minY).toFloat() * scale,
            )
        }

        drawPlanAreaFills(canvas, plan, toPage)
        drawPlanLengthHighlights(canvas, plan, toPage)
        drawPlanWalls(canvas, plan, toPage)
        val placedLabels = mutableListOf<RectF>()
        drawPlanDimensions(canvas, plan, toPage, placedLabels)
        drawCalculationMarkers(canvas, plan, toPage)
        return true
    }

    private fun drawPlanAreaFills(
        canvas: Canvas,
        plan: PlanDocument,
        toPage: (PlanPoint) -> PointF,
    ) {
        plan.calculations.forEach calculationLoop@ { calculation ->
            if (calculation.kind != PlanCalculationKind.AREA) return@calculationLoop
            val points = calculationPoints(plan, calculation) ?: return@calculationLoop
            drawPolygon(canvas, points, toPage, areaFillPaint)
        }
        plan.calculations.forEach calculationLoop@ { calculation ->
            if (calculation.kind != PlanCalculationKind.AREA || !calculation.subtractHoles) {
                return@calculationLoop
            }
            val result = PlanMeasurements.evaluate(plan, calculation)
            result.contour?.holes.orEmpty().forEach holeLoop@ { hole ->
                val points = PlanMeasurements.loopPoints(plan, hole.edgeIds) ?: return@holeLoop
                drawPolygon(canvas, points, toPage, holeFillPaint)
            }
        }
    }

    private fun drawPlanLengthHighlights(
        canvas: Canvas,
        plan: PlanDocument,
        toPage: (PlanPoint) -> PointF,
    ) {
        val nodes = plan.nodes.associateBy { it.id }
        plan.calculations.forEach calculationLoop@ { calculation ->
            if (calculation.kind != PlanCalculationKind.LENGTH) return@calculationLoop
            val edgeIds = selectedEdgeIds(plan, calculation)
            plan.edges.filter { it.id in edgeIds }.forEach edgeLoop@ { edge ->
                val start = nodes[edge.startNodeId] ?: return@edgeLoop
                val end = nodes[edge.endNodeId] ?: return@edgeLoop
                val a = toPage(PlanPoint(start.x, start.y))
                val b = toPage(PlanPoint(end.x, end.y))
                canvas.drawLine(a.x, a.y, b.x, b.y, lengthHighlightPaint)
            }
        }
    }

    private fun drawPlanWalls(
        canvas: Canvas,
        plan: PlanDocument,
        toPage: (PlanPoint) -> PointF,
    ) {
        val nodes = plan.nodes.associateBy { it.id }
        plan.edges.distinctBy { it.id }.forEach { edge ->
            val start = nodes[edge.startNodeId] ?: return@forEach
            val end = nodes[edge.endNodeId] ?: return@forEach
            val a = toPage(PlanPoint(start.x, start.y))
            val b = toPage(PlanPoint(end.x, end.y))
            canvas.drawLine(a.x, a.y, b.x, b.y, wallPaint)
        }
        plan.nodes.forEach { node ->
            val point = toPage(PlanPoint(node.x, node.y))
            canvas.drawCircle(point.x, point.y, 1.7f, nodePaint)
        }
    }

    private fun drawPlanDimensions(
        canvas: Canvas,
        plan: PlanDocument,
        toPage: (PlanPoint) -> PointF,
        placed: MutableList<RectF>,
    ) {
        val nodes = plan.nodes.associateBy { it.id }
        val mismatched = PlanScale.mismatchedEdgeIds(plan)
        plan.edges.distinctBy { it.id }.forEach { edge ->
            val dimension = edge.dimension ?: return@forEach
            val start = nodes[edge.startNodeId] ?: return@forEach
            val end = nodes[edge.endNodeId] ?: return@forEach
            val text = buildString {
                if (edge.id in mismatched) append("≈ ")
                append(Length.format(dimension.valueMm, plan.unit))
                append(' ')
                append(unitLabel(plan.unit))
            }
            placeLabel(
                canvas,
                text,
                toPage(PlanPoint(start.x, start.y)),
                toPage(PlanPoint(end.x, end.y)),
                dimensionPaint,
                placed,
            )
        }
    }

    private fun drawCalculationMarkers(
        canvas: Canvas,
        plan: PlanDocument,
        toPage: (PlanPoint) -> PointF,
    ) {
        plan.calculations.forEachIndexed { index, calculation ->
            val anchor = calculationAnchor(plan, calculation) ?: return@forEachIndexed
            val point = toPage(anchor)
            canvas.drawCircle(point.x, point.y, 8f, markerFillPaint)
            canvas.drawCircle(point.x, point.y, 8f, markerStrokePaint)
            val text = (index + 1).toString()
            val width = markerTextPaint.measureText(text)
            val metrics = markerTextPaint.fontMetrics
            canvas.drawText(
                text,
                point.x - width / 2f,
                point.y - (metrics.ascent + metrics.descent) / 2f,
                markerTextPaint,
            )
        }
    }

    private fun drawPolygon(
        canvas: Canvas,
        points: List<PlanPoint>,
        toPage: (PlanPoint) -> PointF,
        paint: Paint,
    ) {
        if (points.size < 3) return
        val path = Path()
        val first = toPage(points.first())
        path.moveTo(first.x, first.y)
        points.drop(1).forEach { point ->
            val pagePoint = toPage(point)
            path.lineTo(pagePoint.x, pagePoint.y)
        }
        path.close()
        canvas.drawPath(path, paint)
    }

    private fun drawSurveyPhoto(canvas: Canvas, survey: SurveyDocument, rect: RectF) {
        val bitmap = loadPhoto(survey.id)
        if (bitmap != null) {
            canvas.drawBitmap(bitmap, null, rect, photoPaint)
        } else {
            canvas.drawRect(rect, photoPlaceholderPaint)
            drawTextBlock(
                canvas,
                context.getString(R.string.export_no_photo),
                bodyPaint,
                rect.left,
                rect.centerY() - 8f,
                rect.width(),
                Paint.Align.CENTER,
            )
        }

        val sheet = SurveyGeometry.sheetFor(survey.photo)
        val scale = min(rect.width() / sheet.width.toFloat(), rect.height() / sheet.height.toFloat())
        val left = rect.left + (rect.width() - sheet.width.toFloat() * scale) / 2f
        val top = rect.top + (rect.height() - sheet.height.toFloat() * scale) / 2f
        val toPage: (SurveyPoint) -> PointF = { point ->
            PointF(left + point.x.toFloat() * scale, top + point.y.toFloat() * scale)
        }
        val placed = mutableListOf<RectF>()
        survey.segments.forEach { segment ->
            val start = toPage(segment.start)
            val end = toPage(segment.end)
            canvas.drawLine(start.x, start.y, end.x, end.y, sketchHaloPaint)
            canvas.drawLine(start.x, start.y, end.x, end.y, sketchPaint)
            segment.dimension?.let { dimension ->
                placeLabel(
                    canvas,
                    "${Length.format(dimension.valueMm, survey.unit)} ${unitLabel(survey.unit)}",
                    start,
                    end,
                    dimensionPaint,
                    placed,
                )
            }
        }
    }

    private fun placeLabel(
        canvas: Canvas,
        text: String,
        start: PointF,
        end: PointF,
        paint: Paint,
        placed: MutableList<RectF>,
    ) {
        val dx = end.x - start.x
        val dy = end.y - start.y
        val length = hypot(dx, dy)
        if (length < 0.01f) return
        var nx = -dy / length
        var ny = dx / length
        if (ny > 0f) {
            nx = -nx
            ny = -ny
        }
        val textWidth = paint.measureText(text)
        val metrics = paint.fontMetrics
        val height = metrics.descent - metrics.ascent
        val width = textWidth + 4f
        val midX = (start.x + end.x) / 2f
        val midY = (start.y + end.y) / 2f
        var chosen: RectF? = null
        listOf(10f, 18f, 26f, 34f).forEach { offset ->
            val cx = midX + nx * offset
            val cy = midY + ny * offset
            val rect = RectF(cx - width / 2f, cy - height / 2f, cx + width / 2f, cy + height / 2f)
            if (chosen == null && placed.none { RectF.intersects(it, rect) }) {
                chosen = rect
            }
        }
        val rect = chosen ?: RectF(
            midX + nx * 10f - width / 2f,
            midY + ny * 10f - height / 2f,
            midX + nx * 10f + width / 2f,
            midY + ny * 10f + height / 2f,
        )
        placed += rect
        canvas.drawRect(rect, labelBackgroundPaint)
        canvas.drawText(
            text,
            rect.left + 2f,
            rect.centerY() - (metrics.ascent + metrics.descent) / 2f,
            paint,
        )
    }

    private fun drawTableHeader(
        canvas: Canvas,
        columns: List<TableColumn>,
        widths: FloatArray,
        top: Float,
        paint: Paint,
    ): Float {
        val lines = columns.mapIndexed { index, column ->
            wrapText(column.title, paint, widths[index] - 8f)
        }
        val height = tableHeaderHeight(columns, widths, paint)
        canvas.drawRect(contentLeft, top, contentRight, top + height, headerFillPaint)
        val metrics = paint.fontMetrics
        columns.indices.forEach { index ->
            var y = top + 4f
            lines[index].forEach { line ->
                val left = columnLeft(widths, index)
                val x = alignedX(line, left, widths[index] - 8f, columns[index].align, paint)
                canvas.drawText(line, x, y - metrics.ascent, paint)
                y += lineHeight(paint)
            }
        }
        canvas.drawLine(contentLeft, top + height, contentRight, top + height, lightRulePaint)
        return top + height
    }

    private fun tableHeaderHeight(
        columns: List<TableColumn>,
        widths: FloatArray,
        paint: Paint,
    ): Float {
        val maxLines = max(
            1,
            columns.indices.maxOfOrNull { index ->
                wrapText(columns[index].title, paint, widths[index] - 8f).size
            } ?: 1,
        )
        return maxLines * lineHeight(paint) + 8f
    }

    private fun drawTableRow(
        canvas: Canvas,
        columns: List<TableColumn>,
        widths: FloatArray,
        cells: List<String>,
        top: Float,
        paint: Paint,
    ): Float {
        val height = tableRowHeight(cells, widths, paint)
        val metrics = paint.fontMetrics
        columns.indices.forEach { index ->
            val lines = wrapText(cells.getOrElse(index) { "" }, paint, widths[index] - 8f)
            var y = top + 3f
            lines.forEach { line ->
                val left = columnLeft(widths, index)
                val x = alignedX(line, left, widths[index] - 8f, columns[index].align, paint)
                canvas.drawText(line, x, y - metrics.ascent, paint)
                y += lineHeight(paint)
            }
        }
        canvas.drawLine(contentLeft, top + height, contentRight, top + height, lightRulePaint)
        return top + height
    }

    private fun tableRowHeight(
        cells: List<String>,
        widths: FloatArray,
        paint: Paint,
    ): Float {
        val maxLines = cells.indices.maxOfOrNull { index ->
            wrapText(cells[index], paint, widths[index] - 8f).size
        } ?: 0
        return max(18f, maxLines * lineHeight(paint) + 6f)
    }

    private fun columnWidths(columns: List<TableColumn>): FloatArray {
        val total = columns.sumOf { it.weight.toDouble() }.toFloat()
        return FloatArray(columns.size) { contentWidth * columns[it].weight / total }
    }

    private fun columnLeft(widths: FloatArray, index: Int): Float {
        var left = contentLeft
        for (i in 0 until index) left += widths[i]
        return left
    }

    private fun alignedX(
        text: String,
        left: Float,
        width: Float,
        align: Paint.Align,
        paint: Paint,
    ): Float = when (align) {
        Paint.Align.CENTER -> left + (width - paint.measureText(text)) / 2f
        Paint.Align.RIGHT -> left + width - paint.measureText(text) - 4f
        else -> left + 4f
    }

    private fun drawTextBlock(
        canvas: Canvas,
        text: String,
        paint: Paint,
        left: Float,
        top: Float,
        width: Float,
        align: Paint.Align = Paint.Align.LEFT,
    ): Float {
        if (text.isEmpty()) return top
        val lines = wrapText(text, paint, width)
        val metrics = paint.fontMetrics
        var y = top
        lines.forEach { line ->
            val x = when (align) {
                Paint.Align.CENTER -> left + (width - paint.measureText(line)) / 2f
                Paint.Align.RIGHT -> left + width - paint.measureText(line)
                else -> left
            }
            canvas.drawText(line, x, y - metrics.ascent, paint)
            y += lineHeight(paint)
        }
        return y
    }

    private fun wrapText(text: String, paint: Paint, maxWidth: Float): List<String> {
        if (text.isBlank()) return emptyList()
        val width = max(maxWidth, 1f)
        val lines = mutableListOf<String>()
        text.split('\n').forEach { paragraph ->
            if (paragraph.isBlank()) {
                lines += ""
                return@forEach
            }
            var line = StringBuilder()
            paragraph.split(' ').filter { it.isNotEmpty() }.forEach { word ->
                val candidate = if (line.isEmpty()) word else "$line $word"
                if (paint.measureText(candidate) <= width) {
                    line = StringBuilder(candidate)
                } else {
                    if (line.isNotEmpty()) lines += line.toString()
                    var rest = word
                    while (paint.measureText(rest) > width && rest.length > 1) {
                        var cut = rest.length
                        while (cut > 1 && paint.measureText(rest.substring(0, cut)) > width) {
                            cut--
                        }
                        lines += rest.substring(0, cut)
                        rest = rest.substring(cut)
                    }
                    line = StringBuilder(rest)
                }
            }
            if (line.isNotEmpty()) lines += line.toString()
        }
        return lines
    }

    private fun lineHeight(paint: Paint): Float {
        val metrics = paint.fontMetrics
        return metrics.descent - metrics.ascent + 1f
    }

    private fun itemMeta(item: ExportItem): String {
        val unit = when (item) {
            is ExportItem.Measurements -> item.document.unit
            is ExportItem.Plan -> item.document.unit
            is ExportItem.Survey -> item.document.unit
        }
        val updatedAt = when (item) {
            is ExportItem.Measurements -> item.document.updatedAt
            is ExportItem.Plan -> item.document.updatedAt
            is ExportItem.Survey -> item.document.updatedAt
        }
        return context.getString(
            R.string.export_meta,
            unitLabel(unit),
            formatDate(updatedAt),
        )
    }

    private fun planScaleText(plan: PlanDocument): String {
        val scale = plan.mmPerUnit
        return if (scale == null || scale <= 0.0) {
            context.getString(R.string.export_plan_unscaled)
        } else {
            context.getString(
                R.string.export_plan_scale,
                BigDecimal.valueOf(scale).stripTrailingZeros().toPlainString(),
            )
        }
    }

    private fun calculationResult(plan: PlanDocument, calculation: PlanCalculation): String {
        val result = PlanMeasurements.evaluate(plan, calculation)
        val prefix = if (result.mismatched) "≈ " else ""
        return when (calculation.kind) {
            PlanCalculationKind.AREA -> {
                val contour = result.contour
                if (!result.valid || contour == null) {
                    context.getString(R.string.export_unavailable)
                } else {
                    prefix + context.getString(
                        R.string.plan_calculation_area_meta,
                        areaText(contour.netAreaSquareMillimeters, plan.unit),
                        lengthText(contour.perimeterMillimeters, plan.unit),
                    )
                }
            }

            PlanCalculationKind.LENGTH -> {
                val length = result.length
                if (!result.valid || length == null) {
                    context.getString(R.string.export_unavailable)
                } else {
                    prefix + lengthText(length.lengthMillimeters, plan.unit)
                }
            }
        }
    }

    private fun calculationPoints(plan: PlanDocument, calculation: PlanCalculation): List<PlanPoint>? =
        if (calculation.edgeIds.isNotEmpty()) {
            PlanMeasurements.loopPoints(plan, calculation.edgeIds)
        } else {
            calculation.contourId?.let { PlanMeasurements.contourPoints(plan, it) }
        }

    private fun selectedEdgeIds(plan: PlanDocument, calculation: PlanCalculation): Set<String> =
        if (calculation.edgeIds.isNotEmpty()) {
            calculation.edgeIds.toSet()
        } else {
            calculation.contourId
                ?.let { id -> plan.contours.firstOrNull { it.id == id }?.edges?.map { it.id }?.toSet() }
                .orEmpty()
        }

    private fun calculationAnchor(plan: PlanDocument, calculation: PlanCalculation): PlanPoint? {
        val points = calculationPoints(plan, calculation)
        if (!points.isNullOrEmpty()) {
            return PlanPoint(
                points.sumOf { it.x } / points.size,
                points.sumOf { it.y } / points.size,
            )
        }
        val nodes = plan.nodes.associateBy { it.id }
        val edgeIds = selectedEdgeIds(plan, calculation)
        val midpoints = plan.edges
            .filter { it.id in edgeIds }
            .mapNotNull { edge ->
                val start = nodes[edge.startNodeId] ?: return@mapNotNull null
                val end = nodes[edge.endNodeId] ?: return@mapNotNull null
                PlanPoint((start.x + end.x) / 2.0, (start.y + end.y) / 2.0)
            }
        if (midpoints.isEmpty()) return null
        return PlanPoint(
            midpoints.sumOf { it.x } / midpoints.size,
            midpoints.sumOf { it.y } / midpoints.size,
        )
    }

    private fun countByKind(sections: List<ExportSection>): Map<ProjectObjectKind, Int> {
        val counts = mutableMapOf<ProjectObjectKind, Int>()
        fun walk(section: ExportSection) {
            section.groups.forEach { group ->
                counts[group.kind] = (counts[group.kind] ?: 0) + group.items.size
            }
            section.children.forEach(::walk)
        }
        sections.forEach(::walk)
        return counts
    }

    private fun groupTitle(kind: ProjectObjectKind): String = context.getString(
        when (kind) {
            ProjectObjectKind.MEASUREMENT_LIST -> R.string.section_measurements
            ProjectObjectKind.PLAN -> R.string.section_plans
            ProjectObjectKind.SURVEY -> R.string.section_capture
        },
    )

    private fun kindLabel(kind: ProjectObjectKind): Int = when (kind) {
        ProjectObjectKind.MEASUREMENT_LIST -> R.string.export_kind_measurements
        ProjectObjectKind.PLAN -> R.string.export_kind_plan
        ProjectObjectKind.SURVEY -> R.string.export_kind_survey
    }

    private fun calculationKindLabel(kind: PlanCalculationKind): String = context.getString(
        when (kind) {
            PlanCalculationKind.AREA -> R.string.plan_calculation_area
            PlanCalculationKind.LENGTH -> R.string.plan_calculation_length
        },
    )

    private fun unitLabel(unit: LengthUnit): String = context.getString(unit.labelRes())

    private fun lengthText(millimeters: Double, unit: LengthUnit): String {
        if (!millimeters.isFinite()) return context.getString(R.string.export_unavailable)
        val value = Length.format(Length.canonical(BigDecimal.valueOf(millimeters)), unit)
        return "$value ${unitLabel(unit)}"
    }

    private fun areaText(squareMillimeters: Double, unit: LengthUnit): String {
        if (!squareMillimeters.isFinite()) return context.getString(R.string.export_unavailable)
        val value = Area.format(squareMillimeters, unit)
        return "$value ${context.getString(unit.areaLabelRes())}"
    }

    private fun formatDate(epochMs: Long): String =
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale)
            .format(Date(epochMs))

    private fun footerLabel(): String = when (document.kind) {
        ExportDocumentKind.PROJECT -> document.title
        ExportDocumentKind.FOLDER ->
            (listOfNotNull(document.projectName) + document.folderPath).joinToString(" / ")

        ExportDocumentKind.OBJECT ->
            (listOfNotNull(document.projectName) + document.folderPath + document.title)
                .joinToString(" / ")
    }

    private fun loadPhoto(surveyId: String): Bitmap? {
        val file = surveyPhotoFile(File(context.filesDir, SURVEY_PHOTOS_DIRECTORY), surveyId)
        if (!file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > MAX_PHOTO_SIDE * 2) {
            sample *= 2
        }
        return BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample },
        )
    }

    private fun startPage() {
        finishPage()
        pageNumber++
        val info = PdfDocument.PageInfo.Builder(
            pageWidth.toInt(),
            pageHeight.toInt(),
            pageNumber,
        ).create()
        val started = pdf.startPage(info)
        page = started
        canvas = started.canvas
        started.canvas.drawColor(Color.WHITE)
    }

    private fun finishPage() {
        val current = page ?: return
        canvas?.let { drawFooter(it) }
        pdf.finishPage(current)
        page = null
        canvas = null
    }

    private fun drawFooter(canvas: Canvas) {
        val lineY = pageHeight - margin + 2f
        canvas.drawLine(contentLeft, lineY, contentRight, lineY, lightRulePaint)
        val baseline = lineY + 12f
        val pageText = context.getString(R.string.export_page, pageNumber)
        val leftWidth = contentWidth - smallPaint.measureText(pageText) - 16f
        canvas.drawText(
            ellipsize(footerLabel(), smallPaint, leftWidth),
            contentLeft,
            baseline,
            smallPaint,
        )
        canvas.drawText(
            pageText,
            contentRight - smallPaint.measureText(pageText),
            baseline,
            smallPaint,
        )
    }

    private fun ellipsize(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 0 && paint.measureText(text.substring(0, end) + "…") > maxWidth) {
            end--
        }
        return text.substring(0, end) + "…"
    }

    private fun canvas(): Canvas = requireNotNull(canvas)

    private companion object {
        val DARK_GRAY = Color.rgb(60, 60, 60)
        val GRAY = Color.rgb(110, 110, 110)
        val LIGHT_GRAY = Color.rgb(210, 210, 210)
        val TABLE_HEADER = Color.rgb(232, 232, 232)
        val AREA_FILL = Color.rgb(226, 226, 226)
        val LENGTH_HIGHLIGHT = Color.rgb(210, 210, 210)
        val PLACEHOLDER = Color.rgb(244, 244, 244)
        const val MAX_PHOTO_SIDE = 1600
        const val MIN_PLAN_DRAWING_HEIGHT = 180f
        const val MIN_PLAN_DRAWING_SHARE = 0.38f
        const val PLAN_SECTION_GAP = 14f

        fun textPaint(
            size: Float,
            bold: Boolean = false,
            color: Int = Color.BLACK,
        ): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            typeface = Typeface.create(
                "sans-serif",
                if (bold) Typeface.BOLD else Typeface.NORMAL,
            )
            this.color = color
        }

        fun strokePaint(
            color: Int,
            width: Float,
            cap: Paint.Cap = Paint.Cap.BUTT,
        ): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = width
            strokeCap = cap
        }

        fun fillPaint(color: Int): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }
    }
}
