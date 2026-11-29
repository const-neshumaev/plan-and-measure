package com.planmeasure.ui.plan3d

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import com.planmeasure.LabViewModel
import com.planmeasure.plan3d.Plan3dViewModel
import com.planmeasure.plans.PlansViewModel
import com.planmeasure.projects.ProjectObjectKind
import com.planmeasure.projects.ProjectTree
import com.planmeasure.projects.ProjectsViewModel

/**
 * Navigation inside the 3D plan section: saved 3D plans, then the editor of the open one.
 *
 * The open document lives in the ViewModel, so leaving the section for a moment does not lose it.
 * A new 3D plan can copy any saved plain plan; the copy is independent (ADR 0030).
 */
@Composable
fun Plan3dFlow(
    labViewModel: LabViewModel,
    showHints: Boolean,
    showMagnifier: Boolean,
    onExit: () -> Unit,
    onOpenConnect: () -> Unit,
    viewModel: Plan3dViewModel = viewModel(),
    plansViewModel: PlansViewModel = viewModel(),
    projectsViewModel: ProjectsViewModel = viewModel(),
) {
    val openPlan by viewModel.openPlan.collectAsState()
    val plans by plansViewModel.plans.collectAsState()
    val projects by projectsViewModel.projects.collectAsState()
    val projectObjectIds = remember(projects) {
        ProjectTree.projectObjectIds(projects, ProjectObjectKind.PLAN_3D)
    }
    val deletePlan: (String) -> Unit = { id ->
        viewModel.deletePlan(id) {
            projectsViewModel.removeReferenceEverywhere(ProjectObjectKind.PLAN_3D, id)
        }
    }

    BackHandler(enabled = openPlan == null) { onExit() }

    val document = openPlan
    if (document == null) {
        Plan3dListsScreen(
            viewModel = viewModel,
            sourcePlans = plans,
            projectObjectIds = projectObjectIds,
            onDeletePlan = deletePlan,
            onBack = onExit,
        )
    } else {
        Plan3dEditorScreen(
            plan = document,
            viewModel = viewModel,
            labViewModel = labViewModel,
            showHints = showHints,
            showMagnifier = showMagnifier,
            onOpenConnect = onOpenConnect,
            onDeletePlan = deletePlan,
            onBack = viewModel::close,
        )
    }
}
