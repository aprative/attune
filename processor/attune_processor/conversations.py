"""Pure conversation logic: grouping clips, labeling words, merging segments, exclusion, stats, transcript."""
from dataclasses import dataclass, field
from datetime import datetime, timezone

from .speakers import ME

CONVERSATION_GAP_MS = 5 * 60 * 1000
# A speaker's silence longer than this starts a new segment (and turn) even if nobody else spoke.
SEGMENT_SPLIT_GAP_MS = 10_000
# Unknown speakers who never trade turns with "me" within this window are treated as media (TV, podcast).
ALTERNATION_WINDOW_MS = 10_000


def parse_time(text: str) -> datetime:
    return datetime.fromisoformat(text.replace("Z", "+00:00")).astimezone(timezone.utc)


def format_time(t: datetime) -> str:
    return t.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.") + f"{t.microsecond // 1000:03d}Z"


def ms_between(a: datetime, b: datetime) -> int:
    return round((b - a).total_seconds() * 1000)


def group_clips(clips: list[dict]) -> list[list[dict]]:
    """Splits clips (sorted or not) into conversations wherever the gap between clips exceeds 5 minutes."""
    groups: list[list[dict]] = []
    group_end = None
    for clip in sorted(clips, key=lambda c: parse_time(c["startedAt"])):
        start, end = parse_time(clip["startedAt"]), parse_time(clip["endedAt"])
        if group_end is None or ms_between(group_end, start) > CONVERSATION_GAP_MS:
            groups.append([])
            group_end = end
        groups[-1].append(clip)
        group_end = max(group_end, end)
    return groups


def speaker_for_word(start: float, end: float, turns: list) -> int | None:
    """Index into `turns` attributed to a word: the turn with most time overlap, else the nearest one.

    Words are never dropped: if diarization missed a stretch of speech, the closest speaker gets it.
    """
    best, best_overlap = None, 0.0
    for i, t in enumerate(turns):
        overlap = min(end, t.end) - max(start, t.start)
        if overlap > best_overlap:
            best, best_overlap = i, overlap
    if best is not None or not turns:
        return best
    mid = (start + end) / 2
    return min(range(len(turns)), key=lambda i: max(turns[i].start - mid, mid - turns[i].end, 0.0))


@dataclass(frozen=True)
class LabeledWord:
    speaker: str
    w: str
    s: int  # ms from conversation start
    e: int


@dataclass
class Segment:
    speaker: str
    words: list[LabeledWord] = field(default_factory=list)
    excluded: bool = False

    @property
    def start(self) -> int:
        return self.words[0].s

    @property
    def end(self) -> int:
        return max(w.e for w in self.words)

    def to_json(self) -> dict:
        out = {
            "speakerKey": self.speaker,
            "startMs": self.start,
            "endMs": self.end,
            "text": " ".join(w.w for w in self.words),
            "words": [{"w": w.w, "s": w.s, "e": w.e} for w in self.words],
        }
        if self.excluded:
            out["excluded"] = True
        return out


def merge_segments(words: list[LabeledWord]) -> list[Segment]:
    segments: list[Segment] = []
    for word in sorted(words, key=lambda w: (w.s, w.e)):
        last = segments[-1] if segments else None
        if last and last.speaker == word.speaker and word.s - last.end <= SEGMENT_SPLIT_GAP_MS:
            last.words.append(word)
        else:
            segments.append(Segment(speaker=word.speaker, words=[word]))
    return segments


def renumber_unknowns(segments: list[Segment]) -> None:
    """Numbers unknown speakers 1..n in order of first appearance."""
    mapping: dict[str, str] = {}
    for seg in segments:
        if seg.speaker.startswith("unknown:") and seg.speaker not in mapping:
            mapping[seg.speaker] = f"unknown:{len(mapping) + 1}"
    for seg in segments:
        new = mapping.get(seg.speaker)
        if new:
            seg.speaker = new
            seg.words = [LabeledWord(new, w.w, w.s, w.e) for w in seg.words]


def excluded_speakers(segments: list[Segment]) -> set[str]:
    """Unknown speakers that never take a turn right before or after "me" within the alternation window."""
    unknowns = {s.speaker for s in segments if s.speaker.startswith("unknown:")}
    alternating = set()
    for a, b in zip(segments, segments[1:]):
        if b.start - a.end > ALTERNATION_WINDOW_MS:
            continue
        if a.speaker == ME and b.speaker in unknowns:
            alternating.add(b.speaker)
        elif b.speaker == ME and a.speaker in unknowns:
            alternating.add(a.speaker)
    return unknowns - alternating


def _union_ms(intervals: list[tuple[int, int]]) -> int:
    total, cur_start, cur_end = 0, None, None
    for s, e in sorted(intervals):
        if cur_end is None or s > cur_end:
            if cur_end is not None:
                total += cur_end - cur_start
            cur_start, cur_end = s, e
        else:
            cur_end = max(cur_end, e)
    if cur_end is not None:
        total += cur_end - cur_start
    return total


def compute_stats(segments: list[Segment], music_ms: int) -> dict:
    included = [s for s in segments if not s.excluded]
    speakers: dict[str, dict] = {}
    for seg in included:
        entry = speakers.setdefault(seg.speaker, {"speakerKey": seg.speaker, "talkMs": 0, "turns": 0, "words": 0})
        entry["talkMs"] += seg.end - seg.start
        entry["turns"] += 1
        entry["words"] += len(seg.words)
    return {
        "speechMs": _union_ms([(s.start, s.end) for s in included]),
        "turns": len(included),
        "speakers": list(speakers.values()),
        "meDetected": ME in speakers,
        "musicMs": int(music_ms),
    }


@dataclass
class Conversation:
    conversation_id: str
    started_at: datetime
    ended_at: datetime
    clip_ids: list[str]
    segments: list[Segment]
    music_ms: int = 0

    @property
    def me_detected(self) -> bool:
        return any(s.speaker == ME and not s.excluded for s in self.segments)

    def finalize(self) -> None:
        """Renumbers unknowns and flags media-like unknown speakers. Call once after segments are set."""
        renumber_unknowns(self.segments)
        excluded = excluded_speakers(self.segments)
        for seg in self.segments:
            seg.excluded = seg.speaker in excluded

    def transcript(self, display_names: dict[str, str]) -> dict:
        speakers: dict[str, dict] = {}
        for seg in self.segments:
            if seg.speaker in speakers:
                continue
            if seg.speaker.startswith("unknown:"):
                name = f"Unknown {seg.speaker.split(':', 1)[1]}"
            else:
                name = display_names.get(seg.speaker, seg.speaker)
            speakers[seg.speaker] = {"displayName": name}
            if seg.excluded:
                speakers[seg.speaker]["excluded"] = True
        return {
            "v": 1,
            "conversationId": self.conversation_id,
            "startedAt": format_time(self.started_at),
            "endedAt": format_time(self.ended_at),
            "speakers": speakers,
            "segments": [s.to_json() for s in self.segments],
        }

    def stats(self) -> dict:
        return compute_stats(self.segments, self.music_ms)
