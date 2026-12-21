import sodium from "libsodium-wrappers-sumo";

export async function hashPassword(password: string): Promise<string> {
  await sodium.ready;
  return sodium.crypto_pwhash_str(
    password,
    sodium.crypto_pwhash_OPSLIMIT_INTERACTIVE,
    sodium.crypto_pwhash_MEMLIMIT_INTERACTIVE,
  );
}

export async function verifyPassword(hash: string, password: string): Promise<boolean> {
  await sodium.ready;
  try {
    return sodium.crypto_pwhash_str_verify(hash, password);
  } catch {
    return false;
  }
}
