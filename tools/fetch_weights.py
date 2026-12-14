#!/usr/bin/env python3
"""Fetch kleb's default model weights into the APK assets staging dir (issue 16).

Decision record: issue 12 (README "Default-weights licensing"). The build fetches
the pinned artifact, verifies its SHA-256, and fails loudly on any mismatch — no
silent degradation. Primary source is Hugging Face at the pinned revision; the
fallback is the kleb GitHub release `weights-qwen3-0.6b-v1` (same file + the
attribution package). The attribution package (NOTICE + Apache-2.0 text) ships
alongside the weights in every distribution.

Stages into app/weights/models/ (gitignored):
    Qwen3-0.6B-Q4_K_M.gguf   the weights
    NOTICE                   attribution (copied from the repo root)
    LICENSE                  Apache-2.0 text (copied from tools/licenses/Apache-2.0.txt)

Self-skips the fetch when the staged file is present and its hash matches, so
repeated builds (and CI cache restores) cost only one hash pass; the
attribution package is re-staged on that path too, so a staging dir can never
ship the weights without the texts.
"""

import hashlib
import shutil
import sys
import tempfile
import urllib.request
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
STAGING_DIR = REPO_ROOT / "app" / "weights" / "models"

# Pinned artifact facts — issue 12 decision record (README, "Default-weights licensing").
FILE_NAME = "Qwen3-0.6B-Q4_K_M.gguf"
FILE_SIZE = 396_705_472
SHA256 = "ac2d97712095a558e31573f62f466a3f9d93990898b0ec79d7c974c1780d524a"

# Primary: Hugging Face at the pinned revision.
HF_URL = (
    "https://huggingface.co/unsloth/Qwen3-0.6B-GGUF/resolve/"
    "50968a4468ef4233ed78cd7c3de230dd1d61a56b/" + FILE_NAME
)
# Fallback: the kleb GitHub release mirror of the same file.
RELEASE_URL = (
    "https://github.com/aebrer/kleb/releases/download/weights-qwen3-0.6b-v1/"
    + FILE_NAME
)


def sha256_of(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def verify(path: Path) -> bool:
    size = path.stat().st_size
    if size != FILE_SIZE:
        print(f"  size mismatch: {size} != {FILE_SIZE}", file=sys.stderr)
        return False
    digest = sha256_of(path)
    if digest != SHA256:
        print(f"  SHA-256 mismatch: {digest} != {SHA256}", file=sys.stderr)
        return False
    return True


def download(url: str, dest: Path) -> None:
    print(f"downloading {url}")
    req = urllib.request.Request(url, headers={"User-Agent": "kleb-build"})
    with urllib.request.urlopen(req, timeout=60) as resp, dest.open("wb") as out:
        shutil.copyfileobj(resp, out, 1 << 20)


def stage_attribution() -> None:
    """The attribution package ships with the weights in every distribution
    (issue 12) — including the skip path below, so a staging dir that already
    holds a verified gguf can never ship without the texts. The Apache-2.0
    text lives under tools/licenses/ because the re-base ended the root
    LICENSE-Apache-2.0 (root LICENSE is now the WMKeyboard base's MIT) and
    tools/*.txt is guarded against probe data; this file attributes the
    weights, not kleb's own code license."""
    STAGING_DIR.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(REPO_ROOT / "NOTICE", STAGING_DIR / "NOTICE")
    shutil.copyfile(REPO_ROOT / "tools" / "licenses" / "Apache-2.0.txt", STAGING_DIR / "LICENSE")


def main() -> int:
    staged = STAGING_DIR / FILE_NAME
    if staged.is_file():
        if verify(staged):
            stage_attribution()
            print(f"weights already staged and verified: {staged}")
            return 0
        print(f"staged file failed verification; re-fetching", file=sys.stderr)
        staged.unlink()

    STAGING_DIR.mkdir(parents=True, exist_ok=True)
    last_error = None
    with tempfile.TemporaryDirectory() as tmp:
        tmp_file = Path(tmp) / FILE_NAME
        for url in (HF_URL, RELEASE_URL):
            try:
                download(url, tmp_file)
            except Exception as e:  # network/HTTP failure: try the fallback
                print(f"  download failed: {e}", file=sys.stderr)
                last_error = e
                continue
            if verify(tmp_file):
                shutil.move(str(tmp_file), str(staged))
                print(f"weights fetched and verified from {url}")
                break
            # Hash mismatch: fail loudly on this source, try the fallback once.
            last_error = RuntimeError(f"verification failed for {url}")
            tmp_file.unlink(missing_ok=True)
        else:
            print(
                f"FATAL: could not fetch verified {FILE_NAME} from any source "
                f"(last error: {last_error})",
                file=sys.stderr,
            )
            return 1

    stage_attribution()
    return 0


if __name__ == "__main__":
    sys.exit(main())