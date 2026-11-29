package com.planmeasure.plan3d

import com.planmeasure.plans.PlanDocument
import com.planmeasure.units.LengthUnit
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JsonPlan3dRepositoryTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var directory: File

    @Before
    fun setUp() {
        directory = temp.newFolder("plans3d")
    }

    @Test
    fun createsAndReadsBackTheNestedBase() = runBlocking {
        val repository = JsonPlan3dRepository(directory) { 1_000L }
        repository.reload()

        val document = document()
        repository.create(document)

        assertTrue(File(directory, "$DOC_ID.json").isFile)
        assertTrue(repository.hasDocument(DOC_ID))
        assertEquals(1, repository.plans.value.size)

        val reopened = JsonPlan3dRepository(directory) { 2_000L }
        reopened.reload()
        val loaded = requireNotNull(reopened.load(DOC_ID))
        assertEquals("Room", loaded.name)
        assertEquals("2700", loaded.heightMm)
        assertEquals("Kitchen", loaded.base.name)
        assertTrue(loaded.isRaised)
    }

    @Test
    fun updatePersistsHeightAndOpenings() = runBlocking {
        val repository = JsonPlan3dRepository(directory) { 1_000L }
        repository.reload()
        val created = repository.create(document())

        val updated = created.copy(
            heightMm = "2500",
            openings = listOf(
                Plan3dOpening(
                    id = "o1",
                    edgeId = "edge",
                    widthMm = "900",
                    heightMm = "2000",
                ),
            ),
        )
        repository.update(updated)

        val reopened = JsonPlan3dRepository(directory) { 2_000L }
        reopened.reload()
        assertEquals(updated, reopened.load(DOC_ID))
    }

    @Test
    fun renamesTheDocumentAndTheBase() = runBlocking {
        val repository = JsonPlan3dRepository(directory) { 1_000L }
        repository.reload()
        repository.create(document())

        val renamed = repository.rename(DOC_ID, "Hall")

        assertEquals("Hall", renamed?.name)
        assertEquals("Hall", renamed?.base?.name)
    }

    @Test
    fun deletesTheFile() = runBlocking {
        val repository = JsonPlan3dRepository(directory) { 1_000L }
        repository.reload()
        repository.create(document())

        repository.delete(DOC_ID)

        assertNull(repository.load(DOC_ID))
        assertFalse(repository.hasDocument(DOC_ID))
        assertTrue(repository.plans.value.isEmpty())
    }

    private fun document(): Plan3dDocument = Plan3dDocument(
        id = DOC_ID,
        name = "Room",
        createdAt = 1_000L,
        heightMm = "2700",
        base = PlanDocument(
            id = BASE_ID,
            name = "Kitchen",
            unit = LengthUnit.METERS,
            createdAt = 1_000L,
            mmPerUnit = 1000.0,
            nodes = listOf(
                com.planmeasure.plans.PlanNode(NODE_A, 0.0, 0.0),
                com.planmeasure.plans.PlanNode(NODE_B, 3.0, 0.0),
            ),
            contours = listOf(
                com.planmeasure.plans.PlanContour(
                    id = CONTOUR_ID,
                    edges = listOf(
                        com.planmeasure.plans.PlanEdge("edge", NODE_A, NODE_B),
                    ),
                ),
            ),
        ),
    )

    private companion object {
        const val DOC_ID = "00000000-0000-0000-0000-000000000001"
        const val BASE_ID = "00000000-0000-0000-0000-000000000002"
        const val NODE_A = "00000000-0000-0000-0000-000000000010"
        const val NODE_B = "00000000-0000-0000-0000-000000000011"
        const val CONTOUR_ID = "00000000-0000-0000-0000-000000000020"
    }
}
