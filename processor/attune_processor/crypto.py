"""Envelope v1 (docs/CONTRACTS.md): XChaCha20-Poly1305 payload, file key sealed to each recipient."""
import base64
import hashlib
import json
import os

import nacl.bindings as sodium

ALG = "xc20p1305+sealedbox"


def b64e(data: bytes) -> str:
    return base64.b64encode(data).decode("ascii")


def b64d(text: str) -> bytes:
    return base64.b64decode(text, validate=True)


def fingerprint(public_key: bytes) -> str:
    return hashlib.sha256(public_key).digest()[:16].hex()


def encrypt(plaintext: bytes, aad: str, recipients: dict[str, bytes]) -> tuple[dict, bytes]:
    """Returns (envelope without ct, ct)."""
    file_key = os.urandom(32)
    nonce = os.urandom(24)
    ct = sodium.crypto_aead_xchacha20poly1305_ietf_encrypt(plaintext, aad.encode("utf-8"), nonce, file_key)
    keys = {role: b64e(sodium.crypto_box_seal(file_key, pk)) for role, pk in recipients.items()}
    return {"v": 1, "alg": ALG, "nonce": b64e(nonce), "keys": keys}, ct


def decrypt(envelope: dict, ct: bytes, aad: str, role: str, public_key: bytes, secret_key: bytes) -> bytes:
    if envelope.get("v") != 1 or envelope.get("alg") != ALG:
        raise ValueError(f"unsupported envelope v={envelope.get('v')} alg={envelope.get('alg')}")
    file_key = sodium.crypto_box_seal_open(b64d(envelope["keys"][role]), public_key, secret_key)
    return sodium.crypto_aead_xchacha20poly1305_ietf_decrypt(ct, aad.encode("utf-8"), b64d(envelope["nonce"]), file_key)


def encrypt_json(obj: dict, aad: str, recipients: dict[str, bytes]) -> dict:
    plaintext = json.dumps(obj, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
    envelope, ct = encrypt(plaintext, aad, recipients)
    envelope["ct"] = b64e(ct)
    return envelope


def decrypt_json(envelope: dict, aad: str, role: str, public_key: bytes, secret_key: bytes) -> dict:
    plaintext = decrypt(envelope, b64d(envelope["ct"]), aad, role, public_key, secret_key)
    return json.loads(plaintext)
