#!/usr/bin/env python3
"""Fetch hash-pinned HyperOS inputs and the official HyperOS 4 Global image."""
import gzip
import http.client
import hashlib
import json
from pathlib import Path
import re
import sys
import urllib.error
import urllib.request
import time

CONNECT_TIMEOUT = 20
READ_TIMEOUT = 45
MAX_ATTEMPTS = 4
PROGRESS_INTERVAL = 10
CHUNK_SIZE = 1024 * 1024
MAX_ATTEMPT_SECONDS = 3 * 60 * 60

ROOT = Path(__file__).resolve().parents[2]
PACKAGES = ROOT / "app-android/packages"
OUT = ROOT / "out"
IMAGE_SOURCE = "https://sourceforge.net/projects/oneos-mirror/files/images/{name}/download"


def digest(path):
    h = hashlib.sha256()
    size = 0
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            size += len(chunk)
            h.update(chunk)
    return h.hexdigest(), size


def image_pins():
    source = (ROOT / "app-android/core/model/src/main/kotlin/com/fahadali/oneos/core/model/Images.kt").read_text()
    match = re.search(r"val HYPEROS_HONGKONG = ImageRef\((.*?)\n    \)", source, re.S)
    if not match:
        raise RuntimeError("Images.kt has no HYPEROS_HONGKONG ImageRef")
    fields = match.group(1)
    def value(key):
        found = re.search(rf'\b{key}\s*=\s*(?:"([^"]+)"|([0-9_]+)L?)', fields)
        if not found:
            raise RuntimeError(f"HyperOS image pin is missing {key}")
        return found.group(1) or found.group(2).replace("_", "")
    sdk = int(value("sdk"))
    gz_name = value("gzName")
    gz_bytes, gz_sha = int(value("gzBytes")), value("gzSha256")
    raw_bytes, raw_sha = int(value("rawBytes")), value("rawSha256")
    if sdk != 37:
        raise RuntimeError(f"Expected HyperOS Android SDK 37, source says {sdk}")
    return gz_name, gz_bytes, gz_sha, raw_bytes, raw_sha


def source_urls():
    result = {}
    for line in (PACKAGES / "remote.txt").read_text().splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        sha, sources = line.split(None, 1)
        result[sha] = sources.split(",")
    return result


def _set_read_timeout(response):
    sock = getattr(getattr(getattr(response, "fp", None), "raw", None), "_sock", None)
    if sock is not None:
        sock.settimeout(READ_TIMEOUT)


def _download(url, destination, asset, expected_sha=None, expected_size=None):
    """Use a sidecar partial; only retain/resume bytes from pinned content."""
    part = destination.with_name(destination.name + ".part")
    meta = part.with_name(part.name + ".meta")
    destination.parent.mkdir(parents=True, exist_ok=True)
    for attempt in range(1, MAX_ATTEMPTS + 1):
        offset = part.stat().st_size if part.exists() else 0
        headers = {"User-Agent": "OneOS-HyperOS-S22-builder"}
        if offset:
            headers["Range"] = f"bytes={offset}-"
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=CONNECT_TIMEOUT) as response:
                _set_read_timeout(response)
                status = getattr(response, "status", response.getcode())
                etag = response.headers.get("ETag")
                last_modified = response.headers.get("Last-Modified")
                length = response.headers.get("Content-Length")
                response_size = int(length) if length and length.isdigit() else None
                if offset:
                    content_range = response.headers.get("Content-Range", "")
                    old_identity = json.loads(meta.read_text()) if meta.exists() else {}
                    current_identity = {"etag": etag, "last_modified": last_modified}
                    identity_matches = bool(
                        (old_identity.get("etag") and old_identity.get("etag") == etag)
                        or (old_identity.get("last_modified") and old_identity.get("last_modified") == last_modified)
                    )
                    if status != 206 or not content_range.startswith(f"bytes {offset}-") or not identity_matches:
                        part.unlink(missing_ok=True)
                        meta.unlink(missing_ok=True)
                        if attempt < MAX_ATTEMPTS:
                            print(f"{asset}: range/content identity not confirmed; restarting from byte 0", file=sys.stderr, flush=True)
                            continue
                        raise RuntimeError(f"{asset}: server could not safely resume partial download")
                elif status != 200:
                    raise RuntimeError(f"{asset}: unexpected HTTP status {status}")
                if etag or last_modified:
                    meta.write_text(json.dumps({"etag": etag, "last_modified": last_modified}))
                transferred = offset
                since = 0
                started = time.monotonic()
                last = started
                with part.open("ab" if offset else "wb") as target:
                    while True:
                        if time.monotonic() - started > MAX_ATTEMPT_SECONDS:
                            raise TimeoutError(f"transfer exceeded {MAX_ATTEMPT_SECONDS // 3600} hour attempt limit")
                        block = response.read(CHUNK_SIZE)
                        if not block:
                            break
                        target.write(block)
                        transferred += len(block)
                        since += len(block)
                        now = time.monotonic()
                        if now - last >= PROGRESS_INTERVAL:
                            total = expected_size or ((offset + response_size) if response_size is not None else None)
                            total_text = f"/{total:,}" if total else ""
                            speed = since / max(now - last, 0.001) / 1048576
                            print(f"{asset}: {transferred:,}{total_text} bytes received at {speed:.2f} MiB/s", file=sys.stderr, flush=True)
                            since, last = 0, now
                if expected_size is not None and part.stat().st_size != expected_size:
                    raise IOError(f"{asset}: got {part.stat().st_size:,} of {expected_size:,} expected bytes")
            actual_sha, actual_size = digest(part)
            if expected_sha and actual_sha != expected_sha:
                part.unlink(missing_ok=True)
                meta.unlink(missing_ok=True)
                raise RuntimeError(f"{asset}: SHA-256 mismatch; expected {expected_sha}, got {actual_sha}")
            if expected_size is not None and actual_size != expected_size:
                raise RuntimeError(f"{asset}: expected {expected_size} bytes, got {actual_size}")
            part.replace(destination)
            meta.unlink(missing_ok=True)
            print(f"{asset}: verified {actual_size:,} bytes SHA-256 {actual_sha}", file=sys.stderr, flush=True)
            return
        except (urllib.error.URLError, TimeoutError, OSError, http.client.HTTPException) as error:
            if attempt == MAX_ATTEMPTS:
                raise RuntimeError(f"{asset}: failed after {MAX_ATTEMPTS} bounded attempts: {error}") from error
            delay = min(2 ** (attempt - 1), 20)
            print(f"{asset}: attempt {attempt}/{MAX_ATTEMPTS} failed ({error}); retry in {delay}s", file=sys.stderr, flush=True)
            time.sleep(delay)


def fetch(url, destination, sha, asset):
    _download(url, destination, asset, expected_sha=sha)


def get_asset(sha, sources, destination):
    errors = []
    for source in sources:
        if source.startswith("gh:"):
            target = source[3:]
            if ":" in target:
                repo, tag = target.rsplit(":", 1)
            else:
                repo, tag = "fahadalijaved/OneOS-files", target
            url = f"https://github.com/{repo}/releases/download/{tag}/{sha}"
        elif source == "sf":
            url = f"https://downloads.sourceforge.net/project/oneos-mirror/files/{sha}"
        else:
            url = f"https://drive.usercontent.google.com/download?id={source}&export=download&confirm=t"
        try:
            fetch(url, destination, sha, f"package {destination.name} from {source}")
            return
        except Exception as error:
            errors.append(f"{source}: {error}")
    raise RuntimeError(f"unable to fetch pinned package {sha}:\n  " + "\n  ".join(errors))


def prepare_base():
    pinfile = PACKAGES / "hyper-hk.sha256"
    src = OUT / "overlays_hyperos_hk_r7"
    src.mkdir(parents=True, exist_ok=True)
    remotes = source_urls()
    for line in pinfile.read_text().splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        sha, name = line.split(None, 1)
        name = name.lstrip("* ")
        target = src / name
        if target.is_file() and digest(target)[0] == sha:
            continue
        if sha not in remotes:
            raise RuntimeError(f"no remote.txt source for pinned HyperOS package {name} ({sha})")
        print(f"Fetching pinned upstream package: {name}", file=sys.stderr)
        get_asset(sha, remotes[sha], target)
    for line in pinfile.read_text().splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        expected, name = line.split(None, 1)
        name = name.lstrip("* ")
        actual, _ = digest(src / name)
        if actual != expected:
            raise RuntimeError(f"upstream HyperOS package hash mismatch: {name}: expected {expected}, got {actual}")
    return src


def download_image():
    gz_name, gz_bytes, gz_sha, raw_bytes, raw_sha = image_pins()
    OUT.mkdir(exist_ok=True)
    raw = OUT / f"{raw_sha}.hyperos4_global_sdk37.raw"
    if raw.is_file() and digest(raw) == (raw_sha, raw_bytes):
        print(f"Using cached verified official HyperOS image: {raw}", file=sys.stderr, flush=True)
        return raw
    compressed_path = OUT / f"{gz_sha}.{gz_name}"
    if not compressed_path.is_file() or digest(compressed_path) != (gz_sha, gz_bytes):
        compressed_path.unlink(missing_ok=True)
        print(f"Downloading official image {gz_name}: {gz_bytes:,} compressed bytes; SHA-256 pinned", file=sys.stderr, flush=True)
        _download(IMAGE_SOURCE.format(name=gz_name), compressed_path, f"official image {gz_name}", gz_sha, gz_bytes)
    else:
        print(f"Using cached verified compressed HyperOS image: {compressed_path}", file=sys.stderr, flush=True)
    temp_raw = raw.with_name(raw.name + ".tmp")
    raw_hash = hashlib.sha256()
    raw_size = 0
    print(f"Decompressing verified image to raw SDK 37 image ({raw_bytes:,} bytes)", file=sys.stderr, flush=True)
    try:
        with compressed_path.open("rb") as source, gzip.GzipFile(fileobj=source, mode="rb") as image, temp_raw.open("wb") as target:
            while True:
                block = image.read(4 * 1024 * 1024)
                if not block:
                    break
                target.write(block)
                raw_hash.update(block)
                raw_size += len(block)
            if (raw_hash.hexdigest(), raw_size) != (raw_sha, raw_bytes):
                raise RuntimeError(
                    f"official image raw integrity mismatch: expected {raw_bytes} {raw_sha}, "
                    f"got {raw_size} {raw_hash.hexdigest()}"
                )
            temp_raw.replace(raw)
    except Exception as error:
        temp_raw.unlink(missing_ok=True)
        raise RuntimeError(f"official SDK 37 image download or verification failed: {error}") from error
    return raw


def main():
    src = prepare_base()
    print(f"Verified upstream HyperOS package set: {src}", file=sys.stderr)
    image = download_image()
    print(f"Verified official HyperOS SDK 37 image: {image}", file=sys.stderr)
    print(f"source={src}")
    print(f"image={image}")


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print(f"HyperOS input preparation failed: {error}", file=sys.stderr)
        sys.exit(1)
