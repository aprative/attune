import { asc, eq } from "drizzle-orm";
import { getDb } from "@/db";
import { clips, userKey, voiceprints } from "@/db/schema";
import { isProcessorRequest } from "@/lib/server/auth";
import { signedGetUrls } from "@/lib/server/blob";
import { error, json, unauthorized } from "@/lib/server/http";

const PENDING_LIMIT = 500;

export async function GET(req: Request): Promise<Response> {
  if (!isProcessorRequest(req)) return unauthorized();
  const db = getDb();

  const [key] = await db.select({ publicKey: userKey.publicKey }).from(userKey).limit(1);
  if (!key) return error(409, "owner setup is not complete (no user key)");

  const rows = await db
    .select()
    .from(clips)
    .where(eq(clips.status, "pending"))
    .orderBy(asc(clips.startedAt), asc(clips.receivedAt))
    .limit(PENDING_LIMIT);

  const urls = await signedGetUrls(rows.map((r) => r.blobPathname ?? ""));
  const prints = await db.select().from(voiceprints).orderBy(asc(voiceprints.createdAt));

  return json({
    clips: rows.map((r, i) => ({
      clipId: r.id,
      kind: r.kind,
      personLabel: r.personLabel,
      startedAt: r.startedAt.toISOString(),
      endedAt: r.endedAt.toISOString(),
      durationMs: r.durationMs,
      sound: r.sound,
      blobUrl: urls[i],
      envelope: r.envelope,
    })),
    voiceprints: prints.map((p) => ({
      personId: p.id,
      label: p.label,
      displayName: p.displayName,
      envelope_with_ct: p.envelope,
    })),
    userPublicKey: key.publicKey,
  });
}
