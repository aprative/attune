# Attune — processor keyserver

The processor's encrypted volume (`data`, holding the processor private key) is unlocked at every enclave boot
with `ATTUNE_DATA_VOLUME_KEY`. That key must be released only to an enclave running our exact release, by a
server we control, so Tinfoil never holds it. This file records why that server cannot be a Vercel route and
what to run instead.

## Decision

Run Tinfoil's reference keyserver (`ghcr.io/tinfoilsh/keyserver:v0.0.5`, github.com/tinfoilsh/keyserver) on a
Google Cloud free-tier `e2-micro` VM with its own Let's Encrypt certificate. Cost: about **$3.65/month**
(the VM, 30 GB disk and 1 GB egress are free tier; the public IPv4 address is $0.005/hour × 730 hours).

## Why not a Vercel route

The protocol is fixed by Tinfoil's boot program (`tinfoil/cmd/boot/keyserver.go` in tinfoilsh/cvmimage, same
code in our pinned `cvm-version` 0.14.7 and the current 0.14.21); we cannot change what the enclave sends.

1. **It needs the enclave's TLS client certificate.** The enclave connects with mutual TLS, presenting its own
   certificate. The keyserver checks that this certificate's public key equals the TLS key fingerprint inside the
   attestation document, and that the certificate is CA-issued for our instance's domain. Vercel terminates TLS
   at its edge, does not request client certificates, and passes no certificate to route handlers. Vercel staff,
   Nov 2025: "This isn't *currently* supported" (community.vercel.com/t/receber-webhook-e-necessita-de-mtls/26734);
   no changelog entry since adds it.
2. **Without those two checks the key leaks.** `aprative/attune` is public, so anyone can deploy the same
   release and get a valid attestation; the domain check is what stops their copy. Worse, any running enclave
   serves `/.well-known/tinfoil-attestation?nonce=…` publicly, so an attacker could request a nonce from our
   route, fetch our own enclave's document for that nonce, post it, and receive the key in the HTTP response.
   The boot program expects a plain JSON map back, so the response cannot be encrypted to an attested key instead.
3. **Separation.** Vercel already stores the clip ciphertext. Putting the volume key there too means Vercel plus
   Tinfoil (which holds the disk) would together have everything needed to read conversations.

Tinfoil also publishes a TypeScript verifier (`@tinfoilsh/verifier`, WebCrypto, runs on Node), so attestation
checking itself was not the blocker; the TLS client certificate is.

## Options considered

| Option | Monthly cost | Works with the protocol | Why not chosen |
|---|---|---|---|
| **GCP `e2-micro` free tier + reference keyserver** | ~$3.65 (IPv4 only) | Yes | Chosen |
| Fly.io machine (shared-cpu-1x) + dedicated IPv4, own TLS | ~$4 (estimate: ~$2 VM + $2 IPv4) | Yes | Similar cost; certificate renewal on Fly's raw-TCP setup is more manual |
| Oracle Cloud Always Free VM | $0 | Yes | Oracle reclaims Always Free VMs that stay idle (low CPU) for 7 days; a keyserver is idle almost always, so boots would start failing without warning |
| Tinfoil CPU container as keyserver | ~$51 (1 core + 1 GB × 730 h at $0.06 + $0.01/h) | Yes | Circular: its own copy of the key would sit in Tinfoil's managed secret store (Tinfoil can read it) or need yet another keyserver |
| Phala Cloud `tdx.small` confidential VM | ~$44 ($0.06/h) | Yes | Key stays inside a TEE, but costs ~12× more and adds Phala to the trust chain |
| Cloudflare Worker with Cloudflare mTLS | ~$0–5 | Unproven | Cloudflare terminates TLS (sees the key), must accept Let's Encrypt client certificates, and needs a custom port of the keyserver checks |
| Vercel route | $0 | No | See above |

Tradeoffs of the choice:

- Google (the VM host) could read the key file. That is a different company from Tinfoil (disk) and Vercel
  (ciphertext); reading conversations would need all three.
- If the VM is down, the processor cannot boot (runs every 3 hours, and on Sync now). Running enclaves are not
  affected. GCP e2-micro has no uptime SLA.
- One more machine to patch: OS updates and the keyserver image version.

## Protocol (what the server must do)

Sources: docs.tinfoil.sh/containers/private-secrets, /containers/volume-auto-unlock, /containers/encrypted-volumes;
github.com/tinfoilsh/keyserver (`challenge.go`, `fetch.go`, `main.go`); github.com/tinfoilsh/cvmimage
(`tinfoil/cmd/boot/keyserver.go`); github.com/tinfoilsh/tinfoil-go (`verify/verifier.go`).

- **Caller:** the CVM boot program inside the enclave, before any container starts. Not the processor app.
- **`POST <keyserver-url>/challenge`**, no body → `200 {"nonce": "<64 lowercase hex chars>"}` (32 bytes). The client
  rejects unknown fields. Nonces are single use and expire after 2 minutes.
- **`POST <keyserver-url>/fetch`** over mutual TLS, body
  `{"repo": "aprative/attune", "secret_refs": ["PROCESSOR_TOKEN", "ATTUNE_DATA_VOLUME_KEY"], "nonce": "<hex>", "document": <v3 attestation JSON>}`
  (up to ~8 MB) → `200 {"PROCESSOR_TOKEN": "…", "ATTUNE_DATA_VOLUME_KEY": "…"}`. Every requested name must be
  present and non-empty or the boot fails. Any non-200 fails the boot.
- **Checks before releasing**, all required: nonce issued here, unexpired, unused; document verifies offline with
  the Tinfoil SDK (AMD SEV-SNP / Intel TDX quote chains to vendor roots, debug rejected, Sigstore provenance proves
  it is a GitHub release of the repo, measured registers match that release); the authenticated release tag
  equals a pinned tag; the client certificate's SPKI SHA-256 equals the attested TLS key fingerprint; the client
  certificate chain is publicly trusted for the pinned instance domain.
- **Measurements:** nothing to pin by hand. The expected measurement comes from the Sigstore attestation that our
  "Tinfoil Release" workflow publishes for each tag, and is embedded in the document; the verifier checks the
  hardware registers against it. The policy pins repo + tag + domain. (The SDK can additionally pin registers.)
- **Server requirements:** HTTPS with a publicly trusted certificate (self-signed rejected), `/challenge` and
  `/fetch` served directly at `keyserver-url` (redirects refused), any port 1–65535, must request (not require)
  client certificates at the TLS handshake. It does not need to be attested itself. Nonces live in memory, so
  run a single instance.
- **Volume key format:** standard base64 that decodes to at least 16 bytes.
- `keyserver-url` is measured into the release, so changing the keyserver address means publishing a new tag.
  A config that sets `keyserver-url` must be released through GitHub, not the config registry.

## Setup (owner)

Nothing below has been created. Values marked `<…>` are yours to fill in.

1. **Hostname.** Pick a hostname on a domain you control, e.g. `keys.<your-domain>`. After step 2, add a DNS
   `A` record pointing it at the VM's static IPv4 address.
2. **VM.** GCP → Compute Engine → create `e2-micro` in `us-west1`, `us-central1` or `us-east1`, 30 GB standard
   disk, Debian, static external IPv4. Firewall: allow TCP 80 (certificate renewal) and 443 from anywhere.
   Install Docker and certbot.
3. **Certificate.** The keyserver image runs as uid `65532` and cannot read certbot's root-only files, so copy
   them on every issue and renewal:

   ```bash
   sudo mkdir -p /etc/attune-keyserver/tls
   sudo certbot certonly --standalone -d keys.<your-domain> --deploy-hook \
     'cp -L /etc/letsencrypt/live/keys.<your-domain>/{fullchain,privkey}.pem /etc/attune-keyserver/tls/ && chown 65532:65532 /etc/attune-keyserver/tls/* && chmod 600 /etc/attune-keyserver/tls/* && (docker restart keyserver || true)'
   ```

4. **Secrets file** (`/etc/attune-keyserver/secrets.json`; `chown 65532:65532`, `chmod 600`):

   ```json
   {
     "attune/volume": { "value": "<output of: openssl rand -base64 32>" },
     "attune/processor-token": { "value": "<same PROCESSOR_TOKEN as the Vercel env var>" }
   }
   ```

   Save the volume key in your password manager as well. **If it is lost, the volume cannot be opened by anyone**
   and the processor key must be reset (Settings → reset processor key, then re-pair devices). Never change it
   for an existing volume.
5. **Policy** (`/etc/attune-keyserver/policy.yaml`). One entry per approved release; keep the previous entry
   until you are sure you will not roll back.

   ```yaml
   workloads:
     attune-v0-1-0:
       repo: aprative/attune
       tag: v0.1.0
       domain: attune-processor.<tinfoil-org>.containers.tinfoil.dev   # exact instance domain from the Tinfoil dashboard
       secrets:
         ATTUNE_DATA_VOLUME_KEY: { path: attune/volume, field: value }
         PROCESSOR_TOKEN: { path: attune/processor-token, field: value }
   ```

6. **Run.**

   ```bash
   docker run -d --name keyserver --restart unless-stopped -p 443:8443 \
     -v /etc/attune-keyserver:/cfg:ro \
     -e BACKEND=file -e FILE_SECRETS_PATH=/cfg/secrets.json \
     ghcr.io/tinfoilsh/keyserver:v0.0.5 -policy /cfg/policy.yaml \
     -tls-cert /cfg/tls/fullchain.pem -tls-key /cfg/tls/privkey.pem
   ```

   Check: `curl -X POST https://keys.<your-domain>/challenge` returns `{"nonce":"…"}`.
7. **Config.** Set `keyserver-url: https://keys.<your-domain>` in `processor/tinfoil-config.yml`, commit, and
   publish the release tag named in the policy. Create the instance with `--secret=""` (no Tinfoil-managed
   secrets). The keyserver log shows one `release workload=… release=aprative/attune@v0.1.0` line per boot, and a
   `deny … <reason>` line for every refusal; it never logs secret values.
8. **Each new release:** add a policy entry with the new tag, `docker restart keyserver`, then deploy.

## Rate limiting

The reference keyserver bounds outstanding nonces (65,536, 2-minute expiry) and request size (8 MB) but has no
per-IP rate limit. `/challenge` is unauthenticated by design (a nonce grants nothing), and every `/fetch` burns
its nonce before the expensive verification. If abuse shows up in the logs, add a GCP firewall rule or run
`fail2ban` on the deny lines; a reverse proxy in front is not allowed because it would terminate TLS.
