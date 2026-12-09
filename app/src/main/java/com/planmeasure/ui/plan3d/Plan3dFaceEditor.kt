package com.planmeasure.ui.plan3d

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.planmeasure.LabViewModel
import com.planmeasure.R
import com.planmeasure.plan3d.Plan3dDocument
import com.planmeasure.plan3d.Plan3dFace
import com.planmeasure.plan3d.Plan3dGeometry
import com.planmeasure.plan3d.Plan3dMeasurements
import com.planmeasure.plan3d.Plan3dOpening
import com.planmeasure.plan3d.Plan3dOpeningDimension
import com.planmeasure.plan3d.Plan3dOpeningDimensions
import com.planmeasure.plan3d.Plan3dOpeningKind
import com.planmeasure.plan3d.Plan3dViewModel
import com.planmeasure.plan3d.isSide
import com.planmeasure.ui.components.labelRes
import com.planmeasure.ui.plans.PlanDimensionCardOverlay
import com.planmeasure.ui.plans.PlanViewport
import com.planmeasure.ui.plans.PlanViewportSaver
import com.planmeasure.ui.plans.MISMATCH_MARK
import com.planmeasure.ui.plans.planAreaText
import com.planmeasure.units.Length

/** What one finger does on the face canvas (ADR 0035). */
internal enum class Plan3dFaceTool { SELECT, ADD }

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
    mirrored: Boolean,
    viewModel: Plan3dViewModel,
    labViewModel: LabViewModel,
    connected: Boolean,
    showHints: Boolean,
    modifier: Modifier = Modifier,
) {
    var selectedOpeningId by rememberSaveable(face.edgeId) { mutableStateOf<String?>(null) }
    var dialogOpen by rememberSaveable(face.edgeId) { mutableStateOf(false) }
    var tool by rememberSaveable(face.edgeId) { mutableStateOf(Plan3dFaceTool.SELECT) }
    var addKind by rememberSaveable(face.edgeId) { mutableStateOf(Plan3dOpeningKind.WINDOW) }
    // The dimension card edits exactly the label the user tapped; it is separate from the values
    // dialog, which stays for the kind, the comment and the whole rectangle (ADR 0036).
    var editingDimension by rememberSaveable(face.edgeId) {
        mutableStateOf<Plan3dOpeningDimension?>(null)
    }
    var dimensionDraft by rememberSaveable(face.edgeId) { mutableStateOf("") }
    var dimensionAnchor by remember(face.edgeId) { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var viewport by rememberSaveable(face.edgeId, stateSaver = PlanViewportSaver) {
        mutableStateOf(PlanViewport())
    }
    val focusManager = LocalFocusManager.current

    val openings = remember(document.openings, face.edgeId) {
        document.openings.filter { it.edgeId == face.edgeId }
    }
    val selected = openings.firstOrNull { it.id == selectedOpeningId }
    val selectedRect = remember(selected, face.lengthMm, face.heightMm) {
        selected?.let { Plan3dGeometry.rect(it, face.lengthMm, face.heightMm) }
    }
    val unitLabel = stringResource(document.unit.labelRes())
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
            editingDimension = null
        }
    }

    fun formatDimension(opening: Plan3dOpening, dimension: Plan3dOpeningDimension): String {
        val rect = Plan3dGeometry.rect(opening, face.lengthMm, face.heightMm)
        val millimeters = if (dimension.isSide) {
            Plan3dOpeningDimensions.measuredMm(rect, dimension)
        } else {
            Plan3dOpeningDimensions.displayedMm(rect, dimension)
        } ?: return ""
        return Length.format(millimeters.toString(), document.unit)
    }

    // Only the edited number changes: the opposite side of the rectangle stays where the user put
    // it, and a later measurement that no longer fits stays a label marked ≈ (ADR 0037).
    fun commitDimension() {
        val dimension = editingDimension ?: return
        val opening = openings.firstOrNull { it.id == selectedOpeningId }
        editingDimension = null
        if (opening == null) return
        viewModel.setOpeningDimension(opening.id, dimension, dimensionDraft)
    }

    fun openDimension(opening: Plan3dOpening, dimension: Plan3dOpeningDimension, anchor: Offset) {
        commitDimension()
        selectedOpeningId = opening.id
        tool = Plan3dFaceTool.SELECT
        dialogOpen = false
        editingDimension = dimension
        dimensionDraft = formatDimension(opening, dimension)
        dimensionAnchor = anchor
    }

    // While the card is open and the app is in the foreground, the next reading becomes that
    // number and closes the card, like a wall length on a plan (ADR 0008).
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(editingDimension, selectedOpeningId, lifecycleOwner) {
        if (editingDimension == null || selectedOpeningId == null) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            labViewModel.deviceFrames.collect { frame ->
                val id = selectedOpeningId ?: return@collect
                val dimension = editingDimension ?: return@collect
                if (viewModel.onOpeningRangefinderFrame(id, dimension, frame)) {
                    editingDimension = null
                }
            }
        }
    }

    fun armAdd(kind: Plan3dOpeningKind) {
        commitDimension()
        if (tool == Plan3dFaceTool.ADD && addKind == kind) {
            tool = Plan3dFaceTool.SELECT
        } else {
            tool = Plan3dFaceTool.ADD
            addKind = kind
            selectedOpeningId = null
            dialogOpen = false
        }
    }

    // The card closes before the face editor leaves, so a typed dimension is not lost by a back
    // press and the first press does not leave the wall (ADR 0008).
    BackHandler(enabled = editingDimension != null) { commitDimension() }

    Column(modifier = modifier.fillMaxSize()) {
        PlanFaceHeader(
            document = document,
            face = face,
            measurement = measurement,
            onResetView = { viewport = PlanViewport() },
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .onSizeChanged { canvasSize = it },
        ) {
            Plan3dFaceCanvas(
                document = document,
                face = face,
                mirrored = mirrored,
                tool = tool,
                addKind = addKind,
                selectedOpeningId = selectedOpeningId,
                viewport = viewport,
                onViewportChange = { viewport = it },
                onSelectOpening = { id ->
                    if (editingDimension != null) commitDimension()
                    when {
                        id == null -> {
                            selectedOpeningId = null
                            dialogOpen = false
                        }

                        id == selectedOpeningId -> dialogOpen = true

                        else -> {
                            selectedOpeningId = id
                            tool = Plan3dFaceTool.SELECT
                            dialogOpen = false
                        }
                    }
                },
                onUpdateOpening = { id, box ->
                    // A finger drag replaces whatever was typed: the geometry is the newer input.
                    editingDimension = null
                    viewModel.updateOpeningGeometry(id, box)
                },
                onCreateOpening = { kind, box ->
                    editingDimension = null
                    viewModel.addOpening(face.edgeId, kind, box)?.let { id ->
                        selectedOpeningId = id
                        tool = Plan3dFaceTool.SELECT
                        dialogOpen = false
                    }
                },
                onTapDimension = { id, dimension, anchor ->
                    val opening = document.openings.firstOrNull { it.id == id }
                    if (opening != null) openDimension(opening, dimension, anchor)
                },
                modifier = Modifier.fillMaxSize(),
            )
            val editing = editingDimension
            if (editing != null && selected != null) {
                val stored = Plan3dOpeningDimensions.stored(selected, editing)
                val deviation = selectedRect?.let { rect ->
                    Plan3dOpeningDimensions.deviationMm(rect, editing)
                        ?.let { "${Length.format(it.toString(), document.unit)} $unitLabel" }
                }
                // An unmeasured side opens empty, like an unmeasured wall on a plan; the drawn
                // side is only a grey placeholder, not a value that would become a measurement.
                val drawnMm = selectedRect
                    ?.takeIf { editing.isSide && stored == null }
                    ?.let { Plan3dOpeningDimensions.referenceMm(it, editing) }
                val placeholder = drawnMm?.let {
                    stringResource(
                        R.string.plan3d_dimension_drawn_hint,
                        Length.format(it.toString(), document.unit),
                    )
                }
                PlanDimensionCardOverlay(
                    anchor = dimensionAnchor,
                    canvasSize = canvasSize,
                    edgeId = "${selected.id}:${editing.name}",
                    value = dimensionDraft,
                    unit = document.unit,
                    hasSavedDimension = stored != null,
                    connected = connected,
                    deviation = deviation,
                    placeholder = placeholder,
                    onValueChange = { dimensionDraft = it },
                    onDone = {
                        commitDimension()
                        focusManager.clearFocus()
                    },
                    onDelete = {
                        if (editing.isSide) {
                            viewModel.removeOpeningDimension(selected.id, editing)
                            // The card stays open; clearing the draft keeps closing it from
                            // writing the removed measurement back.
                            dimensionDraft = ""
                        }
                    },
                    onClose = { commitDimension() },
                    titleRes = R.string.plan3d_dimension_title,
                    valueLabelRes = editing.labelRes(),
                    autoFocus = !connected && stored == null,
                )
            }
            if (showHints) {
                val hint = when {
                    tool == Plan3dFaceTool.ADD -> R.string.plan3d_add_mode_hint
                    openings.isEmpty() -> R.string.plan3d_add_opening_hint
                    selected == null -> R.string.plan3d_opening_hint
                    else -> R.string.plan3d_opening_gesture_hint
                }
                Text(
                    text = stringResource(hint),
                    style = if (openings.isEmpty() && tool == Plan3dFaceTool.SELECT) {
                        MaterialTheme.typography.bodyMedium
                    } else {
                        MaterialTheme.typography.bodySmall
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .align(
                            if (openings.isEmpty() && tool == Plan3dFaceTool.SELECT) {
                                Alignment.Center
                            } else {
                                Alignment.BottomCenter
                            },
                        )
                        .padding(8.dp)
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .background(
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                            shape = MaterialTheme.shapes.small,
                        ),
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
                selected?.let { opening ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(opening.kind.labelRes()),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Spacer(Modifier.weight(1f))
                        TextButton(
                            onClick = {
                                commitDimension()
                                dialogOpen = true
                            },
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_edit),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.size(6.dp))
                            Text(stringResource(R.string.plan3d_opening_values))
                        }
                    }
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Plan3dOpeningKind.entries.forEach { kind ->
                        FilterChip(
                            selected = tool == Plan3dFaceTool.ADD && addKind == kind,
                            onClick = { armAdd(kind) },
                            label = { Text(stringResource(kind.labelRes())) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(
                                        if (tool == Plan3dFaceTool.ADD && addKind == kind) {
                                            R.drawable.ic_check
                                        } else {
                                            R.drawable.ic_add
                                        },
                                    ),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                        )
                    }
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
                        color = if (measurement.invalidOpeningIds.isEmpty() &&
                            measurement.overlapOpeningIds.isEmpty()
                        ) {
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
                    if (measurement.overlapOpeningIds.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.plan3d_opening_overlap),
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
            onSave = { kind, offsetMm, sillMm, sideValuesMm, comment ->
                viewModel.updateOpening(
                    id = selected.id,
                    kind = kind,
                    offsetMm = offsetMm,
                    sillMm = sillMm,
                    sideValuesMm = sideValuesMm,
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

/** Name of the dimension as a value field label in [PlanDimensionCardOverlay]. */
internal fun Plan3dOpeningDimension.labelRes(): Int = when (this) {
    Plan3dOpeningDimension.TOP -> R.string.plan3d_opening_side_top
    Plan3dOpeningDimension.BOTTOM -> R.string.plan3d_opening_side_bottom
    Plan3dOpeningDimension.LEFT -> R.string.plan3d_opening_side_left
    Plan3dOpeningDimension.RIGHT -> R.string.plan3d_opening_side_right
    Plan3dOpeningDimension.OFFSET -> R.string.plan3d_opening_offset
    Plan3dOpeningDimension.SILL -> R.string.plan3d_opening_bottom
}
