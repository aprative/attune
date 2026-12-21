"use client";

import { useEffect, useState } from "react";
import type { EnvelopeWithCt } from "@/lib/crypto/envelope";
import { useUnlock } from "@/lib/client/unlock";
import { type NameMap, speakerColor, speakerName } from "@/lib/speakers";
import { formatClock, formatOffset } from "@/lib/time";
import { isExcluded, type Transcript } from "@/lib/transcript";
import { btnSecondary } from "@/components/ui";
import { CopyButton } from "@/components/copy-button";

interface Props {
  conversationId: string;
  envelope: EnvelopeWithCt;
  startedAtIso: string;
  timeZone: string;
  names: NameMap;
}

export function TranscriptView({ conversationId, envelope, startedAtIso, timeZone, names }: Props) {
  const { decryptJson } = useUnlock();
  const [t, setT] = useState<Transcript | null>(null);
  const [err, setErr] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    decryptJson<Transcript>(envelope, conversationId)
      .then((v) => !cancelled && setT(v))
      .catch(() => !cancelled && setErr("This transcript could not be decrypted with your key."));
    return () => {
      cancelled = true;
    };
  }, [decryptJson, envelope, conversationId]);

  // Scroll to and flash the segment named in the URL hash (links from Search).
  useEffect(() => {
    if (!t) return;
    const el = window.location.hash ? document.getElementById(window.location.hash.slice(1)) : null;
    if (el) {
      el.scrollIntoView({ block: "center" });
      el.classList.add("seg-highlight");
    }
  }, [t]);

  if (err) return <p className="text-sm text-danger">{err}</p>;
  if (!t) return <p className="py-8 text-center text-sm text-muted">Decrypting…</p>;

  const start = new Date(startedAtIso).getTime();
  const label = (key: string) => speakerName(key, names, t.speakers);
  const clock = (ms: number) => formatClock(new Date(start + ms), timeZone, true);
  const lineFor = (i: number) => {
    const s = t.segments[i];
    return `[${clock(s.startMs)}] ${label(s.speakerKey)}: ${s.text}`;
  };
  const allText = t.segments.map((_, i) => lineFor(i)).join("\n");

  return (
    <section>
      <div className="mb-3 flex items-center justify-between">
        <h2 className="font-semibold">Transcript</h2>
        <CopyButton text={allText} className={btnSecondary} label="Copy all" />
      </div>
      {t.segments.length === 0 ? (
        <p className="text-sm text-muted">No speech in this transcript.</p>
      ) : (
        <ol className="divide-y divide-line rounded-xl border border-line bg-surface">
          {t.segments.map((s, i) => {
            const excluded = isExcluded(t, s);
            return (
              <li key={i} id={`seg-${i}`} className={`group px-4 py-3 ${excluded ? "opacity-45" : ""}`}>
                <div className="mb-1 flex items-center justify-between gap-3">
                  <div className="flex min-w-0 items-center gap-2 text-sm">
                    <span aria-hidden className="inline-block size-2 shrink-0 rounded-full" style={{ background: excluded ? "var(--sp-unknown)" : speakerColor(s.speakerKey) }} />
                    <span className="truncate font-medium">{label(s.speakerKey)}</span>
                    {excluded ? <span className="text-xs text-muted">(excluded)</span> : null}
                    <a href={`#seg-${i}`} className="tabular text-xs text-muted hover:text-ink" title={`${formatOffset(s.startMs)} into the conversation`}>
                      {clock(s.startMs)}
                    </a>
                  </div>
                  <CopyButton
                    text={lineFor(i)}
                    className="rounded-md px-2 py-1 text-xs text-muted hover:bg-surface-2 hover:text-ink"
                    label="Copy"
                  />
                </div>
                <p className={`whitespace-pre-wrap leading-relaxed ${excluded ? "text-muted" : ""}`}>{s.text}</p>
              </li>
            );
          })}
        </ol>
      )}
    </section>
  );
}
