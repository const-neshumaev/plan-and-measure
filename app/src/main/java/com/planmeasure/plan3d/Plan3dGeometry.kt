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
     * Boundary of one wall with the valid openings cut out, as closed loops in millimeters.
     *
     * Local coordinates run from the start of the wall along its length and from the floor up. An
     * opening that touches an edge becomes a notch in this boundary instead of a separate loop, so
     * a door reaching the floor leaves no line under it and the wall looks like a real recess.
     * Invalid openings are ignored, the same way they are not subtracted from the area (ADR 0031).
     */
    fun wallOutline(
        lengthMm: Double,
        heightMm: Double,
        rects: List<Plan3dOpeningRect>,
    ): List<List<PlanPoint>> {
        if (!lengthMm.isFinite() || !heightMm.isFinite() || lengthMm <= 0.0 || heightMm <= 0.0) {
            return emptyList()
        }
        val openings = rects.filter { it.isValid }
        if (openings.isEmpty()) {
            return listOf(rectangleLoop(lengthMm, heightMm))
        }

        val xs = boundaryCoordinates(
            size = lengthMm,
            starts = openings.map { it.offsetMm },
            ends = openings.map { it.offsetMm + it.widthMm },
        )
        val ys = boundaryCoordinates(
            size = heightMm,
            starts = openings.map { it.bottomMm },
            ends = openings.map { it.bottomMm + it.heightMm },
        )
        // The probe stays inside the nearest cell, so it never crosses another boundary. The floor
        // keeps it representable when two coordinates are nearly, but not exactly, equal.
        val probe = (minOf(minimumGap(xs), minimumGap(ys)) / 4.0)
            .coerceAtLeast(maxOf(lengthMm, heightMm) * 1e-9)

        fun inside(x: Double, y: Double): Boolean =
            insideOutline(x, y, lengthMm, heightMm, openings)

        val segments = mutableListOf<Pair<Int, Int>>()
        fun key(i: Int, j: Int): Int = i * ys.size + j
        for (i in xs.indices) {
            for (j in 0 until ys.size - 1) {
                val middleY = (ys[j] + ys[j + 1]) / 2.0
                if (inside(xs[i] - probe, middleY) != inside(xs[i] + probe, middleY)) {
                    segments += key(i, j) to key(i, j + 1)
                }
            }
        }
        for (j in ys.indices) {
            for (i in 0 until xs.size - 1) {
                val middleX = (xs[i] + xs[i + 1]) / 2.0
                if (inside(middleX, ys[j] - probe) != inside(middleX, ys[j] + probe)) {
                    segments += key(i, j) to key(i + 1, j)
                }
            }
        }
        if (segments.isEmpty()) return emptyList()

        val adjacency = HashMap<Int, MutableList<Int>>()
        segments.forEachIndexed { index, segment ->
            adjacency.getOrPut(segment.first) { mutableListOf() }.add(index)
            adjacency.getOrPut(segment.second) { mutableListOf() }.add(index)
        }
        val used = BooleanArray(segments.size)
        val loops = mutableListOf<List<PlanPoint>>()
        for (start in segments.indices) {
            if (used[start]) continue
            used[start] = true
            val chain = ArrayDeque<Int>()
            chain.addLast(segments[start].first)
            chain.addLast(segments[start].second)
            extendChain(chain, segments[start].second, adjacency, segments, used, append = true)
            extendChain(chain, segments[start].first, adjacency, segments, used, append = false)
            loops += chain.map { key -> PlanPoint(xs[key / ys.size], ys[key % ys.size]) }
        }
        return loops
    }

    private fun rectangleLoop(lengthMm: Double, heightMm: Double): List<PlanPoint> = listOf(
        PlanPoint(0.0, 0.0),
        PlanPoint(lengthMm, 0.0),
        PlanPoint(lengthMm, heightMm),
        PlanPoint(0.0, heightMm),
    )

    private fun boundaryCoordinates(
        size: Double,
        starts: List<Double>,
        ends: List<Double>,
    ): List<Double> = (listOf(0.0, size) + starts + ends)
        .map { it.coerceIn(0.0, size) + 0.0 }
        .sorted()
        .distinct()

    private fun minimumGap(values: List<Double>): Double =
        values.zipWithNext { first, second -> second - first }
            .filter { it > 0.0 }
            .minOrNull()
            ?: 1.0

    private fun insideOutline(
        x: Double,
        y: Double,
        lengthMm: Double,
        heightMm: Double,
        openings: List<Plan3dOpeningRect>,
    ): Boolean {
        if (x <= 0.0 || x >= lengthMm || y <= 0.0 || y >= heightMm) return false
        return openings.none { rect ->
            x > rect.offsetMm && x < rect.offsetMm + rect.widthMm &&
                y > rect.bottomMm && y < rect.bottomMm + rect.heightMm
        }
    }

    /** Walks unused boundary segments from [from] and appends or prepends their far ends. */
    private fun extendChain(
        chain: ArrayDeque<Int>,
        from: Int,
        adjacency: Map<Int, List<Int>>,
        segments: List<Pair<Int, Int>>,
        used: BooleanArray,
        append: Boolean,
    ) {
        var current = from
        while (true) {
            val next = adjacency[current]?.firstOrNull { !used[it] } ?: return
            used[next] = true
            val segment = segments[next]
            val other = if (segment.first == current) segment.second else segment.first
            if (append) chain.addLast(other) else chain.addFirst(other)
            current = other
        }
    }

    /**
     * Values for a new opening that fits the face.
     *
     * A door starts on the floor, a window has a sill; both are centred on [centerOffsetMm] and
     * shrink to the face when the wall is smaller than the usual size.
     */
    fun defaultOpening(
        face: Plan3dFace,
        kind: Plan3dOpeningKind,
        id: String,
        centerOffsetMm: Double = face.lengthMm / 2.0,
    ): Plan3dOpening {
        val width = min(defaultWidth(kind), face.lengthMm).coerceAtLeast(1.0)
        val height = min(defaultHeight(kind), face.heightMm).coerceAtLeast(1.0)
        val bottom = min(defaultBottom(kind), (face.heightMm - height).coerceAtLeast(0.0))
        val offset = (centerOffsetMm - width / 2.0)
            .coerceIn(0.0, (face.lengthMm - width).coerceAtLeast(0.0))
        return Plan3dOpening(
            id = id,
            edgeId = face.edgeId,
            kind = kind,
            offsetMm = canonicalMillimeters(offset),
            bottomMm = canonicalMillimeters(bottom),
            widthMm = canonicalMillimeters(width),
            heightMm = canonicalMillimeters(height),
        )
    }

    /** Canonical millimeters text for generated default and gesture values. */
    fun canonicalMillimeters(value: Double): String = BigDecimal.valueOf(value)
        .setScale(6, RoundingMode.HALF_UP)
        .stripTrailingZeros()
        .toPlainString()

    /**
     * Re-anchors the openings of a wall that was split at [splitOffsetMm] from its start.
     *
     * An opening that lies entirely before the split stays on the first half, which keeps the edge
     * id. One that lies entirely after it moves to [secondEdgeId] and loses the split distance from
     * its offset, so it stays at the same place on the wall. Returns `null` when an opening crosses
     * the split or its values are unreadable: such a wall must not be split at that point (ADR 0046).
     */
    fun splitOpeningAnchors(
        openings: List<Plan3dOpening>,
        edgeId: String,
        secondEdgeId: String,
        splitOffsetMm: Double,
    ): List<Plan3dOpening>? {
        if (openings.none { it.edgeId == edgeId }) return openings
        if (!splitOffsetMm.isFinite() || splitOffsetMm < 0.0) return null
        val result = mutableListOf<Plan3dOpening>()
        var changed = false
        openings.forEach { opening ->
            if (opening.edgeId != edgeId) {
                result += opening
                return@forEach
            }
            val offset = opening.offsetMm.toDoubleOrNull()
            val width = opening.widthMm.toDoubleOrNull()
            if (offset == null || width == null || !offset.isFinite() || !width.isFinite()) {
                return null
            }
            val right = offset + width
            when {
                right <= splitOffsetMm + EPSILON -> result += opening
                offset >= splitOffsetMm - EPSILON -> {
                    changed = true
                    result += opening.copy(
                        edgeId = secondEdgeId,
                        offsetMm = canonicalMillimeters((offset - splitOffsetMm).coerceAtLeast(0.0)),
                    )
                }

                else -> return null
            }
        }
        return if (changed) result else openings
    }

    /**
     * Moves openings of a wall that was merged into [keptEdgeId].
     *
     * The removed half starts at the merge point, so its openings keep their place by adding the
     * length of the kept half. Returns `null` when a stored offset cannot be read; the caller then
     * refuses the merge instead of moving an opening to a guessed position (ADR 0046).
     */
    fun shiftOpeningAnchors(
        openings: List<Plan3dOpening>,
        removedEdgeId: String,
        keptEdgeId: String,
        keptLengthMm: Double,
    ): List<Plan3dOpening>? {
        if (openings.none { it.edgeId == removedEdgeId }) return openings
        if (!keptLengthMm.isFinite() || keptLengthMm < 0.0) return null
        val result = mutableListOf<Plan3dOpening>()
        openings.forEach { opening ->
            if (opening.edgeId != removedEdgeId) {
                result += opening
                return@forEach
            }
            val offset = opening.offsetMm.toDoubleOrNull()
            if (offset == null || !offset.isFinite()) return null
            result += opening.copy(
                edgeId = keptEdgeId,
                offsetMm = canonicalMillimeters(offset + keptLengthMm),
            )
        }
        return result
    }

    /**
     * Ids of valid openings that overlap another valid opening of the same face.
     *
     * Touching edges are allowed: an opening flush to another one is unusual but not a crossing.
     * The overlap is only reported; what to do with it in the areas is a separate decision.
     */
    fun overlappingOpeningIds(rects: List<Plan3dOpeningRect>): Set<String> {
        val valid = rects.filter { it.isValid }
        val result = mutableSetOf<String>()
        for (first in valid.indices) {
            for (second in first + 1 until valid.size) {
                if (overlap(valid[first], valid[second])) {
                    result += valid[first].opening.id
                    result += valid[second].opening.id
                }
            }
        }
        return result
    }

    private fun overlap(first: Plan3dOpeningRect, second: Plan3dOpeningRect): Boolean =
        first.offsetMm + EPSILON < second.offsetMm + second.widthMm &&
            second.offsetMm + EPSILON < first.offsetMm + first.widthMm &&
            first.bottomMm + EPSILON < second.bottomMm + second.heightMm &&
            second.bottomMm + EPSILON < first.bottomMm + first.heightMm

    /** Bounds problem of a gesture box, or `null` when it fits the face. */
    fun boxProblem(
        box: Plan3dOpeningBox,
        faceLengthMm: Double,
        faceHeightMm: Double,
    ): Plan3dOpeningProblem? {
        if (!box.offsetMm.isFinite() || !box.bottomMm.isFinite() ||
            !box.widthMm.isFinite() || !box.heightMm.isFinite()
        ) {
            return Plan3dOpeningProblem.INVALID_VALUE
        }
        if (box.offsetMm < 0.0 || box.bottomMm < 0.0 ||
            box.widthMm <= 0.0 || box.heightMm <= 0.0
        ) {
            return Plan3dOpeningProblem.INVALID_VALUE
        }
        return if (box.offsetMm + box.widthMm > faceLengthMm + EPSILON ||
            box.bottomMm + box.heightMm > faceHeightMm + EPSILON
        ) {
            Plan3dOpeningProblem.OUT_OF_BOUNDS
        } else {
            null
        }
    }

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
