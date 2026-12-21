"""Fetch the processor public key from the enclave over an attestation-verified connection.

Tinfoil's SDK verifies the enclave's attestation against the Sigstore-signed GitHub release of the config repo
before it sends any request, and pins the TLS connection to that enclave. Compare the printed fingerprint with
the one shown in the dashboard and on the phone; if they differ, do not pair the phone.

The container must be running (deploy it, or run this while the scheduled workflow is processing).

Usage:
  pip install tinfoil==0.16.1
  python scripts/verify_key.py <container-host> <owner/config-repo>[@<release-tag>]
  e.g. python scripts/verify_key.py attune-processor.myorg.containers.tinfoil.dev myname/attune@v0.1.0
"""
import base64
import hashlib
import sys

from tinfoil import AttestationError, EnclaveHTTPClient, RepoPin


def main() -> int:
    if len(sys.argv) != 3:
        print(__doc__, file=sys.stderr)
        return 2
    host, repo = sys.argv[1].removeprefix("https://").rstrip("/"), sys.argv[2]
    try:
        with EnclaveHTTPClient(host, RepoPin(repo)) as client:
            response = client.http_client.get(f"https://{host}/public-key")
    except AttestationError as e:
        print(f"ATTESTATION FAILED - do not trust this processor: {e}", file=sys.stderr)
        return 1
    response.raise_for_status()
    body = response.json()
    # Recompute the fingerprint from the key rather than trusting the server's field.
    fingerprint = hashlib.sha256(base64.b64decode(body["publicKey"])).digest()[:16].hex()
    if fingerprint != body["fingerprint"]:
        print("fingerprint field does not match the key; do not trust this processor", file=sys.stderr)
        return 1
    print("attestation verified for", repo)
    print("public key: ", body["publicKey"])
    print("fingerprint:", fingerprint)
    return 0


if __name__ == "__main__":
    sys.exit(main())
