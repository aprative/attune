"""Generate cross-language encryption test vectors for docs/CONTRACTS.md (envelope v1).

Run: python -I contracts/make_vectors.py  -> writes contracts/test-vectors.json
"""
import base64
import hashlib
import json
import os
import sys

import nacl.bindings as b
import nacl.public
import nacl.pwhash.argon2id as argon2id


def b64(x: bytes) -> str:
    return base64.b64encode(x).decode()


def fingerprint(pk: bytes) -> str:
    return hashlib.sha256(pk).digest()[:16].hex()


def envelope(plaintext: bytes, aad: str, recipients: dict) -> tuple[dict, bytes]:
    file_key = os.urandom(32)
    nonce = os.urandom(24)
    ct = b.crypto_aead_xchacha20poly1305_ietf_encrypt(plaintext, aad.encode(), nonce, file_key)
    keys = {role: b64(b.crypto_box_seal(file_key, pk)) for role, pk in recipients.items()}
    return {"v": 1, "alg": "xc20p1305+sealedbox", "nonce": b64(nonce), "keys": keys}, ct


def main() -> None:
    processor = nacl.public.PrivateKey.generate()
    user = nacl.public.PrivateKey.generate()
    rec = {"processor": bytes(processor.public_key), "user": bytes(user.public_key)}

    clip_id = "3f6c1f0e-8a52-4c1e-9a4b-2f7d7a1c0b11"
    clip_plain = bytes(range(256)) * 4
    clip_env, clip_ct = envelope(clip_plain, clip_id, rec)

    conv_id = "9d2a6b7e-1c3f-4e5a-8b9c-0d1e2f3a4b5c"
    transcript = {"v": 1, "conversationId": conv_id, "segments": [{"speakerKey": "me", "startMs": 0, "endMs": 900, "text": "Hi buddy, how was school?"}]}
    t_plain = json.dumps(transcript, separators=(",", ":")).encode()
    t_env, t_ct = envelope(t_plain, conv_id, rec)
    t_env["ct"] = b64(t_ct)

    passphrase = "correct horse battery staple"
    salt = os.urandom(16)
    ops, mem = 3, 67108864
    k = argon2id.kdf(32, passphrase.encode(), salt, opslimit=ops, memlimit=mem)
    nonce = os.urandom(24)
    sealed_sk = b.crypto_aead_xchacha20poly1305_ietf_encrypt(bytes(user), b"attune-user-key", nonce, k)

    out = {
        "note": "Test-only keys. Never use outside tests.",
        "processor": {"publicKey": b64(rec["processor"]), "secretKey": b64(bytes(processor)), "fingerprint": fingerprint(rec["processor"])},
        "user": {"publicKey": b64(rec["user"]), "secretKey": b64(bytes(user))},
        "clip": {"aad": clip_id, "envelope": clip_env, "ciphertext": b64(clip_ct), "plaintextSha256": hashlib.sha256(clip_plain).hexdigest()},
        "transcript": {"aad": conv_id, "envelope": t_env, "plaintext": t_plain.decode()},
        "userKeyStorage": {
            "passphrase": passphrase,
            "record": {"v": 1, "publicKey": b64(rec["user"]), "kdf": "argon2id13", "opslimit": ops, "memlimit": mem,
                        "salt": b64(salt), "nonce": b64(nonce), "sealedSecretKey": b64(sealed_sk)},
        },
    }
    path = os.path.join(os.path.dirname(os.path.abspath(__file__)), "test-vectors.json")
    with open(path, "w", encoding="utf-8") as f:
        json.dump(out, f, indent=2)
    print("wrote", path, file=sys.stderr)


if __name__ == "__main__":
    main()
