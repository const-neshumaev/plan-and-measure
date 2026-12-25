package com.planmeasure.measurements

/** Recording state of the open measurement list. */
data class MeasurementCaptureState(
    /** The user paused recording explicitly; deletions must not resume it behind their back. */
    val userPaused: Boolean = false,
    /** The list has reached or exceeded [MAX_MEASUREMENTS_PER_LIST]. */
    val limitReached: Boolean = false,
    /** The limit dialog stays visible until the user dismisses it. */
    val limitDialogVisible: Boolean = false,
) {
    /** No incoming rangefinder frames are accepted while either pause reason is active. */
    val paused: Boolean get() = userPaused || limitReached
}

/**
 * Pure state rules for recording measurements into a list.
 *
 * The continuous rangefinder mode is not recognised as a separate scenario: every valid frame is
 * accepted as one measurement until [MAX_MEASUREMENTS_PER_LIST] is reached. This is an explicit
 * product decision that keeps the interface simple; the limit bounds the list and stops capture.
 */
object MeasurementCapture {

    fun isFull(measurementCount: Int): Boolean =
        measurementCount >= MAX_MEASUREMENTS_PER_LIST

    /** State of a freshly opened list; an existing full list starts paused without a dialog. */
    fun opened(measurementCount: Int): MeasurementCaptureState {
        val full = isFull(measurementCount)
        return MeasurementCaptureState(limitReached = full)
    }

    fun closed(): MeasurementCaptureState = MeasurementCaptureState()

    /**
     * Applies a user pause/resume action.
     *
     * A full list cannot be resumed: the capture stays paused and the limit dialog is shown so the
     * user sees why recordings are not added.
     */
    fun setPaused(
        state: MeasurementCaptureState,
        paused: Boolean,
        measurementCount: Int,
    ): MeasurementCaptureState {
        if (!paused && isFull(measurementCount)) {
            return state.copy(
                userPaused = false,
                limitReached = true,
                limitDialogVisible = true,
            )
        }
        return state.copy(
            userPaused = paused,
            limitReached = isFull(measurementCount),
        )
    }

    /** Applies an accepted addition that leaves [newCount] measurements in the list. */
    fun added(state: MeasurementCaptureState, newCount: Int): MeasurementCaptureState {
        if (!isFull(newCount)) return state.copy(limitReached = false)
        return state.copy(
            limitReached = true,
            limitDialogVisible = true,
        )
    }

    /**
     * Rejects an addition to a full list. The dialog is shown again if the user had dismissed it.
     */
    fun blocked(state: MeasurementCaptureState): MeasurementCaptureState =
        state.copy(
            limitReached = true,
            limitDialogVisible = true,
        )

    /**
     * Updates the limit flag after a deletion.
     *
     * Leaving the limit resumes capture automatically unless the user paused it explicitly;
     * a manual pause stays in force.
     */
    fun deleted(state: MeasurementCaptureState, newCount: Int): MeasurementCaptureState =
        state.copy(limitReached = isFull(newCount))

    fun dismissLimitDialog(state: MeasurementCaptureState): MeasurementCaptureState =
        state.copy(limitDialogVisible = false)
}
