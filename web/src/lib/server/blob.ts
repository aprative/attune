// Vercel Blob access for clip ciphertext. The store is private; the processor receives
// short-lived presigned GET URLs. Tests replace this module with a mock.
import { del, issueSignedToken, presignUrl, put } from "@vercel/blob";

export const SIGNED_URL_TTL_MS = 2 * 60 * 60 * 1000;

export function clipPathname(clipId: string): string {
  return `clips/${clipId}.bin`;
}

export async function putClipCiphertext(clipId: string, body: Blob): Promise<{ pathname: string; url: string }> {
  const res = await put(clipPathname(clipId), body, {
    access: "private",
    addRandomSuffix: false,
    // A retried upload whose DB insert failed earlier must be able to overwrite.
    allowOverwrite: true,
    contentType: "application/octet-stream",
  });
  return { pathname: res.pathname, url: res.url };
}

export async function deleteBlobs(pathnames: string[]): Promise<void> {
  for (let i = 0; i < pathnames.length; i += 500) {
    await del(pathnames.slice(i, i + 500));
  }
}

/** One delegation token, then a local HMAC per clip. URLs expire after SIGNED_URL_TTL_MS. */
export async function signedGetUrls(pathnames: string[]): Promise<string[]> {
  if (pathnames.length === 0) return [];
  const validUntil = Date.now() + SIGNED_URL_TTL_MS;
  const token = await issueSignedToken({ pathname: "*", operations: ["get"], validUntil });
  return Promise.all(
    pathnames.map(async (pathname) => {
      const { presignedUrl } = await presignUrl(token, { operation: "get", pathname, access: "private", validUntil });
      return presignedUrl;
    }),
  );
}
