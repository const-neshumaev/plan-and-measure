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
import com.planmeasure.plan3d.Plan3dDocument
import kotlinx.coroutines.launch

/**
 * Builds a PDF export for one saved 3D plan and hands it to the "Save as" dialog.
 *
 * This standalone scope has no project or folder context; a 3D plan inside a project is exported
 * through the project exporter instead. The sheet content is decided by [ExportComposer] and
 * [com.planmeasure.export.PdfExportRenderer] (ADR 0038).
 */
@Composable
fun rememberPlan3dExporter(onMessage: (String) -> Unit): (Plan3dDocument) -> Unit {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val currentOnMessage by rememberUpdatedState(onMessage)
    val controller = rememberPdfExportController { message -> currentOnMessage(message) }
    return remember(controller, coroutineScope) {
        { plan ->
            val document = ExportComposer.compose(
                scope = ExportScope.Plan3d(plan.id),
                projects = emptyList(),
                measurementLists = emptyList(),
                plans = emptyList(),
                surveys = emptyList(),
                plans3d = listOf(plan),
            )
            if (document == null) {
                coroutineScope.launch {
                    currentOnMessage(context.getString(R.string.export_nothing))
                }
            } else {
                controller.export(document)
            }
        }
    }
}
