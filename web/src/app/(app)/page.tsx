import Link from "next/link";
import { Card, Empty, Notice, PageHeader, Stat } from "@/components/ui";
import { TalkShare } from "@/components/talk-share";
import { ownerTimeZone } from "@/lib/server/owner";
import { dayData, speakerNames } from "@/lib/server/queries";
import { speakerName } from "@/lib/speakers";
import { addDays, dayKey, formatClock, formatDayLong, formatDuration, isDayKey } from "@/lib/time";

export default async function TodayPage({ searchParams }: { searchParams: Promise<{ d?: string }> }) {
  const tz = await ownerTimeZone();
  const today = dayKey(new Date(), tz);
  const { d } = await searchParams;
  const day = isDayKey(d) ? d : today;
  const [{ conversations, totals, pendingClips }, names] = await Promise.all([dayData(day, tz), speakerNames()]);
  const isToday = day === today;

  return (
    <>
      <PageHeader title={isToday ? "Today" : formatDayLong(day)} sub={isToday ? formatDayLong(day) : undefined}>
        <div className="flex gap-1">
          <Link href={`/?d=${addDays(day, -1)}`} className="rounded-md border border-line px-3 py-1.5 text-sm hover:bg-surface-2" aria-label="Previous day">
            ←
          </Link>
          {!isToday ? (
            <Link href="/" className="rounded-md border border-line px-3 py-1.5 text-sm hover:bg-surface-2">
              Today
            </Link>
          ) : null}
          {day < today ? (
            <Link href={`/?d=${addDays(day, 1)}`} className="rounded-md border border-line px-3 py-1.5 text-sm hover:bg-surface-2" aria-label="Next day">
              →
            </Link>
          ) : null}
        </div>
      </PageHeader>

      <div className="mb-6 grid grid-cols-2 gap-3 sm:grid-cols-4">
        <Stat label="Kept speech" value={formatDuration(totals.keptSpeechMs)} hint={`${totals.conversations} conversation${totals.conversations === 1 ? "" : "s"}`} />
        <Stat label="Music dropped" value={formatDuration(totals.musicDroppedMs)} />
        <Stat label="Singing" value={formatDuration(totals.singingMs)} />
        <Stat label="Recording gaps" value={formatDuration(totals.gapMs)} />
      </div>

      {pendingClips > 0 ? (
        <div className="mb-4">
          <Notice tone="info">
            {pendingClips} clip{pendingClips === 1 ? "" : "s"} from this day {pendingClips === 1 ? "is" : "are"} waiting to be processed.
          </Notice>
        </div>
      ) : null}

      {conversations.length === 0 ? (
        <Empty>No conversations kept for this day.</Empty>
      ) : (
        <ul className="space-y-3">
          {conversations.map((c) => {
            const people = c.stats.speakers.map((s) => speakerName(s.speakerKey, names));
            return (
              <li key={c.id}>
                <Link href={`/c/${c.id}`} className="block rounded-xl focus-visible:outline-2 focus-visible:outline-accent">
                  <Card className="transition-colors hover:border-accent/50">
                    <div className="mb-3 flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1">
                      <div className="tabular font-medium">
                        {formatClock(c.startedAt, tz)} – {formatClock(c.endedAt, tz)}
                      </div>
                      <div className="tabular text-sm text-muted">
                        {formatDuration(c.endedAt.getTime() - c.startedAt.getTime())} · {c.stats.turns} turns
                      </div>
                    </div>
                    <div className="mb-3 truncate text-sm">{people.join(", ") || "No speakers"}</div>
                    <TalkShare speakers={c.stats.speakers} names={names} />
                  </Card>
                </Link>
              </li>
            );
          })}
        </ul>
      )}
    </>
  );
}
