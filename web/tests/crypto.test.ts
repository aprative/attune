import { describe, expect, it } from "vitest";
import vectors from "./fixtures/test-vectors.json";
import {
  b64decode,
  b64encode,
  createUserKey,
  type Envelope,
  type EnvelopeWithCt,
  fingerprintB64,
  getSodium,
  openBytes,
  openJson,
  openUserKey,
  sealBytes,
  sealJson,
  type UserKeyRecord,
} from "@/lib/crypto/envelope";

async function userKeys() {
  const s = await getSodium();
  return { s, pk: b64decode(s, vectors.user.publicKey), sk: b64decode(s, vectors.user.secretKey) };
}

describe("contract test vectors", () => {
  it("processor fingerprint matches", async () => {
    expect(await fingerprintB64(vectors.processor.publicKey)).toBe(vectors.processor.fingerprint);
  });

  it("decrypts the clip vector with the user key", async () => {
    const { s, pk, sk } = await userKeys();
    const plain = await openBytes(
      vectors.clip.envelope as Envelope,
      b64decode(s, vectors.clip.ciphertext),
      vectors.clip.aad,
      "user",
      pk,
      sk,
    );
    expect(s.to_hex(s.crypto_hash_sha256(plain))).toBe(vectors.clip.plaintextSha256);
  });

  it("rejects the clip vector with the wrong aad", async () => {
    const { s, pk, sk } = await userKeys();
    await expect(
      openBytes(vectors.clip.envelope as Envelope, b64decode(s, vectors.clip.ciphertext), "other-id", "user", pk, sk),
    ).rejects.toThrow();
  });

  it("decrypts the transcript vector with the user key", async () => {
    const { pk, sk } = await userKeys();
    const t = await openJson(vectors.transcript.envelope as EnvelopeWithCt, vectors.transcript.aad, "user", pk, sk);
    expect(t).toEqual(JSON.parse(vectors.transcript.plaintext));
  });

  it("opens the userKeyStorage record with its passphrase", async () => {
    const { s } = await userKeys();
    const { secretKey, publicKey } = await openUserKey(
      vectors.userKeyStorage.record as UserKeyRecord,
      vectors.userKeyStorage.passphrase,
    );
    expect(b64encode(s, secretKey)).toBe(vectors.user.secretKey);
    expect(b64encode(s, publicKey)).toBe(vectors.user.publicKey);
  });

  it("rejects a wrong passphrase", async () => {
    await expect(openUserKey(vectors.userKeyStorage.record as UserKeyRecord, "wrong passphrase")).rejects.toThrow(
      "Wrong passphrase",
    );
  });
});

describe("own envelopes", () => {
  it("round-trips a binary envelope for both recipients", async () => {
    const s = await getSodium();
    const proc = s.crypto_box_keypair();
    const user = s.crypto_box_keypair();
    const data = s.randombytes_buf(5000);
    const { envelope, ct } = await sealBytes(data, "clip-id", { processor: proc.publicKey, user: user.publicKey });
    expect(envelope.alg).toBe("xc20p1305+sealedbox");
    expect(b64decode(s, envelope.nonce).length).toBe(24);
    expect(await openBytes(envelope, ct, "clip-id", "user", user.publicKey, user.privateKey)).toEqual(data);
    expect(await openBytes(envelope, ct, "clip-id", "processor", proc.publicKey, proc.privateKey)).toEqual(data);
  });

  it("round-trips a JSON envelope and a fresh user key record", async () => {
    const { record, publicKey, secretKey } = await createUserKey("a long test passphrase");
    expect(record).toMatchObject({ v: 1, kdf: "argon2id13", opslimit: 3, memlimit: 67108864 });
    const opened = await openUserKey(record, "a long test passphrase");
    expect(opened.secretKey).toEqual(secretKey);

    const value = { v: 1, conversationId: "abc", segments: [{ speakerKey: "me", startMs: 0, endMs: 10, text: "héllo" }] };
    const env = await sealJson(value, "abc", { user: publicKey });
    expect(await openJson(env, "abc", "user", publicKey, secretKey)).toEqual(value);
  });
});
