"""Optional manual unlock of a Tinfoil encrypted persistent volume.

Only used when DATA_VOLUME_KEY is set. With `keyserver-url` in tinfoil-config.yml the platform unlocks the
volume before the app starts and this is a no-op. Protocol (docs.tinfoil.sh/containers/encrypted-volumes):
one SOCK_SEQPACKET packet = format byte 0x02 (Argon2id) + op byte (b"u" unlock, b"i" initialize blank disk)
+ raw key (>= 16 bytes); the reply is b"ok", b"rejected" or b"failed".
"""
import base64
import logging
import os
import socket
from pathlib import Path

log = logging.getLogger(__name__)


def _send(sock_path: Path, op: bytes, key: bytes) -> bytes:
    with socket.socket(socket.AF_UNIX, socket.SOCK_SEQPACKET) as s:  # Linux only
        s.settimeout(120)
        s.connect(str(sock_path))
        s.send(b"\x02" + op + key)
        return s.recv(64).strip()


def unlock_if_configured() -> None:
    key_b64 = os.environ.get("DATA_VOLUME_KEY")
    if not key_b64:
        return
    name = os.environ.get("DATA_VOLUME_NAME", "data")
    sock_path = Path(f"/run/tinfoil/volumes/{name}/control.sock")
    if not sock_path.exists():
        raise RuntimeError(f"DATA_VOLUME_KEY is set but {sock_path} does not exist")
    key = base64.b64decode(key_b64)
    if len(key) < 16:
        raise RuntimeError("DATA_VOLUME_KEY must decode to at least 16 bytes")
    reply = _send(sock_path, b"u", key)
    # Initialization is opt-in so a wrong key can never be mistaken for a blank disk.
    if reply != b"ok" and os.environ.get("DATA_VOLUME_INIT") == "1":
        log.warning("volume unlock replied %r; initializing as a blank disk (DATA_VOLUME_INIT=1)", reply)
        reply = _send(sock_path, b"i", key)
    if reply != b"ok":
        raise RuntimeError(f"volume {name} unlock failed: {reply!r}")
    log.info("volume %s unlocked", name)
