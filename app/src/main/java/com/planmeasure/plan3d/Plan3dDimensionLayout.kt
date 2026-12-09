package com.planmeasure.plan3d

import kotlin.math.hypot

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

/**
 * A number of an opening on the face canvas, in pixels.
 *
 * [startXPx], [startYPx], [endXPx], [endYPx] are the side it belongs to: the opening edge for a
 * measured side, the dashed binding line for a binding. Only bindings draw that line ([leader]);
 * a side measurement is a label next to its edge, as on a plan (ADR 0037). An unmeasured side that
 * is shown while the opening is selected is a [placeholder]: an empty marker instead of a number.
 */
data class Plan3dDimensionFigure(
    val dimension: Plan3dOpeningDimension,
    val startXPx: Float,
    val startYPx: Float,
    val endXPx: Float,
    val endYPx: Float,
    val label: Plan3dLabelRect,
    val leader: Boolean,
    val placeholder: Boolean = false,
) {
    val isHorizontal: Boolean get() = startYPx == endYPx

    val lengthPx: Float get() = hypot(endXPx - startXPx, endYPx - startYPx)

    /** Distance from the point to the line of the figure, used to tap a dashed binding leader. */
    fun distanceTo(xPx: Float, yPx: Float): Float =
        segmentDistance(xPx, yPx, startXPx, startYPx, endXPx, endYPx)
}

/** A side edge under the finger, with the distance from the touch point in pixels. */
data class Plan3dSideHit(
    val dimension: Plan3dOpeningDimension,
    val distancePx: Float,
)

/**
 * Placement of the dimensions of an opening on the face canvas.
 *
 * The four measured sides sit next to their own edges, like dimension labels of a plan: width above
 * the top edge and below the bottom one, height beside the left and right edges. Nothing is drawn
 * between the label and the edge, and the label never leaves the canvas. An opening that has been
 * panned wholly out of view shows no labels at all: clamping an off-screen opening's label to the
 * canvas edge would leave its numbers floating over an empty part of the wall.
 *
 * Only sides in [measuredSides] get a label. With [showUnmeasured] the rest get a small empty marker
 * of [placeholderSize], so a selected opening still shows which of its sides have been measured.
 *
 * The two bindings go straight to the bottom-start vertex of the opening: the offset runs from the
 * start of the wall at that vertex's height, the sill runs from the floor at its side. They keep
 * dashed lines and a different colour, because they are not sides of the opening (ADR 0050).
 *
 * The pieces are pure so that drawing and hit testing use one source of truth: both call [figures]
 * with the same transform and get the same rectangles.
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
        labelGapPx: Float,
        canvasWidthPx: Float,
        canvasHeightPx: Float,
        includeBindings: Boolean,
        measuredSides: Set<Plan3dOpeningDimension>,
        showUnmeasured: Boolean,
        placeholderSize: Plan3dLabelSize,
        sizeOf: (Plan3dOpeningDimension) -> Plan3dLabelSize,
    ): Map<Plan3dOpeningDimension, Plan3dDimensionFigure> {
        if (scalePxPerMm <= 0f || canvasWidthPx <= 0f || canvasHeightPx <= 0f) return emptyMap()

        val screen = screenBox(
            box = box,
            faceLengthMm = faceLengthMm,
            faceHeightMm = faceHeightMm,
            mirrored = mirrored,
            scalePxPerMm = scalePxPerMm,
            originXPx = originXPx,
            originYPx = originYPx,
        )
        // Labels belong to the opening: when it is panned off the canvas, hiding them is clearer
        // than pinning them to the screen border, where they would read as a neighbour's numbers.
        val visible = screen.rightPx >= 0f &&
            screen.leftPx <= canvasWidthPx &&
            screen.bottomPx >= 0f &&
            screen.topPx <= canvasHeightPx
        if (!visible) return emptyMap()

        fun label(centerXPx: Float, centerYPx: Float, size: Plan3dLabelSize): Plan3dLabelRect {
            val maxLeft = (canvasWidthPx - size.widthPx).coerceAtLeast(0f)
            val maxTop = (canvasHeightPx - size.heightPx).coerceAtLeast(0f)
            return Plan3dLabelRect(
                leftPx = (centerXPx - size.widthPx / 2f).coerceIn(0f, maxLeft),
                topPx = (centerYPx - size.heightPx / 2f).coerceIn(0f, maxTop),
                widthPx = size.widthPx,
                heightPx = size.heightPx,
            )
        }

        fun sideSize(dimension: Plan3dOpeningDimension): Plan3dLabelSize? =
            when {
                dimension in measuredSides -> sizeOf(dimension)
                showUnmeasured -> placeholderSize
                else -> null
            }

        val figures = LinkedHashMap<Plan3dOpeningDimension, Plan3dDimensionFigure>()

        sideSize(Plan3dOpeningDimension.TOP)?.let { topSize ->
            val topCenter = if (screen.topPx - labelGapPx - topSize.heightPx >= 0f) {
                screen.topPx - labelGapPx - topSize.heightPx / 2f
            } else {
                screen.topPx + labelGapPx + topSize.heightPx / 2f
            }
            figures[Plan3dOpeningDimension.TOP] = Plan3dDimensionFigure(
                dimension = Plan3dOpeningDimension.TOP,
                startXPx = screen.leftPx,
                startYPx = screen.topPx,
                endXPx = screen.rightPx,
                endYPx = screen.topPx,
                label = label(
                    centerXPx = (screen.leftPx + screen.rightPx) / 2f,
                    centerYPx = topCenter,
                    size = topSize,
                ),
                leader = false,
                placeholder = Plan3dOpeningDimension.TOP !in measuredSides,
            )
        }

        sideSize(Plan3dOpeningDimension.BOTTOM)?.let { bottomSize ->
            val bottomCenter = if (screen.bottomPx + labelGapPx + bottomSize.heightPx <= canvasHeightPx) {
                screen.bottomPx + labelGapPx + bottomSize.heightPx / 2f
            } else {
                screen.bottomPx - labelGapPx - bottomSize.heightPx / 2f
            }
            figures[Plan3dOpeningDimension.BOTTOM] = Plan3dDimensionFigure(
                dimension = Plan3dOpeningDimension.BOTTOM,
                startXPx = screen.leftPx,
                startYPx = screen.bottomPx,
                endXPx = screen.rightPx,
                endYPx = screen.bottomPx,
                label = label(
                    centerXPx = (screen.leftPx + screen.rightPx) / 2f,
                    centerYPx = bottomCenter,
                    size = bottomSize,
                ),
                leader = false,
                placeholder = Plan3dOpeningDimension.BOTTOM !in measuredSides,
            )
        }

        sideSize(Plan3dOpeningDimension.LEFT)?.let { leftSize ->
            val leftOutward = if (screen.startXPx <= screen.endXPx) -1f else 1f
            var leftCenter = screen.startXPx + leftOutward * (labelGapPx + leftSize.widthPx / 2f)
            if (leftCenter - leftSize.widthPx / 2f < 0f ||
                leftCenter + leftSize.widthPx / 2f > canvasWidthPx
            ) {
                leftCenter = screen.startXPx - leftOutward * (labelGapPx + leftSize.widthPx / 2f)
            }
            figures[Plan3dOpeningDimension.LEFT] = Plan3dDimensionFigure(
                dimension = Plan3dOpeningDimension.LEFT,
                startXPx = screen.startXPx,
                startYPx = screen.topPx,
                endXPx = screen.startXPx,
                endYPx = screen.bottomPx,
                label = label(
                    centerXPx = leftCenter,
                    centerYPx = (screen.topPx + screen.bottomPx) / 2f,
                    size = leftSize,
                ),
                leader = false,
                placeholder = Plan3dOpeningDimension.LEFT !in measuredSides,
            )
        }

        sideSize(Plan3dOpeningDimension.RIGHT)?.let { rightSize ->
            val rightOutward = if (screen.endXPx >= screen.startXPx) 1f else -1f
            var rightCenter = screen.endXPx + rightOutward * (labelGapPx + rightSize.widthPx / 2f)
            if (rightCenter - rightSize.widthPx / 2f < 0f ||
                rightCenter + rightSize.widthPx / 2f > canvasWidthPx
            ) {
                rightCenter = screen.endXPx - rightOutward * (labelGapPx + rightSize.widthPx / 2f)
            }
            figures[Plan3dOpeningDimension.RIGHT] = Plan3dDimensionFigure(
                dimension = Plan3dOpeningDimension.RIGHT,
                startXPx = screen.endXPx,
                startYPx = screen.topPx,
                endXPx = screen.endXPx,
                endYPx = screen.bottomPx,
                label = label(
                    centerXPx = rightCenter,
                    centerYPx = (screen.topPx + screen.bottomPx) / 2f,
                    size = rightSize,
                ),
                leader = false,
                placeholder = Plan3dOpeningDimension.RIGHT !in measuredSides,
            )
        }

        if (!includeBindings) return figures

        val offsetStartX = screen.startWallPx
        val openingStartX = screen.startXPx
        val offsetSize = sizeOf(Plan3dOpeningDimension.OFFSET)
        figures[Plan3dOpeningDimension.OFFSET] = Plan3dDimensionFigure(
            dimension = Plan3dOpeningDimension.OFFSET,
            startXPx = offsetStartX,
            startYPx = screen.bottomPx,
            endXPx = openingStartX,
            endYPx = screen.bottomPx,
            label = label(
                centerXPx = (offsetStartX + openingStartX) / 2f,
                centerYPx = screen.bottomPx - labelGapPx - offsetSize.heightPx / 2f,
                size = offsetSize,
            ),
            leader = true,
        )

        val sillSize = sizeOf(Plan3dOpeningDimension.SILL)
        val sillLineX = openingStartX
        val sillLabelCenter = if (mirrored) {
            sillLineX + labelGapPx + sillSize.widthPx / 2f
        } else {
            sillLineX - labelGapPx - sillSize.widthPx / 2f
        }
        figures[Plan3dOpeningDimension.SILL] = Plan3dDimensionFigure(
            dimension = Plan3dOpeningDimension.SILL,
            startXPx = sillLineX,
            startYPx = screen.bottomPx,
            endXPx = sillLineX,
            endYPx = screen.floorPx,
            label = label(
                centerXPx = sillLabelCenter,
                centerYPx = (screen.bottomPx + screen.floorPx) / 2f,
                size = sillSize,
            ),
            leader = true,
        )

        return figures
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

    /**
     * The side edge under the point, or `null` when the point misses every edge.
     *
     * This is what makes a tap on an edge open the input of that side, the way a tap on a wall
     * opens the dimension card of a plan (ADR 0037).
     */
    fun sideAt(
        box: Plan3dOpeningBox,
        faceLengthMm: Double,
        faceHeightMm: Double,
        mirrored: Boolean,
        scalePxPerMm: Float,
        originXPx: Float,
        originYPx: Float,
        xPx: Float,
        yPx: Float,
        tolerancePx: Float,
    ): Plan3dSideHit? {
        if (scalePxPerMm <= 0f) return null
        val screen = screenBox(
            box = box,
            faceLengthMm = faceLengthMm,
            faceHeightMm = faceHeightMm,
            mirrored = mirrored,
            scalePxPerMm = scalePxPerMm,
            originXPx = originXPx,
            originYPx = originYPx,
        )
        val sides = listOf(
            Plan3dOpeningDimension.TOP to ScreenSegment(
                screen.leftPx,
                screen.topPx,
                screen.rightPx,
                screen.topPx,
            ),
            Plan3dOpeningDimension.BOTTOM to ScreenSegment(
                screen.leftPx,
                screen.bottomPx,
                screen.rightPx,
                screen.bottomPx,
            ),
            Plan3dOpeningDimension.LEFT to ScreenSegment(
                screen.startXPx,
                screen.topPx,
                screen.startXPx,
                screen.bottomPx,
            ),
            Plan3dOpeningDimension.RIGHT to ScreenSegment(
                screen.endXPx,
                screen.topPx,
                screen.endXPx,
                screen.bottomPx,
            ),
        )
        return sides
            .map { (dimension, segment) ->
                Plan3dSideHit(dimension, segment.distance(xPx, yPx))
            }
            .filter { it.distancePx <= tolerancePx }
            .minByOrNull { it.distancePx }
    }
}

/** Screen rectangle of one opening; [startXPx] is the local start side, [endXPx] the local end. */
private class ScreenBox(
    val leftPx: Float,
    val rightPx: Float,
    val topPx: Float,
    val bottomPx: Float,
    val startXPx: Float,
    val endXPx: Float,
    val startWallPx: Float,
    val floorPx: Float,
)

private fun screenBox(
    box: Plan3dOpeningBox,
    faceLengthMm: Double,
    faceHeightMm: Double,
    mirrored: Boolean,
    scalePxPerMm: Float,
    originXPx: Float,
    originYPx: Float,
): ScreenBox {
    fun x(localMm: Double): Float =
        originXPx + (if (mirrored) faceLengthMm - localMm else localMm).toFloat() * scalePxPerMm

    fun y(bottomMm: Double): Float =
        originYPx + (faceHeightMm - bottomMm).toFloat() * scalePxPerMm

    val startX = x(box.offsetMm)
    val endX = x(box.rightMm)
    return ScreenBox(
        leftPx = minOf(startX, endX),
        rightPx = maxOf(startX, endX),
        topPx = y(box.topMm),
        bottomPx = y(box.bottomMm),
        startXPx = startX,
        endXPx = endX,
        startWallPx = x(0.0),
        floorPx = y(0.0),
    )
}

private class ScreenSegment(
    val ax: Float,
    val ay: Float,
    val bx: Float,
    val by: Float,
) {
    fun distance(x: Float, y: Float): Float = segmentDistance(x, y, ax, ay, bx, by)
}

/** Distance in pixels from the point to the segment, clamped to its ends. */
private fun segmentDistance(
    x: Float,
    y: Float,
    ax: Float,
    ay: Float,
    bx: Float,
    by: Float,
): Float {
    val dx = bx - ax
    val dy = by - ay
    val lengthSquared = dx * dx + dy * dy
    if (lengthSquared <= 0f) return hypot(x - ax, y - ay)
    val t = (((x - ax) * dx + (y - ay) * dy) / lengthSquared).coerceIn(0f, 1f)
    return hypot(x - (ax + t * dx), y - (ay + t * dy))
}
