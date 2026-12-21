import { cookies, headers } from "next/headers";
import { redirect } from "next/navigation";
import { getDb } from "@/db";
import { owner } from "@/db/schema";
import { isValidTimeZone } from "@/lib/time";
import { SESSION_COOKIE, TZ_COOKIE, verifySessionToken } from "./session";

export async function isOwnerSession(): Promise<boolean> {
  const jar = await cookies();
  return verifySessionToken(jar.get(SESSION_COOKIE)?.value);
}

/** For pages: redirects to /login (or /setup on an empty database). */
export async function requireOwnerPage(): Promise<void> {
  if (await isOwnerSession()) return;
  redirect((await ownerExists()) ? "/login" : "/setup");
}

/** For server actions: throws instead of redirecting. */
export async function assertOwner(): Promise<void> {
  if (!(await isOwnerSession())) throw new Error("Not signed in");
}

export async function ownerExists(): Promise<boolean> {
  const rows = await getDb().select({ id: owner.id }).from(owner).limit(1);
  return rows.length > 0;
}

export async function ownerTimeZone(): Promise<string> {
  const tz = (await cookies()).get(TZ_COOKIE)?.value;
  if (isValidTimeZone(tz)) return tz;
  const fallback = process.env.DEFAULT_TIMEZONE;
  return isValidTimeZone(fallback) ? fallback : "UTC";
}

export async function appBaseUrl(): Promise<string> {
  if (process.env.APP_URL) return process.env.APP_URL.replace(/\/+$/, "");
  const h = await headers();
  const host = h.get("x-forwarded-host") ?? h.get("host") ?? "localhost:3000";
  const proto = h.get("x-forwarded-proto") ?? (host.startsWith("localhost") ? "http" : "https");
  return `${proto}://${host}`;
}
