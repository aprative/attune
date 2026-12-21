package app.attune.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LabelMapperTest {
    private val mapper = LabelMapper()

    private fun s(index: Int, name: String, score: Float) = ClassScore(index, name, score)
    private val music = { score: Float -> s(132, "Music", score) }
    private val guitar = { score: Float -> s(135, "Guitar", score) }
    private val speech = { score: Float -> s(0, "Speech", score) }
    private val singing = { score: Float -> s(24, "Singing", score) }

    @Test
    fun speechOverLouderMusicIsSpeech() {
        assertEquals(FrameLabel.SPEECH, mapper.map(listOf(music(0.9f), speech(0.5f)), mediaPlaying = true))
    }

    @Test
    fun childSpeechCounts() {
        assertEquals(FrameLabel.SPEECH, mapper.map(listOf(s(1, "Child speech, kid speaking", 0.4f)), mediaPlaying = false))
    }

    @Test
    fun instrumentalIsMusic() {
        assertEquals(FrameLabel.MUSIC, mapper.map(listOf(guitar(0.7f), speech(0.1f)), mediaPlaying = false))
    }

    @Test
    fun songWithVocalsIsSinging() {
        assertEquals(FrameLabel.SINGING, mapper.map(listOf(music(0.9f), singing(0.4f), speech(0.2f)), mediaPlaying = false))
    }

    @Test
    fun singingAboveSpeechIsSinging() {
        assertEquals(FrameLabel.SINGING, mapper.map(listOf(singing(0.7f), speech(0.4f)), mediaPlaying = false))
    }

    @Test
    fun quietUnknownIsOtherUnlessMediaPlays() {
        val scores = listOf(s(300, "Dog", 0.1f))
        assertEquals(FrameLabel.OTHER, mapper.map(scores, mediaPlaying = false))
        assertEquals(FrameLabel.MUSIC, mapper.map(scores, mediaPlaying = true))
    }

    @Test
    fun energyGateOpensOnLoudFramesOnly() {
        val gate = EnergyGate()
        val quiet = ShortArray(16_000) { ((it % 7) - 3).toShort() }
        repeat(5) { assertFalse(gate.process(quiet)) }
        val loud = ShortArray(16_000) { if (it % 2 == 0) 4000 else -4000 }
        assertTrue(gate.process(loud))
    }
}
