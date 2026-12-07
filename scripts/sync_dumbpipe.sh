#!/usr/bin/env bash
# Download ready-built dumbpipe Android binaries from GitHub releases into
# app/src/main/jniLibs/<abi>/libdumbpipe.so.
#
# Source: https://github.com/weavedwires/dumbpipe-over-chatmail/releases
# Assets are named dumbpipe-<tag>-dumbpipe-android-<abi> (tag includes the "v"
# prefix: dumbpipe-v0.42.0-dumbpipe-android-arm64-v8a), and every release ships
# a checksums.txt used here to verify each download.
#
# The tag defaults to $DUMBPIPE_VERSION, pinned to the same version as
# `.github/workflows/android.yml` (DUMBPIPE_VERSION). Use DUMBPIPE_VERSION=latest
# to follow the newest published release.
#
# Every binary is installed as <abi>/libdumbpipe.so: ProxyNativeTool looks the
# binary up as binary_name + ".so" (binary_name = "libdumbpipe" in Constant.java).
# The "lib" prefix is REQUIRED: Android only extracts native libs whose name
# starts with "lib" from the APK (non-debuggable builds), so a plain
# "dumbpipe.so" would be missing from nativeLibraryDir at runtime.
#
# Usage: ./scripts/sync_dumbpipe.sh
#        DUMBPIPE_VERSION=v0.41.1 ./scripts/sync_dumbpipe.sh
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
APP_JNI="$REPO_ROOT/app/src/main/jniLibs"

DUMBPIPE_REPO="${DUMBPIPE_REPO:-weavedwires/dumbpipe-over-chatmail}"
DUMBPIPE_VERSION="${DUMBPIPE_VERSION:-v0.42.0}"

ABIS=(arm64-v8a armeabi-v7a x86_64 x86)

command -v curl >/dev/null || command -v wget >/dev/null \
    || { echo "error: curl or wget is required" >&2; exit 1; }

fetch() { # url dest
    if command -v curl >/dev/null; then
        curl -fsSL --retry 3 -o "$2" "$1"
    else
        wget -q -O "$2" "$1"
    fi
}

# Resolve "latest" via the release redirect (no API token, no rate limit).
if [[ "$DUMBPIPE_VERSION" == latest ]]; then
    command -v curl >/dev/null \
        || { echo "error: curl is required to resolve DUMBPIPE_VERSION=latest" >&2; exit 1; }
    url="$(curl -fsSLI -o /dev/null -w '%{url_effective}' \
        "https://github.com/$DUMBPIPE_REPO/releases/latest")"
    DUMBPIPE_VERSION="${url##*/}"
    [[ -n "$DUMBPIPE_VERSION" ]] \
        || { echo "error: could not resolve the latest release tag" >&2; exit 1; }
fi

# Tolerate "0.42.0" as well as "v0.42.0": tags and asset names carry the "v".
case "$DUMBPIPE_VERSION" in
    v*) ;;
    *) DUMBPIPE_VERSION="v$DUMBPIPE_VERSION" ;;
esac

RELEASE_URL="https://github.com/$DUMBPIPE_REPO/releases/download/$DUMBPIPE_VERSION"

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

echo ">> release $DUMBPIPE_VERSION ($DUMBPIPE_REPO)"
fetch "$RELEASE_URL/checksums.txt" "$WORK/checksums.txt" \
    || { echo "error: no checksums.txt in release $DUMBPIPE_VERSION" >&2; exit 1; }

checksum() { # file -> hex sha256
    if command -v sha256sum >/dev/null; then
        sha256sum "$1" | cut -d' ' -f1
    elif command -v shasum >/dev/null; then
        shasum -a 256 "$1" | cut -d' ' -f1
    else
        echo "error: sha256sum or shasum is required" >&2
        exit 1
    fi
}

count=0
for abi in "${ABIS[@]}"; do
    asset="dumbpipe-${DUMBPIPE_VERSION}-dumbpipe-android-${abi}"
    expected="$(awk -v name="$asset" '$NF == name { print $1 }' "$WORK/checksums.txt")"
    [[ -n "$expected" ]] \
        || { echo "error: $asset not listed in checksums.txt of $DUMBPIPE_VERSION" >&2; exit 1; }

    echo ">> downloading $asset"
    fetch "$RELEASE_URL/$asset" "$WORK/$asset" \
        || { echo "error: failed to download $RELEASE_URL/$asset" >&2; exit 1; }

    actual="$(checksum "$WORK/$asset")"
    [[ "$actual" == "$expected" ]] || {
        echo "error: checksum mismatch for $asset" >&2
        echo "  expected $expected" >&2
        echo "  actual   $actual" >&2
        exit 1
    }

    # remove binaries of the previous backends (iroh-socks / tun2socks)
    # and any leftovers copied under their original source names
    rm -f "$APP_JNI/$abi"/libiroh-socks.so "$APP_JNI/$abi"/libtun2socks.so \
          "$APP_JNI/$abi"/dumbpipe.so "$APP_JNI/$abi"/dumbpipe-android-*

    mkdir -p "$APP_JNI/$abi"
    install -m 0755 "$WORK/$asset" "$APP_JNI/$abi/libdumbpipe.so"
    echo ">> $asset -> $APP_JNI/$abi/libdumbpipe.so ($(du -h "$APP_JNI/$abi/libdumbpipe.so" | cut -f1))"
    count=$((count + 1))
done

echo "done ($count binaries from $DUMBPIPE_VERSION)"
