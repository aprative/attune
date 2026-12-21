package app.attune.upload

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.attune.AttuneApp
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

/** Hourly upload of queued clips and events, on any network, with exponential backoff on failure. */
class UploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = AttuneApp.from(applicationContext)
        val pairing = app.pairing.load() ?: return Result.success()
        val report = Uploader(app.queue, ApiClient(pairing, app.http)).uploadAll()
        app.status.lastUploadMessage = "${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())}: ${report.describe()}"
        return if (report.retryable) Result.retry() else Result.success()
    }

    companion object {
        private const val PERIODIC = "attune.upload.periodic"
        private const val ONE_SHOT = "attune.upload.now"

        private val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<UploadWorker>(60, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** Upload soon (as soon as there is a network), e.g. right after an enrollment recording. */
        fun runOnce(context: Context) {
            val request = OneTimeWorkRequestBuilder<UploadWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(ONE_SHOT, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
