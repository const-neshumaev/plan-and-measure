package com.planmeasure.ui.lab

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.planmeasure.ble.ScanItem
import com.planmeasure.ble.looksLikeRangefinder
import com.planmeasure.research.ResearchMode
import com.planmeasure.research.ResearchScenario
import com.planmeasure.research.ResearchScenarios
import com.planmeasure.ui.components.BleAvailabilityGate

@Composable
fun ScanScreen(viewModel: LabViewModel) {
    val devices by viewModel.devices.collectAsState()
    val scanning by viewModel.scanning.collectAsState()
    val connectingAddress by viewModel.connectingAddress.collectAsState()
    val requestMtuOnConnect by viewModel.requestMtuOnConnect.collectAsState()
    val gattState by viewModel.gattState.collectAsState()

    var modeName by rememberSaveable { mutableStateOf(ResearchMode.Scenario.name) }
    val mode = ResearchMode.valueOf(modeName)
    var scenarioId by rememberSaveable {
        mutableStateOf(ResearchScenarios.all.first().id)
    }
    val scenario = ResearchScenarios.byId(scenarioId) ?: ResearchScenarios.all.first()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ExperimentSettingsCard(
            mode = mode,
            onMode = { modeName = it.name },
            scenario = scenario,
            onScenario = { scenarioId = it },
        )

        if (gattState.connected) {
            ConnectedDeviceCard(
                name = gattState.deviceName,
                address = gattState.deviceAddress,
                onStart = {
                    viewModel.startExperimentWithConnectedDevice(
                        mode = mode,
                        scenarioId = if (mode == ResearchMode.Scenario) scenario.id else null,
                    )
                },
            )
        }

        BleAvailabilityGate {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = {
                        if (scanning) viewModel.stopScan() else viewModel.startScan()
                    },
                ) {
                    Text(
                        stringResource(
                            if (scanning) R.string.scan_stop else R.string.scan_start,
                        ),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Checkbox(
                    checked = requestMtuOnConnect,
                    onCheckedChange = viewModel::setRequestMtuOnConnect,
                )
                Text(
                    text = stringResource(R.string.scan_request_mtu),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
            }

            Text(
                text = if (scanning) {
                    pluralStringResource(R.plurals.scan_scanning, devices.size, devices.size)
                } else {
                    pluralStringResource(R.plurals.scan_found, devices.size, devices.size)
                },
                style = MaterialTheme.typography.bodySmall,
            )

            if (devices.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.scan_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(devices, key = { it.address }) { item ->
                        DeviceCard(
                            item = item,
                            connecting = connectingAddress == item.address,
                            onStart = {
                                viewModel.startExperiment(
                                    item = item,
                                    mode = mode,
                                    scenarioId = if (mode == ResearchMode.Scenario) {
                                        scenario.id
                                    } else {
                                        null
                                    },
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectedDeviceCard(
    name: String?,
    address: String?,
    onStart: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.lab_connected_title),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = name ?: stringResource(R.string.device_unknown),
                style = MaterialTheme.typography.titleMedium,
            )
            address?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Text(
                text = stringResource(R.string.lab_connected_hint),
                style = MaterialTheme.typography.bodySmall,
            )
            Button(
                onClick = onStart,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.lab_connected_start))
            }
        }
    }
}

@Composable
private fun ExperimentSettingsCard(
    mode: ResearchMode,
    onMode: (ResearchMode) -> Unit,
    scenario: ResearchScenario,
    onScenario: (String) -> Unit,
) {
    var scenarioMenu by remember { mutableStateOf(false) }

    Card(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.lab_mode),
                style = MaterialTheme.typography.titleSmall,
            )
            ModeRow(
                label = stringResource(R.string.lab_mode_scenario),
                details = stringResource(R.string.lab_mode_scenario_details),
                selected = mode == ResearchMode.Scenario,
                onClick = { onMode(ResearchMode.Scenario) },
            )
            ModeRow(
                label = stringResource(R.string.lab_mode_free),
                details = stringResource(R.string.lab_mode_free_details),
                selected = mode == ResearchMode.Free,
                onClick = { onMode(ResearchMode.Free) },
            )

            if (mode == ResearchMode.Scenario) {
                Text(
                    text = stringResource(R.string.lab_scenario),
                    style = MaterialTheme.typography.labelLarge,
                )
                Box {
                    OutlinedButton(onClick = { scenarioMenu = true }) {
                        Text(stringResource(scenario.titleRes))
                    }
                    DropdownMenu(
                        expanded = scenarioMenu,
                        onDismissRequest = { scenarioMenu = false },
                    ) {
                        ResearchScenarios.all.forEach { item ->
                            DropdownMenuItem(
                                text = { Text(stringResource(item.titleRes)) },
                                onClick = {
                                    onScenario(item.id)
                                    scenarioMenu = false
                                },
                            )
                        }
                    }
                }
                Text(
                    text = stringResource(scenario.descriptionRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Text(
                text = stringResource(R.string.lab_privacy_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ModeRow(
    label: String,
    details: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(Modifier.weight(1f)) {
            Text(text = label, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = details,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DeviceCard(
    item: ScanItem,
    connecting: Boolean,
    onStart: () -> Unit,
) {
    val rangefinder = item.looksLikeRangefinder()
    val rssiText = stringResource(
        if (item.connectable) R.string.scan_rssi else R.string.scan_rssi_not_connectable,
        item.rssi,
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = if (rangefinder) {
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        } else {
            CardDefaults.cardColors()
        },
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    if (rangefinder) {
                        Text(
                            text = stringResource(R.string.connect_section_rangefinder),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    Text(
                        text = item.name ?: stringResource(R.string.scan_unnamed),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = item.address,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                    Text(
                        text = rssiText,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                if (connecting) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                } else {
                    Button(onClick = onStart, enabled = item.connectable) {
                        Text(stringResource(R.string.lab_start))
                    }
                }
            }
            if (item.serviceUuids.isNotEmpty()) {
                Text(
                    text = stringResource(
                        R.string.scan_services,
                        item.serviceUuids.joinToString(", ") { BleUuids.label(it) },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
            item.manufacturer?.let { manufacturer ->
                Text(
                    text = stringResource(R.string.scan_manufacturer, manufacturer),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}
