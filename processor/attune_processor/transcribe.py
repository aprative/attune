"""faster-whisper transcription with word timestamps."""
from dataclasses import dataclass

import numpy as np
from faster_whisper import WhisperModel

from .audio import SAMPLE_RATE

# English bias: auto-detect the language, but below this confidence fall back to English (the owner speaks English most of the time).
LANGUAGE_CONFIDENCE = 0.6


@dataclass(frozen=True)
class Word:
    text: str
    start: float  # seconds from clip start
    end: float


class Transcriber:
    def __init__(self, model_path: str, cpu_threads: int):
        self.model = WhisperModel(model_path, device="cpu", compute_type="int8", cpu_threads=cpu_threads)

    def _language(self, samples: np.ndarray) -> str:
        try:
            language, probability, _ = self.model.detect_language(samples, vad_filter=True)
        except (ValueError, IndexError):  # no speech left after VAD
            return "en"
        return language if probability >= LANGUAGE_CONFIDENCE else "en"

    def words(self, samples: np.ndarray) -> list[Word]:
        if len(samples) < SAMPLE_RATE // 2:
            return []
        segments, _ = self.model.transcribe(
            samples,
            language=self._language(samples),
            word_timestamps=True,
            vad_filter=True,
            condition_on_previous_text=False,
            beam_size=5,
        )
        out = []
        for segment in segments:
            for w in segment.words or []:
                text = w.word.strip()
                if text:
                    out.append(Word(text=text, start=float(w.start), end=float(w.end)))
        return out
