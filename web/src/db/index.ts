import { neon } from "@neondatabase/serverless";
import type { PgDatabase, PgQueryResultHKT } from "drizzle-orm/pg-core";
import { drizzle } from "drizzle-orm/neon-http";
import * as schema from "./schema";

// Driver-agnostic type so tests can substitute PGlite. Code must not rely on transactions
// (neon-http has none); every write path is written to be idempotent instead.
export type DB = PgDatabase<PgQueryResultHKT, typeof schema>;

let db: DB | null = null;

/** Lazily created so `next build` works without DATABASE_URL. */
export function getDb(): DB {
  if (!db) {
    const url = process.env.DATABASE_URL;
    if (!url) throw new Error("DATABASE_URL is not set");
    db = drizzle({ client: neon(url), schema }) as unknown as DB;
  }
  return db;
}

export { schema };
