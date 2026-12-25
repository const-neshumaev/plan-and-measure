package com.planmeasure.measurements

import android.app.Application
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.planmeasure.R
import com.planmeasure.protocol.DistanceFrame
import com.planmeasure.settings.LastLengthUnitStorage
import com.planmeasure.units.Length
import com.planmeasure.units.LengthInput
import com.planmeasure.units.LengthUnit
import com.planmeasure.units.toCanonicalMillimeters
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Owns the saved measurement lists.
 *
 * This ViewModel knows nothing about GATT: it accepts already decoded frames from the screen
 * that is currently recording. All writes are queued through one [Mutex] so that a burst of
 * measurements cannot reorder or overwrite a recent edit.
 *
 * Every measurement belongs to one list with a single unit (ADR 0009): input is validated in that
 * unit, device readings and stored values are canonical millimeters, and changing the unit only
 * changes how the same values are shown.
 */
class MeasurementsViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = JsonMeasurementListRepository(File(app.filesDir, DATA_DIRECTORY))

    private val lastUnit = LastLengthUnitStorage(app)

    private val persistence = Mutex()

    val lists = repository.lists

    private val _openList = MutableStateFlow<MeasurementList?>(null)
    val openList = _openList.asStateFlow()

    private val _captureState = MutableStateFlow(MeasurementCaptureState())
    val captureState = _captureState.asStateFlow()

    private val _lastAddedMeasurementId = MutableStateFlow<String?>(null)

    /**
     * Measurement added during this editing session, if any.
     *
     * The list screen makes its row stand out so the newest reading is unmistakable. Opening a
     * list clears the marker: after reopening nothing is highlighted until another value arrives.
     * Editing or restoring a value is not an addition and does not move the marker.
     */
    val lastAddedMeasurementId = _lastAddedMeasurementId.asStateFlow()

    private val _loading = MutableStateFlow(true)
    val loading = _loading.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()

    init {
        viewModelScope.launch {
            runCatching { repository.reload() }
                .onFailure { report(R.string.measurement_error_load) }
            _loading.value = false
        }
    }

    fun open(id: String) {
        _lastAddedMeasurementId.value = null
        viewModelScope.launch {
            persistence.withLock {
                val document = runCatching { repository.load(id) }.getOrNull()
                if (document == null) {
                    report(R.string.measurement_error_load)
                } else {
                    _captureState.value = MeasurementCapture.opened(document.measurements.size)
                    _openList.value = document
                }
            }
        }
    }

    fun close() {
        _openList.value = null
        _captureState.value = MeasurementCapture.closed()
        _lastAddedMeasurementId.value = null
    }

    /**
     * Full documents for export, skipping lists that disappeared or cannot be read.
     *
     * The saved-lists screen only holds summaries, so an export of a project or folder has to load
     * the documents it actually prints. A broken list is counted by the export composer rather than
     * blocking the rest of the project.
     */
    suspend fun loadDocuments(ids: Collection<String>): List<MeasurementList> =
        ids.distinct().mapNotNull { id ->
            runCatching { repository.load(id) }.getOrNull()
        }

    /**
     * Creates a list.
     *
     * [open] is false when the list is created from a project: the caller attaches and opens it
     * itself, so the tree stays behind the editor; [onCreated] receives the id to do both.
     */
    fun createList(
        name: String,
        open: Boolean = true,
        onCreated: (String) -> Unit = {},
    ) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val created = persistence.withLock {
                runCatching { repository.create(name, lastUnit.load()) }
                    .onSuccess { created ->
                        if (open) {
                            _captureState.value = MeasurementCapture.opened(0)
                            _lastAddedMeasurementId.value = null
                            _openList.value = created
                        }
                    }
                    .onFailure { report(R.string.measurement_error_create) }
                    .getOrNull()
            }
            if (created != null) onCreated(created.id)
        }
    }

    fun renameOpenList(name: String) {
        val current = _openList.value ?: return
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        commit(current.copy(name = trimmed, updatedAt = System.currentTimeMillis()))
    }

    fun renameList(id: String, name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            persistence.withLock {
                val renamed = runCatching { repository.rename(id, name) }.getOrNull()
                when {
                    renamed == null -> report(R.string.measurement_error_save)
                    _openList.value?.id == id -> _openList.value = renamed
                }
            }
        }
    }

    /**
     * Deletes the list and calls [onDeleted] after the file is gone.
     *
     * The callback lets the project section drop references to the object without teaching the
     * measurement domain about projects (ADR 0017).
     */
    fun deleteList(id: String, onDeleted: () -> Unit = {}) {
        // Stop recording before the delete is queued: a frame arriving in between must not
        // write the document back after the file has been removed.
        if (_openList.value?.id == id) close()
        viewModelScope.launch {
            persistence.withLock {
                runCatching { repository.delete(id) }
                    .onSuccess { onDeleted() }
                    .onFailure { report(R.string.measurement_error_delete) }
            }
        }
    }

    /** Whether a list document exists on disk, even if it cannot be read right now. */
    fun hasDocument(id: String): Boolean = repository.hasDocument(id)

    /** Adds a manually entered value of the open list; the unit is the list's own. */
    fun addMeasurement(valueText: String, comment: String) {
        val current = _openList.value ?: return
        if (MeasurementCapture.isFull(current.measurements.size)) {
            blockAddition()
            return
        }
        val valueMm = LengthInput.normalize(valueText, current.unit) ?: return
        append(
            Measurement(
                id = UUID.randomUUID().toString(),
                valueMm = valueMm,
                comment = comment.trim(),
                createdAt = System.currentTimeMillis(),
                source = MeasurementSource.MANUAL,
            ),
        )
    }

    fun updateMeasurement(id: String, valueText: String, comment: String) {
        val current = _openList.value ?: return
        val measurement = current.measurements.firstOrNull { it.id == id } ?: return
        // An untouched field shows the rounded display form of the exact stored value. Saving it
        // back must not replace the exact value with its rounded form.
        val valueMm = if (valueText.trim() == Length.format(measurement.valueMm, current.unit)) {
            measurement.valueMm
        } else {
            LengthInput.normalize(valueText, current.unit) ?: return
        }
        val updated = current.measurements.map { existing ->
            if (existing.id == id) {
                existing.copy(
                    valueMm = valueMm,
                    comment = comment.trim(),
                )
            } else {
                existing
            }
        }
        commit(current.copy(updatedAt = System.currentTimeMillis(), measurements = updated))
    }

    /** Removes a measurement and returns it so the caller can offer Undo. */
    fun deleteMeasurement(id: String): Measurement? {
        val current = _openList.value ?: return null
        val removed = current.measurements.firstOrNull { it.id == id } ?: return null
        val updated = current.copy(
            updatedAt = System.currentTimeMillis(),
            measurements = current.measurements.filterNot { it.id == id },
        )
        if (_lastAddedMeasurementId.value == id) _lastAddedMeasurementId.value = null
        _captureState.value = MeasurementCapture.deleted(
            _captureState.value,
            updated.measurements.size,
        )
        commit(updated)
        return removed
    }

    fun restoreMeasurement(measurement: Measurement) {
        val current = _openList.value ?: return
        if (current.measurements.any { it.id == measurement.id }) return
        if (MeasurementCapture.isFull(current.measurements.size)) {
            blockAddition()
            return
        }
        val updated = current.copy(
            updatedAt = System.currentTimeMillis(),
            measurements = current.measurements + measurement,
        )
        _captureState.value = MeasurementCapture.added(
            _captureState.value,
            updated.measurements.size,
        )
        commit(updated)
    }

    /** Adds a valid decoded frame to the open list unless recording is paused. */
    fun onRangefinderFrame(frame: DistanceFrame) {
        val capture = _captureState.value
        if (capture.paused) return
        if (_openList.value == null) return
        val valueMm = frame.toCanonicalMillimeters() ?: return
        val measurement = Measurement(
            id = UUID.randomUUID().toString(),
            valueMm = valueMm,
            createdAt = System.currentTimeMillis(),
            source = MeasurementSource.RANGFINDER,
        )
        append(measurement)
    }

    fun setCapturePaused(paused: Boolean) {
        val current = _openList.value ?: return
        _captureState.value = MeasurementCapture.setPaused(
            _captureState.value,
            paused,
            current.measurements.size,
        )
    }

    /** Closes the list-limit dialog; recording stays paused until the list has room again. */
    fun dismissLimitDialog() {
        _captureState.value = MeasurementCapture.dismissLimitDialog(_captureState.value)
    }

    /** Changes the unit of the open list; the stored millimeters are not touched. */
    fun setUnit(unit: LengthUnit) {
        lastUnit.save(unit)
        val current = _openList.value ?: return
        if (current.unit == unit) return
        commit(current.copy(unit = unit, updatedAt = System.currentTimeMillis()))
    }

    private fun append(measurement: Measurement) {
        val current = _openList.value ?: return
        if (MeasurementCapture.isFull(current.measurements.size)) {
            blockAddition()
            return
        }
        val updated = current.copy(
            updatedAt = measurement.createdAt,
            measurements = current.measurements + measurement,
        )
        _lastAddedMeasurementId.value = measurement.id
        _captureState.value = MeasurementCapture.added(
            _captureState.value,
            updated.measurements.size,
        )
        commit(updated)
    }

    private fun blockAddition() {
        _captureState.value = MeasurementCapture.blocked(_captureState.value)
    }

    private fun commit(list: MeasurementList) {
        _openList.value = list
        viewModelScope.launch {
            persistence.withLock {
                runCatching { repository.update(list) }
                    .onFailure { report(R.string.measurement_error_save) }
            }
        }
    }

    private fun report(@StringRes id: Int) {
        _messages.tryEmit(getApplication<Application>().getString(id))
    }

    private companion object {
        const val DATA_DIRECTORY = "measurements"
    }
}
