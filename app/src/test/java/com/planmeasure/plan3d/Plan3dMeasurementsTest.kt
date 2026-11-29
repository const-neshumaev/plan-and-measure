package com.planmeasure.plan3d

import com.planmeasure.plans.PlanContour
import com.planmeasure.plans.PlanDocument
import com.planmeasure.plans.PlanEdge
import com.planmeasure.plans.PlanNode
import com.planmeasure.units.LengthUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Plan3dMeasurementsTest {

    @Test
    fun wallsOfARectangleUseTheHeightAndSubtractOpenings() {
        val document = rectangleDocument(
            openings = listOf(
                opening(edgeId = "bottom", offsetMm = "1000", bottomMm = "900", width = "1400", height = "1500"),
            ),
        )

        val walls = requireNotNull(Plan3dMeasurements.measureWalls(document))

        // 2 * (4 m + 3 m) * 2.7 m = 37.8 m²
        assertEquals(37_800_000.0, walls.grossAreaSquareMillimeters, TOLERANCE)
        assertEquals(2_100_000.0, walls.openingsAreaSquareMillimeters, TOLERANCE)
        assertEquals(35_700_000.0, walls.netAreaSquareMillimeters, TOLERANCE)
        assertEquals(4, walls.faces.size)
        assertEquals(0, walls.invalidOpeningCount)
        assertFalse(walls.mismatched)
    }

    @Test
    fun floorAndCeilingAreTheBaseArea() {
        val document = rectangleDocument()

        val floor = requireNotNull(Plan3dMeasurements.measureSurface(document, Plan3dCalculationKind.FLOOR))
        val ceiling = requireNotNull(Plan3dMeasurements.measureSurface(document, Plan3dCalculationKind.CEILING))

        assertEquals(12_000_000.0, floor.areaSquareMillimeters, TOLERANCE)
        assertEquals(floor.areaSquareMillimeters, ceiling.areaSquareMillimeters, TOLERANCE)
        assertEquals(14_000.0, floor.perimeterMillimeters, TOLERANCE)
    }

    @Test
    fun anOpeningOutsideTheWallIsReportedAndNotSubtracted() {
        val document = rectangleDocument(
            openings = listOf(
                opening(edgeId = "bottom", offsetMm = "3500", bottomMm = "0", width = "1000", height = "500"),
            ),
        )

        val walls = requireNotNull(Plan3dMeasurements.measureWalls(document))

        assertEquals(1, walls.invalidOpeningCount)
        assertEquals(37_800_000.0, walls.netAreaSquareMillimeters, TOLERANCE)
        assertTrue(walls.mismatched)
    }

    @Test
    fun overlappingOpeningsMarkTheWallApproximate() {
        val document = rectangleDocument(
            openings = listOf(
                opening(edgeId = "bottom", offsetMm = "0", bottomMm = "0", width = "1000", height = "1000"),
                opening(edgeId = "bottom", offsetMm = "500", bottomMm = "0", width = "1000", height = "1000"),
            ),
        )

        val walls = requireNotNull(Plan3dMeasurements.measureWalls(document))
        val bottom = walls.faces.first { it.edgeId == "bottom" }

        assertEquals(2, bottom.overlapOpeningIds.size)
        assertTrue(bottom.mismatched)
        assertTrue(walls.mismatched)
    }

    @Test
    fun aMismatchedOpeningSideMarksTheWallApproximate() {
        val document = rectangleDocument(
            openings = listOf(
                opening(
                    edgeId = "bottom",
                    offsetMm = "1000",
                    bottomMm = "900",
                    width = "1400",
                    height = "1500",
                ).copy(
                    sides = Plan3dOpeningSides(
                        top = Plan3dSideDimension(valueMm = "1600", updatedAt = 100L),
                    ),
                ),
            ),
        )

        val walls = requireNotNull(Plan3dMeasurements.measureWalls(document))
        val bottom = walls.faces.first { it.edgeId == "bottom" }

        assertTrue(bottom.mismatched)
        assertTrue(walls.mismatched)
        // The rectangle still holds the oldest measurement-free size, so the opening is subtracted.
        assertEquals(2_100_000.0, walls.openingsAreaSquareMillimeters, TOLERANCE)
    }

    @Test
    fun anInvalidRectangleIsDetectedPerOpening() {
        val face = requireNotNull(Plan3dGeometry.face(rectangleDocument(), "bottom"))
        val rect = Plan3dGeometry.rect(
            opening(edgeId = "bottom", offsetMm = "0", bottomMm = "0", width = "0", height = "100"),
            face.lengthMm,
            face.heightMm,
        )

        assertEquals(Plan3dOpeningProblem.INVALID_VALUE, rect.problem)
        assertNull(
            Plan3dGeometry.rect(
                opening(edgeId = "bottom", offsetMm = "0", bottomMm = "0", width = "100", height = "100"),
                face.lengthMm,
                face.heightMm,
            ).problem,
        )
    }

    @Test
    fun aDoorOnTheFloorIsAllowed() {
        val face = requireNotNull(Plan3dGeometry.face(rectangleDocument(), "bottom"))
        val rect = Plan3dGeometry.rect(
            opening(edgeId = "bottom", offsetMm = "0", bottomMm = "0", width = "900", height = "2000"),
            face.lengthMm,
            face.heightMm,
        )

        assertTrue(rect.isValid)
        assertEquals(1_800_000.0, rect.areaSquareMillimeters, TOLERANCE)
    }

    @Test
    fun aSavedWallCalculationCanLimitTheSelection() {
        val document = rectangleDocument()
        val calculation = Plan3dCalculation(
            id = "c1",
            name = "Two walls",
            kind = Plan3dCalculationKind.WALLS,
            edgeIds = listOf("bottom", "top"),
            createdAt = 0,
        )

        val result = Plan3dMeasurements.evaluate(document, calculation)

        assertTrue(result.valid)
        assertEquals(2 * 4_000.0 * 2_700.0, result.areaSquareMillimeters, TOLERANCE)
    }

    @Test
    fun anUnraisedPlanHasNoWalls() {
        val document = rectangleDocument().copy(heightMm = null)

        assertFalse(document.isRaised)
        assertNull(Plan3dMeasurements.measureWalls(document))
    }

    private fun rectangleDocument(openings: List<Plan3dOpening> = emptyList()): Plan3dDocument {
        val base = PlanDocument(
            id = "base",
            name = "Base",
            unit = LengthUnit.METERS,
            createdAt = 0,
            mmPerUnit = 1000.0,
            nodes = listOf(
                PlanNode("a", 0.0, 0.0),
                PlanNode("b", 4.0, 0.0),
                PlanNode("c", 4.0, 3.0),
                PlanNode("d", 0.0, 3.0),
            ),
            contours = listOf(
                PlanContour(
                    id = "outline",
                    edges = listOf(
                        PlanEdge("bottom", "a", "b"),
                        PlanEdge("right", "b", "c"),
                        PlanEdge("top", "c", "d"),
                        PlanEdge("left", "d", "a"),
                    ),
                ),
            ),
        )
        return Plan3dDocument(
            id = "doc",
            name = "Room",
            createdAt = 0,
            heightMm = "2700",
            base = base,
            openings = openings,
        )
    }

    private fun opening(
        edgeId: String,
        offsetMm: String,
        bottomMm: String,
        width: String,
        height: String,
    ): Plan3dOpening = Plan3dOpening(
        id = "opening-$edgeId-$offsetMm-$bottomMm-$width-$height",
        edgeId = edgeId,
        offsetMm = offsetMm,
        bottomMm = bottomMm,
        widthMm = width,
        heightMm = height,
    )

    private companion object {
        const val TOLERANCE = 0.01
    }
}
