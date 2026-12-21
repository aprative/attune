package app.attune.data

import app.attune.crypto.EnvelopeCrypto
import kotlin.math.roundToLong

/** A finished recording still in plaintext M4A form. Lives in memory only until [ClipSealer.seal]. */
class RecordedClip(
    val clipId: String,
    val kind: String,
    val personLabel: String?,
    val startedAtMs: Long,
    val durationMs: Long,
    val sound: SoundMeta,
    val m4a: ByteArray,
)

/** Encrypts a clip per envelope v1 (aad = clipId) and queues ciphertext + meta. The plaintext is wiped. */
class ClipSealer(
    private val crypto: EnvelopeCrypto,
    private val queue: LocalQueue,
    private val pairing: PairingStore,
    private val status: StatusStore,
) {
    /** Returns false when the phone is not paired; the clip cannot be encrypted and is discarded. */
    fun seal(clip: RecordedClip): Boolean {
        try {
            val p = pairing.load() ?: return false
            val sealed = crypto.encrypt(clip.m4a, clip.clipId, p.recipients())
            val meta = ClipMeta(
                clipId = clip.clipId,
                kind = clip.kind,
                personLabel = clip.personLabel,
                startedAt = Iso.format(clip.startedAtMs),
                endedAt = Iso.format(clip.startedAtMs + clip.durationMs),
                durationMs = clip.durationMs,
                sound = clip.sound,
                envelope = sealed.envelope,
            )
            queue.putClip(meta, sealed.ciphertext)
            if (clip.kind == ClipMeta.KIND_SPEECH) status.addKeptSpeech(clip.durationMs)
            return true
        } finally {
            clip.m4a.fill(0)
        }
    }

    companion object {
        fun ratio(x: Double): Double = (x * 100).roundToLong() / 100.0
    }
}
