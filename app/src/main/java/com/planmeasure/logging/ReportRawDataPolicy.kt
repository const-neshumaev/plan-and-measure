package com.planmeasure.logging

import java.util.Locale

/**
 * Selects raw payloads that must not leave the device in a BLE Lab report.
 *
 * Text fields are redacted by [LogSanitizer]. Raw protocol bytes are kept as evidence, except
 * values of characteristics that uniquely identify the device (ADR 0056).
 */
object ReportRawDataPolicy {

    /** Placeholder used instead of an identifying characteristic's raw hex and ASCII value. */
    const val OMITTED_RAW = "<omitted: identifying characteristic>"

    private val identifyingCharacteristics = setOf(
        "00002a25-0000-1000-8000-00805f9b34fb", // Serial Number
        "00002a23-0000-1000-8000-00805f9b34fb", // System ID
    )

    /** Returns true when raw bytes of [characteristicUuid] must be replaced in the report. */
    fun omitsRawValue(characteristicUuid: String?): Boolean {
        val normalized = characteristicUuid?.lowercase(Locale.US) ?: return false
        return normalized in identifyingCharacteristics
    }

    /** Returns true when the report will contain raw traffic beyond omitted identifying values. */
    fun hasRetainedRawTraffic(entries: List<LogEntry>): Boolean =
        entries.any { !it.hex.isNullOrEmpty() && !omitsRawValue(it.characteristicUuid) }
}
