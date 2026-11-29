package com.planmeasure.export

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Suggested file name of an export.
 *
 * The name carries the project and folder path because the file itself is saved outside the app:
 * the system picker remembers the last destination, and the path keeps several exports of one
 * project distinguishable (ADR 0028).
 */
object ExportFileName {

    fun pdf(
        document: ExportDocument,
        generatedAt: Long = document.generatedAt,
        locale: Locale = Locale.getDefault(),
    ): String {
        val timestamp = SimpleDateFormat("yyyy-MM-dd HHmm", locale).format(Date(generatedAt))
        val parts = when (document.kind) {
            ExportDocumentKind.PROJECT -> listOf(document.title)

            ExportDocumentKind.FOLDER -> buildList {
                document.projectName?.let { add(it) }
                if (document.folderPath.isEmpty()) add(document.title) else addAll(document.folderPath)
            }

            ExportDocumentKind.OBJECT -> buildList {
                document.projectName?.let { add(it) }
                addAll(document.folderPath)
                add(document.title)
            }
        }
        val base = sanitize(parts.filter { it.isNotBlank() }.joinToString(" - "))
        return "$base - $timestamp.pdf"
    }

    /** Replaces characters that file systems and content providers reject. */
    internal fun sanitize(name: String): String {
        val replaced = name
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "-")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('-')
            .take(MAX_LENGTH)
            .trim()
        return replaced.ifBlank { "export" }
    }

    private const val MAX_LENGTH = 140
}
