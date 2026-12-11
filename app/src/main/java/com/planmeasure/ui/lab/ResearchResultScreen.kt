package com.planmeasure.ui.lab

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.planmeasure.R
import com.planmeasure.research.ResearchMode
import com.planmeasure.research.ResearchResult
import com.planmeasure.research.ResearchScenarios
import java.util.Locale

/** Summary of a finished experiment with the actions needed to keep or send the report. */
@Composable
fun ResearchResultScreen(
    result: ResearchResult,
    onShare: () -> Unit,
    onSave: () -> Unit,
    onDone: () -> Unit,
) {
    val scenario = ResearchScenarios.byId(result.scenarioId)
    val mode = if (result.mode == ResearchMode.Scenario && scenario != null) {
        stringResource(R.string.lab_result_scenario, stringResource(scenario.titleRes))
    } else {
        stringResource(R.string.lab_result_mode, stringResource(R.string.lab_result_free))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.lab_result_entries, result.entries),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = stringResource(
                        R.string.lab_result_duration,
                        formatDuration(result.durationMs),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = mode,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (result.droppedEntries > 0) {
                    Text(
                        text = stringResource(
                            R.string.lab_result_truncated,
                            result.droppedEntries,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (!result.saved) {
                    Text(
                        text = stringResource(R.string.lab_result_unsaved),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Text(
            text = stringResource(R.string.lab_result_details),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Button(
            onClick = onSave,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.lab_result_save))
        }
        OutlinedButton(
            onClick = onShare,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.lab_result_share))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = onDone) {
                Text(stringResource(R.string.lab_result_done))
            }
        }
    }
}

private fun formatDuration(ms: Long): String {
    val totalSeconds = (ms / 1_000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%d:%02d", minutes, seconds)
}
