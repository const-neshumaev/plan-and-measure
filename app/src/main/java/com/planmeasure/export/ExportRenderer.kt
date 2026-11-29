package com.planmeasure.export

import java.io.OutputStream

/** Output formats an export can be rendered into. */
enum class ExportFormat(val extension: String, val mimeType: String) {
    PDF("pdf", "application/pdf"),
}

/**
 * Renders a format-independent [ExportDocument] into one file.
 *
 * The composer decides what is exported and in what order; a renderer only lays it out. SVG and DXF
 * will be added as separate renderers, and a renderer may reject scopes it cannot represent (for
 * example DXF needs plan geometry, not a project with photos).
 */
interface ExportRenderer {
    val format: ExportFormat

    fun supports(scope: ExportScope): Boolean

    fun render(document: ExportDocument, output: OutputStream)
}
