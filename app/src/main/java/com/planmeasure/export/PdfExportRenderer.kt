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
import com.planmeasure.plan3d.Plan3dCalculation
import com.planmeasure.plan3d.Plan3dCalculationKind
import com.planmeasure.plan3d.Plan3dDocument
import com.planmeasure.plan3d.Plan3dFace
import com.planmeasure.plan3d.Plan3dFaceKind
import com.planmeasure.plan3d.Plan3dGeometry
import com.planmeasure.plan3d.Plan3dMeasurements
import com.planmeasure.plan3d.Plan3dOpening
import com.planmeasure.plan3d.Plan3dOpeningDimension
import com.planmeasure.plan3d.Plan3dOpeningDimensions
import com.planmeasure.plan3d.Plan3dOpeningKind
import com.planmeasure.plan3d.Plan3dOpeningRect
import com.planmeasure.plan3d.Plan3dProjectedFace
import com.planmeasure.plan3d.Plan3dProjection
import com.planmeasure.plan3d.Plan3dRaster
import com.planmeasure.plan3d.Plan3dRasterFace
import com.planmeasure.plan3d.Plan3dSide
import com.planmeasure.plan3d.Plan3dViewport
import com.planmeasure.plan3d.ScreenPoint
import com.planmeasure.plans.PlanCalculation
import com.planmeasure.plans.PlanCalculationKind
import com.planmeasure.plans.PlanDocument
import com.planmeasure.plans.PlanMeasurements
import com.planmeasure.plans.PlanPoint
import com.planmeasure.plans.PlanScale
import com.planmeasure.survey.SURVEY_PHOTOS_DIRECTORY
import com.planmeasure.survey.SurveyDimension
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

/** A projected 3D scene with the screen bounds used to fit it into a sheet. */
private class Plan3dSheetScene(
    val faces: List<Plan3dProjectedFace>,
    val minX: Float,
    val maxX: Float,
    val minY: Float,
    val maxY: Float,
) {
    val aspect: Float
        get() {
            val width = maxX - minX
            val height = maxY - minY
            return if (width <= 0f || height <= 0f) 1f else width / height
        }
}

/** One row of the openings table: the opening, its wall and any problem worth printing. */
private data class Plan3dOpeningRow(
    val opening: Plan3dOpening,
    val rect: Plan3dOpeningRect?,
    val wall: Int?,
    val note: String?,
)

/** A dimension label: the text to draw and the wall geometry used to place it. */
private data class TextLabel(val text: String, val item: LabelItem)

/** Maps plan units to page coordinates for one drawing rectangle. */
private class PlanTransform(
    val scale: Float,
    val left: Float,
    val top: Float,
    val minX: Double,
    val minY: Double,
) {
    fun point(x: Double, y: Double): PointF = PointF(
        left + (x - minX).toFloat() * scale,
        top + (y - minY).toFloat() * scale,
    )
}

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
    private val plan3dWallFillPaint = fillPaint(PLAN3D_WALL_FILL)
    private val plan3dOutlinePaint = strokePaint(Color.BLACK, 0.7f)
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
            is ExportItem.Plan3d -> renderPlan3d(item)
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
        val columns = valueUnitColumns(list.unit)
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

        // The drawing starts at a share of the sheet instead of filling it; it grows only while
        // dimension labels cannot be placed, and never past the room the table needs (ADR 0029).
        val layout = SheetPageLayoutCalculator.calculate(
            availableHeight = availableHeight,
            contentWidth = contentWidth,
            imageAspect = layoutAspect(planAspect(plan)),
            baseShare = PLAN_IMAGE_SHARE,
            minImageHeight = MIN_IMAGE_HEIGHT,
            headingHeight = headingHeight,
            headerHeight = headerHeight,
            rowHeights = rowHeights,
            gap = PLAN_SECTION_GAP,
            labelsFit = { imageHeight ->
                planLabelsFit(
                    plan,
                    RectF(contentLeft, contentTop, contentRight, contentTop + imageHeight),
                )
            },
        )
        val visibleCalculations = layout.visibleRows
        val drawingRect = RectF(
            contentLeft,
            contentTop,
            contentRight,
            contentTop + layout.imageHeight,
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

    /**
     * A 3D plan sheet: height, a small isometric view with a translucent ceiling, the total wall
     * area, then every wall with its elevation, areas and openings, and finally the calculations.
     *
     * The orbit view of the editor is not stored and is not printed; every sheet uses the same
     * camera and the full model, so exports of one plan are comparable (ADR 0038). The view is
     * rendered with the same depth-buffer rasterizer as the editor, so the ceiling stays translucent
     * and overlapping surfaces are resolved per pixel (ADR 0040, 0041, 0051). Walls can be printed
     * only when the model is raised: without height and scale there is no area and no elevation.
     */
    private fun renderPlan3d(item: ExportItem.Plan3d) {
        val plan = item.document
        var top = beginObjectPage(item)
        top = drawTextBlock(
            canvas(),
            plan3dHeightText(plan),
            smallPaint,
            contentLeft,
            top + 2f,
            contentWidth,
        ) + 4f

        val faces = Plan3dGeometry.faces(plan)
        val openingColumns = openingColumns(plan.unit)
        val openingWidths = columnWidths(openingColumns)
        val openingRows = plan3dOpenings(plan).mapIndexed { index, row -> index to row }
        val openingByWall = openingRows.groupBy { it.second.wall }
        val openingNumbers = openingRows.associate { (index, row) -> row.opening.id to index + 1 }

        var y = top + 6f
        val scene = plan3dScene(plan)
        if (scene != null) {
            val layout = SheetPageLayoutCalculator.calculate(
                availableHeight = (contentBottom - y).coerceAtLeast(0f),
                contentWidth = contentWidth,
                imageAspect = layoutAspect(scene.aspect),
                baseShare = PLAN3D_VIEW_SHARE,
                minImageHeight = PLAN3D_VIEW_MIN_HEIGHT,
                headingHeight = 0f,
                headerHeight = 0f,
                rowHeights = emptyList(),
                gap = PLAN_SECTION_GAP,
            )
            val imageBox = RectF(contentLeft, y, contentRight, y + layout.imageHeight)
            drawPlan3dScene(canvas(), scene, imageBox)
            y = imageBox.bottom + PLAN_SECTION_GAP
        }

        if (faces.isNotEmpty()) {
            y = renderPlan3dWallTotal(item, plan, y)
            faces.forEachIndexed { index, face ->
                y = renderPlan3dWall(
                    item = item,
                    plan = plan,
                    face = face,
                    number = index + 1,
                    rows = openingByWall[index + 1].orEmpty(),
                    openingNumbers = openingNumbers,
                    openingColumns = openingColumns,
                    openingWidths = openingWidths,
                    startY = y,
                )
            }
            val wallNumbers = faces.indices.mapTo(mutableSetOf()) { it + 1 }
            val leftover = openingRows.filter { (_, row) ->
                row.wall == null || row.wall !in wallNumbers
            }
            if (leftover.isNotEmpty()) {
                y = renderPlan3dOpeningTable(
                    item = item,
                    plan = plan,
                    rows = leftover,
                    columns = openingColumns,
                    widths = openingWidths,
                    startY = y,
                )
            }
        } else if (openingRows.isNotEmpty()) {
            y = renderPlan3dOpeningTable(
                item = item,
                plan = plan,
                rows = openingRows,
                columns = openingColumns,
                widths = openingWidths,
                startY = y,
            )
        }

        if (plan.calculations.isNotEmpty()) {
            renderPlan3dCalculations(item, plan, y)
        }
        finishPage()
    }

    /** Total gross and net wall area of the whole model, right under the 3D view. */
    private fun renderPlan3dWallTotal(item: ExportItem, plan: Plan3dDocument, startY: Float): Float {
        val total = Plan3dMeasurements.measureWalls(plan) ?: return startY
        val columns = areaColumns(plan.unit)
        val widths = columnWidths(columns)
        val cells = areaCells(
            grossMm2 = total.grossAreaSquareMillimeters,
            netMm2 = total.netAreaSquareMillimeters,
            mismatched = total.mismatched,
            unit = plan.unit,
        )
        val heading = context.getString(R.string.export_walls_area)
        var y = startY
        val block = lineHeight(boldPaint) + 6f +
            tableHeaderHeight(columns, widths, boldPaint) +
            tableRowHeight(cells, widths, bodyPaint)
        if (y + block > contentBottom) {
            finishPage()
            y = beginObjectPage(item, continuation = true, subtitle = heading)
        } else {
            y = drawTextBlock(canvas(), heading, boldPaint, contentLeft, y, contentWidth) + 4f
        }
        y = drawTableHeader(canvas(), columns, widths, y, boldPaint)
        y = drawTableRow(canvas(), columns, widths, cells, y, bodyPaint)
        return y + PLAN_SECTION_GAP
    }

    /** One wall: elevation, gross and net area, then the openings of this wall. */
    private fun renderPlan3dWall(
        item: ExportItem,
        plan: Plan3dDocument,
        face: Plan3dFace,
        number: Int,
        rows: List<Pair<Int, Plan3dOpeningRow>>,
        openingNumbers: Map<String, Int>,
        openingColumns: List<TableColumn>,
        openingWidths: FloatArray,
        startY: Float,
    ): Float {
        val unit = plan.unit
        val heading = context.getString(R.string.export_wall_title, number)
        val imageHeight = plan3dWallImageHeight(face)
        val areaColumns = areaColumns(unit)
        val areaWidths = columnWidths(areaColumns)
        val measurement = Plan3dMeasurements.measureFace(plan, face.edgeId)
        val wallAreaCells = if (measurement == null) {
            listOf(EMPTY_CELL, EMPTY_CELL)
        } else {
            areaCells(
                grossMm2 = measurement.grossAreaSquareMillimeters,
                netMm2 = measurement.netAreaSquareMillimeters,
                mismatched = measurement.mismatched,
                unit = unit,
            )
        }
        val areaHeight = tableHeaderHeight(areaColumns, areaWidths, boldPaint) +
            tableRowHeight(wallAreaCells, areaWidths, bodyPaint)
        val firstRowHeight = rows.firstOrNull()?.let { (index, row) ->
            tableRowHeight(openingCells(index, row, unit), openingWidths, smallPaint)
        } ?: 0f
        val openingHeadingHeight = if (rows.isNotEmpty()) lineHeight(boldPaint) + 6f else 0f
        val openingHeaderHeight = if (rows.isNotEmpty()) {
            tableHeaderHeight(openingColumns, openingWidths, boldPaint)
        } else {
            0f
        }
        val block = lineHeight(boldPaint) + 6f + imageHeight + PLAN3D_WALL_IMAGE_GAP +
            areaHeight +
            if (rows.isNotEmpty()) {
                PLAN_SECTION_GAP + openingHeadingHeight + openingHeaderHeight + firstRowHeight
            } else {
                0f
            }

        var y = startY
        if (y + block > contentBottom) {
            finishPage()
            y = beginObjectPage(item, continuation = true, subtitle = heading)
        } else {
            y = drawTextBlock(canvas(), heading, boldPaint, contentLeft, y, contentWidth) + 4f
        }

        val imageRect = plan3dWallImageRect(face, y)
        drawPlan3dWallElevation(
            canvas = canvas(),
            face = face,
            rects = Plan3dGeometry.openingRects(plan, face),
            rect = imageRect,
            numbers = openingNumbers,
        )
        y = imageRect.bottom + PLAN3D_WALL_IMAGE_GAP
        y = drawTableHeader(canvas(), areaColumns, areaWidths, y, boldPaint)
        y = drawTableRow(canvas(), areaColumns, areaWidths, wallAreaCells, y, bodyPaint)
        y += PLAN_SECTION_GAP

        if (rows.isNotEmpty()) {
            val openingsHeading = context.getString(R.string.export_openings)
            y = drawTextBlock(canvas(), openingsHeading, boldPaint, contentLeft, y, contentWidth) + 4f
            y = drawTableHeader(canvas(), openingColumns, openingWidths, y, boldPaint)
            rows.forEach { (index, row) ->
                val cells = openingCells(index, row, unit)
                val rowHeight = tableRowHeight(cells, openingWidths, smallPaint)
                if (y + rowHeight > contentBottom) {
                    finishPage()
                    y = beginObjectPage(
                        item,
                        continuation = true,
                        subtitle = "$heading · $openingsHeading",
                    )
                    y = drawTableHeader(canvas(), openingColumns, openingWidths, y, boldPaint)
                }
                y = drawTableRow(canvas(), openingColumns, openingWidths, cells, y, smallPaint)
            }
            y += PLAN_SECTION_GAP
        }
        return y
    }

    /** Openings table for a plan without a raised model or for openings of a missing wall. */
    private fun renderPlan3dOpeningTable(
        item: ExportItem,
        plan: Plan3dDocument,
        rows: List<Pair<Int, Plan3dOpeningRow>>,
        columns: List<TableColumn>,
        widths: FloatArray,
        startY: Float,
    ): Float {
        val heading = context.getString(R.string.export_openings)
        val headerHeight = tableHeaderHeight(columns, widths, boldPaint)
        val headingHeight = lineHeight(boldPaint) + 6f
        val firstHeight = tableRowHeight(
            openingCells(rows.first().first, rows.first().second, plan.unit),
            widths,
            smallPaint,
        )
        var y = startY
        if (y + headingHeight + headerHeight + firstHeight > contentBottom) {
            finishPage()
            y = beginObjectPage(item, continuation = true, subtitle = heading)
        } else {
            y = drawTextBlock(canvas(), heading, boldPaint, contentLeft, y, contentWidth) + 4f
        }
        y = drawTableHeader(canvas(), columns, widths, y, boldPaint)
        rows.forEach { (index, row) ->
            val cells = openingCells(index, row, plan.unit)
            val rowHeight = tableRowHeight(cells, widths, smallPaint)
            if (y + rowHeight > contentBottom) {
                finishPage()
                y = beginObjectPage(item, continuation = true, subtitle = heading)
                y = drawTableHeader(canvas(), columns, widths, y, boldPaint)
            }
            y = drawTableRow(canvas(), columns, widths, cells, y, smallPaint)
        }
        return y + PLAN_SECTION_GAP
    }

    /** Saved surface calculations, after every wall. */
    private fun renderPlan3dCalculations(item: ExportItem, plan: Plan3dDocument, startY: Float) {
        val columns = calculationColumns()
        val widths = columnWidths(columns)
        val heights = plan.calculations.indices.map { index ->
            tableRowHeight(plan3dCalculationCells(plan, index), widths, bodyPaint)
        }
        val heading = context.getString(R.string.export_calculations)
        val headerHeight = tableHeaderHeight(columns, widths, boldPaint)
        val headingHeight = lineHeight(boldPaint) + 6f
        var y = startY
        if (y + headingHeight + headerHeight + heights.first() > contentBottom) {
            finishPage()
            y = beginObjectPage(item, continuation = true, subtitle = heading)
        } else {
            y = drawTextBlock(canvas(), heading, boldPaint, contentLeft, y, contentWidth) + 4f
        }
        y = drawTableHeader(canvas(), columns, widths, y, boldPaint)
        plan.calculations.indices.forEach { index ->
            if (y + heights[index] > contentBottom) {
                finishPage()
                y = beginObjectPage(item, continuation = true, subtitle = heading)
                y = drawTableHeader(canvas(), columns, widths, y, boldPaint)
            }
            y = drawTableRow(
                canvas(),
                columns,
                widths,
                plan3dCalculationCells(plan, index),
                y,
                bodyPaint,
            )
        }
    }

    private fun areaColumns(unit: LengthUnit): List<TableColumn> = listOf(
        TableColumn(
            context.getString(
                R.string.export_dimension_header,
                context.getString(R.string.export_gross_area),
                areaUnitLabel(unit),
            ),
            0.5f,
            Paint.Align.RIGHT,
        ),
        TableColumn(
            context.getString(
                R.string.export_dimension_header,
                context.getString(R.string.export_net_area),
                areaUnitLabel(unit),
            ),
            0.5f,
            Paint.Align.RIGHT,
        ),
    )

    private fun areaCells(
        grossMm2: Double,
        netMm2: Double,
        mismatched: Boolean,
        unit: LengthUnit,
    ): List<String> = listOf(
        areaCell(grossMm2, mismatched, unit),
        areaCell(netMm2, mismatched, unit),
    )

    private fun areaCell(squareMillimeters: Double, mismatched: Boolean, unit: LengthUnit): String {
        if (!squareMillimeters.isFinite()) return EMPTY_CELL
        val text = Area.format(squareMillimeters, unit)
        return if (mismatched) "≈ $text" else text
    }

    private fun areaUnitLabel(unit: LengthUnit): String =
        context.getString(unit.areaLabelRes())

    /** Height of a wall elevation: a long wall is limited by the content width. */
    private fun plan3dWallImageHeight(face: Plan3dFace): Float {
        val aspect = plan3dWallAspect(face)
        return min(PLAN3D_WALL_IMAGE_MAX_HEIGHT, contentWidth / aspect).coerceAtLeast(1f)
    }

    private fun plan3dWallImageRect(face: Plan3dFace, top: Float): RectF {
        val aspect = plan3dWallAspect(face)
        val height = plan3dWallImageHeight(face)
        val width = (height * aspect).coerceAtMost(contentWidth)
        val left = contentLeft + (contentWidth - width) / 2f
        return RectF(left, top, left + width, top + height)
    }

    private fun plan3dWallAspect(face: Plan3dFace): Float {
        val aspect = if (face.heightMm > 0.0) face.lengthMm / face.heightMm else 1.0
        return if (aspect.isFinite() && aspect > 0.0) aspect.toFloat() else 1f
    }

    /**
     * Flat elevation of one wall: the wall rectangle with every valid opening cut as a white box
     * carrying the number of the opening in the table below.
     */
    private fun drawPlan3dWallElevation(
        canvas: Canvas,
        face: Plan3dFace,
        rects: List<Plan3dOpeningRect>,
        rect: RectF,
        numbers: Map<String, Int>,
    ) {
        if (rect.width() <= 0f || rect.height() <= 0f) return
        canvas.drawRect(rect, plan3dWallFillPaint)
        canvas.drawRect(rect, plan3dOutlinePaint)
        if (face.lengthMm <= 0.0 || face.heightMm <= 0.0) return
        rects.filter { it.isValid }.forEach { opening ->
            val left = (opening.offsetMm / face.lengthMm).toFloat()
            val right = ((opening.offsetMm + opening.widthMm) / face.lengthMm).toFloat()
            val bottom = (opening.bottomMm / face.heightMm).toFloat()
            val top = ((opening.bottomMm + opening.heightMm) / face.heightMm).toFloat()
            val box = RectF(
                rect.left + left * rect.width(),
                rect.bottom - top * rect.height(),
                rect.left + right * rect.width(),
                rect.bottom - bottom * rect.height(),
            )
            canvas.drawRect(box, holeFillPaint)
            canvas.drawRect(box, plan3dOutlinePaint)
            val label = numbers[opening.opening.id]?.toString() ?: return@forEach
            if (box.width() > markerTextPaint.textSize &&
                box.height() > markerTextPaint.textSize
            ) {
                val textWidth = markerTextPaint.measureText(label)
                val metrics = markerTextPaint.fontMetrics
                canvas.drawText(
                    label,
                    box.centerX() - textWidth / 2f,
                    box.centerY() - (metrics.ascent + metrics.descent) / 2f,
                    markerTextPaint,
                )
            }
        }
    }

    private fun plan3dHeightText(plan: Plan3dDocument): String {
        val height = plan.heightMm?.toDoubleOrNull()
        val scale = plan.base.mmPerUnit
        return when {
            height == null || !height.isFinite() || height <= 0.0 ->
                context.getString(R.string.plan3d_not_raised)

            scale == null || !scale.isFinite() || scale <= 0.0 ->
                context.getString(R.string.plan3d_error_no_scale)

            else -> context.getString(
                R.string.plan3d_height_details,
                lengthText(height, plan.unit),
            )
        }
    }

    private fun openingColumns(unit: LengthUnit): List<TableColumn> = listOf(
        TableColumn(context.getString(R.string.export_number), 0.045f, Paint.Align.RIGHT),
        TableColumn(context.getString(R.string.export_wall), 0.075f, Paint.Align.RIGHT),
        TableColumn(context.getString(R.string.export_kind), 0.08f),
        dimensionColumn(R.string.plan3d_opening_offset, unit, 0.09f),
        dimensionColumn(R.string.plan3d_opening_bottom, unit, 0.09f),
        dimensionColumn(R.string.export_width, unit, 0.075f),
        dimensionColumn(R.string.export_height, unit, 0.075f),
        dimensionColumn(R.string.plan3d_opening_side_top, unit, 0.085f),
        dimensionColumn(R.string.plan3d_opening_side_bottom, unit, 0.085f),
        dimensionColumn(R.string.plan3d_opening_side_left, unit, 0.08f),
        dimensionColumn(R.string.plan3d_opening_side_right, unit, 0.08f),
        TableColumn(context.getString(R.string.export_comment), 0.14f),
    )

    private fun dimensionColumn(labelRes: Int, unit: LengthUnit, weight: Float): TableColumn =
        TableColumn(
            context.getString(
                R.string.export_dimension_header,
                context.getString(labelRes),
                unitLabel(unit),
            ),
            weight,
            Paint.Align.RIGHT,
        )

    private fun openingCells(
        index: Int,
        row: Plan3dOpeningRow,
        unit: LengthUnit,
    ): List<String> {
        val opening = row.opening
        val rect = row.rect
        return listOf(
            (index + 1).toString(),
            row.wall?.toString() ?: EMPTY_CELL,
            openingKindLabel(opening.kind),
            lengthCell(rect?.offsetMm ?: opening.offsetMm.toDoubleOrNull(), unit),
            lengthCell(rect?.bottomMm ?: opening.bottomMm.toDoubleOrNull(), unit),
            lengthCell(rect?.widthMm ?: opening.widthMm.toDoubleOrNull(), unit),
            lengthCell(rect?.heightMm ?: opening.heightMm.toDoubleOrNull(), unit),
            sideCell(row, Plan3dSide.TOP, unit),
            sideCell(row, Plan3dSide.BOTTOM, unit),
            sideCell(row, Plan3dSide.LEFT, unit),
            sideCell(row, Plan3dSide.RIGHT, unit),
            commentCell(row),
        )
    }

    private fun sideCell(row: Plan3dOpeningRow, side: Plan3dSide, unit: LengthUnit): String {
        val dimension = when (side) {
            Plan3dSide.TOP -> Plan3dOpeningDimension.TOP
            Plan3dSide.BOTTOM -> Plan3dOpeningDimension.BOTTOM
            Plan3dSide.LEFT -> Plan3dOpeningDimension.LEFT
            Plan3dSide.RIGHT -> Plan3dOpeningDimension.RIGHT
        }
        val rect = row.rect
        val value = if (rect != null) {
            Plan3dOpeningDimensions.displayedMm(rect, dimension)
        } else {
            when (side) {
                Plan3dSide.TOP, Plan3dSide.BOTTOM -> row.opening.widthMm.toDoubleOrNull()
                Plan3dSide.LEFT, Plan3dSide.RIGHT -> row.opening.heightMm.toDoubleOrNull()
            }
        }
        val text = lengthCell(value, unit)
        val mismatched = rect != null && Plan3dOpeningDimensions.isMismatched(rect, dimension)
        return if (mismatched) "≈ $text" else text
    }

    private fun commentCell(row: Plan3dOpeningRow): String = listOfNotNull(
        row.note,
        row.opening.comment.takeIf { it.isNotBlank() },
    ).joinToString(" · ")

    private fun lengthCell(millimeters: Double?, unit: LengthUnit): String {
        if (millimeters == null || !millimeters.isFinite()) return EMPTY_CELL
        val canonical = Length.canonical(BigDecimal.valueOf(millimeters)) ?: return EMPTY_CELL
        return Length.format(canonical, unit)
    }

    private fun openingKindLabel(kind: Plan3dOpeningKind): String = context.getString(
        when (kind) {
            Plan3dOpeningKind.WINDOW -> R.string.plan3d_add_window
            Plan3dOpeningKind.DOOR -> R.string.plan3d_add_door
            Plan3dOpeningKind.OPENING -> R.string.plan3d_add_hole
        },
    )

    private fun plan3dCalculationCells(plan: Plan3dDocument, index: Int): List<String> {
        val calculation = plan.calculations[index]
        return listOf(
            (index + 1).toString(),
            calculation.name,
            plan3dCalculationKindLabel(calculation.kind),
            plan3dCalculationResult(plan, calculation),
            calculation.comment,
        )
    }

    private fun plan3dCalculationKindLabel(kind: Plan3dCalculationKind): String =
        context.getString(
            when (kind) {
                Plan3dCalculationKind.WALLS -> R.string.plan3d_calculation_walls
                Plan3dCalculationKind.FLOOR -> R.string.plan3d_calculation_floor
                Plan3dCalculationKind.CEILING -> R.string.plan3d_calculation_ceiling
            },
        )

    private fun plan3dCalculationResult(
        plan: Plan3dDocument,
        calculation: Plan3dCalculation,
    ): String {
        val result = Plan3dMeasurements.evaluate(plan, calculation)
        if (!result.valid) return context.getString(R.string.export_unavailable)
        val prefix = if (result.mismatched) "≈ " else ""
        return when (calculation.kind) {
            Plan3dCalculationKind.WALLS ->
                prefix + areaText(result.areaSquareMillimeters, plan.unit)

            Plan3dCalculationKind.FLOOR,
            Plan3dCalculationKind.CEILING,
            -> {
                val surface = Plan3dMeasurements.measureSurface(plan, calculation.kind)
                if (surface == null) {
                    context.getString(R.string.export_unavailable)
                } else {
                    prefix + context.getString(
                        R.string.plan_calculation_area_meta,
                        areaText(result.areaSquareMillimeters, plan.unit),
                        lengthText(surface.perimeterMillimeters, plan.unit),
                    )
                }
            }
        }
    }

    private fun plan3dOpenings(plan: Plan3dDocument): List<Plan3dOpeningRow> {
        val faces = Plan3dGeometry.faces(plan)
        val facesByEdge = faces.associateBy { it.edgeId }
        val overlapIds = faces
            .flatMap { face -> Plan3dGeometry.openingRects(plan, face) }
            .groupBy { it.opening.edgeId }
            .values
            .flatMap { Plan3dGeometry.overlappingOpeningIds(it) }
            .toSet()
        return plan.openings
            .map { opening ->
                val face = facesByEdge[opening.edgeId]
                val rect = face?.let { Plan3dGeometry.rect(opening, it.lengthMm, it.heightMm) }
                val notes = buildList {
                    if (rect != null && !rect.isValid) {
                        add(context.getString(R.string.export_opening_invalid))
                    }
                    if (opening.id in overlapIds) {
                        add(context.getString(R.string.plan3d_opening_overlap))
                    }
                }
                Plan3dOpeningRow(
                    opening = opening,
                    rect = rect,
                    wall = Plan3dGeometry.faceIndex(plan, opening.edgeId)?.plus(1)
                        ?: plan.base.edges.indexOfFirst { it.id == opening.edgeId }
                            .takeIf { it >= 0 }
                            ?.plus(1),
                    note = notes.takeIf { it.isNotEmpty() }?.joinToString(" · "),
                )
            }
            .sortedWith(
                compareBy<Plan3dOpeningRow> { it.wall ?: Int.MAX_VALUE }
                    .thenBy { it.opening.offsetMm.toDoubleOrNull() ?: 0.0 }
                    .thenBy { it.opening.id },
            )
    }

    private fun plan3dScene(plan: Plan3dDocument): Plan3dSheetScene? {
        if (!plan.isRaised) return null
        val faces = Plan3dProjection.projectedScene(
            document = plan,
            viewport = PLAN3D_VIEWPORT,
            width = PLAN3D_PROJECTION_SIZE,
            height = PLAN3D_PROJECTION_SIZE,
            cutaway = false,
        )
        if (faces.isEmpty()) return null
        val points = buildList {
            faces.forEach { face ->
                addAll(face.outer)
                face.holes.forEach { hole -> addAll(hole) }
                face.outline.forEach { loop -> addAll(loop) }
            }
        }
        if (points.isEmpty()) return null
        return Plan3dSheetScene(
            faces = faces,
            minX = points.minOf { it.x },
            maxX = points.maxOf { it.x },
            minY = points.minOf { it.y },
            maxY = points.maxOf { it.y },
        )
    }

    /**
     * Fits the projected model into [rect] and rasterizes it with the shared depth buffer.
     *
     * The editor and the sheet use the same rasterizer, so the ceiling is translucent and every
     * surface is resolved per pixel. Vector faces cannot do that without a second depth
     * implementation (ADR 0040, 0041, 0051).
     */
    private fun drawPlan3dScene(canvas: Canvas, scene: Plan3dSheetScene, rect: RectF) {
        val spanX = scene.maxX - scene.minX
        val spanY = scene.maxY - scene.minY
        if (spanX <= 0f || spanY <= 0f || rect.width() <= 0f || rect.height() <= 0f) return
        val box = RectF(rect)
        box.inset(4f, 4f)
        if (box.width() <= 0f || box.height() <= 0f) return
        val scale = min(box.width() / spanX, box.height() / spanY)
        val imageWidth = spanX * scale
        val imageHeight = spanY * scale
        if (imageWidth <= 0f || imageHeight <= 0f) return
        val left = box.left + (box.width() - imageWidth) / 2f
        val top = box.top + (box.height() - imageHeight) / 2f
        val imageRect = RectF(left, top, left + imageWidth, top + imageHeight)

        val rasterWidth = (imageWidth * PLAN3D_RASTER_SCALE).toInt()
            .coerceIn(1, PLAN3D_RASTER_MAX_WIDTH)
        val rasterHeight = (rasterWidth * spanY / spanX).toInt().coerceAtLeast(1)
        val scaleX = rasterWidth / spanX
        val scaleY = rasterHeight / spanY

        fun point(point: ScreenPoint): ScreenPoint = ScreenPoint(
            (point.x - scene.minX) * scaleX,
            (point.y - scene.minY) * scaleY,
            point.depth,
        )

        val faces = scene.faces.map { projected ->
            Plan3dRasterFace(
                outer = projected.outer.map(::point),
                holes = projected.holes.map { hole -> hole.map(::point) },
                outline = projected.outline.map { loop -> loop.map(::point) },
                fillColor = when (projected.face.kind) {
                    Plan3dFaceKind.WALL -> PLAN3D_WALL_FILL
                    Plan3dFaceKind.BOTTOM -> AREA_FILL
                    Plan3dFaceKind.TOP -> PLAN3D_TOP_TRANSLUCENT
                },
                outlineColor = Color.BLACK,
                outlineWidth = PLAN3D_RASTER_OUTLINE,
                openingColor = PLAN3D_OPENING_TINT,
                cutHoles = true,
            )
        }
        val count = rasterWidth * rasterHeight
        val pixels = IntArray(count)
        val depth = FloatArray(count)
        Plan3dRaster.rasterize(faces, rasterWidth, rasterHeight, pixels, depth)
        val bitmap = Bitmap.createBitmap(rasterWidth, rasterHeight, Bitmap.Config.ARGB_8888)
        try {
            bitmap.setPixels(pixels, 0, rasterWidth, 0, 0, rasterWidth, rasterHeight)
            canvas.drawBitmap(bitmap, null, imageRect, photoPaint)
        } finally {
            bitmap.recycle()
        }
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
        val contentTop = top + 8f
        val availableHeight = (contentBottom - contentTop).coerceAtLeast(0f)
        val dimensions = survey.segments.mapNotNull { segment ->
            segment.dimension?.let { segment to it }
        }
        val columns = valueUnitColumns(survey.unit)
        val widths = columnWidths(columns)
        val hasLabels = dimensions.isNotEmpty()
        val headingHeight = if (hasLabels) lineHeight(boldPaint) + 6f else 0f
        val headerHeight = if (hasLabels) tableHeaderHeight(columns, widths, boldPaint) else 0f
        val rowHeights = if (hasLabels) {
            dimensions.mapIndexed { index, (_, dimension) ->
                tableRowHeight(surveyCells(survey, index, dimension), widths, bodyPaint)
            }
        } else {
            emptyList()
        }

        // The photo starts at a share of the sheet so it does not waste ink; it grows only while
        // the dimension labels cannot be placed, and the label table follows on the same page.
        val layout = SheetPageLayoutCalculator.calculate(
            availableHeight = availableHeight,
            contentWidth = contentWidth,
            imageAspect = layoutAspect(surveyAspect(survey)),
            baseShare = SURVEY_IMAGE_SHARE,
            minImageHeight = MIN_IMAGE_HEIGHT,
            headingHeight = headingHeight,
            headerHeight = headerHeight,
            rowHeights = rowHeights,
            gap = PLAN_SECTION_GAP,
            labelsFit = { imageHeight ->
                surveyLabelsFit(
                    survey,
                    RectF(contentLeft, contentTop, contentRight, contentTop + imageHeight),
                )
            },
        )
        val imageBox = RectF(
            contentLeft,
            contentTop,
            contentRight,
            contentTop + layout.imageHeight,
        )
        val imageRect = innerImageRect(imageBox, surveyAspect(survey))
        val canvas = canvas()
        drawSurveyPhoto(canvas, survey, imageRect)

        if (layout.visibleRows > 0) {
            var y = imageRect.bottom + PLAN_SECTION_GAP
            y = drawTextBlock(
                canvas,
                context.getString(R.string.export_survey_labels),
                boldPaint,
                contentLeft,
                y,
                contentWidth,
            ) + 4f
            y = drawTableHeader(canvas, columns, widths, y, boldPaint)
            repeat(layout.visibleRows) { index ->
                y = drawTableRow(
                    canvas,
                    columns,
                    widths,
                    surveyCells(survey, index, dimensions[index].second),
                    y,
                    bodyPaint,
                )
            }
        }
        finishPage()
        if (layout.visibleRows < dimensions.size) {
            renderSurveyLabelsContinuation(item, layout.visibleRows)
        }
    }

    private fun renderSurveyLabelsContinuation(item: ExportItem.Survey, startIndex: Int) {
        val survey = item.document
        val dimensions = survey.segments.mapNotNull { segment ->
            segment.dimension?.let { segment to it }
        }
        if (startIndex >= dimensions.size) return
        val columns = valueUnitColumns(survey.unit)
        val widths = columnWidths(columns)
        val subtitle = context.getString(R.string.export_survey_labels)
        var top = beginObjectPage(item, continuation = true, subtitle = subtitle)
        top = drawTableHeader(canvas(), columns, widths, top, boldPaint)
        for (index in startIndex until dimensions.size) {
            val cells = surveyCells(survey, index, dimensions[index].second)
            val height = tableRowHeight(cells, widths, bodyPaint)
            if (top + height > contentBottom) {
                top = beginObjectPage(item, continuation = true, subtitle = subtitle)
                top = drawTableHeader(canvas(), columns, widths, top, boldPaint)
            }
            top = drawTableRow(canvas(), columns, widths, cells, top, bodyPaint)
        }
        finishPage()
    }

    private fun valueUnitColumns(unit: LengthUnit): List<TableColumn> = listOf(
        TableColumn(context.getString(R.string.export_number), 0.08f, Paint.Align.RIGHT),
        TableColumn(
            context.getString(R.string.export_value_unit, unitLabel(unit)),
            0.23f,
            Paint.Align.RIGHT,
        ),
        TableColumn(context.getString(R.string.export_comment), 0.69f),
    )

    private fun surveyCells(
        survey: SurveyDocument,
        index: Int,
        dimension: SurveyDimension,
    ): List<String> = listOf(
        (index + 1).toString(),
        Length.format(dimension.valueMm, survey.unit),
        dimension.comment,
    )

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
            ExportItemKind.MEASUREMENT_LIST to R.string.section_measurements,
            ExportItemKind.PLAN to R.string.section_plans,
            ExportItemKind.SURVEY to R.string.section_capture,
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
        val transform = planTransform(plan, rect) ?: return false
        val toPage: (PlanPoint) -> PointF = { point -> transform.point(point.x, point.y) }

        drawPlanAreaFills(canvas, plan, toPage)
        drawPlanLengthHighlights(canvas, plan, toPage)
        drawPlanWalls(canvas, plan, toPage)
        drawPlanDimensions(canvas, plan, transform, rect)
        drawCalculationMarkers(canvas, plan, toPage)
        return true
    }

    /**
     * Maps plan units to the page, inset a little inside [rect]: walls on the border must not touch
     * the label area or the table below.
     */
    private fun planTransform(plan: PlanDocument, rect: RectF): PlanTransform? {
        if (plan.nodes.isEmpty() || rect.width() <= 0f || rect.height() <= 0f) return null
        val minX = plan.nodes.minOf { it.x }
        val maxX = plan.nodes.maxOf { it.x }
        val minY = plan.nodes.minOf { it.y }
        val maxY = plan.nodes.maxOf { it.y }
        val width = max(maxX - minX, 1e-6)
        val height = max(maxY - minY, 1e-6)
        val scale = min(rect.width() / width.toFloat(), rect.height() / height.toFloat()) * 0.92f
        val left = rect.left + (rect.width() - width.toFloat() * scale) / 2f
        val top = rect.top + (rect.height() - height.toFloat() * scale) / 2f
        return PlanTransform(scale, left, top, minX, minY)
    }

    private fun planLabelsFit(plan: PlanDocument, rect: RectF): Boolean {
        val transform = planTransform(plan, rect) ?: return true
        val labels = planLabels(plan, transform)
        if (labels.isEmpty()) return true
        return LabelLayout.fitsAll(labels.map { it.item }, rect.toLabelBox())
    }

    private fun drawPlanDimensions(
        canvas: Canvas,
        plan: PlanDocument,
        transform: PlanTransform,
        bounds: RectF,
    ) {
        val labels = planLabels(plan, transform)
        if (labels.isEmpty()) return
        val placements = LabelLayout.placeAll(labels.map { it.item }, bounds.toLabelBox())
        labels.forEachIndexed { index, label ->
            val placement = placements[index] ?: return@forEachIndexed
            drawLabel(canvas, label.text, placement.box)
        }
    }

    private fun planLabels(plan: PlanDocument, transform: PlanTransform): List<TextLabel> {
        val nodes = plan.nodes.associateBy { it.id }
        val mismatched = PlanScale.mismatchedEdgeIds(plan)
        return plan.edges.distinctBy { it.id }.mapNotNull { edge ->
            val dimension = edge.dimension ?: return@mapNotNull null
            val start = nodes[edge.startNodeId] ?: return@mapNotNull null
            val end = nodes[edge.endNodeId] ?: return@mapNotNull null
            val text = buildString {
                if (edge.id in mismatched) append("≈ ")
                append(Length.format(dimension.valueMm, plan.unit))
                append(' ')
                append(unitLabel(plan.unit))
            }
            TextLabel(
                text,
                labelItem(
                    transform.point(start.x, start.y),
                    transform.point(end.x, end.y),
                    text,
                ),
            )
        }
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
        if (rect.width() <= 0f || rect.height() <= 0f) return
        // The bitmap and the sketch share one aspect-correct rect. Drawing the photo into the page
        // box directly would stretch it, and the labels would no longer follow the photo features.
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
        val scale = rect.width() / sheet.width.toFloat()
        survey.segments.forEach { segment ->
            val start = surveyPoint(segment.start, rect, scale)
            val end = surveyPoint(segment.end, rect, scale)
            canvas.drawLine(start.x, start.y, end.x, end.y, sketchHaloPaint)
            canvas.drawLine(start.x, start.y, end.x, end.y, sketchPaint)
        }

        val labels = surveyLabels(survey, rect)
        if (labels.isEmpty()) return
        val placements = LabelLayout.placeAll(labels.map { it.item }, rect.toLabelBox())
        labels.forEachIndexed { index, label ->
            val placement = placements[index] ?: return@forEachIndexed
            drawLabel(canvas, label.text, placement.box)
        }
    }

    private fun surveyLabelsFit(survey: SurveyDocument, box: RectF): Boolean {
        if (box.width() <= 0f || box.height() <= 0f) return true
        val rect = innerImageRect(box, surveyAspect(survey))
        val labels = surveyLabels(survey, rect)
        if (labels.isEmpty()) return true
        return LabelLayout.fitsAll(labels.map { it.item }, rect.toLabelBox())
    }

    private fun surveyLabels(survey: SurveyDocument, rect: RectF): List<TextLabel> {
        val sheet = SurveyGeometry.sheetFor(survey.photo)
        if (sheet.width <= 0.0 || rect.width() <= 0f || rect.height() <= 0f) return emptyList()
        val scale = rect.width() / sheet.width.toFloat()
        return survey.segments.mapNotNull { segment ->
            val dimension = segment.dimension ?: return@mapNotNull null
            val text = "${Length.format(dimension.valueMm, survey.unit)} ${unitLabel(survey.unit)}"
            TextLabel(
                text,
                labelItem(
                    surveyPoint(segment.start, rect, scale),
                    surveyPoint(segment.end, rect, scale),
                    text,
                ),
            )
        }
    }

    private fun surveyPoint(point: SurveyPoint, rect: RectF, scale: Float): PointF = PointF(
        rect.left + point.x.toFloat() * scale,
        rect.top + point.y.toFloat() * scale,
    )

    private fun labelItem(start: PointF, end: PointF, text: String): LabelItem {
        val metrics = dimensionPaint.fontMetrics
        return LabelItem(
            startX = start.x,
            startY = start.y,
            endX = end.x,
            endY = end.y,
            textWidth = dimensionPaint.measureText(text),
            textHeight = metrics.descent - metrics.ascent,
        )
    }

    private fun drawLabel(canvas: Canvas, text: String, box: LabelBox) {
        canvas.drawRect(box.left, box.top, box.right, box.bottom, labelBackgroundPaint)
        val metrics = dimensionPaint.fontMetrics
        canvas.drawText(
            text,
            box.left + 2f,
            box.centerY - (metrics.ascent + metrics.descent) / 2f,
            dimensionPaint,
        )
    }

    private fun planAspect(plan: PlanDocument): Float {
        if (plan.nodes.size < 2) return 1f
        val width = plan.nodes.maxOf { it.x } - plan.nodes.minOf { it.x }
        val height = plan.nodes.maxOf { it.y } - plan.nodes.minOf { it.y }
        return when {
            width <= 1e-9 && height <= 1e-9 -> 1f
            height <= 1e-9 -> MAX_IMAGE_ASPECT
            width <= 1e-9 -> 1f / MAX_IMAGE_ASPECT
            else -> (width / height).toFloat()
        }
    }

    private fun surveyAspect(survey: SurveyDocument): Float {
        val sheet = SurveyGeometry.sheetFor(survey.photo)
        return (sheet.width / sheet.height).toFloat()
    }

    /** Keeps a degenerate aspect from collapsing the image to a line or giving it no height. */
    private fun layoutAspect(aspect: Float): Float {
        if (!aspect.isFinite() || aspect <= 0f) return 1f
        return aspect.coerceIn(1f / MAX_IMAGE_ASPECT, MAX_IMAGE_ASPECT)
    }

    /** Largest rectangle with [aspect] that fits inside [box], aligned to its top and centered. */
    private fun innerImageRect(box: RectF, aspect: Float): RectF {
        val safeAspect = if (aspect.isFinite() && aspect > 0f) aspect else 1f
        val height = min(box.height(), box.width() / safeAspect)
        val width = height * safeAspect
        val left = box.left + (box.width() - width) / 2f
        return RectF(left, box.top, left + width, box.top + height)
    }

    private fun RectF.toLabelBox(): LabelBox = LabelBox(left, top, right, bottom)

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
            is ExportItem.Plan3d -> item.document.unit
            is ExportItem.Survey -> item.document.unit
        }
        val updatedAt = when (item) {
            is ExportItem.Measurements -> item.document.updatedAt
            is ExportItem.Plan -> item.document.updatedAt
            is ExportItem.Plan3d -> item.document.updatedAt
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

    private fun countByKind(sections: List<ExportSection>): Map<ExportItemKind, Int> {
        val counts = mutableMapOf<ExportItemKind, Int>()
        fun walk(section: ExportSection) {
            section.groups.forEach { group ->
                counts[group.kind] = (counts[group.kind] ?: 0) + group.items.size
            }
            section.children.forEach(::walk)
        }
        sections.forEach(::walk)
        return counts
    }

    private fun groupTitle(kind: ExportItemKind): String = context.getString(
        when (kind) {
            ExportItemKind.MEASUREMENT_LIST -> R.string.section_measurements
            ExportItemKind.PLAN -> R.string.section_plans
            ExportItemKind.PLAN_3D -> R.string.section_plan3d
            ExportItemKind.SURVEY -> R.string.section_capture
        },
    )

    private fun kindLabel(kind: ExportItemKind): Int = when (kind) {
        ExportItemKind.MEASUREMENT_LIST -> R.string.export_kind_measurements
        ExportItemKind.PLAN -> R.string.export_kind_plan
        ExportItemKind.PLAN_3D -> R.string.export_kind_plan3d
        ExportItemKind.SURVEY -> R.string.export_kind_survey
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
        val canonical = Length.canonical(BigDecimal.valueOf(millimeters))
            ?: return context.getString(R.string.export_unavailable)
        val value = Length.format(canonical, unit)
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
        val PLAN3D_WALL_FILL = Color.rgb(238, 238, 238)

        /** The ceiling is almost transparent, exactly as in the editor (ADR 0041). */
        val PLAN3D_TOP_TRANSLUCENT = Color.argb(41, 248, 248, 248)
        val PLAN3D_OPENING_TINT = Color.argb(140, 255, 255, 255)
        const val MAX_PHOTO_SIDE = 1600
        const val MIN_IMAGE_HEIGHT = 150f
        const val PLAN3D_PROJECTION_SIZE = 1000f

        /** Share of the free sheet the 3D view starts at: an overview, not a full drawing. */
        const val PLAN3D_VIEW_SHARE = 0.3f
        const val PLAN3D_VIEW_MIN_HEIGHT = 120f

        /** A wall elevation is a flat rectangle, so it never needs the full sheet height. */
        const val PLAN3D_WALL_IMAGE_MAX_HEIGHT = 170f
        const val PLAN3D_WALL_IMAGE_GAP = 8f

        /** Pixels per page point when the 3D view is rasterized; enough for print sharpness. */
        const val PLAN3D_RASTER_SCALE = 2.5f
        const val PLAN3D_RASTER_MAX_WIDTH = 1600
        const val PLAN3D_RASTER_OUTLINE = 2f

        /** Share of the free sheet a plan starts at: line art needs a little more room. */
        const val PLAN_IMAGE_SHARE = 0.5f

        /** Share of the free sheet a survey photo starts at: ink is the limiting factor. */
        const val SURVEY_IMAGE_SHARE = 0.33f

        /** Aspect beyond this is clamped for layout; the image still keeps its real proportions. */
        const val MAX_IMAGE_ASPECT = 8f
        const val PLAN_SECTION_GAP = 14f
        const val EMPTY_CELL = "—"

        /** Fixed view used to print every 3D plan: the editor's orbit is never written to the file. */
        val PLAN3D_VIEWPORT = Plan3dViewport(yawDeg = -55f, pitchDeg = 28f, distanceFactor = 2.4f)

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
