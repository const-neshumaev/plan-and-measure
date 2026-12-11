package com.planmeasure.research

import com.planmeasure.R

/**
 * Built-in research scenarios.
 *
 * Scenario mode is intentionally observation-first: it never writes to the device. The
 * manual write tool stays in free mode and asks for confirmation (ADR 0052).
 */
object ResearchScenarios {

    val captureExchange = ResearchScenario(
        id = "capture_exchange",
        titleRes = R.string.scenario_generic_title,
        descriptionRes = R.string.scenario_generic_description,
        steps = listOf(
            ResearchStep(
                id = "intro",
                kind = ResearchStepKind.INFO,
                promptRes = R.string.scenario_generic_intro,
            ),
            ResearchStep(
                id = "first_action",
                kind = ResearchStepKind.CONFIRM,
                promptRes = R.string.scenario_generic_first_action,
            ),
            ResearchStep(
                id = "first_value",
                kind = ResearchStepKind.OBSERVATION,
                promptRes = R.string.scenario_generic_first_value,
            ),
            ResearchStep(
                id = "second_action",
                kind = ResearchStepKind.CONFIRM,
                promptRes = R.string.scenario_generic_second_action,
            ),
            ResearchStep(
                id = "second_value",
                kind = ResearchStepKind.OBSERVATION,
                promptRes = R.string.scenario_generic_second_value,
            ),
            ResearchStep(
                id = "done",
                kind = ResearchStepKind.INFO,
                promptRes = R.string.scenario_generic_done,
            ),
        ),
    )

    val threeDistances = ResearchScenario(
        id = "three_distances",
        titleRes = R.string.scenario_three_title,
        descriptionRes = R.string.scenario_three_description,
        steps = listOf(
            ResearchStep(
                id = "distance_1_action",
                kind = ResearchStepKind.CONFIRM,
                promptRes = R.string.scenario_three_step1,
            ),
            ResearchStep(
                id = "distance_1_value",
                kind = ResearchStepKind.OBSERVATION,
                promptRes = R.string.scenario_three_value1,
            ),
            ResearchStep(
                id = "distance_2_action",
                kind = ResearchStepKind.CONFIRM,
                promptRes = R.string.scenario_three_step2,
            ),
            ResearchStep(
                id = "distance_2_value",
                kind = ResearchStepKind.OBSERVATION,
                promptRes = R.string.scenario_three_value2,
            ),
            ResearchStep(
                id = "distance_3_action",
                kind = ResearchStepKind.CONFIRM,
                promptRes = R.string.scenario_three_step3,
            ),
            ResearchStep(
                id = "distance_3_value",
                kind = ResearchStepKind.OBSERVATION,
                promptRes = R.string.scenario_three_value3,
            ),
        ),
    )

    val displayMismatch = ResearchScenario(
        id = "display_mismatch",
        titleRes = R.string.scenario_mismatch_title,
        descriptionRes = R.string.scenario_mismatch_description,
        steps = listOf(
            ResearchStep(
                id = "action",
                kind = ResearchStepKind.CONFIRM,
                promptRes = R.string.scenario_mismatch_action,
            ),
            ResearchStep(
                id = "device_value",
                kind = ResearchStepKind.OBSERVATION,
                promptRes = R.string.scenario_mismatch_device_value,
            ),
            ResearchStep(
                id = "app_value",
                kind = ResearchStepKind.OBSERVATION,
                promptRes = R.string.scenario_mismatch_app_value,
            ),
            ResearchStep(
                id = "comment",
                kind = ResearchStepKind.OBSERVATION,
                promptRes = R.string.scenario_mismatch_comment,
            ),
        ),
    )

    val all: List<ResearchScenario> = listOf(captureExchange, threeDistances, displayMismatch)

    fun byId(id: String?): ResearchScenario? = all.firstOrNull { it.id == id }
}
