package app.attune.capture

import android.Manifest
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.attune.AttuneApp

/** Foreground service (type microphone) that owns the [CaptureEngine]. */
class CaptureService : Service(), CaptureEngine.Listener {

    private lateinit var app: AttuneApp
    private var engine: CaptureEngine? = null
    private var foreground = false

    override fun onCreate() {
        super.onCreate()
        app = AttuneApp.from(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A null intent is a sticky restart by the system after the process was killed.
        when (intent?.action ?: ACTION_START) {
            ACTION_START, ACTION_RESUME -> startCapture()
            ACTION_PAUSE -> if (foreground) pauseCapture() else stopSelf()
            ACTION_STOP -> if (foreground) stopCapture() else {
                app.status.wantRecording = false
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun startCapture() {
        blockReason()?.let { (reason, message) ->
            app.gaps.onCaptureBlocked(reason)
            CaptureStatus.state.value = CaptureStatus.State.STOPPED
            Notifications.showResumePrompt(this, message)
            stopSelf()
            return
        }
        if (!enterForeground(CaptureStatus.State.RECORDING)) return
        if (engine?.isRunning == true) return
        app.status.wantRecording = true
        app.gaps.onCaptureStarted()
        CaptureStatus.error.value = null
        Notifications.cancelResumePrompt(this)
        engine = CaptureEngine(this, this).also { it.start() }
    }

    private fun pauseCapture() {
        stopEngine()
        app.gaps.onCaptureStopped("paused")
        onStateChanged(CaptureStatus.State.PAUSED)
    }

    private fun stopCapture() {
        stopEngine()
        app.gaps.onCaptureStopped("stopped")
        app.status.wantRecording = false
        CaptureStatus.state.value = CaptureStatus.State.STOPPED
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        foreground = false
        stopSelf()
    }

    private fun stopEngine() {
        engine?.stop()
        engine = null
    }

    override fun onDestroy() {
        if (engine != null) {
            stopEngine()
            app.gaps.onCaptureStopped("service_stopped")
        }
        CaptureStatus.state.value = CaptureStatus.State.STOPPED
        super.onDestroy()
    }

    private fun blockReason(): Pair<String, String>? = when {
        app.pairing.load() == null -> "not_paired" to "Pair Attune with your dashboard to start recording."
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
            "permission" to "Attune needs microphone permission. Tap to open it."
        else -> null
    }

    private fun enterForeground(state: CaptureStatus.State): Boolean {
        if (foreground) return true
        return try {
            val notification = Notifications.capture(this, state)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceCompat.startForeground(
                    this, Notifications.CAPTURE_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            } else {
                // Android 10 has no microphone service type; a plain foreground service may record.
                startForeground(Notifications.CAPTURE_ID, notification)
            }
            foreground = true
            true
        } catch (e: Exception) {
            // Android 14+: a microphone service cannot start while the app is in the background.
            Log.w(TAG, "could not enter foreground", e)
            app.gaps.onCaptureBlocked("background_start")
            Notifications.showResumePrompt(this)
            stopSelf()
            false
        }
    }

    override fun onStateChanged(state: CaptureStatus.State) {
        CaptureStatus.state.value = state
        if (foreground) Notifications.update(this, state)
    }

    override fun onError(message: String) {
        CaptureStatus.error.value = message
        app.gaps.onCaptureStopped("error")
    }

    companion object {
        private const val TAG = "AttuneService"
        const val ACTION_START = "app.attune.action.START"
        const val ACTION_PAUSE = "app.attune.action.PAUSE"
        const val ACTION_RESUME = "app.attune.action.RESUME"
        const val ACTION_STOP = "app.attune.action.STOP"

        /** Must be called while the app is in the foreground (Android 14+ microphone rule). */
        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, CaptureService::class.java).setAction(ACTION_START))

        /** Pause/resume/stop a running service. Ignored if Android refuses because the app is in the background. */
        fun send(context: Context, action: String) {
            try {
                context.startService(Intent(context, CaptureService::class.java).setAction(action))
            } catch (e: IllegalStateException) {
                Log.w(TAG, "could not deliver $action", e)
            }
        }
    }
}
