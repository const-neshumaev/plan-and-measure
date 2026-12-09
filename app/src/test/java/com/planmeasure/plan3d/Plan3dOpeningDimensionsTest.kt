package com.planmeasure.plan3d

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Plan3dOpeningDimensionsTest {

    @Test
    fun anUnmeasuredOpeningShowsItsRectangleOnEverySide() {
        val rect = rect(opening())

        Plan3dOpeningDimensions.sides.forEach { dimension ->
            val expected = when (dimension) {
                Plan3dOpeningDimension.TOP,
                Plan3dOpeningDimension.BOTTOM,
                -> 1400.0

                Plan3dOpeningDimension.LEFT, Plan3dOpeningDimension.RIGHT -> 1500.0

                Plan3dOpeningDimension.OFFSET, Plan3dOpeningDimension.SILL -> error("not a side")
            }
            assertEquals(
                expected,
                Plan3dOpeningDimensions.displayedMm(rect, dimension)!!,
                TOLERANCE,
            )
        }
        assertEquals(
            1000.0,
            Plan3dOpeningDimensions.displayedMm(rect, Plan3dOpeningDimension.OFFSET)!!,
            TOLERANCE,
        )
        assertEquals(
            900.0,
            Plan3dOpeningDimensions.displayedMm(rect, Plan3dOpeningDimension.SILL)!!,
            TOLERANCE,
        )
        assertTrue(Plan3dOpeningDimensions.mismatchedDimensions(rect).isEmpty())
    }

    @Test
    fun theFirstMeasuredSideSetsTheRectangle() {
        val measured = Plan3dOpeningDimensions.withDimension(
            opening = opening(),
            dimension = Plan3dOpeningDimension.TOP,
            valueMm = "1010",
            updatedAt = 100L,
        )
        val rect = rect(measured)

        assertEquals(1010.0, measured.widthMm.toDouble(), TOLERANCE)
        assertEquals(1500.0, measured.heightMm.toDouble(), TOLERANCE)
        assertEquals(
            1010.0,
            Plan3dOpeningDimensions.displayedMm(rect, Plan3dOpeningDimension.TOP)!!,
            TOLERANCE,
        )
        // The opposite side was never measured, so it follows the rectangle.
        assertEquals(
            1010.0,
            Plan3dOpeningDimensions.displayedMm(rect, Plan3dOpeningDimension.BOTTOM)!!,
            TOLERANCE,
        )
        assertTrue(Plan3dOpeningDimensions.mismatchedDimensions(rect).isEmpty())
    }

    @Test
    fun aLaterConflictingMeasurementStaysALabel() {
        val measured = opening()
            .let {
                Plan3dOpeningDimensions.withDimension(it, Plan3dOpeningDimension.TOP, "1010", 100L)
            }
            .let {
                Plan3dOpeningDimensions.withDimension(it, Plan3dOpeningDimension.BOTTOM, "990", 200L)
            }
        val rect = rect(measured)

        // The oldest measurement stays in the drawing, exactly like a plan dimension.
        assertEquals(1010.0, measured.widthMm.toDouble(), TOLERANCE)
        assertEquals(
            1010.0,
            Plan3dOpeningDimensions.displayedMm(rect, Plan3dOpeningDimension.TOP)!!,
            TOLERANCE,
        )
        assertEquals(
            990.0,
            Plan3dOpeningDimensions.displayedMm(rect, Plan3dOpeningDimension.BOTTOM)!!,
            TOLERANCE,
        )
        assertFalse(Plan3dOpeningDimensions.isMismatched(rect, Plan3dOpeningDimension.TOP))
        assertTrue(Plan3dOpeningDimensions.isMismatched(rect, Plan3dOpeningDimension.BOTTOM))
        assertEquals(
            20.0,
            Plan3dOpeningDimensions.deviationMm(rect, Plan3dOpeningDimension.BOTTOM)!!,
            TOLERANCE,
        )
    }

    @Test
    fun reMeasuringTheOlderSideCanChangeTheRectangle() {
        val measured = opening()
            .let {
                Plan3dOpeningDimensions.withDimension(it, Plan3dOpeningDimension.TOP, "1010", 100L)
            }
            .let {
                Plan3dOpeningDimensions.withDimension(it, Plan3dOpeningDimension.BOTTOM, "990", 200L)
            }
            .let {
                Plan3dOpeningDimensions.withDimension(it, Plan3dOpeningDimension.TOP, "1020", 300L)
            }
        val rect = rect(measured)

        // Now the bottom is the oldest measurement and defines the width; the top is approximate.
        assertEquals(990.0, measured.widthMm.toDouble(), TOLERANCE)
        assertTrue(Plan3dOpeningDimensions.isMismatched(rect, Plan3dOpeningDimension.TOP))
        assertFalse(Plan3dOpeningDimensions.isMismatched(rect, Plan3dOpeningDimension.BOTTOM))
    }

    @Test
    fun forgettingAMeasurementReturnsTheRectangleToTheOtherSide() {
        val measured = opening()
            .let {
                Plan3dOpeningDimensions.withDimension(it, Plan3dOpeningDimension.TOP, "1010", 100L)
            }
            .let {
                Plan3dOpeningDimensions.withDimension(it, Plan3dOpeningDimension.BOTTOM, "990", 200L)
            }

        val forgotten = Plan3dOpeningDimensions.withoutDimension(
            measured,
            Plan3dOpeningDimension.BOTTOM,
        )

        assertNull(forgotten.sides.bottom)
        assertEquals(1010.0, forgotten.widthMm.toDouble(), TOLERANCE)
        assertTrue(Plan3dOpeningDimensions.mismatchedDimensions(rect(forgotten)).isEmpty())
    }

    @Test
    fun theDialogStoresOnlyTheSidesTheUserEntered() {
        val measured = Plan3dOpeningDimensions.withChanges(
            opening = opening(),
            rect = rect(opening()),
            valuesMm = mapOf(
                Plan3dOpeningDimension.TOP to "1010",
                Plan3dOpeningDimension.BOTTOM to null,
                Plan3dOpeningDimension.LEFT to null,
                Plan3dOpeningDimension.RIGHT to null,
            ),
            updatedAt = 100L,
        )

        assertTrue(measured.sides.top != null)
        assertNull(measured.sides.bottom)
        assertNull(measured.sides.left)
        assertNull(measured.sides.right)
        assertEquals(1010.0, measured.widthMm.toDouble(), TOLERANCE)
    }

    @Test
    fun anEnteredValueEqualToTheDrawingStillBecomesAMeasurement() {
        val measured = Plan3dOpeningDimensions.withChanges(
            opening = opening(),
            rect = rect(opening()),
            valuesMm = mapOf(
                Plan3dOpeningDimension.TOP to "1400",
            ),
            updatedAt = 100L,
        )

        assertTrue(measured.sides.top != null)
        assertEquals(1400.0, measured.widthMm.toDouble(), TOLERANCE)
    }

    @Test
    fun clearingAMeasuredSideForgetsIt() {
        val measured = Plan3dOpeningDimensions.withDimension(
            opening = opening(),
            dimension = Plan3dOpeningDimension.TOP,
            valueMm = "1010",
            updatedAt = 100L,
        )

        val cleared = Plan3dOpeningDimensions.withChanges(
            opening = measured,
            rect = rect(measured),
            valuesMm = mapOf(Plan3dOpeningDimension.TOP to null),
            updatedAt = 200L,
        )

        assertNull(cleared.sides.top)
        assertEquals(1010.0, cleared.widthMm.toDouble(), TOLERANCE)
    }

    @Test
    fun measuredSidesListsOnlySidesWithAStoredValue() {
        val measured = Plan3dOpeningDimensions.withDimension(
            opening = opening(),
            dimension = Plan3dOpeningDimension.TOP,
            valueMm = "1010",
            updatedAt = 100L,
        )

        assertEquals(
            setOf(Plan3dOpeningDimension.TOP),
            Plan3dOpeningDimensions.measuredSides(rect(measured)),
        )
        assertTrue(Plan3dOpeningDimensions.measuredSides(rect(opening())).isEmpty())
    }

    @Test
    fun savingUnchangedSidesKeepsTheHandDrawnRectangle() {
        val dragged = opening().copy(
            widthMm = "1200",
            sides = Plan3dOpeningSides(
                top = Plan3dSideDimension(valueMm = "1010", updatedAt = 100L),
            ),
        )
        val rect = rect(dragged)

        val saved = Plan3dOpeningDimensions.withChanges(
            opening = dragged,
            rect = rect,
            valuesMm = mapOf(
                Plan3dOpeningDimension.TOP to "1010",
                Plan3dOpeningDimension.BOTTOM to null,
                Plan3dOpeningDimension.LEFT to null,
                Plan3dOpeningDimension.RIGHT to null,
            ),
            updatedAt = 200L,
        )

        // The finger reshaped the rectangle; saving an untouched dialog must not undo it.
        assertEquals(1200.0, saved.widthMm.toDouble(), TOLERANCE)
    }

    private fun opening(): Plan3dOpening = Plan3dOpening(
        id = "opening",
        edgeId = "bottom",
        offsetMm = "1000",
        bottomMm = "900",
        widthMm = "1400",
        heightMm = "1500",
    )

    private fun rect(opening: Plan3dOpening): Plan3dOpeningRect = Plan3dGeometry.rect(
        opening = opening,
        faceLengthMm = 4000.0,
        faceHeightMm = 2700.0,
    )

    private companion object {
        const val TOLERANCE = 1e-6
    }
}
