package com.planmeasure.plans

import android.app.Application
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.planmeasure.R
import com.planmeasure.measurements.MeasurementSource
import com.planmeasure.protocol.DistanceFrame
import com.planmeasure.settings.LastLengthUnitStorage
import com.planmeasure.units.Length
import com.planmeasure.units.LengthInput
import com.planmeasure.units.LengthUnit
import com.planmeasure.units.toPositiveCanonicalMillimeters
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
 * Owns the saved plans and the plan that is currently being drawn.
 *
 * Gestures arrive as raw points with the magnet radius used by the canvas; snapping and editing
 * are delegated to [PlanEditing]. Every change is written immediately, but only once per gesture,
 * not on every pointer move.
 *
 * Undo restores snapshots of the open document. The history is kept in memory only: it starts
 * empty when a plan is opened, so the undo button means "undo the last change of this session".
 *
 * Dimensions are stored on edges and give the plan its scale: the first one declares how many
 * millimeters a grid unit stands for, and the later ones reshape the drawing, see [PlanScale] and
 * ADR 0012. Values are canonical millimeters, and the plan's unit decides how they are shown
 * (ADR 0009).
 */
class PlansViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = JsonPlanRepository(File(app.filesDir, DATA_DIRECTORY))

    private val lastUnit = LastLengthUnitStorage(app)

    private val persistence = Mutex()

    private val undoHistory = ArrayDeque<PlanDocument>()

    val plans = repository.plans

    private val _openPlan = MutableStateFlow<PlanDocument?>(null)
    val openPlan = _openPlan.asStateFlow()

    private val _canUndo = MutableStateFlow(false)
    val canUndo = _canUndo.asStateFlow()

    private val _loading = MutableStateFlow(true)
    val loading = _loading.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()

    init {
        viewModelScope.launch {
            runCatching { repository.reload() }
                .onFailure { report(R.string.plan_error_load) }
            _loading.value = false
        }
    }

    fun open(id: String) {
        viewModelScope.launch {
            persistence.withLock {
                val document = runCatching { repository.load(id) }.getOrNull()
                if (document == null) {
                    report(R.string.plan_error_load)
                } else {
                    resetUndo()
                    // A document written by an older version can have nodes outside the sheet, or a
                    // sheet left oversized after its dimensions changed; opening it is the moment to
                    // bring the sheet up to date.
                    val fitted = PlanEditing.fitWorldToDrawing(document)
                    if (fitted !== document) {
                        val _ = runCatching { repository.update(fitted) }
                    }
                    _openPlan.value = fitted
                }
            }
        }
    }

    fun close() {
        resetUndo()
        _openPlan.value = null
    }

    /**
     * Creates a plan, or opens the new document when [open] is true.
     *
     * [unit] defaults to the last unit the user picked; [content] carries a drawing, for example
     * one converted from a survey. [open] is false when the plan is created from a project: the
     * caller attaches and opens it itself, so the tree stays behind the editor; [onCreated]
     * receives the id to do both.
     */
    fun createPlan(
        name: String,
        unit: LengthUnit? = null,
        content: PlanContent = PlanContent(),
        open: Boolean = true,
        onCreated: (String) -> Unit = {},
    ) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val created = persistence.withLock {
                runCatching { repository.create(name, unit ?: lastUnit.load(), content) }
                    .onSuccess { created ->
                        if (open) {
                            resetUndo()
                            _openPlan.value = created
                        }
                    }
                    .onFailure { report(R.string.plan_error_create) }
                    .getOrNull()
            }
            if (created != null) onCreated(created.id)
        }
    }

    fun renameOpenPlan(name: String) {
        val current = _openPlan.value ?: return
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        commit(
            current.copy(name = trimmed, updatedAt = System.currentTimeMillis()),
            undoable = false,
        )
    }

    fun renamePlan(id: String, name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            persistence.withLock {
                val renamed = runCatching { repository.rename(id, name) }.getOrNull()
                when {
                    renamed == null -> report(R.string.plan_error_save)
                    _openPlan.value?.id == id -> _openPlan.value = renamed
                }
            }
        }
    }

    /**
     * Deletes the plan and calls [onDeleted] after the file is gone.
     *
     * The callback lets the project section drop references to the object without teaching the
     * plan domain about projects (ADR 0017).
     */
    fun deletePlan(id: String, onDeleted: () -> Unit = {}) {
        // Stop editing before the delete is queued: a gesture arriving in between must not write
        // the document back after the file has been removed.
        if (_openPlan.value?.id == id) close()
        viewModelScope.launch {
            persistence.withLock {
                runCatching { repository.delete(id) }
                    .onSuccess { onDeleted() }
                    .onFailure { report(R.string.plan_error_delete) }
            }
        }
    }

    /** Whether a plan document exists on disk, even if it cannot be read right now. */
    fun hasDocument(id: String): Boolean = repository.hasDocument(id)

    /** Applies one drawing gesture; [magnetRadius] is in world units. */
    fun addSegment(from: PlanPoint, to: PlanPoint, magnetRadius: Double) {
        val current = _openPlan.value ?: return
        val updated = PlanEditing.addSegment(current, from, to, magnetRadius, ::newId)
        if (updated === current) return
        commit(updated.copy(updatedAt = System.currentTimeMillis()))
    }

    fun undo() {
        val current = _openPlan.value ?: return
        val previous = undoHistory.removeLastOrNull() ?: return
        _canUndo.value = undoHistory.isNotEmpty()
        // Renaming is not undoable, so only the geometry is rolled back, not the current name.
        commit(
            previous.copy(name = current.name, updatedAt = System.currentTimeMillis()),
            undoable = false,
        )
    }

    /** Applies one node drag; [to] is a raw world point and is snapped by [PlanEditing]. */
    fun moveNode(nodeId: String, to: PlanPoint, magnetRadius: Double) {
        val current = _openPlan.value ?: return
        val updated = PlanEditing.moveNode(current, nodeId, to, magnetRadius, ::newId)
        if (updated === current) return
        commit(updated.copy(updatedAt = System.currentTimeMillis()))
    }

    /**
     * Applies one edge drag; [from] is the grabbed point of the edge and [to] a raw world point.
     * Snapping and validation are delegated to [PlanEditing].
     */
    fun moveEdge(edgeId: String, from: PlanPoint, to: PlanPoint) {
        val current = _openPlan.value ?: return
        val updated = PlanEditing.moveEdge(current, edgeId, from, to)
        if (updated === current) return
        commit(updated.copy(updatedAt = System.currentTimeMillis()))
    }

    fun removeEdge(edgeId: String) {
        val current = _openPlan.value ?: return
        val updated = PlanEditing.removeEdge(current, edgeId, ::newId)
        if (updated === current) return
        commit(updated.copy(updatedAt = System.currentTimeMillis()))
    }

    /** Aligns [edgeId] to [axis] as one undoable change; see [PlanEditing.alignEdge]. */
    fun alignEdge(edgeId: String, axis: PlanAxis) {
        val current = _openPlan.value ?: return
        val updated = PlanEditing.alignEdge(current, edgeId, axis)
        if (updated === current) return
        commit(updated.copy(updatedAt = System.currentTimeMillis()))
    }

    /**
     * Makes the whole sketch rectilinear as one undoable change, see [PlanRectify].
     *
     * Returns the reason when the result would collapse a wall or overlap two walls, so the screen
     * can explain why nothing changed. Returns `null` when the sketch was aligned or was already
     * orthogonal.
     */
    fun rectifySketch(): RectifyProblem? = when (val current = _openPlan.value) {
        null -> null
        else -> when (val result = PlanRectify.rectify(current)) {
            RectifyResult.Unchanged -> null
            is RectifyResult.Failed -> result.problem
            is RectifyResult.Changed -> {
                commit(result.document.copy(updatedAt = System.currentTimeMillis()))
                null
            }
        }
    }

    /**
     * Re-applies every stored dimension as one undoable change, see [PlanScale.fitToDimensions].
     *
     * An unscaled plan converted from a survey gets its scale from the oldest dimension, because
     * asking to fit is an explicit request to use the labels. Dimensions the angles cannot hold
     * stay marked; the message explains why the result may still show `≈`.
     */
    fun fitToDimensions() {
        val current = _openPlan.value ?: return
        applyFit(current, PlanScale.fitToDimensions(current))
    }

    /**
     * Aligns the sketch to the axes and then fits it to the dimensions as one undoable change.
     *
     * Returns the reason when the alignment is refused, in which case the fit is not applied. The
     * screen asks this after the user chooses to align before fitting; doing both in one commit
     * keeps a single undo step for the whole choice.
     */
    fun rectifyAndFitToDimensions(): RectifyProblem? {
        val current = _openPlan.value ?: return null
        val rectified = when (val result = PlanRectify.rectify(current)) {
            RectifyResult.Unchanged -> current
            is RectifyResult.Failed -> return result.problem
            is RectifyResult.Changed -> result.document
        }
        applyFit(current, PlanScale.fitToDimensions(rectified))
        return null
    }

    private fun applyFit(previous: PlanDocument, fitted: PlanDocument) {
        if (fitted === previous) return
        commit(fitted.copy(updatedAt = System.currentTimeMillis()))
        if (PlanScale.mismatchedEdgeIds(fitted).isNotEmpty()) {
            report(R.string.plan_fit_dimensions_remaining)
        }
    }

    /**
     * Inserts a node on [edgeId] at [at], splitting the edge into two independent edges.
     *
     * A dimension is shared between the halves in proportion to their lengths (ADR 0042). The
     * split is a normal undoable change.
     */
    fun splitEdge(edgeId: String, at: PlanPoint) {
        val current = _openPlan.value ?: return
        val updated = PlanEditing.splitEdge(current, edgeId, at, ::newId)
        if (updated === current) return
        commit(updated.copy(updatedAt = System.currentTimeMillis()))
    }

    /**
     * Joins the two edges meeting at [nodeId] into one when they form a straight line.
     *
     * The change is one undo step. A node that cannot be merged reports why instead of leaving the
     * user wondering whether the long press was noticed.
     */
    fun mergeEdgesAtNode(nodeId: String) {
        val current = _openPlan.value ?: return
        val updated = PlanEditing.mergeEdgesAtNode(current, nodeId)
        if (updated === current) {
            report(R.string.plan_merge_refused)
            return
        }
        commit(updated.copy(updatedAt = System.currentTimeMillis()))
    }

    /**
     * Saves a manually entered dimension on [edgeId].
     *
     * The text is validated and canonicalized in the plan's unit by [LengthInput]. An empty text
     * removes the dimension, so clearing the field works like forgetting a measurement; a non-empty
     * but unreadable value is ignored, so a card dismissed with a half-typed value keeps the
     * previous dimension.
     */
    fun setEdgeDimension(edgeId: String, valueText: String) {
        val current = _openPlan.value ?: return
        val existing = current.edges.firstOrNull { it.id == edgeId }?.dimension
        if (valueText.isBlank()) {
            if (existing == null) return
            removeEdgeDimension(edgeId)
            return
        }
        // An untouched card shows the rounded display form of the exact stored value. Closing it
        // must not replace the exact value with its rounded form.
        val valueMm = when {
            existing != null && valueText.trim() == Length.format(existing.valueMm, current.unit) ->
                existing.valueMm
            else -> LengthInput.normalize(valueText, current.unit) ?: return
        }
        applyDimension(edgeId, valueMm, MeasurementSource.MANUAL)
    }

    /**
     * Writes a decoded rangefinder reading into the dimension of [edgeId].
     *
     * The caller passes only the edge whose editor is open, so readings never land on a wall the
     * user is not looking at. Invalid frames and zero readings are dropped: a wall length must be
     * positive.
     *
     * Returns `true` when the reading became the value of the wall, so the screen can close the
     * card: a measurement is complete when the device sends it, and an unchanged value still counts
     * because the wall already holds it.
     */
    fun onRangefinderFrame(edgeId: String, frame: DistanceFrame): Boolean {
        val valueMm = frame.toPositiveCanonicalMillimeters() ?: return false
        applyDimension(edgeId, valueMm, MeasurementSource.RANGFINDER)
        return true
    }

    /** Changes the unit of the open plan; the stored millimeters are not touched. */
    fun setUnit(unit: LengthUnit) {
        lastUnit.save(unit)
        val current = _openPlan.value ?: return
        if (current.unit == unit) return
        commit(current.copy(unit = unit, updatedAt = System.currentTimeMillis()))
    }

    /**
     * Saves a named calculation of the open plan.
     *
     * The calculation stores what to measure, not the number: [PlanMeasurements] derives the value
     * from the current geometry, so later edits update the result (ADR 0020). Invalid selections are
     * ignored here as a safety net; the editor already keeps the save action disabled for them.
     */
    fun saveCalculation(
        name: String,
        kind: PlanCalculationKind,
        edgeIds: Collection<String> = emptyList(),
        subtractHoles: Boolean = true,
        comment: String = "",
    ) {
        val current = _openPlan.value ?: return
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val requested = edgeIds.distinct()
        if (requested.isEmpty()) return
        val calculation = when (kind) {
            PlanCalculationKind.AREA -> {
                // The loop is resolved from the edges, so this also accepts a shape assembled from
                // several open contours; a broken or branching set is refused.
                val measurement = PlanMeasurements.measureArea(current, requested, subtractHoles)
                if (measurement == null || measurement.netAreaSquareMillimeters < 0.0) return
                PlanCalculation(
                    id = newId(),
                    name = trimmed,
                    kind = kind,
                    edgeIds = requested,
                    subtractHoles = subtractHoles,
                    createdAt = System.currentTimeMillis(),
                    comment = comment.trim(),
                )
            }
            PlanCalculationKind.LENGTH -> {
                val existing = current.edges.map { it.id }.toSet()
                if (requested.any { it !in existing }) return
                PlanCalculation(
                    id = newId(),
                    name = trimmed,
                    kind = kind,
                    edgeIds = requested,
                    createdAt = System.currentTimeMillis(),
                    comment = comment.trim(),
                )
            }
        }
        commit(
            current.copy(
                schemaVersion = PLAN_SCHEMA_VERSION,
                calculations = current.calculations + calculation,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    fun renameCalculation(id: String, name: String) {
        val current = _openPlan.value ?: return
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        var changed = false
        val calculations = current.calculations.map { calculation ->
            if (calculation.id != id || calculation.name == trimmed) {
                calculation
            } else {
                changed = true
                calculation.copy(name = trimmed)
            }
        }
        if (!changed) return
        commit(
            current.copy(
                schemaVersion = PLAN_SCHEMA_VERSION,
                calculations = calculations,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    fun setCalculationComment(id: String, comment: String) {
        val current = _openPlan.value ?: return
        val trimmed = comment.trim()
        var changed = false
        val calculations = current.calculations.map { calculation ->
            if (calculation.id != id || calculation.comment == trimmed) {
                calculation
            } else {
                changed = true
                calculation.copy(comment = trimmed)
            }
        }
        if (!changed) return
        commit(
            current.copy(
                schemaVersion = PLAN_SCHEMA_VERSION,
                calculations = calculations,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    fun deleteCalculation(id: String) {
        val current = _openPlan.value ?: return
        if (current.calculations.none { it.id == id }) return
        commit(
            current.copy(
                schemaVersion = PLAN_SCHEMA_VERSION,
                calculations = current.calculations.filterNot { it.id == id },
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    /** Removes the dimension of [edgeId] and keeps the edge itself. */
    fun removeEdgeDimension(edgeId: String) {
        val current = _openPlan.value ?: return
        val updated = PlanEditing.removeDimension(current, edgeId)
        if (updated === current) return
        commit(updated.copy(updatedAt = System.currentTimeMillis()))
    }

    fun clearDrawing() {
        val current = _openPlan.value ?: return
        if (!current.hasDrawing) return
        commit(
            PlanEditing.clearDrawing(current)
                .copy(updatedAt = System.currentTimeMillis()),
        )
    }

    private fun newId(): String = UUID.randomUUID().toString()

    /**
     * Writes a dimension unless the edge already carries this value.
     *
     * Closing a card without edits, or pointing the device at one wall repeatedly, must not rewrite
     * the dimension: every write is an undo step and a file update. The source is ignored on
     * purpose, otherwise merely dismissing a card would turn a rangefinder reading into a manual
     * one.
     */
    private fun applyDimension(
        edgeId: String,
        valueMm: String,
        source: MeasurementSource,
    ) {
        val current = _openPlan.value ?: return
        val edge = current.edges.firstOrNull { it.id == edgeId } ?: return
        val existing = edge.dimension
        if (existing != null && existing.valueMm == valueMm) return
        val now = System.currentTimeMillis()
        val updated = PlanEditing.setDimension(
            document = current,
            edgeId = edgeId,
            dimension = PlanDimension(
                valueMm = valueMm,
                source = source,
                updatedAt = now,
            ),
        )
        if (updated === current) return
        commit(updated.copy(updatedAt = now))
    }

    private fun commit(plan: PlanDocument, undoable: Boolean = true) {
        val previous = _openPlan.value
        if (undoable && previous != null && previous != plan) rememberUndo(previous)
        _openPlan.value = plan
        viewModelScope.launch {
            persistence.withLock {
                runCatching { repository.update(plan) }
                    .onFailure { report(R.string.plan_error_save) }
            }
        }
    }

    private fun rememberUndo(document: PlanDocument) {
        undoHistory.addLast(document)
        while (undoHistory.size > UNDO_LIMIT) undoHistory.removeFirst()
        _canUndo.value = true
    }

    private fun resetUndo() {
        undoHistory.clear()
        _canUndo.value = false
    }

    private fun report(@StringRes id: Int) {
        _messages.tryEmit(getApplication<Application>().getString(id))
    }

    private companion object {
        const val DATA_DIRECTORY = "plans"
        const val UNDO_LIMIT = 50
    }
}
