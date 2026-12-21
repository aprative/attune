"""Voiceprints: enrollment averaging, cosine matching, and speaker keys per conversation."""
import uuid
from dataclasses import dataclass, field

import numpy as np

from .diarize import EMBEDDING_MODEL_ID, normalize

ME = "me"


@dataclass
class Voiceprint:
    person_id: str
    label: str
    display_name: str
    embedding: np.ndarray  # L2-normalized
    sources: list[str] = field(default_factory=list)
    model: str = EMBEDDING_MODEL_ID

    @property
    def speaker_key(self) -> str:
        return ME if self.label == ME else f"person:{self.person_id}"

    def plaintext(self) -> dict:
        return {
            "v": 1,
            "personId": self.person_id,
            "label": self.label,
            "model": self.model,
            "embedding": [float(x) for x in self.embedding],
            "sources": self.sources,
        }

    @classmethod
    def from_plaintext(cls, data: dict, display_name: str | None) -> "Voiceprint":
        return cls(
            person_id=data["personId"],
            label=data["label"],
            display_name=display_name or data["label"],
            embedding=normalize(np.asarray(data["embedding"], dtype=np.float32)),
            sources=list(data.get("sources", [])),
            model=data.get("model", ""),
        )


def _same_label(a: str, b: str) -> bool:
    return a.strip().casefold() == b.strip().casefold()


def enroll(voiceprints: list[Voiceprint], label: str, embedding: np.ndarray, clip_id: str) -> Voiceprint:
    """Adds an enrollment embedding to the voiceprint with this label (creating it if needed).

    The stored embedding is the running mean of all enrollment embeddings, re-normalized.
    A voiceprint from a different embedding model is replaced rather than averaged.
    """
    label = ME if _same_label(label, ME) else label.strip()
    existing = next((v for v in voiceprints if _same_label(v.label, label)), None)
    if existing is None:
        existing = Voiceprint(person_id=str(uuid.uuid4()), label=label, display_name=label, embedding=embedding)
        voiceprints.append(existing)
        existing.sources = [clip_id]
        return existing
    if clip_id in existing.sources:
        return existing
    if existing.model != EMBEDDING_MODEL_ID:
        existing.embedding, existing.sources, existing.model = embedding, [clip_id], EMBEDDING_MODEL_ID
        return existing
    n = len(existing.sources)
    existing.embedding = normalize((existing.embedding * n + embedding) / (n + 1))
    existing.sources.append(clip_id)
    return existing


def display_names(voiceprints: list[Voiceprint]) -> dict[str, str]:
    return {v.speaker_key: ("Me" if v.label == ME else v.display_name) for v in voiceprints}


def best_match(embedding: np.ndarray, voiceprints: list[Voiceprint], threshold: float) -> Voiceprint | None:
    best, best_score = None, threshold
    for v in voiceprints:
        if v.model != EMBEDDING_MODEL_ID:
            continue
        score = float(np.dot(embedding, v.embedding))
        if score >= best_score:
            best, best_score = v, score
    return best


class SpeakerLabeler:
    """Maps diarized clusters to speaker keys for one conversation.

    Clusters are diarized per clip, so unmatched clusters in different clips are linked into the same
    `unknown:<n>` when their embeddings are similar enough.
    """

    def __init__(self, voiceprints: list[Voiceprint], match_threshold: float, link_threshold: float):
        self.voiceprints = voiceprints
        self.match_threshold = match_threshold
        self.link_threshold = link_threshold
        self.unknowns: list[tuple[str, np.ndarray, int]] = []  # key, summed embedding, count

    def key_for(self, embedding: np.ndarray) -> str:
        match = best_match(embedding, self.voiceprints, self.match_threshold)
        if match is not None:
            return match.speaker_key
        best_i, best_score = None, self.link_threshold
        for i, (_, total, count) in enumerate(self.unknowns):
            score = float(np.dot(embedding, normalize(total / count)))
            if score >= best_score:
                best_i, best_score = i, score
        if best_i is None:
            key = f"unknown:{len(self.unknowns) + 1}"
            self.unknowns.append((key, embedding.copy(), 1))
            return key
        key, total, count = self.unknowns[best_i]
        self.unknowns[best_i] = (key, total + embedding, count + 1)
        return key
