package app.attune.enroll

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import app.attune.AttuneApp
import app.attune.audio.AacEncoder
import app.attune.audio.EnergyGate
import app.attune.audio.FrameLabel
import app.attune.audio.LabelMapper
import app.attune.audio.YamnetClassifier
import app.attune.data.ClipMeta
import app.attune.data.ClipSealer
import app.attune.data.RecordedClip
import app.attune.data.SoundMeta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Records a guided voice sample for one person. Unlike always-on capture there is no music gate: every second
 * is kept. Frames are still classified so the clip carries the same `sound` ratios as speech clips.
 */
class EnrollmentRecorder(private val app: AttuneApp) {

    /** Records [durationSec] seconds, then encrypts and queues the clip. [onProgress] gets elapsed seconds. */
    @SuppressLint("MissingPermission") // the enrollment screen requests RECORD_AUDIO first
    suspend fun record(personLabel: String, durationSec: Int, onProgress: (Int) -> Unit): Boolean =
        withContext(Dispatchers.Default) {
            val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val record = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, SAMPLE_RATE * 4),
            )
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                return@withContext false
            }
            val classifier = runCatching { YamnetClassifier(app) }.getOrNull()
            val encoder = try {
                AacEncoder(app.plainTmpDir)
            } catch (e: Exception) {
                record.release()
                classifier?.close()
                return@withContext false
            }
            val gate = EnergyGate(SAMPLE_RATE)
            val mapper = LabelMapper()
            val counts = IntArray(FrameLabel.entries.size)
            val startedAt = System.currentTimeMillis()
            var completed = false
            try {
                record.startRecording()
                val frame = ShortArray(SAMPLE_RATE)
                for (second in 1..durationSec) {
                    var filled = 0
                    while (filled < frame.size) {
                        ensureActive()
                        val n = record.read(frame, filled, minOf(SAMPLE_RATE / 10, frame.size - filled))
                        if (n < 0) return@withContext false
                        filled += n
                    }
                    encoder.write(frame)
                    val label = when {
                        classifier == null -> FrameLabel.OTHER
                        gate.process(frame) -> mapper.map(classifier.classify(frame), mediaPlaying = false)
                        else -> FrameLabel.SILENCE
                    }
                    counts[label.ordinal]++
                    onProgress(second)
                }
                completed = true
            } finally {
                runCatching { record.stop() }
                record.release()
                classifier?.close()
                if (!completed) encoder.abort()
            }

            val m4a = encoder.finish()
            val total = durationSec.toDouble()
            val sound = SoundMeta(
                speechRatio = ClipSealer.ratio(counts[FrameLabel.SPEECH.ordinal] / total),
                musicRatio = ClipSealer.ratio(counts[FrameLabel.MUSIC.ordinal] / total),
                singingRatio = ClipSealer.ratio(counts[FrameLabel.SINGING.ordinal] / total),
                mediaPlaying = false,
            )
            app.sealer.seal(
                RecordedClip(
                    UUID.randomUUID().toString(), ClipMeta.KIND_ENROLLMENT, personLabel, startedAt,
                    encoder.durationMs, sound, m4a,
                ),
            )
        }

    private companion object {
        const val SAMPLE_RATE = 16_000
    }
}
