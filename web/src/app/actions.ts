"use server";

import { randomUUID } from "node:crypto";
import { eq, isNotNull, isNull, and } from "drizzle-orm";
import { cookies } from "next/headers";
import { revalidatePath } from "next/cache";
import { z } from "zod";
import { getDb } from "@/db";
import { clips, conversations, devices, owner, processorKey, userKey, voiceprints } from "@/db/schema";
import { deleteBlobs } from "@/lib/server/blob";
import { appBaseUrl, assertOwner } from "@/lib/server/owner";
import { hashPassword, verifyPassword } from "@/lib/server/password";
import { createSessionToken, SESSION_COOKIE, sessionCookieOptions, TZ_COOKIE } from "@/lib/server/session";
import { newDeviceToken, safeEqual, sha256Hex } from "@/lib/server/tokens";
import { isValidTimeZone } from "@/lib/time";
import { userKeyRecord } from "@/lib/validation";

export type ActionResult<T = undefined> = { ok: true; data: T } | { ok: false; error: string };

const MIN_PASSWORD = 10;

async function startSession(tz: string | undefined) {
  const jar = await cookies();
  jar.set(SESSION_COOKIE, await createSessionToken(), sessionCookieOptions());
  if (isValidTimeZone(tz)) {
    jar.set(TZ_COOKIE, tz, { ...sessionCookieOptions(), httpOnly: false, maxAge: 365 * 24 * 60 * 60 });
  }
}

const setupInput = z.object({
  password: z.string().min(MIN_PASSWORD).max(1024),
  setupCode: z.string().max(1024).optional(),
  userKeyRecord,
  tz: z.string().max(100).optional(),
});

export async function setupAction(input: z.input<typeof setupInput>): Promise<ActionResult> {
  const parsed = setupInput.safeParse(input);
  if (!parsed.success) return { ok: false, error: "Please check the form: the password needs at least 10 characters." };
  const { password, setupCode, userKeyRecord: record, tz } = parsed.data;

  const requiredCode = process.env.SETUP_CODE;
  if (requiredCode && !safeEqual(setupCode ?? "", requiredCode)) return { ok: false, error: "The setup code is wrong." };

  const db = getDb();
  const claimed = await db
    .insert(owner)
    .values({ id: 1, passwordHash: await hashPassword(password) })
    .onConflictDoNothing({ target: owner.id })
    .returning({ id: owner.id });
  if (claimed.length === 0) return { ok: false, error: "This app is already set up. Sign in instead." };

  await db
    .insert(userKey)
    .values({ id: 1, publicKey: record.publicKey, record })
    .onConflictDoUpdate({ target: userKey.id, set: { publicKey: record.publicKey, record, createdAt: new Date() } });

  await startSession(tz);
  return { ok: true, data: undefined };
}

const loginInput = z.object({ password: z.string().min(1).max(1024), tz: z.string().max(100).optional() });

export async function loginAction(input: z.input<typeof loginInput>): Promise<ActionResult> {
  const parsed = loginInput.safeParse(input);
  if (!parsed.success) return { ok: false, error: "Enter your password." };
  const [row] = await getDb().select().from(owner).limit(1);
  if (!row) return { ok: false, error: "This app is not set up yet." };
  if (!(await verifyPassword(row.passwordHash, parsed.data.password))) {
    return { ok: false, error: "That password is not right." };
  }
  await startSession(parsed.data.tz);
  return { ok: true, data: undefined };
}

export async function logoutAction(): Promise<void> {
  const jar = await cookies();
  jar.delete(SESSION_COOKIE);
}

export interface PairingPayload {
  v: 1;
  apiBase: string;
  deviceId: string;
  deviceToken: string;
  userPublicKey: string;
  processorPublicKey: string;
  processorKeyFingerprint: string;
}

export async function createDeviceAction(name: string): Promise<ActionResult<PairingPayload>> {
  await assertOwner();
  const cleanName = name.trim().slice(0, 100) || "Phone";
  const db = getDb();
  const [uk] = await db.select().from(userKey).limit(1);
  const [pk] = await db.select().from(processorKey).limit(1);
  if (!uk) return { ok: false, error: "Owner setup is not complete." };
  if (!pk) return { ok: false, error: "The processor has not registered its key yet. Run processing once, then pair." };

  const id = randomUUID();
  const token = newDeviceToken();
  await db.insert(devices).values({ id, name: cleanName, tokenHash: sha256Hex(token) });
  revalidatePath("/devices");
  return {
    ok: true,
    data: {
      v: 1,
      apiBase: await appBaseUrl(),
      deviceId: id,
      deviceToken: token,
      userPublicKey: uk.publicKey,
      processorPublicKey: pk.publicKey,
      processorKeyFingerprint: pk.fingerprint,
    },
  };
}

export async function revokeDeviceAction(deviceId: string): Promise<void> {
  await assertOwner();
  const id = z.uuid().parse(deviceId);
  await getDb()
    .update(devices)
    .set({ revokedAt: new Date() })
    .where(and(eq(devices.id, id), isNull(devices.revokedAt)));
  revalidatePath("/devices");
}

export async function renamePersonAction(personId: string, displayName: string): Promise<ActionResult> {
  await assertOwner();
  const id = z.uuid().parse(personId);
  const name = displayName.trim().slice(0, 100);
  await getDb()
    .update(voiceprints)
    .set({ displayName: name || null, updatedAt: new Date() })
    .where(eq(voiceprints.id, id));
  revalidatePath("/", "layout");
  return { ok: true, data: undefined };
}

export async function resetProcessorKeyAction(): Promise<void> {
  await assertOwner();
  await getDb().delete(processorKey);
  revalidatePath("/settings");
  revalidatePath("/devices");
}

/** Deletes every clip (row and ciphertext), conversation and transcript. Devices, people and settings stay. */
export async function deleteAllDataAction(confirmation: string): Promise<ActionResult<{ clips: number; conversations: number }>> {
  await assertOwner();
  if (confirmation !== "DELETE") return { ok: false, error: 'Type DELETE to confirm.' };
  const db = getDb();
  const withBlobs = await db
    .select({ pathname: clips.blobPathname })
    .from(clips)
    .where(and(isNotNull(clips.blobPathname), isNull(clips.blobDeletedAt)));
  try {
    await deleteBlobs(withBlobs.map((r) => r.pathname!));
  } catch (e) {
    return { ok: false, error: `Could not delete stored audio: ${e instanceof Error ? e.message : String(e)}` };
  }
  const deletedClips = await db.delete(clips).returning({ id: clips.id });
  const deletedConvs = await db.delete(conversations).returning({ id: conversations.id });
  revalidatePath("/", "layout");
  return { ok: true, data: { clips: deletedClips.length, conversations: deletedConvs.length } };
}
