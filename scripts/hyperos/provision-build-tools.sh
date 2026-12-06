#!/usr/bin/env bash
set -euo pipefail

readonly APKTOOL_VERSION=2.12.1
readonly APKTOOL_SHA256=66cf4524a4a45a7f56567d08b2c9b6ec237bcdd78cee69fd4a59c8a0243aeafa
readonly EROFS_TAG=v1.9.4
readonly EROFS_TAG_OBJECT=20ca6747ae03043895a3120c1ea3c863a573213a
readonly EROFS_COMMIT=f36cadb5c563995ab3aa8572a60ed6b721b9557d
TOOLS_DIR=${ONEOS_BUILD_TOOLS_DIR:-${RUNNER_TEMP:-${TMPDIR:-/tmp}}/oneos-hyperos-build-tools}
mkdir -p "$TOOLS_DIR"
TOOLS_DIR=$(cd "$TOOLS_DIR" && pwd)

for tool in curl git java make pkg-config; do
    command -v "$tool" >/dev/null 2>&1 || { echo "required build tool missing: $tool" >&2; exit 2; }
done

APKTOOL="$TOOLS_DIR/apktool_${APKTOOL_VERSION}.jar"
if [[ ! -f "$APKTOOL" ]]; then
    curl --fail --location --retry 3 --retry-all-errors \
        "https://github.com/iBotPeaches/Apktool/releases/download/v${APKTOOL_VERSION}/apktool_${APKTOOL_VERSION}.jar" \
        --output "$APKTOOL.tmp"
    printf '%s  %s\n' "$APKTOOL_SHA256" "$APKTOOL.tmp" | sha256sum --check --status || {
        rm -f "$APKTOOL.tmp"
        echo "official Apktool ${APKTOOL_VERSION} SHA-256 verification failed" >&2
        exit 1
    }
    mv "$APKTOOL.tmp" "$APKTOOL"
fi
printf '%s  %s\n' "$APKTOOL_SHA256" "$APKTOOL" | sha256sum --check --status || {
    echo "official Apktool ${APKTOOL_VERSION} SHA-256 verification failed" >&2
    exit 1
}
apktool_version=$(java -jar "$APKTOOL" --version 2>&1)
grep -Fq "$APKTOOL_VERSION" <<<"$apktool_version" || {
    echo "unexpected Apktool version output: $apktool_version" >&2
    exit 1
}

EROFS_SRC="$TOOLS_DIR/erofs-utils-$EROFS_COMMIT"
if [[ ! -d "$EROFS_SRC/.git" ]]; then
    mkdir -p "$EROFS_SRC"
    git -C "$EROFS_SRC" init -q
    git -C "$EROFS_SRC" remote add origin https://github.com/erofs/erofs-utils.git
fi
if [[ "$(git -C "$EROFS_SRC" rev-parse "refs/tags/$EROFS_TAG" 2>/dev/null || true)" != "$EROFS_TAG_OBJECT" ]]; then
    git -C "$EROFS_SRC" fetch --quiet --depth=1 origin "refs/tags/$EROFS_TAG:refs/tags/$EROFS_TAG"
fi
[[ "$(git -C "$EROFS_SRC" rev-parse "refs/tags/$EROFS_TAG")" == "$EROFS_TAG_OBJECT" ]] || {
    echo "erofs-utils release tag $EROFS_TAG object does not match the verified upstream tag" >&2
    exit 1
}
git -C "$EROFS_SRC" checkout --quiet --detach "refs/tags/$EROFS_TAG"
[[ "$(git -C "$EROFS_SRC" rev-parse HEAD)" == "$EROFS_COMMIT" ]] || {
    echo "erofs-utils source revision did not match pinned commit $EROFS_COMMIT" >&2
    exit 1
}

if [[ ! -x "$EROFS_SRC/fsck/fsck.erofs" || ! -x "$EROFS_SRC/mkfs/mkfs.erofs" ]]; then
    (
        cd "$EROFS_SRC"
        ./autogen.sh
        ./configure --disable-fuse --enable-lz4 --enable-lzma --with-libzstd=yes --with-libdeflate=yes
        make -j"$(getconf _NPROCESSORS_ONLN)"
    )
fi
EXTRACT_EROFS="$EROFS_SRC/fsck/fsck.erofs"
MKFS_EROFS="$EROFS_SRC/mkfs/mkfs.erofs"
[[ -x "$EXTRACT_EROFS" && -x "$MKFS_EROFS" ]] || {
    echo "pinned erofs-utils build did not produce fsck.erofs and mkfs.erofs" >&2
    exit 1
}
erofs_version=$("$EXTRACT_EROFS" --version 2>&1)
grep -Fq '1.9.4' <<<"$erofs_version" || {
    echo "unexpected fsck.erofs version output: $erofs_version" >&2
    exit 1
}

# Exercise the exact path-filtered extraction mode used by make-a16-set.sh.
FIXTURE="$TOOLS_DIR/erofs-fixture"
rm -rf "$FIXTURE"
mkdir -p "$FIXTURE/input"
printf 'OneOS EROFS extraction fixture\n' > "$FIXTURE/input/fixture.txt"
"$MKFS_EROFS" "$FIXTURE/fixture.erofs" "$FIXTURE/input"
"$EXTRACT_EROFS" --path=/fixture.txt --extract="$FIXTURE/output" "$FIXTURE/fixture.erofs"
cmp "$FIXTURE/input/fixture.txt" "$FIXTURE/output/fixture.txt" || {
    echo "fsck.erofs path-filtered extraction fixture did not match" >&2
    exit 1
}

export APKTOOL EXTRACT_EROFS
printf 'Verified Apktool %s (%s)\n' "$APKTOOL_VERSION" "$APKTOOL_SHA256"
printf 'Verified fsck.erofs %s from erofs-utils commit %s\n' "$erofs_version" "$EROFS_COMMIT"
printf 'Verified --path/--extract EROFS fixture\n'
if [[ -n "${GITHUB_ENV:-}" ]]; then
    printf 'APKTOOL=%s\nEXTRACT_EROFS=%s\n' "$APKTOOL" "$EXTRACT_EROFS" >> "$GITHUB_ENV"
else
    printf 'APKTOOL=%q\nEXTRACT_EROFS=%q\n' "$APKTOOL" "$EXTRACT_EROFS"
fi
