import { eq } from "drizzle-orm";
import { getDb } from "@/db";
import { clips } from "@/db/schema";
import { authenticateDevice } from "@/lib/server/auth";
import { putClipCiphertext } from "@/lib/server/blob";
import { error, json, unauthorized } from "@/lib/server/http";
import { clipMeta } from "@/lib/validation";

const MAX_CLIP_BYTES = 4 * 1024 * 1024;

export async function POST(req: Request): Promise<Response> {
  const device = await authenticateDevice(req);
  if (!device) return unauthorized();

  const declared = Number(req.headers.get("content-length") ?? "0");
  if (declared > MAX_CLIP_BYTES + 64 * 1024) return error(413, "clip too large");

  let form: FormData;
  try {
    form = await req.formData();
  } catch {
    return error(400, "expected multipart/form-data");
  }

  const metaRaw = form.get("meta");
  const file = form.get("file");
  if (typeof metaRaw !== "string") return error(400, "missing meta field");
  if (!(file instanceof Blob)) return error(400, "missing file field");
  if (file.size === 0) return error(400, "empty file");
  if (file.size > MAX_CLIP_BYTES) return error(413, "clip too large");

  let metaJson: unknown;
  try {
    metaJson = JSON.parse(metaRaw);
  } catch {
    return error(400, "meta is not valid JSON");
  }
  const parsed = clipMeta.safeParse(metaJson);
  if (!parsed.success) return error(400, "invalid meta", { issues: parsed.error.issues.slice(0, 20) });
  const meta = parsed.data;

  const db = getDb();
  const [existing] = await db.select({ id: clips.id }).from(clips).where(eq(clips.id, meta.clipId)).limit(1);
  if (existing) return json({ clipId: meta.clipId }, 200);

  const stored = await putClipCiphertext(meta.clipId, file);
  const inserted = await db
    .insert(clips)
    .values({
      id: meta.clipId,
      deviceId: device.id,
      kind: meta.kind,
      personLabel: meta.kind === "enrollment" ? (meta.personLabel ?? null) : null,
      startedAt: new Date(meta.startedAt),
      endedAt: new Date(meta.endedAt),
      durationMs: meta.durationMs,
      codec: meta.codec,
      sampleRate: meta.sampleRate,
      sound: meta.sound,
      envelope: meta.envelope,
      blobPathname: stored.pathname,
      blobUrl: stored.url,
      sizeBytes: file.size,
      status: "pending",
    })
    .onConflictDoNothing({ target: clips.id })
    .returning({ id: clips.id });

  // A concurrent duplicate won the insert: still idempotent.
  if (inserted.length === 0) return json({ clipId: meta.clipId }, 200);
  return json({ clipId: meta.clipId }, 201);
}
