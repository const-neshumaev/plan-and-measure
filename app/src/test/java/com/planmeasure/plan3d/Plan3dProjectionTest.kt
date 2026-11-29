package com.planmeasure.plan3d

import com.planmeasure.plans.PlanContour
import com.planmeasure.plans.PlanDocument
import com.planmeasure.plans.PlanEdge
import com.planmeasure.plans.PlanNode
import com.planmeasure.units.LengthUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class Plan3dProjectionTest {

    @Test
    fun sceneContainsFourWallsAndTwoHorizontalFaces() {
        val scene = Plan3dProjection.scene(rectangleDocument())

        assertEquals(6, scene.size)
        assertEquals(4, scene.count { it.kind == Plan3dFaceKind.WALL })
        assertEquals(1, scene.count { it.kind == Plan3dFaceKind.BOTTOM })
        assertEquals(1, scene.count { it.kind == Plan3dFaceKind.TOP })
    }

    @Test
    fun aWallCanBePickedAtItsProjectedCentre() {
        val document = singleWallDocument()
        val viewport = Plan3dViewport(yawDeg = -90f, pitchDeg = 0f)
        val wall = Plan3dProjection.scene(document).single { it.kind == Plan3dFaceKind.WALL }
        val projector = requireNotNull(Plan3dProjection.projector(document, viewport, 1000f, 800f))
        val centre = wall.center
        val screen = requireNotNull(projector.project(centre))

        val picked = Plan3dProjection.pickFace(
            document = document,
            viewport = viewport,
            width = 1000f,
            height = 800f,
            sx = screen.x,
            sy = screen.y,
        )

        assertEquals("wall", picked)
    }

    @Test
    fun cutawayRemovesWallsBetweenTheCameraAndTheInterior() {
        val document = rectangleDocument()
        val viewport = Plan3dViewport(yawDeg = -55f, pitchDeg = 28f)
        val full = Plan3dProjection.projectedScene(document, viewport, 1000f, 800f, cutaway = false)
        val cut = Plan3dProjection.projectedScene(document, viewport, 1000f, 800f, cutaway = true)

        assertTrue(cut.size < full.size)
        assertTrue(cut.none { it.face.kind == Plan3dFaceKind.TOP })
    }

    @Test
    fun anUnraisedPlanHasNoProjector() {
        val document = rectangleDocument().copy(heightMm = null)

        assertEquals(null, Plan3dProjection.projector(document, Plan3dViewport(), 1000f, 800f))
    }

    @Test
    fun aDoorOnTheFloorNotchesTheWallOutline() {
        val document = rectangleDocument().copy(
            openings = listOf(
                Plan3dOpening(
                    id = "door",
                    edgeId = "bottom",
                    kind = Plan3dOpeningKind.DOOR,
                    offsetMm = "1000",
                    bottomMm = "0",
                    widthMm = "900",
                    heightMm = "2000",
                ),
            ),
        )

        val wall = Plan3dProjection.scene(document).single { it.edgeId == "bottom" }
        val outline = wall.outline.single()

        // The door top corner belongs to the boundary; a plain rectangle has no such point.
        assertTrue(outline.size > 4)
        assertTrue(outline.any { abs(it.x - 1.0) < 1e-9 && abs(it.z - 2.0) < 1e-9 })
    }

    @Test
    fun theFaceSideFollowsTheCameraYaw() {
        val document = rectangleDocument()

        // The bottom wall faces south, so a camera south of the model sees its outer side.
        assertEquals(
            true,
            Plan3dProjection.isFaceSeenFromOutside(
                document = document,
                edgeId = "bottom",
                viewport = Plan3dViewport(yawDeg = -90f, pitchDeg = 20f),
            ),
        )
        assertEquals(
            false,
            Plan3dProjection.isFaceSeenFromOutside(
                document = document,
                edgeId = "bottom",
                viewport = Plan3dViewport(yawDeg = 90f, pitchDeg = 20f),
            ),
        )
    }

    @Test
    fun theDefaultCameraLooksAtTheWestWallFromInside() {
        // The default camera stands to the south-east, so a west wall is seen from the interior
        // and its face editor has to be mirrored to keep the same left side.
        assertEquals(
            false,
            Plan3dProjection.isFaceSeenFromOutside(
                document = rectangleDocument(),
                edgeId = "left",
                viewport = Plan3dViewport(),
            ),
        )
    }

    @Test
    fun jsonRoundTripKeepsTheBaseAndOpenings() {
        val document = rectangleDocument().copy(
            openings = listOf(
                Plan3dOpening(
                    id = "o1",
                    edgeId = "bottom",
                    kind = Plan3dOpeningKind.WINDOW,
                    offsetMm = "1000",
                    bottomMm = "900",
                    widthMm = "1400",
                    heightMm = "1500",
                    comment = "Kitchen window",
                ),
            ),
            calculations = listOf(
                Plan3dCalculation(
                    id = "c1",
                    name = "Walls",
                    kind = Plan3dCalculationKind.WALLS,
                    createdAt = 5,
                ),
            ),
        )

        val decoded = Plan3dJson.decode(Plan3dJson.encode(document))

        assertEquals(document, decoded)
        assertNotNull(decoded.base.mmPerUnit)
    }

    private fun rectangleDocument(): Plan3dDocument = Plan3dDocument(
        id = "doc",
        name = "Room",
        createdAt = 0,
        heightMm = "2700",
        base = PlanDocument(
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
        ),
    )

    private fun singleWallDocument(): Plan3dDocument = Plan3dDocument(
        id = "doc",
        name = "Wall",
        createdAt = 0,
        heightMm = "2700",
        base = PlanDocument(
            id = "base",
            name = "Base",
            unit = LengthUnit.METERS,
            createdAt = 0,
            mmPerUnit = 1000.0,
            nodes = listOf(
                PlanNode("a", 0.0, 0.0),
                PlanNode("b", 4.0, 0.0),
            ),
            contours = listOf(
                PlanContour(id = "wall", edges = listOf(PlanEdge("wall", "a", "b"))),
            ),
        ),
    )
}
