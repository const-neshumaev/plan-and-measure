package com.planmeasure.plans

import kotlin.math.abs
import kotlin.math.hypot

/** Why [PlanRectify] refused to align a sketch to the axes. */
enum class RectifyProblem {
    /** An aligned wall would be shorter than [PlanGeometry.MIN_SEGMENT]. */
    COLLAPSED_WALL,

    /** Two aligned walls would lie on top of each other along one line. */
    OVERLAPPING_WALLS,
}

/** Outcome of [PlanRectify.rectify]. */
sealed interface RectifyResult {
    /** The sketch is empty or already aligned; there is nothing to change. */
    data object Unchanged : RectifyResult

    /** The aligned sketch; [document] is a new instance ready to be saved. */
    data class Changed(val document: PlanDocument) : RectifyResult

    /** The sketch cannot be aligned without breaking its shape. */
    data class Failed(val problem: RectifyProblem) : RectifyResult
}

/**
 * Makes every wall of a plan parallel to an axis.
 *
 * Each wall picks the axis it is closer to; a wall exactly at 45° alternates with the wall before
 * it in its contour, so a diamond becomes a rectangle instead of collapsing. Then coordinates are
 * solved globally: walls of one axis tie their nodes together, and every node gets the mean
 * coordinate of its group. That is the least-squares solution, and it is the same rule as
 * [PlanEditing.alignEdge] applied to the whole sketch at once.
 *
 * The result is rectilinear, not one rectangle: an L-shaped room stays L-shaped, and walls split
 * by a window stay collinear. Dimensions stay on their walls and are not refitted, so they may
 * become mismatched exactly as after any other shape edit (ADR 0012, 0026).
 *
 * New coordinates are means of old ones, so the drawing never leaves its former bounding box and
 * the sheet does not change.
 *
 * The aligned sketch is refused when a wall would collapse to a point or two walls would overlap
 * along one line. Crossing walls are allowed: a rectilinear sketch may have them, and they are a
 * separate concern. [rectify] judges only the result, so a problem that existed before the
 * transformation is reported too.
 */
object PlanRectify {

    private const val EPSILON = 1e-9

    fun rectify(document: PlanDocument): RectifyResult {
        if (document.edges.isEmpty()) return RectifyResult.Unchanged

        val orientations = edgeOrientations(document) ?: return RectifyResult.Unchanged
        val aligned = alignedNodes(document, orientations) ?: return RectifyResult.Unchanged
        val changed = document.nodes.any { node ->
            val point = aligned[node.id] ?: return@any false
            point.x != node.x || point.y != node.y
        }
        if (!changed) return RectifyResult.Unchanged

        val candidate = document.copy(
            nodes = document.nodes.map { node ->
                val point = aligned[node.id]
                if (point != null) node.copy(x = point.x, y = point.y) else node
            },
        )
        val problem = findProblem(candidate)
        return if (problem == null) {
            RectifyResult.Changed(candidate)
        } else {
            RectifyResult.Failed(problem)
        }
    }

    /** Axis of every edge, or `null` when the document references a missing node. */
    private fun edgeOrientations(document: PlanDocument): Map<String, PlanAxis>? {
        val nodesById = document.nodes.associateBy { it.id }
        val orientations = HashMap<String, PlanAxis>()
        document.contours.forEach { contour ->
            var previous: PlanAxis? = null
            contour.edges.forEach { edge ->
                val start = nodesById[edge.startNodeId] ?: return null
                val end = nodesById[edge.endNodeId] ?: return null
                val dx = abs(end.x - start.x)
                val dy = abs(end.y - start.y)
                val axis = when {
                    dx > dy -> PlanAxis.HORIZONTAL
                    dy > dx -> PlanAxis.VERTICAL
                    previous == PlanAxis.HORIZONTAL -> PlanAxis.VERTICAL
                    previous == PlanAxis.VERTICAL -> PlanAxis.HORIZONTAL
                    else -> PlanAxis.HORIZONTAL
                }
                orientations[edge.id] = axis
                previous = axis
            }
        }
        return orientations
    }

    /**
     * New position of every node, or `null` when the document is malformed.
     *
     * Horizontal walls share `y` between their nodes and vertical walls share `x`; each connected
     * group of nodes gets the mean of its original coordinate, which minimises total movement.
     */
    private fun alignedNodes(
        document: PlanDocument,
        orientations: Map<String, PlanAxis>,
    ): Map<String, PlanPoint>? {
        val nodesById = document.nodes.associateBy { it.id }
        if (nodesById.size != document.nodes.size) return null

        val xLinks = HashMap<String, MutableSet<String>>()
        val yLinks = HashMap<String, MutableSet<String>>()
        document.edges.forEach { edge ->
            val axis = orientations[edge.id] ?: return null
            if (edge.startNodeId !in nodesById || edge.endNodeId !in nodesById) return null
            when (axis) {
                PlanAxis.HORIZONTAL -> link(yLinks, edge.startNodeId, edge.endNodeId)
                PlanAxis.VERTICAL -> link(xLinks, edge.startNodeId, edge.endNodeId)
            }
        }

        val xMeans = componentMeans(xLinks) { id -> nodesById[id]?.x } ?: return null
        val yMeans = componentMeans(yLinks) { id -> nodesById[id]?.y } ?: return null
        return document.nodes.associate { node ->
            node.id to PlanPoint(
                x = xMeans[node.id] ?: node.x,
                y = yMeans[node.id] ?: node.y,
            )
        }
    }

    private fun link(
        links: MutableMap<String, MutableSet<String>>,
        first: String,
        second: String,
    ) {
        links.getOrPut(first) { mutableSetOf() } += second
        links.getOrPut(second) { mutableSetOf() } += first
    }

    private fun componentMeans(
        links: Map<String, Set<String>>,
        coordinate: (String) -> Double?,
    ): Map<String, Double>? {
        val means = HashMap<String, Double>()
        val visited = HashSet<String>()
        links.keys.forEach { start ->
            if (start in visited) return@forEach
            val component = mutableListOf<String>()
            val queue = ArrayDeque<String>()
            queue.addLast(start)
            visited.add(start)
            while (queue.isNotEmpty()) {
                val id = queue.removeFirst()
                component += id
                links[id]?.forEach { next ->
                    if (visited.add(next)) queue.addLast(next)
                }
            }
            var sum = 0.0
            for (id in component) {
                val value = coordinate(id) ?: return null
                sum += value
            }
            val mean = sum / component.size
            component.forEach { id -> means[id] = mean }
        }
        return means
    }

    private fun findProblem(document: PlanDocument): RectifyProblem? {
        val positions = document.nodes.associate { it.id to PlanPoint(it.x, it.y) }
        val segments = ArrayList<Segment>(document.edges.size)
        document.edges.forEach { edge ->
            val start = positions[edge.startNodeId] ?: return RectifyProblem.COLLAPSED_WALL
            val end = positions[edge.endNodeId] ?: return RectifyProblem.COLLAPSED_WALL
            if (hypot(end.x - start.x, end.y - start.y) < PlanGeometry.MIN_SEGMENT) {
                return RectifyProblem.COLLAPSED_WALL
            }
            segments += Segment(start, end)
        }
        for (first in segments.indices) {
            for (second in first + 1 until segments.size) {
                if (segmentsOverlap(segments[first], segments[second])) {
                    return RectifyProblem.OVERLAPPING_WALLS
                }
            }
        }
        return null
    }

    /** Whether two axis-aligned segments share a stretch of one line, not just a point. */
    private fun segmentsOverlap(first: Segment, second: Segment): Boolean {
        val firstHorizontal = first.start.y == first.end.y
        val secondHorizontal = second.start.y == second.end.y
        return when {
            firstHorizontal && secondHorizontal ->
                abs(first.start.y - second.start.y) <= EPSILON &&
                    overlapLength(first.start.x, first.end.x, second.start.x, second.end.x) >
                    EPSILON
            !firstHorizontal && !secondHorizontal ->
                abs(first.start.x - second.start.x) <= EPSILON &&
                    overlapLength(first.start.y, first.end.y, second.start.y, second.end.y) >
                    EPSILON
            else -> false
        }
    }

    private fun overlapLength(
        firstStart: Double,
        firstEnd: Double,
        secondStart: Double,
        secondEnd: Double,
    ): Double {
        val start = maxOf(minOf(firstStart, firstEnd), minOf(secondStart, secondEnd))
        val end = minOf(maxOf(firstStart, firstEnd), maxOf(secondStart, secondEnd))
        return end - start
    }

    private data class Segment(val start: PlanPoint, val end: PlanPoint)
}
