import hashlib
import json
from pathlib import Path

import nacl.public
import pytest

from attune_processor import crypto, keys

VECTORS = json.loads((Path(__file__).resolve().parents[2] / "contracts" / "test-vectors.json").read_text())


def _pair(role: str) -> tuple[bytes, bytes]:
    v = VECTORS[role]
    return crypto.b64d(v["publicKey"]), crypto.b64d(v["secretKey"])


@pytest.mark.parametrize("role", ["processor", "user"])
def test_vector_clip_decrypts(role):
    pk, sk = _pair(role)
    clip = VECTORS["clip"]
    plain = crypto.decrypt(clip["envelope"], crypto.b64d(clip["ciphertext"]), clip["aad"], role, pk, sk)
    assert hashlib.sha256(plain).hexdigest() == clip["plaintextSha256"]


@pytest.mark.parametrize("role", ["processor", "user"])
def test_vector_transcript_decrypts(role):
    pk, sk = _pair(role)
    t = VECTORS["transcript"]
    assert crypto.decrypt_json(t["envelope"], t["aad"], role, pk, sk) == json.loads(t["plaintext"])


def test_vector_fingerprint():
    pk, _ = _pair("processor")
    assert crypto.fingerprint(pk) == VECTORS["processor"]["fingerprint"]


def test_wrong_aad_fails():
    pk, sk = _pair("processor")
    clip = VECTORS["clip"]
    with pytest.raises(Exception):
        crypto.decrypt(clip["envelope"], crypto.b64d(clip["ciphertext"]), "other-id", "processor", pk, sk)


def test_round_trip_own_envelope():
    proc, user = nacl.public.PrivateKey.generate(), nacl.public.PrivateKey.generate()
    recipients = {"processor": bytes(proc.public_key), "user": bytes(user.public_key)}
    env = crypto.encrypt_json({"v": 1, "hello": "wörld"}, "conv-1", recipients)
    assert env["v"] == 1 and env["alg"] == "xc20p1305+sealedbox" and set(env["keys"]) == {"processor", "user"}
    assert len(crypto.b64d(env["nonce"])) == 24
    for role, sk in (("processor", proc), ("user", user)):
        assert crypto.decrypt_json(env, "conv-1", role, bytes(sk.public_key), bytes(sk)) == {"v": 1, "hello": "wörld"}


def test_key_persists(tmp_path):
    path = tmp_path / "keys" / "processor.key"
    first = keys.load_or_create(path)
    second = keys.load_or_create(path)
    assert first == second and len(path.read_bytes()) == 32
    assert len(first.fingerprint) == 32
