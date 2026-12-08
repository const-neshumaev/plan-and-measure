package com.planmeasure.plan3d

import org.junit.Assert.assertEquals
import org.junit.Test

class Plan3dRasterTest {

    private val red = 0xFFFF0000.toInt()
    private val green = 0xFF00FF00.toInt()
    private val blue = 0xFF0000FF.toInt()

    @Test
    fun nearerFaceWinsRegardlessOfDrawOrder() {
        val far = face(quad(0f, 0f, 10f, 10f, depth = 10.0), fill = red)
        val near = face(quad(0f, 0f, 10f, 10f, depth = 5.0), fill = blue)

        assertEquals(blue, render(listOf(far, near))[5 * 10 + 5])
        assertEquals(blue, render(listOf(near, far))[5 * 10 + 5])
    }

    @Test
    fun aNearerFaceHidesOnlyThePixelsItCovers() {
        val far = face(quad(0f, 0f, 10f, 10f, depth = 10.0), fill = red)
        val nearLeft = face(quad(0f, 0f, 5f, 10f, depth = 5.0), fill = blue)

        val pixels = render(listOf(far, nearLeft))

        assertEquals(blue, pixels[5 * 10 + 2])
        assertEquals(red, pixels[5 * 10 + 8])
    }

    @Test
    fun aHoleIsPaintedWithTheOpeningColourNotTheWallColour() {
        val wall = Plan3dRasterFace(
            outer = quad(0f, 0f, 10f, 10f, depth = 5.0),
            holes = listOf(quad(3f, 3f, 7f, 7f, depth = 5.0)),
            outline = emptyList(),
            fillColor = red,
            outlineColor = red,
            outlineWidth = 1f,
            openingColor = green,
            cutHoles = true,
        )

        val pixels = render(listOf(wall))

        assertEquals(green, pixels[5 * 10 + 5])
        assertEquals(red, pixels[1 * 10 + 1])
    }

    @Test
    fun anOutlineIsHiddenByANearerFaceButVisibleOtherwise() {
        val farWall = Plan3dRasterFace(
            outer = quad(0f, 0f, 10f, 10f, depth = 10.0),
            holes = emptyList(),
            outline = listOf(quad(0f, 0f, 10f, 10f, depth = 10.0)),
            fillColor = red,
            outlineColor = green,
            outlineWidth = 3f,
            openingColor = red,
            cutHoles = false,
        )
        val nearCover = face(quad(5f, 0f, 10f, 10f, depth = 2.0), fill = blue)

        val pixels = render(listOf(farWall, nearCover))

        // The far outline is visible on the uncovered left edge and hidden under the near cover.
        assertEquals(green, pixels[5 * 10 + 0])
        assertEquals(blue, pixels[5 * 10 + 9])
    }

    @Test
    fun anEmptySceneStaysTransparent() {
        assertEquals(0, render(emptyList())[0])
    }

    private fun render(faces: List<Plan3dRasterFace>): IntArray {
        val pixels = IntArray(WIDTH * HEIGHT)
        val depth = FloatArray(WIDTH * HEIGHT)
        Plan3dRaster.rasterize(faces, WIDTH, HEIGHT, pixels, depth)
        return pixels
    }

    private fun face(points: List<ScreenPoint>, fill: Int): Plan3dRasterFace = Plan3dRasterFace(
        outer = points,
        holes = emptyList(),
        outline = emptyList(),
        fillColor = fill,
        outlineColor = fill,
        outlineWidth = 1f,
        openingColor = fill,
        cutHoles = false,
    )

    private fun quad(left: Float, top: Float, right: Float, bottom: Float, depth: Double) =
        listOf(
            ScreenPoint(left, top, depth),
            ScreenPoint(right, top, depth),
            ScreenPoint(right, bottom, depth),
            ScreenPoint(left, bottom, depth),
        )

    private companion object {
        const val WIDTH = 10
        const val HEIGHT = 10
    }
}
