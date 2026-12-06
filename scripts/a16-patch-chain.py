#!/usr/bin/env python3
"""Run the Android 17-on-Android 16 patches with mandatory per-patcher validation.

A16_CHAIN is a sequence of "required:path" or "optional:path". Required patchers must
change at least one dex; optional patchers may be a no-op on a source build that lacks
the target API. All patchers execute against the same decoded jar and any nonzero exit
stops the build before the jar is rebuilt.
"""
import os
import subprocess
import sys


def main(root):
    chain = os.environ.get("A16_CHAIN", "").split()
    if not chain:
        sys.exit("a16-patch-chain: A16_CHAIN is empty")
    dirs = set()
    for item in chain:
        mode, sep, path = item.partition(":")
        if not sep or mode not in ("required", "optional") or not path:
            sys.exit("a16-patch-chain: expected required:path or optional:path")
        name = os.path.basename(path)
        result = subprocess.run(["python3", "-I", path, root], capture_output=True, text=True)
        for line in result.stderr.splitlines():
            print(f"  {name}: {line}", file=sys.stderr)
        if result.returncode:
            sys.exit(f"a16-patch-chain: {name} FAILED (exit {result.returncode}); no output jar rebuilt")
        changed = sorted(set(result.stdout.split()))
        if mode == "required" and not changed:
            sys.exit(f"a16-patch-chain: required patch {name} matched no target; refusing unpatched jar")
        if changed:
            print(f"a16-patch-chain: {name}: changed {' '.join(changed)}", file=sys.stderr)
        else:
            print(f"a16-patch-chain: {name}: optional target absent", file=sys.stderr)
        dirs.update(changed)
    print("\n".join(sorted(dirs)))


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    main(sys.argv[1])
