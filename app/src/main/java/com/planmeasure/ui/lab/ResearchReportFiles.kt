package com.planmeasure.ui.lab

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.planmeasure.R
import java.io.File

/**
 * Saves and shares the finished research report.
 *
 * The report is a derived artifact: the user either keeps it through the system "Save as"
 * dialog or sends it somewhere immediately. The app keeps only one cache copy for sharing
 * (ADR 0028, 0052).
 */
object ResearchReportFiles {

    /** Writes the report to the share cache, replacing the previous one. */
    fun writeToCache(context: Context, fileName: String, text: String): File? = try {
        val directory = File(context.cacheDir, "research").apply { mkdirs() }
        directory.listFiles()?.forEach { it.delete() }
        val file = File(directory, fileName)
        file.writeText(text, Charsets.UTF_8)
        file
    } catch (_: Exception) {
        null
    }

    /** Opens the system share sheet with the report attached. */
    fun share(context: Context, fileName: String, text: String): Boolean {
        val file = writeToCache(context, fileName, text) ?: return false
        val uri = try {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
        } catch (_: Exception) {
            return false
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.lab_share_subject))
            putExtra(Intent.EXTRA_TEXT, context.getString(R.string.lab_share_subject))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return try {
            context.startActivity(
                Intent.createChooser(intent, context.getString(R.string.lab_result_share)),
            )
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Writes the report into a document chosen through SAF. */
    fun writeToUri(context: Context, uri: Uri, text: String): Boolean = try {
        context.contentResolver.openOutputStream(uri)?.use { stream ->
            stream.write(text.toByteArray(Charsets.UTF_8))
            true
        } ?: false
    } catch (_: Exception) {
        false
    }
}
