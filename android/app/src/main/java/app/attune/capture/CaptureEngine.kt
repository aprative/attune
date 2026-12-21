package app.attune.capture

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import app.attune.AttuneApp
import app.attune.audio.AacEncoder
import app.attune.audio.ClipSummary
import app.attune.audio.EnergyGate
import app.attune.audio.Frame
import app.attune.audio.FrameLabel
import app.attune.audio.LabelMapper
import app.attune.audio.PcmRing
import app.attune.audio.SegmentEvent
import app.attune.audio.Segmenter
import app.attune.audio.YamnetClassifier
import app.attune.data.ClipMeta
import app.attune.data.ClipSealer
import app.attune.data.DeviceEvent
import app.attune.data.RecordedClip
import app.attune.data.SoundMeta
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.util.UUID

/** Process-wide capture state for the UI and the notification. */
object CaptureStatus {
    enum class State { STOPPED, RECORDING, PAUSED, IN_CALL, ERROR }

    val state = MutableStateFlow(State.STOPPED)
    val inClip = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
}

/**
 * The always-on recording loop: mic → energy gate → YAMNet → segmenter → AAC → seal. Runs on its own thread.
 * Pauses itself (and logs a gap) while a phone or VoIP call is active.
 */
class CaptureEngine(private val context: Context, private val listener: Listener) {

    interface Listener {
        fun onStateChanged(state: CaptureStatus.State)
        fun onError(message: String)
    }

    private val app = AttuneApp.from(context)
    private val audioManager = context.getSystemService(AudioManager::class.java)

    @Volatile
    private var running = false
    private var thread: Thread? = null

    val isRunning: Boolean get() = running

    fun start() {
        if (running) return
        running = true
        thread = Thread(::run, "attune-capture").apply { start() }
    }

    /** Stops recording; any open clip is finished and queued. */
    fun stop() {
        running = false
        thread?.join(STOP_TIMEOUT_MS)
        thread = null
    }

    private fun run() {
        val classifier = try {
            YamnetClassifier(context)
        } catch (e: Exception) {
            Log.e(TAG, "classifier init failed", e)
            fail("The sound classifier could not load.")
            return
        }
        classifier.use {
            while (running) {
                if (inCall()) waitOutCall() else captureSession(it)
            }
        }
        CaptureStatus.inClip.value = false
    }

    private fun fail(message: String) {
        running = false
        listener.onError(message)
        listener.onStateChanged(CaptureStatus.State.ERROR)
    }

    @SuppressLint("MissingPermission") // checked by CaptureService before the engine starts
    private fun captureSession(classifier: YamnetClassifier) {
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, SAMPLE_RATE * 2 * 2), // 2 s of headroom so classification never causes overruns
            )
        } catch (e: Exception) {
            null
        }
        if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
            record?.release()
            fail("The microphone is unavailable.")
            return
        }

        val session = Session(classifier, System.currentTimeMillis())
        try {
            record.startRecording()
            listener.onStateChanged(CaptureStatus.State.RECORDING)
            val chunk = ShortArray(SAMPLE_RATE / 10)
            while (running) {
                val n = record.read(chunk, 0, chunk.size)
                if (n < 0) {
                    Log.w(TAG, "AudioRecord.read returned $n; restarting the session")
                    Thread.sleep(500)
                    break
                }
                session.accept(chunk, n)
                if (inCall()) break
            }
        } catch (e: Exception) {
            Log.e(TAG, "capture session failed", e)
            fail("Recording stopped unexpectedly.")
        } finally {
            session.close()
            runCatching { record.stop() }
            record.release()
        }
    }

    private fun waitOutCall() {
        val start = System.currentTimeMillis()
        listener.onStateChanged(CaptureStatus.State.IN_CALL)
        while (running && inCall()) Thread.sleep(1000)
        app.gaps.log(start, System.currentTimeMillis(), "call")
    }

    private fun inCall(): Boolean = audioManager.mode in CALL_MODES

    /** State for one continuous AudioRecord session. */
    private inner class Session(private val classifier: YamnetClassifier, private val wallStartMs: Long) {
        private val frame = ShortArray(SAMPLE_RATE)
        private var filled = 0
        private var frameIndex = 0L
        private val ring = PcmRing(SAMPLE_RATE * 3) // 2 s pre-roll + the frame being classified
        private val gate = EnergyGate(SAMPLE_RATE)
        private val mapper = LabelMapper()
        private val segmenter = Segmenter()
        private var clip: ActiveClip? = null
        private var droppedMusicMs = 0L
        private var droppedSingingMs = 0L

        fun accept(chunk: ShortArray, n: Int) {
            var pos = 0
            while (pos < n) {
                val take = minOf(n - pos, frame.size - filled)
                System.arraycopy(chunk, pos, frame, filled, take)
                filled += take
                pos += take
                if (filled == frame.size) {
                    processFrame()
                    filled = 0
                }
            }
        }

        private fun processFrame() {
            val startMs = wallStartMs + frameIndex * 1000
            frameIndex++
            ring.push(frame)
            val media = audioManager.isMusicActive
            val label = if (gate.process(frame)) mapper.map(classifier.classify(frame), media) else FrameLabel.SILENCE
            val step = segmenter.onFrame(Frame(startMs, 1000, label, media))

            if (step.events.any { it is SegmentEvent.ClipStarted }) openClip()
            if (step.inClip) {
                writeToClip(ring.drain())
            } else {
                if (label == FrameLabel.MUSIC) droppedMusicMs += 1000
                if (label == FrameLabel.SINGING) droppedSingingMs += 1000
            }
            handle(step.events)
            CaptureStatus.inClip.value = segmenter.inClip

            if (frameIndex % HEARTBEAT_FRAMES == 0L) {
                app.gaps.heartbeat()
                flushStats()
            }
        }

        private fun handle(events: List<SegmentEvent>) {
            for (e in events) {
                when (e) {
                    is SegmentEvent.ClipStarted -> Unit // handled before the frame is written
                    is SegmentEvent.ClipEnded -> closeClip(e.summary)
                    is SegmentEvent.Singing -> app.queue.putEvent(
                        DeviceEvent.KIND_SINGING, e.startMs, e.endMs,
                        buildJsonObject { put("singingMs", JsonPrimitive(e.singingMs)) },
                    )
                    is SegmentEvent.MusicDropped -> app.queue.putEvent(
                        DeviceEvent.KIND_MUSIC_DROPPED, e.startMs, e.endMs,
                        buildJsonObject {
                            put("musicMs", JsonPrimitive(e.musicMs))
                            put("mediaPlaying", JsonPrimitive(e.mediaPlaying))
                        },
                    )
                }
            }
        }

        private fun openClip() {
            val startedAt = wallStartMs + ring.oldestSampleIndex * 1000 / SAMPLE_RATE
            clip = try {
                ActiveClip(UUID.randomUUID().toString(), startedAt, AacEncoder(app.plainTmpDir))
            } catch (e: Exception) {
                Log.e(TAG, "encoder start failed; this clip is lost", e)
                null
            }
        }

        private fun writeToClip(pcm: ShortArray) {
            val c = clip ?: return
            try {
                c.encoder.write(pcm)
            } catch (e: Exception) {
                Log.e(TAG, "encoder write failed; dropping clip", e)
                c.encoder.abort()
                clip = null
            } finally {
                pcm.fill(0)
            }
        }

        private fun closeClip(summary: ClipSummary) {
            val c = clip ?: return
            clip = null
            val m4a = try {
                c.encoder.finish()
            } catch (e: Exception) {
                Log.e(TAG, "encoder finish failed; dropping clip", e)
                return
            }
            val sound = SoundMeta(
                speechRatio = ClipSealer.ratio(summary.speechRatio),
                musicRatio = ClipSealer.ratio(summary.musicRatio),
                singingRatio = ClipSealer.ratio(summary.singingRatio),
                mediaPlaying = summary.mediaPlaying,
            )
            val recorded = RecordedClip(c.id, ClipMeta.KIND_SPEECH, null, c.startedAtMs, c.encoder.durationMs, sound, m4a)
            app.sealExecutor.execute {
                try {
                    app.sealer.seal(recorded)
                } catch (e: Exception) {
                    Log.e(TAG, "sealing clip failed", e)
                }
            }
        }

        private fun flushStats() {
            app.status.addDroppedMusic(droppedMusicMs)
            app.status.addDroppedSinging(droppedSingingMs)
            droppedMusicMs = 0
            droppedSingingMs = 0
        }

        fun close() {
            handle(segmenter.flush())
            clip?.encoder?.abort()
            clip = null
            ring.clear()
            flushStats()
            app.gaps.heartbeat()
            CaptureStatus.inClip.value = false
        }
    }

    private class ActiveClip(val id: String, val startedAtMs: Long, val encoder: AacEncoder)

    private companion object {
        const val TAG = "AttuneCapture"
        const val SAMPLE_RATE = 16_000
        const val STOP_TIMEOUT_MS = 3_000L
        const val HEARTBEAT_FRAMES = 30L
        // Newer modes are plain ints; on older Android versions they simply never occur.
        @SuppressLint("InlinedApi")
        val CALL_MODES = setOf(
            AudioManager.MODE_IN_CALL,
            AudioManager.MODE_IN_COMMUNICATION,
            AudioManager.MODE_CALL_SCREENING,
            AudioManager.MODE_CALL_REDIRECT,
            AudioManager.MODE_COMMUNICATION_REDIRECT,
        )
    }
}
