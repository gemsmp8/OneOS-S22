# OneOS-S22 HyperOS 4 / Exynos 2200 investigation

Status: compatibility work in progress. This document records source-backed constraints; it does not claim that HyperOS 4 has booted on an SM-S901B.

## Verified upstream pieces

- `Images.HYPEROS_HONGKONG` is the official HyperOS 4 Global guest image, OS4.0.5.0.XFRMIXM, build `CP2A.260605.016`. Its extracted system reports Android 17 / SDK 37. The marketing label alone is not used to select compatibility.
- The `hyper-hk` package set already contains Xiaomi-specific guarded jars and native libraries, the Global Google system payload, and HyperOS-specific preparation. The repository records a home-screen test on a Galaxy A36; that does not establish Exynos compatibility.
- The Galaxy S22 Exynos profile is `r0s` / `s5e9925` / SM-S901B. Existing Android 17 on Android 16 routes are limited to specific OS families and package sets; HyperOS is not currently routed through one.
- `scripts/make-a16-set.sh` implements Android 17-on-One-UI-8 preparation for AOSP-family source sets. It expects `services_patched.jar`, `framework_patched.jar`, `telephony-common_patched.jar`, and `guards.txt`, applies fixed A16 patch chains, and replaces those jars. HyperOS has Xiaomi-specific `miui-services_patched.jar`, `miui-telephony-common_patched.jar`, `miui-wifi-service_patched.jar`, and related guards. Running the generic builder directly would not compose these requirements safely.
- The A16 patch work includes the Android 17 tethering connectivity native library while keeping One UI's tethering module and BPF maps in place. This addresses a known networking ABI/layout issue; it does not validate every Android 17 service or APEX interaction on Exynos.

## Required before exposing an S22 choice

1. Build an SDK 37 HyperOS-derived A16 set that preserves each Xiaomi-specific guard and adds only reviewed cross-version patches. Validate patch targets exactly and fail closed when a target differs. Check Android 17 service-initializer/APEX requirements against this image; the generic A16 builder’s APEX payload list is not proof that the HyperOS image is complete.
2. Extract/check the image's APEX set, system-service initializer requirements, netd/Binder expectations, and the Exynos host ABI. Do not mount guest networking BPF state over One UI's maps.
3. Generate the complete package set from the official guest image, calculate every file hash and size, update package remotes and profile/series allowlists, and pass the existing host-data isolation and cleanup checks.
4. Build and sign the APK through Actions. A release-signing identity must come from the repository owner’s existing protected signing setup; CI must not silently create a new identity for a release.

Until those steps pass, the current `hyper-hk` package remains the existing tested base set and must not be presented as an S22/One UI 8 compatible build. No physical S22 boot result is claimed.

## CI added on this branch

The branch workflow runs the core model tests and parses the relevant shell compatibility scripts. It does not create an installable APK: the generated HyperOS package files are intentionally absent from Git, and the S22-derived hashes and release signing setup are not present in the checkout.

