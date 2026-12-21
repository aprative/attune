"""End-to-end: TTS speech -> M4A -> phone-style encryption -> real pipeline via the HTTP app -> fake web API.

Needs Windows (SAPI voices) and the models in processor/models (scripts/download_models.py fetches them).
Run with `-s` to see the measured speeds.
"""
import difflib
import json
import re
import sys
import time
import uuid
from datetime import datetime, timedelta, timezone
from pathlib import Path

import httpx
import nacl.public
import numpy as np
import pytest

from attune_processor import audio, crypto
from attune_processor.app import create_app
from attune_processor.config import Config
from attune_processor.conversations import format_time
from attune_processor.webapi import WebApi

pytestmark = [pytest.mark.e2e, pytest.mark.skipif(sys.platform != "win32", reason="needs Windows SAPI voices")]

WEB = "https://web.example.test"
BLOB = "https://blob.example.test"
TOKEN = "test-processor-token"
ME_VOICE, ALEX_VOICE = "Microsoft David Desktop", "Microsoft Zira Desktop"
SR = audio.SAMPLE_RATE

ENROLL_ME = [
    "Hi, this is my voice enrollment for the recorder.",
    "I usually talk with my kids after school and with my wife in the evening.",
    "The quick brown fox jumps over the lazy dog near the river bank.",
    "Please remember this voice so you can tell when I am speaking.",
]
ENROLL_ALEX = [
    "Hello, I am Alex and this is a short sample of how I speak.",
    "On weekends I like to go hiking and then cook a big dinner.",
    "She sells sea shells by the sea shore every summer morning.",
    "That should be enough audio for you to learn my voice.",
]
CONVERSATION = [  # (speaker, line); split into two clips after the fourth line
    ("me", "Hey Alex, how was your day at work?"),
    ("alex", "It was pretty busy, we had three meetings before lunch."),
    ("me", "That sounds exhausting. Did you get to eat anything?"),
    ("alex", "Just a sandwich at my desk, but the afternoon was calmer."),
    ("me", "Do you want to go for a walk after dinner tonight?"),
    ("alex", "Sure, let's take the dog to the park around seven."),
    ("me", "Great, I will start cooking the pasta now."),
    ("alex", "Thanks, I will set the table and feed the dog."),
]
ALEX_ALONE = ["I am on the phone with the bank about the mortgage payment.",
              "Yes, the account number ends in four five six."]


def normalize_words(text: str) -> list[str]:
    return re.findall(r"[a-z0-9']+", text.lower())


class FakeWebApp:
    def __init__(self, user_pk: bytes):
        self.user_pk = user_pk
        self.clips: dict[str, tuple[dict, bytes]] = {}
        self.voiceprints: dict[str, dict] = {}
        self.results: list[dict] = []
        self.registered_key: dict | None = None

    def add_clip(self, meta: dict, ct: bytes) -> None:
        self.clips[meta["clipId"]] = (meta, ct)

    def __call__(self, request: httpx.Request) -> httpx.Response:
        url = str(request.url)
        if url.startswith(BLOB):
            assert "authorization" not in request.headers, "processor token leaked to blob host"
            meta, ct = self.clips[request.url.path.rsplit("/", 1)[1]]
            return httpx.Response(200, content=ct)
        assert request.headers.get("authorization") == f"Bearer {TOKEN}"
        path = request.url.path
        if path == "/api/processor/key" and request.method == "POST":
            body = json.loads(request.content)
            if self.registered_key and self.registered_key != body:
                return httpx.Response(409)
            self.registered_key = body
            return httpx.Response(200, json={})
        if path == "/api/processor/pending":
            clips = sorted((m for m, _ in self.clips.values()), key=lambda m: m["startedAt"])
            return httpx.Response(200, json={
                "clips": [{k: m[k] for k in ("clipId", "kind", "personLabel", "startedAt", "endedAt", "durationMs",
                                             "blobUrl", "envelope")} for m in clips][:500],
                "voiceprints": [{"personId": v["personId"], "label": v["label"], "displayName": v["label"].title(),
                                 "envelope_with_ct": v["envelope_with_ct"]} for v in self.voiceprints.values()],
                "userPublicKey": crypto.b64e(self.user_pk),
            })
        if path == "/api/processor/results":
            body = json.loads(request.content)
            assert set(body) == {"processedClipIds", "discardedClipIds", "voiceprints", "conversations"}
            self.results.append(body)
            for cid in body["processedClipIds"] + body["discardedClipIds"]:
                self.clips.pop(cid)
            for v in body["voiceprints"]:
                self.voiceprints[v["personId"]] = v
            return httpx.Response(200, json={})
        return httpx.Response(404)


def phone_clip(samples: np.ndarray, kind: str, started: datetime, recipients: dict, label: str | None = None):
    clip_id = str(uuid.uuid4())
    duration_ms = round(len(samples) / SR * 1000)
    envelope, ct = crypto.encrypt(audio.encode_m4a(samples), clip_id, recipients)
    meta = {"clipId": clip_id, "kind": kind, "personLabel": label,
            "startedAt": format_time(started), "endedAt": format_time(started + timedelta(milliseconds=duration_ms)),
            "durationMs": duration_ms, "codec": "aac-lc/m4a", "sampleRate": SR,
            "blobUrl": f"{BLOB}/{clip_id}", "envelope": envelope}
    return meta, ct


def join(parts: list[np.ndarray], gap_s: float, rng) -> tuple[np.ndarray, list[tuple[int, int]]]:
    """Concatenates utterances with silence; returns audio (with faint noise) and each part's (start, end) ms."""
    gap = np.zeros(int(gap_s * SR), dtype=np.float32)
    chunks, spans, pos = [gap], [], len(gap)
    for p in parts:
        spans.append((round(pos / SR * 1000), round((pos + len(p)) / SR * 1000)))
        chunks += [p, gap]
        pos += len(p) + len(gap)
    out = np.concatenate(chunks)
    return (out + rng.normal(0, 0.003, len(out))).astype(np.float32), spans


def wait_done(client, timeout=900) -> dict:
    deadline = time.time() + timeout
    while time.time() < deadline:
        status = client.get("/status").json()
        if status["state"] in ("done", "error"):
            return status
        time.sleep(0.5)
    raise TimeoutError("run did not finish")


@pytest.fixture(scope="module")
def models_dir() -> Path:
    path = Config().models_dir
    if not (path / "whisper-large-v3-turbo" / "model.bin").exists():
        from scripts.download_models import download

        download(path)
    return path


def test_end_to_end(tmp_path, models_dir):
    from tests.tts import installed_voices, synthesize

    voices = installed_voices()
    if ME_VOICE not in voices or ALEX_VOICE not in voices:
        pytest.skip(f"needs SAPI voices {ME_VOICE} and {ALEX_VOICE}; have {voices}")

    jobs = ([(ME_VOICE, t) for t in ENROLL_ME] + [(ALEX_VOICE, t) for t in ENROLL_ALEX]
            + [(ME_VOICE if s == "me" else ALEX_VOICE, t) for s, t in CONVERSATION] + [(ALEX_VOICE, t) for t in ALEX_ALONE])
    speech = synthesize(jobs, tmp_path / "tts")
    n_me, n_alex, n_conv = len(ENROLL_ME), len(ENROLL_ALEX), len(CONVERSATION)
    rng = np.random.default_rng(0)
    enroll_me, _ = join(speech[:n_me], 0.5, rng)
    enroll_alex, _ = join(speech[n_me:n_me + n_alex], 0.5, rng)
    conv = speech[n_me + n_alex:n_me + n_alex + n_conv]
    part1, spans1 = join(conv[:4], 0.6, rng)
    part2, spans2 = join(conv[4:], 0.6, rng)
    alone, _ = join(speech[-len(ALEX_ALONE):], 0.6, rng)

    user = nacl.public.PrivateKey.generate()
    upk = bytes(user.public_key)
    web = FakeWebApp(upk)
    cfg = Config(web_base=WEB, processor_token=TOKEN, data_dir=tmp_path / "data", models_dir=models_dir)
    api = WebApi(WEB, TOKEN, transport=httpx.MockTransport(web))
    app = create_app(cfg, api=api)

    from fastapi.testclient import TestClient

    t0 = datetime(2026, 12, 20, 9, 0, tzinfo=timezone.utc)
    # The processor key is only known after boot, so the phone encrypts after reading /public-key.
    with TestClient(app) as client:
        pk_info = client.get("/public-key").json()
        assert web.registered_key == pk_info
        recipients = {"processor": crypto.b64d(pk_info["publicKey"]), "user": upk}
        wait_done(client)  # boot run with an empty queue

        enroll_clips = [phone_clip(enroll_me, "enrollment", t0, recipients, "me"),
                        phone_clip(enroll_alex, "enrollment", t0 + timedelta(minutes=1), recipients, "Alex")]
        for meta, ct in enroll_clips:
            web.add_clip(meta, ct)
        assert client.post("/run").status_code == 401
        assert client.post("/run", headers={"Authorization": f"Bearer {TOKEN}"}).status_code == 202
        status = wait_done(client)
        assert status["state"] == "done" and status["clips"] == 2, status
        people = {v["label"]: v["personId"] for v in web.voiceprints.values()}
        assert set(people) == {"me", "Alex"}

        c1_start = t0 + timedelta(hours=1)
        c1 = phone_clip(part1, "speech", c1_start, recipients)
        c2_start = c1_start + timedelta(seconds=len(part1) / SR + 40)  # 40 s later: same conversation
        c2 = phone_clip(part2, "speech", c2_start, recipients)
        c3 = phone_clip(alone, "speech", c1_start + timedelta(hours=1), recipients)  # no "me": discarded
        for meta, ct in (c1, c2, c3):
            web.add_clip(meta, ct)
        assert client.post("/run", headers={"Authorization": f"Bearer {TOKEN}"}).status_code == 202
        status = wait_done(client)
        assert status["state"] == "done" and status["clips"] == 3, status
        metrics = app.state.runner.metrics

    final = web.results[-1]
    assert final["discardedClipIds"] == [c3[0]["clipId"]]
    assert sorted(final["processedClipIds"]) == sorted([c1[0]["clipId"], c2[0]["clipId"]])
    (conversation,) = final["conversations"]
    assert conversation["clipIds"] == [c1[0]["clipId"], c2[0]["clipId"]]

    t = crypto.decrypt_json(conversation["transcript"], conversation["conversationId"], "user", upk, bytes(user))
    expected_key = {"me": "me", "alex": f"person:{people['Alex']}"}
    assert t["speakers"] == {"me": {"displayName": "Me"}, expected_key["alex"]: {"displayName": "Alex"}}

    # Text: roughly right.
    got = normalize_words(" ".join(s["text"] for s in t["segments"]))
    want = normalize_words(" ".join(line for _, line in CONVERSATION))
    similarity = difflib.SequenceMatcher(a=want, b=got).ratio()

    # Speakers: each word lands on the scripted speaker of the line it falls in.
    offset2 = round((c2_start - c1_start).total_seconds() * 1000)
    spans = spans1 + [(s + offset2, e + offset2) for s, e in spans2]
    correct = total = 0
    for seg in t["segments"]:
        for w in seg["words"]:
            mid = (w["s"] + w["e"]) / 2
            line = next((i for i, (s, e) in enumerate(spans) if s - 300 <= mid <= e + 300), None)
            if line is not None:
                total += 1
                correct += seg["speakerKey"] == expected_key[CONVERSATION[line][0]]
    attribution = correct / max(total, 1)

    stats = conversation["stats"]
    print(f"\ntext similarity {similarity:.3f}; speaker attribution {attribution:.3f} ({correct}/{total} words)")
    print(f"transcription: {metrics.transcribed_audio:.1f} s audio in {metrics.transcribe_seconds:.1f} s "
          f"= {metrics.transcribed_audio / metrics.transcribe_seconds:.2f}x realtime")
    print(f"diarization:   {metrics.diarized_audio:.1f} s audio in {metrics.diarize_seconds:.1f} s "
          f"= {metrics.diarized_audio / metrics.diarize_seconds:.2f}x realtime")
    print("stats:", stats)
    for seg in t["segments"]:
        print(f"  [{seg['startMs']:>6}-{seg['endMs']:>6}] {seg['speakerKey'][:14]:<14} {seg['text']}")

    assert similarity >= 0.85
    assert attribution >= 0.9
    assert stats["meDetected"] is True and stats["speechMs"] > 10_000 and stats["turns"] >= 6
    talk = {s["speakerKey"]: s for s in stats["speakers"]}
    assert set(talk) == set(expected_key.values())
    assert all(s["talkMs"] > 3000 and s["words"] >= 20 and s["turns"] >= 3 for s in talk.values())
