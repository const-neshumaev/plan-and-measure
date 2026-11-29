package com.planmeasure.plan3d

import com.planmeasure.plans.PlanPoint
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * One vertical wall face of the extruded base plan.
 *
 * The face is a rectangle in the plane through [start] and [end]: [lengthMm] horizontally and
 * [heightMm] vertically. Local coordinates are millimeters from the start node and from the floor,
 * which is how [Plan3dOpening] stores its position.
 */
data class Plan3dFace(
    val edgeId: String,
    val startNodeId: String,
    val endNodeId: String,
    val start: PlanPoint,
    val end: PlanPoint,
    val lengthMm: Double,
    val heightMm: Double,
) {
    /** Unit direction of the wall in the base drawing. */
    val directionX: Double
        get() = if (lengthMm <= 0.0) 0.0 else (end.x - start.x) / lengthUnits

    val directionY: Double
        get() = if (lengthMm <= 0.0) 0.0 else (end.y - start.y) / lengthUnits

    /** Length of the edge in grid units, used to map a point on the wall back to the drawing. */
    val lengthUnits: Double
        get() = hypot(end.x - start.x, end.y - start.y)
}

/** An opening with its values parsed; [problem] is set when the rectangle cannot be drawn. */
data class Plan3dOpeningRect(
    val opening: Plan3dOpening,
    val offsetMm: Double,
    val bottomMm: Double,
    val widthMm: Double,
    val heightMm: Double,
    val problem: Plan3dOpeningProblem?,
) {
    val isValid: Boolean get() = problem == null
    val areaSquareMillimeters: Double get() = widthMm * heightMm
}

/** Why an opening cannot be used as a hole. */
enum class Plan3dOpeningProblem { INVALID_VALUE, OUT_OF_BOUNDS }

/** Geometry of the extruded base plan; all functions are pure and covered by unit tests. */
object Plan3dGeometry {

    /** Tolerance of the bounds check, in millimeters. */
    private const val EPSILON = 1e-6

    /** Wall faces of the plan, in the order of the base edges. Empty until the walls are raised. */
    fun faces(document: Plan3dDocument): List<Plan3dFace> {
        if (!document.isRaised) return emptyList()
        val height = document.heightMm?.toDoubleOrNull() ?: return emptyList()
        val millimetersPerUnit = document.base.mmPerUnit?.takeIf { it > 0.0 } ?: return emptyList()
        if (!height.isFinite() || !millimetersPerUnit.isFinite()) return emptyList()
        val nodes = document.base.nodes.associateBy { it.id }
        return document.base.edges.mapNotNull { edge ->
            val start = nodes[edge.startNodeId] ?: return@mapNotNull null
            val end = nodes[edge.endNodeId] ?: return@mapNotNull null
            val lengthUnits = hypot(end.x - start.x, end.y - start.y)
            if (!lengthUnits.isFinite() || lengthUnits <= 0.0) return@mapNotNull null
            Plan3dFace(
                edgeId = edge.id,
                startNodeId = edge.startNodeId,
                endNodeId = edge.endNodeId,
                start = PlanPoint(start.x, start.y),
                end = PlanPoint(end.x, end.y),
                lengthMm = lengthUnits * millimetersPerUnit,
                heightMm = height,
            )
        }
    }

    fun face(document: Plan3dDocument, edgeId: String): Plan3dFace? =
        faces(document).firstOrNull { it.edgeId == edgeId }

    /** Openings of one wall with their values parsed and checked against the face bounds. */
    fun openingRects(document: Plan3dDocument, face: Plan3dFace): List<Plan3dOpeningRect> =
        document.openings
            .filter { it.edgeId == face.edgeId }
            .map { opening -> rect(opening, face.lengthMm, face.heightMm) }

    fun rect(opening: Plan3dOpening, faceLengthMm: Double, faceHeightMm: Double): Plan3dOpeningRect {
        val offset = opening.offsetMm.toDoubleOrNull()
        val bottom = opening.bottomMm.toDoubleOrNull()
        val width = opening.widthMm.toDoubleOrNull()
        val height = opening.heightMm.toDoubleOrNull()
        if (offset == null || bottom == null || width == null || height == null) {
            return Plan3dOpeningRect(
                opening = opening,
                offsetMm = 0.0,
                bottomMm = 0.0,
                widthMm = 0.0,
                heightMm = 0.0,
                problem = Plan3dOpeningProblem.INVALID_VALUE,
            )
        }
        val problem = when {
            !offset.isFinite() || !bottom.isFinite() ||
                !width.isFinite() || !height.isFinite() -> {
                Plan3dOpeningProblem.INVALID_VALUE
            }

            offset < 0.0 || bottom < 0.0 || width <= 0.0 || height <= 0.0 -> {
                Plan3dOpeningProblem.INVALID_VALUE
            }

            offset + width > faceLengthMm + EPSILON ||
                bottom + height > faceHeightMm + EPSILON -> Plan3dOpeningProblem.OUT_OF_BOUNDS

            else -> null
        }
        return Plan3dOpeningRect(
            opening = opening,
            offsetMm = offset,
            bottomMm = bottom,
            widthMm = width,
            heightMm = height,
            problem = problem,
        )
    }

    /**
     * Values for a new opening that fits the face.
     *
     * A door starts on the floor, a window has a sill; both are centred on the wall and shrink to
     * the face when the wall is smaller than the usual size.
     */
    fun defaultOpening(
        face: Plan3dFace,
        kind: Plan3dOpeningKind,
        id: String,
    ): Plan3dOpening {
        val width = min(defaultWidth(kind), face.lengthMm).coerceAtLeast(1.0)
        val height = min(defaultHeight(kind), face.heightMm).coerceAtLeast(1.0)
        val bottom = min(defaultBottom(kind), (face.heightMm - height).coerceAtLeast(0.0))
        val offset = ((face.lengthMm - width) / 2.0).coerceAtLeast(0.0)
        return Plan3dOpening(
            id = id,
            edgeId = face.edgeId,
            kind = kind,
            offsetMm = millimeters(offset),
            bottomMm = millimeters(bottom),
            widthMm = millimeters(width),
            heightMm = millimeters(height),
        )
    }

    /** Canonical millimeters text without a fraction for the generated defaults. */
    private fun millimeters(value: Double): String = BigDecimal.valueOf(value)
        .setScale(0, RoundingMode.HALF_UP)
        .stripTrailingZeros()
        .toPlainString()

    private fun defaultWidth(kind: Plan3dOpeningKind): Double = when (kind) {
        Plan3dOpeningKind.WINDOW -> 1400.0
        Plan3dOpeningKind.DOOR -> 900.0
        Plan3dOpeningKind.OPENING -> 1000.0
    }

    private fun defaultHeight(kind: Plan3dOpeningKind): Double = when (kind) {
        Plan3dOpeningKind.WINDOW -> 1500.0
        Plan3dOpeningKind.DOOR -> 2000.0
        Plan3dOpeningKind.OPENING -> 1000.0
    }

    private fun defaultBottom(kind: Plan3dOpeningKind): Double = when (kind) {
        Plan3dOpeningKind.WINDOW -> 900.0
        Plan3dOpeningKind.DOOR -> 0.0
        Plan3dOpeningKind.OPENING -> 0.0
    }

    /** Length of [edgeId] in millimeters, or `null` when the plan has no scale or the edge is gone. */
    fun edgeLengthMm(document: Plan3dDocument, edgeId: String): Double? {
        val scale = document.base.mmPerUnit?.takeIf { it > 0.0 } ?: return null
        val nodes = document.base.nodes.associateBy { it.id }
        val edge = document.base.edges.firstOrNull { it.id == edgeId } ?: return null
        val start = nodes[edge.startNodeId] ?: return null
        val end = nodes[edge.endNodeId] ?: return null
        return hypot(end.x - start.x, end.y - start.y) * scale
    }

    /** Base drawing bounds in grid units, useful for framing the 3D view and thumbnails. */
    fun baseBounds(document: Plan3dDocument): Plan3dBounds? {
        val nodes = document.base.nodes
        if (nodes.isEmpty()) return null
        return Plan3dBounds(
            minX = nodes.minOf { it.x },
            maxX = nodes.maxOf { it.x },
            minY = nodes.minOf { it.y },
            maxY = nodes.maxOf { it.y },
        )
    }

    /** Largest edge length of the base drawing in millimeters, or `null` without scale. */
    fun longestEdgeMm(document: Plan3dDocument): Double? {
        val scale = document.base.mmPerUnit?.takeIf { it > 0.0 } ?: return null
        val nodes = document.base.nodes.associateBy { it.id }
        return document.base.edges.maxOfOrNull { edge ->
            val start = nodes[edge.startNodeId] ?: return@maxOfOrNull 0.0
            val end = nodes[edge.endNodeId] ?: return@maxOfOrNull 0.0
            hypot(end.x - start.x, end.y - start.y) * scale
        }
    }

    /** Symmetric bound of the base drawing in grid units. */
    data class Plan3dBounds(
        val minX: Double,
        val maxX: Double,
        val minY: Double,
        val maxY: Double,
    ) {
        val width: Double get() = maxX - minX
        val height: Double get() = maxY - minY
        val centerX: Double get() = (minX + maxX) / 2.0
        val centerY: Double get() = (minY + maxY) / 2.0
    }

    /** Index of [edgeId] among the wall faces, used for the human-readable "wall N" name. */
    fun faceIndex(document: Plan3dDocument, edgeId: String): Int? {
        val index = faces(document).indexOfFirst { it.edgeId == edgeId }
        return index.takeIf { it >= 0 }
    }

    /** Part of the wall covered by valid openings, in square millimeters. */
    fun openingsArea(rects: List<Plan3dOpeningRect>): Double =
        rects.filter { it.isValid }.sumOf { it.areaSquareMillimeters }

    /** Wall length in millimeters after the base was reshaped; kept for card previews. */
    fun faceLengthOrZero(document: Plan3dDocument, edgeId: String): Double =
        edgeLengthMm(document, edgeId) ?: 0.0

    /** Clamps a value to a face so a generated opening never starts outside it. */
    fun clampOffset(offset: Double, width: Double, faceLength: Double): Double =
        max(0.0, min(offset, (faceLength - width).coerceAtLeast(0.0)))
}
