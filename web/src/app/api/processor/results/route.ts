import { and, eq, inArray, isNotNull, isNull, sql } from "drizzle-orm";
import { getDb } from "@/db";
import { clips, conversations, voiceprints } from "@/db/schema";
import { isProcessorRequest } from "@/lib/server/auth";
import { deleteBlobs } from "@/lib/server/blob";
import { json, readJson, unauthorized } from "@/lib/server/http";
import { resultsBody } from "@/lib/validation";

// Every step is an idempotent upsert/update so the processor can safely retry the whole call.
export async function POST(req: Request): Promise<Response> {
  if (!isProcessorRequest(req)) return unauthorized();
  const body = await readJson(req, resultsBody);
  if (!body.ok) return body.response;
  const { processedClipIds, discardedClipIds, voiceprints: prints, conversations: convs } = body.data;

  const db = getDb();
  const now = new Date();

  for (const p of prints) {
    await db
      .insert(voiceprints)
      .values({ id: p.personId, label: p.label, envelope: p.envelope_with_ct })
      .onConflictDoUpdate({
        target: voiceprints.id,
        set: { label: p.label, envelope: p.envelope_with_ct, updatedAt: now },
      });
  }

  const processed = new Set(processedClipIds);
  const assigned = new Set<string>();
  for (const c of convs) {
    await db
      .insert(conversations)
      .values({
        id: c.conversationId,
        startedAt: new Date(c.startedAt),
        endedAt: new Date(c.endedAt),
        clipIds: c.clipIds,
        stats: c.stats,
        transcript: c.transcript,
      })
      .onConflictDoUpdate({
        target: conversations.id,
        set: {
          startedAt: new Date(c.startedAt),
          endedAt: new Date(c.endedAt),
          clipIds: c.clipIds,
          stats: c.stats,
          transcript: c.transcript,
          updatedAt: now,
        },
      });
    const mine = c.clipIds.filter((id) => processed.has(id));
    if (mine.length > 0) {
      await db
        .update(clips)
        .set({ status: "processed", processedAt: now, conversationId: c.conversationId })
        .where(inArray(clips.id, mine));
      mine.forEach((id) => assigned.add(id));
    }
  }

  const unassigned = processedClipIds.filter((id) => !assigned.has(id));
  if (unassigned.length > 0) {
    await db.update(clips).set({ status: "processed", processedAt: now }).where(inArray(clips.id, unassigned));
  }
  if (discardedClipIds.length > 0) {
    await db
      .update(clips)
      .set({ status: "discarded", processedAt: now, conversationId: null })
      .where(inArray(clips.id, discardedClipIds));
  }

  // Delete ciphertext for every finished clip whose blob still exists. Sweeping all of them
  // (not just this call's ids) retries deletions that failed on an earlier call.
  const toDelete = await db
    .select({ id: clips.id, pathname: clips.blobPathname })
    .from(clips)
    .where(
      and(
        inArray(clips.status, ["processed", "discarded"]),
        isNull(clips.blobDeletedAt),
        isNotNull(clips.blobPathname),
      ),
    )
    .limit(2000);

  let blobsDeleted = 0;
  let blobDeleteError: string | undefined;
  if (toDelete.length > 0) {
    try {
      await deleteBlobs(toDelete.map((r) => r.pathname!));
      await db
        .update(clips)
        .set({ blobDeletedAt: now, blobUrl: null })
        .where(inArray(clips.id, toDelete.map((r) => r.id)));
      blobsDeleted = toDelete.length;
    } catch (e) {
      blobDeleteError = e instanceof Error ? e.message : String(e);
    }
  }

  const [{ count: stillPending }] = await db
    .select({ count: sql<number>`count(*)::int` })
    .from(clips)
    .where(eq(clips.status, "pending"));

  return json({
    ok: true,
    processed: processedClipIds.length,
    discarded: discardedClipIds.length,
    conversations: convs.length,
    voiceprints: prints.length,
    blobsDeleted,
    stillPending,
    ...(blobDeleteError ? { blobDeleteError } : {}),
  });
}
