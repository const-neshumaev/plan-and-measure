package com.planmeasure.plans

import com.planmeasure.units.Length
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Applies drawing and editing gestures to a plan.
 *
 * One drawing gesture adds one edge. The edge continues the contour that ends at its start node,
 * otherwise it starts a new contour. Ending an edge on the first node of a contour closes it.
 * Editing moves a node, which drags every edge that touches it, slides one edge as a whole,
 * removes one edge, inserts a node on an edge and thus splits it into two independent edges, or
 * joins two collinear edges back into one. Anything that leaves the sheet grows it, see
 * [PlanGeometry.growWorldToFit].
 *
 * Dimensions are attached to edges and give the plan its scale: entering one reshapes the drawing
 * so that the measured wall becomes as long as it is in reality, see [PlanScale] and ADR 0012.
 * Editing the shape afterwards does not run that fit: a drag stays free, and a dimension it breaks
 * is marked instead of pulling the finger back.
 */
/** Axis a wall is pulled to by [PlanEditing.alignEdge]. */
enum class PlanAxis { HORIZONTAL, VERTICAL }

/**
 * One edge split performed as a side effect of a gesture.
 *
 * The first half keeps [edgeId], the second half is [secondEdgeId] and starts at [nodeId].
 * [firstLengthMm] is the drawn length of the first half in millimeters, or `null` while the plan has
 * no scale; a caller that keeps extra data on edges (a 3D opening) uses it to move an anchor.
 */
data class PlanEdgeSplitEvent(
    val edgeId: String,
    val secondEdgeId: String,
    val nodeId: String,
    val firstLengthMm: Double?,
)

/**
 * One collinear merge performed after an edge was removed.
 *
 * The merged edge keeps [keptEdgeId] and spans the removed half, whose openings must be shifted by
 * [keptLengthMm] to stay at the same place on the wall.
 */
data class PlanEdgeMergeEvent(
    val keptEdgeId: String,
    val removedEdgeId: String,
    val keptLengthMm: Double?,
)

/**
 * Result of a gesture that may split or merge edges beside its main effect.
 *
 * A plain plan only needs [document], while a 3D plan mirrors the topology in its openings and
 * wall calculations and therefore reads [splits] and [merges].
 */
data class PlanEditResult(
    val document: PlanDocument,
    val splits: List<PlanEdgeSplitEvent> = emptyList(),
    val merges: List<PlanEdgeMergeEvent> = emptyList(),
)

object PlanEditing {

    /**
     * How far two walls may deviate from one straight line and still be joined.
     *
     * The value is the sine of the angle between them. It is deliberately tiny: only a node that
     * was inserted into a wall qualifies, not a kink the user has not noticed.
     */
    private const val MERGE_COLLINEAR_TOLERANCE = 1e-9

    /** Tolerance of "this point lies on that wall"; the geometry is exact after a projection. */
    private const val EDGE_ATTACH_EPSILON = 1e-9

    /**
     * Adds a segment from [from] to [to] snapped by [PlanGeometry].
     *
     * [newId] is called for every node, edge and contour that has to be created. A segment pulled
     * past the border grows the sheet. Returns the same instance when the gesture produces no
     * usable segment.
     *
     * An end that lands on a wall splits it like an inserted point (ADR 0044): the new segment
     * shares the fresh node, so a T junction is a real node instead of a vertex floating on a wall.
     * A segment that would overlap an existing wall is refused, because it would duplicate the wall
     * and its area.
     */
    fun addSegment(
        document: PlanDocument,
        from: PlanPoint,
        to: PlanPoint,
        magnetRadius: Double,
        newId: () -> String,
    ): PlanDocument = addSegmentDetailed(document, from, to, magnetRadius, newId).document

    /** [addSegment] plus the walls it split, for a caller that stores data on edges. */
    fun addSegmentDetailed(
        document: PlanDocument,
        from: PlanPoint,
        to: PlanPoint,
        magnetRadius: Double,
        newId: () -> String,
    ): PlanEditResult {
        val start = resolveStart(document, from, magnetRadius, newId)
        var current = start.document
        val splits = mutableListOf<PlanEdgeSplitEvent>()
        start.split?.let { splits += it }
        val startNode = start.node
        val startPoint = PlanPoint(startNode.x, startNode.y)

        val candidate = endCandidate(current, startPoint, to, magnetRadius)
            ?: return PlanEditResult(document)
        if (candidate.node?.id == startNode.id) return PlanEditResult(document)
        if (current.segmentOverlapsWall(startPoint, candidate.point)) {
            return PlanEditResult(document)
        }

        val end = when {
            candidate.node != null -> EndpointResolution(current, candidate.node)
            candidate.edgeId != null -> {
                val split = splitEdgeAt(current, candidate.edgeId, candidate.point, null, newId)
                    ?: return PlanEditResult(document)
                current = split.document
                splits += split.event
                EndpointResolution(
                    document = current,
                    node = current.nodes.first { it.id == split.event.nodeId },
                )
            }

            else -> EndpointResolution(
                document = current,
                node = PlanNode(id = newId(), x = candidate.point.x, y = candidate.point.y),
            )
        }
        current = end.document
        val endNode = end.node
        if (endNode.id == startNode.id) return PlanEditResult(document)

        val nodes = current.nodes
            .plusIfAbsent(startNode)
            .plusIfAbsent(endNode)
        val edge = PlanEdge(id = newId(), startNodeId = startNode.id, endNodeId = endNode.id)

        val contourIndex = current.contours.indexOfLast { contour ->
            !contour.isClosed && contour.edges.lastOrNull()?.endNodeId == startNode.id
        }
        val contours = if (contourIndex >= 0) {
            current.contours.mapIndexed { index, contour ->
                if (index == contourIndex) contour.copy(edges = contour.edges + edge) else contour
            }
        } else {
            current.contours + PlanContour(id = newId(), edges = listOf(edge))
        }

        val updated = current.copy(nodes = nodes, contours = contours).withWorldFittingDrawing()
        return PlanEditResult(updated, splits = splits)
    }

    /**
     * Moves [nodeId] to [to], snapped to the grid by [PlanGeometry.snapNodeMove].
     *
     * A node is shared by every edge that touches it, so the whole shape follows it. Dropping the
     * node on another vertex welds the two together: the edges of the moved node are reattached to
     * the target, and the empty node disappears. Dropping it on a wall splits the wall and shares
     * the moved node, so the junction is real (ADR 0044). A node pulled past the border grows the
     * sheet. Returns the same instance when the node is unknown, the target would collapse an
     * incident edge or welding would create two walls between the same pair of nodes.
     *
     * [magnetRadius] is in world units and comes from the same screen distance as the magnet of a
     * drawn segment, so both tools feel alike.
     */
    fun moveNode(
        document: PlanDocument,
        nodeId: String,
        to: PlanPoint,
        magnetRadius: Double = 0.0,
        newId: () -> String = { UUID.randomUUID().toString() },
    ): PlanDocument = moveNodeDetailed(document, nodeId, to, magnetRadius, newId).document

    /** [moveNode] plus the wall it may split when the node lands on it (ADR 0044). */
    fun moveNodeDetailed(
        document: PlanDocument,
        nodeId: String,
        to: PlanPoint,
        magnetRadius: Double = 0.0,
        newId: () -> String = { UUID.randomUUID().toString() },
    ): PlanEditResult {
        val node = document.nodes.firstOrNull { it.id == nodeId } ?: return PlanEditResult(document)
        val target = PlanGeometry.snapNodeMove(
            nodes = document.nodes,
            edges = document.edges,
            node = node,
            raw = to,
            magnetRadius = magnetRadius,
            contours = document.contours,
        ) ?: return PlanEditResult(document)

        val targetNode = PlanGeometry.nodeAt(document.nodes, target, excludeId = node.id)
        if (targetNode != null) {
            val merged = document.mergeNodeInto(movedId = node.id, targetId = targetNode.id)
                ?: return PlanEditResult(document)
            return PlanEditResult(merged)
        }

        if (target.x == node.x && target.y == node.y) return PlanEditResult(document)
        val moved = document.copy(
            nodes = document.nodes.map { current ->
                if (current.id == nodeId) current.copy(x = target.x, y = target.y) else current
            },
        )

        // The node itself becomes the split point, so the target wall shares it instead of growing a
        // second vertex on top. Neighbouring walls are excluded: splitting one there would fold it
        // into a loop through its own endpoint.
        val incident = document.edges
            .filter { it.startNodeId == node.id || it.endNodeId == node.id }
            .map { it.id }
            .toSet()
        val edge = PlanGeometry.snapToEdge(
            nodes = document.nodes,
            contours = document.contours,
            raw = to,
            radius = magnetRadius,
            excludeEdgeIds = incident,
        )
        if (edge != null && edge.endpointNode == null && edge.point == target) {
            val split = splitEdgeAt(moved, edge.edge.id, target, node.id, newId)
            if (split != null) {
                return PlanEditResult(
                    document = split.document.withWorldFittingDrawing(),
                    splits = listOf(split.event),
                )
            }
        }

        return PlanEditResult(moved.withWorldFittingDrawing())
    }

    /**
     * Slides [edgeId] to the point the finger reached; see [PlanGeometry.snapEdgeMove].
     *
     * Both nodes of the edge are translated by one offset, so the edge keeps its direction and
     * length, and the edges that share those nodes follow. A plan that slides a diagonal wall along
     * itself therefore gets slanted neighbours; that is visible during the drag and undoable.
     *
     * [from] is the grabbed point of the edge and [to] the current finger position, both in world
     * units. Returns the same instance when the edge is unknown or the offset is not allowed.
     */
    fun moveEdge(
        document: PlanDocument,
        edgeId: String,
        from: PlanPoint,
        to: PlanPoint,
    ): PlanDocument {
        val edge = document.edges.firstOrNull { it.id == edgeId } ?: return document
        val offset = PlanGeometry.snapEdgeMove(
            nodes = document.nodes,
            edges = document.edges,
            world = document.world,
            edge = edge,
            from = from,
            to = to,
        ) ?: return document
        if (offset.x == 0.0 && offset.y == 0.0) return document
        val moved = setOf(edge.startNodeId, edge.endNodeId)
        return document.copy(
            nodes = document.nodes.map { node ->
                if (node.id in moved) {
                    node.copy(x = node.x + offset.x, y = node.y + offset.y)
                } else {
                    node
                }
            },
        )
    }

    /**
     * Aligns [edgeId] to [axis] by pulling both of its nodes to one shared coordinate.
     *
     * A horizontal wall gets the mean `y` of its ends, a vertical one the mean `x`. This is the
     * least total movement of the two nodes and, unlike a rotation that keeps the wall length, it
     * changes only one coordinate. That matters because nodes are shared: straightening the
     * perpendicular walls afterwards does not tilt the walls already straightened, so a sketch can
     * be turned into a rectangle one wall at a time.
     *
     * Node ids, contours and dimensions stay as they are; neighbouring walls follow the moved
     * nodes and may change their angle. A dimension on the aligned wall or next to it then
     * disagrees with the drawing and is marked as such, which is the normal rule for a shape edit
     * (ADR 0012).
     *
     * Returns the same instance when the edge is unknown or already lies on the axis, when the
     * result would be shorter than [PlanGeometry.MIN_SEGMENT], or when pulling a node would
     * collapse a wall that touches it. The sheet is never changed: the new coordinates lie between
     * the old ones.
     */
    fun alignEdge(
        document: PlanDocument,
        edgeId: String,
        axis: PlanAxis,
    ): PlanDocument {
        val edge = document.edges.firstOrNull { it.id == edgeId } ?: return document
        val start = document.nodes.firstOrNull { it.id == edge.startNodeId } ?: return document
        val end = document.nodes.firstOrNull { it.id == edge.endNodeId } ?: return document
        if (start.id == end.id) return document

        val sharedY = (start.y + end.y) / 2
        val sharedX = (start.x + end.x) / 2
        val startAligned = when (axis) {
            PlanAxis.HORIZONTAL -> PlanPoint(start.x, sharedY)
            PlanAxis.VERTICAL -> PlanPoint(sharedX, start.y)
        }
        val endAligned = when (axis) {
            PlanAxis.HORIZONTAL -> PlanPoint(end.x, sharedY)
            PlanAxis.VERTICAL -> PlanPoint(sharedX, end.y)
        }
        if (startAligned == PlanPoint(start.x, start.y) && endAligned == PlanPoint(end.x, end.y)) {
            return document
        }
        if (distance(startAligned, endAligned) < PlanGeometry.MIN_SEGMENT) return document

        val moved = mapOf(start.id to startAligned, end.id to endAligned)
        val nodesById = document.nodes.associateBy { it.id }
        val collapsesWall = document.edges.any { other ->
            if (other.id == edge.id) return@any false
            if (other.startNodeId !in moved && other.endNodeId !in moved) return@any false
            val otherStart = moved[other.startNodeId]
                ?: nodesById[other.startNodeId]?.let { PlanPoint(it.x, it.y) }
                ?: return@any false
            val otherEnd = moved[other.endNodeId]
                ?: nodesById[other.endNodeId]?.let { PlanPoint(it.x, it.y) }
                ?: return@any false
            distance(otherStart, otherEnd) < PlanGeometry.MIN_SEGMENT
        }
        if (collapsesWall) return document

        return document.copy(
            nodes = document.nodes.map { node ->
                val aligned = moved[node.id]
                if (aligned != null) node.copy(x = aligned.x, y = aligned.y) else node
            },
        )
    }

    /**
     * Removes the edge [edgeId] and drops nodes that no longer belong to any edge.
     *
     * A contour is a chain of connected edges, so removing a middle edge splits it: the leftovers
     * become separate contours instead of one contour whose edges are no longer connected.
     * [newId] is called for the contours created by a split.
     *
     * Removing the last wall of a T junction leaves the two collinear halves of the straight wall
     * behind; they are merged back, so deleting a branch restores the wall it was attached to. The
     * merge follows [mergeEdgesAtNode] and therefore happens only when exactly two walls remain at
     * the node; a star with more rays keeps its junction until the last extra ray is removed
     * (ADR 0045).
     */
    fun removeEdge(
        document: PlanDocument,
        edgeId: String,
        newId: () -> String,
    ): PlanDocument = removeEdgeDetailed(document, edgeId, newId).document

    /** [removeEdge] plus the collinear merges it caused, for a caller that stores data on edges. */
    fun removeEdgeDetailed(
        document: PlanDocument,
        edgeId: String,
        newId: () -> String,
    ): PlanEditResult {
        val edge = document.edges.firstOrNull { it.id == edgeId }
            ?: return PlanEditResult(document)
        val endpoints = listOf(edge.startNodeId, edge.endNodeId).distinct()

        var current = removeEdgeOnly(document, edgeId, newId)
        val merges = mutableListOf<PlanEdgeMergeEvent>()
        endpoints.forEach { nodeId ->
            if (current.nodes.none { it.id == nodeId }) return@forEach
            val candidate = mergeCandidate(current, nodeId) ?: return@forEach
            val keptLengthMm = edgeLengthMm(current, candidate.keptEdgeId)
            val merged = mergeEdgesAtNode(current, nodeId)
            if (merged !== current) {
                merges += PlanEdgeMergeEvent(
                    keptEdgeId = candidate.keptEdgeId,
                    removedEdgeId = candidate.removedEdgeId,
                    keptLengthMm = keptLengthMm,
                )
                current = merged
            }
        }
        return PlanEditResult(current, merges = merges)
    }

    private fun removeEdgeOnly(
        document: PlanDocument,
        edgeId: String,
        newId: () -> String,
    ): PlanDocument {
        val contours = mutableListOf<PlanContour>()
        document.contours.forEach { contour ->
            val remaining = contour.edges.filterNot { it.id == edgeId }
            if (remaining.isEmpty()) return@forEach
            connectedChains(remaining).forEachIndexed { index, chain ->
                contours += if (index == 0) contour.copy(edges = chain) else PlanContour(newId(), chain)
            }
        }

        return document.copy(
            contours = contours,
            calculations = document.calculations.withoutEdge(edgeId),
        )
            .withoutUnusedNodes()
            .let(PlanScale::normalize)
    }

    /**
     * Inserts a node on [edgeId] and replaces the edge with two independent edges.
     *
     * The node is placed at [at] projected onto the wall, so the shape does not change. The point
     * stays where the user touched, even on a grid-aligned wall, so its coordinate may be
     * fractional. Snapping it to the grid would move the mark away from the touch and, on a
     * slanted wall, bend the wall itself (ADR 0010).
     *
     * The first half keeps the id of the original edge, the second gets a new one. A dimension is
     * shared between the halves in proportion to their drawn lengths, so the values the user saw
     * stay meaningful and always sum to the original one (ADR 0042). Both halves keep the source
     * and the timestamp of the dimension. The split is one undo step.
     *
     * The sheet does not grow, because the new node lies inside the wall. A tap closer than
     * [PlanGeometry.MIN_SEGMENT] to an end is ignored: the stub would be invisible and impossible
     * to pick out of the two walls. Returns the same instance when the edge is unknown or no valid
     * point is left.
     */
    fun splitEdge(
        document: PlanDocument,
        edgeId: String,
        at: PlanPoint,
        newId: () -> String,
    ): PlanDocument = splitEdgeDetailed(document, edgeId, at, newId).document

    /** [splitEdge] plus the split event, for a caller that stores data on edges. */
    fun splitEdgeDetailed(
        document: PlanDocument,
        edgeId: String,
        at: PlanPoint,
        newId: () -> String,
    ): PlanEditResult {
        val split = splitEdgeAt(document, edgeId, at, existingNodeId = null, newId = newId)
            ?: return PlanEditResult(document)
        return PlanEditResult(split.document, splits = listOf(split.event))
    }

    /**
     * Replaces [edgeId] with two edges meeting at a new or already moved node.
     *
     * [existingNodeId] is used when a dragged node lands on the wall: the node becomes the split
     * point, so no second vertex is created on top of it. The point is assumed to be on the wall;
     * callers get it from [PlanGeometry.snapToEdge].
     */
    private fun splitEdgeAt(
        document: PlanDocument,
        edgeId: String,
        at: PlanPoint,
        existingNodeId: String?,
        newId: () -> String,
    ): SplitOutcome? {
        val split = edgeSplit(document, edgeId, at) ?: return null
        val edge = split.edge
        val nodesById = document.nodes.associateBy { it.id }
        val start = nodesById[edge.startNodeId] ?: return null
        val end = nodesById[edge.endNodeId] ?: return null
        val firstLength = hypot(split.point.x - start.x, split.point.y - start.y)
        val (firstDimension, secondDimension) = splitDimension(
            dimension = edge.dimension,
            firstLength = firstLength,
            totalLength = hypot(end.x - start.x, end.y - start.y),
        )

        val nodeId = existingNodeId ?: newId()
        val node = existingNodeId?.let { nodesById[it] } ?: run {
            if (existingNodeId != null) return null
            PlanNode(id = nodeId, x = split.point.x, y = split.point.y)
        }
        val first = edge.copy(endNodeId = nodeId, dimension = firstDimension)
        val second = PlanEdge(
            id = newId(),
            startNodeId = nodeId,
            endNodeId = edge.endNodeId,
            dimension = secondDimension,
        )

        var replaced = false
        val contours = document.contours.map { contour ->
            if (contour.edges.none { it.id == edgeId }) {
                contour
            } else {
                contour.copy(
                    edges = contour.edges.flatMap { current ->
                        if (current.id == edgeId) {
                            replaced = true
                            listOf(first, second)
                        } else {
                            listOf(current)
                        }
                    },
                )
            }
        }
        if (!replaced) return null

        val updated = PlanScale.normalize(
            document.copy(
                nodes = if (existingNodeId == null) document.nodes + node else document.nodes,
                contours = contours,
                calculations = document.calculations.withSplitEdge(edgeId, second.id),
            ),
        )
        return SplitOutcome(
            document = updated,
            event = PlanEdgeSplitEvent(
                edgeId = edgeId,
                secondEdgeId = second.id,
                nodeId = nodeId,
                firstLengthMm = document.mmPerUnit
                    ?.takeIf { it > 0.0 && it.isFinite() }
                    ?.let { firstLength * it },
            ),
        )
    }

    /**
     * Shares [dimension] between the two halves of a wall in proportion to their drawn lengths.
     *
     * The first half is rounded to whole millimeters and the second takes the remainder, so the
     * two values always sum to the original one exactly. Both halves keep the source and the
     * timestamp, because the halves describe the same measurement (ADR 0042). Returns `null` for
     * both when the value is unreadable or a half would round to zero.
     */
    private fun splitDimension(
        dimension: PlanDimension?,
        firstLength: Double,
        totalLength: Double,
    ): Pair<PlanDimension?, PlanDimension?> {
        if (dimension == null) return null to null
        val value = dimension.valueMm.toBigDecimalOrNull() ?: return null to null
        if (value.signum() <= 0 || firstLength <= 0.0 || totalLength <= 0.0) return null to null
        val ratio = BigDecimal.valueOf(firstLength).divide(
            BigDecimal.valueOf(totalLength),
            MathContext.DECIMAL64,
        )
        val firstValue = value.multiply(ratio).setScale(0, RoundingMode.HALF_UP)
        val secondValue = value.subtract(firstValue)
        if (firstValue.signum() <= 0 || secondValue.signum() <= 0) return null to null
        val firstCanonical = Length.canonical(firstValue) ?: return null to null
        val secondCanonical = Length.canonical(secondValue) ?: return null to null
        return dimension.copy(valueMm = firstCanonical) to
            dimension.copy(valueMm = secondCanonical)
    }

    private data class SplitOutcome(
        val document: PlanDocument,
        val event: PlanEdgeSplitEvent,
    )

    private data class StartResolution(
        val document: PlanDocument,
        val node: PlanNode,
        val split: PlanEdgeSplitEvent?,
    )

    private data class EndpointResolution(
        val document: PlanDocument,
        val node: PlanNode,
    )

    private data class EndpointCandidate(
        val node: PlanNode?,
        val edgeId: String?,
        val point: PlanPoint,
    )

    /** Start of a drawn segment: a node, then a wall, then the grid, exactly like the preview. */
    private fun resolveStart(
        document: PlanDocument,
        raw: PlanPoint,
        magnetRadius: Double,
        newId: () -> String,
    ): StartResolution {
        val magnet = PlanGeometry.nearestNode(document.nodes, raw, magnetRadius)
        if (magnet != null) return StartResolution(document, magnet, null)

        val edge = PlanGeometry.snapToEdge(document.nodes, document.contours, raw, magnetRadius)
        if (edge != null) {
            edge.endpointNode?.let { return StartResolution(document, it, null) }
            val split = splitEdgeAt(document, edge.edge.id, edge.point, null, newId)
            if (split != null) {
                return StartResolution(
                    document = split.document,
                    node = split.document.nodes.first { it.id == split.event.nodeId },
                    split = split.event,
                )
            }
        }

        val point = PlanGeometry.snapToGrid(raw)
        return StartResolution(document, PlanNode(id = newId(), x = point.x, y = point.y), null)
    }

    /** End of a drawn segment: the start point is already resolved, so [raw] is only the finger. */
    private fun endCandidate(
        document: PlanDocument,
        startPoint: PlanPoint,
        raw: PlanPoint,
        magnetRadius: Double,
    ): EndpointCandidate? {
        val magnet = PlanGeometry.nearestNode(document.nodes, raw, magnetRadius)
        if (magnet != null) {
            val point = PlanPoint(magnet.x, magnet.y)
            if (distance(startPoint, point) < PlanGeometry.MIN_SEGMENT) return null
            return EndpointCandidate(node = magnet, edgeId = null, point = point)
        }

        val edge = PlanGeometry.snapToEdge(document.nodes, document.contours, raw, magnetRadius)
        if (edge != null) {
            if (distance(startPoint, edge.point) < PlanGeometry.MIN_SEGMENT) return null
            return EndpointCandidate(
                node = edge.endpointNode,
                edgeId = if (edge.endpointNode == null) edge.edge.id else null,
                point = edge.point,
            )
        }

        val snap = PlanGeometry.snapSegment(document.nodes, startPoint, raw, magnetRadius)
            ?: return null
        return EndpointCandidate(node = snap.node, edgeId = null, point = snap.point)
    }

    /**
     * Whether the segment from [start] to [end] would overlap an existing wall.
     *
     * An overlapping segment would duplicate the wall and count its area twice; two endpoints that
     * both landed on the same wall are the most common way to produce it, but starting inside a wall
     * and ending beyond its end overlaps it too (ADR 0044). Touching a wall at one point is allowed:
     * that is an ordinary T junction.
     */
    private fun PlanDocument.segmentOverlapsWall(start: PlanPoint, end: PlanPoint): Boolean {
        val dx = end.x - start.x
        val dy = end.y - start.y
        val lengthSquared = dx * dx + dy * dy
        if (lengthSquared < PlanGeometry.MIN_SEGMENT * PlanGeometry.MIN_SEGMENT) return false
        val nodesById = nodes.associateBy { it.id }
        val length = hypot(dx, dy)
        val tolerance = EDGE_ATTACH_EPSILON * length
        return edges.any { edge ->
            val first = nodesById[edge.startNodeId] ?: return@any false
            val second = nodesById[edge.endNodeId] ?: return@any false
            val firstCross = dx * (first.y - start.y) - dy * (first.x - start.x)
            val secondCross = dx * (second.y - start.y) - dy * (second.x - start.x)
            if (abs(firstCross) > tolerance || abs(secondCross) > tolerance) return@any false

            val firstOffset = ((first.x - start.x) * dx + (first.y - start.y) * dy) / lengthSquared
            val secondOffset = ((second.x - start.x) * dx + (second.y - start.y) * dy) / lengthSquared
            val overlapStart = maxOf(0.0, minOf(firstOffset, secondOffset))
            val overlapEnd = minOf(1.0, maxOf(firstOffset, secondOffset))
            overlapEnd - overlapStart > EDGE_ATTACH_EPSILON
        }
    }

    private fun edgeLengthMm(document: PlanDocument, edgeId: String): Double? {
        val scale = document.mmPerUnit?.takeIf { it > 0.0 && it.isFinite() } ?: return null
        val edge = document.edges.firstOrNull { it.id == edgeId } ?: return null
        val nodesById = document.nodes.associateBy { it.id }
        val start = nodesById[edge.startNodeId] ?: return null
        val end = nodesById[edge.endNodeId] ?: return null
        return hypot(end.x - start.x, end.y - start.y) * scale
    }

    /** The two edges [mergeEdgesAtNode] joins and the identifier the merged edge keeps. */
    data class PlanEdgeMerge(val keptEdgeId: String, val removedEdgeId: String)

    /**
     * Whether [mergeEdgesAtNode] would join the edges at [nodeId], and which edges those are.
     *
     * The screen uses this to explain a refusal: a node that joins more than two walls, edges of
     * different contours, or two walls that are not collinear cannot be merged.
     */
    fun mergeCandidate(document: PlanDocument, nodeId: String): PlanEdgeMerge? {
        val plan = mergePlan(document, nodeId) ?: return null
        return PlanEdgeMerge(keptEdgeId = plan.keptEdgeId, removedEdgeId = plan.removedEdgeId)
    }

    /**
     * Joins the two edges meeting at [nodeId] into one when they form a straight line, or returns
     * the same instance when they do not.
     *
     * The merged edge keeps the id of the edge that ends at the node and spans both halves, so a
     * wall calculation that selected either half still measures the whole wall. The node is
     * dropped, a scale that pointed at the removed edge follows the merged one, and the contour
     * order is rotated when the node was the seam of a closed contour.
     *
     * Dimensions are combined, not guessed: two readable values are summed exactly and the sum
     * keeps the source and timestamp of the newer one; if only one half was measured, the merged
     * edge has no dimension, because the measured part is not the whole wall (ADR 0043).
     */
    fun mergeEdgesAtNode(document: PlanDocument, nodeId: String): PlanDocument {
        val plan = mergePlan(document, nodeId) ?: return document
        val contours = document.contours.map { contour ->
            if (contour.id == plan.contourId) contour.copy(edges = plan.edges) else contour
        }
        val scaleEdgeId = if (document.scaleEdgeId == plan.removedEdgeId) {
            plan.keptEdgeId
        } else {
            document.scaleEdgeId
        }
        return document.copy(
            contours = contours,
            calculations = document.calculations.withMergedEdge(
                keptEdgeId = plan.keptEdgeId,
                removedEdgeId = plan.removedEdgeId,
            ),
            scaleEdgeId = scaleEdgeId,
        )
            .withoutUnusedNodes()
            .let(PlanScale::normalize)
    }

    private data class MergePlan(
        val contourId: String,
        val edges: List<PlanEdge>,
        val keptEdgeId: String,
        val removedEdgeId: String,
    )

    private fun mergePlan(document: PlanDocument, nodeId: String): MergePlan? {
        val node = document.nodes.firstOrNull { it.id == nodeId } ?: return null
        val incident = document.contours.flatMap { contour ->
            contour.edges.map { contour to it }
        }.filter { (_, edge) ->
            edge.startNodeId == nodeId || edge.endNodeId == nodeId
        }
        // A node with more than two walls is a junction: joining any pair would change the other
        // walls, and two contours meeting at a node are not one straight wall either.
        if (incident.size != 2) return null
        val contour = incident.first().first
        if (incident.any { it.first.id != contour.id }) return null

        val incoming = incident.map { it.second }.firstOrNull {
            it.endNodeId == nodeId && it.startNodeId != nodeId
        } ?: return null
        val outgoing = incident.map { it.second }.firstOrNull {
            it.startNodeId == nodeId && it.endNodeId != nodeId
        } ?: return null

        // The seam of a closed contour is adjacent across the end of the list. Rotating that list
        // lets the pair be replaced like any other and keeps the contour a proper chain.
        val edges = if (
            contour.edges.size >= 2 &&
            contour.edges.last().endNodeId == nodeId &&
            contour.edges.first().startNodeId == nodeId
        ) {
            listOf(contour.edges.last()) + contour.edges.dropLast(1)
        } else {
            contour.edges
        }
        val index = edges.indexOfFirst { it.id == incoming.id }
        if (index < 0 || edges.getOrNull(index + 1)?.id != outgoing.id) return null

        val nodesById = document.nodes.associateBy { it.id }
        val startNode = nodesById[incoming.startNodeId] ?: return null
        val endNode = nodesById[outgoing.endNodeId] ?: return null
        if (!isStraightThrough(
                start = PlanPoint(startNode.x, startNode.y),
                middle = PlanPoint(node.x, node.y),
                end = PlanPoint(endNode.x, endNode.y),
            )
        ) {
            return null
        }

        val mergedEdge = PlanEdge(
            id = incoming.id,
            startNodeId = incoming.startNodeId,
            endNodeId = outgoing.endNodeId,
            dimension = mergedDimension(incoming.dimension, outgoing.dimension),
        )
        return MergePlan(
            contourId = contour.id,
            edges = edges.take(index) + mergedEdge + edges.drop(index + 2),
            keptEdgeId = incoming.id,
            removedEdgeId = outgoing.id,
        )
    }

    /**
     * Whether [middle] lies strictly inside the segment from [start] to [end] and runs along it.
     *
     * The tolerance is tiny on purpose: a node inserted into a wall stays on it to floating
     * precision, while a wall that was moved, aligned or bent is not collinear and is not merged.
     */
    private fun isStraightThrough(start: PlanPoint, middle: PlanPoint, end: PlanPoint): Boolean {
        val ax = middle.x - start.x
        val ay = middle.y - start.y
        val bx = end.x - middle.x
        val by = end.y - middle.y
        val firstLength = hypot(ax, ay)
        val secondLength = hypot(bx, by)
        if (firstLength <= 0.0 || secondLength <= 0.0) return false
        if (ax * bx + ay * by <= 0.0) return false
        val cross = ax * by - ay * bx
        return abs(cross) <= MERGE_COLLINEAR_TOLERANCE * firstLength * secondLength
    }

    private fun mergedDimension(
        first: PlanDimension?,
        second: PlanDimension?,
    ): PlanDimension? {
        if (first == null || second == null) return null
        val firstValue = first.valueMm.toBigDecimalOrNull() ?: return null
        val secondValue = second.valueMm.toBigDecimalOrNull() ?: return null
        val mergedValue = Length.canonical(firstValue + secondValue) ?: return null
        val newer = if (second.updatedAt > first.updatedAt) second else first
        return PlanDimension(
            valueMm = mergedValue,
            source = newer.source,
            updatedAt = maxOf(first.updatedAt, second.updatedAt),
        )
    }

    /**
     * Whether [splitEdge] would change [document].
     *
     * A tap too close to an end does not promise a split that is then silently ignored.
     */
    fun canSplitEdge(document: PlanDocument, edgeId: String, at: PlanPoint): Boolean =
        edgeSplit(document, edgeId, at) != null

    /** Where [edgeId] would be split, or `null` when no valid point is left. */
    private fun edgeSplit(
        document: PlanDocument,
        edgeId: String,
        at: PlanPoint,
    ): EdgeSplit? {
        val edge = document.edges.firstOrNull { it.id == edgeId } ?: return null
        val start = document.nodes.firstOrNull { it.id == edge.startNodeId } ?: return null
        val end = document.nodes.firstOrNull { it.id == edge.endNodeId } ?: return null
        val startPoint = PlanPoint(start.x, start.y)
        val endPoint = PlanPoint(end.x, end.y)
        if (distance(startPoint, endPoint) < 2 * PlanGeometry.MIN_SEGMENT) return null

        val projected = PlanGeometry.projectOnEdge(document.nodes, edge, at) ?: return null
        if (
            distance(startPoint, projected) < PlanGeometry.MIN_SEGMENT ||
            distance(projected, endPoint) < PlanGeometry.MIN_SEGMENT
        ) {
            return null
        }
        return EdgeSplit(edge, projected)
    }

    private fun distance(first: PlanPoint, second: PlanPoint): Double =
        hypot(second.x - first.x, second.y - first.y)

    /** Edge picked for a split and the point of it where the new node goes. */
    private data class EdgeSplit(val edge: PlanEdge, val point: PlanPoint)

    /**
     * Splits edges, whose order is preserved, into maximal chains: each edge of a chain starts
     * where the previous one ends.
     */
    private fun connectedChains(edges: List<PlanEdge>): List<List<PlanEdge>> {
        val chains = mutableListOf<List<PlanEdge>>()
        var current = mutableListOf<PlanEdge>()
        edges.forEach { edge ->
            val previous = current.lastOrNull()
            if (previous != null && previous.endNodeId != edge.startNodeId) {
                chains += current
                current = mutableListOf()
            }
            current += edge
        }
        if (current.isNotEmpty()) chains += current
        return chains
    }

    fun clearDrawing(document: PlanDocument): PlanDocument =
        PlanScale.normalize(
            document.copy(nodes = emptyList(), contours = emptyList(), calculations = emptyList()),
        )

    /**
     * Attaches [dimension] to the edge [edgeId] and refits the drawing, see [PlanScale].
     *
     * Returns the same instance when the edge is unknown or already carries this dimension, which
     * keeps a repeated rangefinder reading out of the undo history.
     */
    fun setDimension(
        document: PlanDocument,
        edgeId: String,
        dimension: PlanDimension,
    ): PlanDocument = PlanScale.applyDimension(document, edgeId, dimension)

    /** Removes the dimension of [edgeId]; the drawing keeps the shape it has. */
    fun removeDimension(document: PlanDocument, edgeId: String): PlanDocument =
        PlanScale.normalize(
            document.replaceEdge(edgeId) { edge ->
                if (edge.dimension == null) edge else edge.copy(dimension = null)
            },
        )

    /**
     * Fits the sheet to the drawing: grows it when a node is outside it, and trims it back when the
     * plan is already scaled and the sheet is larger than the drawing.
     *
     * Edits keep the invariant themselves. This is the repair path for a document written by an
     * older version: the sheet could be capped below the drawing, or left oversized after a
     * dimension reshaped the plan. A sketch without dimensions is never trimmed, so opening it does
     * not change the resolution it was drawn for. Returns the same instance when the sheet already
     * matches the drawing.
     */
    fun fitWorldToDrawing(document: PlanDocument): PlanDocument {
        val fitted = document.withWorldFittingDrawing()
        return if (fitted.mmPerUnit == null) fitted else fitted.withWorldTrimmedToDrawing()
    }

    /** Reattaches calculation references from a merged edge to the one that absorbed it. */
    private fun List<PlanCalculation>.withMergedEdge(
        keptEdgeId: String,
        removedEdgeId: String,
    ): List<PlanCalculation> = map { calculation ->
        if (removedEdgeId !in calculation.edgeIds) {
            calculation
        } else {
            calculation.copy(
                edgeIds = calculation.edgeIds
                    .map { if (it == removedEdgeId) keptEdgeId else it }
                    .distinct(),
            )
        }
    }

    /** Keeps a length calculation total after one of its edges is split into two halves. */
    private fun List<PlanCalculation>.withSplitEdge(
        edgeId: String,
        secondId: String,
    ): List<PlanCalculation> = map { calculation ->
        if (edgeId !in calculation.edgeIds) {
            calculation
        } else {
            calculation.copy(
                edgeIds = calculation.edgeIds.flatMap { id ->
                    if (id == edgeId) listOf(id, secondId) else listOf(id)
                },
            )
        }
    }

    /** Drops a removed edge from length calculations; area calculations are left to become invalid. */
    private fun List<PlanCalculation>.withoutEdge(edgeId: String): List<PlanCalculation> =
        map { calculation ->
            if (edgeId !in calculation.edgeIds) {
                calculation
            } else {
                calculation.copy(edgeIds = calculation.edgeIds.filterNot { it == edgeId })
            }
        }

    private fun List<PlanNode>.plusIfAbsent(node: PlanNode): List<PlanNode> =
        if (any { it.id == node.id }) this else this + node

    private fun PlanDocument.withoutUnusedNodes(): PlanDocument {
        val used = contours
            .flatMap { contour -> contour.edges }
            .flatMap { edge -> listOf(edge.startNodeId, edge.endNodeId) }
            .toSet()
        return copy(nodes = nodes.filter { it.id in used })
    }

    /**
     * Reattaches every edge of [movedId] to [targetId] and drops the empty node.
     *
     * Returns `null` when both nodes already have a wall to the same neighbour: after welding those
     * walls would be duplicates, and silently deleting one would lose its dimension.
     */
    private fun PlanDocument.mergeNodeInto(movedId: String, targetId: String): PlanDocument? {
        if (!PlanGeometry.canWeldNodes(edges, movedId, targetId)) return null

        val merged = contours.map { contour ->
            contour.copy(
                edges = contour.edges.map { edge ->
                    edge.copy(
                        startNodeId = if (edge.startNodeId == movedId) targetId else edge.startNodeId,
                        endNodeId = if (edge.endNodeId == movedId) targetId else edge.endNodeId,
                    )
                },
            )
        }
        return copy(contours = merged).withoutUnusedNodes()
    }
}

/**
 * Rebuilds the document with [change] applied to one edge; unchanged instances are preserved so
 * that callers can detect a no-op by identity.
 */
internal fun PlanDocument.replaceEdge(
    edgeId: String,
    change: (PlanEdge) -> PlanEdge,
): PlanDocument {
    var changed = false
    val contours = contours.map { contour ->
        if (contour.edges.none { it.id == edgeId }) return@map contour
        contour.copy(
            edges = contour.edges.map { edge ->
                if (edge.id != edgeId) {
                    edge
                } else {
                    change(edge).also { updated -> if (updated !== edge) changed = true }
                }
            },
        )
    }
    if (!changed) return this
    return copy(contours = contours)
}

/**
 * Grows the sheet so that every node stays inside it, shifting the drawing when a node went left of
 * or above the origin. Returns the same instance when the drawing already fits.
 */
internal fun PlanDocument.withWorldFittingDrawing(): PlanDocument {
    val growth = PlanGeometry.growWorldToFit(world, nodes.map { PlanPoint(it.x, it.y) })
        ?: return this
    val moved = if (growth.shift.x == 0.0 && growth.shift.y == 0.0) {
        nodes
    } else {
        nodes.map { it.copy(x = it.x + growth.shift.x, y = it.y + growth.shift.y) }
    }
    return copy(world = growth.size, nodes = moved)
}

/**
 * Fits the sheet to the drawing and centres the drawing on it; see
 * [PlanGeometry.trimWorldToDrawing].
 *
 * Called after a dimension reshapes the plan: the fitted drawing can become much smaller than the
 * sheet it once grew into, and that sheet would leave the plan in a corner of empty grid.
 */
internal fun PlanDocument.withWorldTrimmedToDrawing(): PlanDocument {
    val trim = PlanGeometry.trimWorldToDrawing(world, nodes.map { PlanPoint(it.x, it.y) })
        ?: return this
    val moved = nodes.map { it.copy(x = it.x + trim.shift.x, y = it.y + trim.shift.y) }
    return copy(world = trim.size, nodes = moved)
}
