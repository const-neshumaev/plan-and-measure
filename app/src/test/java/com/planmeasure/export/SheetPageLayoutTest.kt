package com.planmeasure.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetPageLayoutTest {

    @Test
    fun imageKeepsItsBaseShareInsteadOfFillingTheSheet() {
        val layout = SheetPageLayoutCalculator.calculate(
            availableHeight = 600f,
            contentWidth = 500f,
            imageAspect = 1f,
            baseShare = 0.33f,
            minImageHeight = 150f,
            headingHeight = 0f,
            headerHeight = 0f,
            rowHeights = emptyList(),
            gap = 14f,
            labelsFit = { true },
        )

        assertEquals(198f, layout.imageHeight, 0.001f)
        assertEquals(0, layout.visibleRows)
        assertEquals(0f, layout.tableHeight, 0.001f)
    }

    @Test
    fun wideImageIsLimitedByTheContentWidth() {
        val layout = SheetPageLayoutCalculator.calculate(
            availableHeight = 600f,
            contentWidth = 500f,
            imageAspect = 4f,
            baseShare = 0.33f,
            minImageHeight = 150f,
            headingHeight = 0f,
            headerHeight = 0f,
            rowHeights = emptyList(),
            gap = 14f,
        )

        assertEquals(125f, layout.imageHeight, 0.001f)
    }

    @Test
    fun labelsGrowTheImageUntilTheyFit() {
        val layout = SheetPageLayoutCalculator.calculate(
            availableHeight = 600f,
            contentWidth = 500f,
            imageAspect = 1f,
            baseShare = 0.33f,
            minImageHeight = 150f,
            headingHeight = 0f,
            headerHeight = 0f,
            rowHeights = emptyList(),
            gap = 14f,
            labelsFit = { height -> height >= 350f },
        )

        assertTrue(layout.imageHeight >= 350f)
        assertTrue(layout.imageHeight <= 500f)
    }

    @Test
    fun growthStopsAtTheSpaceTheTableNeeds() {
        val layout = SheetPageLayoutCalculator.calculate(
            availableHeight = 600f,
            contentWidth = 500f,
            imageAspect = 1f,
            baseShare = 0.5f,
            minImageHeight = 150f,
            headingHeight = 14f,
            headerHeight = 20f,
            rowHeights = listOf(40f),
            gap = 14f,
            labelsFit = { false },
        )

        assertEquals(500f, layout.imageHeight, 0.001f)
        assertEquals(1, layout.visibleRows)
        assertEquals(74f, layout.tableHeight, 0.001f)
    }

    @Test
    fun allRowsFitWhenThereIsRoom() {
        val layout = SheetPageLayoutCalculator.calculate(
            availableHeight = 700f,
            contentWidth = 500f,
            imageAspect = 1f,
            baseShare = 0.33f,
            minImageHeight = 150f,
            headingHeight = 16f,
            headerHeight = 24f,
            rowHeights = listOf(20f, 20f),
            gap = 14f,
        )

        assertEquals(2, layout.visibleRows)
        assertEquals(40f, layout.rowsHeight, 0.001f)
        assertEquals(80f, layout.tableHeight, 0.001f)
        assertEquals(231f, layout.imageHeight, 0.001f)
    }

    @Test
    fun overflowKeepsTheRowsThatFit() {
        val layout = SheetPageLayoutCalculator.calculate(
            availableHeight = 400f,
            contentWidth = 300f,
            imageAspect = 1f,
            baseShare = 0.5f,
            minImageHeight = 150f,
            headingHeight = 16f,
            headerHeight = 24f,
            rowHeights = List(20) { 30f },
            gap = 14f,
        )

        assertTrue(layout.visibleRows in 1..19)
        assertTrue(layout.visibleRows < 20)
        assertTrue(layout.imageHeight >= 150f)
    }

    @Test
    fun tinySheetNeverProducesNegativeValues() {
        val layout = SheetPageLayoutCalculator.calculate(
            availableHeight = 10f,
            contentWidth = 500f,
            imageAspect = 1f,
            baseShare = 0.33f,
            minImageHeight = 150f,
            headingHeight = 16f,
            headerHeight = 24f,
            rowHeights = listOf(20f),
            gap = 14f,
        )

        assertEquals(0f, layout.imageHeight, 0.001f)
        assertEquals(0, layout.visibleRows)
        assertEquals(0f, layout.tableHeight, 0.001f)
    }
}
