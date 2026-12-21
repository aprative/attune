import { and, asc, count, eq, gte, lt } from "drizzle-orm";
import { getDb } from "@/db";
import { clips, conversations, events, voiceprints, type ConversationStats } from "@/db/schema";
import type { NameMap } from "@/lib/speakers";
import { dayKey, dayRange } from "@/lib/time";

export async function speakerNames(): Promise<NameMap> {
  const rows = await getDb().select().from(voiceprints);
  const map: NameMap = {};
  for (const v of rows) {
    const name = v.displayName || (v.label === "me" ? "Me" : v.label);
    map[`person:${v.id}`] = name;
    if (v.label === "me" && v.displayName) map.me = v.displayName;
  }
  return map;
}

export interface ConversationSummary {
  id: string;
  startedAt: Date;
  endedAt: Date;
  stats: ConversationStats;
}

export interface DayTotals {
  conversations: number;
  keptSpeechMs: number;
  musicDroppedMs: number;
  singingMs: number;
  gapMs: number;
}

function totals(convs: ConversationSummary[], evs: { kind: string; durationMs: number }[]): DayTotals {
  const sum = (kind: string) => evs.filter((e) => e.kind === kind).reduce((a, e) => a + e.durationMs, 0);
  return {
    conversations: convs.length,
    keptSpeechMs: convs.reduce((a, c) => a + (c.stats.speechMs ?? 0), 0),
    musicDroppedMs: sum("music_dropped"),
    singingMs: sum("singing"),
    gapMs: sum("gap"),
  };
}

export async function dayData(day: string, tz: string) {
  const db = getDb();
  const { start, end } = dayRange(day, tz);
  const convs = await db
    .select({ id: conversations.id, startedAt: conversations.startedAt, endedAt: conversations.endedAt, stats: conversations.stats })
    .from(conversations)
    .where(and(gte(conversations.startedAt, start), lt(conversations.startedAt, end)))
    .orderBy(asc(conversations.startedAt));
  const evs = await db
    .select({ kind: events.kind, durationMs: events.durationMs })
    .from(events)
    .where(and(gte(events.startedAt, start), lt(events.startedAt, end)));
  const [{ value: pendingClips }] = await db
    .select({ value: count() })
    .from(clips)
    .where(and(eq(clips.status, "pending"), gte(clips.startedAt, start), lt(clips.startedAt, end)));
  return { conversations: convs, totals: totals(convs, evs), pendingClips };
}

export async function recentDays(tz: string, days: number) {
  const db = getDb();
  const since = new Date(Date.now() - (days + 1) * 24 * 60 * 60 * 1000);
  const convs = await db
    .select({ id: conversations.id, startedAt: conversations.startedAt, endedAt: conversations.endedAt, stats: conversations.stats })
    .from(conversations)
    .where(gte(conversations.startedAt, since));
  const evs = await db
    .select({ kind: events.kind, durationMs: events.durationMs, startedAt: events.startedAt })
    .from(events)
    .where(gte(events.startedAt, since));

  const byDay = new Map<string, { convs: ConversationSummary[]; evs: typeof evs }>();
  const bucket = (k: string) => {
    if (!byDay.has(k)) byDay.set(k, { convs: [], evs: [] });
    return byDay.get(k)!;
  };
  for (const c of convs) bucket(dayKey(c.startedAt, tz)).convs.push(c);
  for (const e of evs) bucket(dayKey(e.startedAt, tz)).evs.push(e);
  return [...byDay.entries()]
    .sort((a, b) => (a[0] < b[0] ? 1 : -1))
    .slice(0, days)
    .map(([day, v]) => ({ day, totals: totals(v.convs, v.evs) }));
}
