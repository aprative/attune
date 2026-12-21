"""Download the pinned models into MODELS_DIR (default: processor/models).

Used at Docker build time so the attested image contains every model and nothing downloads at runtime,
and locally before the end-to-end test. Every file is pinned by sha256 (Whisper also by commit), so the image
build is reproducible. Standard library only.

Run: python scripts/download_models.py [models_dir]
"""
import hashlib
import os
import sys
import tarfile
import urllib.request
from pathlib import Path

WHISPER_DIR = "whisper-large-v3-turbo"
WHISPER_BASE = ("https://huggingface.co/mobiuslabsgmbh/faster-whisper-large-v3-turbo/resolve/"
                "0a363e9161cbc7ed1431c9597a8ceaf0c4f78fcf")
WHISPER_FILES = {
    "config.json": "b0253ea6c0d3bea6b1e19e91a02acfd3b53f4467362efcb5a3e6b16c9b3a9b7e",
    "model.bin": "e76620f83d5f5b69efd3d87e3dc180c1bd21df9fbebacfd4335e5e1efcc018da",
    "preprocessor_config.json": "7ccc62c6f2765af1f3b46c00c9b5894426835a05021c8b9c01eecb6dfb542711",
    "tokenizer.json": "297b13372ac43916285644fb9687add3cc62ee2a1adb60da3dc25cc94c1871fd",
    "vocabulary.json": "c69260f2ab26d659b7c398f9a2b2b48ed0df16c3b47d7326782fd9cba71690c1",
}

SHERPA = "https://github.com/k2-fsa/sherpa-onnx/releases/download"
SEGMENTATION_URL = f"{SHERPA}/speaker-segmentation-models/sherpa-onnx-pyannote-segmentation-3-0.tar.bz2"
SEGMENTATION_SHA256 = "24615ee884c897d9d2ba09bb4d30da6bb1b15e685065962db5b02e76e4996488"
SEGMENTATION_FILE = "segmentation-3.0.onnx"
# "recongition" is the actual (misspelled) release tag upstream.
EMBEDDING_URL = f"{SHERPA}/speaker-recongition-models/3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx"
EMBEDDING_SHA256 = "98daf9bcf1c8abf3db374fec4c27a5eda7c58705bb3f180d057b085a72a88bb5"
EMBEDDING_FILE = "speaker-embedding.onnx"


def _download(url: str, sha256: str, dest: Path) -> None:
    """Streams to a temp file, verifies the hash, then moves it into place."""
    tmp = dest.with_name(dest.name + ".part")
    digest = hashlib.sha256()
    with urllib.request.urlopen(url, timeout=300) as r, open(tmp, "wb") as f:
        while chunk := r.read(1 << 20):
            digest.update(chunk)
            f.write(chunk)
    if digest.hexdigest() != sha256:
        tmp.unlink()
        raise SystemExit(f"sha256 mismatch for {url}: got {digest.hexdigest()}, expected {sha256}")
    os.replace(tmp, dest)
    print("downloaded", dest, file=sys.stderr)


def download(models_dir: Path) -> None:
    models_dir.mkdir(parents=True, exist_ok=True)

    seg = models_dir / SEGMENTATION_FILE
    if not seg.exists():
        archive = models_dir / "segmentation.tar.bz2"
        _download(SEGMENTATION_URL, SEGMENTATION_SHA256, archive)
        with tarfile.open(archive, mode="r:bz2") as tar:
            member = next(m for m in tar.getmembers() if m.name.endswith("/model.onnx"))
            seg.write_bytes(tar.extractfile(member).read())
        archive.unlink()

    emb = models_dir / EMBEDDING_FILE
    if not emb.exists():
        _download(EMBEDDING_URL, EMBEDDING_SHA256, emb)

    whisper = models_dir / WHISPER_DIR
    whisper.mkdir(exist_ok=True)
    for name, sha256 in WHISPER_FILES.items():
        if not (whisper / name).exists():
            _download(f"{WHISPER_BASE}/{name}", sha256, whisper / name)


if __name__ == "__main__":
    default = os.environ.get("MODELS_DIR") or str(Path(__file__).resolve().parent.parent / "models")
    download(Path(sys.argv[1] if len(sys.argv) > 1 else default))
