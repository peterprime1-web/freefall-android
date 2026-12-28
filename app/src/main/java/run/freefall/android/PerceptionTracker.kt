package run.freefall.android

import org.json.JSONObject

/**
 * Session-local, privacy-minimised summary of what the device has observed.
 *
 * It stores counters and monotonic timestamps only: never screenshots, OCR text,
 * focused field contents, notification text, or credentials.
 */
internal class PerceptionTracker(
    private val staleAfterMs: Long = DEFAULT_STALE_AFTER_MS,
) {
    private var startedAtMs = 0L
    private var lastFrameAtMs: Long? = null
    private var lastMeaningfulChangeAtMs: Long? = null
    private var lastChangeKind: String? = null
    private var lastPackage: String? = null
    private var lastApp: String? = null
    private var lastFocusRole: String? = null

    var framesReceived: Long = 0
        private set
    var changedFrames: Long = 0
        private set
    var appChanges: Long = 0
        private set
    var focusChanges: Long = 0
        private set

    @Synchronized
    fun reset(nowMs: Long) {
        startedAtMs = nowMs
        lastFrameAtMs = null
        lastMeaningfulChangeAtMs = null
        lastChangeKind = null
        lastPackage = null
        lastApp = null
        lastFocusRole = null
        framesReceived = 0
        changedFrames = 0
        appChanges = 0
        focusChanges = 0
    }

    /** Returns true only when the app/focus context materially changed. */
    @Synchronized
    fun recordContext(app: String, packageName: String, focusRole: String?, nowMs: Long): Boolean {
        val appChanged = lastPackage != null &&
            (lastPackage != packageName || lastApp != app)
        val focusChanged = !appChanged && lastPackage != null && lastFocusRole != focusRole

        if (lastPackage == null || appChanged || focusChanged) {
            lastPackage = packageName
            lastApp = app
            lastFocusRole = focusRole
            if (appChanged) {
                appChanges += 1
                markChange("app", nowMs)
            } else if (focusChanged) {
                focusChanges += 1
                markChange("focus", nowMs)
            }
            return true
        }

        return false
    }

    /** A heartbeat proves capture is alive; only changed pixels reset screen stability. */
    @Synchronized
    fun recordFrame(changed: Boolean, nowMs: Long) {
        framesReceived += 1
        lastFrameAtMs = nowMs
        if (changed) {
            changedFrames += 1
            markChange("screen", nowMs)
        }
    }

    private fun markChange(kind: String, nowMs: Long) {
        lastMeaningfulChangeAtMs = nowMs
        lastChangeKind = kind
    }

    @Synchronized
    fun snapshot(nowMs: Long): JSONObject {
        val frameAge = lastFrameAtMs?.let { (nowMs - it).coerceAtLeast(0L) }
        val changeAge = lastMeaningfulChangeAtMs?.let { (nowMs - it).coerceAtLeast(0L) }
        val stableFor = changeAge ?: if (startedAtMs > 0) (nowMs - startedAtMs).coerceAtLeast(0L) else 0L
        val status = when {
            frameAge == null -> "waiting_for_frame"
            frameAge > staleAfterMs -> "stale"
            else -> "fresh"
        }

        return JSONObject()
            .put("status", status)
            .put("frames_received", framesReceived)
            .put("changed_frames", changedFrames)
            .put("app_changes", appChanges)
            .put("focus_changes", focusChanges)
            .put("last_frame_age_ms", frameAge ?: JSONObject.NULL)
            .put("last_change_age_ms", changeAge ?: JSONObject.NULL)
            .put("screen_stable_ms", stableFor)
            .put("last_change_kind", lastChangeKind ?: JSONObject.NULL)
    }

    companion object {
        const val DEFAULT_STALE_AFTER_MS = 3_000L
    }
}
