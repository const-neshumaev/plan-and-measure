package com.planmeasure.ui.plan3d

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.planmeasure.LabViewModel
import com.planmeasure.R
import com.planmeasure.plan3d.Plan3dDocument
import com.planmeasure.plan3d.Plan3dGeometry
import com.planmeasure.plan3d.Plan3dMeasurements
import com.planmeasure.plan3d.Plan3dProjection
import com.planmeasure.plan3d.Plan3dViewport
import com.planmeasure.plan3d.Plan3dViewModel
import com.planmeasure.plans.PlanEditing
import com.planmeasure.plans.PlanPoint
import com.planmeasure.plans.PlanRectify
import com.planmeasure.plans.PlanScale
import com.planmeasure.plans.RectifyProblem
import com.planmeasure.plans.RectifyResult
import com.planmeasure.ui.components.ListNameDialog
import com.planmeasure.ui.components.UnitBar
import com.planmeasure.ui.components.labelRes
import com.planmeasure.ui.export.rememberPlan3dExporter
import com.planmeasure.ui.plans.PlanConnectBanner
import com.planmeasure.ui.plans.PlanDimensionCardOverlay
import com.planmeasure.ui.plans.MISMATCH_MARK
import com.planmeasure.ui.plans.PlanTool
import com.planmeasure.ui.plans.PlanViewport
import com.planmeasure.ui.plans.PlanViewportSaver
import com.planmeasure.ui.plans.SheetMargin
import com.planmeasure.ui.plans.dimensionCardAnchor
import com.planmeasure.ui.plans.planAreaText
import com.planmeasure.units.Length
import kotlinx.coroutines.launch

/** Mode of the 3D plan editor. */
internal enum class Plan3dTool { View, Base, Face }

/** Saved state of the 3D view: orbit and distance, never part of the document. */
private val Plan3dViewportSaver = listSaver<Plan3dViewport, Any>(
    save = { listOf(it.yawDeg, it.pitchDeg, it.distanceFactor) },
    restore = {
        Plan3dViewport(
            yawDeg = it[0] as Float,
            pitchDeg = it[1] as Float,
            distanceFactor = it[2] as Float,
        )
    },
)

/** Editor of one 3D plan: the 3D view, the base drawing and the face editor. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Plan3dEditorScreen(
    plan: Plan3dDocument,
    viewModel: Plan3dViewModel,
    labViewModel: LabViewModel,
    showHints: Boolean,
    showMagnifier: Boolean,
    onOpenConnect: () -> Unit,
    onDeletePlan: (String) -> Unit,
    onBack: () -> Unit,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val exportPlan = rememberPlan3dExporter { message ->
        scope.launch { snackbarHostState.showSnackbar(message) }
    }
    val gattState by labViewModel.gattState.collectAsState()
    val canUndo by viewModel.canUndo.collectAsState()
    val focusManager = LocalFocusManager.current

    var tool by rememberSaveable(plan.id) {
        mutableStateOf(if (plan.isRaised) Plan3dTool.View else Plan3dTool.Base)
    }
    var selectedEdgeId by rememberSaveable(plan.id) { mutableStateOf<String?>(null) }
    var viewport by rememberSaveable(plan.id, stateSaver = Plan3dViewportSaver) {
        mutableStateOf(Plan3dViewport())
    }
    var cutaway by rememberSaveable(plan.id) { mutableStateOf(false) }
    var showHeight by rememberSaveable { mutableStateOf(false) }
    var showRename by rememberSaveable { mutableStateOf(false) }
    var showDelete by rememberSaveable { mutableStateOf(false) }
    var showClearBase by rememberSaveable { mutableStateOf(false) }
    var showCalculations by rememberSaveable { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var rectifyProblem by remember { mutableStateOf<RectifyProblem?>(null) }
    var pendingRemoveEdge by remember { mutableStateOf<String?>(null) }
    var pendingSplit by remember { mutableStateOf<PendingBaseSplit?>(null) }

    // Base editor state.
    var baseTool by rememberSaveable(plan.id) { mutableStateOf(PlanTool.Draw) }
    var baseSelectedEdgeId by rememberSaveable(plan.id) { mutableStateOf<String?>(null) }
    var baseCardOpen by rememberSaveable(plan.id) { mutableStateOf(false) }
    var baseDraft by rememberSaveable(plan.id) { mutableStateOf("") }
    var baseShowGrid by rememberSaveable(plan.id) { mutableStateOf(true) }
    var baseViewport by rememberSaveable(plan.id, stateSaver = PlanViewportSaver) {
        mutableStateOf(PlanViewport())
    }
    var baseCanvasSize by remember { mutableStateOf(IntSize.Zero) }

    val face = selectedEdgeId?.let { Plan3dGeometry.face(plan, it) }
    val selectedBaseEdge = plan.base.edges.firstOrNull { it.id == baseSelectedEdgeId }

    LaunchedEffect(face, tool) {
        if (selectedEdgeId != null && face == null) {
            selectedEdgeId = null
            if (tool == Plan3dTool.Face) tool = Plan3dTool.View
        }
    }

    LaunchedEffect(selectedBaseEdge?.id, selectedBaseEdge?.dimension, plan.unit) {
        baseDraft = selectedBaseEdge?.dimension
            ?.let { Length.format(it.valueMm, plan.unit) }
            .orEmpty()
    }

    fun commitBaseDimension() {
        if (tool != Plan3dTool.Base || baseTool != PlanTool.Dimensions || !baseCardOpen) return
        val edgeId = baseSelectedEdgeId ?: return
        viewModel.setBaseEdgeDimension(edgeId, baseDraft)
    }

    fun closeBaseCard() {
        commitBaseDimension()
        baseCardOpen = false
    }

    fun changeUnit(unit: com.planmeasure.units.LengthUnit) {
        if (unit == plan.unit) return
        commitBaseDimension()
        viewModel.setUnit(unit)
    }

    val selectBaseEdge: (String?) -> Unit = { id ->
        when {
            id == null -> {
                commitBaseDimension()
                baseCardOpen = false
                baseSelectedEdgeId = null
            }

            id == baseSelectedEdgeId -> baseCardOpen = true
            else -> {
                commitBaseDimension()
                baseSelectedEdgeId = id
                baseCardOpen = true
            }
        }
    }

    val splitBaseEdge: (String, PlanPoint) -> Unit = { id, at ->
        val dimension = plan.base.edges.firstOrNull { it.id == id }?.dimension
        if (viewModel.openingsOnEdge(id) > 0) {
            // The ViewModel reports the refusal; the wall must not be split silently.
            viewModel.splitBaseEdge(id, at)
        } else if (dimension != null && PlanEditing.canSplitEdge(plan.base, id, at)) {
            pendingSplit = PendingBaseSplit(id, at, dimension.valueMm)
        } else {
            viewModel.splitBaseEdge(id, at)
        }
    }

    fun openHeight() {
        commitBaseDimension()
        baseCardOpen = false
        if ((plan.base.mmPerUnit ?: 0.0) <= 0.0) {
            tool = Plan3dTool.Base
            scope.launch {
                snackbarHostState.showSnackbar(context.getString(R.string.plan3d_error_no_scale))
            }
        } else {
            showHeight = true
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    val baseDimensionEdgeId = selectedBaseEdge?.id?.takeIf {
        tool == Plan3dTool.Base && baseTool == PlanTool.Dimensions && baseCardOpen
    }
    LaunchedEffect(baseDimensionEdgeId, lifecycleOwner) {
        val edgeId = baseDimensionEdgeId ?: return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            labViewModel.deviceFrames.collect { frame ->
                if (viewModel.onBaseRangefinderFrame(edgeId, frame)) {
                    focusManager.clearFocus()
                    baseCardOpen = false
                }
            }
        }
    }

    val density = LocalDensity.current
    val sheetPadding = with(density) { SheetMargin.toPx() }
    val cardAnchor = remember(plan.base, baseViewport, baseCanvasSize, selectedBaseEdge?.id) {
        selectedBaseEdge?.let { edge ->
            dimensionCardAnchor(baseCanvasSize, plan.base, edge.id, baseViewport, sheetPadding)
        }
    }
    val unitLabel = stringResource(plan.unit.labelRes())
    fun formatLength(millimeters: Double): String {
        val value = Length.format(
            Length.canonical(java.math.BigDecimal.valueOf(millimeters)),
            plan.unit,
        )
        return "$value $unitLabel"
    }
    val baseDeviation = selectedBaseEdge
        ?.takeIf { PlanScale.isMismatched(plan.base, it.id) }
        ?.let { edge ->
            PlanScale.deviationMillimeters(plan.base, edge.id)?.let { formatLength(it) }
        }

    // Menu items are computed only while the menu is open, so dragging does not pay for them.
    val rectifyResult = remember(plan.base, menuOpen) {
        if (menuOpen && tool == Plan3dTool.Base && baseTool == PlanTool.Edit) {
            PlanRectify.rectify(plan.base)
        } else {
            null
        }
    }
    val canRectify = rectifyResult is RectifyResult.Changed ||
        rectifyResult is RectifyResult.Failed
    val fitResult = remember(plan.base, menuOpen) {
        if (menuOpen && plan.base.edges.any { it.dimension != null }) {
            PlanScale.fitToDimensions(plan.base)
        } else {
            null
        }
    }
    val canFit = fitResult != null && fitResult !== plan.base

    BackHandler {
        when {
            tool == Plan3dTool.Face -> tool = Plan3dTool.View
            tool == Plan3dTool.Base && plan.isRaised -> {
                commitBaseDimension()
                baseCardOpen = false
                tool = Plan3dTool.View
            }

            else -> {
                commitBaseDimension()
                onBack()
            }
        }
    }
    BackHandler(
        enabled = tool == Plan3dTool.Base &&
            baseTool == PlanTool.Dimensions &&
            baseCardOpen &&
            selectedBaseEdge != null,
    ) {
        closeBaseCard()
    }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { snackbarHostState.showSnackbar(it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = plan.name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = {
                        when {
                            tool == Plan3dTool.Face -> tool = Plan3dTool.View
                            tool == Plan3dTool.Base && plan.isRaised -> {
                                commitBaseDimension()
                                baseCardOpen = false
                                tool = Plan3dTool.View
                            }

                            else -> {
                                commitBaseDimension()
                                onBack()
                            }
                        }
                    }) {
                        Icon(
                            painter = painterResource(
                                if (tool == Plan3dTool.View) {
                                    R.drawable.ic_arrow_back
                                } else {
                                    R.drawable.ic_close
                                },
                            ),
                            contentDescription = stringResource(
                                if (tool == Plan3dTool.View) {
                                    R.string.action_back
                                } else {
                                    R.string.action_close
                                },
                            ),
                        )
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::undo, enabled = canUndo) {
                        Icon(
                            painter = painterResource(R.drawable.ic_undo),
                            contentDescription = stringResource(R.string.action_undo),
                        )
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
                            if (tool == Plan3dTool.View) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.plan3d_reset_view)) },
                                    leadingIcon = {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_fit_screen),
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        menuOpen = false
                                        viewport = Plan3dViewport()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.plan3d_cutaway)) },
                                    trailingIcon = if (cutaway) {
                                        {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_check),
                                                contentDescription = null,
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    onClick = {
                                        menuOpen = false
                                        cutaway = !cutaway
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.plan3d_height)) },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_height),
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    menuOpen = false
                                    openHeight()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.plan3d_calculations)) },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_calculate),
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    menuOpen = false
                                    commitBaseDimension()
                                    baseCardOpen = false
                                    showCalculations = true
                                },
                            )
                            if (tool == Plan3dTool.Base) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.plan_grid)) },
                                    trailingIcon = if (baseShowGrid) {
                                        {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_check),
                                                contentDescription = null,
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    onClick = {
                                        menuOpen = false
                                        baseShowGrid = !baseShowGrid
                                    },
                                )
                            }
                            if (tool == Plan3dTool.Base && baseTool == PlanTool.Edit && canRectify) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.plan_rectify_sketch)) },
                                    leadingIcon = {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_align_axes),
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        menuOpen = false
                                        rectifyProblem = viewModel.rectifyBase()
                                    },
                                )
                            }
                            if (canFit) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.plan_fit_to_dimensions)) },
                                    leadingIcon = {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_fit_dimensions),
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        menuOpen = false
                                        commitBaseDimension()
                                        baseCardOpen = false
                                        viewModel.fitBaseToDimensions()
                                    },
                                )
                            }
                            if (
                                tool == Plan3dTool.Base &&
                                baseTool == PlanTool.Edit &&
                                selectedBaseEdge != null
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.plan_delete_edge)) },
                                    leadingIcon = {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_delete),
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        menuOpen = false
                                        pendingRemoveEdge = selectedBaseEdge.id
                                    },
                                )
                            }
                            if (tool == Plan3dTool.Base) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.plan3d_clear_base)) },
                                    leadingIcon = {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_delete),
                                            contentDescription = null,
                                        )
                                    },
                                    enabled = plan.base.hasDrawing,
                                    onClick = {
                                        menuOpen = false
                                        showClearBase = true
                                    },
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_export)) },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_export),
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    menuOpen = false
                                    commitBaseDimension()
                                    exportPlan(viewModel.openPlan.value ?: plan)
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
                                    showRename = true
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
                                    showDelete = true
                                },
                            )
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            PlanConnectBanner(
                connected = gattState.connected,
                onConnect = onOpenConnect,
                modifier = Modifier.padding(start = 16.dp, top = 8.dp, end = 16.dp),
            )
            UnitBar(
                unit = plan.unit,
                onUnitChange = { unit ->
                    commitBaseDimension()
                    viewModel.setUnit(unit)
                },
                modifier = Modifier.padding(start = 16.dp, top = 8.dp, end = 16.dp),
            )
            when (tool) {
                Plan3dTool.View -> Plan3dViewContent(
                    plan = plan,
                    viewport = viewport,
                    onViewportChange = { viewport = it },
                    cutaway = cutaway,
                    onCutawayChange = { cutaway = it },
                    selectedEdgeId = selectedEdgeId,
                    faceIndex = face?.let { Plan3dGeometry.faceIndex(plan, it.edgeId) },
                    onSelectFace = { selectedEdgeId = it },
                    onOpenFace = { tool = Plan3dTool.Face },
                    onOpenHeight = ::openHeight,
                    onEditBase = { tool = Plan3dTool.Base },
                    formatLength = ::formatLength,
                    modifier = Modifier.weight(1f),
                )

                Plan3dTool.Base -> Box(
                    modifier = Modifier
                        .weight(1f)
                        .onSizeChanged { baseCanvasSize = it },
                ) {
                    PlanCanvasForBase(
                        plan = plan,
                        tool = baseTool,
                        selectedEdgeId = selectedBaseEdge?.id,
                        showGrid = baseShowGrid,
                        viewport = baseViewport,
                        showMagnifier = showMagnifier,
                        onSegment = viewModel::addBaseSegment,
                        onMoveNode = viewModel::moveBaseNode,
                        onMoveEdge = viewModel::moveBaseEdge,
                        onSelectEdge = selectBaseEdge,
                        onSplitEdge = splitBaseEdge,
                        onViewportChange = { baseViewport = it },
                    )
                    if (
                        baseTool == PlanTool.Dimensions &&
                        baseCardOpen &&
                        selectedBaseEdge != null &&
                        cardAnchor != null
                    ) {
                        PlanDimensionCardOverlay(
                            anchor = cardAnchor,
                            canvasSize = baseCanvasSize,
                            edgeId = selectedBaseEdge.id,
                            value = baseDraft,
                            unit = plan.unit,
                            hasSavedDimension = selectedBaseEdge.dimension != null,
                            connected = gattState.connected,
                            deviation = baseDeviation,
                            onValueChange = { baseDraft = it },
                            onDone = {
                                commitBaseDimension()
                                focusManager.clearFocus()
                            },
                            onDelete = {
                                viewModel.removeBaseEdgeDimension(selectedBaseEdge.id)
                            },
                            onClose = ::closeBaseCard,
                        )
                    }
                    if (showHints && !plan.base.hasDrawing) {
                        Text(
                            text = stringResource(R.string.plan3d_base_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(horizontal = 40.dp),
                        )
                    }
                    if (
                        showHints &&
                        plan.base.hasDrawing &&
                        (plan.base.mmPerUnit ?: 0.0) <= 0.0
                    ) {
                        Text(
                            text = stringResource(R.string.plan3d_scale_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(8.dp)
                                .background(
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                                    shape = MaterialTheme.shapes.small,
                                )
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }

                Plan3dTool.Face -> {
                    val current = face
                    if (current == null) {
                        LaunchedEffect(Unit) { tool = Plan3dTool.View }
                    } else {
                        // The flat face is mirrored to the side the wall was seen from, so the
                        // user's left in 3D stays the same left in the editor (ADR 0034).
                        val mirrored = remember(plan.id, current.edgeId) {
                            Plan3dProjection.isFaceSeenFromOutside(
                                document = plan,
                                edgeId = current.edgeId,
                                viewport = viewport,
                            ) == false
                        }
                        Plan3dFaceEditor(
                            document = plan,
                            face = current,
                            mirrored = mirrored,
                            viewModel = viewModel,
                            labViewModel = labViewModel,
                            connected = gattState.connected,
                            showHints = showHints,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            if (tool == Plan3dTool.Base) {
                BaseToolRow(
                    tool = baseTool,
                    onToolChange = {
                        commitBaseDimension()
                        baseCardOpen = false
                        baseTool = it
                        baseSelectedEdgeId = null
                    },
                )
            }
            ModeRow(
                tool = tool,
                faceAvailable = face != null,
                onToolChange = {
                    commitBaseDimension()
                    baseCardOpen = false
                    tool = it
                },
            )
        }
    }

    if (showHeight) {
        Plan3dHeightDialog(
            document = plan,
            labViewModel = labViewModel,
            connected = gattState.connected,
            onConfirm = { value ->
                viewModel.setHeight(value)
                showHeight = false
                if (plan.base.mmPerUnit != null) tool = Plan3dTool.View
            },
            onClear = if (plan.heightMm != null) {
                {
                    viewModel.clearHeight()
                    showHeight = false
                }
            } else {
                null
            },
            onDismiss = { showHeight = false },
        )
    }

    if (showRename) {
        ListNameDialog(
            title = stringResource(R.string.plan3d_rename_title),
            labelRes = R.string.plan3d_name,
            hintRes = R.string.plan3d_name_hint,
            initialName = plan.name,
            confirmLabel = stringResource(R.string.action_save),
            onConfirm = { name ->
                showRename = false
                viewModel.renameOpenPlan(name)
            },
            onDismiss = { showRename = false },
        )
    }

    if (showDelete) {
        AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text(stringResource(R.string.plan3d_delete_title)) },
            text = { Text(stringResource(R.string.plan3d_delete_text, plan.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDelete = false
                        onDeletePlan(plan.id)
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

    if (showClearBase) {
        AlertDialog(
            onDismissRequest = { showClearBase = false },
            title = { Text(stringResource(R.string.plan3d_clear_base_title)) },
            text = { Text(stringResource(R.string.plan3d_clear_base_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearBase = false
                        viewModel.clearBase()
                        baseSelectedEdgeId = null
                        selectedEdgeId = null
                        tool = Plan3dTool.Base
                    },
                ) {
                    Text(stringResource(R.string.plan3d_clear_base))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearBase = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    pendingRemoveEdge?.let { edgeId ->
        val count = plan.openings.count { it.edgeId == edgeId }
        AlertDialog(
            onDismissRequest = { pendingRemoveEdge = null },
            title = { Text(stringResource(R.string.plan3d_delete_wall_title)) },
            text = {
                Text(
                    if (count > 0) {
                        pluralStringResource(
                            R.plurals.plan3d_wall_openings_loss,
                            count,
                            count,
                        )
                    } else {
                        stringResource(R.string.plan3d_delete_wall_text)
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRemoveEdge = null
                        viewModel.removeBaseEdge(edgeId)
                        baseSelectedEdgeId = null
                        baseCardOpen = false
                        selectedEdgeId = null
                    },
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoveEdge = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    pendingSplit?.let { split ->
        val dimension = "${Length.format(split.dimensionMm, plan.unit)} $unitLabel"
        AlertDialog(
            onDismissRequest = { pendingSplit = null },
            title = { Text(stringResource(R.string.plan_split_title)) },
            text = { Text(stringResource(R.string.plan_split_text, dimension)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingSplit = null
                        viewModel.splitBaseEdge(split.edgeId, split.at)
                    },
                ) {
                    Text(stringResource(R.string.plan_split_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingSplit = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    rectifyProblem?.let { problem ->
        AlertDialog(
            onDismissRequest = { rectifyProblem = null },
            title = { Text(stringResource(R.string.plan_rectify_failed_title)) },
            text = {
                Text(
                    stringResource(
                        when (problem) {
                            RectifyProblem.COLLAPSED_WALL -> R.string.plan_rectify_failed_collapsed
                            RectifyProblem.OVERLAPPING_WALLS -> R.string.plan_rectify_failed_overlap
                        },
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = { rectifyProblem = null }) {
                    Text(stringResource(R.string.action_close))
                }
            },
        )
    }

    if (showCalculations) {
        Plan3dCalculationsSheet(
            document = plan,
            onDismiss = { showCalculations = false },
            onDelete = viewModel::deleteCalculation,
            onRename = viewModel::renameCalculation,
            onCommentChange = viewModel::setCalculationComment,
            onSave = viewModel::saveCalculation,
        )
    }
}

@Composable
private fun Plan3dViewContent(
    plan: Plan3dDocument,
    viewport: Plan3dViewport,
    onViewportChange: (Plan3dViewport) -> Unit,
    cutaway: Boolean,
    onCutawayChange: (Boolean) -> Unit,
    selectedEdgeId: String?,
    faceIndex: Int?,
    onSelectFace: (String?) -> Unit,
    onOpenFace: () -> Unit,
    onOpenHeight: () -> Unit,
    onEditBase: () -> Unit,
    formatLength: (Double) -> String,
    modifier: Modifier = Modifier,
) {
    if (!plan.isRaised) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(
                    if (!plan.base.hasDrawing) {
                        R.string.plan3d_base_hint
                    } else {
                        R.string.plan3d_error_no_scale
                    },
                ),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Button(
                onClick = if (plan.base.hasDrawing && plan.base.mmPerUnit != null) {
                    onOpenHeight
                } else {
                    onEditBase
                },
                modifier = Modifier.padding(top = 16.dp),
            ) {
                Text(
                    stringResource(
                        if (plan.base.hasDrawing && plan.base.mmPerUnit != null) {
                            R.string.plan3d_raise
                        } else {
                            R.string.plan3d_tool_base
                        },
                    ),
                )
            }
        }
        return
    }

    Column(modifier = modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            shape = MaterialTheme.shapes.medium,
        ) {
            Row(
                modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(
                        R.string.plan3d_height_details,
                        formatLength(plan.heightMm?.toDoubleOrNull() ?: 0.0),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                FilterChip(
                    selected = cutaway,
                    onClick = { onCutawayChange(!cutaway) },
                    label = { Text(stringResource(R.string.plan3d_cutaway)) },
                )
                IconButton(onClick = onOpenHeight) {
                    Icon(
                        painter = painterResource(R.drawable.ic_edit),
                        contentDescription = stringResource(R.string.plan3d_height),
                    )
                }
            }
        }
        Box(modifier = Modifier.weight(1f)) {
            Plan3dCanvas(
                document = plan,
                selectedEdgeId = selectedEdgeId,
                viewport = viewport,
                cutaway = cutaway,
                onViewportChange = onViewportChange,
                onSelectFace = onSelectFace,
                modifier = Modifier.fillMaxSize(),
            )
            if (selectedEdgeId == null && faceIndex == null) {
                Text(
                    text = stringResource(R.string.plan3d_select_face_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(8.dp)
                        .background(
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                            shape = MaterialTheme.shapes.small,
                        )
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
        val face = selectedEdgeId?.let { Plan3dGeometry.face(plan, it) }
        if (face != null) {
            val measurement = remember(plan, face.edgeId) {
                Plan3dMeasurements.measureFace(plan, face.edgeId)
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(
                                R.string.plan3d_face_title,
                                (faceIndex ?: 0) + 1,
                            ),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(
                                R.string.plan3d_face_size,
                                formatLength(face.lengthMm),
                                formatLength(face.heightMm),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        measurement?.let {
                            val mark = if (it.mismatched) MISMATCH_MARK else ""
                            Text(
                                text = stringResource(
                                    R.string.plan3d_face_area,
                                    mark + planAreaText(it.netAreaSquareMillimeters, plan.unit),
                                ) + "  ·  " + pluralStringResource(
                                    R.plurals.plan3d_openings_count,
                                    it.openingCount,
                                    it.openingCount,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    Button(onClick = onOpenFace) {
                        Text(stringResource(R.string.plan3d_open_face))
                    }
                }
            }
        }
    }
}

@Composable
private fun PlanCanvasForBase(
    plan: Plan3dDocument,
    tool: PlanTool,
    selectedEdgeId: String?,
    showGrid: Boolean,
    viewport: PlanViewport,
    showMagnifier: Boolean,
    onSegment: (PlanPoint, PlanPoint, Double) -> Unit,
    onMoveNode: (String, PlanPoint, Double) -> Unit,
    onMoveEdge: (String, PlanPoint, PlanPoint) -> Unit,
    onSelectEdge: (String?) -> Unit,
    onSplitEdge: (String, PlanPoint) -> Unit,
    onViewportChange: (PlanViewport) -> Unit,
) {
    com.planmeasure.ui.plans.PlanCanvas(
        plan = plan.base,
        tool = tool,
        onSegment = onSegment,
        onMoveNode = onMoveNode,
        onMoveEdge = onMoveEdge,
        onSelectEdge = onSelectEdge,
        onSplitEdge = onSplitEdge,
        selectedEdgeId = selectedEdgeId,
        showGrid = showGrid,
        viewport = viewport,
        onViewportChange = onViewportChange,
        showMagnifier = showMagnifier,
        modifier = Modifier.fillMaxSize(),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BaseToolRow(
    tool: PlanTool,
    onToolChange: (PlanTool) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SingleChoiceSegmentedButtonRow {
            PlanTool.entries.forEachIndexed { index, value ->
                SegmentedButton(
                    selected = tool == value,
                    onClick = { onToolChange(value) },
                    shape = SegmentedButtonDefaults.itemShape(
                        index = index,
                        count = PlanTool.entries.size,
                    ),
                ) {
                    Text(
                        text = stringResource(
                            when (value) {
                                PlanTool.Draw -> R.string.plan_tool_draw
                                PlanTool.Edit -> R.string.plan_tool_edit
                                PlanTool.Dimensions -> R.string.plan_tool_dimension
                            },
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModeRow(
    tool: Plan3dTool,
    faceAvailable: Boolean,
    onToolChange: (Plan3dTool) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SingleChoiceSegmentedButtonRow {
            Plan3dTool.entries.forEachIndexed { index, value ->
                SegmentedButton(
                    selected = tool == value,
                    onClick = { onToolChange(value) },
                    enabled = value != Plan3dTool.Face || faceAvailable,
                    shape = SegmentedButtonDefaults.itemShape(
                        index = index,
                        count = Plan3dTool.entries.size,
                    ),
                ) {
                    Text(
                        text = stringResource(
                            when (value) {
                                Plan3dTool.View -> R.string.plan3d_tool_view
                                Plan3dTool.Base -> R.string.plan3d_tool_base
                                Plan3dTool.Face -> R.string.plan3d_tool_face
                            },
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private data class PendingBaseSplit(
    val edgeId: String,
    val at: PlanPoint,
    val dimensionMm: String,
)
