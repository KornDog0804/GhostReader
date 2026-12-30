#!/data/data/com.termux/files/usr/bin/bash
# Run from a GhostReader checkout: bash tools/termux-release.sh 194
# Builds a production release; never installs, uninstalls, or clears app data.
set -euo pipefail
cd "$(dirname "$0")/.."
VERSION="${1:-}"
if [[ ! "$VERSION" =~ ^[1-9][0-9]{0,8}$ ]]; then
  echo "Usage: bash tools/termux-release.sh VERSION_CODE"; exit 2
fi
for tool in gradle aapt2 apksigner; do
  command -v "$tool" >/dev/null || { echo "Missing Termux tool: $tool"; exit 2; }
done
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[[ -n "$SDK" && -f "$SDK/platforms/android-35/android.jar" ]] || { echo "Android SDK 35 not found."; exit 2; }
KEY="$HOME/.ghostreader/GhostReader-Family-Release-Key.jks"
[[ -r "$KEY" ]] || { echo "Original GhostReader keystore not found: $KEY"; exit 2; }
[[ -d /sdcard/Download && -w /sdcard/Download ]] || { echo "Downloads folder not writable. Grant Termux storage access."; exit 2; }
INSTALLED=$(/system/bin/pm path com.korndog.ghostreader 2>/dev/null | sed -n '1s/^package://p')
[[ -n "$INSTALLED" && -r "$INSTALLED" ]] || { echo "Could not read the installed GhostReader APK. Stop; do not uninstall it."; exit 2; }
certificate() {
  apksigner verify --print-certs "$1" | awk 'tolower($0) ~ /certificate sha-256 digest/ && !found {digest=tolower($NF); found=1} END {print digest}'
}
package_line() { aapt2 dump badging "$1" | awk 'NR==1 {line=$0} END {print line}'; }
OLD_CERT="$(certificate "$INSTALLED")"
OLD_PACKAGE="$(package_line "$INSTALLED")"
OLD_VERSION="$(printf '%s\n' "$OLD_PACKAGE" | sed -n "s/.*versionCode='\([0-9]*\)'.*/\1/p")"
[[ "$OLD_CERT" =~ ^[0-9a-f]{64}$ && "$OLD_VERSION" =~ ^[0-9]+$ ]] || { echo "Could not verify installed version and certificate."; exit 2; }
(( VERSION > OLD_VERSION )) || { echo "Requested build $VERSION must be newer than installed build $OLD_VERSION."; exit 2; }
echo "Installed GhostReader: build $OLD_VERSION. Building $VERSION."
printf 'sdk.dir=%s\n' "$SDK" > local.properties
export GITHUB_RUN_NUMBER="$VERSION"
export GHOSTREADER_KEYSTORE_PATH="$KEY"
export GHOSTREADER_KEY_ALIAS=ghostreader
read -r -s -p "Original GhostReader keystore password: " GHOSTREADER_STORE_PASSWORD
echo
[[ -n "$GHOSTREADER_STORE_PASSWORD" ]] || { echo "No password entered. Exiting."; exit 2; }
export GHOSTREADER_STORE_PASSWORD
export GHOSTREADER_KEY_PASSWORD="$GHOSTREADER_STORE_PASSWORD"
trap 'unset GHOSTREADER_STORE_PASSWORD GHOSTREADER_KEY_PASSWORD' EXIT
gradle --no-daemon --max-workers=2 --no-watch-fs -Dorg.gradle.native=false \
  -Pandroid.aapt2FromMavenOverride="$(command -v aapt2)" \
  :app:testDebugUnitTest :app:assembleRelease
unset GHOSTREADER_STORE_PASSWORD GHOSTREADER_KEY_PASSWORD
APK="app/build/outputs/apk/release/app-release.apk"
[[ -s "$APK" ]] || { echo "Signed release APK not found."; exit 3; }
NEW_CERT="$(certificate "$APK")"
NEW_PACKAGE="$(package_line "$APK")"
[[ "$NEW_CERT" == "$OLD_CERT" ]] || { echo "Signing certificate mismatch. No APK copied. Do not uninstall."; exit 3; }
[[ "$NEW_PACKAGE" == *"name='com.korndog.ghostreader'"* && "$NEW_PACKAGE" == *"versionCode='$VERSION'"* ]] || { echo "Package/version mismatch. No APK copied."; exit 3; }
OUT="/sdcard/Download/GhostReader-UPDATE-${VERSION}.apk"
cp "$APK" "$OUT"
echo
echo "VERIFIED: Release APK signed with your installed app's certificate."
echo "$NEW_PACKAGE"
ls -lh "$OUT"
echo "Open Files > Downloads and choose Update only after confirming your library backup."
