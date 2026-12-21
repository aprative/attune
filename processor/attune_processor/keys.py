"""Processor X25519 key pair, persisted on Tinfoil's encrypted volume."""
import os
from dataclasses import dataclass
from pathlib import Path

import nacl.public

from .crypto import b64e, fingerprint


@dataclass(frozen=True)
class KeyPair:
    public_key: bytes
    secret_key: bytes

    @property
    def public_b64(self) -> str:
        return b64e(self.public_key)

    @property
    def fingerprint(self) -> str:
        return fingerprint(self.public_key)


def load_or_create(path: Path) -> KeyPair:
    """The file holds the raw 32-byte secret key; the public key is derived from it."""
    if path.exists():
        sk = nacl.public.PrivateKey(path.read_bytes())
    else:
        sk = nacl.public.PrivateKey.generate()
        path.parent.mkdir(parents=True, exist_ok=True)
        tmp = path.with_suffix(".tmp")
        fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "wb") as f:
            f.write(bytes(sk))
        os.replace(tmp, path)
    return KeyPair(public_key=bytes(sk.public_key), secret_key=bytes(sk))
