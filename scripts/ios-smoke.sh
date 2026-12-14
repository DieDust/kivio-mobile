#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
family=${1:?Specify iPhone or iPad}
case "$family" in iPhone|iPad) ;; *) echo 'Expected iPhone or iPad' >&2; exit 2;; esac
app="$PWD/artifacts/DerivedData/Build/Products/Release-iphonesimulator/Kivio.app"
test -s "$app/main.jsbundle"
test -d "$app/PlugIns/KivioWidgets.appex"

# Use the newest available iOS runtime supported by the selected Xcode.
sdk=$(xcrun --sdk iphonesimulator --show-sdk-version)
id=$(xcrun simctl list devices available -j | node -e '
  const [family, sdk] = process.argv.slice(1)
  const version = s => {
    const [major, minor = 0] = s.split(/[.-]/).map(Number)
    return major * 100 + minor
  }
  const runtimes = Object.entries(JSON.parse(require("node:fs").readFileSync(0)).devices)
    .filter(([name]) => name.includes(".iOS-"))
    .map(([name, devices]) => [version(name.split(".iOS-")[1]), devices])
    .filter(([v]) => v <= version(sdk)).sort(([a],[b]) => b-a)
  const device = runtimes.flatMap(([, devices]) => devices).find(d => d.name.startsWith(family))
  if (!device) throw Error("No compatible " + family + " simulator for SDK " + sdk)
  console.log(device.udid)
' "$family" "$sdk")
echo "Booting $family simulator $id with SDK $sdk"
# Do not keep both simulators resident on the hosted runner.
if [[ ${GITHUB_ACTIONS:-} = true ]]; then
  trap 'xcrun simctl shutdown "$id" || true' EXIT
fi
xcrun simctl bootstatus "$id" -b
echo "Installing and launching Kivio on $family"
xcrun simctl install "$id" "$app"
xcrun simctl launch --terminate-running-process "$id" app.kivio.mobile
sleep 4
xcrun simctl io "$id" screenshot "$PWD/artifacts/$family.png"
test -s "$PWD/artifacts/$family.png"
xcrun simctl spawn "$id" launchctl list | awk '
  $1 ~ /^[0-9]+$/ && index($3, "UIKitApplication:app.kivio.mobile[") == 1 { print; running = 1 }
  END { exit !running }
'
