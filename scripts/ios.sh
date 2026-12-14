#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
export CI=1 EXPO_NO_TELEMETRY=1 KIVIO_BUILD=$(node -p 'require("./app.config").android.versionCode')
export EXPO_PUBLIC_KIVIO_STAGE=$(node -p 'Math.min(4, require("./app.config").android.versionCode)')
mode=${1:-simulator}
case "$mode" in simulator|archive|check) ;; *) echo 'Use simulator, archive or check'; exit 2 ;; esac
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
xcodebuild "${base[@]}" -sdk iphonesimulator -destination 'generic/platform=iOS Simulator' CODE_SIGNING_ALLOWED=NO build
app="$PWD/artifacts/DerivedData/Build/Products/Release-iphonesimulator/Kivio.app"
test -d "$app/PlugIns/KivioWidgets.appex"
test -s "$app/main.jsbundle"
for family in iPhone iPad; do
  id=$(xcrun simctl list devices available -j | node -e '
    const devices = Object.values(JSON.parse(require("fs").readFileSync(0)).devices).flat()
    console.log(devices.find(d=>d.name.startsWith(process.argv[1]))?.udid || "")
  ' "$family")
  if [ -z "$id" ]; then echo "Missing $family simulator"; exit 1; fi
  xcrun simctl bootstatus "$id" -b
  xcrun simctl install "$id" "$app"
  xcrun simctl launch --terminate-running-process "$id" app.kivio.mobile
  sleep 4
  xcrun simctl io "$id" screenshot "$PWD/artifacts/$family.png"
  xcrun simctl spawn "$id" launchctl list | grep 'app.kivio.mobile'
done
