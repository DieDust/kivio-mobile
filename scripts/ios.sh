#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
export CI=1 EXPO_NO_TELEMETRY=1 KIVIO_BUILD=$(node -p 'require("./app.config").android.versionCode')
export EXPO_PUBLIC_KIVIO_STAGE=$(node -p 'Math.min(4, require("./app.config").android.versionCode)')
mode=${1:-simulator}
case "$mode" in simulator|simulator-build|archive|check) ;; *) echo 'Use simulator, simulator-build, archive or check'; exit 2 ;; esac
npm run typecheck
npm run ios:generate
for file in ios/Kivio{,Widgets}/*.plist ios/Kivio{,Widgets}/*.entitlements ios/Kivio.xcodeproj/project.pbxproj; do
  plutil -lint "$file"
done
swiftc -frontend -parse modules/kivio-system/ios/*.swift
swiftc -frontend -parse modules/kivio-transport/ios/*.swift
swiftc -frontend -parse ios/KivioWidgets/*.swift
node scripts/check-ios.mjs
if [ "$mode" = check ]; then exit; fi
xcodebuild -version
xcrun --sdk iphonesimulator --show-sdk-version
(cd ios && pod install)
base=(-workspace ios/Kivio.xcworkspace -scheme Kivio -configuration Release -derivedDataPath "$PWD/artifacts/DerivedData")
if [ "$mode" = archive ]; then
  : "${KIVIO_TEAM_ID:?Set a team with local profiles for both the app and widget}"
  xcodebuild "${base[@]}" -destination 'generic/platform=iOS' DEVELOPMENT_TEAM="$KIVIO_TEAM_ID" -archivePath "$PWD/artifacts/Kivio.xcarchive" archive
  if [ -n "${KIVIO_EXPORT_OPTIONS:-}" ]; then
    test "$(plutil -extract destination raw "$KIVIO_EXPORT_OPTIONS")" = export
    xcodebuild -exportArchive -archivePath "$PWD/artifacts/Kivio.xcarchive" -exportPath "$PWD/artifacts/ios-device" -exportOptionsPlist "$KIVIO_EXPORT_OPTIONS"
    shasum -a 256 artifacts/ios-device/*.ipa
  fi
  exit
fi
xcodebuild -quiet "${base[@]}" -sdk iphonesimulator -destination 'generic/platform=iOS Simulator' CODE_SIGNING_ALLOWED=NO build
app="$PWD/artifacts/DerivedData/Build/Products/Release-iphonesimulator/Kivio.app"
test -d "$app/PlugIns/KivioWidgets.appex"
test -s "$app/main.jsbundle"
if [ "$mode" = simulator-build ]; then exit; fi
for family in iPhone iPad; do
  bash scripts/ios-smoke.sh "$family"
done
