import { sql } from "drizzle-orm";
import { check, index, integer, jsonb, pgTable, serial, text, timestamp, uuid } from "drizzle-orm/pg-core";
import type { Envelope, EnvelopeWithCt, UserKeyRecord } from "@/lib/crypto/envelope";

const ts = (name: string) => timestamp(name, { withTimezone: true, mode: "date" });

export interface SoundStats {
  speechRatio: number;
  musicRatio: number;
  singingRatio: number;
  mediaPlaying: boolean;
}

export interface SpeakerStat {
  speakerKey: string;
  talkMs: number;
  turns: number;
  words: number;
}

export interface ConversationStats {
  speechMs: number;
  turns: number;
  speakers: SpeakerStat[];
  meDetected: boolean;
  musicMs: number;
}

// Single-row tables use id = 1 enforced by a check constraint.
export const owner = pgTable(
  "owner",
  {
    id: integer("id").primaryKey().default(1),
    passwordHash: text("password_hash").notNull(),
    createdAt: ts("created_at").notNull().defaultNow(),
  },
  (t) => [check("owner_singleton", sql`${t.id} = 1`)],
);

export const userKey = pgTable(
  "user_key",
  {
    id: integer("id").primaryKey().default(1),
    publicKey: text("public_key").notNull(),
    record: jsonb("record").$type<UserKeyRecord>().notNull(),
    createdAt: ts("created_at").notNull().defaultNow(),
  },
  (t) => [check("user_key_singleton", sql`${t.id} = 1`)],
);

export const devices = pgTable("devices", {
  id: uuid("id").primaryKey(),
  name: text("name").notNull(),
  tokenHash: text("token_hash").notNull().unique(),
  createdAt: ts("created_at").notNull().defaultNow(),
  lastSeenAt: ts("last_seen_at"),
  revokedAt: ts("revoked_at"),
});

export const clips = pgTable(
  "clips",
  {
    id: uuid("id").primaryKey(),
    deviceId: uuid("device_id").notNull(),
    kind: text("kind").$type<"speech" | "enrollment">().notNull(),
    personLabel: text("person_label"),
    startedAt: ts("started_at").notNull(),
    endedAt: ts("ended_at").notNull(),
    durationMs: integer("duration_ms").notNull(),
    codec: text("codec").notNull(),
    sampleRate: integer("sample_rate").notNull(),
    sound: jsonb("sound").$type<SoundStats>().notNull(),
    envelope: jsonb("envelope").$type<Envelope>().notNull(),
    blobPathname: text("blob_pathname"),
    blobUrl: text("blob_url"),
    sizeBytes: integer("size_bytes").notNull(),
    status: text("status").$type<"pending" | "processed" | "discarded">().notNull().default("pending"),
    conversationId: uuid("conversation_id"),
    receivedAt: ts("received_at").notNull().defaultNow(),
    processedAt: ts("processed_at"),
    blobDeletedAt: ts("blob_deleted_at"),
  },
  (t) => [index("clips_status_started_idx").on(t.status, t.startedAt)],
);

export const events = pgTable(
  "events",
  {
    id: uuid("id").primaryKey(),
    deviceId: uuid("device_id").notNull(),
    kind: text("kind").$type<"singing" | "music_dropped" | "gap">().notNull(),
    startedAt: ts("started_at").notNull(),
    endedAt: ts("ended_at").notNull(),
    durationMs: integer("duration_ms").notNull(),
    detail: jsonb("detail").$type<Record<string, unknown>>().notNull().default({}),
    receivedAt: ts("received_at").notNull().defaultNow(),
  },
  (t) => [index("events_started_idx").on(t.startedAt)],
);

export const conversations = pgTable(
  "conversations",
  {
    id: uuid("id").primaryKey(),
    startedAt: ts("started_at").notNull(),
    endedAt: ts("ended_at").notNull(),
    clipIds: jsonb("clip_ids").$type<string[]>().notNull(),
    stats: jsonb("stats").$type<ConversationStats>().notNull(),
    transcript: jsonb("transcript").$type<EnvelopeWithCt>().notNull(),
    createdAt: ts("created_at").notNull().defaultNow(),
    updatedAt: ts("updated_at").notNull().defaultNow(),
  },
  (t) => [index("conversations_started_idx").on(t.startedAt)],
);

export const voiceprints = pgTable("voiceprints", {
  id: uuid("id").primaryKey(),
  label: text("label").notNull(),
  displayName: text("display_name"),
  envelope: jsonb("envelope").$type<EnvelopeWithCt>().notNull(),
  createdAt: ts("created_at").notNull().defaultNow(),
  updatedAt: ts("updated_at").notNull().defaultNow(),
});

export const processorKey = pgTable(
  "processor_key",
  {
    id: integer("id").primaryKey().default(1),
    publicKey: text("public_key").notNull(),
    fingerprint: text("fingerprint").notNull(),
    registeredAt: ts("registered_at").notNull().defaultNow(),
  },
  (t) => [check("processor_key_singleton", sql`${t.id} = 1`)],
);

export const syncRequests = pgTable(
  "sync_requests",
  {
    id: serial("id").primaryKey(),
    requestedAt: ts("requested_at").notNull().defaultNow(),
    source: text("source").$type<"device" | "owner">().notNull(),
    status: text("status").$type<"pending" | "dispatched" | "failed">().notNull(),
    error: text("error"),
  },
  (t) => [index("sync_requests_requested_idx").on(t.requestedAt)],
);
