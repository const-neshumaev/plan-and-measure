package com.planmeasure.plans

import com.planmeasure.measurements.MeasurementSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanRectifyTest {

    @Test
    fun rectifiesRoughQuadrilateral() {
        val plan = quadrilateral()

        val result = PlanRectify.rectify(plan) as RectifyResult.Changed

        assertEquals(PlanPoint(2.5, 2.5), positionOf(result.document, "a"))
        assertEquals(PlanPoint(8.5, 2.5), positionOf(result.document, "b"))
        assertEquals(PlanPoint(8.5, 8.5), positionOf(result.document, "c"))
        assertEquals(PlanPoint(2.5, 8.5), positionOf(result.document, "d"))
        assertEquals(plan.edges.map { it.id }, result.document.edges.map { it.id })
        assertEquals(plan.world, result.document.world)
    }

    @Test
    fun keepsSplitWallCollinear() {
        val plan = documentWith(
            nodes = listOf(
                PlanNode("a", 2.0, 2.0),
                PlanNode("b", 5.0, 2.5),
                PlanNode("c", 8.0, 2.0),
                PlanNode("d", 9.0, 9.0),
                PlanNode("e", 3.0, 8.0),
            ),
            edges = listOf(
                PlanEdge("e0", "a", "b"),
                PlanEdge("e1", "b", "c"),
                PlanEdge("e2", "c", "d"),
                PlanEdge("e3", "d", "e"),
                PlanEdge("e4", "e", "a"),
            ),
        )

        val result = PlanRectify.rectify(plan) as RectifyResult.Changed

        val sharedY = (2.0 + 2.5 + 2.0) / 3.0
        assertEquals(sharedY, positionOf(result.document, "a")?.y ?: 0.0, 1e-9)
        assertEquals(sharedY, positionOf(result.document, "b")?.y ?: 0.0, 1e-9)
        assertEquals(sharedY, positionOf(result.document, "c")?.y ?: 0.0, 1e-9)
        // The split node keeps its place along the wall instead of following the mean.
        assertEquals(5.0, positionOf(result.document, "b")?.x ?: 0.0, 1e-9)
    }

    @Test
    fun rectifiesDiamondByAlternatingExact45DegreeWalls() {
        val plan = documentWith(
            nodes = listOf(
                PlanNode("a", 10.0, 0.0),
                PlanNode("b", 20.0, 10.0),
                PlanNode("c", 10.0, 20.0),
                PlanNode("d", 0.0, 10.0),
            ),
            edges = listOf(
                PlanEdge("e0", "a", "b"),
                PlanEdge("e1", "b", "c"),
                PlanEdge("e2", "c", "d"),
                PlanEdge("e3", "d", "a"),
            ),
        )

        val result = PlanRectify.rectify(plan) as RectifyResult.Changed

        assertEquals(PlanPoint(5.0, 5.0), positionOf(result.document, "a"))
        assertEquals(PlanPoint(15.0, 5.0), positionOf(result.document, "b"))
        assertEquals(PlanPoint(15.0, 15.0), positionOf(result.document, "c"))
        assertEquals(PlanPoint(5.0, 15.0), positionOf(result.document, "d"))
    }

    @Test
    fun rectifiesOpenChain() {
        val plan = documentWith(
            nodes = listOf(PlanNode("a", 0.0, 0.0), PlanNode("b", 10.0, 3.0)),
            edges = listOf(PlanEdge("e0", "a", "b")),
        )

        val result = PlanRectify.rectify(plan) as RectifyResult.Changed

        assertEquals(PlanPoint(0.0, 1.5), positionOf(result.document, "a"))
        assertEquals(PlanPoint(10.0, 1.5), positionOf(result.document, "b"))
    }

    @Test
    fun leavesOrthogonalSketchAndEmptyPlanUnchanged() {
        val rectangle = documentWith(
            nodes = listOf(
                PlanNode("a", 0.0, 0.0),
                PlanNode("b", 10.0, 0.0),
                PlanNode("c", 10.0, 10.0),
                PlanNode("d", 0.0, 10.0),
            ),
            edges = listOf(
                PlanEdge("e0", "a", "b"),
                PlanEdge("e1", "b", "c"),
                PlanEdge("e2", "c", "d"),
                PlanEdge("e3", "d", "a"),
            ),
        )

        assertSame(RectifyResult.Unchanged, PlanRectify.rectify(rectangle))
        val empty = PlanDocument(id = PLAN_ID, name = "Room", createdAt = 1_000L)
        assertSame(RectifyResult.Unchanged, PlanRectify.rectify(empty))
    }

    @Test
    fun refusesWhenAWallWouldCollapse() {
        val plan = documentWith(
            nodes = listOf(
                PlanNode("a", 0.0, 0.0),
                PlanNode("b", 10.0, 0.0),
                PlanNode("c", 5.0, 5.0),
            ),
            edges = listOf(
                PlanEdge("e0", "a", "b"),
                PlanEdge("e1", "b", "c"),
                PlanEdge("e2", "c", "a"),
            ),
        )

        assertEquals(
            RectifyResult.Failed(RectifyProblem.COLLAPSED_WALL),
            PlanRectify.rectify(plan),
        )
    }

    @Test
    fun refusesWhenWallsWouldOverlap() {
        val plan = documentWith(
            nodes = listOf(
                PlanNode("a", 0.0, 0.0),
                PlanNode("b", 10.0, 1.0),
                PlanNode("c", 5.0, 0.6),
            ),
            edges = listOf(
                PlanEdge("e0", "a", "b"),
                PlanEdge("e1", "b", "c"),
                PlanEdge("e2", "c", "a"),
            ),
        )

        assertEquals(
            RectifyResult.Failed(RectifyProblem.OVERLAPPING_WALLS),
            PlanRectify.rectify(plan),
        )
    }

    @Test
    fun keepsDimensionsAndScaleWithoutRefitting() {
        val base = quadrilateral()
        val dimension = PlanDimension(
            valueMm = "3000",
            source = MeasurementSource.MANUAL,
            updatedAt = 2_000L,
        )
        val plan = base.copy(
            mmPerUnit = 600.0,
            scaleEdgeId = "e0",
            contours = base.contours.map { contour ->
                contour.copy(
                    edges = contour.edges.map { edge ->
                        if (edge.id == "e0") edge.copy(dimension = dimension) else edge
                    },
                )
            },
        )

        val result = PlanRectify.rectify(plan) as RectifyResult.Changed

        assertEquals(dimension, result.document.edges.first { it.id == "e0" }.dimension)
        assertEquals(600.0, result.document.mmPerUnit ?: 0.0, 0.0)
        assertEquals("e0", result.document.scaleEdgeId)
        assertTrue(PlanScale.isMismatched(result.document, "e0"))
    }

    private fun quadrilateral(): PlanDocument = documentWith(
        nodes = listOf(
            PlanNode("a", 2.0, 2.0),
            PlanNode("b", 8.0, 3.0),
            PlanNode("c", 9.0, 9.0),
            PlanNode("d", 3.0, 8.0),
        ),
        edges = listOf(
            PlanEdge("e0", "a", "b"),
            PlanEdge("e1", "b", "c"),
            PlanEdge("e2", "c", "d"),
            PlanEdge("e3", "d", "a"),
        ),
    )

    private fun documentWith(
        nodes: List<PlanNode>,
        edges: List<PlanEdge>,
    ): PlanDocument = PlanDocument(
        id = PLAN_ID,
        name = "Room",
        createdAt = 1_000L,
        nodes = nodes,
        contours = listOf(PlanContour(id = "contour", edges = edges)),
    )

    private fun positionOf(document: PlanDocument, nodeId: String): PlanPoint? = document.nodes
        .firstOrNull { it.id == nodeId }
        ?.let { PlanPoint(it.x, it.y) }

    private companion object {
        const val PLAN_ID = "00000000-0000-0000-0000-000000000001"
    }
}
