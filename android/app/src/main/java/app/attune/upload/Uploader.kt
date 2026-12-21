package app.attune.upload

import android.util.Log
import app.attune.data.EventsBody
import app.attune.data.LocalQueue
import java.io.IOException

/** Sends everything in the local queue and deletes each item once the server has it (200/201). */
class Uploader(private val queue: LocalQueue, private val api: ApiClient) {

    data class Report(
        val clipsSent: Int,
        val eventsSent: Int,
        val clipsLeft: Int,
        val eventsLeft: Int,
        /** Network error, timeout, 429 or 5xx: worth retrying later. */
        val retryable: Boolean,
        /** 401/403: the device token was rejected; the phone needs to be paired again. */
        val unauthorized: Boolean,
    ) {
        fun describe(): String = buildString {
            append("Sent $clipsSent clip(s) and $eventsSent event(s).")
            if (unauthorized) append(" The server rejected this phone; pair it again.")
            else if (clipsLeft + eventsLeft > 0) append(" $clipsLeft clip(s) and $eventsLeft event(s) still waiting.")
        }
    }

    fun uploadAll(): Report {
        var clipsSent = 0
        var eventsSent = 0
        var retryable = false
        var unauthorized = false

        clips@ for (clip in queue.pendingClips()) {
            val code = try {
                api.postClip(clip.metaJson, clip.body)
            } catch (e: IOException) {
                Log.w(TAG, "clip upload failed", e)
                retryable = true
                break@clips
            }
            when {
                code == 200 || code == 201 -> {
                    queue.deleteClip(clip.clipId)
                    clipsSent++
                }
                code == 401 || code == 403 -> {
                    unauthorized = true
                    break@clips
                }
                code == 408 || code == 429 || code >= 500 -> {
                    retryable = true
                    break@clips
                }
                // Any other 4xx means the server will not take this clip as it is. Keep it and move on so one
                // bad clip cannot block the rest; it is retried on the next run.
                else -> Log.w(TAG, "server refused clip ${clip.clipId} with $code")
            }
        }

        if (!unauthorized) {
            for (batch in queue.pendingEvents().chunked(EVENT_BATCH)) {
                val code = try {
                    api.postEvents(EventsBody(batch.map { it.event }))
                } catch (e: IOException) {
                    Log.w(TAG, "event upload failed", e)
                    retryable = true
                    break
                }
                if (code == 200 || code == 201) {
                    queue.deleteEvents(batch)
                    eventsSent += batch.size
                } else {
                    if (code == 401 || code == 403) unauthorized = true else retryable = true
                    break
                }
            }
        }

        return Report(clipsSent, eventsSent, queue.pendingClipCount(), queue.pendingEventCount(), retryable, unauthorized)
    }

    private companion object {
        const val TAG = "AttuneUpload"
        const val EVENT_BATCH = 100
    }
}
