package com.planmeasure.plan3d

import kotlin.math.hypot

/** A dimension of one opening that a tap on its label edits (ADR 0036). */
enum class Plan3dOpeningDimension { WIDTH, HEIGHT, OFFSET, BOTTOM }

/** Size of a dimension label on the face canvas, in pixels. */
data class Plan3dLabelSize(val widthPx: Float, val heightPx: Float)

/** A label rectangle on the face canvas, in pixels. */
data class Plan3dLabelRect(
    val leftPx: Float,
    val topPx: Float,
    val widthPx: Float,
    val heightPx: Float,
) {
    val centerXPx: Float get() = leftPx + widthPx / 2f
    val centerYPx: Float get() = topPx + heightPx / 2f

    /** Whether [xPx], [yPx] fall into the rectangle grown by [tolerancePx] on every side. */
    fun contains(xPx: Float, yPx: Float, tolerancePx: Float): Boolean =
        xPx >= leftPx - tolerancePx &&
            xPx <= leftPx + widthPx + tolerancePx &&
            yPx >= topPx - tolerancePx &&
            yPx <= topPx + heightPx + tolerancePx
}

/** A dashed dimension line and its label on the face canvas, in pixels. */
data class Plan3dDimensionFigure(
    val dimension: Plan3dOpeningDimension,
    val startXPx: Float,
    val startYPx: Float,
    val endXPx: Float,
    val endYPx: Float,
    val label: Plan3dLabelRect,
) {
    val isHorizontal: Boolean get() = startYPx == endYPx

    val lengthPx: Float get() = hypot(endXPx - startXPx, endYPx - startYPx)
}

/**
 * Placement of the four dimension labels of the selected opening on the face canvas.
 *
 * The pieces are pure so that drawing and hit testing use one source of truth: both call [figures]
 * with the same transform and get the same rectangles. Width is measured above the opening and
 * height beside it; when the face leaves no room outside, the line moves inside the opening, so a
 * label never leaves the canvas on its own. Offset and floor dimensions stay where ADR 0035 put
 * them — outside the opening on its start side.
 */
object Plan3dDimensionLayout {

    fun figures(
        box: Plan3dOpeningBox,
        faceLengthMm: Double,
        faceHeightMm: Double,
        mirrored: Boolean,
        scalePxPerMm: Float,
        originXPx: Float,
        originYPx: Float,
        gapPx: Float,
        labelGapPx: Float,
        canvasWidthPx: Float,
        canvasHeightPx: Float,
        sizeOf: (Plan3dOpeningDimension) -> Plan3dLabelSize,
    ): Map<Plan3dOpeningDimension, Plan3dDimensionFigure> {
        if (scalePxPerMm <= 0f || canvasWidthPx <= 0f || canvasHeightPx <= 0f) return emptyMap()

        fun x(localMm: Double): Float =
            originXPx + (if (mirrored) faceLengthMm - localMm else localMm).toFloat() * scalePxPerMm

        fun y(bottomMm: Double): Float =
            originYPx + (faceHeightMm - bottomMm).toFloat() * scalePxPerMm

        fun label(leftPx: Float, topPx: Float, size: Plan3dLabelSize): Plan3dLabelRect {
            val maxLeft = (canvasWidthPx - size.widthPx).coerceAtLeast(0f)
            val maxTop = (canvasHeightPx - size.heightPx).coerceAtLeast(0f)
            return Plan3dLabelRect(
                leftPx = leftPx.coerceIn(0f, maxLeft),
                topPx = topPx.coerceIn(0f, maxTop),
                widthPx = size.widthPx,
                heightPx = size.heightPx,
            )
        }

        val startX = x(box.offsetMm)
        val endX = x(box.rightMm)
        val left = minOf(startX, endX)
        val right = maxOf(startX, endX)
        val top = y(box.topMm)
        val bottom = y(box.bottomMm)
        val floor = y(0.0)
        val wallStart = x(0.0)
        val gapMm = gapPx / scalePxPerMm

        val widthSize = sizeOf(Plan3dOpeningDimension.WIDTH)
        val widthAbove = top - gapPx >= 0f
        val widthLineY = if (widthAbove) top - gapPx else (top + gapPx).coerceAtMost(bottom)
        val widthLabelTop = if (widthAbove) {
            widthLineY - labelGapPx - widthSize.heightPx
        } else {
            widthLineY + labelGapPx
        }
        val widthFigure = Plan3dDimensionFigure(
            dimension = Plan3dOpeningDimension.WIDTH,
            startXPx = left,
            startYPx = widthLineY,
            endXPx = right,
            endYPx = widthLineY,
            label = label(
                leftPx = (left + right) / 2f - widthSize.widthPx / 2f,
                topPx = widthLabelTop,
                size = widthSize,
            ),
        )

        val heightSize = sizeOf(Plan3dOpeningDimension.HEIGHT)
        val heightOnRight = right + gapPx <= canvasWidthPx
        val heightLineX = if (heightOnRight) right + gapPx else (right - gapPx).coerceAtLeast(left)
        val heightLabelLeft = if (heightOnRight) {
            heightLineX + labelGapPx
        } else {
            heightLineX - labelGapPx - heightSize.widthPx
        }
        val heightFigure = Plan3dDimensionFigure(
            dimension = Plan3dOpeningDimension.HEIGHT,
            startXPx = heightLineX,
            startYPx = top,
            endXPx = heightLineX,
            endYPx = bottom,
            label = label(
                leftPx = heightLabelLeft,
                topPx = (top + bottom) / 2f - heightSize.heightPx / 2f,
                size = heightSize,
            ),
        )

        val offsetSize = sizeOf(Plan3dOpeningDimension.OFFSET)
        val offsetLineY = y((box.bottomMm - gapMm).coerceIn(0.0, faceHeightMm))
        val offsetStart = minOf(wallStart, startX)
        val offsetEnd = maxOf(wallStart, startX)
        val offsetFigure = Plan3dDimensionFigure(
            dimension = Plan3dOpeningDimension.OFFSET,
            startXPx = offsetStart,
            startYPx = offsetLineY,
            endXPx = offsetEnd,
            endYPx = offsetLineY,
            label = label(
                leftPx = (offsetStart + offsetEnd) / 2f - offsetSize.widthPx / 2f,
                topPx = offsetLineY - labelGapPx - offsetSize.heightPx,
                size = offsetSize,
            ),
        )

        val bottomSize = sizeOf(Plan3dOpeningDimension.BOTTOM)
        val bottomLineX = x((box.offsetMm - gapMm).coerceIn(0.0, faceLengthMm))
        val bottomLabelLeft = if (mirrored) {
            bottomLineX + labelGapPx
        } else {
            bottomLineX - labelGapPx - bottomSize.widthPx
        }
        val bottomFigure = Plan3dDimensionFigure(
            dimension = Plan3dOpeningDimension.BOTTOM,
            startXPx = bottomLineX,
            startYPx = bottom,
            endXPx = bottomLineX,
            endYPx = floor,
            label = label(
                leftPx = bottomLabelLeft,
                topPx = (bottom + floor) / 2f - bottomSize.heightPx / 2f,
                size = bottomSize,
            ),
        )

        return mapOf(
            Plan3dOpeningDimension.WIDTH to widthFigure,
            Plan3dOpeningDimension.HEIGHT to heightFigure,
            Plan3dOpeningDimension.OFFSET to offsetFigure,
            Plan3dOpeningDimension.BOTTOM to bottomFigure,
        )
    }

    /**
     * The dimension whose label is under the point, or `null` when the point misses every label.
     *
     * The nearest label wins when two of them overlap: the user aims at a word, not at a geometry.
     */
    fun hit(
        figures: Map<Plan3dOpeningDimension, Plan3dDimensionFigure>,
        xPx: Float,
        yPx: Float,
        tolerancePx: Float,
    ): Plan3dOpeningDimension? = figures.values
        .filter { it.label.contains(xPx, yPx, tolerancePx) }
        .minByOrNull { hypot(it.label.centerXPx - xPx, it.label.centerYPx - yPx) }
        ?.dimension
}
