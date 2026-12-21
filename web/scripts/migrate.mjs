// Applies Drizzle migrations from ./drizzle to DATABASE_URL. Runs before `next build`
// so each Vercel deployment brings the schema up to date. Skips when DATABASE_URL is unset
// (local builds and the first deploy before Neon is connected).
import { neon } from "@neondatabase/serverless";
import { drizzle } from "drizzle-orm/neon-http";
import { migrate } from "drizzle-orm/neon-http/migrator";

const url = process.env.DATABASE_URL;
if (!url) {
  console.log("[migrate] DATABASE_URL not set; skipping migrations.");
  process.exit(0);
}

const db = drizzle({ client: neon(url) });
await migrate(db, { migrationsFolder: "./drizzle" });
console.log("[migrate] Database schema is up to date.");
