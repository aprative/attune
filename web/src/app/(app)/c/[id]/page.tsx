import { eq } from "drizzle-orm";
import Link from "next/link";
import { notFound } from "next/navigation";
import { z } from "zod";
import { getDb } from "@/db";
import { conversations } from "@/db/schema";
import { Card, PageHeader } from "@/components/ui";
import { TalkShare } from "@/components/talk-share";
import { UnlockGate } from "@/components/unlock-gate";
import { ownerTimeZone } from "@/lib/server/owner";
import { speakerNames } from "@/lib/server/queries";
import { dayKey, formatClock, formatDayLong, formatDuration } from "@/lib/time";
import { TranscriptView } from "./transcript-view";

export default async function ConversationPage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  const parsed = z.uuid().safeParse(id);
  if (!parsed.success) notFound();
  const [conv] = await getDb().select().from(conversations).where(eq(conversations.id, parsed.data.toLowerCase())).limit(1);
  if (!conv) notFound();
  const [tz, names] = await Promise.all([ownerTimeZone(), speakerNames()]);
  const day = dayKey(conv.startedAt, tz);

  return (
    <>
      <Link href={`/?d=${day}`} className="mb-3 inline-block text-sm text-muted hover:text-ink">
        ← {formatDayLong(day)}
      </Link>
      <PageHeader
        title={`${formatClock(conv.startedAt, tz)} – ${formatClock(conv.endedAt, tz)}`}
        sub={`${formatDuration(conv.endedAt.getTime() - conv.startedAt.getTime())} · ${formatDuration(conv.stats.speechMs)} of speech · ${conv.stats.turns} turns`}
      />
      <Card className="mb-6">
        <TalkShare speakers={conv.stats.speakers} names={names} detailed />
      </Card>
      <UnlockGate>
        <TranscriptView
          conversationId={conv.id}
          envelope={conv.transcript}
          startedAtIso={conv.startedAt.toISOString()}
          timeZone={tz}
          names={names}
        />
      </UnlockGate>
    </>
  );
}
