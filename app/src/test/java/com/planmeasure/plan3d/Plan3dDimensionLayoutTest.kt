package com.planmeasure.plan3d

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Plan3dDimensionLayoutTest {

    @Test
    fun sidesSitNextToTheirOwnEdgesWithoutLeaders() {
        val figures = figures()

        val top = figures.getValue(Plan3dOpeningDimension.TOP)
        assertTrue(top.isHorizontal)
        assertFalse(top.leader)
        assertEquals(px(1000.0), top.startXPx, TOLERANCE)
        assertEquals(px(2400.0), top.endXPx, TOLERANCE)
        assertEquals(px(300.0), top.startYPx, TOLERANCE)
        assertEquals(px(1700.0), top.label.centerXPx, TOLERANCE)
        assertEquals(px(300.0) - LABEL_GAP - LABEL_HEIGHT, top.label.topPx, TOLERANCE)

        val bottom = figures.getValue(Plan3dOpeningDimension.BOTTOM)
        assertTrue(bottom.isHorizontal)
        assertFalse(bottom.leader)
        assertEquals(px(1800.0), bottom.startYPx, TOLERANCE)
        assertEquals(px(1800.0) + LABEL_GAP, bottom.label.topPx, TOLERANCE)

        val left = figures.getValue(Plan3dOpeningDimension.LEFT)
        assertFalse(left.isHorizontal)
        assertFalse(left.leader)
        assertEquals(px(1000.0), left.startXPx, TOLERANCE)
        assertEquals(px(1000.0) - LABEL_GAP - LABEL_WIDTH, left.label.leftPx, TOLERANCE)

        val right = figures.getValue(Plan3dOpeningDimension.RIGHT)
        assertFalse(right.isHorizontal)
        assertEquals(px(2400.0), right.startXPx, TOLERANCE)
        assertEquals(px(2400.0) + LABEL_GAP, right.label.leftPx, TOLERANCE)
    }

    @Test
    fun bindingsKeepTheirDashedLeaders() {
        val figures = figures(includeBindings = true)

        val offset = figures.getValue(Plan3dOpeningDimension.OFFSET)
        assertTrue(offset.leader)
        assertEquals(px(0.0), offset.startXPx, TOLERANCE)
        assertEquals(px(1000.0), offset.endXPx, TOLERANCE)
        assertEquals(px(1800.0), offset.startYPx, TOLERANCE)
        assertEquals(px(500.0), offset.label.centerXPx, TOLERANCE)

        val sill = figures.getValue(Plan3dOpeningDimension.SILL)
        assertTrue(sill.leader)
        assertEquals(px(1000.0), sill.startXPx, TOLERANCE)
        assertEquals(px(1000.0) - LABEL_GAP - LABEL_WIDTH, sill.label.leftPx, TOLERANCE)
        assertEquals(px(1800.0), sill.startYPx, TOLERANCE)
        assertEquals(px(FACE_HEIGHT_MM), sill.endYPx, TOLERANCE)
    }

    @Test
    fun bindingsMeetTheBottomStartCorner() {
        val figures = figures(includeBindings = true)

        val offset = figures.getValue(Plan3dOpeningDimension.OFFSET)
        val sill = figures.getValue(Plan3dOpeningDimension.SILL)
        assertEquals(px(1800.0), offset.startYPx, TOLERANCE)
        assertEquals(px(1800.0), offset.endYPx, TOLERANCE)
        assertEquals(px(1000.0), offset.endXPx, TOLERANCE)
        assertEquals(px(1000.0), sill.startXPx, TOLERANCE)
        assertEquals(px(1800.0), sill.startYPx, TOLERANCE)
    }

    @Test
    fun onlyMeasuredSidesGetLabels() {
        val figures = figures(measuredSides = setOf(Plan3dOpeningDimension.TOP))

        assertTrue(Plan3dOpeningDimension.TOP in figures)
        assertTrue(Plan3dOpeningDimension.BOTTOM !in figures)
        assertTrue(Plan3dOpeningDimension.LEFT !in figures)
        assertTrue(Plan3dOpeningDimension.RIGHT !in figures)
    }

    @Test
    fun unmeasuredSidesBecomeEmptyMarkersWhenAsked() {
        val figures = figures(
            measuredSides = emptySet(),
            showUnmeasured = true,
        )

        Plan3dOpeningDimensions.sides.forEach { dimension ->
            val figure = figures.getValue(dimension)
            assertTrue(figure.placeholder)
            assertEquals(MARKER_WIDTH, figure.label.widthPx, TOLERANCE)
        }
    }

    @Test
    fun bindingsAppearOnlyWhenAsked() {
        assertTrue(Plan3dOpeningDimension.OFFSET !in figures())
        assertTrue(Plan3dOpeningDimension.SILL !in figures())
    }

    @Test
    fun everyLabelHitsItsOwnDimension() {
        val figures = figures(includeBindings = true)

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
        val figures = figures(includeBindings = true)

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
    fun aTapOnAnEdgeFindsThatSide() {
        val box = box()

        assertEquals(
            Plan3dOpeningDimension.TOP,
            sideAt(box, xPx = px(1700.0), yPx = px(300.0) + 2f),
        )
        assertEquals(
            Plan3dOpeningDimension.BOTTOM,
            sideAt(box, xPx = px(1700.0), yPx = px(1800.0) - 2f),
        )
        assertEquals(
            Plan3dOpeningDimension.LEFT,
            sideAt(box, xPx = px(1000.0) + 2f, yPx = px(1000.0)),
        )
        assertEquals(
            Plan3dOpeningDimension.RIGHT,
            sideAt(box, xPx = px(2400.0) - 2f, yPx = px(1000.0)),
        )
    }

    @Test
    fun aTapInsideTheOpeningMissesEveryEdge() {
        assertNull(sideAt(box(), xPx = px(1700.0), yPx = px(1000.0)))
    }

    @Test
    fun aMirroredFaceSwapsTheVerticalSides() {
        val figures = figures(mirrored = true)

        val left = figures.getValue(Plan3dOpeningDimension.LEFT)
        assertEquals(px(3000.0), left.startXPx, TOLERANCE)
        assertTrue(left.label.leftPx > left.startXPx)

        val right = figures.getValue(Plan3dOpeningDimension.RIGHT)
        assertEquals(px(1600.0), right.startXPx, TOLERANCE)
        assertTrue(right.label.leftPx < right.startXPx)

        val sill = figures(includeBindings = true, mirrored = true)
            .getValue(Plan3dOpeningDimension.SILL)
        assertEquals(px(3000.0), sill.startXPx, TOLERANCE)
        assertTrue(sill.label.leftPx > sill.startXPx)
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
            labelGapPx = LABEL_GAP,
            canvasWidthPx = CANVAS_WIDTH,
            canvasHeightPx = CANVAS_HEIGHT,
            includeBindings = true,
            measuredSides = Plan3dOpeningDimensions.sides.toSet(),
            showUnmeasured = false,
            placeholderSize = Plan3dLabelSize(MARKER_WIDTH, MARKER_WIDTH),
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
    fun anOpeningPannedOutOfViewShowsNoLabels() {
        val figures = Plan3dDimensionLayout.figures(
            box = box(),
            faceLengthMm = FACE_LENGTH_MM,
            faceHeightMm = FACE_HEIGHT_MM,
            mirrored = false,
            scalePxPerMm = SCALE,
            originXPx = -3000f,
            originYPx = 0f,
            labelGapPx = LABEL_GAP,
            canvasWidthPx = CANVAS_WIDTH,
            canvasHeightPx = CANVAS_HEIGHT,
            includeBindings = true,
            measuredSides = Plan3dOpeningDimensions.sides.toSet(),
            showUnmeasured = false,
            placeholderSize = Plan3dLabelSize(MARKER_WIDTH, MARKER_WIDTH),
            sizeOf = { Plan3dLabelSize(LABEL_WIDTH, LABEL_HEIGHT) },
        )

        assertTrue(figures.isEmpty())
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
            labelGapPx = LABEL_GAP,
            canvasWidthPx = CANVAS_WIDTH,
            canvasHeightPx = CANVAS_HEIGHT,
            includeBindings = true,
            measuredSides = Plan3dOpeningDimensions.sides.toSet(),
            showUnmeasured = false,
            placeholderSize = Plan3dLabelSize(MARKER_WIDTH, MARKER_WIDTH),
            sizeOf = { Plan3dLabelSize(LABEL_WIDTH, LABEL_HEIGHT) },
        )

        assertTrue(figures.isEmpty())
    }

    private fun figures(
        mirrored: Boolean = false,
        includeBindings: Boolean = false,
        measuredSides: Set<Plan3dOpeningDimension> = Plan3dOpeningDimensions.sides.toSet(),
        showUnmeasured: Boolean = false,
    ): Map<Plan3dOpeningDimension, Plan3dDimensionFigure> = Plan3dDimensionLayout.figures(
        box = box(),
        faceLengthMm = FACE_LENGTH_MM,
        faceHeightMm = FACE_HEIGHT_MM,
        mirrored = mirrored,
        scalePxPerMm = SCALE,
        originXPx = 0f,
        originYPx = 0f,
        labelGapPx = LABEL_GAP,
        canvasWidthPx = CANVAS_WIDTH,
        canvasHeightPx = CANVAS_HEIGHT,
        includeBindings = includeBindings,
        measuredSides = measuredSides,
        showUnmeasured = showUnmeasured,
        placeholderSize = Plan3dLabelSize(MARKER_WIDTH, MARKER_WIDTH),
        sizeOf = { Plan3dLabelSize(LABEL_WIDTH, LABEL_HEIGHT) },
    )

    private fun sideAt(box: Plan3dOpeningBox, xPx: Float, yPx: Float): Plan3dOpeningDimension? =
        Plan3dDimensionLayout.sideAt(
            box = box,
            faceLengthMm = FACE_LENGTH_MM,
            faceHeightMm = FACE_HEIGHT_MM,
            mirrored = false,
            scalePxPerMm = SCALE,
            originXPx = 0f,
            originYPx = 0f,
            xPx = xPx,
            yPx = yPx,
            tolerancePx = EDGE_TOLERANCE,
        )?.dimension

    private fun box(): Plan3dOpeningBox = Plan3dOpeningBox(
        offsetMm = 1000.0,
        bottomMm = 900.0,
        widthMm = 1400.0,
        heightMm = 1500.0,
    )

    /** Canvas x/y of a local coordinate from the start of the edge, without mirroring. */
    private fun px(millimeters: Double): Float = (millimeters * SCALE).toFloat()

    private companion object {
        const val FACE_LENGTH_MM = 4000.0
        const val FACE_HEIGHT_MM = 2700.0
        const val SCALE = 0.1f
        const val LABEL_GAP = 2f
        const val CANVAS_WIDTH = 500f
        const val CANVAS_HEIGHT = 300f
        const val LABEL_WIDTH = 40f
        const val LABEL_HEIGHT = 10f
        const val MARKER_WIDTH = 12f
        const val EDGE_TOLERANCE = 5f
        const val TOLERANCE = 1e-3f
    }
}
