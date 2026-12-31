#!/usr/bin/env bash
# Generate wathiq-update.json for a signed release APK.
# See docs/UPDATE_RELEASE.md for the full release procedure and schema.
#
# The emitted schema is exactly what the app parses
# (UpdateManifestParser, schemaVersion 1): versionCode, versionName,
# apkAssetName, sha256, sizeBytes, notes{ar,en}. The APK download URL is
# NOT in the manifest: the app takes it from the GitHub release asset
# whose name equals apkAssetName, so upload the APK under its current
# file name (or regenerate this file after renaming).
#
# Usage:
#   tools/make-update-json.sh <apk> <versionCode> <versionName> [output]
#
# Example:
#   tools/make-update-json.sh \
#     app/build/outputs/apk/release/app-release.apk 2 1.0.0
#
# Optional environment variables:
#   RELEASE_NOTES_AR   Arabic release notes (default: empty)
#   RELEASE_NOTES_EN   English release notes (default: empty)
set -euo pipefail

if [ "$#" -lt 3 ] || [ "$#" -gt 4 ]; then
    echo "Usage: $0 <apk> <versionCode> <versionName> [output]" >&2
    exit 2
fi

APK="$1"
VERSION_CODE="$2"
VERSION_NAME="$3"
OUTPUT="${4:-wathiq-update.json}"

if [ ! -f "$APK" ]; then
    echo "error: APK not found: $APK" >&2
    exit 1
fi
case "$VERSION_CODE" in
    ''|*[!0-9]*)
        echo "error: versionCode must be a positive integer: $VERSION_CODE" >&2
        exit 1
        ;;
esac
if [ "$VERSION_CODE" -le 0 ]; then
    echo "error: versionCode must be a positive integer: $VERSION_CODE" >&2
    exit 1
fi
if [ -z "$VERSION_NAME" ]; then
    echo "error: versionName must not be empty" >&2
    exit 1
fi

# SHA-256 of the APK (the client must verify this before installing).
if command -v sha256sum >/dev/null 2>&1; then
    SHA256="$(sha256sum "$APK" | awk '{print $1}')"
elif command -v shasum >/dev/null 2>&1; then
    SHA256="$(shasum -a 256 "$APK" | awk '{print $1}')"
else
    echo "error: sha256sum or shasum is required" >&2
    exit 1
fi

# File size in bytes (GNU and BSD stat).
if SIZE="$(stat -c %s "$APK" 2>/dev/null)"; then
    :
else
    SIZE="$(stat -f %z "$APK")"
fi

APK_ASSET_NAME="$(basename "$APK")"
case "$APK_ASSET_NAME" in
    *.apk|*.APK) ;;
    *)
        echo "error: APK file name must end in .apk: $APK_ASSET_NAME" >&2
        exit 1
        ;;
esac
RELEASE_NOTES_AR="${RELEASE_NOTES_AR:-}"
RELEASE_NOTES_EN="${RELEASE_NOTES_EN:-}"

# Emit JSON via python3 so strings are escaped correctly.
APK_ASSET_NAME="$APK_ASSET_NAME" \
VERSION_CODE="$VERSION_CODE" \
VERSION_NAME="$VERSION_NAME" \
SIZE="$SIZE" \
SHA256="$SHA256" \
RELEASE_NOTES_AR="$RELEASE_NOTES_AR" \
RELEASE_NOTES_EN="$RELEASE_NOTES_EN" \
OUTPUT="$OUTPUT" \
python3 - <<'PY'
import json
import os

data = {
    "schemaVersion": 1,
    "versionCode": int(os.environ["VERSION_CODE"]),
    "versionName": os.environ["VERSION_NAME"],
    "apkAssetName": os.environ["APK_ASSET_NAME"],
    "sha256": os.environ["SHA256"],
    "sizeBytes": int(os.environ["SIZE"]),
    "notes": {
        "ar": os.environ["RELEASE_NOTES_AR"],
        "en": os.environ["RELEASE_NOTES_EN"],
    },
}

with open(os.environ["OUTPUT"], "w", encoding="utf-8") as f:
    json.dump(data, f, ensure_ascii=False, indent=2)
    f.write("\n")
print(f"Wrote {os.environ['OUTPUT']}")
print(json.dumps(data, ensure_ascii=False, indent=2))
PY
