"""Grouping, merging, exclusion, stats and guardrail logic with synthetic inputs (no models)."""
import nacl.public
import numpy as np

from attune_processor import crypto
from attune_processor.config import Config
from attune_processor.conversations import (
    Conversation, LabeledWord, Segment, compute_stats, excluded_speakers, group_clips, merge_segments,
    speaker_for_word,
)
from attune_processor.diarize import Cluster, Diarization, Turn
from attune_processor.keys import KeyPair
from attune_processor.pipeline import Pipeline
from attune_processor.speakers import SpeakerLabeler, Voiceprint, enroll
from attune_processor.transcribe import Word

E = np.eye(4, dtype=np.float32)  # orthogonal "voices": 0 = me, 1 = Alex, 2 = TV


def clip(cid, start, end, kind="speech", **extra):
    return {"clipId": cid, "kind": kind, "startedAt": start, "endedAt": end, "durationMs": 1000,
            "blobUrl": f"https://blob/{cid}", "envelope": {}, **extra}


def w(speaker, s, e, text="x"):
    return LabeledWord(speaker, text, s, e)


# --- grouping -----------------------------------------------------------------------------------------

def test_group_splits_on_gap_over_five_minutes():
    clips = [
        clip("c", "2026-12-20T10:10:00.000Z", "2026-12-20T10:11:00.000Z"),
        clip("a", "2026-12-20T10:00:00.000Z", "2026-12-20T10:01:00.000Z"),
        clip("b", "2026-12-20T10:06:00.000Z", "2026-12-20T10:07:00.000Z"),  # gap exactly 5 min: same convo
        clip("d", "2026-12-20T10:16:00.001Z", "2026-12-20T10:17:00.000Z"),  # gap 5 min + 1 ms: new convo
    ]
    groups = group_clips(clips)
    assert [[c["clipId"] for c in g] for g in groups] == [["a", "b", "c"], ["d"]]


# --- word assignment and merging ----------------------------------------------------------------------

def test_word_goes_to_most_overlapping_turn_or_nearest():
    turns = [Turn(0.0, 1.0, 0), Turn(0.8, 2.0, 1), Turn(5.0, 6.0, 0)]
    assert speaker_for_word(0.85, 1.5, turns) == 1
    assert speaker_for_word(0.1, 0.5, turns) == 0
    assert speaker_for_word(3.9, 4.1, turns) == 2  # no overlap: nearest turn
    assert speaker_for_word(0.0, 1.0, []) is None


def test_merge_consecutive_speaker_and_split_on_long_silence():
    words = [w("me", 0, 300, "Hey"), w("me", 350, 600, "buddy"), w("person:a", 700, 900, "Hi"),
             w("me", 1000, 1200, "How"), w("me", 20_000, 20_300, "Later")]
    segs = merge_segments(words)
    assert [(s.speaker, s.start, s.end) for s in segs] == [
        ("me", 0, 600), ("person:a", 700, 900), ("me", 1000, 1200), ("me", 20_000, 20_300)]
    assert segs[0].to_json()["text"] == "Hey buddy"
    assert segs[0].to_json()["words"] == [{"w": "Hey", "s": 0, "e": 300}, {"w": "buddy", "s": 350, "e": 600}]


# --- media exclusion and stats ------------------------------------------------------------------------

def test_unknown_that_never_alternates_with_me_is_excluded():
    segs = merge_segments([
        w("me", 0, 1000), w("unknown:1", 1500, 2500), w("me", 3000, 4000),   # unknown:1 trades turns
        w("unknown:2", 30_000, 40_000),                                        # TV, 26 s after me
        w("person:a", 41_000, 42_000), w("unknown:2", 42_500, 43_000),         # next to a person, not me
    ])
    assert excluded_speakers(segs) == {"unknown:2"}


def test_stats_skip_excluded_speakers():
    segs = [Segment("me", [w("me", 0, 1000), w("me", 1000, 2000)]),
            Segment("person:a", [w("person:a", 1500, 3000)]),
            Segment("unknown:1", [w("unknown:1", 10_000, 20_000)], excluded=True)]
    stats = compute_stats(segs, music_ms=1234)
    assert stats["speechMs"] == 3000  # union of 0-2000 and 1500-3000
    assert stats["turns"] == 2
    assert stats["meDetected"] is True and stats["musicMs"] == 1234
    assert stats["speakers"] == [
        {"speakerKey": "me", "talkMs": 2000, "turns": 1, "words": 2},
        {"speakerKey": "person:a", "talkMs": 1500, "turns": 1, "words": 1},
    ]


def test_transcript_renumbers_unknowns_and_flags_excluded():
    from datetime import datetime, timezone
    t0 = datetime(2026, 12, 20, 10, 0, tzinfo=timezone.utc)
    conv = Conversation("cid", t0, t0, ["a"], merge_segments([
        w("me", 0, 500), w("unknown:7", 600, 900), w("unknown:3", 60_000, 61_000)]))
    conv.finalize()
    t = conv.transcript({"me": "Me"})
    assert t["startedAt"] == "2026-12-20T10:00:00.000Z"
    assert t["speakers"] == {"me": {"displayName": "Me"}, "unknown:1": {"displayName": "Unknown 1"},
                             "unknown:2": {"displayName": "Unknown 2", "excluded": True}}
    assert [s.get("excluded", False) for s in t["segments"]] == [False, False, True]


# --- voiceprints --------------------------------------------------------------------------------------

def test_enroll_averages_and_labeler_links_unknowns():
    vps: list[Voiceprint] = []
    me = enroll(vps, "me", E[0], "e1")
    enroll(vps, "Me", E[0], "e1")  # same clip again: no change
    enroll(vps, "me", (E[0] + E[3]) / np.sqrt(2), "e2")
    assert len(vps) == 1 and me.sources == ["e1", "e2"] and abs(np.linalg.norm(me.embedding) - 1) < 1e-5
    alex = enroll(vps, "Alex", E[1], "e3")
    labeler = SpeakerLabeler(vps, match_threshold=0.5, link_threshold=0.6)
    assert labeler.key_for(E[0]) == "me"
    assert labeler.key_for(E[1]) == f"person:{alex.person_id}"
    assert labeler.key_for(E[2]) == "unknown:1"
    assert labeler.key_for(E[2]) == "unknown:1"  # same unknown voice in another clip
    assert labeler.key_for(-E[0]) == "unknown:2"


# --- pipeline guardrail with fake models --------------------------------------------------------------

class FakeTranscriber:
    def __init__(self, script):
        self.script = script

    def words(self, samples):
        return self.script[int(samples[0])]["words"]


class FakeDiarizer:
    def __init__(self, script):
        self.script = script

    def run(self, samples):
        s = self.script[int(samples[0])]
        talk = lambda i: sum(t.end - t.start for t in s["turns"] if t.cluster == i)  # noqa: E731
        return Diarization(turns=s["turns"], clusters={i: Cluster(i, e, talk(i)) for i, e in s["clusters"].items()})

    def embed(self, samples):
        return E[3]


def make_pipeline(script):
    proc = nacl.public.PrivateKey.generate()
    kp = KeyPair(bytes(proc.public_key), bytes(proc))
    p = Pipeline(Config(), kp)
    p._transcriber, p._diarizer = FakeTranscriber(script), FakeDiarizer(script)
    index = {cid: i for i, cid in enumerate(script_ids(script))}
    p._open_clip = lambda c, fetch: c["clipId"].encode()
    p._decode = lambda data: np.full(16000, index[data.decode()], dtype=np.float32)
    return p, kp


def script_ids(script):
    return [s["id"] for s in script]


def voiceprint_item(kp, user_pk, label, embedding, person_id):
    vp = Voiceprint(person_id, label, label, embedding, ["x"])
    return {"personId": person_id, "label": label, "displayName": label.title(),
            "envelope_with_ct": crypto.encrypt_json(vp.plaintext(), person_id, {"processor": kp.public_key, "user": user_pk})}


SCRIPT = [
    # conversation 1: me + Alex
    {"id": "c1", "words": [Word("Hi", 0.0, 0.4), Word("Hello", 1.0, 1.4)],
     "turns": [Turn(0, 0.5, 0), Turn(0.9, 1.5, 1)], "clusters": {0: E[0], 1: E[1]}},
    # conversation 2 (an hour later): Alex alone
    {"id": "c2", "words": [Word("Bye", 0.0, 0.4)], "turns": [Turn(0, 0.5, 0)], "clusters": {0: E[1]}},
]
CLIPS = [clip("c1", "2026-12-20T10:00:00.000Z", "2026-12-20T10:00:02.000Z", sound={"musicRatio": 0.5}),
         clip("c2", "2026-12-20T11:00:00.000Z", "2026-12-20T11:00:01.000Z")]


def test_guardrail_discards_everything_without_me_voiceprint():
    p, kp = make_pipeline(SCRIPT)
    user = nacl.public.PrivateKey.generate()
    pending = {"clips": CLIPS, "userPublicKey": crypto.b64e(bytes(user.public_key)),
               "voiceprints": [voiceprint_item(kp, bytes(user.public_key), "alex", E[1], "p-alex")]}
    r = p.process_batch(pending, fetch_blob=None).results
    assert r["discardedClipIds"] == ["c1", "c2"] and r["conversations"] == [] and r["processedClipIds"] == []


def test_guardrail_keeps_only_conversations_with_me():
    p, kp = make_pipeline(SCRIPT)
    user = nacl.public.PrivateKey.generate()
    upk = bytes(user.public_key)
    pending = {"clips": CLIPS, "userPublicKey": crypto.b64e(upk),
               "voiceprints": [voiceprint_item(kp, upk, "me", E[0], "p-me"),
                               voiceprint_item(kp, upk, "alex", E[1], "p-alex")]}
    r = p.process_batch(pending, fetch_blob=None).results
    assert r["processedClipIds"] == ["c1"] and r["discardedClipIds"] == ["c2"]
    (conv,) = r["conversations"]
    assert conv["stats"]["meDetected"] and conv["stats"]["musicMs"] == 500
    t = crypto.decrypt_json(conv["transcript"], conv["conversationId"], "user", upk, bytes(user))
    assert t["speakers"] == {"me": {"displayName": "Me"}, "person:p-alex": {"displayName": "Alex"}}
    assert [(s["speakerKey"], s["text"]) for s in t["segments"]] == [("me", "Hi"), ("person:p-alex", "Hello")]


def test_enrollment_creates_voiceprint_sealed_to_processor_and_user():
    script = [{"id": "e1", "words": [], "turns": [Turn(0, 3, 0), Turn(3, 3.5, 1)], "clusters": {0: E[0], 1: E[2]}}]
    p, kp = make_pipeline(script)
    user = nacl.public.PrivateKey.generate()
    upk = bytes(user.public_key)
    pending = {"clips": [clip("e1", "2026-12-20T09:00:00.000Z", "2026-12-20T09:00:04.000Z", kind="enrollment",
                              personLabel="me")], "userPublicKey": crypto.b64e(upk), "voiceprints": []}
    r = p.process_batch(pending, fetch_blob=None).results
    assert r["processedClipIds"] == ["e1"] and r["conversations"] == []
    (vp,) = r["voiceprints"]
    assert vp["label"] == "me" and set(vp) == {"personId", "label", "envelope_with_ct"}
    for role, pk, sk in (("processor", kp.public_key, kp.secret_key), ("user", upk, bytes(user))):
        plain = crypto.decrypt_json(vp["envelope_with_ct"], vp["personId"], role, pk, sk)
        assert plain["sources"] == ["e1"] and np.allclose(plain["embedding"], E[0])


def test_no_transcription_when_me_is_not_diarized():
    p, _ = make_pipeline(SCRIPT)
    calls = []
    p._transcriber.words = lambda samples: calls.append(1) or []
    user = nacl.public.PrivateKey.generate()
    upk = bytes(user.public_key)
    kp = p.keypair
    pending = {"clips": [CLIPS[1]], "userPublicKey": crypto.b64e(upk),
               "voiceprints": [voiceprint_item(kp, upk, "me", E[0], "p-me")]}
    r = p.process_batch(pending, fetch_blob=None).results
    assert r["discardedClipIds"] == ["c2"] and calls == []


# --- chunking -----------------------------------------------------------------------------------------

def test_plan_chunks_and_time_mapping():
    from attune_processor.chunks import MAX_CHUNK_SECONDS, ChunkBuilder, plan_chunks, to_conversation_ms

    assert MAX_CHUNK_SECONDS == 1200
    assert plan_chunks([600, 500, 300, 800], seconds=lambda s: s) == [[600, 500], [300, 800]]
    assert plan_chunks([600, 600, 5], seconds=lambda s: s) == [[600], [600, 5]]  # the 1 s spacer counts
    b = ChunkBuilder()
    b.add("a", np.zeros(16000 * 2, dtype=np.float32), offset_ms=0)       # chunk 0-2 s
    b.add("b", np.zeros(16000 * 3, dtype=np.float32), offset_ms=60_000)  # chunk 3-6 s (after 1 s spacer)
    assert len(b.samples()) == 16000 * 6
    assert to_conversation_ms(b.pieces, 1.5) == 1500
    assert to_conversation_ms(b.pieces, 4.0) == 61_000
    assert to_conversation_ms(b.pieces, 2.2) == 2000  # in the spacer: snaps to the nearest clip edge
