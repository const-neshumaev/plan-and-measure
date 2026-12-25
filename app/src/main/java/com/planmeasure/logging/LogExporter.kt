package com.planmeasure.logging

/** Everything needed to render one human- and machine-readable research report. */
data class ResearchReportData(
    val metadata: List<Pair<String, String>>,
    val gattDump: String,
    val steps: List<String>,
    val entries: List<LogEntry>,
    val droppedEntries: Int,
)

/**
 * Converts a finished research session into a single plain-text report.
 *
 * The report keeps the metadata as `#` comments, the GATT tree as comments, the scenario
 * answers as `# step:` lines and the traffic as a CSV table. One file is enough to attach
 * to an email and to parse with an agent. All text fields pass through [LogSanitizer];
 * raw values of known identifying characteristics are omitted by [ReportRawDataPolicy]
 * (ADR 0052, 0056).
 */
object LogExporter {

    private const val LOG_HEADER = "seq,clock,elapsed_ms,kind,source,message,size,hex,ascii"

    fun toResearchReport(data: ResearchReportData): String {
        val out = StringBuilder()
        out.append("# Plan & Measure BLE Lab - research session\n")
        for ((key, value) in data.metadata) {
            out.append("# ").append(reportText(key)).append(": ")
                .append(reportText(value)).append('\n')
        }
        if (data.droppedEntries > 0) {
            out.append("# WARNING: buffer overflowed; oldest ")
                .append(data.droppedEntries)
                .append(" record(s) were dropped.\n")
        }

        out.append("#\n# GATT\n")
        if (data.gattDump.isBlank()) {
            out.append("# no services discovered\n")
        } else {
            for (line in data.gattDump.lineSequence()) {
                if (line.isNotBlank()) {
                    out.append("# ").append(reportText(line)).append('\n')
                }
            }
        }

        if (data.steps.isNotEmpty()) {
            out.append("#\n# STEPS\n")
            for (line in data.steps) out.append(reportText(line)).append('\n')
        }

        out.append("#\n# LOG\n")
        out.append(LOG_HEADER).append('\n')
        appendRows(out, data.entries)
        return out.toString()
    }

    private fun appendRows(out: StringBuilder, entries: List<LogEntry>) {
        for (entry in entries) {
            val omitRaw = !entry.hex.isNullOrEmpty() &&
                ReportRawDataPolicy.omitsRawValue(entry.characteristicUuid)
            val hex = if (omitRaw) ReportRawDataPolicy.OMITTED_RAW else entry.hex.orEmpty()
            val ascii = if (omitRaw) ReportRawDataPolicy.OMITTED_RAW else entry.ascii.orEmpty()
            out.append(entry.seq).append(',')
            out.append(escape(reportText(entry.clock))).append(',')
            out.append(entry.elapsedMs).append(',')
            out.append(entry.kind.name).append(',')
            out.append(escape(reportText(entry.source))).append(',')
            out.append(escape(reportText(entry.message))).append(',')
            out.append(entry.size).append(',')
            out.append(escape(hex)).append(',')
            out.append(escape(ascii)).append('\n')
        }
    }

    private fun reportText(value: String): String = oneLine(LogSanitizer.redact(value))

    private fun oneLine(value: String): String =
        value.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ')

    private fun escape(value: String): String {
        val needsQuotes = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        if (!needsQuotes) return value
        return '"' + value.replace("\"", "\"\"") + '"'
    }
}
