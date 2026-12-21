"""Client for the web app's processor API (docs/CONTRACTS.md)."""
from urllib.parse import urlsplit

import httpx


class WebApi:
    def __init__(self, base: str, token: str, transport: httpx.BaseTransport | None = None):
        self.base = base.rstrip("/")
        self._auth = {"Authorization": f"Bearer {token}"}
        self.http = httpx.Client(timeout=httpx.Timeout(60.0, connect=15.0), transport=transport, follow_redirects=True)

    def post_key(self, public_key_b64: str, fingerprint: str) -> httpx.Response:
        return self.http.post(f"{self.base}/api/processor/key", headers=self._auth,
                              json={"publicKey": public_key_b64, "fingerprint": fingerprint})

    def pending(self) -> dict:
        r = self.http.get(f"{self.base}/api/processor/pending", headers=self._auth)
        r.raise_for_status()
        return r.json()

    def post_results(self, results: dict) -> None:
        r = self.http.post(f"{self.base}/api/processor/results", headers=self._auth, json=results, timeout=120.0)
        r.raise_for_status()

    def blob(self, url: str) -> bytes:
        # The processor token goes only to the web app itself, never to a separate blob host.
        same_host = urlsplit(url).netloc == urlsplit(self.base).netloc
        r = self.http.get(url, headers=self._auth if same_host else None)
        r.raise_for_status()
        return r.content
