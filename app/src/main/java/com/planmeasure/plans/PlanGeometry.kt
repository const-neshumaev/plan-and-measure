package com.planmeasure.plans

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin

/** A point of the drawing plane; see [PlanWorld] for its unit. */
data class PlanPoint(val x: Double, val y: Double)

/**
 * Grid rules of the drawing sheet.
 *
 * A plan starts on a [DEFAULT_WIDTH] x [DEFAULT_HEIGHT] sheet of grid units. The sheet belongs to
 * the document and grows when a wall is pulled past its border; it is never derived from the
 * screen, so the same drawing keeps its proportions on any device and in any orientation.
 *
 * The default size is the resolution of the drawing: a room drawn across the whole canvas takes
 * most of the sheet, so the smallest feature is one unit of that room. The sheet is deliberately
 * much larger than a sketch of one room needs, otherwise details have to wait for the zoom, and
 * zoom alone cannot make the grid finer (ADR 0011).
 */
object PlanWorld {
    const val DEFAULT_WIDTH = 200.0
    const val DEFAULT_HEIGHT = 280.0

    /**
     * The sheet grows in whole steps, so its border stays on the grid. A step is a tenth of the
     * default size: the grown sheet keeps round dimensions instead of gaining a sliver.
     */
    const val GROWTH_STEP = 20.0

    /**
     * Sanity limit of a single coordinate, not of the sheet.
     *
     * The sheet has no upper bound and grows to contain exactly what was drawn; this limit only
     * stops a broken pointer event from writing an infinite coordinate into the document.
     */
    const val MAX_COORDINATE = 10_000.0
}

/** End of a segment: the snapped point plus the existing node when the finger hit one. */
data class SegmentSnap(val point: PlanPoint, val node: PlanNode?)

/**
 * Nearest edge under the finger and the point it should be attached to.
 *
 * [endpointNode] is set when the projection is closer than [PlanGeometry.MIN_SEGMENT] to an end: the
 * edge cannot be split there, so the gesture joins the existing vertex instead.
 */
data class EdgeSnap(
    val edge: PlanEdge,
    val point: PlanPoint,
    val endpointNode: PlanNode?,
)

/** New sheet size plus the shift of the drawing needed to fit it, see [PlanGeometry.growWorldToFit]. */
data class WorldGrowth(val shift: PlanPoint, val size: PlanSize)

/** New sheet size plus the shift that centres the drawing on it, see [PlanGeometry.trimWorldToDrawing]. */
data class WorldTrim(val shift: PlanPoint, val size: PlanSize)

/**
 * Snapping rules of the drawing.
 *
 * Free-hand movement is reduced to whole grid units and 45° directions, because the plan is a
 * sketch of straight walls, not a free-form picture. A finger near an existing node snaps to it,
 * which is how contours are joined and closed.
 */
object PlanGeometry {

    /** Shortest segment in world units; a shorter drag is treated as an accidental touch. */
    const val MIN_SEGMENT = 1.0

    private const val ANGLE_STEP = Math.PI / 4

    /**
     * How close the finger must aim to a multiple of 45° for the edge to be aligned exactly.
     *
     * A finger cannot hit an arbitrary angle, but a real room has slanted walls too, so 45° is a
     * magnet instead of a rule. The value is a code constant on purpose: it is calibrated in use and
     * must not become another setting the user has to understand.
     */
    private const val ANGLE_MAGNET = Math.PI / 18

    /**
     * Start point of a gesture: an existing node under the finger, then an edge, otherwise the grid.
     *
     * [contours] is optional so that a caller without a drawing keeps the old node-or-grid rule;
     * the editor passes them to show the same attachment that [PlanEditing.addSegment] will create.
     */
    fun snapStart(
        nodes: List<PlanNode>,
        raw: PlanPoint,
        magnetRadius: Double,
        contours: List<PlanContour> = emptyList(),
    ): PlanPoint {
        val node = nearestNode(nodes, raw, magnetRadius)
        if (node != null) return PlanPoint(node.x, node.y)
        val edge = snapToEdge(nodes, contours, raw, magnetRadius)
        return edge?.point ?: snapToGrid(raw)
    }

    /**
     * Rounds a raw touch point to the nearest grid crossing.
     *
     * A point outside the sheet is allowed: the sheet grows to contain the drawing, so only the
     * absolute [PlanWorld.MAX_COORDINATE] sanity limit stops it.
     */
    fun snapToGrid(point: PlanPoint): PlanPoint = PlanPoint(
        round(point.x.coerceIn(-PlanWorld.MAX_COORDINATE, PlanWorld.MAX_COORDINATE)),
        round(point.y.coerceIn(-PlanWorld.MAX_COORDINATE, PlanWorld.MAX_COORDINATE)),
    )

    /** Nearest node to [point] within [radius] world units, or `null`. */
    fun nearestNode(
        nodes: List<PlanNode>,
        point: PlanPoint,
        radius: Double,
        excludeId: String? = null,
    ): PlanNode? {
        var best: PlanNode? = null
        var bestDistance = radius
        nodes.forEach { node ->
            if (node.id == excludeId) return@forEach
            val distance = hypot(node.x - point.x, node.y - point.y)
            if (distance <= bestDistance) {
                best = node
                bestDistance = distance
            }
        }
        return best
    }

    /** Existing node standing exactly on [point], ignoring [excludeId]. */
    fun nodeAt(nodes: List<PlanNode>, point: PlanPoint, excludeId: String? = null): PlanNode? =
        nodes.firstOrNull { node ->
            node.id != excludeId && node.x == point.x && node.y == point.y
        }

    /**
     * End of a segment started at [startPoint].
     *
     * An existing node around the finger wins over the grid, so contours can be joined and
     * closed. A finger near a wall snaps to its projection instead of the grid, so the segment can
     * start or end on it; the editor passes the contours for that. Otherwise the end lands on a grid
     * crossing: when the finger aims within
     * [ANGLE_MAGNET] of a multiple of 45° the edge is aligned exactly to that direction, so the
     * walls of a room come out straight without aiming; any other angle is kept as drawn, because
     * rooms have slanted walls too. Returns `null` when the result would be shorter than
     * [MIN_SEGMENT] or when the end would be the start node itself.
     */
    fun snapSegment(
        nodes: List<PlanNode>,
        startPoint: PlanPoint,
        raw: PlanPoint,
        magnetRadius: Double,
        contours: List<PlanContour> = emptyList(),
    ): SegmentSnap? {
        val magnet = nearestNode(nodes, raw, magnetRadius)
        if (magnet != null) {
            if (distance(startPoint, PlanPoint(magnet.x, magnet.y)) < MIN_SEGMENT) return null
            return SegmentSnap(PlanPoint(magnet.x, magnet.y), magnet)
        }
        val edge = snapToEdge(nodes, contours, raw, magnetRadius)
        if (edge != null) {
            if (distance(startPoint, edge.point) < MIN_SEGMENT) return null
            return SegmentSnap(edge.point, edge.endpointNode)
        }
        val end = snapDirection(startPoint, raw) ?: return null
        return SegmentSnap(end, null)
    }

    /**
     * Nearest edge to [raw] within [radius], or `null` when the finger is not near any edge.
     *
     * The projection is used as the attachment point, so a wall keeps its angle. A projection that
     * would leave a stub shorter than [MIN_SEGMENT] is replaced by its nearer end: such an edge
     * cannot be split, and joining the vertex is what the user sees under the finger.
     */
    fun snapToEdge(
        nodes: List<PlanNode>,
        contours: List<PlanContour>,
        raw: PlanPoint,
        radius: Double,
        excludeEdgeIds: Set<String> = emptySet(),
    ): EdgeSnap? {
        if (radius <= 0.0 || contours.isEmpty()) return null
        val edge = nearestEdge(nodes, contours, raw, radius, excludeEdgeIds) ?: return null
        val projected = projectOnEdge(nodes, edge, raw) ?: return null
        val nodesById = nodes.associateBy { it.id }
        val start = nodesById[edge.startNodeId] ?: return null
        val end = nodesById[edge.endNodeId] ?: return null
        val startPoint = PlanPoint(start.x, start.y)
        val endPoint = PlanPoint(end.x, end.y)
        val startDistance = distance(startPoint, projected)
        val endDistance = distance(endPoint, projected)
        return if (startDistance < MIN_SEGMENT || endDistance < MIN_SEGMENT) {
            val endpoint = if (startDistance <= endDistance) start else end
            EdgeSnap(edge, PlanPoint(endpoint.x, endpoint.y), endpoint)
        } else {
            EdgeSnap(edge, projected, null)
        }
    }

    /**
     * Target position of a dragged node, or `null` when the move is not allowed.
     *
     * A finger near another node lands exactly on it, just like the end of a drawn segment, so
     * vertices can be joined in Edit as well as in Draw. A finger near a wall snaps to its
     * projection, so the moved node can split the wall and become its junction; edges incident to
     * the moved node are skipped, because splitting one there would fold it into a loop. Otherwise
     * the node stays on the grid even when moved by hand: a plan that mixes exact grid crossings
     * with finger coordinates of unknown precision cannot be read back reliably. A move that would
     * collapse an incident edge into a point is refused, because the edge would lose its direction
     * and could never be selected again. The sheet is not checked here: pulling a node past its
     * border grows the sheet in [PlanEditing], which also keeps the drawing inside.
     */
    fun snapNodeMove(
        nodes: List<PlanNode>,
        edges: List<PlanEdge>,
        node: PlanNode,
        raw: PlanPoint,
        magnetRadius: Double = 0.0,
        contours: List<PlanContour> = emptyList(),
    ): PlanPoint? {
        val magnet = nearestNode(nodes, raw, magnetRadius, excludeId = node.id)
        // An edge that already ends at the dragged node cannot be split there: the moved node is its
        // endpoint, so the second half would be a loop. Neighbouring walls are out of the magnet.
        val incident = edges
            .filter { it.startNodeId == node.id || it.endNodeId == node.id }
            .map { it.id }
            .toSet()
        val edge = if (magnet == null) {
            snapToEdge(nodes, contours, raw, magnetRadius, excludeEdgeIds = incident)
        } else {
            null
        }
        val target = magnet?.let { PlanPoint(it.x, it.y) }
            ?: edge?.point
            ?: snapToGrid(raw)
        val targetNode = magnet ?: nodeAt(nodes, target, excludeId = node.id)
        if (targetNode != null && !canWeldNodes(edges, node.id, targetNode.id)) return null

        val collapses = edges.any { edge ->
            val otherId = when (node.id) {
                edge.startNodeId -> edge.endNodeId
                edge.endNodeId -> edge.startNodeId
                else -> null
            }
            val other = nodes.firstOrNull { it.id == otherId } ?: return@any false
            distance(PlanPoint(other.x, other.y), target) < MIN_SEGMENT
        }
        return if (collapses) null else target
    }

    /**
     * Whether moving [movedId] onto [targetId] keeps the drawing valid.
     *
     * A direct wall between the nodes would collapse into a point, and a wall from each of them to
     * the same neighbour would become two identical walls after welding. The duplicate would have to
     * be dropped together with its dimension, so the weld is refused instead.
     */
    fun canWeldNodes(edges: List<PlanEdge>, movedId: String, targetId: String): Boolean {
        if (movedId == targetId) return false
        val movedNeighbours = edges.mapNotNull { edge -> edge.neighbourOf(movedId) }.toSet()
        if (targetId in movedNeighbours) return false
        val targetNeighbours = edges.mapNotNull { edge -> edge.neighbourOf(targetId) }.toSet()
        return movedNeighbours.none { it in targetNeighbours }
    }

    /** Other end of [edge], or `null` when [nodeId] is not one of its ends. */
    private fun PlanEdge.neighbourOf(nodeId: String): String? = when (nodeId) {
        startNodeId -> endNodeId
        endNodeId -> startNodeId
        else -> null
    }

    /**
     * Offset of a dragged edge, or `null` when the move is not allowed.
     *
     * The edge is moved as a whole: both of its nodes get the same offset, so its direction and
     * length never change. The offset is rounded to whole grid units, because a node that leaves
     * the grid cannot be read back reliably. Neighbours keep the node at their other end, so they
     * stretch and may lose their 45° direction: that is intended, the user slides a wall instead of
     * redrawing it, and sees the result while dragging.
     *
     * The offset is clamped to [world], because sliding a finished wall into the border is an
     * ordinary refusal, unlike pulling its node, which grows the sheet.
     *
     * [from] is the point of the edge that the finger grabbed, [to] the current finger position in
     * world units; their difference is the requested offset.
     */
    fun snapEdgeMove(
        nodes: List<PlanNode>,
        edges: List<PlanEdge>,
        world: PlanSize,
        edge: PlanEdge,
        from: PlanPoint,
        to: PlanPoint,
    ): PlanPoint? {
        val start = nodes.firstOrNull { it.id == edge.startNodeId } ?: return null
        val end = nodes.firstOrNull { it.id == edge.endNodeId } ?: return null
        val moved = setOf(start.id, end.id)

        val dx = clampOffset(
            raw = round(to.x - from.x),
            minimum = -min(start.x, end.x),
            maximum = world.width - max(start.x, end.x),
        )
        val dy = clampOffset(
            raw = round(to.y - from.y),
            minimum = -min(start.y, end.y),
            maximum = world.height - max(start.y, end.y),
        )
        if (dx == 0.0 && dy == 0.0) return PlanPoint(0.0, 0.0)

        // An edge with both nodes moved keeps its length; an edge with only one of them moved can
        // collapse into a point, which would make it impossible to select again.
        val collapses = edges.any { candidate ->
            val startMoved = candidate.startNodeId in moved
            if (startMoved == (candidate.endNodeId in moved)) return@any false
            val startNode = nodes.firstOrNull { it.id == candidate.startNodeId } ?: return@any false
            val endNode = nodes.firstOrNull { it.id == candidate.endNodeId } ?: return@any false
            val moving = if (startMoved) startNode else endNode
            val fixed = if (startMoved) endNode else startNode
            distance(
                PlanPoint(moving.x + dx, moving.y + dy),
                PlanPoint(fixed.x, fixed.y),
            ) < MIN_SEGMENT
        }
        return if (collapses) null else PlanPoint(dx, dy)
    }

    /**
     * Sheet size and drawing shift that bring [points] inside the sheet, or `null` when they
     * already fit.
     *
     * The sheet grows by whole [PlanWorld.GROWTH_STEP] steps and never shrinks, so its border stays
     * on the grid and a plan that once needed room keeps it. It has no upper bound: capping the
     * size would leave the very node that caused the growth outside the sheet. A point left of or
     * above the origin shifts the whole drawing, because the sheet cannot start at a negative
     * coordinate. Both effects are one change: an undo restores the previous sheet and positions
     * together.
     */
    fun growWorldToFit(world: PlanSize, points: List<PlanPoint>): WorldGrowth? {
        if (points.isEmpty()) return null
        val shift = PlanPoint(
            x = shiftFor(points.minOf { it.x }),
            y = shiftFor(points.minOf { it.y }),
        )
        val width = max(world.width, ceilToStep(points.maxOf { it.x } + shift.x))
        val height = max(world.height, ceilToStep(points.maxOf { it.y } + shift.y))
        if (shift.x == 0.0 && shift.y == 0.0 && width == world.width && height == world.height) {
            return null
        }
        return WorldGrowth(shift = shift, size = PlanSize(width = width, height = height))
    }

    /**
     * Sheet size and drawing shift that fit the sheet to [points], or `null` when the sheet already
     * fits the drawing or cannot get smaller.
     *
     * A dimension can shrink the drawing to a fraction of the sheet it once grew into, and that
     * sheet would leave the plan in a corner of empty grid. The sheet is cut back to the drawing
     * rounded up to whole [PlanWorld.GROWTH_STEP] steps, and the drawing is centred on it, so the
     * plan fills the page whatever corner it was drawn in. The trim never grows the sheet: growth
     * belongs to [growWorldToFit] while drawing and editing.
     */
    fun trimWorldToDrawing(world: PlanSize, points: List<PlanPoint>): WorldTrim? {
        if (points.isEmpty()) return null
        val minX = points.minOf { it.x }
        val minY = points.minOf { it.y }
        val drawingWidth = points.maxOf { it.x } - minX
        val drawingHeight = points.maxOf { it.y } - minY
        val width = minOf(world.width, maxOf(PlanWorld.GROWTH_STEP, ceilToStep(drawingWidth)))
        val height = minOf(world.height, maxOf(PlanWorld.GROWTH_STEP, ceilToStep(drawingHeight)))
        if (width == world.width && height == world.height) return null
        return WorldTrim(
            shift = PlanPoint(
                x = (width - drawingWidth) / 2 - minX,
                y = (height - drawingHeight) / 2 - minY,
            ),
            size = PlanSize(width = width, height = height),
        )
    }

    private fun shiftFor(minimum: Double): Double =
        if (minimum < 0.0) ceil(-minimum / PlanWorld.GROWTH_STEP) * PlanWorld.GROWTH_STEP else 0.0

    private fun ceilToStep(value: Double): Double =
        ceil(value / PlanWorld.GROWTH_STEP) * PlanWorld.GROWTH_STEP

    /**
     * Point of [edge] closest to [point], used as the anchor of the grab feedback.
     *
     * A finger rarely lands exactly on a thin line, so the feedback is drawn on the line itself:
     * it then belongs to the edge the user is holding instead of floating beside it.
     */
    fun projectOnEdge(nodes: List<PlanNode>, edge: PlanEdge, point: PlanPoint): PlanPoint? {
        val start = nodes.firstOrNull { it.id == edge.startNodeId } ?: return null
        val end = nodes.firstOrNull { it.id == edge.endNodeId } ?: return null
        return projectOnSegment(point, PlanPoint(start.x, start.y), PlanPoint(end.x, end.y))
    }

    /**
     * Edge under a tap: the nearest one whose line comes within [tolerance] world units.
     *
     * Tolerance is the only hit area, because a line is thin and a finger is not; the caller
     * converts the touch radius from dp to world units.
     */
    fun nearestEdge(
        nodes: List<PlanNode>,
        contours: List<PlanContour>,
        point: PlanPoint,
        tolerance: Double,
        excludeEdgeIds: Set<String> = emptySet(),
    ): PlanEdge? {
        val nodesById = nodes.associateBy { it.id }
        var best: PlanEdge? = null
        var bestDistance = tolerance
        contours.forEach { contour ->
            contour.edges.forEach { edge ->
                if (edge.id in excludeEdgeIds) return@forEach
                val start = nodesById[edge.startNodeId] ?: return@forEach
                val end = nodesById[edge.endNodeId] ?: return@forEach
                val distance = distanceToSegment(
                    point = point,
                    start = PlanPoint(start.x, start.y),
                    end = PlanPoint(end.x, end.y),
                )
                if (distance <= bestDistance) {
                    best = edge
                    bestDistance = distance
                }
            }
        }
        return best
    }

    private fun distance(first: PlanPoint, second: PlanPoint): Double =
        hypot(second.x - first.x, second.y - first.y)

    private fun distanceToSegment(point: PlanPoint, start: PlanPoint, end: PlanPoint): Double =
        distance(point, projectOnSegment(point, start, end))

    private fun projectOnSegment(point: PlanPoint, start: PlanPoint, end: PlanPoint): PlanPoint {
        val dx = end.x - start.x
        val dy = end.y - start.y
        val lengthSquared = dx * dx + dy * dy
        if (lengthSquared == 0.0) return start
        val projection = ((point.x - start.x) * dx + (point.y - start.y) * dy) / lengthSquared
        val t = projection.coerceIn(0.0, 1.0)
        return PlanPoint(start.x + t * dx, start.y + t * dy)
    }

    /**
     * Keeps an offset inside [minimum]..[maximum]; when the range is empty the edge cannot move at
     * all, which can only happen with a corrupt document whose node is outside the world.
     */
    private fun clampOffset(raw: Double, minimum: Double, maximum: Double): Double =
        if (minimum > maximum) 0.0 else raw.coerceIn(minimum, maximum)

    private fun snapDirection(start: PlanPoint, raw: PlanPoint): PlanPoint? {
        val dx = raw.x - start.x
        val dy = raw.y - start.y
        if (hypot(dx, dy) < MIN_SEGMENT) return null

        val angle = atan2(dy, dx)
        val aligned = round(angle / ANGLE_STEP) * ANGLE_STEP
        if (abs(angle - aligned) <= ANGLE_MAGNET) {
            return snapAlongDirection(start, dx, dy, aligned)
        }

        val end = snapToGrid(raw)
        return if (distance(start, end) < MIN_SEGMENT) null else end
    }

    /** End of a segment pulled onto the exact [angle] by the magnet, or `null` when not allowed. */
    private fun snapAlongDirection(
        start: PlanPoint,
        dx: Double,
        dy: Double,
        angle: Double,
    ): PlanPoint? {
        val dirX = round(cos(angle)).toInt()
        val dirY = round(sin(angle)).toInt()
        if (dirX == 0 && dirY == 0) return null

        // The direction is a grid step, not a unit vector: a diagonal step is √2 long, so the
        // projection must be divided by the squared length of the direction. Without it a 45° line
        // came out twice as long as the distance the finger travelled.
        val directionLengthSquared = (dirX * dirX + dirY * dirY).toDouble()
        val steps = (dx * dirX + dy * dirY) / directionLengthSquared
        val maxLength = maxLengthInsideLimits(start, dirX, dirY)
        if (maxLength < MIN_SEGMENT) return null

        val length = min(round(steps), floor(maxLength))
        if (length < MIN_SEGMENT) return null
        return PlanPoint(start.x + dirX * length, start.y + dirY * length)
    }

    /** How far a segment can travel from [start] along ([dirX], [dirY]) before hitting the limit. */
    private fun maxLengthInsideLimits(start: PlanPoint, dirX: Int, dirY: Int): Double =
        min(
            axisLimit(start.x, dirX),
            axisLimit(start.y, dirY),
        )

    private fun axisLimit(value: Double, direction: Int): Double = when {
        direction > 0 -> PlanWorld.MAX_COORDINATE - value
        direction < 0 -> value + PlanWorld.MAX_COORDINATE
        else -> Double.MAX_VALUE
    }
}
