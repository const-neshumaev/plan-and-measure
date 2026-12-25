package com.planmeasure.logging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun redactsMacAddressesInEveryTextField() {
        val report = LogExporter.toResearchReport(
            ResearchReportData(
                metadata = listOf(
                    "device AA:BB:CC:DD:EE:FF" to "name 11:22:33:44:55:66",
                ),
                gattDump = "service 0000cbbb  (AA:BB:CC:DD:EE:FF)",
                steps = listOf("# step: x status=observed comment=77:88:99:AA:BB:CC"),
                entries = listOf(
                    LogEntry(
                        seq = 1,
                        clock = "12:00:00.000",
                        elapsedMs = 15,
                        kind = LogKind.ERROR,
                        source = "source 11:22:33:44:55:66",
                        message = "lost AA:BB:CC:DD:EE:FF",
                    ),
                ),
                droppedEntries = 0,
            ),
        )

        assertTrue(report.contains("# device <device>: name <device>"))
        assertTrue(report.contains("# service 0000cbbb  (<device>)"))
        assertTrue(report.contains("# step: x status=observed comment=<device>"))
        assertTrue(report.contains("source <device>,lost <device>"))
        listOf(
            "AA:BB:CC:DD:EE:FF",
            "11:22:33:44:55:66",
            "77:88:99:AA:BB:CC",
        ).forEach { mac ->
            assertFalse(report.contains(mac, ignoreCase = true))
        }
    }

    @Test
    fun omitsRawValuesOfSerialNumberAndSystemId() {
        val serialHex = "53 4E 31 32 33 34 35 36"
        val systemHex = "53 59 53 2D 49 44 20 31"
        val notifyHex = "49 44 3A 39 39 38 38 37 37"
        val report = LogExporter.toResearchReport(
            ResearchReportData(
                metadata = emptyList(),
                gattDump = "",
                steps = emptyList(),
                entries = listOf(
                    LogEntry(
                        seq = 1,
                        clock = "12:00:00.000",
                        elapsedMs = 10,
                        kind = LogKind.READ,
                        source = "Serial Number",
                        message = "RX 8 byte(s)",
                        size = 8,
                        hex = serialHex,
                        ascii = "SN123456",
                        characteristicUuid = SERIAL_NUMBER_UUID,
                    ),
                    LogEntry(
                        seq = 2,
                        clock = "12:00:00.100",
                        elapsedMs = 110,
                        kind = LogKind.READ,
                        source = "System ID",
                        message = "RX 8 byte(s)",
                        size = 8,
                        hex = systemHex,
                        ascii = "SYS-ID 1",
                        characteristicUuid = SYSTEM_ID_UUID,
                    ),
                    LogEntry(
                        seq = 3,
                        clock = "12:00:00.200",
                        elapsedMs = 210,
                        kind = LogKind.NOTIFY,
                        source = "Serial Number",
                        message = "RX 9 byte(s)",
                        size = 9,
                        hex = notifyHex,
                        ascii = "ID:998877",
                        characteristicUuid = SERIAL_NUMBER_UUID,
                    ),
                ),
                droppedEntries = 0,
            ),
        )

        listOf(
            serialHex,
            systemHex,
            notifyHex,
            "SN123456",
            "SYS-ID 1",
            "ID:998877",
        ).forEach { raw ->
            assertFalse(report.contains(raw))
        }
        assertTrue(report.contains("READ,Serial Number,RX 8 byte(s),8,"))
        assertTrue(report.contains("NOTIFY,Serial Number,RX 9 byte(s),9,"))
        assertEquals(
            6,
            Regex(Regex.escape(ReportRawDataPolicy.OMITTED_RAW)).findAll(report).count(),
        )
    }

    @Test
    fun keepsProtocolTrafficWithoutFalsePositives() {
        val hex = "44 31 2E 32 33 34 6D"
        val report = LogExporter.toResearchReport(
            ResearchReportData(
                metadata = listOf("device" to "Sniper 80 Plus"),
                gattDump = "service 0000cbbb-0000-1000-8000-00805f9b34fb  (0xCBBB)\n" +
                    "  char 0000cbb1-0000-1000-8000-00805f9b34fb  [notify]  (0xCBB1)",
                steps = emptyList(),
                entries = listOf(
                    LogEntry(
                        seq = 1,
                        clock = "12:00:00.000",
                        elapsedMs = 10,
                        kind = LogKind.NOTIFY,
                        source = "0000cbb1-0000-1000-8000-00805f9b34fb",
                        message = "RX 7 byte(s) => 1.234 m",
                        size = 7,
                        hex = hex,
                        ascii = "D1.234m",
                        characteristicUuid = "0000cbb1-0000-1000-8000-00805f9b34fb",
                    ),
                ),
                droppedEntries = 0,
            ),
        )

        assertTrue(report.contains(hex))
        assertTrue(report.contains("D1.234m"))
        assertTrue(report.contains("=> 1.234 m"))
        assertFalse(report.contains(ReportRawDataPolicy.OMITTED_RAW))
        assertFalse(report.contains("<device>"))
    }

    @Test
    fun retainedRawTrafficIgnoresOmittedIdentifyingValues() {
        val identifyingOnly = listOf(
            LogEntry(
                seq = 1,
                clock = "12:00:00.000",
                elapsedMs = 10,
                kind = LogKind.READ,
                source = "Serial Number",
                message = "RX 1 byte(s)",
                size = 1,
                hex = "01",
                ascii = ".",
                characteristicUuid = SERIAL_NUMBER_UUID,
            ),
        )
        val protocolEntry = LogEntry(
            seq = 2,
            clock = "12:00:01.000",
            elapsedMs = 1010,
            kind = LogKind.NOTIFY,
            source = "0000cbb1-0000-1000-8000-00805f9b34fb",
            message = "RX 1 byte(s)",
            size = 1,
            hex = "44",
            ascii = "D",
            characteristicUuid = "0000cbb1-0000-1000-8000-00805f9b34fb",
        )

        assertFalse(ReportRawDataPolicy.hasRetainedRawTraffic(identifyingOnly))
        assertTrue(ReportRawDataPolicy.hasRetainedRawTraffic(identifyingOnly + protocolEntry))
    }

    private companion object {
        const val SERIAL_NUMBER_UUID = "00002a25-0000-1000-8000-00805f9b34fb"
        const val SYSTEM_ID_UUID = "00002a23-0000-1000-8000-00805f9b34fb"
    }
}
