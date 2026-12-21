import { authenticateDevice } from "@/lib/server/auth";
import { error, json, unauthorized } from "@/lib/server/http";
import { isOwnerRequest } from "@/lib/server/session";
import { requestSync } from "@/lib/server/sync";

export async function POST(req: Request): Promise<Response> {
  let source: "device" | "owner";
  if (await isOwnerRequest(req)) source = "owner";
  else if (await authenticateDevice(req)) source = "device";
  else return unauthorized();

  const outcome = await requestSync(source);
  if (outcome.ok) return json({ runRequestedAt: outcome.runRequestedAt }, 202);
  if (outcome.status === 429) {
    return json({ retryAfterSec: outcome.retryAfterSec }, 429, { "retry-after": String(outcome.retryAfterSec) });
  }
  return error(502, "could not start processing", { detail: outcome.message });
}
