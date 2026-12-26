package com.planmeasure.research

import androidx.annotation.StringRes
import com.planmeasure.logging.LogSanitizer

/** How a research experiment is driven. */
enum class ResearchMode(val reportName: String) {
    /** The app walks the user through a fixed sequence of steps. */
    Scenario("scenario"),

    /** The user interacts with the device and adds markers manually. */
    Free("free"),
}

/** What the user has to do on one scenario step. */
enum class ResearchStepKind {
    INFO,
    CONFIRM,
    OBSERVATION,
}

/** Stable step state stored in the report. */
enum class ResearchStepStatus {
    CONFIRMED,
    OBSERVED,
    SKIPPED,
    ABORTED,
}

data class ResearchStep(
    val id: String,
    val kind: ResearchStepKind,
    @param:StringRes val promptRes: Int,
)

data class ResearchScenario(
    val id: String,
    @param:StringRes val titleRes: Int,
    @param:StringRes val descriptionRes: Int,
    val steps: List<ResearchStep>,
)

/** One answered scenario step; the report turns it into a `# step:` line. */
data class ResearchStepAnswer(
    val stepId: String,
    val status: ResearchStepStatus,
    val value: String? = null,
    val unit: String? = null,
    val comment: String? = null,
)

data class ResearchExperiment(
    val mode: ResearchMode,
    val scenario: ResearchScenario?,
    val deviceName: String?,
    val startedAt: Long,
    val stepIndex: Int = 0,
    val stepAnswers: List<ResearchStepAnswer> = emptyList(),
) {
    val currentStep: ResearchStep?
        get() = scenario?.steps?.getOrNull(stepIndex)

    val scenarioCompleted: Boolean
        get() = scenario == null || stepIndex >= scenario.steps.size
}

/** Finished, shareable result of one experiment. */
data class ResearchResult(
    val fileName: String,
    val report: String,
    val entries: Int,
    val droppedEntries: Int,
    val durationMs: Long,
    val mode: ResearchMode,
    val scenarioId: String?,
    val hasRawTraffic: Boolean = false,
    val saved: Boolean = false,
    val shared: Boolean = false,
)

/** Formats the user's value, unit and note into a single log line. */
object ObservationText {

    fun format(value: String?, unit: String?, comment: String?): String {
        val text = value?.trim().orEmpty()
        val measurementUnit = unit?.trim().orEmpty()
        val note = comment?.trim().orEmpty()
        val measurement = when {
            text.isEmpty() -> ""
            measurementUnit.isEmpty() -> text
            else -> "$text $measurementUnit"
        }
        return listOf(measurement, note)
            .filter { it.isNotEmpty() }
            .joinToString(" - ")
            .ifEmpty { "marker" }
            .oneLine()
    }
}

fun ResearchStepAnswer.toReportLine(): String = LogSanitizer.redact(
    buildString {
        append("# step: ").append(stepId).append(" status=").append(status.name.lowercase())
        value?.let { append(" value=").append(it.oneLine()) }
        unit?.let { append(" unit=").append(it.oneLine()) }
        comment?.let { append(" comment=").append(it.oneLine()) }
    },
)

private fun String.oneLine(): String =
    replace('\r', ' ').replace('\n', ' ').replace('\t', ' ')
