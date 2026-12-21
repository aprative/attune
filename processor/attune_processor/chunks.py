"""Concatenating a conversation's clips into chunks, and mapping chunk time back to conversation time.

Whisper always encodes 30 s windows and phone clips are often shorter, so transcribing clip by clip wastes most
of the compute. Consecutive clips are joined (with a short silence between them) into chunks of up to
MAX_CHUNK_SECONDS, which also lets diarization see more of each voice at once.
"""
from dataclasses import dataclass, field
from typing import Callable, TypeVar

import numpy as np

from .audio import SAMPLE_RATE

MAX_CHUNK_SECONDS = 20 * 60
SPACER_SECONDS = 1.0

T = TypeVar("T")


@dataclass(frozen=True)
class Piece:
    clip_id: str
    start: float  # seconds into the chunk
    length: float
    offset_ms: int  # clip start, in ms from conversation start


@dataclass
class ChunkBuilder:
    pieces: list[Piece] = field(default_factory=list)
    parts: list[np.ndarray] = field(default_factory=list)
    seconds: float = 0.0

    def add(self, clip_id: str, samples: np.ndarray, offset_ms: int) -> None:
        if self.parts:
            self.parts.append(np.zeros(int(SPACER_SECONDS * SAMPLE_RATE), dtype=np.float32))
            self.seconds += SPACER_SECONDS
        self.pieces.append(Piece(clip_id, self.seconds, len(samples) / SAMPLE_RATE, offset_ms))
        self.parts.append(samples)
        self.seconds += len(samples) / SAMPLE_RATE

    def samples(self) -> np.ndarray:
        return np.concatenate(self.parts) if self.parts else np.zeros(0, dtype=np.float32)


def plan_chunks(items: list[T], seconds: Callable[[T], float]) -> list[list[T]]:
    """Splits consecutive items into runs whose total duration stays within MAX_CHUNK_SECONDS."""
    runs: list[list[T]] = []
    total = 0.0
    for item in items:
        length = seconds(item)
        if runs and total + length <= MAX_CHUNK_SECONDS:
            runs[-1].append(item)
            total += length + SPACER_SECONDS
        else:
            runs.append([item])
            total = length + SPACER_SECONDS
    return runs


def to_conversation_ms(pieces: list[Piece], t: float) -> int:
    """Chunk time (s) -> ms from conversation start. Times in a spacer snap to the nearest clip edge."""
    piece = min(pieces, key=lambda p: max(p.start - t, t - (p.start + p.length), 0.0))
    within = min(max(t - piece.start, 0.0), piece.length)
    return piece.offset_ms + round(within * 1000)
