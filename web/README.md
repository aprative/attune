# Attune web

Dashboard and API for Attune. Runs on Vercel with Neon Postgres and a private Vercel Blob store.
Spec: `../docs/ARCHITECTURE.md` and `../docs/CONTRACTS.md`.

What the server stores: encrypted audio (Blob), encrypted transcripts and voiceprints (Postgres), and plaintext
timestamps, durations and talk-time stats. Transcripts are decrypted only in the browser, with a key opened by your
encryption passphrase. The passphrase never leaves the browser.

## Deploy (one time)

You need a Vercel account, a GitHub account with this repository pushed to it, and about 20 minutes.

1. **Create the Vercel project.** In Vercel: Add New → Project → import this GitHub repository.
   Set **Root Directory** to `web`. Framework is detected as Next.js. Do not deploy yet (or let the first deploy fail; that is fine).
2. **Add the database.** In the project: Storage → Create Database → **Neon** (Marketplace) → pick the region closest to
   you (e.g. US West for Utah) → Free plan is enough → connect it to the project for all environments.
   This adds `DATABASE_URL`.
3. **Add the clip store.** Storage → Create → **Blob** → name `attune-clips` → access **Private** → connect to the project
   for all environments. This adds the Blob credentials.
4. **Create a GitHub token.** GitHub → Settings → Developer settings → Fine-grained tokens → Generate.
   Repository access: only this repository. Permissions: **Actions: Read and write**. Copy the token.
5. **Add environment variables.** Project → Settings → Environment Variables (all environments):

   | Name | Value |
   |---|---|
   | `SESSION_SECRET` | 48 random characters (e.g. from a password manager generator) |
   | `PROCESSOR_TOKEN` | another long random string; put the same value in the processor's config |
   | `GITHUB_TOKEN` | the token from step 4 |
   | `GITHUB_REPO` | `your-github-name/your-repo-name` |
   | `GITHUB_WORKFLOW` | `process.yml` |
   | `GITHUB_REF` | `main` |
   | `SETUP_CODE` | a short code only you know (recommended; blocks anyone else from claiming the app before you) |
   | `DEFAULT_TIMEZONE` | `America/Denver` (optional) |

   `.env.example` lists every variable with a one-line description.
6. **Deploy.** Deployments → Redeploy (or push to `main`). The build applies the database schema automatically
   (`scripts/migrate.mjs` runs before `next build`).
7. **Set up your account.** Open the deployment URL. You land on `/setup`:
   - enter the setup code (if you set one), an account password, and an **encryption passphrase**;
   - save the passphrase in a password manager first. **If it is lost, transcripts cannot be recovered by anyone.**
8. **Register the processor.** Settings → **Sync now**. The processor run posts its public key. Devices then shows the
   processor key fingerprint. Verify it once with `processor/scripts/verify_key.py` against the enclave.
9. **Pair the phone.** Devices → name the phone → Create → scan the QR code in the Attune Android app.
   The token is shown once.

## Daily use

- **Today / Days:** plaintext stats; no unlock needed.
- **Unlock** (top right): enter the encryption passphrase to read transcripts and search. The opened key is kept only in
  this browser tab (sessionStorage) and is forgotten on **Lock** or when the tab closes.
- **Search:** decrypts the last 30 days in the browser and searches there.

## API (summary; full shapes in CONTRACTS.md)

| Route | Caller | Notes |
|---|---|---|
| `POST /api/clips` | phone | multipart `meta` + `file` (≤ 4 MB). 201 new, 200 repeat. |
| `POST /api/events` | phone | duration-only events, idempotent on `eventId`. |
| `POST /api/sync` | phone or owner | GitHub `workflow_dispatch`; 1 per 10 min, else 429 `{ retryAfterSec }`. |
| `GET /api/processor/pending` | processor | ≤ 500 oldest pending clips. `blobUrl` is a presigned private-Blob URL valid for 2 hours; fetch it with a plain GET. |
| `POST /api/processor/results` | processor | idempotent; deletes Blob objects of processed and discarded clips. |
| `POST /api/processor/key` | processor | stored once; a different key gets 409 until reset in Settings. |

## Local development

```bash
npm install
cp .env.example .env.local   # fill in values, or `vercel env pull .env.local`
npm run db:migrate           # needs DATABASE_URL
npm run dev
npm test                     # crypto vectors + API handlers (in-memory Postgres, mocked Blob)
```

After changing `src/db/schema.ts`, run `npm run db:generate` and commit the new file in `drizzle/`.
