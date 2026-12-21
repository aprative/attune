package app.attune.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmenterTest {

    private val seg = Segmenter()
    private var clock = 0L
    private val events = mutableListOf<SegmentEvent>()

    /** Feeds [n] one-second frames with the same label; returns how many belonged to a clip. */
    private fun feed(label: FrameLabel, n: Int, media: Boolean = false): Int {
        var inClip = 0
        repeat(n) {
            val step = seg.onFrame(Frame(clock, 1000, label, media))
            clock += 1000
            if (step.inClip) inClip++
            events += step.events
        }
        return inClip
    }

    private fun ended() = events.filterIsInstance<SegmentEvent.ClipEnded>().map { it.summary }
    private fun started() = events.filterIsInstance<SegmentEvent.ClipStarted>()

    @Test
    fun gapShorterThan8sKeepsOneClip() {
        feed(FrameLabel.SPEECH, 1)
        feed(FrameLabel.SILENCE, 7)
        feed(FrameLabel.SPEECH, 1)
        assertEquals(1, started().size)
        assertTrue(ended().isEmpty())
        assertTrue(seg.inClip)
    }

    @Test
    fun clipEndsAfter8sWithoutSpeech() {
        feed(FrameLabel.SPEECH, 3)
        feed(FrameLabel.SILENCE, 7)
        assertTrue(seg.inClip)
        feed(FrameLabel.SILENCE, 1)
        val clips = ended()
        assertEquals(1, clips.size)
        assertEquals(ClipEndReason.SPEECH_GAP, clips[0].reason)
        assertEquals(11, clips[0].frames)
        assertEquals(0L, clips[0].firstFrameStartMs)
        assertEquals(11_000L, clips[0].endMs)

        // Later frames are idle until speech starts a second clip.
        assertEquals(0, feed(FrameLabel.SILENCE, 5))
        feed(FrameLabel.SPEECH, 1)
        assertEquals(2, started().size)
    }

    @Test
    fun clipIsCappedAt10MinutesIncludingPreRoll() {
        val kept = feed(FrameLabel.SPEECH, 15 * 60)
        assertEquals(15 * 60, kept)
        val clips = ended()
        assertEquals(1, clips.size) // the second clip is still open
        assertEquals(ClipEndReason.MAX_LENGTH, clips[0].reason)
        // 598 s of frames + 2 s pre-roll = 10 min
        assertEquals(598, clips[0].frames)
        assertEquals(2, started().size)
        assertEquals(598_000L, started()[1].firstFrameStartMs)
        seg.flush().let { events += it }
        assertEquals(ClipEndReason.STOPPED, ended()[1].reason)
    }

    @Test
    fun musicOnlyIsDroppedAndLogged() {
        val kept = feed(FrameLabel.MUSIC, 60, media = true) + feed(FrameLabel.SILENCE, 8)
        assertEquals(0, kept)
        assertTrue(started().isEmpty())
        val dropped = events.filterIsInstance<SegmentEvent.MusicDropped>()
        assertEquals(1, dropped.size)
        assertEquals(0L, dropped[0].startMs)
        assertEquals(60_000L, dropped[0].endMs)
        assertEquals(60_000L, dropped[0].musicMs)
        assertTrue(dropped[0].mediaPlaying)
    }

    @Test
    fun speechOverMusicIsKeptWithRatios() {
        // Speech labelled frames (speech over music) interleaved with music-only frames inside the clip.
        repeat(5) {
            feed(FrameLabel.SPEECH, 2, media = true)
            feed(FrameLabel.MUSIC, 2, media = true)
        }
        feed(FrameLabel.MUSIC, 8, media = true) // 8 s after the last speech frame ends the clip
        val clip = ended().single()
        assertEquals(26, clip.frames)
        assertEquals(10.0 / 26, clip.speechRatio, 1e-9)
        assertEquals(16.0 / 26, clip.musicRatio, 1e-9)
        assertTrue(clip.mediaPlaying)
        assertTrue(events.none { it is SegmentEvent.MusicDropped })
    }

    @Test
    fun longSingingBecomesEventWithoutClip() {
        val kept = feed(FrameLabel.SINGING, 15) + feed(FrameLabel.SILENCE, 8)
        assertEquals(0, kept)
        assertTrue(started().isEmpty())
        val singing = events.filterIsInstance<SegmentEvent.Singing>().single()
        assertEquals(0L, singing.startMs)
        assertEquals(15_000L, singing.endMs)
    }

    @Test
    fun shortSingingIsDroppedWithoutEvent() {
        feed(FrameLabel.SINGING, 5)
        feed(FrameLabel.SILENCE, 8)
        assertTrue(events.isEmpty())
    }

    @Test
    fun speechClosesOpenMusicRunAndStartsClip() {
        feed(FrameLabel.MUSIC, 10)
        feed(FrameLabel.SPEECH, 1)
        assertEquals(10_000L, events.filterIsInstance<SegmentEvent.MusicDropped>().single().endMs)
        assertEquals(10_000L, started().single().firstFrameStartMs)
    }
}
