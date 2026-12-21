"use client";

import Link from "next/link";
import { useDeferredValue, useEffect, useMemo, useState } from "react";
import type { EnvelopeWithCt } from "@/lib/crypto/envelope";
import { useUnlock } from "@/lib/client/unlock";
import { type NameMap, speakerName } from "@/lib/speakers";
import { formatClock, formatDayShort, dayKey } from "@/lib/time";
import type { Transcript } from "@/lib/transcript";
import { input } from "@/components/ui";

interface Row {
  conversationId: string;
  segIndex: number;
  at: Date;
  speaker: string;
  text: string;
  norm: string;
}

const MAX_RESULTS = 200;

function normalize(s: string): string {
  return s.normalize("NFKD").replace(/[̀-ͯ]/g, "").toLowerCase();
}

function Highlighted({ text, terms }: { text: string; terms: string[] }) {
  if (terms.length === 0) return <>{text}</>;
  const norm = normalize(text);
  // normalize() can change length for some characters; fall back to plain text when it does.
  if (norm.length !== text.length) return <>{text}</>;
  const marks: [number, number][] = [];
  for (const t of terms) {
    let i = norm.indexOf(t);
    while (i >= 0) {
      marks.push([i, i + t.length]);
      i = norm.indexOf(t, i + t.length);
    }
  }
  marks.sort((a, b) => a[0] - b[0]);
  const out: React.ReactNode[] = [];
  let pos = 0;
  for (const [a, b] of marks) {
    if (a < pos) continue;
    out.push(text.slice(pos, a), <mark key={a}>{text.slice(a, b)}</mark>);
    pos = b;
  }
  out.push(text.slice(pos));
  return <>{out}</>;
}

export function SearchView({ timeZone, names }: { timeZone: string; names: NameMap }) {
  const { decryptJson } = useUnlock();
  const [rows, setRows] = useState<Row[] | null>(null);
  const [progress, setProgress] = useState<{ done: number; total: number; failed: number }>({ done: 0, total: 0, failed: 0 });
  const [err, setErr] = useState<string | null>(null);
  const [query, setQuery] = useState("");
  const deferred = useDeferredValue(query);

  useEffect(() => {
    let cancelled = false;
    (async () => {
      try {
        const res = await fetch("/api/owner/transcripts?days=30", { cache: "no-store" });
        if (!res.ok) throw new Error(res.status === 401 ? "Your session ended. Sign in again." : "Could not load transcripts.");
        const { conversations } = (await res.json()) as {
          conversations: { conversationId: string; startedAt: string; transcript: EnvelopeWithCt }[];
        };
        setProgress({ done: 0, total: conversations.length, failed: 0 });
        const all: Row[] = [];
        let failed = 0;
        for (let i = 0; i < conversations.length; i++) {
          if (cancelled) return;
          const c = conversations[i];
          try {
            const t = await decryptJson<Transcript>(c.transcript, c.conversationId);
            const start = new Date(c.startedAt).getTime();
            t.segments.forEach((s, segIndex) => {
              all.push({
                conversationId: c.conversationId,
                segIndex,
                at: new Date(start + s.startMs),
                speaker: speakerName(s.speakerKey, names, t.speakers),
                text: s.text,
                norm: normalize(s.text),
              });
            });
          } catch {
            failed++;
          }
          if (i % 5 === 4 || i === conversations.length - 1) setProgress({ done: i + 1, total: conversations.length, failed });
        }
        if (!cancelled) setRows(all);
      } catch (e) {
        if (!cancelled) setErr(e instanceof Error ? e.message : "Could not load transcripts.");
      }
    })();
    return () => {
      cancelled = true;
    };
  }, [decryptJson, names]);

  const terms = useMemo(() => normalize(deferred).split(/\s+/).filter(Boolean), [deferred]);
  const results = useMemo(() => {
    if (!rows || terms.length === 0) return [];
    return rows.filter((r) => terms.every((t) => r.norm.includes(t))).sort((a, b) => b.at.getTime() - a.at.getTime());
  }, [rows, terms]);

  if (err) return <p className="text-sm text-danger">{err}</p>;

  return (
    <div>
      <input
        type="search"
        className={input}
        placeholder="Search your conversations"
        value={query}
        onChange={(e) => setQuery(e.target.value)}
        autoFocus
        enterKeyHint="search"
      />
      <p className="mt-2 text-xs text-muted">
        {rows
          ? `${progress.total} conversations, ${rows.length} segments searchable${progress.failed ? `, ${progress.failed} could not be decrypted` : ""}.`
          : `Decrypting ${progress.done} of ${progress.total || "…"} conversations…`}
      </p>

      {terms.length > 0 && rows ? (
        <div className="mt-5">
          <p className="mb-2 text-sm text-muted">
            {results.length === 0
              ? "No matches."
              : `${results.length} match${results.length === 1 ? "" : "es"}${results.length > MAX_RESULTS ? `, showing the newest ${MAX_RESULTS}` : ""}`}
          </p>
          <ul className="divide-y divide-line rounded-xl border border-line bg-surface">
            {results.slice(0, MAX_RESULTS).map((r) => (
              <li key={`${r.conversationId}-${r.segIndex}`}>
                <Link href={`/c/${r.conversationId}#seg-${r.segIndex}`} className="block px-4 py-3 hover:bg-surface-2">
                  <div className="mb-0.5 text-xs text-muted">
                    <span className="tabular">
                      {formatDayShort(dayKey(r.at, timeZone))} · {formatClock(r.at, timeZone)}
                    </span>{" "}
                    · <span className="font-medium text-ink">{r.speaker}</span>
                  </div>
                  <p className="line-clamp-3 text-sm leading-relaxed">
                    <Highlighted text={r.text} terms={terms} />
                  </p>
                </Link>
              </li>
            ))}
          </ul>
        </div>
      ) : null}
    </div>
  );
}
