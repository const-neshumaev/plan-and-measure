package com.planmeasure.research

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResearchScenariosTest {

    @Test
    fun scenarioIdsAreUnique() {
        val ids = ResearchScenarios.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun everyScenarioHasUniqueSteps() {
        ResearchScenarios.all.forEach { scenario ->
            assertTrue(scenario.id, scenario.steps.isNotEmpty())
            val stepIds = scenario.steps.map { it.id }
            assertEquals(scenario.id, stepIds.size, stepIds.toSet().size)
        }
    }

    @Test
    fun scenariosCanBeFoundById() {
        assertEquals(
            ResearchScenarios.captureExchange,
            ResearchScenarios.byId(ResearchScenarios.captureExchange.id),
        )
        assertEquals(null, ResearchScenarios.byId("missing"))
    }
}
