package com.planmeasure.ui.projects

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import com.planmeasure.LabViewModel
import com.planmeasure.measurements.MeasurementsViewModel
import com.planmeasure.plan3d.Plan3dViewModel
import com.planmeasure.plans.PlansViewModel
import com.planmeasure.projects.ProjectObjectKey
import com.planmeasure.projects.ProjectObjectKind
import com.planmeasure.projects.ProjectObjectRef
import com.planmeasure.projects.ProjectsViewModel
import com.planmeasure.projects.key
import com.planmeasure.settings.ProjectTreePreview
import com.planmeasure.settings.ProjectTreeStyle
import com.planmeasure.survey.SurveyDocument
import com.planmeasure.survey.SurveyToPlan
import com.planmeasure.survey.SurveyViewModel
import com.planmeasure.ui.measurements.MeasurementListScreen
import com.planmeasure.ui.plan3d.Plan3dEditorScreen
import com.planmeasure.ui.plans.PlanEditorScreen
import com.planmeasure.ui.survey.SurveyEditorScreen

/**
 * Navigation inside the Projects section: saved projects, the project tree, and an object opened
 * from that tree.
 *
 * The list, plan, 3D plan and survey editors are the same screens as in their own sections. Opening an object from
 * a project keeps the project in the ViewModel, so back returns to the tree instead of the flat
 * list.
 */
@Composable
fun ProjectsFlow(
    labViewModel: LabViewModel,
    treeStyle: ProjectTreeStyle,
    treePreview: ProjectTreePreview,
    showHints: Boolean,
    showMagnifier: Boolean,
    onExit: () -> Unit,
    onOpenConnect: () -> Unit,
    viewModel: ProjectsViewModel = viewModel(),
    measurementsViewModel: MeasurementsViewModel = viewModel(),
    plansViewModel: PlansViewModel = viewModel(),
    plan3dViewModel: Plan3dViewModel = viewModel(),
    surveysViewModel: SurveyViewModel = viewModel(),
) {
    val projects by viewModel.projects.collectAsState()
    val openProject by viewModel.openProject.collectAsState()
    val measurementLists by measurementsViewModel.lists.collectAsState()
    val plans by plansViewModel.plans.collectAsState()
    val plans3d by plan3dViewModel.plans.collectAsState()
    val surveys by surveysViewModel.surveys.collectAsState()
    val openList by measurementsViewModel.openList.collectAsState()
    val openPlan by plansViewModel.openPlan.collectAsState()
    val openPlan3d by plan3dViewModel.openPlan.collectAsState()
    val openSurvey by surveysViewModel.openSurvey.collectAsState()
    val objectKey by viewModel.openObject.collectAsState()

    val objectNames = remember(measurementLists, plans, plans3d, surveys) {
        buildMap {
            measurementLists.forEach {
                put(ProjectObjectKey(ProjectObjectKind.MEASUREMENT_LIST, it.id), it.name)
            }
            plans.forEach {
                put(ProjectObjectKey(ProjectObjectKind.PLAN, it.id), it.name)
            }
            plans3d.forEach {
                put(ProjectObjectKey(ProjectObjectKind.PLAN_3D, it.id), it.name)
            }
            surveys.forEach {
                put(ProjectObjectKey(ProjectObjectKind.SURVEY, it.id), it.name)
            }
        }
    }

    fun closeObject() {
        viewModel.closeObject()
        measurementsViewModel.close()
        plansViewModel.close()
        plan3dViewModel.close()
        surveysViewModel.close()
    }

    fun openObject(ref: ProjectObjectRef) {
        viewModel.selectObject(ref.key())
        when (ref.kind) {
            ProjectObjectKind.MEASUREMENT_LIST -> {
                plansViewModel.close()
                plan3dViewModel.close()
                surveysViewModel.close()
                measurementsViewModel.open(ref.refId)
            }

            ProjectObjectKind.PLAN -> {
                measurementsViewModel.close()
                plan3dViewModel.close()
                surveysViewModel.close()
                plansViewModel.open(ref.refId)
            }

            ProjectObjectKind.PLAN_3D -> {
                measurementsViewModel.close()
                plansViewModel.close()
                surveysViewModel.close()
                plan3dViewModel.open(ref.refId)
            }

            ProjectObjectKind.SURVEY -> {
                measurementsViewModel.close()
                plansViewModel.close()
                plan3dViewModel.close()
                surveysViewModel.open(ref.refId)
            }
        }
    }

    // Deleting an object from the tree or from its editor removes references to it in every
    // project after the document file is gone (ADR 0017).
    val deleteList: (String) -> Unit = { id ->
        measurementsViewModel.deleteList(id) {
            viewModel.removeReferenceEverywhere(ProjectObjectKind.MEASUREMENT_LIST, id)
        }
    }
    val deletePlan: (String) -> Unit = { id ->
        plansViewModel.deletePlan(id) {
            viewModel.removeReferenceEverywhere(ProjectObjectKind.PLAN, id)
        }
    }
    val deletePlan3d: (String) -> Unit = { id ->
        plan3dViewModel.deletePlan(id) {
            viewModel.removeReferenceEverywhere(ProjectObjectKind.PLAN_3D, id)
        }
    }
    val deleteSurvey: (String) -> Unit = { id ->
        surveysViewModel.deleteSurvey(id) {
            viewModel.removeReferenceEverywhere(ProjectObjectKind.SURVEY, id)
        }
    }
    val deleteObject: (ProjectObjectRef) -> Unit = { ref ->
        when (ref.kind) {
            ProjectObjectKind.MEASUREMENT_LIST -> deleteList(ref.refId)
            ProjectObjectKind.PLAN -> deletePlan(ref.refId)
            ProjectObjectKind.PLAN_3D -> deletePlan3d(ref.refId)
            ProjectObjectKind.SURVEY -> deleteSurvey(ref.refId)
        }
    }

    BackHandler(enabled = openProject == null) { onExit() }

    val project = openProject
    val list = openList
    val plan = openPlan
    val plan3d = openPlan3d
    val survey = openSurvey
    val currentObject = objectKey

    // A plan converted from a survey keeps the folder of the source: the tree is the place where
    // the user organised the survey, so the replacement belongs beside it (ADR 0023).
    val convertSurvey: (SurveyDocument, String) -> Unit = convert@{ source, name ->
        val content = SurveyToPlan.convert(source) ?: return@convert
        val folderId = project?.objects
            ?.firstOrNull {
                it.kind == ProjectObjectKind.SURVEY && it.refId == source.id
            }
            ?.folderId
        plansViewModel.createPlan(
            name = name,
            unit = source.unit,
            content = content,
            open = false,
            onCreated = { id ->
                viewModel.attachObject(ProjectObjectKind.PLAN, id, folderId)
                openObject(ProjectObjectRef(ProjectObjectKind.PLAN, id, folderId))
            },
        )
    }

    when {
        currentObject != null &&
            currentObject.kind == ProjectObjectKind.MEASUREMENT_LIST &&
            list != null &&
            list.id == currentObject.refId -> {
            MeasurementListScreen(
                list = list,
                viewModel = measurementsViewModel,
                labViewModel = labViewModel,
                onOpenConnect = onOpenConnect,
                onDeleteList = deleteList,
                onBack = ::closeObject,
            )
        }

        currentObject != null &&
            currentObject.kind == ProjectObjectKind.PLAN &&
            plan != null &&
            plan.id == currentObject.refId -> {
            PlanEditorScreen(
                plan = plan,
                viewModel = plansViewModel,
                labViewModel = labViewModel,
                showHints = showHints,
                showMagnifier = showMagnifier,
                onOpenConnect = onOpenConnect,
                onDeletePlan = deletePlan,
                onBack = ::closeObject,
            )
        }

        currentObject != null &&
            currentObject.kind == ProjectObjectKind.PLAN_3D &&
            plan3d != null &&
            plan3d.id == currentObject.refId -> {
            Plan3dEditorScreen(
                plan = plan3d,
                viewModel = plan3dViewModel,
                labViewModel = labViewModel,
                showHints = showHints,
                showMagnifier = showMagnifier,
                onOpenConnect = onOpenConnect,
                onDeletePlan = deletePlan3d,
                onBack = ::closeObject,
            )
        }

        currentObject != null &&
            currentObject.kind == ProjectObjectKind.SURVEY &&
            survey != null &&
            survey.id == currentObject.refId -> {
            SurveyEditorScreen(
                survey = survey,
                viewModel = surveysViewModel,
                labViewModel = labViewModel,
                showHints = showHints,
                showMagnifier = showMagnifier,
                onOpenConnect = onOpenConnect,
                onDeleteSurvey = deleteSurvey,
                onConvertToPlan = convertSurvey,
                onBack = ::closeObject,
            )
        }

        project != null -> {
            ProjectTreeScreen(
                project = project,
                projects = projects,
                measurementLists = measurementLists,
                plans = plans,
                plans3d = plans3d,
                surveys = surveys,
                treeStyle = treeStyle,
                treePreview = treePreview,
                viewModel = viewModel,
                measurementsViewModel = measurementsViewModel,
                plansViewModel = plansViewModel,
                plan3dViewModel = plan3dViewModel,
                surveysViewModel = surveysViewModel,
                onDeleteObject = deleteObject,
                onConvertSurvey = convertSurvey,
                onBack = {
                    closeObject()
                    viewModel.close()
                },
                onOpenObject = ::openObject,
            )
        }

        else -> {
            ProjectsListScreen(
                viewModel = viewModel,
                objectNames = objectNames,
                plans = plans,
                plans3d = plans3d,
                surveys = surveys,
                measurementsViewModel = measurementsViewModel,
                onBack = onExit,
            )
        }
    }
}
