// Envelope v1 and user-key storage, exactly as specified in docs/CONTRACTS.md.
// Isomorphic: used by the browser (decrypting transcripts, setup, unlock) and by tests.
import sodium from "libsodium-wrappers-sumo";

export type Sodium = typeof sodium;

export const ENVELOPE_ALG = "xc20p1305+sealedbox";
export const USER_KEY_AAD = "attune-user-key";
export const USER_KEY_OPSLIMIT = 3;
export const USER_KEY_MEMLIMIT = 67108864;

export type RecipientRole = "processor" | "user";

export interface Envelope {
  v: 1;
  alg: typeof ENVELOPE_ALG;
  nonce: string;
  keys: Record<string, string>;
}

export interface EnvelopeWithCt extends Envelope {
  ct: string;
}

export interface UserKeyRecord {
  v: 1;
  publicKey: string;
  kdf: "argon2id13";
  opslimit: number;
  memlimit: number;
  salt: string;
  nonce: string;
  sealedSecretKey: string;
}

export async function getSodium(): Promise<Sodium> {
  await sodium.ready;
  return sodium;
}

export function b64encode(s: Sodium, bytes: Uint8Array): string {
  return s.to_base64(bytes, s.base64_variants.ORIGINAL);
}

export function b64decode(s: Sodium, text: string): Uint8Array {
  return s.from_base64(text, s.base64_variants.ORIGINAL);
}

/** Lowercase hex of the first 16 bytes of sha256(publicKeyRaw). */
export function fingerprintOf(s: Sodium, publicKey: Uint8Array): string {
  return s.to_hex(s.crypto_hash_sha256(publicKey).subarray(0, 16));
}

export async function fingerprintB64(publicKeyB64: string): Promise<string> {
  const s = await getSodium();
  return fingerprintOf(s, b64decode(s, publicKeyB64));
}

export async function sealBytes(
  plaintext: Uint8Array,
  aad: string,
  recipients: Partial<Record<RecipientRole, Uint8Array>>,
): Promise<{ envelope: Envelope; ct: Uint8Array }> {
  const s = await getSodium();
  const fileKey = s.randombytes_buf(32);
  const nonce = s.randombytes_buf(24);
  const ct = s.crypto_aead_xchacha20poly1305_ietf_encrypt(plaintext, s.from_string(aad), null, nonce, fileKey);
  const keys: Record<string, string> = {};
  for (const [role, pk] of Object.entries(recipients)) {
    if (pk) keys[role] = b64encode(s, s.crypto_box_seal(fileKey, pk));
  }
  s.memzero(fileKey);
  return { envelope: { v: 1, alg: ENVELOPE_ALG, nonce: b64encode(s, nonce), keys }, ct };
}

export async function openBytes(
  envelope: Envelope,
  ct: Uint8Array,
  aad: string,
  role: RecipientRole,
  publicKey: Uint8Array,
  secretKey: Uint8Array,
): Promise<Uint8Array> {
  const s = await getSodium();
  if (envelope.v !== 1 || envelope.alg !== ENVELOPE_ALG) throw new Error("Unsupported envelope");
  const wrapped = envelope.keys[role];
  if (!wrapped) throw new Error(`Envelope has no key for ${role}`);
  const fileKey = s.crypto_box_seal_open(b64decode(s, wrapped), publicKey, secretKey);
  try {
    return s.crypto_aead_xchacha20poly1305_ietf_decrypt(null, ct, s.from_string(aad), b64decode(s, envelope.nonce), fileKey);
  } finally {
    s.memzero(fileKey);
  }
}

export async function sealJson(
  value: unknown,
  aad: string,
  recipients: Partial<Record<RecipientRole, Uint8Array>>,
): Promise<EnvelopeWithCt> {
  const s = await getSodium();
  const { envelope, ct } = await sealBytes(s.from_string(JSON.stringify(value)), aad, recipients);
  return { ...envelope, ct: b64encode(s, ct) };
}

export async function openJson<T = unknown>(
  envelope: EnvelopeWithCt,
  aad: string,
  role: RecipientRole,
  publicKey: Uint8Array,
  secretKey: Uint8Array,
): Promise<T> {
  const s = await getSodium();
  const plain = await openBytes(envelope, b64decode(s, envelope.ct), aad, role, publicKey, secretKey);
  return JSON.parse(s.to_string(plain)) as T;
}

function deriveKek(s: Sodium, passphrase: string, salt: Uint8Array, opslimit: number, memlimit: number): Uint8Array {
  return s.crypto_pwhash(32, passphrase, salt, opslimit, memlimit, s.crypto_pwhash_ALG_ARGON2ID13);
}

/** Generates the user X25519 key pair and the passphrase-protected storage record. Browser only in production. */
export async function createUserKey(passphrase: string): Promise<{
  record: UserKeyRecord;
  publicKey: Uint8Array;
  secretKey: Uint8Array;
}> {
  const s = await getSodium();
  const kp = s.crypto_box_keypair();
  const salt = s.randombytes_buf(16);
  const nonce = s.randombytes_buf(24);
  const kek = deriveKek(s, passphrase, salt, USER_KEY_OPSLIMIT, USER_KEY_MEMLIMIT);
  const sealed = s.crypto_aead_xchacha20poly1305_ietf_encrypt(kp.privateKey, s.from_string(USER_KEY_AAD), null, nonce, kek);
  s.memzero(kek);
  return {
    record: {
      v: 1,
      publicKey: b64encode(s, kp.publicKey),
      kdf: "argon2id13",
      opslimit: USER_KEY_OPSLIMIT,
      memlimit: USER_KEY_MEMLIMIT,
      salt: b64encode(s, salt),
      nonce: b64encode(s, nonce),
      sealedSecretKey: b64encode(s, sealed),
    },
    publicKey: kp.publicKey,
    secretKey: kp.privateKey,
  };
}

/** Opens the stored user secret key with the passphrase. Throws on a wrong passphrase. */
export async function openUserKey(record: UserKeyRecord, passphrase: string): Promise<{ publicKey: Uint8Array; secretKey: Uint8Array }> {
  const s = await getSodium();
  if (record.v !== 1 || record.kdf !== "argon2id13") throw new Error("Unsupported key record");
  const kek = deriveKek(s, passphrase, b64decode(s, record.salt), record.opslimit, record.memlimit);
  let secretKey: Uint8Array;
  try {
    secretKey = s.crypto_aead_xchacha20poly1305_ietf_decrypt(
      null,
      b64decode(s, record.sealedSecretKey),
      s.from_string(USER_KEY_AAD),
      b64decode(s, record.nonce),
      kek,
    );
  } catch {
    throw new Error("Wrong passphrase");
  } finally {
    s.memzero(kek);
  }
  const publicKey = b64decode(s, record.publicKey);
  if (s.compare(s.crypto_scalarmult_base(secretKey), publicKey) !== 0) throw new Error("Key record is inconsistent");
  return { publicKey, secretKey };
}
