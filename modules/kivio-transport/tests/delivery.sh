#!/usr/bin/env bash
# Isolated, disposable test providers only. No external registrations or install into a phone.
set -euo pipefail
umask 077
mode=${1:?usage: delivery.sh swift|android /path/to/kivio [desktop-base]}
host=${2:?provide the compiled compatible host}
source_repo=${3:-../Kivio}
module=modules/kivio-transport
sandbox=$(mktemp -d)
trap 'rm -rf "$sandbox"' EXIT
if [ "$mode" = android ]; then
  [[ "${KIVIO_ANDROID_LAB:-}" =~ ^emulator-[0-9]+$ ]] || { echo 'Set KIVIO_ANDROID_LAB to the disposable emulator serial'; exit 1; }
elif [ "$mode" = swift ]; then
  unset KIVIO_ANDROID_LAB
else
  echo 'Expected android or swift'
  exit 1
fi

# Only the disposable provider fixture may redirect APNs or trust the private test CA.
for crate in kivio-link-server kivio-link-proto; do
  mkdir -p "$sandbox/crates/$crate"
  cp -R "$source_repo/crates/$crate"/{Cargo.toml,Cargo.lock,src} "$sandbox/crates/$crate/"
done
unset CARGO_TARGET_DIR
export CARGO_PROFILE_DEV_DEBUG=0
server="$sandbox/crates/kivio-link-server"
mkdir -p "$server/src/bin"
cp "$module/tests/push-lab.rs" "$server/src/bin/"
# Both Apple destinations in this temporary copy must resolve to the reserved local-only provider.
node - "$server/src/routes/mobile_push/apns.rs" <<'JS'
const fs = require('node:fs')
const path = process.argv[2]
const updated = fs.readFileSync(path, 'utf8').replace(/https:\/\/api\.(?:sandbox\.)?push\.apple\.com/g, 'https://push.example.invalid:18457')
if (updated.includes('apple.com')) throw Error('Unexpected external APNs origin')
fs.writeFileSync(path, updated)
JS
(
  cd "$server"
  cargo build --locked --bin push-lab -j 2 --message-format=json-render-diagnostics > "$sandbox/artifacts.jsonl"
)
node - "$sandbox/artifacts.jsonl" "$sandbox/push-lab" <<'JS'
const fs = require('node:fs')
const artifacts = fs.readFileSync(process.argv[2], 'utf8').trim().split('\n').map(line => JSON.parse(line))
const lab = artifacts.find(r => r.reason === 'compiler-artifact' && r.target.name === 'push-lab' && r.executable)
if (!lab) throw Error('Missing test binary')
fs.copyFileSync(lab.executable, process.argv[3])
JS
export KIVIO_LINK_PUSH_LAB=1
export KIVIO_PUSH_DELIVERY_LAB=1
if [ "$mode" = android ]; then
  bash "$module/tests/run.sh" "$host" "$sandbox/push-lab"
else
  export KIVIO_SWIFT_LAB="$sandbox/interop"
  export KIVIO_TEST_CERT="$sandbox/ca.pem"
  swiftc -swift-version 5 -parse-as-library "$module"/ios/*.swift "$module/tests/Interop.swift" -o "$KIVIO_SWIFT_LAB"
  node "$module/tests/link.mjs" "$host" "$sandbox/push-lab"
fi
