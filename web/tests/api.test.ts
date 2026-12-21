import { randomUUID } from "node:crypto";
import type { PGlite } from "@electric-sql/pglite";
import { eq } from "drizzle-orm";
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import type { DB } from "@/db";
import * as schema from "@/db/schema";
import { fingerprintB64 } from "@/lib/crypto/envelope";
import vectors from "./fixtures/test-vectors.json";
import {
  clipMeta,
  clipRequest,
  createTestDb,
  jsonRequest,
  ownerCookie,
  PROCESSOR_AUTH,
  resetDb,
  seedDevice,
  seedUserKey,
} from "./helpers";

const state = vi.hoisted(() => ({ db: null as unknown as DB }));

vi.mock("@/db", async () => {
  const schemaMod = await import("@/db/schema");
  return { getDb: () => state.db, schema: schemaMod };
});

const blob = vi.hoisted(() => ({
  store: new Map<string, number>(),
  deleted: [] as string[],
}));

vi.mock("@/lib/server/blob", () => ({
  clipPathname: (id: string) => `clips/${id}.bin`,
  putClipCiphertext: vi.fn(async (clipId: string, body: Blob) => {
    const pathname = `clips/${clipId}.bin`;
    blob.store.set(pathname, body.size);
    return { pathname, url: `https://blob.test/${pathname}` };
  }),
  deleteBlobs: vi.fn(async (pathnames: string[]) => {
    for (const p of pathnames) {
      blob.store.delete(p);
      blob.deleted.push(p);
    }
  }),
  signedGetUrls: vi.fn(async (pathnames: string[]) => pathnames.map((p) => `https://blob.test/${p}?signed=1`)),
}));

const clipsRoute = await import("@/app/api/clips/route");
const eventsRoute = await import("@/app/api/events/route");
const syncRoute = await import("@/app/api/sync/route");
const pendingRoute = await import("@/app/api/processor/pending/route");
const resultsRoute = await import("@/app/api/processor/results/route");
const keyRoute = await import("@/app/api/processor/key/route");

let client: PGlite;

beforeAll(async () => {
  const t = await createTestDb();
  state.db = t.db;
  client = t.client;
});

beforeEach(async () => {
  await resetDb(client);
  blob.store.clear();
  blob.deleted.length = 0;
  vi.clearAllMocks();
});

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("POST /api/clips", () => {
  it("stores ciphertext and a pending row, and is idempotent on clipId", async () => {
    const { token } = await seedDevice(state.db);
    const meta = clipMeta();

    const first = await clipsRoute.POST(clipRequest(token, meta));
    expect(first.status).toBe(201);
    expect(await first.json()).toEqual({ clipId: meta.clipId });

    const second = await clipsRoute.POST(clipRequest(token, meta));
    expect(second.status).toBe(200);
    expect(await second.json()).toEqual({ clipId: meta.clipId });

    const rows = await state.db.select().from(schema.clips);
    expect(rows).toHaveLength(1);
    expect(rows[0]).toMatchObject({ status: "pending", blobPathname: `clips/${meta.clipId}.bin`, sizeBytes: 1024 });
    expect(rows[0].startedAt.toISOString()).toBe(meta.startedAt);
    expect(blob.store.size).toBe(1);
  });

  it("rejects missing, unknown and revoked device tokens", async () => {
    const revoked = await seedDevice(state.db, { revoked: true });
    expect((await clipsRoute.POST(clipRequest(null, clipMeta()))).status).toBe(401);
    expect((await clipsRoute.POST(clipRequest("not-a-real-token", clipMeta()))).status).toBe(401);
    expect((await clipsRoute.POST(clipRequest(revoked.token, clipMeta()))).status).toBe(401);
    // The processor token is not a device token.
    expect((await clipsRoute.POST(clipRequest(process.env.PROCESSOR_TOKEN!, clipMeta()))).status).toBe(401);
    expect(await state.db.select().from(schema.clips)).toHaveLength(0);
    expect(blob.store.size).toBe(0);
  });

  it("validates meta", async () => {
    const { token } = await seedDevice(state.db);
    const res = await clipsRoute.POST(clipRequest(token, clipMeta({ kind: "enrollment" })));
    expect(res.status).toBe(400);
    const bad = await clipsRoute.POST(clipRequest(token, clipMeta({ clipId: "nope" })));
    expect(bad.status).toBe(400);
  });

  it("rejects files over 4 MB", async () => {
    const { token } = await seedDevice(state.db);
    const res = await clipsRoute.POST(clipRequest(token, clipMeta(), new Uint8Array(4 * 1024 * 1024 + 1)));
    expect(res.status).toBe(413);
  });
});

describe("POST /api/events", () => {
  it("stores events idempotently and requires a device", async () => {
    const { token } = await seedDevice(state.db);
    const body = {
      events: [
        {
          eventId: randomUUID(),
          kind: "singing",
          startedAt: "2026-12-20T10:00:00.000Z",
          endedAt: "2026-12-20T10:01:30.000Z",
          detail: {},
        },
      ],
    };
    expect((await eventsRoute.POST(jsonRequest("/api/events", body))).status).toBe(401);
    const auth = { authorization: `Bearer ${token}` };
    expect((await eventsRoute.POST(jsonRequest("/api/events", body, auth))).status).toBe(200);
    expect((await eventsRoute.POST(jsonRequest("/api/events", body, auth))).status).toBe(200);
    const rows = await state.db.select().from(schema.events);
    expect(rows).toHaveLength(1);
    expect(rows[0].durationMs).toBe(90000);
  });
});

describe("processor flow", () => {
  it("pending → results marks clips, stores conversations and voiceprints, deletes blobs", async () => {
    await seedUserKey(state.db);
    const { token } = await seedDevice(state.db);
    const keep = clipMeta({ startedAt: "2026-12-20T10:00:00.000Z", endedAt: "2026-12-20T10:01:00.000Z" });
    const drop = clipMeta({ startedAt: "2026-12-20T11:00:00.000Z", endedAt: "2026-12-20T11:01:00.000Z" });
    const enroll = clipMeta({
      kind: "enrollment",
      personLabel: "me",
      startedAt: "2026-12-20T09:00:00.000Z",
      endedAt: "2026-12-20T09:00:30.000Z",
    });
    for (const m of [keep, drop, enroll]) {
      expect((await clipsRoute.POST(clipRequest(token, m))).status).toBe(201);
    }

    expect((await pendingRoute.GET(jsonRequest("/api/processor/pending", null, {}, "GET"))).status).toBe(401);
    const pendingRes = await pendingRoute.GET(jsonRequest("/api/processor/pending", null, PROCESSOR_AUTH, "GET"));
    expect(pendingRes.status).toBe(200);
    const pending = await pendingRes.json();
    expect(pending.userPublicKey).toBe(vectors.user.publicKey);
    expect(pending.voiceprints).toEqual([]);
    // Oldest first.
    expect(pending.clips.map((c: { clipId: string }) => c.clipId)).toEqual([enroll.clipId, keep.clipId, drop.clipId]);
    expect(pending.clips[0]).toMatchObject({
      kind: "enrollment",
      personLabel: "me",
      startedAt: "2026-12-20T09:00:00.000Z",
      durationMs: 61234,
      blobUrl: `https://blob.test/clips/${enroll.clipId}.bin?signed=1`,
      envelope: vectors.clip.envelope,
    });

    const personId = randomUUID();
    const meId = randomUUID();
    const conversationId = vectors.transcript.aad;
    const results = {
      processedClipIds: [keep.clipId, enroll.clipId],
      discardedClipIds: [drop.clipId],
      voiceprints: [
        { personId: meId, label: "me", envelope_with_ct: vectors.transcript.envelope },
        { personId, label: "Sam", envelope_with_ct: vectors.transcript.envelope },
      ],
      conversations: [
        {
          conversationId,
          startedAt: "2026-12-20T10:00:00.000Z",
          endedAt: "2026-12-20T10:01:00.000Z",
          clipIds: [keep.clipId],
          transcript: vectors.transcript.envelope,
          stats: {
            speechMs: 50000,
            turns: 6,
            speakers: [
              { speakerKey: "me", talkMs: 30000, turns: 3, words: 80 },
              { speakerKey: `person:${personId}`, talkMs: 20000, turns: 3, words: 50 },
            ],
            meDetected: true,
            musicMs: 0,
          },
        },
      ],
    };

    expect((await resultsRoute.POST(jsonRequest("/api/processor/results", results))).status).toBe(401);
    const res = await resultsRoute.POST(jsonRequest("/api/processor/results", results, PROCESSOR_AUTH));
    expect(res.status).toBe(200);
    expect(await res.json()).toMatchObject({ ok: true, blobsDeleted: 3, stillPending: 0 });

    const clipRows = await state.db.select().from(schema.clips);
    const byId = new Map(clipRows.map((c) => [c.id, c]));
    expect(byId.get(keep.clipId)).toMatchObject({ status: "processed", conversationId });
    expect(byId.get(enroll.clipId)).toMatchObject({ status: "processed", conversationId: null });
    expect(byId.get(drop.clipId)).toMatchObject({ status: "discarded", conversationId: null });
    for (const c of clipRows) {
      expect(c.blobDeletedAt).not.toBeNull();
      expect(c.blobUrl).toBeNull();
    }
    expect(blob.store.size).toBe(0);
    expect(blob.deleted.sort()).toEqual([keep, drop, enroll].map((m) => `clips/${m.clipId}.bin`).sort());

    const [conv] = await state.db.select().from(schema.conversations);
    expect(conv.id).toBe(conversationId);
    expect(conv.transcript).toEqual(vectors.transcript.envelope);
    expect(conv.stats.speakers).toHaveLength(2);

    // Rename survives a later voiceprint upsert.
    await state.db.update(schema.voiceprints).set({ displayName: "Sammy" }).where(eq(schema.voiceprints.id, personId));
    const retry = await resultsRoute.POST(jsonRequest("/api/processor/results", results, PROCESSOR_AUTH));
    expect(retry.status).toBe(200);
    expect(await retry.json()).toMatchObject({ blobsDeleted: 0 });
    expect(await state.db.select().from(schema.conversations)).toHaveLength(1);
    const prints = await state.db.select().from(schema.voiceprints);
    expect(prints).toHaveLength(2);
    expect(prints.find((p) => p.id === personId)?.displayName).toBe("Sammy");

    const after = await (
      await pendingRoute.GET(jsonRequest("/api/processor/pending", null, PROCESSOR_AUTH, "GET"))
    ).json();
    expect(after.clips).toEqual([]);
    expect(after.voiceprints).toHaveLength(2);
    expect(after.voiceprints[0]).toHaveProperty("envelope_with_ct");
  });

  it("rejects invalid results bodies", async () => {
    const res = await resultsRoute.POST(
      jsonRequest("/api/processor/results", { processedClipIds: ["x"] }, PROCESSOR_AUTH),
    );
    expect(res.status).toBe(400);
  });
});

describe("POST /api/processor/key", () => {
  it("stores once, accepts the same key again, rejects a different key with 409 until reset", async () => {
    const body = { publicKey: vectors.processor.publicKey, fingerprint: vectors.processor.fingerprint };
    expect((await keyRoute.POST(jsonRequest("/api/processor/key", body))).status).toBe(401);
    expect((await keyRoute.POST(jsonRequest("/api/processor/key", body, PROCESSOR_AUTH))).status).toBe(200);
    expect((await keyRoute.POST(jsonRequest("/api/processor/key", body, PROCESSOR_AUTH))).status).toBe(200);

    const other = { publicKey: vectors.user.publicKey, fingerprint: await fingerprintB64(vectors.user.publicKey) };
    const conflict = await keyRoute.POST(jsonRequest("/api/processor/key", other, PROCESSOR_AUTH));
    expect(conflict.status).toBe(409);

    const [row] = await state.db.select().from(schema.processorKey);
    expect(row.fingerprint).toBe(vectors.processor.fingerprint);

    // Owner reset (what the Settings page does), then the new key is accepted.
    await state.db.delete(schema.processorKey);
    expect((await keyRoute.POST(jsonRequest("/api/processor/key", other, PROCESSOR_AUTH))).status).toBe(200);
  });

  it("rejects a fingerprint that does not match the key", async () => {
    const body = { publicKey: vectors.processor.publicKey, fingerprint: "0".repeat(32) };
    expect((await keyRoute.POST(jsonRequest("/api/processor/key", body, PROCESSOR_AUTH))).status).toBe(400);
  });
});

describe("POST /api/sync", () => {
  it("dispatches the workflow, then rate-limits to once per 10 minutes", async () => {
    const { token } = await seedDevice(state.db);
    const fetchMock = vi.fn(async () => new Response(null, { status: 204 }));
    vi.stubGlobal("fetch", fetchMock);

    expect((await syncRoute.POST(jsonRequest("/api/sync", {}))).status).toBe(401);

    const first = await syncRoute.POST(jsonRequest("/api/sync", {}, { authorization: `Bearer ${token}` }));
    expect(first.status).toBe(202);
    expect(await first.json()).toHaveProperty("runRequestedAt");
    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toBe("https://api.github.com/repos/owner/attune/actions/workflows/process.yml/dispatches");
    expect(JSON.parse(init.body as string)).toEqual({ ref: "main" });
    expect((init.headers as Record<string, string>).authorization).toBe("Bearer test-github-token");

    // Owner session is also accepted, but the limit is shared.
    const second = await syncRoute.POST(jsonRequest("/api/sync", {}, await ownerCookie()));
    expect(second.status).toBe(429);
    const body = await second.json();
    expect(body.retryAfterSec).toBeGreaterThan(590);
    expect(body.retryAfterSec).toBeLessThanOrEqual(600);
    expect(fetchMock).toHaveBeenCalledTimes(1);

    // After the window passes, a new request goes through.
    await state.db
      .update(schema.syncRequests)
      .set({ requestedAt: new Date(Date.now() - 11 * 60 * 1000) });
    expect((await syncRoute.POST(jsonRequest("/api/sync", {}, await ownerCookie()))).status).toBe(202);
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it("does not count a failed dispatch toward the limit", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => new Response("bad", { status: 500 })));
    const owner = await ownerCookie();
    expect((await syncRoute.POST(jsonRequest("/api/sync", {}, owner))).status).toBe(502);
    vi.stubGlobal("fetch", vi.fn(async () => new Response(null, { status: 204 })));
    expect((await syncRoute.POST(jsonRequest("/api/sync", {}, owner))).status).toBe(202);
  });
});
