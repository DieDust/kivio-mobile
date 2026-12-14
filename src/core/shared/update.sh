#!/bin/sh
# Regenerate from the desktop workspace. Metro does not access the checkout.
set -eu
cd "$(dirname "$0")"
desktop=${1:-../../../../Kivio}
for source in environment-runtime/shellReducer.ts chat/conversationPins.ts
do
  cp "$desktop/src/$source" "${source##*/}"
done
