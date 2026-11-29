package com.planmeasure.ui.plan3d

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.planmeasure.R
import com.planmeasure.plan3d.Plan3dDocument
import com.planmeasure.plan3d.Plan3dViewModel
import com.planmeasure.plans.PlanDocument
import com.planmeasure.ui.components.EmptyState
import com.planmeasure.ui.components.ListNameDialog
import com.planmeasure.ui.components.defaultNameTimestamp
import com.planmeasure.ui.components.formatUpdatedAt
import com.planmeasure.ui.components.labelRes
import com.planmeasure.ui.export.rememberPlan3dExporter
import com.planmeasure.ui.plans.PlanThumbnail
import com.planmeasure.units.Length
import java.util.Locale
import kotlinx.coroutines.launch

/** Saved 3D plans with previews; the entry point of the 3D plan section. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Plan3dListsScreen(
    viewModel: Plan3dViewModel,
    sourcePlans: List<PlanDocument>,
    projectObjectIds: Set<String>,
    onDeletePlan: (String) -> Unit,
    onBack: () -> Unit,
) {
    val plans by viewModel.plans.collectAsState()
    val loading by viewModel.loading.collectAsState()
    val visiblePlans = plans.filter { it.id !in projectObjectIds }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val exportPlan = rememberPlan3dExporter { message ->
        scope.launch { snackbarHostState.showSnackbar(message) }
    }
    val locale = LocalConfiguration.current.locales[0]
    val defaultTimestamp = remember(locale) { defaultNameTimestamp(locale) }
    val defaultName = stringResource(R.string.plan3d_default_name, defaultTimestamp)

    var showCreate by rememberSaveable { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Plan3dDocument?>(null) }
    var deleting by remember { mutableStateOf<Plan3dDocument?>(null) }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { snackbarHostState.showSnackbar(it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.section_plan3d)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showCreate = true },
                icon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_add),
                        contentDescription = null,
                    )
                },
                text = { Text(stringResource(R.string.plan3d_new)) },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        when {
            loading -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }

            visiblePlans.isEmpty() -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                EmptyState(
                    title = stringResource(R.string.plan3d_lists_empty_title),
                    text = stringResource(R.string.plan3d_lists_empty_text),
                    actionLabel = stringResource(R.string.plan3d_new),
                    onAction = { showCreate = true },
                )
            }

            else -> LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(
                    start = 20.dp,
                    top = 16.dp,
                    end = 20.dp,
                    bottom = 96.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(visiblePlans, key = { it.id }) { plan ->
                    Plan3dRow(
                        plan = plan,
                        locale = locale,
                        onOpen = { viewModel.open(plan.id) },
                        onExport = { exportPlan(plan) },
                        onRename = { renaming = plan },
                        onDelete = { deleting = plan },
                    )
                }
            }
        }
    }

    if (showCreate) {
        Plan3dCreateDialog(
            title = stringResource(R.string.plan3d_create_title),
            initialName = defaultName,
            sourcePlans = sourcePlans,
            onConfirm = { name, source ->
                showCreate = false
                viewModel.create(name = name, source = source)
            },
            onDismiss = { showCreate = false },
        )
    }

    renaming?.let { plan ->
        ListNameDialog(
            title = stringResource(R.string.plan3d_rename_title),
            labelRes = R.string.plan3d_name,
            hintRes = R.string.plan3d_name_hint,
            initialName = plan.name,
            confirmLabel = stringResource(R.string.action_save),
            onConfirm = { name ->
                renaming = null
                viewModel.renamePlan(plan.id, name)
            },
            onDismiss = { renaming = null },
        )
    }

    deleting?.let { plan ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.plan3d_delete_title)) },
            text = { Text(stringResource(R.string.plan3d_delete_text, plan.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleting = null
                        onDeletePlan(plan.id)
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
}

@Composable
private fun Plan3dRow(
    plan: Plan3dDocument,
    locale: Locale,
    onOpen: () -> Unit,
    onExport: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val walls = plan.base.edgeCount
    val unitLabel = stringResource(plan.unit.labelRes())

    Surface(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (plan.isRaised) {
                Plan3dThumbnail(
                    document = plan,
                    modifier = Modifier
                        .size(64.dp)
                        .padding(2.dp),
                )
            } else {
                PlanThumbnail(
                    plan = plan.base,
                    modifier = Modifier.size(64.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = plan.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (plan.isRaised) {
                        pluralStringResource(R.plurals.plan3d_walls_count, walls, walls)
                    } else {
                        stringResource(R.string.plan3d_not_raised)
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                if (plan.isRaised) {
                    plan.heightMm?.let { height ->
                        Text(
                            text = stringResource(
                                R.string.plan3d_height_details,
                                "${Length.format(height, plan.unit)} $unitLabel",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Text(
                    text = stringResource(
                        R.string.plan3d_updated,
                        formatUpdatedAt(plan.updatedAt, locale),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_more_vert),
                        contentDescription = stringResource(R.string.action_more),
                        modifier = Modifier.size(20.dp),
                    )
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_open)) },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_visibility),
                                contentDescription = null,
                            )
                        },
                        onClick = {
                            menuOpen = false
                            onOpen()
                        },
                    )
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
                            onExport()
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
}

/** Name of a new 3D plan and the base it starts from: an empty sheet or a copy of a saved plan. */
@Composable
internal fun Plan3dCreateDialog(
    title: String,
    initialName: String,
    sourcePlans: List<PlanDocument>,
    onConfirm: (name: String, source: PlanDocument?) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable(initialName) { mutableStateOf(initialName) }
    var fromPlan by rememberSaveable { mutableStateOf(false) }
    var source by remember { mutableStateOf<PlanDocument?>(null) }
    var choosingPlan by remember { mutableStateOf(false) }
    val trimmedName = name.trim()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(60) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.plan3d_name)) },
                    placeholder = { Text(stringResource(R.string.plan3d_name_hint)) },
                    singleLine = true,
                )
                Text(
                    text = stringResource(R.string.plan3d_create_from),
                    style = MaterialTheme.typography.titleSmall,
                )
                CreateSourceRow(
                    label = stringResource(R.string.plan3d_create_scratch),
                    selected = !fromPlan,
                    onClick = {
                        fromPlan = false
                        source = null
                    },
                )
                CreateSourceRow(
                    label = stringResource(R.string.plan3d_create_from_plan),
                    selected = fromPlan,
                    onClick = {
                        fromPlan = true
                        if (source == null) source = sourcePlans.firstOrNull()
                    },
                )
                if (fromPlan) {
                    TextButton(
                        onClick = { choosingPlan = true },
                        enabled = sourcePlans.isNotEmpty(),
                    ) {
                        Text(
                            source?.name ?: stringResource(R.string.plan3d_create_no_plans),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (fromPlan && source == null) return@TextButton
                    onConfirm(trimmedName, if (fromPlan) source else null)
                },
                enabled = trimmedName.isNotEmpty() && (!fromPlan || source != null),
            ) {
                Text(stringResource(R.string.action_create))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )

    if (choosingPlan) {
        AlertDialog(
            onDismissRequest = { choosingPlan = false },
            title = { Text(stringResource(R.string.plan3d_create_select_plan)) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                    items(sourcePlans, key = { it.id }) { plan ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    source = plan
                                    choosingPlan = false
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = source?.id == plan.id,
                                onClick = null,
                            )
                            Text(
                                text = plan.name,
                                modifier = Modifier.padding(start = 8.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { choosingPlan = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun CreateSourceRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(
            text = label,
            modifier = Modifier.padding(start = 8.dp),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}
