package com.planmeasure.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LabelLayoutTest {

    private val bounds = LabelBox(left = -200f, top = -200f, right = 300f, bottom = 200f)

    @Test
    fun labelSitsAboveAHorizontalWall() {
        val placements = LabelLayout.placeAll(
            listOf(item(startX = 0f, startY = 0f, endX = 100f, endY = 0f)),
            bounds,
        )

        val placement = placements.single()!!
        assertTrue(placement.fits)
        assertEquals(44f, placement.box.right - placement.box.left, 0.001f)
        assertTrue(placement.box.bottom <= 0f)
    }

    @Test
    fun overlappingLabelUsesTheNextOffset() {
        val wall = item(startX = 0f, startY = 0f, endX = 100f, endY = 0f)
        val placements = LabelLayout.placeAll(listOf(wall, wall), bounds)

        val first = placements[0]!!
        val second = placements[1]!!
        assertTrue(first.fits)
        assertTrue(second.fits)
        assertFalse(first.box.intersects(second.box))
        assertTrue(second.box.top < first.box.top)
    }

    @Test
    fun nothingFitsInsideNarrowBounds() {
        val narrow = LabelBox(left = -200f, top = -20f, right = 300f, bottom = -10f)
        val placements = LabelLayout.placeAll(
            listOf(item(startX = 0f, startY = 0f, endX = 100f, endY = 0f)),
            narrow,
        )

        val placement = placements.single()!!
        assertFalse(placement.fits)
        assertFalse(
            LabelLayout.fitsAll(
                listOf(item(startX = 0f, startY = 0f, endX = 100f, endY = 0f)),
                narrow,
            ),
        )
    }

    @Test
    fun degenerateWallHasNoPlacement() {
        val placements = LabelLayout.placeAll(
            listOf(item(startX = 5f, startY = 5f, endX = 5f, endY = 5f)),
            bounds,
        )

        assertNull(placements.single())
        assertTrue(
            LabelLayout.fitsAll(
                listOf(item(startX = 5f, startY = 5f, endX = 5f, endY = 5f)),
                bounds,
            ),
        )
    }

    private fun item(startX: Float, startY: Float, endX: Float, endY: Float): LabelItem =
        LabelItem(
            startX = startX,
            startY = startY,
            endX = endX,
            endY = endY,
            textWidth = 40f,
            textHeight = 10f,
        )
}
