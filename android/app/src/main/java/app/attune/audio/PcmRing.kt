package app.attune.audio

/**
 * In-memory ring of the most recent PCM samples that have not yet been written to a clip. Holds the 2 s
 * pre-roll plus the frame being classified, so a clip that starts on this frame can include what came before.
 * Nothing here ever reaches disk.
 */
class PcmRing(private val capacity: Int) {
    private val buffer = ShortArray(capacity)
    private var head = 0 // next write position
    var size = 0
        private set

    /** Total samples ever pushed; lets callers convert positions to timestamps. */
    var totalPushed = 0L
        private set

    /** Absolute sample index of the oldest sample still held. */
    val oldestSampleIndex: Long get() = totalPushed - size

    fun push(samples: ShortArray, length: Int = samples.size) {
        for (i in 0 until length) {
            buffer[head] = samples[i]
            head = (head + 1) % capacity
        }
        size = minOf(capacity, size + length)
        totalPushed += length
    }

    /** Returns every held sample, oldest first, and empties the ring. */
    fun drain(): ShortArray {
        val out = ShortArray(size)
        val start = (head - size + capacity) % capacity
        for (i in 0 until size) out[i] = buffer[(start + i) % capacity]
        clear()
        return out
    }

    fun clear() {
        buffer.fill(0)
        size = 0
    }
}
