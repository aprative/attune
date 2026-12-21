import { getDb } from "@/db";
import { processorKey } from "@/db/schema";
import { fingerprintB64 } from "@/lib/crypto/envelope";
import { isProcessorRequest } from "@/lib/server/auth";
import { error, json, readJson, unauthorized } from "@/lib/server/http";
import { processorKeyBody } from "@/lib/validation";

export async function POST(req: Request): Promise<Response> {
  if (!isProcessorRequest(req)) return unauthorized();
  const body = await readJson(req, processorKeyBody);
  if (!body.ok) return body.response;
  const { publicKey, fingerprint } = body.data;

  if ((await fingerprintB64(publicKey)) !== fingerprint) {
    return error(400, "fingerprint does not match publicKey");
  }

  const db = getDb();
  const inserted = await db
    .insert(processorKey)
    .values({ id: 1, publicKey, fingerprint })
    .onConflictDoNothing({ target: processorKey.id })
    .returning({ fingerprint: processorKey.fingerprint });
  if (inserted.length > 0) return json({ fingerprint, stored: true }, 200);

  const [current] = await db.select().from(processorKey).limit(1);
  if (current && current.publicKey === publicKey) return json({ fingerprint, stored: false }, 200);
  return error(409, "a different processor key is already registered; reset it in the dashboard first", {
    registeredFingerprint: current?.fingerprint,
  });
}
