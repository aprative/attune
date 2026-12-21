// zod schemas mirroring docs/CONTRACTS.md.
import { z } from "zod";

const B64 = /^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$/;

export const b64 = z.string().min(1).regex(B64, "must be standard base64 with padding");
/** Base64 that decodes to exactly 32 bytes (raw X25519 key). */
export const b64Key32 = z
  .string()
  .regex(B64, "must be standard base64 with padding")
  .refine((s) => s.length === 44 && Buffer.from(s, "base64").length === 32, "must be a 32-byte key");
export const id = z.uuid().transform((s) => s.toLowerCase());
export const iso = z.iso.datetime({ offset: true });

export const envelope = z.object({
  v: z.literal(1),
  alg: z.literal("xc20p1305+sealedbox"),
  nonce: b64,
  keys: z.object({ processor: b64, user: b64 }),
});

export const envelopeWithCt = envelope.extend({ ct: b64 });

export const clipMeta = z
  .object({
    clipId: id,
    kind: z.enum(["speech", "enrollment"]),
    personLabel: z.string().min(1).max(200).nullish(),
    startedAt: iso,
    endedAt: iso,
    durationMs: z.number().int().nonnegative(),
    codec: z.string().min(1).max(64),
    sampleRate: z.number().int().positive(),
    sound: z.object({
      speechRatio: z.number().min(0).max(1),
      musicRatio: z.number().min(0).max(1),
      singingRatio: z.number().min(0).max(1),
      mediaPlaying: z.boolean(),
    }),
    envelope,
  })
  .refine((m) => m.kind !== "enrollment" || !!m.personLabel, {
    message: "personLabel is required for enrollment clips",
    path: ["personLabel"],
  });

export const eventsBody = z.object({
  events: z
    .array(
      z.object({
        eventId: id,
        kind: z.enum(["singing", "music_dropped", "gap"]),
        startedAt: iso,
        endedAt: iso,
        detail: z.record(z.string(), z.unknown()).optional().default({}),
      }),
    )
    .max(1000),
});

const speakerKey = z.string().regex(/^(me|person:[0-9a-fA-F-]{36}|unknown:\d+)$/, "invalid speakerKey");

export const conversationStats = z.object({
  speechMs: z.number().int().nonnegative(),
  turns: z.number().int().nonnegative(),
  speakers: z.array(
    z.object({
      speakerKey,
      talkMs: z.number().int().nonnegative(),
      turns: z.number().int().nonnegative(),
      words: z.number().int().nonnegative(),
    }),
  ),
  meDetected: z.boolean(),
  musicMs: z.number().int().nonnegative(),
});

export const resultsBody = z.object({
  processedClipIds: z.array(id).default([]),
  discardedClipIds: z.array(id).default([]),
  voiceprints: z
    .array(z.object({ personId: id, label: z.string().min(1).max(200), envelope_with_ct: envelopeWithCt }))
    .default([]),
  conversations: z
    .array(
      z.object({
        conversationId: id,
        startedAt: iso,
        endedAt: iso,
        clipIds: z.array(id),
        transcript: envelopeWithCt,
        stats: conversationStats,
      }),
    )
    .default([]),
});

export const processorKeyBody = z.object({
  publicKey: b64Key32,
  fingerprint: z.string().regex(/^[0-9a-f]{32}$/, "fingerprint must be 32 lowercase hex chars"),
});

export const userKeyRecord = z.object({
  v: z.literal(1),
  publicKey: b64Key32,
  kdf: z.literal("argon2id13"),
  opslimit: z.literal(3),
  memlimit: z.literal(67108864),
  salt: b64.refine((s) => Buffer.from(s, "base64").length === 16, "salt must be 16 bytes"),
  nonce: b64.refine((s) => Buffer.from(s, "base64").length === 24, "nonce must be 24 bytes"),
  sealedSecretKey: b64.refine((s) => Buffer.from(s, "base64").length === 48, "sealed key must be 48 bytes"),
});
