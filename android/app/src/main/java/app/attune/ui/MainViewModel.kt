package app.attune.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.attune.AttuneApp
import app.attune.capture.CaptureService
import app.attune.capture.CaptureStatus
import app.attune.data.PairingPayload
import app.attune.data.PairingParseResult
import app.attune.data.PairingParser
import app.attune.data.StatusStore
import app.attune.enroll.EnrollmentRecorder
import app.attune.upload.SyncNow
import app.attune.upload.UploadWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as AttuneApp

    val pairing = MutableStateFlow(app.pairing.load())

    data class Counts(val today: StatusStore.DayStats, val pendingClips: Int, val pendingEvents: Int, val lastUpload: String?)

    private val _counts = MutableStateFlow(Counts(StatusStore.DayStats(0, 0, 0), 0, 0, null))
    val counts: StateFlow<Counts> = _counts

    val syncing = MutableStateFlow(false)
    val syncMessage = MutableStateFlow(app.status.lastSyncMessage)

    sealed interface EnrollState {
        data object Idle : EnrollState
        data class Recording(val label: String, val elapsedSec: Int) : EnrollState
        data class Done(val label: String) : EnrollState
        data class Failed(val message: String) : EnrollState
    }

    val enroll = MutableStateFlow<EnrollState>(EnrollState.Idle)
    private var enrollJob: Job? = null

    suspend fun refreshCounts() {
        _counts.value = withContext(Dispatchers.IO) {
            Counts(app.status.today(), app.queue.pendingClipCount(), app.queue.pendingEventCount(), app.status.lastUploadMessage)
        }
        syncMessage.value = app.status.lastSyncMessage
    }

    fun parsePairing(text: String): PairingParseResult = PairingParser.parse(text)

    fun savePairing(payload: PairingPayload) {
        app.pairing.save(payload)
        pairing.value = payload
    }

    fun unpair() {
        CaptureService.send(app, CaptureService.ACTION_STOP)
        app.pairing.clear()
        pairing.value = null
    }

    fun syncNow() {
        if (syncing.value) return
        syncing.value = true
        viewModelScope.launch {
            syncMessage.value = SyncNow.run(app)
            syncing.value = false
            refreshCounts()
        }
    }

    fun startEnrollment(label: String, durationSec: Int) {
        if (enrollJob?.isActive == true) return
        enrollJob = viewModelScope.launch {
            val wasRecording = CaptureStatus.state.value == CaptureStatus.State.RECORDING ||
                CaptureStatus.state.value == CaptureStatus.State.IN_CALL
            if (wasRecording) {
                // One recorder at a time: pause always-on capture while the sample is taken.
                CaptureService.send(app, CaptureService.ACTION_PAUSE)
                withTimeoutOrNull(5_000) {
                    while (CaptureStatus.state.value == CaptureStatus.State.RECORDING) delay(100)
                }
            }
            enroll.value = EnrollState.Recording(label, 0)
            val ok = try {
                EnrollmentRecorder(app).record(label, durationSec) { s -> enroll.value = EnrollState.Recording(label, s) }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) {
                    enroll.value = EnrollState.Idle
                    if (wasRecording) CaptureService.send(app, CaptureService.ACTION_RESUME)
                    throw e
                }
                false
            }
            enroll.value = if (ok) EnrollState.Done(label) else EnrollState.Failed("Recording failed. Check microphone permission and pairing.")
            if (ok) UploadWorker.runOnce(app)
            if (wasRecording) CaptureService.send(app, CaptureService.ACTION_RESUME)
        }
    }

    fun cancelEnrollment() {
        enrollJob?.cancel()
    }

    fun resetEnrollment() {
        enroll.value = EnrollState.Idle
    }
}
