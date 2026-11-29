package com.planmeasure.ui.plan3d

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.planmeasure.LabViewModel
import com.planmeasure.R
import com.planmeasure.plan3d.Plan3dDocument
import com.planmeasure.plan3d.Plan3dFace
import com.planmeasure.plan3d.Plan3dGeometry
import com.planmeasure.plan3d.Plan3dMeasurements
import com.planmeasure.plan3d.Plan3dOpeningKind
import com.planmeasure.plan3d.Plan3dViewModel
import com.planmeasure.ui.components.labelRes
import com.planmeasure.ui.plans.PlanViewport
import com.planmeasure.ui.plans.PlanViewportSaver
import com.planmeasure.ui.plans.MISMATCH_MARK
import com.planmeasure.ui.plans.planAreaText
import com.planmeasure.units.Length

/**
 * Flat editor of one wall: the fixed wall rectangle, its openings and their dimensions.
 *
 * The wall boundary is not editable here; it comes from the base plan and the model height. The
 * only objects on the face are rectangles, because a measured opening is a rectangle in practice,
 * and a free sketch would turn the object into a small CAD (ADR 0031).
 */
@Composable
internal fun Plan3dFaceEditor(
    document: Plan3dDocument,
    face: Plan3dFace,
    viewModel: Plan3dViewModel,
    labViewModel: LabViewModel,
    connected: Boolean,
    showHints: Boolean,
    modifier: Modifier = Modifier,
) {
    var selectedOpeningId by rememberSaveable(face.edgeId) { mutableStateOf<String?>(null) }
    var dialogOpen by rememberSaveable(face.edgeId) { mutableStateOf(false) }
    var viewport by rememberSaveable(face.edgeId, stateSaver = PlanViewportSaver) {
        mutableStateOf(PlanViewport())
    }

    val openings = remember(document.openings, face.edgeId) {
        document.openings.filter { it.edgeId == face.edgeId }
    }
    val selected = openings.firstOrNull { it.id == selectedOpeningId }
    val measurement = remember(document, face.edgeId) {
        Plan3dMeasurements.measureFace(document, face.edgeId)
    }

    // The wall frame is fixed; when the height or the base length changes, refit so the whole face
    // stays visible. Editing an opening does not touch the frame and must not reset the zoom.
    LaunchedEffect(face.lengthMm, face.heightMm) {
        viewport = PlanViewport()
    }

    // Undo or a deletion can remove the selected opening while the dialog is still composed.
    LaunchedEffect(openings, selectedOpeningId) {
        if (selectedOpeningId != null && openings.none { it.id == selectedOpeningId }) {
            selectedOpeningId = null
            dialogOpen = false
        }
    }

    fun add(kind: Plan3dOpeningKind) {
        val id = viewModel.addOpening(face.edgeId, kind) ?: return
        selectedOpeningId = id
        dialogOpen = true
    }

    Column(modifier = modifier.fillMaxSize()) {
        PlanFaceHeader(
            document = document,
            face = face,
            measurement = measurement,
            onResetView = { viewport = PlanViewport() },
        )
        Box(modifier = Modifier.weight(1f)) {
            Plan3dFaceCanvas(
                document = document,
                face = face,
                selectedOpeningId = selectedOpeningId,
                viewport = viewport,
                onViewportChange = { viewport = it },
                onSelectOpening = { id ->
                    selectedOpeningId = id
                    dialogOpen = id != null
                },
                modifier = Modifier.fillMaxSize(),
            )
            if (showHints && openings.isEmpty()) {
                Text(
                    text = stringResource(R.string.plan3d_add_opening_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 40.dp),
                )
            }
            if (showHints && openings.isNotEmpty() && selected == null) {
                Text(
                    text = stringResource(R.string.plan3d_opening_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(8.dp)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AssistChip(
                        onClick = { add(Plan3dOpeningKind.WINDOW) },
                        label = { Text(stringResource(R.string.plan3d_add_window)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_add),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                    AssistChip(
                        onClick = { add(Plan3dOpeningKind.DOOR) },
                        label = { Text(stringResource(R.string.plan3d_add_door)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_add),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                    AssistChip(
                        onClick = { add(Plan3dOpeningKind.OPENING) },
                        label = { Text(stringResource(R.string.plan3d_add_hole)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_add),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                }
                if (measurement != null) {
                    val mark = if (measurement.mismatched) MISMATCH_MARK else ""
                    Text(
                        text = stringResource(
                            R.string.plan3d_calculation_gross,
                            mark + planAreaText(
                                measurement.grossAreaSquareMillimeters,
                                document.unit,
                            ),
                        ) + "  ·  " +
                            stringResource(
                                R.string.plan3d_calculation_net,
                                mark + planAreaText(
                                    measurement.netAreaSquareMillimeters,
                                    document.unit,
                                ),
                            ),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (measurement.invalidOpeningIds.isEmpty()) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                    if (measurement.invalidOpeningIds.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.plan3d_opening_out_of_bounds),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }

    if (dialogOpen && selected != null) {
        Plan3dOpeningDialog(
            document = document,
            face = face,
            opening = selected,
            labViewModel = labViewModel,
            connected = connected,
            onSave = { kind, offset, bottom, width, height, comment ->
                viewModel.updateOpening(
                    id = selected.id,
                    kind = kind,
                    offsetText = offset,
                    bottomText = bottom,
                    widthText = width,
                    heightText = height,
                    comment = comment,
                )
            },
            onDelete = {
                viewModel.removeOpening(selected.id)
                selectedOpeningId = null
                dialogOpen = false
            },
            onDismiss = { dialogOpen = false },
        )
    }
}

@Composable
private fun PlanFaceHeader(
    document: Plan3dDocument,
    face: Plan3dFace,
    measurement: Plan3dMeasurements.FaceMeasurement?,
    onResetView: () -> Unit,
) {
    val index = Plan3dGeometry.faceIndex(document, face.edgeId)?.plus(1) ?: 1
    val unitLabel = stringResource(document.unit.labelRes())
    val length = "${Length.format(face.lengthMm.toString(), document.unit)} $unitLabel"
    val height = "${Length.format(face.heightMm.toString(), document.unit)} $unitLabel"

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.plan3d_face_title, index),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = stringResource(R.string.plan3d_face_size, length, height),
                    style = MaterialTheme.typography.bodySmall,
                )
                measurement?.let {
                    Text(
                        text = pluralStringResource(
                            R.plurals.plan3d_openings_count,
                            it.openingCount,
                            it.openingCount,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            IconButton(onClick = onResetView) {
                Icon(
                    painter = painterResource(R.drawable.ic_fit_screen),
                    contentDescription = stringResource(R.string.plan3d_reset_view),
                )
            }
        }
    }
}
