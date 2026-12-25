package com.planmeasure.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.planmeasure.LabViewModel
import com.planmeasure.settings.SettingsViewModel
import com.planmeasure.ui.connect.ConnectScreen
import com.planmeasure.ui.home.HomeScreen
import com.planmeasure.ui.lab.LabFlow
import com.planmeasure.ui.measurements.MeasurementsFlow
import com.planmeasure.ui.plan3d.Plan3dFlow
import com.planmeasure.ui.plans.PlansFlow
import com.planmeasure.ui.projects.ProjectsFlow
import com.planmeasure.ui.sections.SettingsScreen
import com.planmeasure.ui.survey.SurveyFlow

enum class HomeSection {
    Measurements,
    Plans,
    Plan3d,
    Projects,
    Capture,
    Settings,
}

/**
 * Top-level navigation between the home menu, the MVP sections and the BLE lab.
 *
 * The lab keeps its own scan/device navigation inside [LabViewModel]; this root only decides
 * which top-level branch is visible.
 */
@Composable
fun AppRoot(
    viewModel: LabViewModel = viewModel(),
    settingsViewModel: SettingsViewModel = viewModel(),
    onLanguageChanged: () -> Unit = {},
) {
    var section by rememberSaveable { mutableStateOf<HomeSection?>(null) }
    var labOpen by rememberSaveable { mutableStateOf(false) }
    var connectOpen by rememberSaveable { mutableStateOf(false) }
    val settings by settingsViewModel.settings.collectAsState()

    // Scanning must never continue while the app is in the background. Discovery screens
    // restart their own scan when they become visible again (see ConnectScreen).
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> viewModel.stopScan()
                Lifecycle.Event.ON_RESUME -> viewModel.pruneStaleScanDevices()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler(
        enabled = section != null &&
            section != HomeSection.Measurements &&
            section != HomeSection.Plans &&
            section != HomeSection.Plan3d &&
            section != HomeSection.Projects &&
            section != HomeSection.Capture &&
            !labOpen &&
            !connectOpen,
    ) { section = null }

    if (labOpen) {
        LabFlow(viewModel = viewModel, onExit = { labOpen = false })
        return
    }

    if (connectOpen) {
        ConnectScreen(viewModel = viewModel, onDone = { connectOpen = false })
        return
    }

    when (section) {
        null -> HomeScreen(
            viewModel = viewModel,
            onOpenSection = { section = it },
            onOpenConnect = { connectOpen = true },
        )

        HomeSection.Measurements -> MeasurementsFlow(
            labViewModel = viewModel,
            onExit = { section = null },
            onOpenConnect = { connectOpen = true },
        )

        HomeSection.Plans -> PlansFlow(
            labViewModel = viewModel,
            showHints = settings.showHints,
            showMagnifier = settings.showMagnifier,
            onExit = { section = null },
            onOpenConnect = { connectOpen = true },
        )

        HomeSection.Plan3d -> Plan3dFlow(
            labViewModel = viewModel,
            showHints = settings.showHints,
            showMagnifier = settings.showMagnifier,
            onExit = { section = null },
            onOpenConnect = { connectOpen = true },
        )

        HomeSection.Projects -> ProjectsFlow(
            labViewModel = viewModel,
            treeStyle = settings.projectTreeStyle,
            treePreview = settings.projectTreePreview,
            showHints = settings.showHints,
            showMagnifier = settings.showMagnifier,
            onExit = { section = null },
            onOpenConnect = { connectOpen = true },
        )

        HomeSection.Capture -> SurveyFlow(
            labViewModel = viewModel,
            showHints = settings.showHints,
            showMagnifier = settings.showMagnifier,
            onExit = { section = null },
            onOpenConnect = { connectOpen = true },
            onOpenPlans = { section = HomeSection.Plans },
        )
        HomeSection.Settings -> SettingsScreen(
            settingsViewModel = settingsViewModel,
            onBack = { section = null },
            onLanguageChanged = onLanguageChanged,
            onOpenLab = { labOpen = true },
        )
    }
}
