package com.planmeasure.ui.lab

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.planmeasure.LabScreen
import com.planmeasure.LabViewModel
import com.planmeasure.R
import com.planmeasure.research.ResearchResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The BLE lab as a separate top-level flow.
 *
 * Scan/experiment/result navigation stays in [LabViewModel]; this composable adds the app bar,
 * the unsaved-experiment warnings, the snackbar host and the save/share actions (ADR 0052).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LabFlow(viewModel: LabViewModel, onExit: () -> Unit) {
    val screen by viewModel.screen.collectAsState()
    val experiment by viewModel.experiment.collectAsState()
    val result by viewModel.result.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentResult by rememberUpdatedState(result)

    var showExperimentExit by remember { mutableStateOf(false) }
    var showResultExit by remember { mutableStateOf(false) }
    var exitAfterSave by remember { mutableStateOf(false) }
    var rawWarningAccepted by remember { mutableStateOf(false) }
    var pendingRawAction by remember { mutableStateOf<ReportAction?>(null) }

    val saveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        val report = currentResult
        if (uri == null || report == null) {
            exitAfterSave = false
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                ResearchReportFiles.writeToUri(context, uri, report.report)
            }
            if (saved) {
                viewModel.markResultSaved()
                Toast.makeText(
                    context,
                    context.getString(R.string.lab_result_saved),
                    Toast.LENGTH_SHORT,
                ).show()
                if (exitAfterSave) viewModel.dismissResult()
            } else {
                Toast.makeText(
                    context,
                    context.getString(R.string.lab_result_save_failed),
                    Toast.LENGTH_LONG,
                ).show()
            }
            exitAfterSave = false
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.snackbar.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    LaunchedEffect(screen) {
        if (screen != LabScreen.Result) {
            rawWarningAccepted = false
            pendingRawAction = null
        }
    }

    fun save(report: ResearchResult) {
        exitAfterSave = false
        saveLauncher.launch(report.fileName)
    }

    fun saveAndLeave(report: ResearchResult) {
        exitAfterSave = true
        showResultExit = false
        saveLauncher.launch(report.fileName)
    }

    fun share(report: ResearchResult) {
        val shared = ResearchReportFiles.share(context, report.fileName, report.report)
        if (shared) {
            viewModel.markResultShared()
            Toast.makeText(
                context,
                context.getString(R.string.lab_result_shared),
                Toast.LENGTH_SHORT,
            ).show()
        } else {
            Toast.makeText(
                context,
                context.getString(R.string.lab_result_share_failed),
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    fun performReportAction(action: ReportAction, report: ResearchResult) {
        when (action) {
            ReportAction.Save -> save(report)
            ReportAction.SaveAndLeave -> saveAndLeave(report)
            ReportAction.Share -> share(report)
        }
    }

    fun requestReportAction(action: ReportAction, report: ResearchResult) {
        if (!report.hasRawTraffic || rawWarningAccepted) {
            performReportAction(action, report)
        } else {
            pendingRawAction = action
        }
    }

    fun goBack() {
        when (screen) {
            LabScreen.Scan -> {
                viewModel.stopScan()
                onExit()
            }

            LabScreen.Experiment -> showExperimentExit = true

            LabScreen.Result -> {
                val report = result
                if (report != null && report.saved) {
                    viewModel.dismissResult()
                } else {
                    showResultExit = true
                }
            }
        }
    }

    BackHandler { goBack() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    when (screen) {
                        LabScreen.Scan -> Column {
                            Text(
                                text = stringResource(R.string.lab_title),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = stringResource(R.string.lab_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }

                        LabScreen.Experiment -> Column {
                            Text(
                                text = experiment?.deviceName
                                    ?: stringResource(R.string.lab_experiment_title),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = experiment?.scenario?.let { stringResource(it.titleRes) }
                                    ?: stringResource(R.string.lab_mode_free),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }

                        LabScreen.Result -> Text(
                            text = stringResource(R.string.lab_result_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { goBack() }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
                actions = {
                    if (screen == LabScreen.Experiment) {
                        TextButton(onClick = { viewModel.finishExperiment() }) {
                            Text(stringResource(R.string.lab_finish))
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (screen) {
                LabScreen.Scan -> ScanScreen(viewModel)
                LabScreen.Experiment -> ExperimentScreen(viewModel)
                LabScreen.Result -> {
                    val report = result
                    if (report == null) {
                        LaunchedEffect(Unit) { viewModel.dismissResult() }
                    } else {
                        ResearchResultScreen(
                            result = report,
                            onShare = { requestReportAction(ReportAction.Share, report) },
                            onSave = { requestReportAction(ReportAction.Save, report) },
                            onDone = { goBack() },
                        )
                    }
                }
            }
        }
    }

    if (showExperimentExit) {
        AlertDialog(
            onDismissRequest = { showExperimentExit = false },
            title = { Text(stringResource(R.string.lab_exit_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.lab_exit_text))
                    TextButton(
                        onClick = {
                            showExperimentExit = false
                            viewModel.cancelExperiment()
                        },
                    ) {
                        Text(stringResource(R.string.lab_exit_discard))
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showExperimentExit = false
                        viewModel.finishExperiment()
                    },
                ) {
                    Text(stringResource(R.string.lab_exit_finish))
                }
            },
            dismissButton = {
                TextButton(onClick = { showExperimentExit = false }) {
                    Text(stringResource(R.string.lab_exit_continue))
                }
            },
        )
    }

    val report = result
    if (showResultExit && report != null) {
        AlertDialog(
            onDismissRequest = { showResultExit = false },
            title = { Text(stringResource(R.string.lab_result_discard_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.lab_result_discard_text))
                    TextButton(
                        onClick = {
                            showResultExit = false
                            viewModel.dismissResult()
                        },
                    ) {
                        Text(stringResource(R.string.lab_result_discard_leave))
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResultExit = false
                        requestReportAction(ReportAction.SaveAndLeave, report)
                    },
                ) {
                    Text(stringResource(R.string.lab_result_discard_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showResultExit = false }) {
                    Text(stringResource(R.string.lab_result_discard_stay))
                }
            },
        )
    }

    val pendingRaw = pendingRawAction
    if (pendingRaw != null && report != null) {
        AlertDialog(
            onDismissRequest = { pendingRawAction = null },
            title = {
                Text(stringResource(R.string.lab_report_raw_warning_title))
            },
            text = {
                Text(stringResource(R.string.lab_report_raw_warning_text))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRawAction = null
                        rawWarningAccepted = true
                        performReportAction(pendingRaw, report)
                    },
                ) {
                    Text(stringResource(R.string.lab_report_raw_warning_continue))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRawAction = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

private enum class ReportAction {
    Save,
    SaveAndLeave,
    Share,
}
