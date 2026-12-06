#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/../.." && pwd)
SRC="${1:-$ROOT/out/overlays_hyperos_hk_r7}"
IMG="${2:?usage: $0 <verified-SDK37-raw-image> [output-dir]}"
OUT="${3:-$ROOT/out/overlays_hyperos_hk_a16_r1}"
case "$OUT" in
    /*) ;;
    *) OUT="$ROOT/$OUT" ;;
esac
PIN="$ROOT/app-android/packages/hyper-hk.sha256"
[ -d "$SRC" ] && [ -f "$IMG" ] || { echo "missing source set or verified image" >&2; exit 2; }
(cd "$SRC" && sha256sum -c "$PIN")
[ "$(debugfs -R 'cat /system/build.prop' "$IMG" 2>/dev/null | sed -n 's/^ro.build.version.sdk=//p' | tail -n 1)" = 37 ] || {
    echo "HyperOS Global guest is not Android SDK 37" >&2; exit 1;
}
# Preserve every Xiaomi guard and native asset byte-for-byte; only the generic
# Android 17-on-16 source framework replacements and generated A16 assets may change.
# guest_prox_hover is the A36 no-IR fallback and its guarded debounce target is
# absent in HyperOS. Keep the S22's biometric follow-up guards in the chain.
ONEOS_A16_SERVICE_PATCHES="optional=$ROOT/switcher/patches/guest_seh_touch_refresh.py optional=$ROOT/switcher/patches/guest_face_own.py" \
A16_NOTE="HyperOS 4 Global SDK 37 on One UI 8 Android 16 (experimental Galaxy S22 Exynos)" \
    "$ROOT/scripts/make-a16-set.sh" "$SRC" "$IMG" "$OUT"
rm -f "$OUT/tethering_payload.img"
for f in miui-services_patched.jar miui-telephony-common_patched.jar miui-wifi-service_patched.jar miui-framework_patched.jar apprecovery.proinstaller_patched.jar libsurfaceflinger_patched.so; do
    [ -s "$SRC/$f" ] && cmp -s "$SRC/$f" "$OUT/$f" || { echo "Xiaomi component changed or missing: $f" >&2; exit 1; }
done
# The A16 builder must not mutate any unlisted Xiaomi guard or native library.
while read -r sha name; do
    case "$name" in
        services_patched.jar|framework_patched.jar|telephony-common_patched.jar|guards.txt|framework_patched_oneui95.jar|libcamera_client_patched_oneui95.so|framework_patched_oneui8.jar|framework_patched_oneui85.jar|tethering_payload.img|*_payload.img|tethering_connectivity_native_a17.so|oneos-apex-requires.txt) continue ;;
    esac
    [ ! -f "$OUT/$name" ] || [ "$(sha256sum "$OUT/$name" | cut -d' ' -f1)" = "$sha" ] || {
        echo "unexpected modification of upstream HyperOS file $name" >&2; exit 1;
    }
done < "$PIN"
# The A16 set never carries the upstream tethering image or its BPF maps.
[ ! -e "$OUT/tethering_payload.img" ] || { echo "tethering payload must remain host-owned" >&2; exit 1; }
cd "$OUT"
: > "$ROOT/app-android/packages/hyper-hk-a16.sha256"
: > "$ROOT/app-android/packages/hyper-hk-a16.sizes"
for f in *; do
    [ -f "$f" ] || continue
    sha=$(sha256sum "$f" | cut -d' ' -f1)
    size=$(stat -c %s "$f")
    printf '%s  %s\n' "$sha" "$f" >> "$ROOT/app-android/packages/hyper-hk-a16.sha256"
    printf '%s %s\n' "$sha" "$size" >> "$ROOT/app-android/packages/hyper-hk-a16.sizes"
done
cp guards.txt "$ROOT/app-android/packages/hyper-hk-a16.guards.txt"
{
    printf 'image_id=hyperos-hongkong\n'
    printf 'guest_sdk=37\n'
    printf 'host_sdk=36\n'
    printf 'profile=s-9925\n'
    printf 'files=%s\n' "$(wc -l < "$ROOT/app-android/packages/hyper-hk-a16.sizes")"
    printf 'total_bytes=%s\n' "$(awk '{t += $2} END {print t+0}' "$ROOT/app-android/packages/hyper-hk-a16.sizes")"
} > "$ROOT/app-android/packages/hyper-hk-a16.manifest.properties"
(cd "$OUT" && sha256sum -c "$ROOT/app-android/packages/hyper-hk-a16.sha256")

