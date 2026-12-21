import { desc, gte } from "drizzle-orm";
import { getDb } from "@/db";
import { conversations } from "@/db/schema";
import { json, unauthorized } from "@/lib/server/http";
import { isOwnerRequest } from "@/lib/server/session";

/** Encrypted transcripts for client-side search. `days` defaults to 30 (max 365). */
export async function GET(req: Request): Promise<Response> {
  if (!(await isOwnerRequest(req))) return unauthorized();
  const daysParam = Number(new URL(req.url).searchParams.get("days") ?? "30");
  const days = Number.isFinite(daysParam) ? Math.min(365, Math.max(1, Math.round(daysParam))) : 30;
  const since = new Date(Date.now() - days * 24 * 60 * 60 * 1000);
  const rows = await getDb()
    .select({
      id: conversations.id,
      startedAt: conversations.startedAt,
      endedAt: conversations.endedAt,
      transcript: conversations.transcript,
    })
    .from(conversations)
    .where(gte(conversations.startedAt, since))
    .orderBy(desc(conversations.startedAt));
  return json({
    conversations: rows.map((r) => ({
      conversationId: r.id,
      startedAt: r.startedAt.toISOString(),
      endedAt: r.endedAt.toISOString(),
      transcript: r.transcript,
    })),
  });
}
