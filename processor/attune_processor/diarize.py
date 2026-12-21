"""sherpa-onnx offline speaker diarization plus one embedding per diarized cluster."""
from dataclasses import dataclass
from pathlib import Path

import numpy as np
import onnxruntime
import sherpa_onnx

from .audio import SAMPLE_RATE

# ONNX Runtime ships Microsoft telemetry; nothing should leave the enclave except calls to the web app.
onnxruntime.disable_telemetry_events()

SEGMENTATION_FILE = "segmentation-3.0.onnx"
EMBEDDING_FILE = "speaker-embedding.onnx"
# Recorded in voiceprints so embeddings from a different model are never compared.
EMBEDDING_MODEL_ID = "3dspeaker_speech_campplus_sv_en_voxceleb_16k"
# Cap on audio fed to the embedding extractor per cluster; more adds time, not accuracy.
MAX_EMBED_SECONDS = 60.0


@dataclass(frozen=True)
class Turn:
    start: float  # seconds from clip start
    end: float
    cluster: int


@dataclass
class Cluster:
    index: int
    embedding: np.ndarray  # L2-normalized
    talk_seconds: float


@dataclass
class Diarization:
    turns: list[Turn]
    clusters: dict[int, Cluster]


def normalize(v: np.ndarray) -> np.ndarray:
    n = float(np.linalg.norm(v))
    return v / n if n > 0 else v


class Diarizer:
    def __init__(self, models_dir: Path, cpu_threads: int, cluster_threshold: float):
        seg = str(models_dir / SEGMENTATION_FILE)
        emb = str(models_dir / EMBEDDING_FILE)
        config = sherpa_onnx.OfflineSpeakerDiarizationConfig(
            segmentation=sherpa_onnx.OfflineSpeakerSegmentationModelConfig(
                pyannote=sherpa_onnx.OfflineSpeakerSegmentationPyannoteModelConfig(model=seg),
                num_threads=cpu_threads,
            ),
            embedding=sherpa_onnx.SpeakerEmbeddingExtractorConfig(model=emb, num_threads=cpu_threads),
            clustering=sherpa_onnx.FastClusteringConfig(num_clusters=-1, threshold=cluster_threshold),
            min_duration_on=0.3,
            min_duration_off=0.5,
        )
        if not config.validate():
            raise RuntimeError(f"invalid diarization config (models in {models_dir}?)")
        self.sd = sherpa_onnx.OfflineSpeakerDiarization(config)
        self.extractor = sherpa_onnx.SpeakerEmbeddingExtractor(
            sherpa_onnx.SpeakerEmbeddingExtractorConfig(model=emb, num_threads=cpu_threads)
        )

    def embed(self, samples: np.ndarray) -> np.ndarray:
        stream = self.extractor.create_stream()
        stream.accept_waveform(SAMPLE_RATE, samples)
        stream.input_finished()
        return normalize(np.array(self.extractor.compute(stream), dtype=np.float32))

    def run(self, samples: np.ndarray) -> Diarization:
        if len(samples) < SAMPLE_RATE:
            return Diarization(turns=[], clusters={})
        result = self.sd.process(samples).sort_by_start_time()
        turns = [Turn(start=s.start, end=s.end, cluster=s.speaker) for s in result]

        clusters = {}
        for index in sorted({t.cluster for t in turns}):
            own = [t for t in turns if t.cluster == index]
            pieces, total = [], 0.0
            for t in sorted(own, key=lambda t: t.end - t.start, reverse=True):
                if total >= MAX_EMBED_SECONDS:
                    break
                pieces.append(samples[int(t.start * SAMPLE_RATE) : int(t.end * SAMPLE_RATE)])
                total += t.end - t.start
            talk = sum(t.end - t.start for t in own)
            clusters[index] = Cluster(index=index, embedding=self.embed(np.concatenate(pieces)), talk_seconds=talk)
        return Diarization(turns=turns, clusters=clusters)
