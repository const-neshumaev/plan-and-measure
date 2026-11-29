package com.planmeasure.ui.export

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.planmeasure.R
import com.planmeasure.export.ExportDocument
import com.planmeasure.export.ExportFileName
import com.planmeasure.export.PdfExportRenderer
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One PDF export waiting for the system "Save as" dialog. */
data class PdfExportRequest(
    val document: ExportDocument,
    val fileName: String = ExportFileName.pdf(document),
)

/**
 * Launches the system "Save as" dialog and writes the rendered PDF to the chosen document.
 *
 * The export is a snapshot, not a project object: the user picks a destination through SAF, and the
 * file lives outside the app (ADR 0028). Rendering happens in a cache file first, so a failure does
 * not leave a half-written document at the destination.
 */
class PdfExportController internal constructor() {

    internal var pending: PdfExportRequest? = null
    internal var launchSave: ((String) -> Unit)? = null

    /** Starts an export; a click while the dialog is open replaces the pending document. */
    fun export(document: ExportDocument) {
        export(PdfExportRequest(document))
    }

    fun export(request: PdfExportRequest) {
        pending = request
        launchSave?.invoke(request.fileName)
    }

    internal fun consume(
        uri: Uri?,
        context: Context,
        scope: CoroutineScope,
        onMessage: (String) -> Unit,
    ) {
        val request = pending ?: return
        pending = null
        if (uri == null) return
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { writePdf(context, request, uri) }
            }
            val message = when {
                result.isFailure -> context.getString(R.string.export_pdf_failed)
                request.document.skippedObjects > 0 -> context.resources.getQuantityString(
                    R.plurals.export_pdf_saved_skipped,
                    request.document.skippedObjects,
                    request.document.skippedObjects,
                )

                else -> context.getString(R.string.export_pdf_saved)
            }
            onMessage(message)
        }
    }
}

/** Controller bound to the current screen's activity result launcher and snackbar. */
@Composable
fun rememberPdfExportController(onMessage: (String) -> Unit): PdfExportController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentOnMessage by rememberUpdatedState(onMessage)
    val controller = remember { PdfExportController() }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { uri ->
        controller.consume(uri, context, scope) { message -> currentOnMessage(message) }
    }
    SideEffect {
        controller.launchSave = { name -> launcher.launch(name) }
    }
    return controller
}

private fun writePdf(context: Context, request: PdfExportRequest, uri: Uri) {
    val directory = File(context.cacheDir, "exports").apply { mkdirs() }
    val temp = File(directory, "${UUID.randomUUID()}.pdf")
    try {
        temp.outputStream().use { output ->
            PdfExportRenderer(context).render(request.document, output)
        }
        val out = context.contentResolver.openOutputStream(uri)
            ?: error("Cannot open the selected document")
        out.use { stream ->
            temp.inputStream().use { input -> input.copyTo(stream) }
        }
    } finally {
        temp.delete()
    }
}
