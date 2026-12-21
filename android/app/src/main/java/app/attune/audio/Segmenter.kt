package app.attune.audio

/** One classified slice of audio (about 1 s). Times are epoch milliseconds. */
data class Frame(
    val startMs: Long,
    val durationMs: Long,
    val label: FrameLabel,
    val mediaPlaying: Boolean,
) {
    val endMs: Long get() = startMs + durationMs
}

enum class ClipEndReason { SPEECH_GAP, MAX_LENGTH, STOPPED }

data class ClipSummary(
    /** Start of the first speech frame (the recorder's pre-roll comes before this). */
    val firstFrameStartMs: Long,
    val endMs: Long,
    val frames: Int,
    val speechFrames: Int,
    val musicFrames: Int,
    val singingFrames: Int,
    val mediaPlaying: Boolean,
    val reason: ClipEndReason,
) {
    val speechRatio: Double get() = ratio(speechFrames)
    val musicRatio: Double get() = ratio(musicFrames)
    val singingRatio: Double get() = ratio(singingFrames)

    private fun ratio(n: Int): Double = if (frames == 0) 0.0 else n.toDouble() / frames
}

sealed interface SegmentEvent {
    /** A clip opens on this frame; the recorder prepends its pre-roll. */
    data class ClipStarted(val firstFrameStartMs: Long) : SegmentEvent

    /** The clip closed after including the current frame. */
    data class ClipEnded(val summary: ClipSummary) : SegmentEvent

    /** Singing outside any clip lasting at least the minimum length. No audio is kept. */
    data class Singing(val startMs: Long, val endMs: Long, val singingMs: Long) : SegmentEvent

    /** Music outside any clip that was dropped. No audio is kept. */
    data class MusicDropped(val startMs: Long, val endMs: Long, val musicMs: Long, val mediaPlaying: Boolean) : SegmentEvent
}

/** Result of one frame: whether the frame's audio belongs to a clip, plus anything that happened. */
data class Step(val inClip: Boolean, val events: List<SegmentEvent>)

data class SegmenterConfig(
    val preRollMs: Long = 2_000,
    val speechGapMs: Long = 8_000,
    val maxClipMs: Long = 10 * 60_000,
    val minSingingMs: Long = 10_000,
    /** Dropped music/singing stretches continue through gaps shorter than this. */
    val droppedRunGapMs: Long = 8_000,
)

/**
 * Clip segmentation state machine. Pure Kotlin so it can be tested with synthetic frame labels.
 *
 * - A clip starts on a speech frame, continues through gaps shorter than [SegmenterConfig.speechGapMs],
 *   ends once that much time has passed without speech, and is capped at [SegmenterConfig.maxClipMs]
 *   (pre-roll included).
 * - Outside clips, music and singing are never recorded. They become duration-only events instead.
 */
class Segmenter(private val config: SegmenterConfig = SegmenterConfig()) {

    private class OpenClip(val firstFrameStartMs: Long) {
        var lastSpeechEndMs = firstFrameStartMs
        var frames = 0
        var speech = 0
        var music = 0
        var singing = 0
        var media = false
        var endMs = firstFrameStartMs

        fun add(f: Frame) {
            frames++
            endMs = f.endMs
            media = media || f.mediaPlaying
            when (f.label) {
                FrameLabel.SPEECH -> {
                    speech++
                    lastSpeechEndMs = f.endMs
                }
                FrameLabel.MUSIC -> music++
                FrameLabel.SINGING -> singing++
                else -> Unit
            }
        }

        fun summary(reason: ClipEndReason) =
            ClipSummary(firstFrameStartMs, endMs, frames, speech, music, singing, media, reason)
    }

    private class Run(val startMs: Long) {
        var lastHitEndMs = startMs
        var hitMs = 0L
        var media = false
    }

    private var clip: OpenClip? = null
    private var music: Run? = null
    private var singing: Run? = null

    val inClip: Boolean get() = clip != null

    fun onFrame(f: Frame): Step {
        val events = mutableListOf<SegmentEvent>()
        var open = clip
        if (open == null) {
            if (f.label != FrameLabel.SPEECH) {
                trackDropped(f, events)
                return Step(false, events)
            }
            closeRuns(events)
            open = OpenClip(f.startMs)
            clip = open
            events += SegmentEvent.ClipStarted(f.startMs)
        }

        open.add(f)
        val reason = when {
            f.endMs - open.firstFrameStartMs + config.preRollMs >= config.maxClipMs -> ClipEndReason.MAX_LENGTH
            f.endMs - open.lastSpeechEndMs >= config.speechGapMs -> ClipEndReason.SPEECH_GAP
            else -> null
        }
        if (reason != null) {
            events += SegmentEvent.ClipEnded(open.summary(reason))
            clip = null
        }
        return Step(true, events)
    }

    /** Closes everything open, e.g. when recording pauses or a call starts. */
    fun flush(): List<SegmentEvent> {
        val events = mutableListOf<SegmentEvent>()
        clip?.let { events += SegmentEvent.ClipEnded(it.summary(ClipEndReason.STOPPED)) }
        clip = null
        closeRuns(events)
        return events
    }

    private fun trackDropped(f: Frame, events: MutableList<SegmentEvent>) {
        when (f.label) {
            FrameLabel.MUSIC -> music = extend(music, f)
            FrameLabel.SINGING -> singing = extend(singing, f)
            else -> Unit
        }
        music?.let { if (f.endMs - it.lastHitEndMs >= config.droppedRunGapMs) closeMusic(events) }
        singing?.let { if (f.endMs - it.lastHitEndMs >= config.droppedRunGapMs) closeSinging(events) }
    }

    private fun extend(run: Run?, f: Frame): Run =
        (run ?: Run(f.startMs)).apply {
            lastHitEndMs = f.endMs
            hitMs += f.durationMs
            media = media || f.mediaPlaying
        }

    private fun closeRuns(events: MutableList<SegmentEvent>) {
        closeMusic(events)
        closeSinging(events)
    }

    private fun closeMusic(events: MutableList<SegmentEvent>) {
        music?.let { events += SegmentEvent.MusicDropped(it.startMs, it.lastHitEndMs, it.hitMs, it.media) }
        music = null
    }

    private fun closeSinging(events: MutableList<SegmentEvent>) {
        singing?.let {
            if (it.lastHitEndMs - it.startMs >= config.minSingingMs) {
                events += SegmentEvent.Singing(it.startMs, it.lastHitEndMs, it.hitMs)
            }
        }
        singing = null
    }
}
