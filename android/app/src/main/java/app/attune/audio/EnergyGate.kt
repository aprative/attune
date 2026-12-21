package app.attune.audio

import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Cheap loudness check that decides whether a frame is worth running the classifier on.
 *
 * The frame is split into short blocks. The gate opens when the loudest block is [openMarginDb] above the
 * adaptive noise floor and above an absolute floor. The noise floor follows the *quietest* block of each frame,
 * falling fast and rising slowly, so steady background noise raises it but continuous speech (which still has
 * short pauses) does not.
 */
class EnergyGate(
    private val sampleRate: Int = 16_000,
    blockMs: Int = 100,
    private val openMarginDb: Double = 10.0,
    private val absoluteFloorDb: Double = -60.0,
    initialNoiseFloorDb: Double = -55.0,
) {
    private val blockSize = sampleRate * blockMs / 1000

    var noiseFloorDb: Double = initialNoiseFloorDb
        private set

    fun process(pcm: ShortArray, length: Int = pcm.size): Boolean {
        var loudest = -120.0
        var quietest = 0.0
        var start = 0
        while (start < length) {
            val end = minOf(start + blockSize, length)
            val db = rmsDb(pcm, start, end)
            if (db > loudest) loudest = db
            if (db < quietest) quietest = db
            start = end
        }
        val open = loudest > absoluteFloorDb && loudest > noiseFloorDb + openMarginDb
        val rate = if (quietest < noiseFloorDb) FALL_RATE else RISE_RATE
        noiseFloorDb += (quietest - noiseFloorDb) * rate
        return open
    }

    private fun rmsDb(pcm: ShortArray, from: Int, to: Int): Double {
        if (to <= from) return -120.0
        var sum = 0.0
        for (i in from until to) {
            val s = pcm[i].toDouble()
            sum += s * s
        }
        val rms = sqrt(sum / (to - from)).coerceAtLeast(1.0)
        return 20 * log10(rms / 32768.0)
    }

    private companion object {
        const val FALL_RATE = 0.5
        const val RISE_RATE = 0.05
    }
}
