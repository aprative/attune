"""One batch: decrypt pending clips, enroll voiceprints, build conversations, return the results payload."""
import logging
import time
import uuid
from dataclasses import dataclass, field
from typing import Callable

import numpy as np

from . import audio, crypto
from .chunks import ChunkBuilder, Piece, plan_chunks, to_conversation_ms
from .config import Config
from .conversations import (Conversation, LabeledWord, group_clips, merge_segments, ms_between, parse_time,
                            speaker_for_word)
from .diarize import Diarization, Diarizer, Turn
from .keys import KeyPair
from .speakers import ME, SpeakerLabeler, Voiceprint, display_names, enroll
from .transcribe import Transcriber

log = logging.getLogger(__name__)


@dataclass
class Metrics:
    """Audio seconds and wall-clock seconds per stage (model loading excluded)."""
    transcribed_audio: float = 0.0
    transcribe_seconds: float = 0.0
    diarized_audio: float = 0.0
    diarize_seconds: float = 0.0

    def add(self, other: "Metrics") -> None:
        for name in self.__dataclass_fields__:
            setattr(self, name, getattr(self, name) + getattr(other, name))


@dataclass
class BatchOutcome:
    results: dict
    failed_clip_ids: set[str] = field(default_factory=set)  # left pending (could not download or decrypt)
    metrics: Metrics = field(default_factory=Metrics)

    @property
    def progressed(self) -> bool:
        r = self.results
        return bool(r["processedClipIds"] or r["discardedClipIds"] or r["voiceprints"])


@dataclass
class DiarizedChunk:
    clips: list[tuple[dict, bytes]]  # (clip meta, plaintext M4A) - kept in RAM only
    pieces: list[Piece]
    diarization: Diarization
    keys: dict[int, str]  # cluster -> speaker key


class ClipUnavailable(Exception):
    pass


class Pipeline:
    def __init__(self, cfg: Config, keypair: KeyPair):
        self.cfg = cfg
        self.keypair = keypair
        self._transcriber: Transcriber | None = None
        self._diarizer: Diarizer | None = None

    # Models load on first use so /public-key and /status answer immediately after boot.
    @property
    def transcriber(self) -> Transcriber:
        if self._transcriber is None:
            self._transcriber = Transcriber(str(self.cfg.whisper_path), self.cfg.cpu_threads)
        return self._transcriber

    @property
    def diarizer(self) -> Diarizer:
        if self._diarizer is None:
            self._diarizer = Diarizer(self.cfg.models_dir, self.cfg.cpu_threads, self.cfg.cluster_threshold)
        return self._diarizer

    def process_batch(self, pending: dict, fetch_blob: Callable[[str], bytes], hold_last_group: bool = False) -> BatchOutcome:
        recipients = {"processor": self.keypair.public_key, "user": crypto.b64d(pending["userPublicKey"])}
        outcome = BatchOutcome(results={"processedClipIds": [], "discardedClipIds": [], "voiceprints": [], "conversations": []})
        results = outcome.results
        voiceprints = self._load_voiceprints(pending.get("voiceprints", []))

        clips = pending.get("clips", [])
        enrollments = sorted((c for c in clips if c.get("kind") == "enrollment"), key=lambda c: c["startedAt"])
        speech = [c for c in clips if c.get("kind") != "enrollment"]

        changed: dict[str, Voiceprint] = {}
        for clip in enrollments:
            try:
                samples = self._decode(self._open_clip(clip, fetch_blob))
            except ClipUnavailable:
                outcome.failed_clip_ids.add(clip["clipId"])
                continue
            embedding = self._enrollment_embedding(samples, outcome.metrics)
            if embedding is not None:
                vp = enroll(voiceprints, clip.get("personLabel") or ME, embedding, clip["clipId"])
                changed[vp.person_id] = vp
            else:
                log.warning("enrollment clip %s has no usable speech", clip["clipId"])
            results["processedClipIds"].append(clip["clipId"])

        for vp in changed.values():
            results["voiceprints"].append({
                "personId": vp.person_id,
                "label": vp.label,
                "envelope_with_ct": crypto.encrypt_json(vp.plaintext(), vp.person_id, recipients),
            })

        groups = group_clips(speech)
        # A full page may cut the newest conversation in half; leave it pending for the next page.
        if hold_last_group and len(groups) > 1:
            groups = groups[:-1]

        has_me = any(v.label == ME for v in voiceprints)
        for group in groups:
            ids = [c["clipId"] for c in group]
            if not has_me:  # legal guardrail: nothing is decrypted or transcribed until "me" is enrolled
                results["discardedClipIds"].extend(ids)
                continue
            conversation = self._conversation(group, voiceprints, fetch_blob, outcome)
            if conversation is None:
                continue  # every clip failed to open; all stay pending
            if not conversation.me_detected:  # legal guardrail: the owner must be part of it
                results["discardedClipIds"].extend(conversation.clip_ids)
                continue
            transcript = conversation.transcript(display_names(voiceprints))
            results["processedClipIds"].extend(conversation.clip_ids)
            results["conversations"].append({
                "conversationId": conversation.conversation_id,
                "startedAt": transcript["startedAt"],
                "endedAt": transcript["endedAt"],
                "clipIds": conversation.clip_ids,
                "transcript": crypto.encrypt_json(transcript, conversation.conversation_id, recipients),
                "stats": conversation.stats(),
            })
        return outcome

    def _load_voiceprints(self, items: list[dict]) -> list[Voiceprint]:
        out = []
        for item in items:
            try:
                data = crypto.decrypt_json(item["envelope_with_ct"], item["personId"], "processor",
                                           self.keypair.public_key, self.keypair.secret_key)
                out.append(Voiceprint.from_plaintext(data, item.get("displayName")))
            except Exception:  # e.g. sealed to an older processor key
                log.exception("cannot decrypt voiceprint %s; ignoring it", item.get("personId"))
        return out

    def _open_clip(self, clip: dict, fetch_blob: Callable[[str], bytes]) -> bytes:
        """Downloads and decrypts a clip; returns the plaintext M4A bytes."""
        try:
            ct = fetch_blob(clip["blobUrl"])
            return crypto.decrypt(clip["envelope"], ct, clip["clipId"], "processor",
                                  self.keypair.public_key, self.keypair.secret_key)
        except Exception as e:
            log.error("clip %s unavailable (%s); leaving it pending", clip["clipId"], type(e).__name__)
            raise ClipUnavailable from e

    def _decode(self, data: bytes) -> np.ndarray:
        try:
            return audio.decode(data)
        except Exception:
            # Decrypts but does not decode: no recoverable content, so it is treated as silence.
            log.exception("clip audio is corrupt")
            return np.zeros(0, dtype=np.float32)

    def _diarize(self, samples: np.ndarray, metrics: Metrics) -> Diarization:
        diarizer = self.diarizer
        t0 = time.perf_counter()
        d = diarizer.run(samples)
        metrics.diarize_seconds += time.perf_counter() - t0
        metrics.diarized_audio += len(samples) / audio.SAMPLE_RATE
        return d

    def _enrollment_embedding(self, samples: np.ndarray, metrics: Metrics) -> np.ndarray | None:
        d = self._diarize(samples, metrics)
        if not d.clusters:
            return None
        # The enrolled person is the one talking most; brief background voices are ignored.
        return max(d.clusters.values(), key=lambda c: c.talk_seconds).embedding

    def _chunk_samples(self, clips: list[tuple[dict, bytes]], started) -> ChunkBuilder:
        builder = ChunkBuilder()
        for clip, data in clips:
            builder.add(clip["clipId"], self._decode(data), ms_between(started, parse_time(clip["startedAt"])))
        return builder

    def _conversation(self, group: list[dict], voiceprints: list[Voiceprint], fetch_blob, outcome: BatchOutcome) -> Conversation | None:
        opened: list[tuple[dict, bytes]] = []
        for clip in group:
            try:
                opened.append((clip, self._open_clip(clip, fetch_blob)))
            except ClipUnavailable:
                outcome.failed_clip_ids.add(clip["clipId"])
        if not opened:
            return None
        started = min(parse_time(c["startedAt"]) for c, _ in opened)
        conversation = Conversation(
            conversation_id=str(uuid.uuid4()),
            started_at=started,
            ended_at=max(parse_time(c["endedAt"]) for c, _ in opened),
            clip_ids=[c["clipId"] for c, _ in opened],
            segments=[],
            music_ms=sum(round(c.get("durationMs", 0) * (c.get("sound") or {}).get("musicRatio", 0)) for c, _ in opened),
        )

        # Pass 1: who is speaking. Transcription (the expensive, privacy-sensitive step) runs only if "me" is.
        labeler = SpeakerLabeler(voiceprints, self.cfg.match_threshold, self.cfg.unknown_link_threshold)
        chunks: list[DiarizedChunk] = []
        for batch in plan_chunks(opened, lambda item: item[0].get("durationMs", 0) / 1000):
            builder = self._chunk_samples(batch, started)
            d = self._diarize(builder.samples(), outcome.metrics)
            keys = {k: labeler.key_for(c.embedding) for k, c in d.clusters.items()}
            chunks.append(DiarizedChunk(batch, builder.pieces, d, keys))
        if not any(ME in c.keys.values() for c in chunks):
            return conversation

        # Pass 2: transcribe and attribute each word to a diarized speaker.
        words: list[LabeledWord] = []
        for chunk in chunks:
            samples = self._chunk_samples(chunk.clips, started).samples()
            words.extend(self._labeled_words(samples, chunk, labeler, outcome.metrics))
        conversation.segments = merge_segments(words)
        conversation.finalize()
        return conversation

    def _labeled_words(self, samples: np.ndarray, chunk: DiarizedChunk, labeler: SpeakerLabeler, metrics: Metrics) -> list[LabeledWord]:
        transcriber = self.transcriber
        t0 = time.perf_counter()
        words = transcriber.words(samples)
        metrics.transcribe_seconds += time.perf_counter() - t0
        metrics.transcribed_audio += len(samples) / audio.SAMPLE_RATE
        if not words:
            return []
        turns, keys = chunk.diarization.turns, chunk.keys
        if not turns:
            # Speech too short or quiet for diarization: one speaker for the whole chunk.
            seconds = len(samples) / audio.SAMPLE_RATE
            turns = [Turn(0.0, seconds, 0)]
            keys = {0: labeler.key_for(self.diarizer.embed(samples))}
        out = []
        for w in words:
            turn = turns[speaker_for_word(w.start, w.end, turns)]
            s = to_conversation_ms(chunk.pieces, w.start)
            out.append(LabeledWord(speaker=keys[turn.cluster], w=w.text, s=s,
                                   e=max(s, to_conversation_ms(chunk.pieces, w.end))))
        return out
