#!/usr/bin/env bash
# Check the public Release APK, optionally comparing the signer with a previous internal build.
set -euo pipefail
cd "$(dirname "$0")/.."
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
export PATH="$ANDROID_HOME/build-tools/37.0.0:$PATH"
build=$(node -p 'require("./app.config").android.versionCode')
version=$(node -p 'require("./app.config").version')
apk="artifacts/Kivio-$version-$build.apk"
shasum -a 256 -c "$apk.sha256"
apksigner verify --verbose "$apk"
fingerprint() {
  apksigner verify --print-certs "$1" | awk '/certificate SHA-256 digest:/{print $NF}'
}
if [ "$#" -gt 0 ]; then
  hash=$(fingerprint "$apk")
  test -n "$hash"
  for old in "$@"; do
    [[ "$(fingerprint "$old")" = "$hash" ]] || { echo "Signing identity changed"; exit 1; }
  done
  echo "Matching verified signer for the current release and $# earlier builds."
fi
aapt dump badging "$apk" | grep -E '^(package:|native-code:|sdkVersion:|targetSdkVersion:)'
aapt dump badging "$apk" | grep -F "package: name='app.kivio.mobile' versionCode='$build' versionName='$version'" > /dev/null
manifest=$(aapt dump xmltree "$apk" AndroidManifest.xml)
for flag in allowBackup fullBackupContent usesCleartextTraffic; do
  grep -E "android:$flag\\(.*0x0$" <<< "$manifest"
done
if grep -E 'android:networkSecurityConfig|android:debuggable.*0x[1-9a-f]' <<< "$manifest"; then exit 1; fi
if unzip -Z1 "$apk" | grep -E 'kivio_lab|kivio_network|[.](pem|p12|jks|keystore)$'; then exit 1; fi
aapt dump permissions "$apk"
unzip -l "$apk" | grep 'assets/index.android.bundle'
echo 'Embedded JavaScript bundle SHA-256'
unzip -p "$apk" assets/index.android.bundle | shasum -a 256
shasum -a 256 "$apk"
