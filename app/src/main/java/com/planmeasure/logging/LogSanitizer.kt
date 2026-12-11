package com.planmeasure.logging

/**
 * Removes identifiers that must never leave the device in a research report.
 *
 * Bluetooth addresses can slip in through platform exception messages, so every log message
 * passes through [redact] before it is stored (ADR 0052).
 */
object LogSanitizer {

    private val MAC_ADDRESS = Regex("(?i)(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}")

    /** Replaces Bluetooth MAC addresses with a neutral token; UUIDs are left intact. */
    fun redact(text: String): String = MAC_ADDRESS.replace(text, "<device>")
}
