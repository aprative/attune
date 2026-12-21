import { and, desc, eq, gt, inArray } from "drizzle-orm";
import { getDb } from "@/db";
import { syncRequests } from "@/db/schema";
import { githubConfig } from "./env";

export const SYNC_INTERVAL_MS = 10 * 60 * 1000;

export type SyncOutcome =
  | { ok: true; runRequestedAt: string }
  | { ok: false; status: 429; retryAfterSec: number }
  | { ok: false; status: 502; message: string };

/** Rate-limited GitHub workflow_dispatch. Failed dispatches do not count toward the limit. */
export async function requestSync(source: "device" | "owner"): Promise<SyncOutcome> {
  const db = getDb();
  const now = Date.now();
  const [recent] = await db
    .select({ requestedAt: syncRequests.requestedAt })
    .from(syncRequests)
    .where(
      and(
        inArray(syncRequests.status, ["pending", "dispatched"]),
        gt(syncRequests.requestedAt, new Date(now - SYNC_INTERVAL_MS)),
      ),
    )
    .orderBy(desc(syncRequests.requestedAt))
    .limit(1);
  if (recent) {
    const retryAfterSec = Math.max(1, Math.ceil((recent.requestedAt.getTime() + SYNC_INTERVAL_MS - now) / 1000));
    return { ok: false, status: 429, retryAfterSec };
  }

  const requestedAt = new Date(now);
  const [row] = await db
    .insert(syncRequests)
    .values({ requestedAt, source, status: "pending" })
    .returning({ id: syncRequests.id });

  try {
    const cfg = githubConfig();
    const res = await fetch(
      `https://api.github.com/repos/${cfg.repo}/actions/workflows/${encodeURIComponent(cfg.workflow)}/dispatches`,
      {
        method: "POST",
        headers: {
          accept: "application/vnd.github+json",
          authorization: `Bearer ${cfg.token}`,
          "x-github-api-version": "2022-11-28",
          "content-type": "application/json",
          "user-agent": "attune-web",
        },
        body: JSON.stringify({ ref: cfg.ref }),
      },
    );
    if (!res.ok) {
      const text = (await res.text()).slice(0, 500);
      throw new Error(`GitHub responded ${res.status}: ${text}`);
    }
    await db.update(syncRequests).set({ status: "dispatched" }).where(eq(syncRequests.id, row.id));
    return { ok: true, runRequestedAt: requestedAt.toISOString() };
  } catch (e) {
    const message = e instanceof Error ? e.message : String(e);
    await db.update(syncRequests).set({ status: "failed", error: message }).where(eq(syncRequests.id, row.id));
    return { ok: false, status: 502, message };
  }
}
