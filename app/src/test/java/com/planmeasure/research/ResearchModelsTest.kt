package com.planmeasure.research

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResearchModelsTest {

    @Test
    fun observationKeepsValueUnitAndComment() {
        assertEquals(
            "1.234 m - display shows length",
            ObservationText.format(" 1.234 ", " m ", " display shows length "),
        )
    }

    @Test
    fun observationWithCustomUnitAndNoComment() {
        assertEquals("2 yd", ObservationText.format("2", "yd", ""))
    }

    @Test
    fun observationWithoutValueIsJustTheComment() {
        assertEquals("laser on", ObservationText.format("", "m", "laser on"))
    }

    @Test
    fun emptyObservationFallsBackToMarker() {
        assertEquals("marker", ObservationText.format(" ", " ", " "))
    }

    @Test
    fun observationNeverContainsLineBreaks() {
        assertEquals(
            "1 m - first second",
            ObservationText.format("1", "m", "first\nsecond"),
        )
    }

    @Test
    fun reportLineContainsStatusAndOptionalFields() {
        val line = ResearchStepAnswer(
            stepId = "first_value",
            status = ResearchStepStatus.OBSERVED,
            value = "1.234",
            unit = "m",
            comment = "display",
        ).toReportLine()

        assertEquals(
            "# step: first_value status=observed value=1.234 unit=m comment=display",
            line,
        )
    }

    @Test
    fun reportLineDropsLineBreaks() {
        val line = ResearchStepAnswer(
            stepId = "comment",
            status = ResearchStepStatus.OBSERVED,
            comment = "one\ntwo",
        ).toReportLine()

        assertEquals("# step: comment status=observed comment=one two", line)
    }

    @Test
    fun reportLineRedactsMacAddresses() {
        val line = ResearchStepAnswer(
            stepId = "comment",
            status = ResearchStepStatus.OBSERVED,
            value = "AA:BB:CC:DD:EE:FF",
            unit = "m",
            comment = "seen 11-22-33-44-55-66",
        ).toReportLine()

        assertEquals(
            "# step: comment status=observed value=<device> unit=m comment=seen <device>",
            line,
        )
    }

    @Test
    fun experimentTracksCurrentStepAndCompletion() {
        val scenario = ResearchScenario(
            id = "test",
            titleRes = 1,
            descriptionRes = 2,
            steps = listOf(
                ResearchStep("a", ResearchStepKind.INFO, 3),
                ResearchStep("b", ResearchStepKind.OBSERVATION, 4),
            ),
        )
        val start = ResearchExperiment(
            mode = ResearchMode.Scenario,
            scenario = scenario,
            deviceName = "device",
            startedAt = 0L,
        )

        assertEquals("a", start.currentStep?.id)
        assertFalse(start.scenarioCompleted)

        val done = start.copy(stepIndex = 2)
        assertNull(done.currentStep)
        assertTrue(done.scenarioCompleted)
    }

    @Test
    fun freeExperimentIsAlwaysComplete() {
        val experiment = ResearchExperiment(
            mode = ResearchMode.Free,
            scenario = null,
            deviceName = null,
            startedAt = 0L,
        )

        assertNull(experiment.currentStep)
        assertTrue(experiment.scenarioCompleted)
    }
}
