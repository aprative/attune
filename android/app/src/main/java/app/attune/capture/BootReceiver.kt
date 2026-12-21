package app.attune.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.attune.AttuneApp

/**
 * After a reboot or app update, recording cannot restart on its own (Android 14+ blocks starting a microphone
 * service from the background), so the owner gets a "Tap to resume recording" notification instead.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = AttuneApp.from(context)
        if (app.status.wantRecording && app.pairing.load() != null) {
            Notifications.showResumePrompt(context)
        }
    }
}
