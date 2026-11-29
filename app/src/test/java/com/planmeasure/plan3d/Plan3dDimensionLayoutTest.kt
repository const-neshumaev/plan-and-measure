package com.planmeasure.plan3d

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Plan3dDimensionLayoutTest {

    @Test
    fun labelsSitOutsideTheOpening() {
        val figures = figures()

        val width = figures.getValue(Plan3dOpeningDimension.WIDTH)
        assertTrue(width.isHorizontal)
        assertEquals(px(300.0) - GAP, width.startYPx, TOLERANCE)
        assertEquals(px(2400.0), width.endXPx, TOLERANCE)
        assertEquals(LABEL_GAP, width.startYPx - width.label.topPx - LABEL_HEIGHT, TOLERANCE)
        assertEquals(px(1700.0), width.label.centerXPx, TOLERANCE)

        val height = figures.getValue(Plan3dOpeningDimension.HEIGHT)
        assertTrue(!height.isHorizontal)
        assertEquals(px(2400.0) + GAP, height.startXPx, TOLERANCE)
        assertEquals(px(2400.0) + GAP + LABEL_GAP, height.label.leftPx, TOLERANCE)

        val offset = figures.getValue(Plan3dOpeningDimension.OFFSET)
        assertTrue(offset.isHorizontal)
        assertEquals(px(0.0), offset.startXPx, TOLERANCE)
        assertEquals(px(1000.0), offset.endXPx, TOLERANCE)
        assertEquals(px(500.0), offset.label.centerXPx, TOLERANCE)

        val bottom = figures.getValue(Plan3dOpeningDimension.BOTTOM)
        assertTrue(!bottom.isHorizontal)
        assertEquals(px(820.0), bottom.startXPx, TOLERANCE)
        assertEquals(px(820.0) - LABEL_GAP - LABEL_WIDTH, bottom.label.leftPx, TOLERANCE)
        assertEquals(px(1800.0), bottom.startYPx, TOLERANCE)
        assertEquals(px(FACE_HEIGHT_MM), bottom.endYPx, TOLERANCE)
    }

    @Test
    fun everyLabelHitsItsOwnDimension() {
        val figures = figures()

        figures.forEach { (dimension, figure) ->
            assertEquals(
                dimension,
                Plan3dDimensionLayout.hit(
                    figures = figures,
                    xPx = figure.label.centerXPx,
                    yPx = figure.label.centerYPx,
                    tolerancePx = 0f,
                ),
            )
        }
    }

    @Test
    fun aPointAwayFromTheLabelsSelectsNothing() {
        val figures = figures()

        assertNull(
            Plan3dDimensionLayout.hit(
                figures = figures,
                xPx = 5f,
                yPx = 5f,
                tolerancePx = 8f,
            ),
        )
    }

    @Test
    fun theToleranceGrowsTheLabelTouchArea() {
        val figures = figures()
        val width = figures.getValue(Plan3dOpeningDimension.WIDTH)
        val above = width.label.topPx - 6f

        assertNull(
            Plan3dDimensionLayout.hit(
                figures = figures,
                xPx = width.label.centerXPx,
                yPx = above,
                tolerancePx = 0f,
            ),
        )
        assertEquals(
            Plan3dOpeningDimension.WIDTH,
            Plan3dDimensionLayout.hit(
                figures = figures,
                xPx = width.label.centerXPx,
                yPx = above,
                tolerancePx = 8f,
            ),
        )
    }

    @Test
    fun aMirroredFaceFlipsTheMeasurementSide() {
        val figures = figures(mirrored = true)

        val offset = figures.getValue(Plan3dOpeningDimension.OFFSET)
        assertEquals(px(3000.0), offset.startXPx, TOLERANCE)
        assertEquals(px(4000.0), offset.endXPx, TOLERANCE)

        val bottom = figures.getValue(Plan3dOpeningDimension.BOTTOM)
        assertEquals(px(3180.0), bottom.startXPx, TOLERANCE)
        assertTrue(bottom.label.leftPx > bottom.startXPx)
        assertEquals(px(1800.0), bottom.startYPx, TOLERANCE)
        assertEquals(px(FACE_HEIGHT_MM), bottom.endYPx, TOLERANCE)
    }

    @Test
    fun aFullHeightOpeningKeepsTheWidthLineInsideTheFace() {
        val figures = figures(
            box = Plan3dOpeningBox(
                offsetMm = 1000.0,
                bottomMm = 0.0,
                widthMm = 1400.0,
                heightMm = FACE_HEIGHT_MM,
            ),
        )

        val width = figures.getValue(Plan3dOpeningDimension.WIDTH)
        assertTrue(width.startYPx >= 0f)
        assertTrue(width.label.topPx >= 0f)
        assertTrue(width.label.topPx + LABEL_HEIGHT <= CANVAS_HEIGHT)
    }

    @Test
    fun labelsStayOnTheCanvasInTheCorner() {
        val figures = Plan3dDimensionLayout.figures(
            box = Plan3dOpeningBox(
                offsetMm = 0.0,
                bottomMm = 0.0,
                widthMm = 400.0,
                heightMm = 400.0,
            ),
            faceLengthMm = FACE_LENGTH_MM,
            faceHeightMm = FACE_HEIGHT_MM,
            mirrored = false,
            scalePxPerMm = SCALE,
            originXPx = 0f,
            originYPx = 0f,
            gapPx = GAP,
            labelGapPx = LABEL_GAP,
            canvasWidthPx = CANVAS_WIDTH,
            canvasHeightPx = CANVAS_HEIGHT,
            sizeOf = { Plan3dLabelSize(LABEL_WIDTH, LABEL_HEIGHT) },
        )

        figures.values.forEach { figure ->
            assertTrue(figure.label.leftPx >= 0f)
            assertTrue(figure.label.topPx >= 0f)
            assertTrue(figure.label.leftPx + LABEL_WIDTH <= CANVAS_WIDTH)
            assertTrue(figure.label.topPx + LABEL_HEIGHT <= CANVAS_HEIGHT)
        }
    }

    @Test
    fun aZeroScaleDrawsNothing() {
        val figures = Plan3dDimensionLayout.figures(
            box = Plan3dOpeningBox(0.0, 0.0, 1000.0, 1000.0),
            faceLengthMm = FACE_LENGTH_MM,
            faceHeightMm = FACE_HEIGHT_MM,
            mirrored = false,
            scalePxPerMm = 0f,
            originXPx = 0f,
            originYPx = 0f,
            gapPx = GAP,
            labelGapPx = LABEL_GAP,
            canvasWidthPx = CANVAS_WIDTH,
            canvasHeightPx = CANVAS_HEIGHT,
            sizeOf = { Plan3dLabelSize(LABEL_WIDTH, LABEL_HEIGHT) },
        )

        assertTrue(figures.isEmpty())
    }

    private fun figures(
        mirrored: Boolean = false,
        box: Plan3dOpeningBox = Plan3dOpeningBox(
            offsetMm = 1000.0,
            bottomMm = 900.0,
            widthMm = 1400.0,
            heightMm = 1500.0,
        ),
    ): Map<Plan3dOpeningDimension, Plan3dDimensionFigure> = Plan3dDimensionLayout.figures(
        box = box,
        faceLengthMm = FACE_LENGTH_MM,
        faceHeightMm = FACE_HEIGHT_MM,
        mirrored = mirrored,
        scalePxPerMm = SCALE,
        originXPx = 0f,
        originYPx = 0f,
        gapPx = GAP,
        labelGapPx = LABEL_GAP,
        canvasWidthPx = CANVAS_WIDTH,
        canvasHeightPx = CANVAS_HEIGHT,
        sizeOf = { Plan3dLabelSize(LABEL_WIDTH, LABEL_HEIGHT) },
    )

    /** Canvas x of a local coordinate from the start of the edge, without mirroring. */
    private fun px(millimetersFromStart: Double): Float = (millimetersFromStart * SCALE).toFloat()

    private companion object {
        const val FACE_LENGTH_MM = 4000.0
        const val FACE_HEIGHT_MM = 2700.0
        const val SCALE = 0.1f
        const val GAP = 18f
        const val LABEL_GAP = 2f
        const val CANVAS_WIDTH = 500f
        const val CANVAS_HEIGHT = 300f
        const val LABEL_WIDTH = 40f
        const val LABEL_HEIGHT = 10f
        const val TOLERANCE = 1e-3f
    }
}
