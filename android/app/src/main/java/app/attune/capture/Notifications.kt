package app.attune.capture

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.attune.R
import app.attune.ui.MainActivity

object Notifications {
    private const val CHANNEL_CAPTURE = "capture"
    private const val CHANNEL_ALERTS = "alerts"
    const val CAPTURE_ID = 1
    private const val RESUME_PROMPT_ID = 2

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_CAPTURE, "Recording status", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while Attune is listening."
                setShowBadge(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, "Recording reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Reminds you to resume recording after a restart."
            },
        )
    }

    fun capture(context: Context, state: CaptureStatus.State): Notification {
        val paused = state != CaptureStatus.State.RECORDING
        val (title, text) = when (state) {
            CaptureStatus.State.RECORDING -> "Attune is listening" to "Speech is kept. Music and silence are discarded on the phone."
            CaptureStatus.State.IN_CALL -> "Attune paused for a call" to "Recording resumes when the call ends."
            CaptureStatus.State.ERROR -> "Attune stopped recording" to (CaptureStatus.error.value ?: "Tap Resume to try again.")
            else -> "Attune is paused" to "Nothing is being recorded."
        }
        val action = if (paused && state != CaptureStatus.State.IN_CALL) {
            NotificationCompat.Action(0, "Resume", serviceIntent(context, CaptureService.ACTION_RESUME, 10))
        } else {
            NotificationCompat.Action(0, "Pause", serviceIntent(context, CaptureService.ACTION_PAUSE, 11))
        }
        return NotificationCompat.Builder(context, CHANNEL_CAPTURE)
            .setSmallIcon(R.drawable.ic_stat_mic)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp(context, null))
            .addAction(action)
            .build()
    }

    @SuppressLint("MissingPermission") // canPost() checks POST_NOTIFICATIONS
    fun update(context: Context, state: CaptureStatus.State) {
        if (!canPost(context)) return
        NotificationManagerCompat.from(context).notify(CAPTURE_ID, capture(context, state))
    }

    /** Android 14+ will not start a microphone service from the background, so the owner must tap. */
    @SuppressLint("MissingPermission") // canPost() checks POST_NOTIFICATIONS
    fun showResumePrompt(context: Context, text: String = "Tap to resume recording") {
        if (!canPost(context)) return
        val n = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_mic)
            .setContentTitle("Attune is not recording")
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openApp(context, MainActivity.ACTION_RESUME_RECORDING))
            .build()
        NotificationManagerCompat.from(context).notify(RESUME_PROMPT_ID, n)
    }

    fun cancelResumePrompt(context: Context) = NotificationManagerCompat.from(context).cancel(RESUME_PROMPT_ID)

    private fun canPost(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun openApp(context: Context, action: String?): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(action ?: Intent.ACTION_MAIN)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            context, if (action == null) 0 else 1, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun serviceIntent(context: Context, action: String, requestCode: Int): PendingIntent =
        PendingIntent.getService(
            context, requestCode, Intent(context, CaptureService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}
