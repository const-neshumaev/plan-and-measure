package com.planmeasure.plan3d

import com.planmeasure.plans.PlanPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class Plan3dGeometryTest {

    @Test
    fun aWallWithoutOpeningsIsOneRectangle() {
        val loops = Plan3dGeometry.wallOutline(LENGTH, HEIGHT, emptyList())

        assertEquals(1, loops.size)
        assertEquals(4, loops.single().size)
        assertEquals(LENGTH * HEIGHT, loopArea(loops.single()), TOLERANCE)
    }

    @Test
    fun aDoorOnTheFloorCutsANotchIntoTheOutline() {
        val door = rect(offset = 1000.0, bottom = 0.0, width = 900.0, height = 2000.0)

        val loops = Plan3dGeometry.wallOutline(LENGTH, HEIGHT, listOf(door))

        assertEquals(1, loops.size)
        val loop = loops.single()
        assertTrue(hasPoint(loop, 1000.0, 0.0))
        assertTrue(hasPoint(loop, 1900.0, 0.0))
        assertTrue(hasPoint(loop, 1000.0, 2000.0))
        assertTrue(hasPoint(loop, 1900.0, 2000.0))
        assertFalse(
            "the floor boundary must not run under the door",
            hasSegment(loop, 1000.0, 0.0, 1900.0, 0.0),
        )
        assertEquals(LENGTH * HEIGHT - 900.0 * 2000.0, loopArea(loop), TOLERANCE)
    }

    @Test
    fun aDoorReachingTheFloorAndTheSideEdgeRemovesTheWallCorner() {
        val door = rect(offset = 0.0, bottom = 0.0, width = 900.0, height = 2000.0)

        val loop = Plan3dGeometry.wallOutline(LENGTH, HEIGHT, listOf(door)).single()

        assertFalse(hasPoint(loop, 0.0, 0.0))
        assertTrue(hasPoint(loop, 0.0, 2000.0))
        assertTrue(hasPoint(loop, 900.0, 0.0))
        assertEquals(LENGTH * HEIGHT - 900.0 * 2000.0, loopArea(loop), TOLERANCE)
    }

    @Test
    fun aWindowInsideTheWallIsASeparateLoop() {
        val window = rect(offset = 1000.0, bottom = 900.0, width = 1400.0, height = 1500.0)

        val areas = Plan3dGeometry.wallOutline(LENGTH, HEIGHT, listOf(window))
            .map { loopArea(it) }
            .sortedDescending()

        assertEquals(2, areas.size)
        assertEquals(LENGTH * HEIGHT, areas[0], TOLERANCE)
        assertEquals(1400.0 * 1500.0, areas[1], TOLERANCE)
    }

    @Test
    fun anOpeningFromFloorToCeilingSplitsTheWallInTwo() {
        val opening = rect(offset = 1000.0, bottom = 0.0, width = 900.0, height = HEIGHT)

        val areas = Plan3dGeometry.wallOutline(LENGTH, HEIGHT, listOf(opening))
            .map { loopArea(it) }
            .sorted()

        assertEquals(2, areas.size)
        assertEquals(1000.0 * HEIGHT, areas[0], TOLERANCE)
        assertEquals((LENGTH - 1900.0) * HEIGHT, areas[1], TOLERANCE)
    }

    @Test
    fun invalidOpeningsDoNotChangeTheOutline() {
        val invalid = rect(offset = 0.0, bottom = 0.0, width = 0.0, height = 500.0)

        val loops = Plan3dGeometry.wallOutline(LENGTH, HEIGHT, listOf(invalid))

        assertEquals(1, loops.size)
        assertEquals(4, loops.single().size)
    }

    @Test
    fun overlappingOpeningsAreReportedButTouchingOnesAreNot() {
        val first = rect(0.0, 0.0, 1000.0, 1000.0, id = "a")
        val second = rect(500.0, 500.0, 1000.0, 1000.0, id = "b")
        val touching = rect(1000.0, 0.0, 500.0, 500.0, id = "c")

        assertEquals(
            setOf("a", "b"),
            Plan3dGeometry.overlappingOpeningIds(listOf(first, second)),
        )
        assertTrue(Plan3dGeometry.overlappingOpeningIds(listOf(first, touching)).isEmpty())
    }

    @Test
    fun aGestureBoxOutsideTheFaceIsReported() {
        val inside = Plan3dOpeningBox(0.0, 0.0, 1000.0, 1000.0)
        val outside = Plan3dOpeningBox(3500.0, 0.0, 1000.0, 1000.0)

        assertNull(Plan3dGeometry.boxProblem(inside, LENGTH, HEIGHT))
        assertEquals(
            Plan3dOpeningProblem.OUT_OF_BOUNDS,
            Plan3dGeometry.boxProblem(outside, LENGTH, HEIGHT),
        )
    }

    @Test
    fun splittingAWallKeepsOpeningsOnTheirHalves() {
        val openings = listOf(
            opening(id = "first", offset = "100", width = 200.0),
            opening(id = "second", offset = "1000", width = 300.0),
        )

        val result = requireNotNull(
            Plan3dGeometry.splitOpeningAnchors(
                openings = openings,
                edgeId = "e1",
                secondEdgeId = "e2",
                splitOffsetMm = 500.0,
            ),
        )

        assertEquals("e1", result[0].edgeId)
        assertEquals(100.0, result[0].offsetMm.toDouble(), TOLERANCE)
        assertEquals("e2", result[1].edgeId)
        assertEquals(500.0, result[1].offsetMm.toDouble(), TOLERANCE)
    }

    @Test
    fun openingTouchingTheSplitStaysOnItsOwnSide() {
        val openings = listOf(
            opening(id = "before", offset = "300", width = 200.0),
            opening(id = "after", offset = "500", width = 100.0),
        )

        val result = requireNotNull(
            Plan3dGeometry.splitOpeningAnchors(openings, "e1", "e2", 500.0),
        )

        assertEquals("e1", result[0].edgeId)
        assertEquals(300.0, result[0].offsetMm.toDouble(), TOLERANCE)
        assertEquals("e2", result[1].edgeId)
        assertEquals(0.0, result[1].offsetMm.toDouble(), TOLERANCE)
    }

    @Test
    fun splittingThroughAnOpeningIsRefused() {
        val openings = listOf(opening(id = "crossing", offset = "400", width = 300.0))

        assertNull(Plan3dGeometry.splitOpeningAnchors(openings, "e1", "e2", 500.0))
    }

    @Test
    fun splittingRefusesAnUnreadableOpening() {
        val openings = listOf(opening(id = "bad", offset = "unknown", width = 300.0))

        assertNull(Plan3dGeometry.splitOpeningAnchors(openings, "e1", "e2", 500.0))
    }

    @Test
    fun mergingAWallKeepsOpeningAtTheSamePlace() {
        val openings = listOf(opening(id = "o", offset = "200", width = 100.0))

        val result = requireNotNull(
            Plan3dGeometry.shiftOpeningAnchors(
                openings = openings,
                removedEdgeId = "e1",
                keptEdgeId = "e2",
                keptLengthMm = 800.0,
            ),
        )

        assertEquals("e2", result.single().edgeId)
        assertEquals(1000.0, result.single().offsetMm.toDouble(), TOLERANCE)
    }

    private fun opening(
        id: String,
        offset: String,
        width: Double,
    ): Plan3dOpening = Plan3dOpening(
        id = id,
        edgeId = "e1",
        offsetMm = offset,
        widthMm = width.toString(),
        heightMm = 1000.0.toString(),
    )

    private fun rect(
        offset: Double,
        bottom: Double,
        width: Double,
        height: Double,
        id: String = "opening",
    ): Plan3dOpeningRect = Plan3dGeometry.rect(
        opening = Plan3dOpening(
            id = id,
            edgeId = "wall",
            offsetMm = offset.toString(),
            bottomMm = bottom.toString(),
            widthMm = width.toString(),
            heightMm = height.toString(),
        ),
        faceLengthMm = LENGTH,
        faceHeightMm = HEIGHT,
    )

    private fun loopArea(loop: List<PlanPoint>): Double {
        var sum = 0.0
        for (index in loop.indices) {
            val current = loop[index]
            val next = loop[(index + 1) % loop.size]
            sum += current.x * next.y - next.x * current.y
        }
        return abs(sum) / 2.0
    }

    private fun hasPoint(loop: List<PlanPoint>, x: Double, y: Double): Boolean =
        loop.any { near(it.x, x) && near(it.y, y) }

    private fun hasSegment(
        loop: List<PlanPoint>,
        x1: Double,
        y1: Double,
        x2: Double,
        y2: Double,
    ): Boolean = loop.indices.any { index ->
        val a = loop[index]
        val b = loop[(index + 1) % loop.size]
        (near(a.x, x1) && near(a.y, y1) && near(b.x, x2) && near(b.y, y2)) ||
            (near(a.x, x2) && near(a.y, y2) && near(b.x, x1) && near(b.y, y1))
    }

    private fun near(actual: Double, expected: Double): Boolean =
        abs(actual - expected) <= TOLERANCE

    private companion object {
        const val LENGTH = 4000.0
        const val HEIGHT = 2700.0
        const val TOLERANCE = 1e-6
    }
}
