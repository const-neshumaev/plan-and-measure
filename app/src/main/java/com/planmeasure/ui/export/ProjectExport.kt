package com.planmeasure.ui.export

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.planmeasure.R
import com.planmeasure.export.ExportComposer
import com.planmeasure.export.ExportScope
import com.planmeasure.measurements.MeasurementsViewModel
import com.planmeasure.plan3d.Plan3dDocument
import com.planmeasure.plans.PlanDocument
import com.planmeasure.projects.ProjectDocument
import com.planmeasure.survey.SurveyDocument
import kotlinx.coroutines.launch

/**
 * Builds a project export from live documents and hands it to the "Save as" dialog.
 *
 * The saved-lists screens only hold summaries, so only the measurement lists inside the requested
 * scope are loaded before composing. The same handler serves the project list and the project tree,
 * so both entry points export exactly the same content.
 */
@Composable
fun rememberProjectExporter(
    projects: List<ProjectDocument>,
    plans: List<PlanDocument>,
    plans3d: List<Plan3dDocument>,
    surveys: List<SurveyDocument>,
    measurementsViewModel: MeasurementsViewModel,
    onMessage: (String) -> Unit,
): (ExportScope) -> Unit {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val currentProjects by rememberUpdatedState(projects)
    val currentPlans by rememberUpdatedState(plans)
    val currentPlans3d by rememberUpdatedState(plans3d)
    val currentSurveys by rememberUpdatedState(surveys)
    val currentOnMessage by rememberUpdatedState(onMessage)
    val controller = rememberPdfExportController { message -> currentOnMessage(message) }
    return remember(controller, coroutineScope) {
        { scope ->
            coroutineScope.launch {
                val project = projectFor(scope, currentProjects)
                if (project == null) {
                    currentOnMessage(context.getString(R.string.export_nothing))
                    return@launch
                }
                val ids = ExportComposer.measurementListIds(scope, project)
                val lists = measurementsViewModel.loadDocuments(ids)
                val document = ExportComposer.compose(
                    scope = scope,
                    projects = currentProjects,
                    measurementLists = lists,
                    plans = currentPlans,
                    surveys = currentSurveys,
                    plans3d = currentPlans3d,
                )
                if (document == null) {
                    currentOnMessage(context.getString(R.string.export_nothing))
                } else {
                    controller.export(document)
                }
            }
        }
    }
}

private fun projectFor(scope: ExportScope, projects: List<ProjectDocument>): ProjectDocument? =
    when (scope) {
        is ExportScope.Project -> projects.firstOrNull { it.id == scope.projectId }
        is ExportScope.Folder -> projects.firstOrNull { it.id == scope.projectId }
        is ExportScope.Object -> projects.firstOrNull { project ->
            project.objects.any { it.kind == scope.kind && it.refId == scope.refId }
        }

        // A 3D plan can be exported on its own through its own handler.
        is ExportScope.Plan3d -> null
    }
