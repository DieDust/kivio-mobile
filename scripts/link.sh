#!/usr/bin/env bash
set -euo pipefail
exec bash "$(dirname "$0")/desktop.sh" link "$@"
