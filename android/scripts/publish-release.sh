#!/usr/bin/env bash
set -euo pipefail

# Builds a signed Android release APK, generates android-update.json, and
# publishes both assets to a GitHub Release so installed copies of felt can
# detect and install the update in-app.
#
# Usage:
#   ./android/scripts/publish-release.sh [--notes "Short summary"] [--dry-run]

ROOT_DIR="$(cd "$(dirname "$0")/../.." && pwd)"
ANDROID_DIR="$ROOT_DIR/android"
GRADLE_FILE="$ANDROID_DIR/app/build.gradle.kts"
REPO="${FELT_GITHUB_REPO:-swedishfrenchpress/felt}"

NOTES=""
DRY_RUN=0

while [[ $# -gt 0 ]]; do
    case "$1" in
        --notes)
            NOTES="$2"
            shift 2
            ;;
        --dry-run)
            DRY_RUN=1
            shift
            ;;
        -h|--help)
            sed -n '3,10p' "$0"
            exit 0
            ;;
        *)
            echo "Unknown argument: $1" >&2
            exit 1
            ;;
    esac
done

VERSION_CODE="$(sed -nE 's/^[[:space:]]*versionCode[[:space:]]*=[[:space:]]*([0-9]+).*/\1/p' "$GRADLE_FILE" | head -n 1)"
VERSION_NAME="$(sed -nE 's/^[[:space:]]*versionName[[:space:]]*=[[:space:]]*"([^"]+)".*/\1/p' "$GRADLE_FILE" | head -n 1)"

if [[ -z "$VERSION_CODE" || -z "$VERSION_NAME" ]]; then
    echo "Could not read versionCode/versionName from $GRADLE_FILE" >&2
    exit 1
fi

TAG="v${VERSION_NAME}"
APK_NAME="felt-${VERSION_NAME}.apk"
OUT_DIR="$ANDROID_DIR/app/build/outputs/release-bundle"
mkdir -p "$OUT_DIR"

echo "Building signed release APK for felt ${VERSION_NAME} (versionCode ${VERSION_CODE})..."
(cd "$ANDROID_DIR" && ./gradlew --no-daemon :app:assembleRelease)

SIGNED_APK="$ANDROID_DIR/app/build/outputs/apk/release/app-release.apk"
if [[ ! -f "$SIGNED_APK" ]]; then
    echo "Signed APK not found at $SIGNED_APK. Configure android/keystore.properties or FELT_KEYSTORE_* env vars." >&2
    exit 1
fi

cp "$SIGNED_APK" "$OUT_DIR/$APK_NAME"

if command -v shasum >/dev/null 2>&1; then
    SHA256="$(shasum -a 256 "$OUT_DIR/$APK_NAME" | awk '{print $1}')"
else
    SHA256="$(sha256sum "$OUT_DIR/$APK_NAME" | awk '{print $1}')"
fi
SIZE_BYTES="$(wc -c < "$OUT_DIR/$APK_NAME" | tr -d ' ')"
APK_URL="https://github.com/${REPO}/releases/download/${TAG}/${APK_NAME}"
RELEASE_URL="https://github.com/${REPO}/releases/tag/${TAG}"

python3 - "$VERSION_CODE" "$VERSION_NAME" "$APK_URL" "$SHA256" "$NOTES" "$SIZE_BYTES" "$RELEASE_URL" "$OUT_DIR/android-update.json" <<'PY'
import json, sys

version_code = int(sys.argv[1])
version_name = sys.argv[2]
apk_url = sys.argv[3]
sha256 = sys.argv[4]
notes = sys.argv[5].strip() or None
size_bytes = int(sys.argv[6])
release_url = sys.argv[7]
output_path = sys.argv[8]

manifest = {
    "versionCode": version_code,
    "versionName": version_name,
    "apkUrl": apk_url,
    "sha256": sha256,
    "apkSizeBytes": size_bytes,
    "releaseUrl": release_url,
}
if notes is not None:
    manifest["releaseNotes"] = notes

with open(output_path, "w", encoding="utf-8") as fh:
    json.dump(manifest, fh, indent=2)
    fh.write("\n")
PY

echo "Prepared release assets in $OUT_DIR:"
echo "  APK:      $OUT_DIR/$APK_NAME ($SIZE_BYTES bytes)"
echo "  SHA-256:  $SHA256"
echo "  Manifest: $OUT_DIR/android-update.json"

if [[ "$DRY_RUN" -eq 1 ]]; then
    echo "Dry run complete; skipping GitHub Release upload."
    exit 0
fi

if ! command -v gh >/dev/null 2>&1; then
    echo "gh CLI is required to publish the release. Install gh or upload $OUT_DIR/* manually." >&2
    exit 1
fi

if gh release view "$TAG" --repo "$REPO" >/dev/null 2>&1; then
    gh release upload "$TAG" \
        "$OUT_DIR/$APK_NAME" \
        "$OUT_DIR/android-update.json" \
        --repo "$REPO" \
        --clobber
else
    RELEASE_ARGS=(--repo "$REPO" --title "felt ${VERSION_NAME}")
    if [[ -n "$NOTES" ]]; then
        RELEASE_ARGS+=(--notes "$NOTES")
    else
        RELEASE_ARGS+=(--generate-notes)
    fi
    gh release create "$TAG" \
        "$OUT_DIR/$APK_NAME" \
        "$OUT_DIR/android-update.json" \
        "${RELEASE_ARGS[@]}"
fi

echo "Published ${TAG} to https://github.com/${REPO}/releases/tag/${TAG}"
