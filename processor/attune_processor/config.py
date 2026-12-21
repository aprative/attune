"""Runtime configuration, read from environment variables (unset or empty means default)."""
import os
from dataclasses import dataclass, field
from pathlib import Path

_DEFAULT_MODELS = Path(__file__).resolve().parent.parent / "models"


def _env(name: str, default: str) -> str:
    return os.environ.get(name) or default


@dataclass(frozen=True)
class Config:
    web_base: str = field(default_factory=lambda: _env("WEB_BASE", "").rstrip("/"))
    processor_token: str = field(default_factory=lambda: _env("PROCESSOR_TOKEN", ""))
    # Tinfoil's encrypted persistent volume. Only the key pair is ever written here.
    data_dir: Path = field(default_factory=lambda: Path(_env("DATA_DIR", "/data")))
    models_dir: Path = field(default_factory=lambda: Path(_env("MODELS_DIR", str(_DEFAULT_MODELS))))
    # A model directory name under MODELS_DIR, or an absolute path.
    whisper_model: str = field(default_factory=lambda: _env("WHISPER_MODEL", "whisper-large-v3-turbo"))
    cpu_threads: int = field(default_factory=lambda: int(_env("CPU_THREADS", str(os.cpu_count() or 4))))
    # Cosine similarity needed to match a diarized cluster to an enrolled voiceprint. On the test voices,
    # same-speaker scores were 0.81-0.96 and different-speaker scores 0.21-0.31.
    match_threshold: float = field(default_factory=lambda: float(_env("VOICE_MATCH_THRESHOLD", "0.5")))
    # Cosine similarity needed to treat unmatched clusters in different chunks as the same unknown speaker.
    unknown_link_threshold: float = field(default_factory=lambda: float(_env("UNKNOWN_LINK_THRESHOLD", "0.6")))
    # sherpa-onnx FastClustering distance threshold; larger merges more aggressively.
    cluster_threshold: float = field(default_factory=lambda: float(_env("DIARIZATION_CLUSTER_THRESHOLD", "0.5")))

    @property
    def whisper_path(self) -> Path:
        p = Path(self.whisper_model)
        return p if p.is_absolute() else self.models_dir / p

    @property
    def key_path(self) -> Path:
        return self.data_dir / "keys" / "processor.key"
