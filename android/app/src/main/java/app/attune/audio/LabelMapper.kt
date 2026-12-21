package app.attune.audio

enum class FrameLabel { SILENCE, SPEECH, MUSIC, SINGING, OTHER }

/** One YAMNet (AudioSet) class score. `index` is the position in the YAMNet class map. */
data class ClassScore(val index: Int, val name: String, val score: Float)

/**
 * Turns YAMNet scores for a ~1 s frame into a single label.
 *
 * YAMNet scores are independent per class (multi-label), so speech and music can both be high. Speech wins
 * whenever its score clears [speechThreshold], even if music scores higher: talking over background music is
 * a conversation we want to keep.
 */
class LabelMapper(
    private val speechThreshold: Float = 0.3f,
    private val singingThreshold: Float = 0.3f,
    private val minScore: Float = 0.15f,
) {

    fun map(scores: List<ClassScore>, mediaPlaying: Boolean): FrameLabel {
        var speech = 0f
        var singing = 0f
        var music = 0f
        for (s in scores) {
            when {
                s.name in SPEECH_NAMES -> speech = maxOf(speech, s.score)
                s.name in SINGING_NAMES -> singing = maxOf(singing, s.score)
                s.index in MUSIC_INDICES -> music = maxOf(music, s.score)
            }
        }

        if (speech >= speechThreshold && speech >= singing) return FrameLabel.SPEECH

        val top = maxOf(speech, singing, music)
        val label = when {
            top < minScore -> FrameLabel.OTHER
            top == speech -> FrameLabel.SPEECH
            top == singing -> FrameLabel.SINGING
            // Songs score "Music" highest; vocals underneath make it singing rather than instrumental music.
            singing >= singingThreshold -> FrameLabel.SINGING
            else -> FrameLabel.MUSIC
        }
        // The phone's own playback with no speech is treated as music so it is dropped and logged.
        return if (label == FrameLabel.OTHER && mediaPlaying) FrameLabel.MUSIC else label
    }

    companion object {
        val SPEECH_NAMES = setOf(
            "Speech",
            "Child speech, kid speaking",
            "Conversation",
            "Narration, monologue",
            "Babbling",
            "Whispering",
            "Shout",
            "Laughter",
        )
        val SINGING_NAMES = setOf("Singing", "Choir", "Child singing", "Rapping", "Humming")

        /** "Music" (132) through "Scary music" (276): instruments, genres and music moods in the YAMNet class map. */
        val MUSIC_INDICES = 132..276
    }
}
