package app.attune.capture

import android.os.SystemClock
import app.attune.data.DeviceEvent
import app.attune.data.LocalQueue
import app.attune.data.StatusStore
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * Logs `gap` events for time when recording was off. A clean pause/stop opens a gap with a reason; an unclean
 * end (process killed, reboot) is detected from the last heartbeat when capture starts again.
 */
class GapTracker(private val store: StatusStore, private val queue: LocalQueue) {

    fun onCaptureStarted(nowMs: Long = System.currentTimeMillis()) {
        val openSince = store.gapOpenSinceMs
        val aliveAt = store.aliveAtMs
        when {
            openSince > 0 -> log(openSince, nowMs, store.gapReason ?: "stopped")
            aliveAt > 0 && nowMs - aliveAt > UNCLEAN_GAP_MS -> {
                val bootAt = nowMs - SystemClock.elapsedRealtime()
                log(aliveAt, nowMs, if (bootAt > aliveAt) "reboot" else "app_stopped")
            }
        }
        store.gapOpenSinceMs = 0
        store.gapReason = null
        store.aliveAtMs = nowMs
    }

    fun heartbeat(nowMs: Long = System.currentTimeMillis()) {
        store.aliveAtMs = nowMs
    }

    fun onCaptureStopped(reason: String, nowMs: Long = System.currentTimeMillis()) {
        if (store.gapOpenSinceMs == 0L) {
            store.gapOpenSinceMs = nowMs
            store.gapReason = reason
        }
        store.aliveAtMs = 0
    }

    /** Capture could not start (no permission, not paired). The gap runs from when it was last alive. */
    fun onCaptureBlocked(reason: String, nowMs: Long = System.currentTimeMillis()) {
        if (store.gapOpenSinceMs == 0L) {
            store.gapOpenSinceMs = store.aliveAtMs.takeIf { it > 0 } ?: nowMs
            store.gapReason = reason
        }
        store.aliveAtMs = 0
    }

    fun log(startMs: Long, endMs: Long, reason: String) {
        if (endMs <= startMs) return
        queue.putEvent(DeviceEvent.KIND_GAP, startMs, endMs, buildJsonObject { put("reason", JsonPrimitive(reason)) })
    }

    private companion object {
        const val UNCLEAN_GAP_MS = 60_000L
    }
}
