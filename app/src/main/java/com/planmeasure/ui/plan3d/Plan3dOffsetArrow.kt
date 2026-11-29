package com.planmeasure.ui.plan3d

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.sqrt

/**
 * Draws the direction of the "offset from the start" axis along a wall.
 *
 * The dot marks the start of the wall and the head points to the growing offset. The same arrow is
 * drawn in the 3D view and in the flat face editor, so the user does not have to guess which side
 * of the wall is its left one when the model is seen from the other side (ADR 0034).
 */
internal fun DrawScope.drawPlan3dOffsetArrow(
    start: Offset,
    end: Offset,
    color: Color,
    strokeWidth: Float,
) {
    val dx = end.x - start.x
    val dy = end.y - start.y
    val length = sqrt(dx * dx + dy * dy)
    if (length < strokeWidth * 2f) return
    val unitX = dx / length
    val unitY = dy / length
    val headLength = (strokeWidth * 4f).coerceAtMost(length * 0.5f)
    val headWidth = headLength * 0.55f
    val baseX = end.x - unitX * headLength
    val baseY = end.y - unitY * headLength

    drawLine(color, start, end, strokeWidth, StrokeCap.Round)
    drawLine(
        color,
        end,
        Offset(baseX - unitY * headWidth, baseY + unitX * headWidth),
        strokeWidth,
        StrokeCap.Round,
    )
    drawLine(
        color,
        end,
        Offset(baseX + unitY * headWidth, baseY - unitX * headWidth),
        strokeWidth,
        StrokeCap.Round,
    )
    drawCircle(color, radius = strokeWidth * 1.3f, center = start)
}
