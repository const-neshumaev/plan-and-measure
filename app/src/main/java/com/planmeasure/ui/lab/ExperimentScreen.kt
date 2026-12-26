package com.planmeasure.ui.lab

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.planmeasure.LabViewModel
import com.planmeasure.R
import com.planmeasure.ble.BleUuids
import com.planmeasure.ble.GattCharInfo
import com.planmeasure.ble.GattServiceInfo
import com.planmeasure.ble.GattState
import com.planmeasure.ble.SelectedProtocol
import com.planmeasure.logging.Hex
import com.planmeasure.logging.LogEntry
import com.planmeasure.logging.LogKind
import com.planmeasure.research.ResearchExperiment
import com.planmeasure.research.ResearchStepKind
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.delay

@Composable
fun ExperimentScreen(viewModel: LabViewModel) {
    val gattState by viewModel.gattState.collectAsState()
    val entries by viewModel.entries.collectAsState()
    val droppedEntries by viewModel.droppedEntries.collectAsState()
    val experiment by viewModel.experiment.collectAsState()
    val connectingAddress by viewModel.connectingAddress.collectAsState()
    val reconnecting by viewModel.reconnecting.collectAsState()
    val selectedProtocol by viewModel.selectedProtocol.collectAsState()

    var selectedTab by remember { mutableStateOf(0) }
    var observationForStep by remember { mutableStateOf(false) }
    var showObservation by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        SessionHeader(
            experiment = experiment,
            gattState = gattState,
            selectedProtocol = selectedProtocol,
            connectingAddress = connectingAddress,
            reconnecting = reconnecting,
            onRetry = viewModel::retryExperimentConnection,
        )

        val current = experiment
        if (current?.scenario != null) {
            ScenarioCard(
                experiment = current,
                connected = gattState.connected && gattState.services.isNotEmpty(),
                connecting = connectingAddress != null || reconnecting,
                onComplete = viewModel::completeScenarioStep,
                onSkip = viewModel::skipScenarioStep,
                onObserve = {
                    observationForStep = true
                    showObservation = true
                },
            )
        }

        TabRow(selectedTabIndex = selectedTab) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text(stringResource(R.string.device_tab_gatt)) },
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text(stringResource(R.string.device_tab_log, entries.size)) },
            )
        }

        Box(Modifier.weight(1f)) {
            when (selectedTab) {
                0 -> GattTab(viewModel, gattState)
                else -> LogTab(
                    entries = entries,
                    droppedEntries = droppedEntries,
                    onMarker = {
                        observationForStep = false
                        showObservation = true
                    },
                )
            }
        }
    }

    if (showObservation) {
        val step = experiment?.currentStep
        val forStep = observationForStep && step?.kind == ResearchStepKind.OBSERVATION
        val stepPrompt = if (forStep) step?.promptRes else null
        ObservationDialog(
            title = stringResource(
                if (forStep) R.string.lab_observation_title else R.string.lab_marker_title,
            ),
            description = if (stepPrompt != null) {
                stringResource(stepPrompt)
            } else {
                stringResource(R.string.lab_marker_description)
            },
            onDismiss = { showObservation = false },
            onConfirm = { value, unit, comment ->
                if (forStep) {
                    viewModel.observeScenarioStep(value, unit, comment)
                } else {
                    viewModel.addMarker(value, unit, comment)
                }
                showObservation = false
            },
        )
    }
}

@Composable
private fun SessionHeader(
    experiment: ResearchExperiment?,
    gattState: GattState,
    selectedProtocol: SelectedProtocol?,
    connectingAddress: String?,
    reconnecting: Boolean,
    onRetry: () -> Unit,
) {
    val startedAt = experiment?.startedAt
    val protocolText = selectedProtocol?.id
        ?: stringResource(R.string.lab_protocol_unknown)
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startedAt) {
        if (startedAt == null) return@LaunchedEffect
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000L)
        }
    }

    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.lab_recording),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (startedAt != null) {
                    Text(
                        text = stringResource(
                            R.string.lab_elapsed,
                            formatElapsed(now - startedAt),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Spacer(Modifier.weight(1f))
                if (connectingAddress != null || reconnecting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                    Text(
                        text = stringResource(
                            if (reconnecting) R.string.lab_reconnecting else R.string.lab_connecting,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else if (!gattState.connected || gattState.services.isEmpty()) {
                    Text(
                        text = if (gattState.connected) {
                            stringResource(R.string.lab_no_services)
                        } else {
                            stringResource(R.string.lab_not_connected)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(onClick = onRetry) {
                        Text(stringResource(R.string.lab_retry_connection))
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(
                        if (gattState.connected) {
                            R.string.device_connected
                        } else {
                            R.string.device_disconnected
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = stringResource(R.string.device_mtu, gattState.mtu),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = pluralStringResource(
                        R.plurals.device_services,
                        gattState.services.size,
                        gattState.services.size,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = stringResource(R.string.lab_protocol, protocolText),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun ScenarioCard(
    experiment: ResearchExperiment,
    connected: Boolean,
    connecting: Boolean,
    onComplete: () -> Unit,
    onSkip: () -> Unit,
    onObserve: () -> Unit,
) {
    val scenario = experiment.scenario ?: return
    val step = experiment.currentStep
    val enabled = connected && !connecting && step != null

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(scenario.titleRes),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(
                        R.string.lab_step_progress,
                        minOf(experiment.stepIndex + 1, scenario.steps.size),
                        scenario.steps.size,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                )
            }

            if (step == null) {
                Text(
                    text = stringResource(R.string.lab_step_done),
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                Text(
                    text = stringResource(step.promptRes),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (step.kind) {
                        ResearchStepKind.INFO -> Button(
                            onClick = onComplete,
                            enabled = enabled,
                        ) {
                            Text(stringResource(R.string.lab_step_next))
                        }

                        ResearchStepKind.CONFIRM -> {
                            Button(onClick = onComplete, enabled = enabled) {
                                Text(stringResource(R.string.lab_step_confirm))
                            }
                            TextButton(onClick = onSkip, enabled = enabled) {
                                Text(stringResource(R.string.lab_step_skip))
                            }
                        }

                        ResearchStepKind.OBSERVATION -> {
                            Button(onClick = onObserve, enabled = enabled) {
                                Text(stringResource(R.string.lab_step_observe))
                            }
                            TextButton(onClick = onSkip, enabled = enabled) {
                                Text(stringResource(R.string.lab_step_skip))
                            }
                        }
                    }
                }
                if (!connected && !connecting) {
                    Text(
                        text = stringResource(R.string.lab_not_connected),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun ObservationDialog(
    title: String,
    description: String,
    onDismiss: () -> Unit,
    onConfirm: (value: String, unit: String, comment: String) -> Unit,
) {
    var value by remember { mutableStateOf("") }
    var comment by remember { mutableStateOf("") }
    var selectedUnit by remember { mutableStateOf<String?>(null) }
    var customUnit by remember { mutableStateOf("") }
    var customSelected by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.lab_observation_value)) },
                    placeholder = { Text(stringResource(R.string.lab_observation_value_hint)) },
                    singleLine = true,
                )
                Text(
                    text = stringResource(R.string.lab_observation_unit),
                    style = MaterialTheme.typography.labelMedium,
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(QUICK_UNITS) { chip ->
                        FilterChip(
                            selected = !customSelected && selectedUnit == chip.value,
                            onClick = {
                                customSelected = false
                                selectedUnit = chip.value
                            },
                            label = { Text(stringResource(chip.labelRes)) },
                        )
                    }
                    item {
                        FilterChip(
                            selected = customSelected,
                            onClick = { customSelected = true },
                            label = {
                                Text(stringResource(R.string.lab_observation_unit_custom))
                            },
                        )
                    }
                }
                if (customSelected) {
                    OutlinedTextField(
                        value = customUnit,
                        onValueChange = { customUnit = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.lab_observation_unit)) },
                        placeholder = {
                            Text(stringResource(R.string.lab_observation_unit_hint))
                        },
                        singleLine = true,
                    )
                }
                OutlinedTextField(
                    value = comment,
                    onValueChange = { comment = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.lab_observation_comment)) },
                    placeholder = {
                        Text(stringResource(R.string.lab_observation_comment_hint))
                    },
                    minLines = 2,
                    maxLines = 3,
                )
                Text(
                    text = stringResource(R.string.lab_observation_privacy),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val unit = if (customSelected) {
                        customUnit.trim()
                    } else {
                        selectedUnit.orEmpty()
                    }
                    onConfirm(value.trim(), unit, comment.trim())
                },
            ) {
                Text(stringResource(R.string.lab_observation_add))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun GattTab(viewModel: LabViewModel, gattState: GattState) {
    val writable = remember(gattState.services) { gattState.writableCharacteristics }
    val emptyTextError = stringResource(R.string.device_error_empty_text)
    val invalidHexError = stringResource(R.string.device_error_invalid_hex)

    var selectedChar by remember { mutableStateOf<UUID?>(null) }
    var input by remember { mutableStateOf("") }
    var textMode by remember { mutableStateOf(false) }
    var appendCrLf by remember { mutableStateOf(true) }
    var withResponse by remember { mutableStateOf(true) }
    var inputError by remember { mutableStateOf<String?>(null) }
    var pendingWrite by remember { mutableStateOf<PendingWrite?>(null) }

    LaunchedEffect(writable) {
        if (writable.none { it.uuid == selectedChar }) {
            selectedChar = writable.firstOrNull()?.uuid
        }
    }

    fun send() {
        val chUuid = selectedChar ?: return
        val bytes = if (textMode) {
            val base = input.toByteArray(Charsets.UTF_8)
            if (appendCrLf) base + byteArrayOf(0x0D, 0x0A) else base
        } else {
            Hex.parse(input)
        }
        if (bytes == null || bytes.isEmpty()) {
            inputError = if (textMode) emptyTextError else invalidHexError
            return
        }
        inputError = null
        pendingWrite = PendingWrite(chUuid, bytes, withResponse)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            WriteCard(
                writable = writable,
                selectedChar = selectedChar,
                onSelectChar = { selectedChar = it },
                input = input,
                onInputChange = { input = it },
                textMode = textMode,
                onTextModeChange = { textMode = it },
                appendCrLf = appendCrLf,
                onAppendCrLfChange = { appendCrLf = it },
                withResponse = withResponse,
                onWithResponseChange = { withResponse = it },
                inputError = inputError,
                onSend = { send() },
            )
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { viewModel.subscribeAll() }) {
                    Text(stringResource(R.string.device_subscribe_all))
                }
                OutlinedButton(onClick = { viewModel.readAll() }) {
                    Text(stringResource(R.string.device_read_all))
                }
            }
        }

        gattState.services.forEach { service ->
            item(key = "service-${service.uuid}") {
                ServiceRow(service)
            }
            items(service.characteristics, key = { "char-${service.uuid}-${it.uuid}" }) { characteristic ->
                CharacteristicRow(characteristic, viewModel)
            }
        }
    }

    val pending = pendingWrite
    if (pending != null) {
        AlertDialog(
            onDismissRequest = { pendingWrite = null },
            title = { Text(stringResource(R.string.lab_write_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.lab_write_confirm_text,
                        pending.bytes.size,
                        BleUuids.label(pending.uuid),
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.write(pending.uuid, pending.bytes, pending.withResponse)
                        pendingWrite = null
                    },
                ) {
                    Text(stringResource(R.string.lab_write_confirm_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingWrite = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun WriteCard(
    writable: List<GattCharInfo>,
    selectedChar: UUID?,
    onSelectChar: (UUID) -> Unit,
    input: String,
    onInputChange: (String) -> Unit,
    textMode: Boolean,
    onTextModeChange: (Boolean) -> Unit,
    appendCrLf: Boolean,
    onAppendCrLfChange: (Boolean) -> Unit,
    withResponse: Boolean,
    onWithResponseChange: (Boolean) -> Unit,
    inputError: String?,
    onSend: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.device_write_title),
                style = MaterialTheme.typography.titleSmall,
            )

            if (writable.isEmpty()) {
                Text(
                    text = stringResource(R.string.device_no_writable),
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                writable.forEach { characteristic ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectChar(characteristic.uuid) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = characteristic.uuid == selectedChar,
                            onClick = { onSelectChar(characteristic.uuid) },
                        )
                        Text(
                            text = BleUuids.label(characteristic.uuid),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = !textMode, onClick = { onTextModeChange(false) })
                    Text(
                        text = stringResource(R.string.device_hex),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.width(12.dp))
                    RadioButton(selected = textMode, onClick = { onTextModeChange(true) })
                    Text(
                        text = stringResource(R.string.device_text),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                OutlinedTextField(
                    value = input,
                    onValueChange = onInputChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = {
                        Text(
                            stringResource(
                                if (textMode) {
                                    R.string.device_payload_text
                                } else {
                                    R.string.device_payload_hex
                                },
                            ),
                        )
                    },
                    placeholder = {
                        Text(
                            stringResource(
                                if (textMode) {
                                    R.string.device_payload_text_hint
                                } else {
                                    R.string.device_payload_hex_hint
                                },
                            ),
                        )
                    },
                    singleLine = true,
                    isError = inputError != null,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = FontFamily.Monospace,
                    ),
                )

                if (inputError != null) {
                    Text(
                        text = inputError,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                if (textMode) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = appendCrLf, onCheckedChange = onAppendCrLfChange)
                        Text(
                            text = stringResource(R.string.device_append_crlf),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = withResponse, onCheckedChange = onWithResponseChange)
                    Text(
                        text = stringResource(R.string.device_write_with_response),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                Button(
                    onClick = onSend,
                    enabled = selectedChar != null && input.isNotBlank(),
                ) {
                    Text(stringResource(R.string.device_send))
                }
            }
        }
    }
}

@Composable
private fun ServiceRow(service: GattServiceInfo) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
    ) {
        Text(
            text = BleUuids.label(service.uuid),
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            text = service.uuid.toString(),
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@Composable
private fun CharacteristicRow(characteristic: GattCharInfo, viewModel: LabViewModel) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp)) {
            Text(
                text = BleUuids.label(characteristic.uuid),
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                text = characteristic.uuid.toString(),
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
            )
            if (characteristic.propertiesLabel.isNotEmpty()) {
                Text(
                    text = characteristic.propertiesLabel,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            if (characteristic.descriptorUuids.isNotEmpty()) {
                Text(
                    text = stringResource(
                        R.string.device_descriptors,
                        characteristic.descriptorUuids.joinToString(", ") {
                            BleUuids.label(it)
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (characteristic.canRead) {
                    TextButton(onClick = { viewModel.read(characteristic.uuid) }) {
                        Text(stringResource(R.string.device_read))
                    }
                }
                if (characteristic.canSubscribe) {
                    Text(
                        text = stringResource(
                            if (characteristic.notifying) {
                                R.string.device_notifying
                            } else {
                                R.string.device_not_notifying
                            },
                        ),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = characteristic.notifying,
                        onCheckedChange = {
                            viewModel.setNotifications(characteristic.uuid, it)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun LogTab(
    entries: List<LogEntry>,
    droppedEntries: Int,
    onMarker: () -> Unit,
) {
    val listState = rememberLazyListState()

    LaunchedEffect(entries.size) {
        if (entries.isNotEmpty()) {
            listState.scrollToItem(entries.lastIndex)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = onMarker) {
                Text(stringResource(R.string.lab_log_marker))
            }
        }
        if (droppedEntries > 0) {
            Text(
                text = stringResource(R.string.lab_truncated_warning, droppedEntries),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }

        if (entries.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.lab_log_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(8.dp),
            ) {
                items(entries, key = { it.seq }) { entry ->
                    LogRow(entry)
                }
                item { Spacer(Modifier.height(8.dp)) }
            }
        }
    }
}

@Composable
private fun LogRow(entry: LogEntry) {
    val color = when (entry.kind) {
        LogKind.ERROR -> MaterialTheme.colorScheme.error
        LogKind.MARKER -> MaterialTheme.colorScheme.primary
        LogKind.NOTIFY -> MaterialTheme.colorScheme.tertiary
        LogKind.WRITE -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.onSurface
    }
    SelectionContainer {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
        ) {
            Text(
                text = "#${entry.seq} ${entry.clock} +${entry.elapsedMs}ms " +
                    "${entry.kind.name} ${entry.source} - ${entry.message}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = color,
            )
            entry.hex?.let { hex ->
                Text(
                    text = hex,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
            entry.ascii?.let { ascii ->
                Text(
                    text = "|$ascii|",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

private data class PendingWrite(
    val uuid: UUID,
    val bytes: ByteArray,
    val withResponse: Boolean,
)

private data class QuickUnit(
    @param:StringRes val labelRes: Int,
    val value: String,
)

/** Quick unit choices; the stored value stays language-independent while the label is localized. */
private val QUICK_UNITS = listOf(
    QuickUnit(R.string.unit_meters, "m"),
    QuickUnit(R.string.unit_centimeters, "cm"),
    QuickUnit(R.string.unit_millimeters, "mm"),
    QuickUnit(R.string.unit_feet, "ft"),
    QuickUnit(R.string.unit_inches, "in"),
)

private fun formatElapsed(ms: Long): String {
    val totalSeconds = (ms / 1_000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%d:%02d", minutes, seconds)
}
