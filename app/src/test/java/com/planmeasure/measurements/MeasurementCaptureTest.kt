package com.planmeasure.measurements

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeasurementCaptureTest {

    @Test
    fun emptyListStartsActive() {
        val state = MeasurementCapture.opened(0)

        assertFalse(state.paused)
        assertFalse(state.limitReached)
        assertFalse(state.limitDialogVisible)
    }

    @Test
    fun listBelowLimitStartsActive() {
        val state = MeasurementCapture.opened(MAX_MEASUREMENTS_PER_LIST - 1)

        assertFalse(state.paused)
        assertFalse(state.limitReached)
    }

    @Test
    fun fullListOpensPausedWithoutDialog() {
        val state = MeasurementCapture.opened(MAX_MEASUREMENTS_PER_LIST)

        assertTrue(state.paused)
        assertTrue(state.limitReached)
        assertFalse(state.limitDialogVisible)
    }

    @Test
    fun existingLongerListStaysReadableAndPaused() {
        val state = MeasurementCapture.opened(MAX_MEASUREMENTS_PER_LIST + 25)

        assertTrue(MeasurementCapture.isFull(MAX_MEASUREMENTS_PER_LIST + 25))
        assertTrue(state.paused)
        assertTrue(state.limitReached)
        assertFalse(state.limitDialogVisible)
    }

    @Test
    fun reachingLimitPausesCaptureAndOpensDialogOnce() {
        val state = MeasurementCapture.added(
            MeasurementCapture.opened(MAX_MEASUREMENTS_PER_LIST - 1),
            MAX_MEASUREMENTS_PER_LIST,
        )

        assertTrue(state.paused)
        assertTrue(state.limitReached)
        assertTrue(state.limitDialogVisible)

        val dismissed = MeasurementCapture.dismissLimitDialog(state)
        assertFalse(dismissed.limitDialogVisible)
        assertTrue(dismissed.paused)
        assertTrue(dismissed.limitReached)
    }

    @Test
    fun manualAttemptOnFullListReopensDismissedDialog() {
        val dismissed = MeasurementCapture.dismissLimitDialog(
            MeasurementCapture.opened(MAX_MEASUREMENTS_PER_LIST),
        )

        val blocked = MeasurementCapture.blocked(dismissed)

        assertTrue(blocked.paused)
        assertTrue(blocked.limitReached)
        assertTrue(blocked.limitDialogVisible)
        assertFalse(dismissed.limitDialogVisible)
    }

    @Test
    fun resumingFullListIsRejectedWithDialog() {
        val full = MeasurementCapture.dismissLimitDialog(
            MeasurementCapture.opened(MAX_MEASUREMENTS_PER_LIST),
        )

        val resumed = MeasurementCapture.setPaused(
            full,
            paused = false,
            measurementCount = MAX_MEASUREMENTS_PER_LIST,
        )

        assertTrue(resumed.paused)
        assertTrue(resumed.limitReached)
        assertTrue(resumed.limitDialogVisible)
    }

    @Test
    fun deletingBelowLimitAutomaticallyResumesCapture() {
        val full = MeasurementCapture.opened(MAX_MEASUREMENTS_PER_LIST)

        val deleted = MeasurementCapture.deleted(
            full,
            MAX_MEASUREMENTS_PER_LIST - 1,
        )

        assertFalse(deleted.paused)
        assertFalse(deleted.limitReached)
    }

    @Test
    fun deletingKeepsExplicitUserPause() {
        val userPaused = MeasurementCapture.setPaused(
            MeasurementCapture.opened(MAX_MEASUREMENTS_PER_LIST - 1),
            paused = true,
            measurementCount = MAX_MEASUREMENTS_PER_LIST - 1,
        )
        val full = MeasurementCapture.added(userPaused, MAX_MEASUREMENTS_PER_LIST)

        val deleted = MeasurementCapture.deleted(
            full,
            MAX_MEASUREMENTS_PER_LIST - 1,
        )

        assertTrue(deleted.paused)
        assertFalse(deleted.limitReached)
    }

    @Test
    fun userPauseAndResumeWorkBelowLimit() {
        val active = MeasurementCapture.opened(10)
        val paused = MeasurementCapture.setPaused(active, paused = true, measurementCount = 10)
        val resumed = MeasurementCapture.setPaused(paused, paused = false, measurementCount = 10)

        assertTrue(paused.paused)
        assertFalse(paused.limitReached)
        assertFalse(resumed.paused)
    }
}
