import type { SpeakerStat } from "@/db/schema";
import { type NameMap, speakerColor, speakerName } from "@/lib/speakers";
import { formatDuration } from "@/lib/time";

/** Stacked bar of talk-time share plus a legend. Plaintext stats only. */
export function TalkShare({ speakers, names, detailed = false }: { speakers: SpeakerStat[]; names: NameMap; detailed?: boolean }) {
  const total = speakers.reduce((a, s) => a + s.talkMs, 0);
  const sorted = [...speakers].sort((a, b) => b.talkMs - a.talkMs);
  if (total === 0) return null;
  return (
    <div>
      <div className="flex h-2 w-full overflow-hidden rounded-full bg-surface-2" role="img" aria-label="Talk-time share">
        {sorted.map((s) => (
          <div key={s.speakerKey} style={{ width: `${(s.talkMs / total) * 100}%`, background: speakerColor(s.speakerKey) }} />
        ))}
      </div>
      <ul className={`mt-2 flex flex-wrap gap-x-4 gap-y-1 text-xs ${detailed ? "text-ink" : "text-muted"}`}>
        {sorted.map((s) => (
          <li key={s.speakerKey} className="flex items-center gap-1.5">
            <span aria-hidden className="inline-block size-2 rounded-full" style={{ background: speakerColor(s.speakerKey) }} />
            <span>{speakerName(s.speakerKey, names)}</span>
            <span className="tabular text-muted">{Math.round((s.talkMs / total) * 100)}%</span>
            {detailed ? (
              <span className="tabular text-muted">
                · {formatDuration(s.talkMs)} · {s.turns} turns · {s.words} words
              </span>
            ) : null}
          </li>
        ))}
      </ul>
    </div>
  );
}
