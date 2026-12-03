#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
PROJECT="$ROOT_DIR/HarmonyDroid.xcodeproj"
SCHEME="HarmonyDroid"
DEFAULT_VERSION="$(grep -m1 'MARKETING_VERSION = ' "$PROJECT/project.pbxproj" | sed -E 's/.*MARKETING_VERSION = ([^;]+);.*/\1/' | tr -d '[:space:]' || true)"
VERSION="${VERSION:-${DEFAULT_VERSION:-0.5.0}}"
DERIVED_DATA="${DERIVED_DATA:-/tmp/harmonydroid-release-build}"
DIST_DIR="$ROOT_DIR/dist"
APP_OUT="$DIST_DIR/HarmonyDroid.app"
DMG_STAGING="$DIST_DIR/dmg-staging"
DMG_OUT="$DIST_DIR/HarmonyDroid-${VERSION}-arm64.dmg"
SIGN_IDENTITY="${SIGN_IDENTITY:--}"

echo "==> Building Release HarmonyDroid.app (arm64)..."
xcodebuild \
  -project "$PROJECT" \
  -scheme "$SCHEME" \
  -configuration Release \
  -destination 'platform=macOS,arch=arm64' \
  -derivedDataPath "$DERIVED_DATA" \
  build

BUILT_APP="$DERIVED_DATA/Build/Products/Release/HarmonyDroid.app"
if [ ! -d "$BUILT_APP" ]; then
  echo "Error: Built app not found at $BUILT_APP" >&2
  exit 1
fi

rm -rf "$APP_OUT" "$DMG_STAGING" "$DMG_OUT" "${DMG_OUT}.sha256"
mkdir -p "$DIST_DIR" "$DMG_STAGING"
ditto "$BUILT_APP" "$APP_OUT"

COMPANION_APK_CANDIDATES=(
  "$DIST_DIR/HarmonyDroid-Companion.apk"
  "$ROOT_DIR/AndroidCompanion/app/build/outputs/apk/release/HarmonyDroid-Companion.apk"
)
for apk in "${COMPANION_APK_CANDIDATES[@]}"; do
  if [ -f "$apk" ]; then
    echo "==> Embedding companion APK ($apk)..."
    mkdir -p "$APP_OUT/Contents/Resources"
    cp -f "$apk" "$APP_OUT/Contents/Resources/HarmonyDroid-Companion.apk"

    echo "==> Generating companion-apk-meta.json..."
    AAPT2_BIN="$(ls -1d "${ANDROID_HOME:-$HOME/Library/Android/sdk}"/build-tools/*/aapt2 2>/dev/null | sort -V | tail -n1 || true)"
    python3 - "$apk" "$APP_OUT/Contents/Resources/companion-apk-meta.json" "$DIST_DIR/companion-apk-meta.json" "$ROOT_DIR/AndroidCompanion/app/build.gradle.kts" "$AAPT2_BIN" <<'PY'
import hashlib, json, os, re, subprocess, sys

apk_path, res_meta_path, dist_meta_path, gradle_path, aapt2_bin = sys.argv[1:6]
ver_code = 0
ver_name = ""

if aapt2_bin and os.path.isfile(aapt2_bin):
    out = subprocess.check_output([aapt2_bin, "dump", "badging", apk_path], text=True, stderr=subprocess.STDOUT)
    m_code = re.search(r"versionCode='(\d+)'", out)
    m_name = re.search(r"versionName='([^']+)'", out)
    if m_code:
        ver_code = int(m_code.group(1))
    if m_name:
        ver_name = m_name.group(1).strip()

if (ver_code <= 0 or not ver_name) and os.path.isfile(gradle_path):
    gradle_text = open(gradle_path, encoding="utf-8").read()
    m_code = re.search(r"versionCode\s*=\s*(\d+)", gradle_text)
    m_name = re.search(r'versionName\s*=\s*"([^"]+)"', gradle_text)
    if ver_code <= 0 and m_code:
        ver_code = int(m_code.group(1))
    if not ver_name and m_name:
        ver_name = m_name.group(1).strip()

if ver_code <= 0 or not ver_name:
    raise SystemExit(f"Failed to resolve companion APK versionCode/versionName (code={ver_code}, name={ver_name!r})")

raw_bytes = open(apk_path, "rb").read()
meta = {
    "versionName": ver_name,
    "versionCode": ver_code,
    "sha256": hashlib.sha256(raw_bytes).hexdigest(),
    "sizeBytes": len(raw_bytes),
}
payload = json.dumps(meta, ensure_ascii=False, indent=2) + "\n"
for target in (res_meta_path, dist_meta_path):
    with open(target, "w", encoding="utf-8") as f:
        f.write(payload)
print(f"    companion-apk-meta.json: v{ver_name} (code={ver_code}, size={len(raw_bytes)}, sha256={meta['sha256'][:12]}...)")
PY
    break
  fi
done

echo "==> Signing HarmonyDroid.app (identity: $SIGN_IDENTITY)..."
if [ "$SIGN_IDENTITY" = "-" ]; then
  codesign --force --deep --sign - "$APP_OUT"
else
  codesign --force --deep --options runtime --timestamp --sign "$SIGN_IDENTITY" "$APP_OUT"
fi

echo "==> Verifying code signature..."
codesign --verify --deep --strict --verbose=2 "$APP_OUT"

echo "==> Packaging DMG ($DMG_OUT)..."
ditto "$APP_OUT" "$DMG_STAGING/HarmonyDroid.app"
ln -s /Applications "$DMG_STAGING/Applications"
hdiutil create \
  -volname "HarmonyDroid" \
  -srcfolder "$DMG_STAGING" \
  -ov \
  -format UDZO \
  "$DMG_OUT"
rm -rf "$DMG_STAGING"

echo "==> Computing SHA-256 checksum..."
(cd "$DIST_DIR" && shasum -a 256 "$(basename "$DMG_OUT")") > "${DMG_OUT}.sha256"
if [ -f "$DIST_DIR/HarmonyDroid-Companion.apk" ]; then
  (cd "$DIST_DIR" && shasum -a 256 "HarmonyDroid-Companion.apk") > "$DIST_DIR/HarmonyDroid-Companion.apk.sha256"
fi

if [ -n "${NOTARIZE_PROFILE:-}" ] && [ "$SIGN_IDENTITY" != "-" ]; then
  echo "==> Submitting DMG for notarization (profile: $NOTARIZE_PROFILE)..."
  xcrun notarytool submit "$DMG_OUT" --keychain-profile "$NOTARIZE_PROFILE" --wait
  xcrun stapler staple "$DMG_OUT"
fi

echo "==> Packaging complete:"
ls -lh "$APP_OUT" "$DMG_OUT" "${DMG_OUT}.sha256"
