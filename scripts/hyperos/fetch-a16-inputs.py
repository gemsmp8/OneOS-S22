#!/usr/bin/env python3
"""Fetch hash-pinned HyperOS inputs and the official HyperOS 4 Global image."""
import gzip
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import urllib.error
import urllib.request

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
        found = re.search(rf"\b{key}\s*=\s*(?:"([^"]+)"|([0-9_]+)L?)", fields)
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


def fetch(url, destination):
    destination.parent.mkdir(parents=True, exist_ok=True)
    request = urllib.request.Request(url, headers={"User-Agent": "OneOS-HyperOS-S22-builder"})
    try:
        with urllib.request.urlopen(request, timeout=90) as response, destination.open("wb") as target:
            shutil.copyfileobj(response, target, 1024 * 1024)
    except Exception as error:
        destination.unlink(missing_ok=True)
        raise RuntimeError(f"download failed from {url}: {error}") from error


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
            fetch(url, destination)
            actual, _ = digest(destination)
            if actual != sha:
                raise RuntimeError(f"SHA-256 mismatch: expected {sha}, got {actual}")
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
    gz = OUT / gz_name
    raw = OUT / "hyperos4_global_sdk37.raw"
    if not gz.is_file() or digest(gz) != (gz_sha, gz_bytes):
        gz.unlink(missing_ok=True)
        fetch(IMAGE_SOURCE.format(name=gz_name), gz)
    actual_sha, actual_bytes = digest(gz)
    if (actual_sha, actual_bytes) != (gz_sha, gz_bytes):
        raise RuntimeError(f"official image gzip integrity mismatch: expected {gz_bytes} {gz_sha}, got {actual_bytes} {actual_sha}")
    with gzip.open(gz, "rb") as stream, raw.open("wb") as target:
        shutil.copyfileobj(stream, target, 4 * 1024 * 1024)
    actual_sha, actual_bytes = digest(raw)
    if (actual_sha, actual_bytes) != (raw_sha, raw_bytes):
        raw.unlink(missing_ok=True)
        raise RuntimeError(f"official image raw integrity mismatch: expected {raw_bytes} {raw_sha}, got {actual_bytes} {actual_sha}")
    gz.unlink()
    return raw


def main():
    src = prepare_base()
    image = download_image()
    print(f"source={src}")
    print(f"image={image}")


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print(f"HyperOS input preparation failed: {error}", file=sys.stderr)
        sys.exit(1)
