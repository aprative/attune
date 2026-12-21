package app.attune.upload

import app.attune.AttuneApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.DateFormat
import java.util.Date

/** "Sync now": upload everything, then ask the server to start processing (`POST /api/sync`). */
object SyncNow {
    suspend fun run(app: AttuneApp): String = withContext(Dispatchers.IO) {
        val pairing = app.pairing.load() ?: return@withContext "Not paired."
        val api = ApiClient(pairing, app.http)
        val report = Uploader(app.queue, api).uploadAll()
        val processing = when {
            report.unauthorized -> ""
            report.retryable -> " Processing was not requested because some uploads failed; try again shortly."
            else -> try {
                when (val outcome = api.requestSync()) {
                    is SyncOutcome.Requested -> " Processing requested."
                    is SyncOutcome.TooSoon -> " Processing was requested recently; try again in ${formatWait(outcome.retryAfterSec)}."
                    is SyncOutcome.Failed -> " Processing request failed (HTTP ${outcome.code})."
                }
            } catch (e: IOException) {
                " Processing request failed: no connection."
            }
        }
        val message = "${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())}: ${report.describe()}$processing"
        app.status.lastSyncMessage = message
        message
    }

    private fun formatWait(seconds: Long?): String = when {
        seconds == null -> "a few minutes"
        seconds < 60 -> "$seconds s"
        else -> "${(seconds + 59) / 60} min"
    }
}
