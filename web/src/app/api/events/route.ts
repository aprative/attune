import { getDb } from "@/db";
import { events } from "@/db/schema";
import { authenticateDevice } from "@/lib/server/auth";
import { json, readJson, unauthorized } from "@/lib/server/http";
import { eventsBody } from "@/lib/validation";

export async function POST(req: Request): Promise<Response> {
  const device = await authenticateDevice(req);
  if (!device) return unauthorized();

  const body = await readJson(req, eventsBody);
  if (!body.ok) return body.response;

  const rows = body.data.events.map((e) => {
    const startedAt = new Date(e.startedAt);
    const endedAt = new Date(e.endedAt);
    return {
      id: e.eventId,
      deviceId: device.id,
      kind: e.kind,
      startedAt,
      endedAt,
      durationMs: Math.max(0, endedAt.getTime() - startedAt.getTime()),
      detail: e.detail,
    };
  });
  if (rows.length > 0) {
    await getDb().insert(events).values(rows).onConflictDoNothing({ target: events.id });
  }
  return json({ accepted: rows.length }, 200);
}
