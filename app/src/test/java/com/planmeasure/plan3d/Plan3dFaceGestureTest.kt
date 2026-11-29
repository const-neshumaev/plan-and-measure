package com.planmeasure.plan3d

import com.planmeasure.plans.PlanPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Plan3dFaceGestureTest {

    @Test
    fun moveClampsAndSnapsToTheFace() {
        val box = box()

        val moved = Plan3dFaceGesture.move(
            box = box,
            dxMm = 5000.0,
            dyMm = -5000.0,
            faceLengthMm = LENGTH,
            faceHeightMm = HEIGHT,
            snapDistanceMm = 20.0,
        )

        assertEquals(LENGTH - box.widthMm, moved.offsetMm, TOLERANCE)
        assertEquals(0.0, moved.bottomMm, TOLERANCE)
        assertEquals(box.widthMm, moved.widthMm, TOLERANCE)
        assertEquals(box.heightMm, moved.heightMm, TOLERANCE)
    }

    @Test
    fun moveSnapsToTheGrid() {
        val box = Plan3dOpeningBox(
            offsetMm = 1003.0,
            bottomMm = 904.0,
            widthMm = 1000.0,
            heightMm = 1000.0,
        )

        val moved = Plan3dFaceGesture.move(
            box = box,
            dxMm = 0.0,
            dyMm = 0.0,
            faceLengthMm = LENGTH,
            faceHeightMm = HEIGHT,
            snapDistanceMm = 5.0,
        )

        assertEquals(1000.0, moved.offsetMm, TOLERANCE)
        assertEquals(900.0, moved.bottomMm, TOLERANCE)
    }

    @Test
    fun resizingTheStartCornerKeepsTheFarCorner() {
        val box = box()

        val resized = Plan3dFaceGesture.resize(
            box = box,
            grip = Plan3dOpeningGrip.START_BOTTOM,
            targetOffsetMm = 1204.0,
            targetBottomMm = 10.0,
            faceLengthMm = LENGTH,
            faceHeightMm = HEIGHT,
            snapDistanceMm = 10.0,
        )

        assertEquals(1200.0, resized.offsetMm, TOLERANCE)
        assertEquals(0.0, resized.bottomMm, TOLERANCE)
        assertEquals(1200.0, resized.widthMm, TOLERANCE)
        assertEquals(2400.0, resized.heightMm, TOLERANCE)
        assertEquals(2400.0, resized.rightMm, TOLERANCE)
        assertEquals(2400.0, resized.topMm, TOLERANCE)
    }

    @Test
    fun resizingTheEndCornerStopsAtTheFaceAndTheMinimum() {
        val box = box()

        val toEdge = Plan3dFaceGesture.resize(
            box = box,
            grip = Plan3dOpeningGrip.END_TOP,
            targetOffsetMm = 5000.0,
            targetBottomMm = 5000.0,
            faceLengthMm = LENGTH,
            faceHeightMm = HEIGHT,
            snapDistanceMm = 10.0,
        )
        val toMinimum = Plan3dFaceGesture.resize(
            box = box,
            grip = Plan3dOpeningGrip.END_TOP,
            targetOffsetMm = 1001.0,
            targetBottomMm = 901.0,
            faceLengthMm = LENGTH,
            faceHeightMm = HEIGHT,
            snapDistanceMm = 0.0,
        )

        assertEquals(LENGTH, toEdge.rightMm, TOLERANCE)
        assertEquals(HEIGHT, toEdge.topMm, TOLERANCE)
        assertEquals(box.offsetMm, toEdge.offsetMm, TOLERANCE)
        assertEquals(box.bottomMm, toEdge.bottomMm, TOLERANCE)
        assertEquals(box.offsetMm + Plan3dFaceGesture.MIN_SIZE_MM, toMinimum.rightMm, TOLERANCE)
        assertEquals(box.bottomMm + Plan3dFaceGesture.MIN_SIZE_MM, toMinimum.topMm, TOLERANCE)
    }

    @Test
    fun resizingANeighbouringCornerMovesBothEdges() {
        val box = box()

        val resized = Plan3dFaceGesture.resize(
            box = box,
            grip = Plan3dOpeningGrip.START_TOP,
            targetOffsetMm = 900.0,
            targetBottomMm = 2500.0,
            faceLengthMm = LENGTH,
            faceHeightMm = HEIGHT,
            snapDistanceMm = 10.0,
        )

        assertEquals(900.0, resized.offsetMm, TOLERANCE)
        assertEquals(900.0, resized.bottomMm, TOLERANCE)
        assertEquals(1500.0, resized.widthMm, TOLERANCE)
        assertEquals(1600.0, resized.heightMm, TOLERANCE)
        assertEquals(2500.0, resized.topMm, TOLERANCE)
    }

    @Test
    fun aSmallDragIsATapAndABigOneIsAnOpening() {
        val small = Plan3dFaceGesture.draw(
            anchorOffsetMm = 0.0,
            anchorBottomMm = 0.0,
            currentOffsetMm = 60.0,
            currentBottomMm = 60.0,
            faceLengthMm = LENGTH,
            faceHeightMm = HEIGHT,
            snapDistanceMm = 10.0,
        )
        val big = Plan3dFaceGesture.draw(
            anchorOffsetMm = 0.0,
            anchorBottomMm = 0.0,
            currentOffsetMm = 804.0,
            currentBottomMm = 604.0,
            faceLengthMm = LENGTH,
            faceHeightMm = HEIGHT,
            snapDistanceMm = 10.0,
        )

        assertFalse(Plan3dFaceGesture.isDrawn(small, LENGTH, HEIGHT))
        assertTrue(Plan3dFaceGesture.isDrawn(big, LENGTH, HEIGHT))
        assertEquals(800.0, big.widthMm, TOLERANCE)
        assertEquals(600.0, big.heightMm, TOLERANCE)
    }

    @Test
    fun aMirroredBoxFlipsBothEdges() {
        val box = Plan3dOpeningBox(
            offsetMm = 1000.0,
            bottomMm = 0.0,
            widthMm = 1400.0,
            heightMm = 1500.0,
        )

        assertEquals(
            1000.0 to 2400.0,
            Plan3dFaceGesture.displayedSpan(box, LENGTH, false),
        )
        assertEquals(
            1600.0 to 3000.0,
            Plan3dFaceGesture.displayedSpan(box, LENGTH, true),
        )
    }

    @Test
    fun gripsAreHitAtTheCorners() {
        val box = box()

        assertEquals(
            Plan3dOpeningGrip.START_BOTTOM,
            Plan3dFaceGesture.gripAt(box, box.offsetMm, box.bottomMm, 20.0),
        )
        assertEquals(
            Plan3dOpeningGrip.START_TOP,
            Plan3dFaceGesture.gripAt(box, box.offsetMm, box.topMm, 20.0),
        )
        assertEquals(
            Plan3dOpeningGrip.END_BOTTOM,
            Plan3dFaceGesture.gripAt(box, box.rightMm, box.bottomMm, 20.0),
        )
        assertEquals(
            Plan3dOpeningGrip.END_TOP,
            Plan3dFaceGesture.gripAt(box, box.rightMm, box.topMm, 20.0),
        )
        assertNull(
            Plan3dFaceGesture.gripAt(box, box.centerOffsetMm, box.centerBottomMm, 20.0),
        )
    }

    @Test
    fun theDefaultWindowIsCentredOnTheTapAndClampedToTheFace() {
        val face = face()

        val left = Plan3dFaceGesture.defaultBox(face, Plan3dOpeningKind.WINDOW, 300.0)
        val right = Plan3dFaceGesture.defaultBox(face, Plan3dOpeningKind.WINDOW, 3900.0)

        assertEquals(0.0, left.offsetMm, TOLERANCE)
        assertEquals(LENGTH - 1400.0, right.offsetMm, TOLERANCE)
        assertEquals(900.0, right.bottomMm, TOLERANCE)
        assertEquals(1400.0, right.widthMm, TOLERANCE)
        assertEquals(1500.0, right.heightMm, TOLERANCE)
    }

    private fun box(): Plan3dOpeningBox = Plan3dOpeningBox(
        offsetMm = 1000.0,
        bottomMm = 900.0,
        widthMm = 1400.0,
        heightMm = 1500.0,
    )

    private fun face(): Plan3dFace = Plan3dFace(
        edgeId = "wall",
        startNodeId = "a",
        endNodeId = "b",
        start = PlanPoint(0.0, 0.0),
        end = PlanPoint(LENGTH, 0.0),
        lengthMm = LENGTH,
        heightMm = HEIGHT,
    )

    private companion object {
        const val LENGTH = 4000.0
        const val HEIGHT = 2700.0
        const val TOLERANCE = 1e-6
    }
}
