import { randomUUID } from "node:crypto";
import { PGlite } from "@electric-sql/pglite";
import { drizzle } from "drizzle-orm/pglite";
import { migrate } from "drizzle-orm/pglite/migrator";
import * as schema from "@/db/schema";
import type { DB } from "@/db";
import { createSessionToken, SESSION_COOKIE } from "@/lib/server/session";
import { newDeviceToken, sha256Hex } from "@/lib/server/tokens";
import vectors from "./fixtures/test-vectors.json";

export async function createTestDb(): Promise<{ db: DB; client: PGlite }> {
  const client = new PGlite();
  const db = drizzle({ client, schema });
  await migrate(db, { migrationsFolder: "./drizzle" });
  return { db: db as unknown as DB, client };
}

export async function resetDb(client: PGlite) {
  await client.exec(
    "TRUNCATE owner, user_key, devices, clips, events, conversations, voiceprints, processor_key, sync_requests RESTART IDENTITY",
  );
}

export async function seedUserKey(db: DB) {
  await db.insert(schema.userKey).values({
    id: 1,
    publicKey: vectors.user.publicKey,
    record: vectors.userKeyStorage.record as never,
  });
}

export async function seedDevice(db: DB, opts: { revoked?: boolean } = {}) {
  const token = newDeviceToken();
  const id = randomUUID();
  await db.insert(schema.devices).values({
    id,
    name: "Pixel",
    tokenHash: sha256Hex(token),
    revokedAt: opts.revoked ? new Date() : null,
  });
  return { id, token };
}

export const PROCESSOR_AUTH = { authorization: `Bearer ${process.env.PROCESSOR_TOKEN}` };

export async function ownerCookie(): Promise<Record<string, string>> {
  return { cookie: `${SESSION_COOKIE}=${await createSessionToken()}` };
}

export function clipMeta(overrides: Record<string, unknown> = {}) {
  const startedAt = new Date("2026-12-20T18:04:05.123Z");
  return {
    clipId: randomUUID(),
    kind: "speech",
    startedAt: startedAt.toISOString(),
    endedAt: new Date(startedAt.getTime() + 61234).toISOString(),
    durationMs: 61234,
    codec: "aac-lc/m4a",
    sampleRate: 16000,
    sound: { speechRatio: 0.82, musicRatio: 0.1, singingRatio: 0, mediaPlaying: false },
    envelope: vectors.clip.envelope,
    ...overrides,
  };
}

export function clipRequest(token: string | null, meta: Record<string, unknown>, bytes = new Uint8Array(1024)) {
  const form = new FormData();
  form.set("meta", JSON.stringify(meta));
  form.set("file", new Blob([bytes], { type: "application/octet-stream" }), "clip.bin");
  return new Request("http://localhost/api/clips", {
    method: "POST",
    headers: token ? { authorization: `Bearer ${token}` } : {},
    body: form,
  });
}

export function jsonRequest(url: string, body: unknown, headers: Record<string, string> = {}, method = "POST") {
  return new Request(`http://localhost${url}`, {
    method,
    headers: { "content-type": "application/json", ...headers },
    body: method === "GET" ? undefined : JSON.stringify(body),
  });
}
