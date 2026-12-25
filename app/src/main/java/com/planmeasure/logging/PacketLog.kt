package com.planmeasure.logging

import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class LogKind {
    SYSTEM,
    GATT,
    READ,
    WRITE,
    NOTIFY,
    MARKER,
    ERROR,
}

/**
 * One line of the research log.
 *
 * The payload is stored as pre-formatted hex and ASCII strings so that entries stay
 * immutable, comparable and cheap to render in Compose. [characteristicUuid] lets the
 * report exporter apply raw-data rules without parsing the display label.
 */
data class LogEntry(
    val seq: Long,
    val clock: String,
    val elapsedMs: Long,
    val kind: LogKind,
    val source: String,
    val message: String,
    val size: Int = 0,
    val hex: String? = null,
    val ascii: String? = null,
    val characteristicUuid: String? = null,
)

/** Immutable result of one finished research session. */
data class ResearchLogSnapshot(
    val entries: List<LogEntry>,
    val droppedEntries: Int,
    val startedAt: Long,
    val endedAt: Long,
)

/**
 * In-memory append-only log of the BLE exchange during one research experiment.
 *
 * The log is inert outside an explicit experiment: [add] returns immediately until
 * [startSession] is called and stops again after [finishSession]. Nothing is written to
 * disk here; the finished report is produced by the export layer (ADR 0052).
 *
 * Entries are capped by count and by approximate size. When the buffer overflows, the
 * oldest records are dropped and [droppedEntries] makes the loss visible in the report.
 */
class PacketLog {

    private val lock = Any()
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    private val _droppedEntries = MutableStateFlow(0)
    val droppedEntries: StateFlow<Int> = _droppedEntries.asStateFlow()

    private var recording = false
    private var nextSeq = 1L
    private var bufferBytes = 0L
    private var sessionStartedAt = 0L
    private var sessionStartRealtimeMs = 0L

    val isRecording: Boolean
        get() = synchronized(lock) { recording }

    /** Starts a new session and discards the previous buffer. */
    fun startSession(startedAt: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            _entries.value = emptyList()
            _droppedEntries.value = 0
            nextSeq = 1
            bufferBytes = 0
            recording = true
            sessionStartedAt = startedAt
            sessionStartRealtimeMs = SystemClock.elapsedRealtime()
        }
    }

    /** Stops recording and returns the retained records; the buffer stays readable. */
    fun finishSession(): ResearchLogSnapshot = synchronized(lock) {
        recording = false
        ResearchLogSnapshot(
            entries = _entries.value,
            droppedEntries = _droppedEntries.value,
            startedAt = sessionStartedAt,
            endedAt = System.currentTimeMillis(),
        )
    }

    /** Stops recording and forgets everything, e.g. when the user cancels an experiment. */
    fun discardSession() {
        synchronized(lock) {
            recording = false
            _entries.value = emptyList()
            _droppedEntries.value = 0
            bufferBytes = 0
        }
    }

    fun add(
        kind: LogKind,
        source: String,
        message: String,
        data: ByteArray? = null,
        characteristicUuid: UUID? = null,
    ) {
        synchronized(lock) {
            if (!recording) return

            val entry = LogEntry(
                seq = nextSeq++,
                clock = timeFormat.format(Date(System.currentTimeMillis())),
                elapsedMs = SystemClock.elapsedRealtime() - sessionStartRealtimeMs,
                kind = kind,
                source = source,
                message = LogSanitizer.redact(message),
                size = data?.size ?: 0,
                hex = data?.let { Hex.encode(it) },
                ascii = data?.let { Hex.encodeAscii(it) },
                characteristicUuid = characteristicUuid?.toString(),
            )
            bufferBytes += entrySize(entry)

            val updated = ArrayList<LogEntry>(_entries.value.size + 1)
            updated.addAll(_entries.value)
            updated.add(entry)

            var dropped = _droppedEntries.value
            while (updated.size > MAX_ENTRIES || bufferBytes > MAX_BYTES) {
                val removed = updated.removeAt(0)
                bufferBytes -= entrySize(removed)
                dropped++
            }

            _entries.value = updated
            _droppedEntries.value = dropped
        }
    }

    fun marker(text: String) = add(LogKind.MARKER, "MARKER", text)

    private fun entrySize(entry: LogEntry): Long =
        entry.message.length.toLong() * 2 +
            (entry.hex?.length ?: 0) +
            (entry.ascii?.length ?: 0) +
            ENTRY_OVERHEAD_BYTES

    private companion object {
        const val MAX_ENTRIES = 5_000
        const val MAX_BYTES = 5L * 1024 * 1024
        const val ENTRY_OVERHEAD_BYTES = 64L
    }
}
