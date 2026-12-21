import { and, eq, isNull } from "drizzle-orm";
import { getDb } from "@/db";
import { devices } from "@/db/schema";
import { bearerToken, safeEqual, sha256Hex } from "./tokens";

export type Device = typeof devices.$inferSelect;

/** Returns the active (not revoked) device for the bearer token, or null. */
export async function authenticateDevice(req: Request): Promise<Device | null> {
  const token = bearerToken(req);
  if (!token) return null;
  const db = getDb();
  const [device] = await db
    .select()
    .from(devices)
    .where(and(eq(devices.tokenHash, sha256Hex(token)), isNull(devices.revokedAt)))
    .limit(1);
  if (!device) return null;
  await db.update(devices).set({ lastSeenAt: new Date() }).where(eq(devices.id, device.id));
  return device;
}

export function isProcessorRequest(req: Request): boolean {
  const expected = process.env.PROCESSOR_TOKEN;
  const token = bearerToken(req);
  if (!expected || !token) return false;
  return safeEqual(token, expected);
}
