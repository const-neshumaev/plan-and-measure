package com.planmeasure.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanPageLayoutTest {

    @Test
    fun allRowsFitWhenThereIsRoom() {
        val layout = PlanPageLayoutCalculator.calculate(
            availableHeight = 700f,
            headingHeight = 16f,
            headerHeight = 24f,
            rowHeights = listOf(20f, 20f),
            minDrawingHeight = 200f,
            gap = 14f,
        )

        assertEquals(2, layout.visibleRows)
        assertEquals(40f, layout.rowsHeight, 0.001f)
        assertEquals(80f, layout.tableHeight, 0.001f)
        assertEquals(606f, layout.drawingHeight, 0.001f)
    }

    @Test
    fun overflowKeepsDrawingAtLeastItsMinimum() {
        val layout = PlanPageLayoutCalculator.calculate(
            availableHeight = 400f,
            headingHeight = 16f,
            headerHeight = 24f,
            rowHeights = List(20) { 30f },
            minDrawingHeight = 180f,
            gap = 14f,
        )

        assertTrue(layout.visibleRows in 1..19)
        assertTrue(layout.drawingHeight >= 180f)
        assertTrue(layout.visibleRows < 20)
    }

    @Test
    fun noRowFitsSoLeavesWholeSheetToDrawing() {
        val layout = PlanPageLayoutCalculator.calculate(
            availableHeight = 200f,
            headingHeight = 16f,
            headerHeight = 24f,
            rowHeights = listOf(50f),
            minDrawingHeight = 180f,
            gap = 14f,
        )

        assertEquals(0, layout.visibleRows)
        assertEquals(0f, layout.tableHeight, 0.001f)
        assertEquals(200f, layout.drawingHeight, 0.001f)
    }

    @Test
    fun tinySheetNeverProducesNegativeDrawing() {
        val layout = PlanPageLayoutCalculator.calculate(
            availableHeight = 10f,
            headingHeight = 16f,
            headerHeight = 24f,
            rowHeights = listOf(20f),
            minDrawingHeight = 180f,
            gap = 14f,
        )

        assertEquals(0, layout.visibleRows)
        assertEquals(10f, layout.drawingHeight, 0.001f)
    }
}
