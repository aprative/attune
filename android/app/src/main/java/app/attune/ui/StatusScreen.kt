package app.attune.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.attune.capture.CaptureService
import app.attune.capture.CaptureStatus
import kotlinx.coroutines.delay

@Composable
fun StatusScreen(
    vm: MainViewModel,
    hasMicPermission: () -> Boolean,
    requestPermissions: () -> Unit,
    startRecording: () -> Unit,
    batteryExempt: () -> Boolean,
    requestBatteryExemption: () -> Unit,
) {
    val context = LocalContext.current
    val state by CaptureStatus.state.collectAsState()
    val inClip by CaptureStatus.inClip.collectAsState()
    val error by CaptureStatus.error.collectAsState()
    val counts by vm.counts.collectAsState()
    val syncing by vm.syncing.collectAsState()
    val syncMessage by vm.syncMessage.collectAsState()
    val pairing by vm.pairing.collectAsState()
    var micGranted by remember { mutableStateOf(hasMicPermission()) }
    var exempt by remember { mutableStateOf(batteryExempt()) }

    LaunchedEffect(Unit) {
        while (true) {
            vm.refreshCounts()
            micGranted = hasMicPermission()
            exempt = batteryExempt()
            delay(2_000)
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        if (pairing == null) {
            Section("Not paired") {
                Text("Open the Pairing tab and paste the pairing code from your dashboard before recording.")
            }
        }

        Section("Recording") {
            val label = when (state) {
                CaptureStatus.State.RECORDING -> if (inClip) "Recording speech" else "Listening (nothing kept yet)"
                CaptureStatus.State.PAUSED -> "Paused"
                CaptureStatus.State.IN_CALL -> "Paused during a call"
                CaptureStatus.State.ERROR -> "Stopped: ${error ?: "error"}"
                CaptureStatus.State.STOPPED -> "Off"
            }
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (state) {
                    CaptureStatus.State.STOPPED ->
                        Button(onClick = startRecording, enabled = pairing != null) { Text("Start recording") }
                    CaptureStatus.State.PAUSED, CaptureStatus.State.ERROR ->
                        Button(onClick = startRecording) { Text("Resume") }
                    else ->
                        Button(onClick = { CaptureService.send(context, CaptureService.ACTION_PAUSE) }) { Text("Pause") }
                }
                if (state != CaptureStatus.State.STOPPED) {
                    OutlinedButton(onClick = { CaptureService.send(context, CaptureService.ACTION_STOP) }) { Text("Stop") }
                }
            }
        }

        if (!micGranted) {
            Section("Microphone permission needed") {
                Text("Attune cannot record without access to the microphone.")
                Button(onClick = requestPermissions, Modifier.padding(top = 8.dp)) { Text("Grant permission") }
            }
        }

        if (!exempt) {
            Section("Keep recording in the background") {
                Text("Battery optimisation can stop Attune while the screen is off. Allow it to run in the background.")
                Button(onClick = requestBatteryExemption, Modifier.padding(top = 8.dp)) { Text("Allow background running") }
            }
        }

        Section("Today") {
            LabelValue("Speech kept", minutes(counts.today.keptSpeechMs))
            LabelValue("Music dropped", minutes(counts.today.droppedMusicMs))
            LabelValue("Singing dropped", minutes(counts.today.droppedSingingMs))
        }

        Section("Uploads") {
            LabelValue("Clips waiting", counts.pendingClips.toString())
            LabelValue("Events waiting", counts.pendingEvents.toString())
            counts.lastUpload?.let { Text("Last automatic upload: $it", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall) }
            Text(
                "Last sync: ${syncMessage ?: "never"}",
                Modifier.padding(top = 6.dp),
                style = MaterialTheme.typography.bodySmall,
            )
            Button(onClick = vm::syncNow, enabled = !syncing && pairing != null, modifier = Modifier.padding(top = 8.dp)) {
                Text(if (syncing) "Syncing…" else "Sync now")
            }
        }
    }
}
