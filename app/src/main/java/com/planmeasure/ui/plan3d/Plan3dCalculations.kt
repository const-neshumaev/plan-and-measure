package com.planmeasure.ui.plan3d

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.planmeasure.R
import com.planmeasure.plan3d.Plan3dCalculation
import com.planmeasure.plan3d.Plan3dCalculationKind
import com.planmeasure.plan3d.Plan3dDocument
import com.planmeasure.plan3d.Plan3dGeometry
import com.planmeasure.plan3d.Plan3dMeasurements
import com.planmeasure.ui.components.ListNameDialog
import com.planmeasure.ui.components.labelRes
import com.planmeasure.ui.plans.MISMATCH_MARK
import com.planmeasure.ui.plans.planAreaText
import com.planmeasure.units.Length
import java.math.BigDecimal

/**
 * Live surface areas of a 3D plan and the calculations saved with it.
 *
 * The presets are not stored: they answer the question "how much is it now". A saved calculation
 * stores what to measure — all or selected walls, the floor or the ceiling — and its value follows
 * the geometry (ADR 0032).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Plan3dCalculationsSheet(
    document: Plan3dDocument,
    onDismiss: () -> Unit,
    onDelete: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onCommentChange: (String, String) -> Unit,
    onSave: (
        name: String,
        kind: Plan3dCalculationKind,
        edgeIds: Collection<String>,
        subtractOpenings: Boolean,
        comment: String,
    ) -> Boolean,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showNew by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Plan3dCalculation?>(null) }
    var deleting by remember { mutableStateOf<Plan3dCalculation?>(null) }
    var commentingId by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = stringResource(R.string.plan3d_calculations),
                style = MaterialTheme.typography.headlineSmall,
            )
            Spacer(Modifier.size(8.dp))
            LivePresets(document)
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text(
                text = stringResource(R.string.plan3d_calculation_empty),
                style = MaterialTheme.typography.titleMedium,
            )
            if (document.calculations.isEmpty()) {
                Text(
                    text = stringResource(R.string.plan3d_calculation_empty_text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 300.dp)) {
                    items(document.calculations, key = { it.id }) { calculation ->
                        CalculationRow(
                            document = document,
                            calculation = calculation,
                            onComment = { commentingId = calculation.id },
                            onRename = { renaming = calculation },
                            onDelete = { deleting = calculation },
                        )
                        HorizontalDivider()
                    }
                }
            }
            Spacer(Modifier.size(16.dp))
            Button(
                onClick = { showNew = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_calculate),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.plan3d_calculation_new))
            }
        }
    }

    if (showNew) {
        Plan3dCalculationDialog(
            document = document,
            onConfirm = { name, kind, edgeIds, subtractOpenings, comment ->
                val saved = onSave(name, kind, edgeIds, subtractOpenings, comment)
                if (saved) showNew = false
                saved
            },
            onDismiss = { showNew = false },
        )
    }

    renaming?.let { calculation ->
        ListNameDialog(
            title = stringResource(R.string.plan3d_calculation_rename_title),
            labelRes = R.string.plan3d_calculation_name,
            hintRes = R.string.plan3d_calculation_name_hint,
            initialName = calculation.name,
            confirmLabel = stringResource(R.string.action_save),
            onConfirm = { name ->
                renaming = null
                onRename(calculation.id, name)
            },
            onDismiss = { renaming = null },
        )
    }

    deleting?.let { calculation ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.plan3d_calculation_delete_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.plan3d_calculation_delete_text,
                        calculation.name,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleting = null
                        onDelete(calculation.id)
                    },
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    val commented = commentingId?.let { id ->
        document.calculations.firstOrNull { it.id == id }
    }
    if (commented != null) {
        CalculationCommentDialog(
            initial = commented.comment,
            onConfirm = { comment ->
                onCommentChange(commented.id, comment)
                commentingId = null
            },
            onDismiss = { commentingId = null },
        )
    }
}

@Composable
private fun LivePresets(document: Plan3dDocument) {
    val walls = remember(document) { Plan3dMeasurements.measureWalls(document) }
    val floor = remember(document) {
        Plan3dMeasurements.measureSurface(document, Plan3dCalculationKind.FLOOR)
    }
    val ceiling = remember(document) {
        Plan3dMeasurements.measureSurface(document, Plan3dCalculationKind.CEILING)
    }
    if (!document.isRaised && floor == null) {
        Text(
            text = stringResource(R.string.plan3d_calculation_needs_scale),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    if (walls != null) {
        PresetRow(
            title = stringResource(R.string.plan3d_calculation_walls),
            value = areaText(
                document,
                walls.netAreaSquareMillimeters,
                walls.mismatched,
            ),
            details = stringResource(
                R.string.plan3d_calculation_gross,
                areaText(document, walls.grossAreaSquareMillimeters, walls.mismatched),
            ) + "  ·  " +
                stringResource(
                    R.string.plan3d_calculation_openings,
                    areaText(document, walls.openingsAreaSquareMillimeters, walls.mismatched),
                ),
            error = when {
                walls.invalidOpeningCount > 0 -> stringResource(
                    R.string.plan3d_calculation_invalid_openings,
                )
                else -> null
            },
        )
    }
    floor?.let {
        PresetRow(
            title = stringResource(R.string.plan3d_calculation_floor),
            value = areaText(document, it.areaSquareMillimeters, it.mismatched),
            details = stringResource(
                R.string.plan3d_calculation_perimeter,
                lengthText(document, it.perimeterMillimeters),
            ),
            error = null,
        )
    }
    ceiling?.let {
        PresetRow(
            title = stringResource(R.string.plan3d_calculation_ceiling),
            value = areaText(document, it.areaSquareMillimeters, it.mismatched),
            details = null,
            error = null,
        )
    }
}

@Composable
private fun PresetRow(
    title: String,
    value: String,
    details: String?,
    error: String?,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            Text(text = value, style = MaterialTheme.typography.titleMedium)
        }
        details?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        error?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun CalculationRow(
    document: Plan3dDocument,
    calculation: Plan3dCalculation,
    onComment: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val result = remember(document, calculation) {
        Plan3dMeasurements.evaluate(document, calculation)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = calculation.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (result.valid) {
                    val mark = if (result.mismatched) MISMATCH_MARK else ""
                    mark + areaText(document, result.areaSquareMillimeters, false)
                } else {
                    stringResource(R.string.plan3d_calculation_invalid)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (result.valid) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.error
                },
            )
            if (result.valid && result.invalidOpeningCount > 0) {
                Text(
                    text = stringResource(R.string.plan3d_calculation_invalid_openings),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (calculation.comment.isNotBlank()) {
                Text(
                    text = calculation.comment,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(
                    painter = painterResource(R.drawable.ic_more_vert),
                    contentDescription = stringResource(R.string.action_more),
                )
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.plan3d_opening_comment)) },
                    onClick = {
                        menuOpen = false
                        onComment()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_rename)) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_edit),
                            contentDescription = null,
                        )
                    },
                    onClick = {
                        menuOpen = false
                        onRename()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_delete)) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_delete),
                            contentDescription = null,
                        )
                    },
                    onClick = {
                        menuOpen = false
                        onDelete()
                    },
                )
            }
        }
    }
}

/**
 * Kind, wall selection, name and comment of a new calculation.
 *
 * Everything that can be measured is offered: all walls by default, or any subset; the floor and
 * the ceiling use the base loop and take no wall list.
 */
@Composable
private fun Plan3dCalculationDialog(
    document: Plan3dDocument,
    onConfirm: (
        name: String,
        kind: Plan3dCalculationKind,
        edgeIds: Collection<String>,
        subtractOpenings: Boolean,
        comment: String,
    ) -> Boolean,
    onDismiss: () -> Unit,
) {
    val faces = remember(document) { Plan3dGeometry.faces(document) }
    var kind by remember { mutableStateOf(Plan3dCalculationKind.WALLS) }
    var selected by remember { mutableStateOf(faces.map { it.edgeId }.toSet()) }
    var subtractOpenings by remember { mutableStateOf(true) }
    val wallsName = stringResource(
        R.string.plan3d_calculation_default_walls,
        document.calculations.count { it.kind == Plan3dCalculationKind.WALLS } + 1,
    )
    val floorName = stringResource(R.string.plan3d_calculation_default_floor)
    val ceilingName = stringResource(R.string.plan3d_calculation_default_ceiling)
    var name by rememberSaveable(wallsName) { mutableStateOf(wallsName) }
    var comment by remember { mutableStateOf("") }
    var rejected by remember { mutableStateOf(false) }

    fun defaultName(option: Plan3dCalculationKind): String = when (option) {
        Plan3dCalculationKind.WALLS -> wallsName
        Plan3dCalculationKind.FLOOR -> floorName
        Plan3dCalculationKind.CEILING -> ceilingName
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.plan3d_calculation_new)) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 520.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Plan3dCalculationKind.entries.forEach { option ->
                        FilterChip(
                            selected = kind == option,
                            onClick = {
                                kind = option
                                name = defaultName(option)
                                rejected = false
                            },
                            label = { Text(stringResource(option.labelRes())) },
                        )
                    }
                }
                if (kind == Plan3dCalculationKind.WALLS) {
                    if (faces.isEmpty()) {
                        Text(
                            text = stringResource(R.string.plan3d_calculation_needs_scale),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        LazyColumn(modifier = Modifier.heightIn(max = 200.dp)) {
                            items(faces, key = { it.edgeId }) { face ->
                                val checked = face.edgeId in selected
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selected = if (checked) {
                                                selected - face.edgeId
                                            } else {
                                                selected + face.edgeId
                                            }
                                        }
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(checked = checked, onCheckedChange = null)
                                    val index = Plan3dGeometry.faceIndex(document, face.edgeId)
                                        ?.plus(1)
                                        ?: 1
                                    Text(
                                        text = stringResource(R.string.plan3d_face_title, index) +
                                            " · " + lengthText(document, face.lengthMm),
                                        modifier = Modifier.padding(start = 8.dp),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.plan3d_calculation_subtract_openings),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Switch(
                                checked = subtractOpenings,
                                onCheckedChange = { subtractOpenings = it },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(60) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.plan3d_calculation_name)) },
                    placeholder = {
                        Text(stringResource(R.string.plan3d_calculation_name_hint))
                    },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = comment,
                    onValueChange = { comment = it.take(500) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.plan3d_opening_comment)) },
                    minLines = 1,
                    maxLines = 3,
                )
                if (rejected) {
                    Text(
                        text = stringResource(R.string.plan3d_calculation_invalid),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val ok = onConfirm(
                        name.trim(),
                        kind,
                        if (kind == Plan3dCalculationKind.WALLS) selected else emptyList(),
                        subtractOpenings,
                        comment.trim(),
                    )
                    if (!ok) rejected = true
                },
                enabled = name.isNotBlank() &&
                    (kind != Plan3dCalculationKind.WALLS || selected.isNotEmpty()),
            ) {
                Text(stringResource(R.string.action_save))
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
private fun CalculationCommentDialog(
    initial: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var comment by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.plan3d_opening_comment)) },
        text = {
            OutlinedTextField(
                value = comment,
                onValueChange = { comment = it.take(500) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.plan3d_opening_comment)) },
                minLines = 3,
                maxLines = 6,
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(comment.trim()) }) {
                Text(stringResource(R.string.action_save))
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
private fun areaText(
    document: Plan3dDocument,
    squareMillimeters: Double,
    approximate: Boolean,
): String {
    if (!squareMillimeters.isFinite()) return ""
    val mark = if (approximate) MISMATCH_MARK else ""
    return mark + planAreaText(squareMillimeters, document.unit)
}

@Composable
private fun lengthText(document: Plan3dDocument, millimeters: Double): String {
    if (!millimeters.isFinite()) return ""
    val canonical = Length.canonical(BigDecimal.valueOf(millimeters)) ?: return ""
    val value = Length.format(canonical, document.unit)
    return "$value ${stringResource(document.unit.labelRes())}"
}

private fun Plan3dCalculationKind.labelRes(): Int = when (this) {
    Plan3dCalculationKind.WALLS -> R.string.plan3d_calculation_walls
    Plan3dCalculationKind.FLOOR -> R.string.plan3d_calculation_floor
    Plan3dCalculationKind.CEILING -> R.string.plan3d_calculation_ceiling
}
