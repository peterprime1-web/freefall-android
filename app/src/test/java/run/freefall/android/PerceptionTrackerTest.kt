package run.freefall.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PerceptionTrackerTest {
    @Test
    fun heartbeatRefreshesCaptureButDoesNotResetScreenStability() {
        val tracker = PerceptionTracker()
        tracker.reset(1_000)
        tracker.recordFrame(changed = true, nowMs = 1_100)
        tracker.recordFrame(changed = false, nowMs = 2_100)

        val state = tracker.snapshot(2_500)
        assertEquals("fresh", state.getString("status"))
        assertEquals(2, state.getInt("frames_received"))
        assertEquals(1, state.getInt("changed_frames"))
        assertEquals(1_400, state.getLong("screen_stable_ms"))
        assertEquals("screen", state.getString("last_change_kind"))
    }

    @Test
    fun contextChangesAreCountedWithoutRetainingFocusedText() {
        val tracker = PerceptionTracker()
        tracker.reset(10)
        assertTrue(tracker.recordContext("Browser", "browser.pkg", null, 20))
        assertFalse(tracker.recordContext("Browser", "browser.pkg", null, 30))
        assertTrue(tracker.recordContext("Browser", "browser.pkg", "EditText", 40))
        assertTrue(tracker.recordContext("Settings", "settings.pkg", null, 50))

        val state = tracker.snapshot(60)
        assertEquals(1, state.getInt("app_changes"))
        assertEquals(1, state.getInt("focus_changes"))
        assertEquals("app", state.getString("last_change_kind"))
        assertFalse(state.toString().contains("EditText"))
        assertFalse(state.toString().contains("browser.pkg"))
    }

    @Test
    fun captureBecomesStaleWhenNoRecentFrameArrives() {
        val tracker = PerceptionTracker(staleAfterMs = 500)
        tracker.reset(100)
        tracker.recordFrame(changed = false, nowMs = 200)

        assertEquals("fresh", tracker.snapshot(600).getString("status"))
        assertEquals("stale", tracker.snapshot(701).getString("status"))
    }

    @Test
    fun resetClearsAllSessionPerceptionCounters() {
        val tracker = PerceptionTracker()
        tracker.reset(100)
        tracker.recordContext("Browser", "browser.pkg", null, 110)
        tracker.recordFrame(changed = true, nowMs = 120)
        tracker.reset(200)

        val state = tracker.snapshot(250)
        assertEquals(0, state.getInt("frames_received"))
        assertEquals(0, state.getInt("app_changes"))
        assertEquals("waiting_for_frame", state.getString("status"))
    }
}
