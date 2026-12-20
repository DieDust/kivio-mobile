#!/usr/bin/env bash
# Build the live sibling checkout including its uncommitted integration, or use a supplied executable.
set -euo pipefail
kind=$1; shift
source_path=${1:-../Kivio}
mode=${2:-build}
case "$mode" in build|--check) ;; *) echo "Expected [desktop directory or executable] [--check]" >&2; exit 2;; esac
if [[ -f "$source_path" ]]; then
  [[ -x "$source_path" ]] || { echo 'Expected an executable' >&2; exit 1; }
  echo "$(cd "$(dirname "$source_path")" && pwd)/$(basename "$source_path")"
  exit
fi
baseline=$(cat "$(dirname "$0")/../host/desktop-revision")
cd "$source_path"
if [[ -d .git || -f .git ]] && git cat-file -e "$baseline^{commit}" 2>/dev/null; then
  git merge-base --is-ancestor "$baseline" HEAD || { echo 'Checkout predates the mobile integration' >&2; exit 1; }
fi
env_rs="crates/kivio-remote/src/kivio_link/environment.rs"
[[ -f "$env_rs" ]] || env_rs="src-tauri/src/kivio_link/environment.rs"
if ! grep -q '"mobilePushLeaseSeconds"' "$env_rs" ||
   ! grep -q '"maxLeaseSeconds"' crates/kivio-link-server/src/routes/mobile_push.rs; then
  echo 'Desktop checkout lacks the integrated mobile capabilities' >&2
  exit 1
fi
if [[ "$kind" = host ]]; then
  manifest=src-tauri/Cargo.toml
  output=host/kivio
  if [[ "$mode" = build ]]; then npm run build:host >&2; fi
else
  manifest=crates/kivio-link-server/Cargo.toml
  output=debug/kivio-link-server
  if [[ "$mode" = build ]]; then cargo build --locked --manifest-path "$manifest" >&2; fi
fi
target=$(cargo metadata --no-deps --locked --format-version 1 --manifest-path "$manifest" |
  node -pe 'JSON.parse(require("node:fs").readFileSync(0,"utf8")).target_directory')
binary="$target/${CARGO_BUILD_TARGET:+$CARGO_BUILD_TARGET/}$output"
if [[ ! -x "$binary" && -x "$binary.exe" ]]; then binary+=.exe; fi
[[ -x "$binary" ]] || { echo "Missing $binary" >&2; exit 1; }
echo "$binary"
