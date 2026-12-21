import { getDb } from "@/db";
import { userKey } from "@/db/schema";
import { error, json, unauthorized } from "@/lib/server/http";
import { isOwnerRequest } from "@/lib/server/session";

/** The passphrase-protected user key record. Opened only in the browser. */
export async function GET(req: Request): Promise<Response> {
  if (!(await isOwnerRequest(req))) return unauthorized();
  const [row] = await getDb().select({ record: userKey.record }).from(userKey).limit(1);
  if (!row) return error(404, "no user key");
  return json(row.record);
}
