package com.planmeasure.ui.plan3d

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.planmeasure.R
import com.planmeasure.plan3d.Plan3dDocument
import com.planmeasure.plan3d.Plan3dFace
import com.planmeasure.plan3d.Plan3dGeometry
import com.planmeasure.plan3d.Plan3dOpeningRect
import com.planmeasure.plan3d.Plan3dViewport
import com.planmeasure.ui.components.labelRes
import com.planmeasure.ui.plans.PlanViewport
import com.planmeasure.ui.plans.SheetMargin
import com.planmeasure.ui.plans.planTransform
import com.planmeasure.ui.plans.transformedBy
import com.planmeasure.units.Length
import com.planmeasure.plans.PlanSize

/**
 * Flat editor of one wall face.
 *
 * The wall is drawn as a fixed rectangle of its real length and height; an opening can only be
 * placed inside it and may touch the bottom or the side edges. Opening values are edited in the
 * card, so a drag on the canvas only selects: the exact numbers come from the tape and the
 * rangefinder, not from the finger (ADR 0031).
 */
@Composable
internal fun Plan3dFaceCanvas(
    document: Plan3dDocument,
    face: Plan3dFace,
    selectedOpeningId: String?,
    viewport: PlanViewport,
    onViewportChange: (PlanViewport) -> Unit,
    onSelectOpening: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall
    val unitLabel = stringResource(document.unit.labelRes())
    val rects = remember(document, face) { Plan3dGeometry.openingRects(document, face) }
    val invalidIds = remember(document, face) {
        rects.filter { !it.isValid }.map { it.opening.id }.toSet()
    }
    val world = PlanSize(face.lengthMm, face.heightMm)

    val positionTexts = rects.associate { rect ->
        rect.opening.id to stringResource(
            R.string.plan3d_opening_position,
            "${Length.format(rect.offsetMm.toString(), document.unit)} $unitLabel",
            "${Length.format(rect.bottomMm.toString(), document.unit)} $unitLabel",
        )
    }

    val labels = remember(document, face, unitLabel, positionTexts) {
        buildMap {
            put(
                "wall-length",
                textMeasurer.measure(
                    AnnotatedString(
                        "${Length.format(face.lengthMm.toString(), document.unit)} $unitLabel",
                    ),
                    labelStyle,
                ),
            )
            put(
                "wall-height",
                textMeasurer.measure(
                    AnnotatedString(
                        "${Length.format(face.heightMm.toString(), document.unit)} $unitLabel",
                    ),
                    labelStyle,
                ),
            )
            rects.forEach { rect ->
                val mark = if (rect.isValid) "" else "! "
                put(
                    rect.opening.id,
                    textMeasurer.measure(
                        AnnotatedString(
                            "$mark${Length.format(rect.widthMm.toString(), document.unit)} × " +
                                "${Length.format(rect.heightMm.toString(), document.unit)}",
                        ),
                        labelStyle,
                    ),
                )
                put(
                    "position-${rect.opening.id}",
                    textMeasurer.measure(
                        AnnotatedString(positionTexts.getValue(rect.opening.id)),
                        labelStyle,
                    ),
                )
            }
        }
    }

    val liveViewport = rememberUpdatedState(viewport)
    val liveOnViewportChange = rememberUpdatedState(onViewportChange)
    val liveOnSelectOpening = rememberUpdatedState(onSelectOpening)
    val liveRects = rememberUpdatedState(rects)
    val liveFace = rememberUpdatedState(face)

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .pointerInput(document.id, face.edgeId) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var moved = false
                    var pinch: androidx.compose.ui.input.pointer.PointerEvent? = null
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.count { it.pressed } > 1) {
                                pinch = event
                                break
                            }
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.changedToUpIgnoreConsumed()) break
                            if ((change.position - down.position).getDistance() >
                                viewConfiguration.touchSlop
                            ) {
                                moved = true
                            }
                        }
                        pinch?.let { first ->
                            var previous = first
                            while (true) {
                                val zoom = previous.calculateZoom()
                                val pan = previous.calculatePan()
                                if ((zoom.isFinite() && zoom > 0f && zoom != 1f) ||
                                    pan != Offset.Zero
                                ) {
                                    val canvas = Size(size.width.toFloat(), size.height.toFloat())
                                    val padding = SheetMargin.toPx()
                                    val focus = previous.changes
                                        .filter { it.pressed }
                                        .map { it.position }
                                        .reduceOrNull { a, b -> a + b }
                                        ?.let { sum ->
                                            val count = previous.changes.count { it.pressed }
                                            Offset(sum.x / count, sum.y / count)
                                        }
                                        ?: down.position
                                    val live = liveFace.value
                                    liveOnViewportChange.value(
                                        liveViewport.value.transformedBy(
                                            canvas = canvas,
                                            world = PlanSize(live.lengthMm, live.heightMm),
                                            padding = padding,
                                            zoomChange = zoom,
                                            panChange = pan,
                                            focus = focus,
                                        ),
                                    )
                                }
                                previous.changes.forEach { it.consume() }
                                val event = awaitPointerEvent()
                                if (event.changes.count { it.pressed } < 2) break
                                previous = event
                            }
                        }
                    } finally {
                        if (!moved && pinch == null) {
                            val canvas = Size(size.width.toFloat(), size.height.toFloat())
                            val padding = SheetMargin.toPx()
                            val live = liveFace.value
                            val transform = planTransform(
                                canvas = canvas,
                                world = PlanSize(live.lengthMm, live.heightMm),
                                viewport = liveViewport.value,
                                padding = padding,
                            )
                            val point = transform.toWorld(down.position)
                            val hit = liveRects.value
                                .filter { rect ->
                                    point.x >= rect.offsetMm &&
                                        point.x <= rect.offsetMm + rect.widthMm &&
                                        point.y >= live.heightMm - rect.bottomMm - rect.heightMm &&
                                        point.y <= live.heightMm - rect.bottomMm
                                }
                                .minByOrNull { it.widthMm * it.heightMm }
                            liveOnSelectOpening.value(hit?.opening?.id)
                        }
                    }
                }
            },
    ) {
        val padding = SheetMargin.toPx()
        val transform = planTransform(
            canvas = Size(size.width, size.height),
            world = world,
            viewport = viewport,
            padding = padding,
        )
        val topLeft = transform.toPx(com.planmeasure.plans.PlanPoint(0.0, 0.0))
        val bottomRight = transform.toPx(
            com.planmeasure.plans.PlanPoint(face.lengthMm, face.heightMm),
        )
        val wallRect = Path().apply {
            moveTo(topLeft.x, topLeft.y)
            lineTo(bottomRight.x, topLeft.y)
            lineTo(bottomRight.x, bottomRight.y)
            lineTo(topLeft.x, bottomRight.y)
            close()
        }
        drawPath(wallRect, color = colors.surfaceVariant)
        drawPath(wallRect, color = colors.outline, style = Stroke(width = 1.5f.dp.toPx()))

        rects.forEach { rect ->
            val path = openingPath(rect, face, transform)
            val selected = rect.opening.id == selectedOpeningId
            val invalid = rect.opening.id in invalidIds
            val fill = when {
                invalid -> colors.errorContainer
                selected -> colors.primary.copy(alpha = 0.35f)
                else -> colors.surface
            }
            drawPath(path, color = fill)
            drawPath(
                path = path,
                color = if (invalid) colors.error else if (selected) colors.primary else colors.outline,
                style = Stroke(width = if (selected) 3.dp.toPx() else 1.5f.dp.toPx()),
            )
            drawCenteredLabel(
                layout = labels[rect.opening.id],
                center = transform.toPx(
                    com.planmeasure.plans.PlanPoint(
                        rect.offsetMm + rect.widthMm / 2.0,
                        face.heightMm - rect.bottomMm - rect.heightMm / 2.0,
                    ),
                ),
                color = if (invalid) colors.onErrorContainer else colors.onSurface,
            )
            if (selected) {
                labels["position-${rect.opening.id}"]?.let { layout ->
                    val bottomLeft = transform.toPx(
                        com.planmeasure.plans.PlanPoint(
                            rect.offsetMm,
                            face.heightMm - rect.bottomMm,
                        ),
                    )
                    val maxX = (size.width - layout.size.width - 2.dp.toPx())
                        .coerceAtLeast(2.dp.toPx())
                    val maxY = (size.height - layout.size.height - 2.dp.toPx())
                        .coerceAtLeast(2.dp.toPx())
                    drawText(
                        textLayoutResult = layout,
                        topLeft = Offset(
                            x = bottomLeft.x.coerceIn(2.dp.toPx(), maxX),
                            y = (bottomLeft.y + 4.dp.toPx()).coerceAtMost(maxY),
                        ),
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }

        labels["wall-length"]?.let { layout ->
            drawText(
                textLayoutResult = layout,
                topLeft = Offset(
                    x = (topLeft.x + bottomRight.x - layout.size.width) / 2f,
                    y = (topLeft.y - layout.size.height - 4.dp.toPx()).coerceAtLeast(2.dp.toPx()),
                ),
                color = colors.onSurfaceVariant,
            )
        }
        labels["wall-height"]?.let { layout ->
            drawText(
                textLayoutResult = layout,
                topLeft = Offset(
                    x = (bottomRight.x + 6.dp.toPx()).coerceAtMost(
                        size.width - layout.size.width - 2.dp.toPx(),
                    ),
                    y = (topLeft.y + bottomRight.y - layout.size.height) / 2f,
                ),
                color = colors.onSurfaceVariant,
            )
        }
    }
}

private fun openingPath(
    rect: Plan3dOpeningRect,
    face: Plan3dFace,
    transform: com.planmeasure.ui.plans.WorldTransform,
): Path {
    val left = rect.offsetMm
    val top = face.heightMm - rect.bottomMm - rect.heightMm
    val right = left + rect.widthMm
    val bottom = top + rect.heightMm
    val a = transform.toPx(com.planmeasure.plans.PlanPoint(left, top))
    val b = transform.toPx(com.planmeasure.plans.PlanPoint(right, bottom))
    return Path().apply {
        moveTo(a.x, a.y)
        lineTo(b.x, a.y)
        lineTo(b.x, b.y)
        lineTo(a.x, b.y)
        close()
    }
}

private fun DrawScope.drawCenteredLabel(
    layout: TextLayoutResult?,
    center: Offset,
    color: androidx.compose.ui.graphics.Color,
) {
    if (layout == null) return
    drawText(
        textLayoutResult = layout,
        topLeft = Offset(
            x = center.x - layout.size.width / 2f,
            y = center.y - layout.size.height / 2f,
        ),
        color = color,
    )
}
