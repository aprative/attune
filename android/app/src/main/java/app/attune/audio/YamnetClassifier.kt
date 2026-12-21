package app.attune.audio

import android.content.Context
import com.google.mediapipe.tasks.audio.audioclassifier.AudioClassifier
import com.google.mediapipe.tasks.audio.core.RunningMode
import com.google.mediapipe.tasks.components.containers.AudioData
import com.google.mediapipe.tasks.core.BaseOptions

/** YAMNet through MediaPipe Tasks Audio. Not thread-safe: one instance per recording thread. */
class YamnetClassifier(context: Context) : AutoCloseable {
    private val classifier = AudioClassifier.createFromOptions(
        context,
        AudioClassifier.AudioClassifierOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath(MODEL).build())
            .setRunningMode(RunningMode.AUDIO_CLIPS)
            .build(),
    )
    private val format = AudioData.AudioDataFormat.builder().setNumOfChannels(1).setSampleRate(16_000f).build()

    /** Scores for every class; when the frame spans several model windows, each class keeps its highest score. */
    fun classify(pcm: ShortArray): List<ClassScore> {
        val data = AudioData.create(format, pcm.size)
        data.load(pcm)
        val best = HashMap<Int, ClassScore>()
        for (result in classifier.classify(data).classificationResults()) {
            for (head in result.classifications()) {
                for (c in head.categories()) {
                    val prev = best[c.index()]
                    if (prev == null || c.score() > prev.score) best[c.index()] = ClassScore(c.index(), c.categoryName(), c.score())
                }
            }
        }
        return best.values.toList()
    }

    override fun close() = classifier.close()

    private companion object {
        const val MODEL = "yamnet.tflite"
    }
}
