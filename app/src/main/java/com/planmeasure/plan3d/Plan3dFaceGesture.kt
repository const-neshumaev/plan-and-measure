package com.planmeasure.plan3d

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A rectangle on a wall face in local millimeters: from the start of the edge and from the floor. */
data class Plan3dOpeningBox(
    val offsetMm: Double,
    val bottomMm: Double,
    val widthMm: Double,
    val heightMm: Double,
) {
    val rightMm: Double get() = offsetMm + widthMm
    val topMm: Double get() = bottomMm + heightMm
    val centerOffsetMm: Double get() = offsetMm + widthMm / 2.0
    val centerBottomMm: Double get() = bottomMm + heightMm / 2.0
}

/** What a one-finger drag on the selected opening manipulates. */
enum class Plan3dOpeningGrip { BODY, START_BOTTOM, START_TOP, END_BOTTOM, END_TOP }

/**
 * Pure gesture math of the flat wall face (ADR 0035).
 *
 * Coordinates are local millimeters from the start of the edge and from the floor. Every operation
 * keeps the opening a rectangle, inside the face and no smaller than [MIN_SIZE_MM]. The finger is
 * coarse, so positions and sizes snap to [GRID_STEP_MM] and to the face edges within the caller's
 * screen threshold. Exact values are entered in the card.
 */
object Plan3dFaceGesture {

    /** Smallest opening the gestures may produce, in millimeters. */
    const val MIN_SIZE_MM = 100.0

    /** Step of the coarse finger grid, in millimeters. */
    const val GRID_STEP_MM = 10.0

    fun boxOf(rect: Plan3dOpeningRect): Plan3dOpeningBox = Plan3dOpeningBox(
        offsetMm = rect.offsetMm,
        bottomMm = rect.bottomMm,
        widthMm = rect.widthMm,
        heightMm = rect.heightMm,
    )

    /** Default opening of [kind] centred on [centerOffsetMm], already clamped to the face. */
    fun defaultBox(
        face: Plan3dFace,
        kind: Plan3dOpeningKind,
        centerOffsetMm: Double,
    ): Plan3dOpeningBox {
        val opening = Plan3dGeometry.defaultOpening(face, kind, "gesture", centerOffsetMm)
        return Plan3dOpeningBox(
            offsetMm = opening.offsetMm.toDoubleOrNull() ?: 0.0,
            bottomMm = opening.bottomMm.toDoubleOrNull() ?: 0.0,
            widthMm = opening.widthMm.toDoubleOrNull() ?: 0.0,
            heightMm = opening.heightMm.toDoubleOrNull() ?: 0.0,
        )
    }

    /** Moves the whole rectangle by [dxMm], [dyMm] and keeps it inside the face. */
    fun move(
        box: Plan3dOpeningBox,
        dxMm: Double,
        dyMm: Double,
        faceLengthMm: Double,
        faceHeightMm: Double,
        snapDistanceMm: Double,
    ): Plan3dOpeningBox {
        val maxOffset = (faceLengthMm - box.widthMm).coerceIn(0.0, faceLengthMm)
        val maxBottom = (faceHeightMm - box.heightMm).coerceIn(0.0, faceHeightMm)
        val offset = snap(
            raw = (box.offsetMm + dxMm).coerceIn(0.0, maxOffset),
            snapDistanceMm = snapDistanceMm,
            edges = doubleArrayOf(0.0, maxOffset),
        ).coerceIn(0.0, maxOffset)
        val bottom = snap(
            raw = (box.bottomMm + dyMm).coerceIn(0.0, maxBottom),
            snapDistanceMm = snapDistanceMm,
            edges = doubleArrayOf(0.0, maxBottom),
        ).coerceIn(0.0, maxBottom)
        return box.copy(offsetMm = offset, bottomMm = bottom)
    }

    /**
     * Drags one corner to [targetOffsetMm] and [targetBottomMm]; the opposite corner stays fixed.
     *
     * [Plan3dOpeningGrip.BODY] is not a resize and is ignored.
     */
    fun resize(
        box: Plan3dOpeningBox,
        grip: Plan3dOpeningGrip,
        targetOffsetMm: Double,
        targetBottomMm: Double,
        faceLengthMm: Double,
        faceHeightMm: Double,
        snapDistanceMm: Double,
    ): Plan3dOpeningBox {
        if (grip == Plan3dOpeningGrip.BODY) return box
        val minWidth = minOf(MIN_SIZE_MM, faceLengthMm, box.widthMm)
        val minHeight = minOf(MIN_SIZE_MM, faceHeightMm, box.heightMm)
        val movesStart = grip == Plan3dOpeningGrip.START_BOTTOM ||
            grip == Plan3dOpeningGrip.START_TOP
        val movesBottom = grip == Plan3dOpeningGrip.START_BOTTOM ||
            grip == Plan3dOpeningGrip.END_BOTTOM

        val left: Double
        val right: Double
        if (movesStart) {
            val limit = (box.rightMm - minWidth).coerceIn(0.0, faceLengthMm)
            left = snap(
                raw = targetOffsetMm.coerceIn(0.0, limit),
                snapDistanceMm = snapDistanceMm,
                edges = doubleArrayOf(0.0),
            ).coerceIn(0.0, limit)
            right = box.rightMm
        } else {
            val limit = (box.offsetMm + minWidth).coerceAtMost(faceLengthMm)
            right = snap(
                raw = targetOffsetMm.coerceIn(limit, faceLengthMm),
                snapDistanceMm = snapDistanceMm,
                edges = doubleArrayOf(faceLengthMm),
            ).coerceIn(limit, faceLengthMm)
            left = box.offsetMm
        }

        val bottom: Double
        val top: Double
        if (movesBottom) {
            val limit = (box.topMm - minHeight).coerceIn(0.0, faceHeightMm)
            bottom = snap(
                raw = targetBottomMm.coerceIn(0.0, limit),
                snapDistanceMm = snapDistanceMm,
                edges = doubleArrayOf(0.0),
            ).coerceIn(0.0, limit)
            top = box.topMm
        } else {
            val limit = (box.bottomMm + minHeight).coerceAtMost(faceHeightMm)
            top = snap(
                raw = targetBottomMm.coerceIn(limit, faceHeightMm),
                snapDistanceMm = snapDistanceMm,
                edges = doubleArrayOf(faceHeightMm),
            ).coerceIn(limit, faceHeightMm)
            bottom = box.bottomMm
        }

        return Plan3dOpeningBox(
            offsetMm = left,
            bottomMm = bottom,
            widthMm = right - left,
            heightMm = top - bottom,
        )
    }

    /** Rectangle drawn from [anchor] to [current], both local millimeters. */
    fun draw(
        anchorOffsetMm: Double,
        anchorBottomMm: Double,
        currentOffsetMm: Double,
        currentBottomMm: Double,
        faceLengthMm: Double,
        faceHeightMm: Double,
        snapDistanceMm: Double,
    ): Plan3dOpeningBox {
        val anchorX = snap(
            raw = anchorOffsetMm.coerceIn(0.0, faceLengthMm),
            snapDistanceMm = snapDistanceMm,
            edges = doubleArrayOf(0.0, faceLengthMm),
        ).coerceIn(0.0, faceLengthMm)
        val anchorY = snap(
            raw = anchorBottomMm.coerceIn(0.0, faceHeightMm),
            snapDistanceMm = snapDistanceMm,
            edges = doubleArrayOf(0.0, faceHeightMm),
        ).coerceIn(0.0, faceHeightMm)
        val currentX = snap(
            raw = currentOffsetMm.coerceIn(0.0, faceLengthMm),
            snapDistanceMm = snapDistanceMm,
            edges = doubleArrayOf(0.0, faceLengthMm),
        ).coerceIn(0.0, faceLengthMm)
        val currentY = snap(
            raw = currentBottomMm.coerceIn(0.0, faceHeightMm),
            snapDistanceMm = snapDistanceMm,
            edges = doubleArrayOf(0.0, faceHeightMm),
        ).coerceIn(0.0, faceHeightMm)
        val left = min(anchorX, currentX)
        val right = max(anchorX, currentX)
        val bottom = min(anchorY, currentY)
        val top = max(anchorY, currentY)
        return Plan3dOpeningBox(
            offsetMm = left,
            bottomMm = bottom,
            widthMm = right - left,
            heightMm = top - bottom,
        )
    }

    /** Whether a drawn rectangle is large enough to be an opening instead of a tap. */
    fun isDrawn(
        box: Plan3dOpeningBox,
        faceLengthMm: Double,
        faceHeightMm: Double,
    ): Boolean = box.widthMm >= minOf(MIN_SIZE_MM, faceLengthMm) &&
        box.heightMm >= minOf(MIN_SIZE_MM, faceHeightMm)

    /**
     * Left and right edges of [box] on the face screen, in face millimeters.
     *
     * A face seen from the inside is mirrored, so both edges are flipped: flipping only the start
     * would shift the rectangle by its own width (ADR 0034).
     */
    fun displayedSpan(
        box: Plan3dOpeningBox,
        faceLengthMm: Double,
        mirrored: Boolean,
    ): Pair<Double, Double> {
        val start = if (mirrored) faceLengthMm - box.offsetMm else box.offsetMm
        val end = if (mirrored) faceLengthMm - box.rightMm else box.rightMm
        return minOf(start, end) to maxOf(start, end)
    }

    /** Grip under a local point, or `null` when the point is away from every corner. */
    fun gripAt(
        box: Plan3dOpeningBox,
        offsetMm: Double,
        bottomMm: Double,
        radiusMm: Double,
    ): Plan3dOpeningGrip? {
        val startBottom = Offset2(box.offsetMm, box.bottomMm)
        val startTop = Offset2(box.offsetMm, box.topMm)
        val endBottom = Offset2(box.rightMm, box.bottomMm)
        val endTop = Offset2(box.rightMm, box.topMm)
        return listOf(
            Plan3dOpeningGrip.START_BOTTOM to startBottom,
            Plan3dOpeningGrip.START_TOP to startTop,
            Plan3dOpeningGrip.END_BOTTOM to endBottom,
            Plan3dOpeningGrip.END_TOP to endTop,
        )
            .map { (grip, point) -> grip to hypot(offsetMm - point.x, bottomMm - point.y) }
            .filter { it.second <= radiusMm }
            .minByOrNull { it.second }
            ?.first
    }

    private data class Offset2(val x: Double, val y: Double)

    private fun snap(
        raw: Double,
        snapDistanceMm: Double,
        edges: DoubleArray,
    ): Double {
        val nearest = edges.minByOrNull { abs(raw - it) } ?: return snapToGrid(raw)
        if (abs(raw - nearest) <= snapDistanceMm) return nearest
        return snapToGrid(raw)
    }

    private fun snapToGrid(value: Double): Double =
        (value / GRID_STEP_MM).roundToInt() * GRID_STEP_MM
}
