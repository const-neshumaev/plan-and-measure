package com.planmeasure.plans

import com.planmeasure.units.Length
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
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

object PlanEditing {

    /**
     * How far two walls may deviate from one straight line and still be joined.
     *
     * The value is the sine of the angle between them. It is deliberately tiny: only a node that
     * was inserted into a wall qualifies, not a kink the user has not noticed.
     */
    private const val MERGE_COLLINEAR_TOLERANCE = 1e-9

    /**
     * Adds a segment from [from] to [to] snapped by [PlanGeometry].
     *
     * [newId] is called for every node, edge and contour that has to be created. A segment pulled
     * past the border grows the sheet. Returns the same instance when the gesture produces no
     * usable segment.
     */
    fun addSegment(
        document: PlanDocument,
        from: PlanPoint,
        to: PlanPoint,
        magnetRadius: Double,
        newId: () -> String,
    ): PlanDocument {
        val magnetStart = PlanGeometry.nearestNode(document.nodes, from, magnetRadius)
        val startNode = magnetStart ?: PlanGeometry.snapToGrid(from).let {
            PlanNode(id = newId(), x = it.x, y = it.y)
        }
        val startPoint = PlanPoint(startNode.x, startNode.y)

        val snap = PlanGeometry.snapSegment(document.nodes, startPoint, to, magnetRadius)
            ?: return document
        val endNode = snap.node ?: PlanNode(id = newId(), x = snap.point.x, y = snap.point.y)
        if (endNode.id == startNode.id) return document

        val nodes = document.nodes
            .plusIfAbsent(startNode)
            .plusIfAbsent(endNode)
        val edge = PlanEdge(id = newId(), startNodeId = startNode.id, endNodeId = endNode.id)

        val contourIndex = document.contours.indexOfLast { contour ->
            !contour.isClosed && contour.edges.lastOrNull()?.endNodeId == startNode.id
        }
        val contours = if (contourIndex >= 0) {
            document.contours.mapIndexed { index, contour ->
                if (index == contourIndex) contour.copy(edges = contour.edges + edge) else contour
            }
        } else {
            document.contours + PlanContour(id = newId(), edges = listOf(edge))
        }

        return document.copy(nodes = nodes, contours = contours).withWorldFittingDrawing()
    }

    /**
     * Moves [nodeId] to [to], snapped to the grid by [PlanGeometry.snapNodeMove].
     *
     * A node is shared by every edge that touches it, so the whole shape follows it. Dropping the
     * node on another vertex welds the two together: the edges of the moved node are reattached to
     * the target, and the empty node disappears. A node pulled past the border grows the sheet.
     * Returns the same instance when the node is unknown, the target would collapse an incident
     * edge or welding would create two walls between the same pair of nodes.
     *
     * [magnetRadius] is in world units and comes from the same screen distance as the magnet of a
     * drawn segment, so both tools feel alike.
     */
    fun moveNode(
        document: PlanDocument,
        nodeId: String,
        to: PlanPoint,
        magnetRadius: Double = 0.0,
    ): PlanDocument {
        val node = document.nodes.firstOrNull { it.id == nodeId } ?: return document
        val target = PlanGeometry.snapNodeMove(
            nodes = document.nodes,
            edges = document.edges,
            node = node,
            raw = to,
            magnetRadius = magnetRadius,
        ) ?: return document

        val targetNode = PlanGeometry.nodeAt(document.nodes, target, excludeId = node.id)
        if (targetNode != null) {
            return document.mergeNodeInto(movedId = node.id, targetId = targetNode.id) ?: document
        }

        if (target.x == node.x && target.y == node.y) return document
        return document.copy(
            nodes = document.nodes.map { current ->
                if (current.id == nodeId) current.copy(x = target.x, y = target.y) else current
            },
        ).withWorldFittingDrawing()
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
     */
    fun removeEdge(
        document: PlanDocument,
        edgeId: String,
        newId: () -> String,
    ): PlanDocument {
        if (document.edges.none { it.id == edgeId }) return document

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
    ): PlanDocument {
        val split = edgeSplit(document, edgeId, at) ?: return document
        val edge = split.edge
        val nodesById = document.nodes.associateBy { it.id }
        val start = nodesById[edge.startNodeId] ?: return document
        val end = nodesById[edge.endNodeId] ?: return document
        val (firstDimension, secondDimension) = splitDimension(
            dimension = edge.dimension,
            firstLength = hypot(split.point.x - start.x, split.point.y - start.y),
            totalLength = hypot(end.x - start.x, end.y - start.y),
        )

        val node = PlanNode(id = newId(), x = split.point.x, y = split.point.y)
        val first = edge.copy(endNodeId = node.id, dimension = firstDimension)
        val second = PlanEdge(
            id = newId(),
            startNodeId = node.id,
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
        if (!replaced) return document

        return PlanScale.normalize(
            document.copy(
                nodes = document.nodes + node,
                contours = contours,
                calculations = document.calculations.withSplitEdge(edgeId, second.id),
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
        return dimension.copy(valueMm = Length.canonical(firstValue)) to
            dimension.copy(valueMm = Length.canonical(secondValue))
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
        val newer = if (second.updatedAt > first.updatedAt) second else first
        return PlanDimension(
            valueMm = Length.canonical(firstValue + secondValue),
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
