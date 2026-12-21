# Attune — architecture (MVP, phase 1)

Working name. Personal-use first; built so it can become a product later.

## Privacy rule

No third party can read conversations as spoken. Audio and transcripts are encrypted on the phone or inside
the attested processor, and only two keys can open them:

- **Processor key** — X25519 key pair generated inside the Tinfoil confidential container. Private key never
  leaves the enclave (kept on Tinfoil's encrypted volume).
- **User key** — X25519 key pair generated in the owner's browser at setup. Private key is stored in the
  database only after being encrypted with the owner's passphrase (Argon2id), so Vercel/Neon hold ciphertext.

Vercel, Neon and Vercel Blob see: ciphertext, timestamps, durations, sound tags, speaker talk-time stats and
outcome stats. That is acceptable per the owner. They never see audio or words.

Known gap (MVP): the phone receives the processor public key from the web app at pairing. The owner verifies its
fingerprint once against the enclave's attested `/public-key` with `processor/scripts/verify_key.py`. A
product version should verify attestation on the phone itself.

## Components

| Folder | What | Runs on |
|---|---|---|
| `android/` | Always-on capture app: mic → energy gate → YAMNet sound classifier (speech vs music/singing) → speech clips → AAC → encrypt → upload | Owner's Android phone |
| `web/` | Dashboard + API: pairing, clip intake, sync trigger, encrypted transcript viewer (decrypts in browser), stats | Vercel + Neon Postgres + Vercel Blob |
| `processor/` | Batch job: decrypt clips, transcribe (faster-whisper large-v3-turbo, word timestamps), speaker labels (sherpa-onnx diarization + voiceprint matching), conversation grouping, stats, re-encrypt transcripts | Tinfoil confidential CPU container |
| `.github/workflows/process.yml` | Starts the Tinfoil container, waits for the run to finish, stops it | GitHub Actions (free) |

## Flow

1. Phone records continuously in a foreground service. Silence never leaves the RAM ring buffer.
2. Sound with energy is classified every ~1 s with YAMNet. Kept: speech, child speech, conversation, speech over
   music. Dropped before any upload: music only, singing only, phone's own media playing with no speech.
   Singing is logged as a duration-only event (`kind: "singing"`, no audio).
3. A clip starts at speech (with 2 s pre-roll) and ends after 8 s without speech or at 10 min.
4. Clip is AAC-encoded (16 kHz mono, 24 kbps), encrypted (see `docs/CONTRACTS.md`), queued on disk.
5. Upload worker sends queued clips every hour on Wi-Fi or charging, and on "Sync now".
6. Processing runs every 3 hours (GitHub Actions cron) and on demand (`POST /api/sync` → workflow_dispatch).
   The workflow deploys the container, polls `/status` until the run is done, stops the container.
7. Processor pulls pending clips, processes, posts encrypted transcripts + plaintext stats back to the web app.
8. Dashboard shows stats without unlocking; transcripts after the owner enters the passphrase (decrypted in
   the browser).

## Legal guardrail (Utah, one-party consent)

Processor discards any conversation in which the owner's enrolled voice ("me") is not detected; it identifies
speakers first, so discarded conversations are never transcribed, and their clips are deleted. Clips recorded
before "me" is enrolled are discarded the same way, so enroll "me" before turning capture on.

## Processor key protection

The processor's private key sits on a Tinfoil encrypted volume. The volume's unlock key
(`ATTUNE_DATA_VOLUME_KEY`) is released by our own keyserver only to an enclave whose attestation matches this exact
release, so Tinfoil never holds it. Storing the unlock key as a Tinfoil-managed secret would be simpler but lets
Tinfoil read the volume, which breaks the privacy rule; it is not used.

- At every boot, Tinfoil's CVM boot program asks the keyserver for a nonce, attests over it, and sends the
  attestation over mutual TLS. The keyserver releases the key only if the attestation verifies as a GitHub release
  of `aprative/attune` with an approved tag, the TLS client key matches the attested key, and the client
  certificate is for our instance's domain.
- Because `keyserver-url` is set, `PROCESSOR_TOKEN` is also served by the keyserver, not Tinfoil's secret store.
- The keyserver runs Tinfoil's reference server on a small VM outside Vercel and Tinfoil (~$3.65/month). It cannot
  be a Vercel route: Vercel does not pass TLS client certificates to functions, and Vercel already holds the
  ciphertext. Details, options considered and setup: `docs/KEYSERVER.md`.
- If the keyserver is down, the processor cannot start; running enclaves are unaffected. If the volume key is
  lost, the processor key must be reset and devices re-paired.

## Phase plan

1. Capture → transcripts with speaker labels → searchable notes (this build)
2. Goals engine: freeform goals mapped to evidence-based coding systems (PCIT DPICS, Gottman bids, emotion
   coaching), scored by an open model on Tinfoil (gpt-oss-120b), dashboard trends
3. Coach chat (Claude) seeing stats + owner-approved excerpts only; outcome correlation
4. Auxiliary: calendar events, reminders, synthesis

## Cost estimate (3 h of speech per day)

Tinfoil CPU container ~2 h/day of compute at 8 cores/16 GB ($0.64/h) ≈ $20–30/month (assumes stopped containers
are not billed — confirm with Tinfoil). Vercel/Neon on existing plans. GitHub Actions free tier.
