package run.freefall.android

import android.os.SystemClock

/**
 * Process-local, all-actions approval window.
 *
 * The deadline uses Android's monotonic elapsed clock and is intentionally
 * never persisted: a process restart or device reboot clears the grant.
 * OS permissions, mode checks, protected-app rules, and explicit platform
 * permission prompts remain independent and cannot be bypassed here.
 */
object TemporaryApproval {
    private val lock = Any()
    private var deadlineElapsedMs: Long = 0L

    fun grant(minutes: Int) {
        require(minutes in ALLOWED_MINUTES) { "Unsupported approval duration." }
        synchronized(lock) {
            deadlineElapsedMs = SystemClock.elapsedRealtime() + minutes * 60_000L
        }
    }

    fun revoke() {
        synchronized(lock) { deadlineElapsedMs = 0L }
    }

    fun isActive(): Boolean = remainingMs() > 0L

    fun remainingMs(): Long = synchronized(lock) {
        val remaining = deadlineElapsedMs - SystemClock.elapsedRealtime()
        if (remaining <= 0L) {
            deadlineElapsedMs = 0L
            0L
        } else remaining
    }

    val ALLOWED_MINUTES = setOf(5, 10, 15, 30, 60)
}
