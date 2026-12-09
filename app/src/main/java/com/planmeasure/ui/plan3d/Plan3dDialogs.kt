package com.planmeasure.ui.plan3d

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.planmeasure.LabViewModel
import com.planmeasure.R
import com.planmeasure.plan3d.Plan3dDocument
import com.planmeasure.plan3d.Plan3dFace
import com.planmeasure.plan3d.Plan3dGeometry
import com.planmeasure.plan3d.Plan3dOpening
import com.planmeasure.plan3d.Plan3dOpeningDimension
import com.planmeasure.plan3d.Plan3dOpeningDimensions
import com.planmeasure.plan3d.Plan3dOpeningKind
import com.planmeasure.plan3d.Plan3dOpeningProblem
import com.planmeasure.ui.components.LengthInputField
import com.planmeasure.units.Length
import com.planmeasure.units.LengthInput
import com.planmeasure.units.toCanonicalMillimeters

/**
 * Height of the whole model.
 *
 * While the dialog is open and the app is in the foreground, a rangefinder reading becomes the
 * height; a manual value is the fallback when no device is connected (ADR 0008).
 */
@Composable
internal fun Plan3dHeightDialog(
    document: Plan3dDocument,
    labViewModel: LabViewModel,
    connected: Boolean,
    onConfirm: (String) -> Unit,
    onClear: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var value by rememberSaveable(document.id, document.heightMm) {
        mutableStateOf(
            document.heightMm?.let { Length.format(it, document.unit) }.orEmpty(),
        )
    }
    var received by remember(document.id, document.heightMm) {
        mutableStateOf<String?>(null)
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            labViewModel.deviceFrames.collect { frame ->
                frame.toCanonicalMillimeters()?.let {
                    val formatted = Length.format(it, document.unit)
                    value = formatted
                    received = formatted
                }
            }
        }
    }
    val valid = LengthInput.normalize(value, document.unit) != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.plan3d_height_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                LengthInputField(
                    value = value,
                    unit = document.unit,
                    onValueChange = { value = it },
                    label = stringResource(R.string.plan3d_height),
                    placeholder = stringResource(R.string.plan3d_height_hint),
                    imeAction = androidx.compose.ui.text.input.ImeAction.Done,
                    onDone = {
                        if (valid) onConfirm(value)
                    },
                )
                Text(
                    text = stringResource(
                        if (connected) {
                            R.string.plan3d_height_device_hint
                        } else {
                            R.string.plan3d_height_manual_hint
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                received?.let { reading ->
                    Text(
                        text = stringResource(R.string.plan3d_reading_received, reading),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(value) },
                enabled = valid,
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            Column {
                if (onClear != null) {
                    TextButton(onClick = onClear) {
                        Text(stringResource(R.string.plan3d_clear_height))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        },
    )
}

/**
 * Values of one opening: the four measured sides, the two bindings and the type.
 *
 * The sides are independent measurements: a real window may be wider at the top than at the
 * bottom, and the rectangle follows the oldest measurement of each orientation while the other one
 * stays a label marked `≈` (ADR 0037). The rangefinder fills the field selected in
 * [Plan3dOpeningDimension]. The dialog returns canonical millimeters, so it never depends on how
 * the same number is written in the unit of the plan.
 */
@Composable
internal fun Plan3dOpeningDialog(
    document: Plan3dDocument,
    face: Plan3dFace,
    opening: Plan3dOpening,
    labViewModel: LabViewModel,
    connected: Boolean,
    onSave: (
        kind: Plan3dOpeningKind,
        offsetMm: String,
        sillMm: String,
        sideValuesMm: Map<Plan3dOpeningDimension, String?>,
        comment: String,
    ) -> Boolean,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val unit = document.unit
    val rect = remember(opening, face.lengthMm, face.heightMm) {
        Plan3dGeometry.rect(opening, face.lengthMm, face.heightMm)
    }

    // A measured side starts from its stored value; an unmeasured one starts empty, so opening and
    // saving the dialog never turns the drawn rectangle into measurements. The drawn size is only
    // a placeholder hint (ADR 0049).
    fun storedText(dimension: Plan3dOpeningDimension): String =
        Plan3dOpeningDimensions.measuredMm(rect, dimension)
            ?.let { Length.format(it.toString(), unit) }
            .orEmpty()

    fun drawnText(dimension: Plan3dOpeningDimension): String =
        Plan3dOpeningDimensions.referenceMm(rect, dimension)
            ?.let { Length.format(it.toString(), unit) }
            .orEmpty()

    var offset by rememberSaveable(opening.id) {
        mutableStateOf(Length.format(opening.offsetMm, unit))
    }
    var sill by rememberSaveable(opening.id) {
        mutableStateOf(Length.format(opening.bottomMm, unit))
    }
    var top by rememberSaveable(opening.id) {
        mutableStateOf(storedText(Plan3dOpeningDimension.TOP))
    }
    var bottomSide by rememberSaveable(opening.id) {
        mutableStateOf(storedText(Plan3dOpeningDimension.BOTTOM))
    }
    var left by rememberSaveable(opening.id) {
        mutableStateOf(storedText(Plan3dOpeningDimension.LEFT))
    }
    var right by rememberSaveable(opening.id) {
        mutableStateOf(storedText(Plan3dOpeningDimension.RIGHT))
    }
    var kind by rememberSaveable(opening.id) { mutableStateOf(opening.kind) }
    var comment by rememberSaveable(opening.id) { mutableStateOf(opening.comment) }
    // The field selected for input is the target of the next rangefinder reading; there is no
    // separate "choose a field" command.
    var activeField by remember(opening.id) {
        mutableStateOf<Plan3dOpeningDimension?>(null)
    }
    var showDelete by remember { mutableStateOf(false) }
    var rejected by remember { mutableStateOf(false) }
    var received by remember { mutableStateOf<String?>(null) }
    val now = remember(opening.id) { System.currentTimeMillis() }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(activeField, lifecycleOwner) {
        val field = activeField ?: return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            labViewModel.deviceFrames.collect { frame ->
                val text = frame.toCanonicalMillimeters()
                    ?.let { Length.format(it, unit) }
                    ?: return@collect
                received = text
                when (field) {
                    Plan3dOpeningDimension.OFFSET -> offset = text
                    Plan3dOpeningDimension.SILL -> sill = text
                    Plan3dOpeningDimension.TOP -> top = text
                    Plan3dOpeningDimension.BOTTOM -> bottomSide = text
                    Plan3dOpeningDimension.LEFT -> left = text
                    Plan3dOpeningDimension.RIGHT -> right = text
                }
            }
        }
    }

    val offsetMm = LengthInput.normalizeNonNegative(offset, unit)
    val sillMm = LengthInput.normalizeNonNegative(sill, unit)
    val sideTexts = mapOf(
        Plan3dOpeningDimension.TOP to top,
        Plan3dOpeningDimension.BOTTOM to bottomSide,
        Plan3dOpeningDimension.LEFT to left,
        Plan3dOpeningDimension.RIGHT to right,
    )
    // Empty means "not measured" and is a valid state; a non-empty value must be a usable length.
    val sideValues: Map<Plan3dOpeningDimension, String?> = sideTexts.mapValues { (_, text) ->
        if (text.isBlank()) null else LengthInput.normalize(text, unit)
    }
    val sidesValid = sideTexts.all { (dimension, text) ->
        text.isBlank() || sideValues[dimension] != null
    }
    val validInputs = offsetMm != null && sillMm != null && sidesValid
    val problem = if (validInputs) {
        val preview = Plan3dOpeningDimensions.withChanges(
            opening = opening,
            rect = rect,
            valuesMm = sideValues,
            updatedAt = now,
        ).copy(
            offsetMm = offsetMm ?: opening.offsetMm,
            bottomMm = sillMm ?: opening.bottomMm,
        )
        Plan3dGeometry.rect(preview, face.lengthMm, face.heightMm).problem
    } else {
        null
    }

    val topHint = stringResource(R.string.plan3d_dimension_drawn_hint, drawnText(Plan3dOpeningDimension.TOP))
    val bottomHint =
        stringResource(R.string.plan3d_dimension_drawn_hint, drawnText(Plan3dOpeningDimension.BOTTOM))
    val leftHint = stringResource(R.string.plan3d_dimension_drawn_hint, drawnText(Plan3dOpeningDimension.LEFT))
    val rightHint =
        stringResource(R.string.plan3d_dimension_drawn_hint, drawnText(Plan3dOpeningDimension.RIGHT))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.plan3d_opening_title)) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.plan3d_opening_kind),
                    style = MaterialTheme.typography.titleSmall,
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Plan3dOpeningKind.entries.forEach { option ->
                        FilterChip(
                            selected = kind == option,
                            onClick = { kind = option },
                            label = { Text(stringResource(option.labelRes())) },
                        )
                    }
                }
                LengthInputField(
                    value = offset,
                    unit = unit,
                    onValueChange = { offset = it },
                    label = stringResource(R.string.plan3d_opening_offset),
                    placeholder = stringResource(R.string.plan3d_height_hint),
                    modifier = Modifier.onFocusChanged { focus ->
                        if (focus.isFocused) activeField = Plan3dOpeningDimension.OFFSET
                    },
                )
                LengthInputField(
                    value = sill,
                    unit = unit,
                    onValueChange = { sill = it },
                    label = stringResource(R.string.plan3d_opening_bottom),
                    placeholder = stringResource(R.string.plan3d_height_hint),
                    modifier = Modifier.onFocusChanged { focus ->
                        if (focus.isFocused) activeField = Plan3dOpeningDimension.SILL
                    },
                )
                Text(
                    text = stringResource(R.string.plan3d_opening_sides_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LengthInputField(
                    value = top,
                    unit = unit,
                    onValueChange = { top = it },
                    label = stringResource(R.string.plan3d_opening_side_top),
                    placeholder = topHint,
                    modifier = Modifier.onFocusChanged { focus ->
                        if (focus.isFocused) activeField = Plan3dOpeningDimension.TOP
                    },
                )
                LengthInputField(
                    value = bottomSide,
                    unit = unit,
                    onValueChange = { bottomSide = it },
                    label = stringResource(R.string.plan3d_opening_side_bottom),
                    placeholder = bottomHint,
                    modifier = Modifier.onFocusChanged { focus ->
                        if (focus.isFocused) activeField = Plan3dOpeningDimension.BOTTOM
                    },
                )
                LengthInputField(
                    value = left,
                    unit = unit,
                    onValueChange = { left = it },
                    label = stringResource(R.string.plan3d_opening_side_left),
                    placeholder = leftHint,
                    modifier = Modifier.onFocusChanged { focus ->
                        if (focus.isFocused) activeField = Plan3dOpeningDimension.LEFT
                    },
                )
                LengthInputField(
                    value = right,
                    unit = unit,
                    onValueChange = { right = it },
                    label = stringResource(R.string.plan3d_opening_side_right),
                    placeholder = rightHint,
                    modifier = Modifier.onFocusChanged { focus ->
                        if (focus.isFocused) activeField = Plan3dOpeningDimension.RIGHT
                    },
                )
                if (connected) {
                    Text(
                        text = stringResource(R.string.plan3d_opening_focus_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                received?.let { reading ->
                    Text(
                        text = stringResource(R.string.plan3d_reading_received, reading),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                OutlinedTextField(
                    value = comment,
                    onValueChange = { comment = it.take(500) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focus ->
                            if (focus.isFocused) activeField = null
                        },
                    label = { Text(stringResource(R.string.plan3d_opening_comment)) },
                    placeholder = { Text(stringResource(R.string.plan3d_opening_comment_hint)) },
                    minLines = 1,
                    maxLines = 3,
                )
                if (rejected || !validInputs || problem != null) {
                    Text(
                        text = stringResource(
                            when (problem) {
                                Plan3dOpeningProblem.OUT_OF_BOUNDS ->
                                    R.string.plan3d_opening_out_of_bounds

                                Plan3dOpeningProblem.INVALID_VALUE ->
                                    R.string.plan3d_opening_invalid

                                null -> R.string.plan3d_opening_invalid
                            },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (!validInputs) {
                        rejected = true
                        return@TextButton
                    }
                    val saved = onSave(
                        kind,
                        offsetMm,
                        sillMm,
                        sideValues,
                        comment,
                    )
                    if (saved) {
                        onDismiss()
                    } else {
                        rejected = true
                    }
                },
                enabled = validInputs && problem == null,
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            Column {
                TextButton(
                    onClick = { showDelete = true },
                ) {
                    Text(stringResource(R.string.plan3d_opening_delete))
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        },
    )

    if (showDelete) {
        AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text(stringResource(R.string.plan3d_opening_delete_title)) },
            text = { Text(stringResource(R.string.plan3d_opening_delete_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDelete = false
                        onDelete()
                        onDismiss()
                    },
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDelete = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

internal fun Plan3dOpeningKind.labelRes(): Int = when (this) {
    Plan3dOpeningKind.WINDOW -> R.string.plan3d_add_window
    Plan3dOpeningKind.DOOR -> R.string.plan3d_add_door
    Plan3dOpeningKind.OPENING -> R.string.plan3d_add_hole
}
