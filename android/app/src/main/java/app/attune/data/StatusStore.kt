package app.attune.data

import android.content.Context
import java.time.LocalDate

/** Small local counters and flags for the status screen. Holds no audio or words. */
class StatusStore(context: Context) {
    private val prefs = context.getSharedPreferences("attune.status", Context.MODE_PRIVATE)

    data class DayStats(val keptSpeechMs: Long, val droppedMusicMs: Long, val droppedSingingMs: Long)

    private fun dayKey(name: String) = "${LocalDate.now()}:$name"

    @Synchronized
    private fun add(name: String, ms: Long) {
        if (ms <= 0) return
        val key = dayKey(name)
        prefs.edit().putLong(key, prefs.getLong(key, 0) + ms).apply()
    }

    fun addKeptSpeech(ms: Long) = add(KEPT, ms)
    fun addDroppedMusic(ms: Long) = add(MUSIC, ms)
    fun addDroppedSinging(ms: Long) = add(SINGING, ms)

    fun today() = DayStats(prefs.getLong(dayKey(KEPT), 0), prefs.getLong(dayKey(MUSIC), 0), prefs.getLong(dayKey(SINGING), 0))

    /** Whether the owner wants recording on; used to offer "Tap to resume" after a reboot. */
    var wantRecording: Boolean
        get() = prefs.getBoolean("wantRecording", false)
        set(value) = prefs.edit().putBoolean("wantRecording", value).apply()

    var lastSyncMessage: String?
        get() = prefs.getString("lastSync", null)
        set(value) = prefs.edit().putString("lastSync", value).apply()

    var lastUploadMessage: String?
        get() = prefs.getString("lastUpload", null)
        set(value) = prefs.edit().putString("lastUpload", value).apply()

    // Gap tracking (see GapTracker).
    var aliveAtMs: Long
        get() = prefs.getLong("aliveAt", 0)
        set(value) = prefs.edit().putLong("aliveAt", value).apply()

    var gapOpenSinceMs: Long
        get() = prefs.getLong("gapSince", 0)
        set(value) = prefs.edit().putLong("gapSince", value).apply()

    var gapReason: String?
        get() = prefs.getString("gapReason", null)
        set(value) = prefs.edit().putString("gapReason", value).apply()

    private companion object {
        const val KEPT = "keptSpeechMs"
        const val MUSIC = "droppedMusicMs"
        const val SINGING = "droppedSingingMs"
    }
}
