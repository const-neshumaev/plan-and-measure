package com.planmeasure.logging

import org.junit.Assert.assertTrue
import org.junit.Test

class LogExporterTest {

    @Test
    fun reportKeepsMetadataGattStepsAndTraffic() {
        val report = LogExporter.toResearchReport(
            ResearchReportData(
                metadata = listOf(
                    "format_version" to "1",
                    "mode" to "scenario",
                    "device" to "Sniper 80 Plus",
                    "truncated" to "true",
                    "dropped_entries" to "3",
                ),
                gattDump = "service 0000cbbb-0000-1000-8000-00805f9b34fb  (0xCBBB)\n" +
                    "  char 0000cbb1-0000-1000-8000-00805f9b34fb  [read]",
                steps = listOf("# step: first_value status=observed value=1.234 unit=m"),
                entries = listOf(
                    LogEntry(
                        seq = 4,
                        clock = "12:00:00.000",
                        elapsedMs = 15,
                        kind = LogKind.MARKER,
                        source = "MARKER",
                        message = "display, mode: length",
                    ),
                ),
                droppedEntries = 3,
            ),
        )

        assertTrue(report.startsWith("# Plan & Measure BLE Lab - research session"))
        assertTrue(report.contains("# format_version: 1"))
        assertTrue(report.contains("# WARNING: buffer overflowed; oldest 3 record(s) were dropped."))
        assertTrue(report.contains("# service 0000cbbb"))
        assertTrue(report.contains("#   char 0000cbb1"))
        assertTrue(report.contains("# STEPS"))
        assertTrue(report.contains("# step: first_value status=observed value=1.234 unit=m"))
        assertTrue(report.contains("# LOG"))
        assertTrue(report.contains("seq,clock,elapsed_ms,kind,source,message,size,hex,ascii"))
        assertTrue(report.contains("4,12:00:00.000,15,MARKER,MARKER,\"display, mode: length\",0,,"))
    }

    @Test
    fun emptyGattDumpIsExplicit() {
        val report = LogExporter.toResearchReport(
            ResearchReportData(
                metadata = emptyList(),
                gattDump = "",
                steps = emptyList(),
                entries = emptyList(),
                droppedEntries = 0,
            ),
        )

        assertTrue(report.contains("# GATT\n# no services discovered"))
        assertTrue(!report.contains("# STEPS"))
        assertTrue(!report.contains("# WARNING"))
    }

    @Test
    fun metadataAndStepValuesStayOnOneLine() {
        val report = LogExporter.toResearchReport(
            ResearchReportData(
                metadata = listOf("device" to "line one\nline two"),
                gattDump = "",
                steps = listOf("# step: x status=observed comment=one\n# injected"),
                entries = emptyList(),
                droppedEntries = 0,
            ),
        )

        assertTrue(report.contains("# device: line one line two"))
        assertTrue(report.contains("# step: x status=observed comment=one # injected"))
    }
}
