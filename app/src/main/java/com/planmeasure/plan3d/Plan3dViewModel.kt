package com.planmeasure.plan3d

import android.app.Application
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.planmeasure.R
import com.planmeasure.measurements.MeasurementSource
import com.planmeasure.plans.PlanAxis
import com.planmeasure.plans.PlanDimension
import com.planmeasure.plans.PlanDocument
import com.planmeasure.plans.PlanEdgeMergeEvent
import com.planmeasure.plans.PlanEdgeSplitEvent
import com.planmeasure.plans.PlanEditing
import com.planmeasure.plans.PlanPoint
import com.planmeasure.plans.PlanRectify
import com.planmeasure.plans.PlanScale
import com.planmeasure.plans.RectifyProblem
import com.planmeasure.plans.RectifyResult
import com.planmeasure.protocol.DistanceFrame
import com.planmeasure.settings.LastLengthUnitStorage
import com.planmeasure.units.Length
import com.planmeasure.units.LengthInput
import com.planmeasure.units.LengthUnit
import com.planmeasure.units.toCanonicalMillimeters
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
 * Owns saved 3D plans and the one being edited.
 *
 * The base drawing is a complete [PlanDocument] and is edited with the same pure functions as a
 * normal plan; openings, the height and the calculations are layered on top. Every change is
 * written immediately and one gesture is one undo step. The model is a single-height shell: there
 * are no sloped surfaces or per-wall heights by design (ADR 0030).
 */
class Plan3dViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = JsonPlan3dRepository(File(app.filesDir, DATA_DIRECTORY))

    private val lastUnit = LastLengthUnitStorage(app)

    private val persistence = Mutex()

    private val undoHistory = ArrayDeque<Plan3dDocument>()

    val plans = repository.plans

    private val _openPlan = MutableStateFlow<Plan3dDocument?>(null)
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
                .onFailure { report(R.string.plan3d_error_load) }
            _loading.value = false
        }
    }

    fun open(id: String) {
        viewModelScope.launch {
            persistence.withLock {
                val document = runCatching { repository.load(id) }.getOrNull()
                if (document == null) {
                    report(R.string.plan3d_error_load)
                } else {
                    resetUndo()
                    // The base can have been written by an older plan version with an oversized
                    // sheet; opening the 3D plan is the moment to repair it, as for a plain plan.
                    val fittedBase = PlanEditing.fitWorldToDrawing(document.base)
                    val fitted = if (fittedBase !== document.base) {
                        document.copy(base = fittedBase)
                            .also { val _ = runCatching { repository.update(it) } }
                    } else {
                        document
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
     * Creates a 3D plan from scratch or from a copy of [source].
     *
     * The source is copied, not referenced: later edits of the original plan never reshape the
     * model (ADR 0030). The copy keeps the scale and the dimensions of the source.
     */
    fun create(
        name: String,
        unit: LengthUnit? = null,
        source: PlanDocument? = null,
        open: Boolean = true,
        onCreated: (String) -> Unit = {},
    ) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val base = newBase(trimmed, unit ?: lastUnit.load(), source)
            val now = System.currentTimeMillis()
            val document = Plan3dDocument(
                id = newId(),
                name = trimmed,
                createdAt = now,
                updatedAt = now,
                base = base,
            )
            val created = persistence.withLock {
                runCatching { repository.create(document) }
                    .onSuccess {
                        if (open) {
                            resetUndo()
                            _openPlan.value = it
                        }
                    }
                    .onFailure { report(R.string.plan3d_error_create) }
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
            current.copy(
                name = trimmed,
                base = current.base.copy(name = trimmed),
                updatedAt = System.currentTimeMillis(),
            ),
            undoable = false,
        )
    }

    fun renamePlan(id: String, name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            persistence.withLock {
                val renamed = runCatching { repository.rename(id, name) }.getOrNull()
                when {
                    renamed == null -> report(R.string.plan3d_error_save)
                    _openPlan.value?.id == id -> _openPlan.value = renamed
                }
            }
        }
    }

    /** Deletes the document; [onDeleted] lets the caller clean project references (ADR 0017). */
    fun deletePlan(id: String, onDeleted: () -> Unit = {}) {
        if (_openPlan.value?.id == id) close()
        viewModelScope.launch {
            persistence.withLock {
                runCatching { repository.delete(id) }
                    .onSuccess { onDeleted() }
                    .onFailure { report(R.string.plan3d_error_delete) }
            }
        }
    }

    fun hasDocument(id: String): Boolean = repository.hasDocument(id)

    fun undo() {
        val current = _openPlan.value ?: return
        val previous = undoHistory.removeLastOrNull() ?: return
        _canUndo.value = undoHistory.isNotEmpty()
        commit(
            previous.copy(
                name = current.name,
                base = previous.base.copy(name = current.name),
                updatedAt = System.currentTimeMillis(),
            ),
            undoable = false,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Height

    /** Sets the height from a manually entered value; blank or invalid input is ignored. */
    fun setHeight(valueText: String) {
        val current = _openPlan.value ?: return
        val existing = current.heightMm
        val valueMm = when {
            existing != null && valueText.trim() == Length.format(existing, current.unit) -> existing
            else -> LengthInput.normalize(valueText, current.unit) ?: return
        }
        applyHeight(valueMm)
    }

    /** Writes a decoded rangefinder reading as the height; returns `true` when it was accepted. */
    fun setHeightFromFrame(frame: DistanceFrame): Boolean {
        val current = _openPlan.value ?: return false
        val valueMm = frame.toPositiveCanonicalMillimeters() ?: return false
        applyHeight(valueMm)
        return true
    }

    fun clearHeight() {
        val current = _openPlan.value ?: return
        if (current.heightMm == null) return
        commit(current.copy(heightMm = null, updatedAt = System.currentTimeMillis()))
    }

    private fun applyHeight(valueMm: String) {
        val current = _openPlan.value ?: return
        if (current.heightMm == valueMm) return
        commit(current.copy(heightMm = valueMm, updatedAt = System.currentTimeMillis()))
    }

    // ---------------------------------------------------------------------------------------------
    // Base plan

    fun addBaseSegment(from: PlanPoint, to: PlanPoint, magnetRadius: Double) {
        val current = _openPlan.value ?: return
        val result = PlanEditing.addSegmentDetailed(current.base, from, to, magnetRadius, ::newId)
        if (result.document === current.base) return
        applyBaseSplits(current, result.document, result.splits)
    }

    fun moveBaseNode(nodeId: String, to: PlanPoint, magnetRadius: Double) {
        val current = _openPlan.value ?: return
        val result = PlanEditing.moveNodeDetailed(current.base, nodeId, to, magnetRadius, ::newId)
        if (result.document === current.base) return
        applyBaseSplits(current, result.document, result.splits)
    }

    fun moveBaseEdge(edgeId: String, from: PlanPoint, to: PlanPoint) {
        val current = _openPlan.value ?: return
        commitBase(PlanEditing.moveEdge(current.base, edgeId, from, to))
    }

    /**
     * Removes the wall and every opening on it; the caller confirms the loss first.
     *
     * Deleting the last branch of a T junction also merges the two halves of the straight wall it
     * was attached to. Their openings move to the merged wall and keep their position (ADR 0046).
     */
    fun removeBaseEdge(edgeId: String) {
        val current = _openPlan.value ?: return
        val result = PlanEditing.removeEdgeDetailed(current.base, edgeId, ::newId)
        if (result.document === current.base) return
        val remainingOpenings = current.openings.filterNot { it.edgeId == edgeId }
        when (val anchored = applyBaseMerges(remainingOpenings, current.calculations, result.merges)) {
            is BaseAnchor.Applied -> {
                val now = System.currentTimeMillis()
                commit(
                    current.copy(
                        base = result.document.copy(updatedAt = now),
                        openings = anchored.openings,
                        calculations = anchored.calculations,
                        updatedAt = now,
                    ),
                )
            }

            BaseAnchor.NoScale -> report(R.string.plan3d_error_anchor_openings)
        }
    }

    /**
     * Splits the wall. An opening may stay on either half, but the split point must not cross one.
     *
     * The first half keeps the edge id and the second gets a new one. An opening beyond the split
     * moves to the second half and loses the split distance from its offset, so it keeps the same
     * place on the wall (ADR 0046). A split through an opening is refused, because moving the
     * opening to one half would silently change what its measured width belongs to.
     */
    fun splitBaseEdge(edgeId: String, at: PlanPoint) {
        val current = _openPlan.value ?: return
        val result = PlanEditing.splitEdgeDetailed(current.base, edgeId, at, ::newId)
        if (result.document === current.base) return
        applyBaseSplits(current, result.document, result.splits)
    }

    /**
     * Joins the two base edges meeting at [nodeId] when that keeps the model measurable and its
     * openings attached.
     *
     * Openings of the removed half move to the merged wall and keep their absolute position. A
     * raised model still needs a scale: merging a measured half with an unmeasured one drops the
     * dimension, and if it was the only one the walls would collapse. Refusals are reported instead
     * of changing the model silently.
     */
    fun mergeBaseEdges(nodeId: String) {
        val current = _openPlan.value ?: return
        val candidate = PlanEditing.mergeCandidate(current.base, nodeId)
        if (candidate == null) {
            report(R.string.plan3d_error_merge_refused)
            return
        }
        val updated = PlanEditing.mergeEdgesAtNode(current.base, nodeId)
        if (updated === current.base) return
        if (current.isRaised && updated.mmPerUnit == null) {
            report(R.string.plan3d_error_merge_scale)
            return
        }
        val merge = PlanEdgeMergeEvent(
            keptEdgeId = candidate.keptEdgeId,
            removedEdgeId = candidate.removedEdgeId,
            keptLengthMm = Plan3dGeometry.edgeLengthMm(current, candidate.keptEdgeId),
        )
        when (val anchored = applyBaseMerges(current.openings, current.calculations, listOf(merge))) {
            is BaseAnchor.Applied -> {
                val now = System.currentTimeMillis()
                commit(
                    current.copy(
                        base = updated.copy(updatedAt = now),
                        openings = anchored.openings,
                        calculations = anchored.calculations,
                        updatedAt = now,
                    ),
                )
            }

            BaseAnchor.NoScale -> report(R.string.plan3d_error_anchor_openings)
        }
    }

    fun alignBaseEdge(edgeId: String, axis: PlanAxis) {
        val current = _openPlan.value ?: return
        commitBase(PlanEditing.alignEdge(current.base, edgeId, axis))
    }

    fun rectifyBase(): RectifyProblem? {
        val current = _openPlan.value ?: return null
        return when (val result = PlanRectify.rectify(current.base)) {
            is RectifyResult.Changed -> {
                commitBase(result.document)
                null
            }

            is RectifyResult.Failed -> result.problem
            RectifyResult.Unchanged -> null
        }
    }

    fun fitBaseToDimensions() {
        val current = _openPlan.value ?: return
        commitBase(PlanScale.fitToDimensions(current.base))
    }

    fun setBaseEdgeDimension(edgeId: String, valueText: String) {
        val current = _openPlan.value ?: return
        val existing = current.base.edges.firstOrNull { it.id == edgeId }?.dimension
        val valueMm = when {
            existing != null && valueText.trim() == Length.format(existing.valueMm, current.unit) ->
                existing.valueMm
            else -> LengthInput.normalize(valueText, current.unit) ?: return
        }
        applyBaseDimension(edgeId, valueMm, MeasurementSource.MANUAL)
    }

    fun removeBaseEdgeDimension(edgeId: String) {
        val current = _openPlan.value ?: return
        commitBase(PlanEditing.removeDimension(current.base, edgeId))
    }

    /** Writes a rangefinder reading into a base wall dimension, see ADR 0008. */
    fun onBaseRangefinderFrame(edgeId: String, frame: DistanceFrame): Boolean {
        val valueMm = frame.toPositiveCanonicalMillimeters() ?: return false
        applyBaseDimension(edgeId, valueMm, MeasurementSource.RANGFINDER)
        return true
    }

    fun setUnit(unit: LengthUnit) {
        lastUnit.save(unit)
        val current = _openPlan.value ?: return
        if (current.unit == unit) return
        commit(
            current.copy(
                base = current.base.copy(unit = unit, updatedAt = System.currentTimeMillis()),
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    fun clearBase() {
        val current = _openPlan.value ?: return
        if (!current.base.hasDrawing && current.openings.isEmpty() && current.calculations.isEmpty()) {
            return
        }
        commit(
            current.copy(
                base = PlanEditing.clearDrawing(current.base)
                    .copy(updatedAt = System.currentTimeMillis()),
                openings = emptyList(),
                calculations = emptyList(),
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    fun openingsOnEdge(edgeId: String): Int =
        _openPlan.value?.openings?.count { it.edgeId == edgeId } ?: 0

    // ---------------------------------------------------------------------------------------------
    // Openings

    fun addOpening(edgeId: String, kind: Plan3dOpeningKind): String? {
        val current = _openPlan.value ?: return null
        val face = Plan3dGeometry.face(current, edgeId) ?: return null
        val opening = Plan3dGeometry.defaultOpening(face, kind, newId())
        return addOpening(
            edgeId = edgeId,
            kind = kind,
            box = Plan3dOpeningBox(
                offsetMm = opening.offsetMm.toDoubleOrNull() ?: 0.0,
                bottomMm = opening.bottomMm.toDoubleOrNull() ?: 0.0,
                widthMm = opening.widthMm.toDoubleOrNull() ?: 0.0,
                heightMm = opening.heightMm.toDoubleOrNull() ?: 0.0,
            ),
        )
    }

    /**
     * Creates an opening drawn or placed with a gesture; returns its id, or `null` when the box is
     * unusable. The canvas has already clamped and snapped the box, so an opening that does not fit
     * its wall is stored and marked rather than silently dropped, like a typed one.
     */
    fun addOpening(
        edgeId: String,
        kind: Plan3dOpeningKind,
        box: Plan3dOpeningBox,
    ): String? {
        val current = _openPlan.value ?: return null
        if (!isUsable(box)) return null
        val opening = Plan3dOpening(
            id = newId(),
            edgeId = edgeId,
            kind = kind,
            offsetMm = Plan3dGeometry.canonicalMillimeters(box.offsetMm),
            bottomMm = Plan3dGeometry.canonicalMillimeters(box.bottomMm),
            widthMm = Plan3dGeometry.canonicalMillimeters(box.widthMm),
            heightMm = Plan3dGeometry.canonicalMillimeters(box.heightMm),
        )
        commit(
            current.copy(
                openings = current.openings + opening,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        return opening.id
    }

    /**
     * Writes the rectangle reached by a gesture, as one undoable change.
     *
     * Kind, comment and the measured values stay. Unlike the card, the gesture cannot produce a
     * non-positive size, so a rejected box means a programming error rather than user input.
     */
    fun updateOpeningGeometry(id: String, box: Plan3dOpeningBox): Boolean {
        val current = _openPlan.value ?: return false
        if (!isUsable(box)) return false
        val existing = current.openings.firstOrNull { it.id == id } ?: return false
        val updated = existing.copy(
            offsetMm = Plan3dGeometry.canonicalMillimeters(box.offsetMm),
            bottomMm = Plan3dGeometry.canonicalMillimeters(box.bottomMm),
            widthMm = Plan3dGeometry.canonicalMillimeters(box.widthMm),
            heightMm = Plan3dGeometry.canonicalMillimeters(box.heightMm),
        )
        if (updated == existing) return true
        commit(
            current.copy(
                openings = current.openings.map { if (it.id == id) updated else it },
                updatedAt = System.currentTimeMillis(),
            ),
        )
        return true
    }

    private fun isUsable(box: Plan3dOpeningBox): Boolean =
        box.offsetMm.isFinite() && box.offsetMm >= 0.0 &&
            box.bottomMm.isFinite() && box.bottomMm >= 0.0 &&
            box.widthMm.isFinite() && box.widthMm > 0.0 &&
            box.heightMm.isFinite() && box.heightMm > 0.0

    /**
     * Writes one measured side or one binding of an opening, as one undoable change (ADR 0037).
     *
     * An empty text for a measured side forgets its measurement, so clearing the card field works
     * like clearing a plan dimension. Returns `false` when a non-empty text is not a usable length;
     * an unreadable value is ignored, exactly like an unreadable wall length on a plan.
     */
    fun setOpeningDimension(
        id: String,
        dimension: Plan3dOpeningDimension,
        valueText: String,
    ): Boolean {
        val current = _openPlan.value ?: return false
        if (valueText.isBlank() && dimension.isSide) {
            val opening = current.openings.firstOrNull { it.id == id } ?: return false
            if (Plan3dOpeningDimensions.stored(opening, dimension) == null) return false
            removeOpeningDimension(id, dimension)
            return true
        }
        val valueMm = if (dimension.isSide) {
            LengthInput.normalize(valueText, current.unit)
        } else {
            LengthInput.normalizeNonNegative(valueText, current.unit)
        } ?: return false
        return applyOpeningDimension(id, dimension, valueMm)
    }

    /** Writes a rangefinder reading into a side or a binding of an opening, see ADR 0008. */
    fun onOpeningRangefinderFrame(
        id: String,
        dimension: Plan3dOpeningDimension,
        frame: DistanceFrame,
    ): Boolean {
        val valueMm = if (dimension.isSide) {
            frame.toPositiveCanonicalMillimeters()
        } else {
            frame.toCanonicalMillimeters()
        } ?: return false
        return applyOpeningDimension(id, dimension, valueMm)
    }

    /** Forgets one side measurement; the label then shows the size of the rectangle again. */
    fun removeOpeningDimension(id: String, dimension: Plan3dOpeningDimension) {
        val current = _openPlan.value ?: return
        val opening = current.openings.firstOrNull { it.id == id } ?: return
        val updated = Plan3dOpeningDimensions.withoutDimension(opening, dimension)
        if (updated == opening) return
        commit(
            current.copy(
                openings = current.openings.map { if (it.id == id) updated else it },
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    private fun applyOpeningDimension(
        id: String,
        dimension: Plan3dOpeningDimension,
        valueMm: String,
    ): Boolean {
        val current = _openPlan.value ?: return false
        val opening = current.openings.firstOrNull { it.id == id } ?: return false
        val updated = when {
            dimension.isSide -> {
                val stored = Plan3dOpeningDimensions.stored(opening, dimension)
                if (stored != null && stored.valueMm.toDoubleOrNull() == valueMm.toDoubleOrNull()) {
                    return true
                }
                Plan3dOpeningDimensions.withDimension(
                    opening = opening,
                    dimension = dimension,
                    valueMm = valueMm,
                    updatedAt = nextSideTimestamp(opening),
                )
            }

            dimension == Plan3dOpeningDimension.OFFSET -> {
                val current = opening.offsetMm.toDoubleOrNull()
                if (current != null && current == valueMm.toDoubleOrNull()) return true
                opening.copy(offsetMm = valueMm)
            }

            dimension == Plan3dOpeningDimension.SILL -> {
                val current = opening.bottomMm.toDoubleOrNull()
                if (current != null && current == valueMm.toDoubleOrNull()) return true
                opening.copy(bottomMm = valueMm)
            }

            else -> return false
        }
        if (updated == opening) return true
        commit(
            current.copy(
                openings = current.openings.map { if (it.id == id) updated else it },
                updatedAt = System.currentTimeMillis(),
            ),
        )
        return true
    }

    /**
     * Rewrites an opening from the values dialog.
     *
     * [sideValuesMm] holds canonical millimeters for the measured sides and `null` for a side the
     * user left empty, which forgets its measurement. Entering a value equal to the drawn side
     * still stores a measurement, because the user explicitly typed it (ADR 0049).
     */
    fun updateOpening(
        id: String,
        kind: Plan3dOpeningKind,
        offsetMm: String,
        sillMm: String,
        sideValuesMm: Map<Plan3dOpeningDimension, String?>,
        comment: String = "",
    ): Boolean {
        val current = _openPlan.value ?: return false
        val opening = current.openings.firstOrNull { it.id == id } ?: return false
        val face = Plan3dGeometry.face(current, opening.edgeId) ?: return false
        val rect = Plan3dGeometry.rect(opening, face.lengthMm, face.heightMm)
        val fitted = Plan3dOpeningDimensions.withChanges(
            opening = opening,
            rect = rect,
            valuesMm = sideValuesMm,
            updatedAt = nextSideTimestamp(opening),
        )
        val updated = fitted.copy(
            kind = kind,
            offsetMm = offsetMm,
            bottomMm = sillMm,
            comment = comment.trim(),
        )
        if (updated == opening) return true
        commit(
            current.copy(
                openings = current.openings.map { if (it.id == id) updated else it },
                updatedAt = System.currentTimeMillis(),
            ),
        )
        return true
    }

    /** A timestamp newer than every stored side, so a fresh measurement is never the oldest one. */
    private fun nextSideTimestamp(opening: Plan3dOpening): Long {
        val latest = listOf(
            opening.sides.top,
            opening.sides.bottom,
            opening.sides.left,
            opening.sides.right,
        ).filterNotNull().maxOfOrNull { it.updatedAt } ?: 0L
        return maxOf(System.currentTimeMillis(), latest + 1)
    }

    fun removeOpening(id: String) {
        val current = _openPlan.value ?: return
        if (current.openings.none { it.id == id }) return
        commit(
            current.copy(
                openings = current.openings.filterNot { it.id == id },
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Calculations

    fun saveCalculation(
        name: String,
        kind: Plan3dCalculationKind,
        edgeIds: Collection<String> = emptyList(),
        subtractOpenings: Boolean = true,
        comment: String = "",
    ): Boolean {
        val current = _openPlan.value ?: return false
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return false
        val existingEdges = Plan3dGeometry.faces(current).map { it.edgeId }.toSet()
        val requested = edgeIds.distinct().filter { it in existingEdges }
        val calculation = Plan3dCalculation(
            id = newId(),
            name = trimmed,
            kind = kind,
            edgeIds = requested,
            subtractOpenings = subtractOpenings,
            createdAt = System.currentTimeMillis(),
            comment = comment.trim(),
        )
        if (!Plan3dMeasurements.evaluate(current, calculation).valid) return false
        commit(
            current.copy(
                calculations = current.calculations + calculation,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        return true
    }

    fun renameCalculation(id: String, name: String) {
        val current = _openPlan.value ?: return
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        if (current.calculations.none { it.id == id && it.name != trimmed }) return
        commit(
            current.copy(
                calculations = current.calculations.map {
                    if (it.id == id) it.copy(name = trimmed) else it
                },
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    fun setCalculationComment(id: String, comment: String) {
        val current = _openPlan.value ?: return
        val trimmed = comment.trim()
        if (current.calculations.none { it.id == id && it.comment != trimmed }) return
        commit(
            current.copy(
                calculations = current.calculations.map {
                    if (it.id == id) it.copy(comment = trimmed) else it
                },
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    fun deleteCalculation(id: String) {
        val current = _openPlan.value ?: return
        if (current.calculations.none { it.id == id }) return
        commit(
            current.copy(
                calculations = current.calculations.filterNot { it.id == id },
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    // ---------------------------------------------------------------------------------------------

    /** Commits a base change and mirrors the splits in the openings and wall calculations. */
    private fun applyBaseSplits(
        current: Plan3dDocument,
        base: PlanDocument,
        splits: List<PlanEdgeSplitEvent>,
    ) {
        var openings = current.openings
        var calculations = current.calculations
        splits.forEach { split ->
            if (openings.any { it.edgeId == split.edgeId }) {
                val splitOffsetMm = split.firstLengthMm
                if (splitOffsetMm == null) {
                    report(R.string.plan3d_error_anchor_openings)
                    return
                }
                openings = Plan3dGeometry.splitOpeningAnchors(
                    openings = openings,
                    edgeId = split.edgeId,
                    secondEdgeId = split.secondEdgeId,
                    splitOffsetMm = splitOffsetMm,
                ) ?: run {
                    report(R.string.plan3d_error_split_opening)
                    return
                }
            }
            calculations = calculations.map { calculation ->
                if (calculation.kind == Plan3dCalculationKind.WALLS &&
                    split.edgeId in calculation.edgeIds
                ) {
                    calculation.copy(
                        edgeIds = (calculation.edgeIds + split.secondEdgeId).distinct(),
                    )
                } else {
                    calculation
                }
            }
        }
        val now = System.currentTimeMillis()
        commit(
            current.copy(
                base = base.copy(updatedAt = now),
                openings = openings,
                calculations = calculations,
                updatedAt = now,
            ),
        )
    }

    private sealed interface BaseAnchor {
        data class Applied(
            val openings: List<Plan3dOpening>,
            val calculations: List<Plan3dCalculation>,
        ) : BaseAnchor

        data object NoScale : BaseAnchor
    }

    /** Mirrors merges in openings and calculations, or refuses when an anchor cannot be moved. */
    private fun applyBaseMerges(
        openings: List<Plan3dOpening>,
        calculations: List<Plan3dCalculation>,
        merges: List<PlanEdgeMergeEvent>,
    ): BaseAnchor {
        var currentOpenings = openings
        var currentCalculations = calculations
        merges.forEach { merge ->
            if (currentOpenings.any { it.edgeId == merge.removedEdgeId }) {
                val keptLengthMm = merge.keptLengthMm ?: return BaseAnchor.NoScale
                currentOpenings = Plan3dGeometry.shiftOpeningAnchors(
                    openings = currentOpenings,
                    removedEdgeId = merge.removedEdgeId,
                    keptEdgeId = merge.keptEdgeId,
                    keptLengthMm = keptLengthMm,
                ) ?: return BaseAnchor.NoScale
            }
            currentCalculations = currentCalculations.map { calculation ->
                if (merge.removedEdgeId !in calculation.edgeIds) {
                    calculation
                } else {
                    calculation.copy(
                        edgeIds = calculation.edgeIds
                            .map { if (it == merge.removedEdgeId) merge.keptEdgeId else it }
                            .distinct(),
                    )
                }
            }
        }
        return BaseAnchor.Applied(currentOpenings, currentCalculations)
    }

    private fun newBase(name: String, unit: LengthUnit, source: PlanDocument?): PlanDocument {
        val now = System.currentTimeMillis()
        return if (source == null) {
            PlanDocument(
                id = newId(),
                name = name,
                unit = unit,
                createdAt = now,
                updatedAt = now,
            )
        } else {
            source.copy(
                id = newId(),
                name = name,
                createdAt = now,
                updatedAt = now,
                calculations = emptyList(),
            )
        }
    }

    private fun commitBase(base: PlanDocument) {
        val current = _openPlan.value ?: return
        if (base === current.base) return
        val now = System.currentTimeMillis()
        commit(
            current.copy(
                base = base.copy(updatedAt = now),
                updatedAt = now,
            ),
        )
    }

    private fun applyBaseDimension(edgeId: String, valueMm: String, source: MeasurementSource) {
        val current = _openPlan.value ?: return
        val edge = current.base.edges.firstOrNull { it.id == edgeId } ?: return
        val existing = edge.dimension
        if (existing != null && existing.valueMm == valueMm) return
        val updated = PlanEditing.setDimension(
            document = current.base,
            edgeId = edgeId,
            dimension = PlanDimension(
                valueMm = valueMm,
                source = source,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        if (updated === current.base) return
        commitBase(updated)
    }

    private fun newId(): String = UUID.randomUUID().toString()

    private fun commit(document: Plan3dDocument, undoable: Boolean = true) {
        val previous = _openPlan.value
        if (undoable && previous != null && previous != document) rememberUndo(previous)
        _openPlan.value = document
        viewModelScope.launch {
            persistence.withLock {
                runCatching { repository.update(document) }
                    .onFailure { report(R.string.plan3d_error_save) }
            }
        }
    }

    private fun rememberUndo(document: Plan3dDocument) {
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
        const val DATA_DIRECTORY = "plans3d"
        const val UNDO_LIMIT = 50
    }
}
