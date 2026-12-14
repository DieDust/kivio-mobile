#!/usr/bin/env bash
# Focus an empty composer on a dedicated AVD with the lab build. Never presses Send.
set -euo pipefail
serial=${TEST_SERIAL:-emulator-5554}
[[ "$serial" = emulator-* ]] || exit 2
device() { adb -s "$serial" "$@"; }
device shell dumpsys window displays | grep -F 'mCurrentFocus=' | grep -F 'app.kivio.mobile.lab.integration/' >/dev/null
mkdir -p artifacts/integration
out=artifacts/integration/input-frames.csv
device shell 'dumpsys gfxinfo app.kivio.mobile.lab.integration reset >/dev/null
  for i in $(seq 1 15); do
    input keyevent KEYCODE_A
    sleep .40
    input keyevent KEYCODE_DEL
    sleep .40
  done
  dumpsys gfxinfo app.kivio.mobile.lab.integration framestats' |
awk -F, 'BEGIN {print "index,handle_to_complete_ms"}
  $1=="Flags" {for(i=1;i<=NF;i++)col[$i]=i}
  NF>19 && $1=="0" && $col["InputEventId"]!=0 {
    t=($col["FrameCompleted"]-$col["HandleInputStart"])/1000000
    if(t>0) printf "%d,%.3f\n",++n,t
  }' > "$out"
node - "$out" <<'JS'
const a=require('fs').readFileSync(process.argv[2],'utf8').trim().split(/\n/).slice(1).map(s=>Number(s.split(',')[1])).sort((a,b)=>a-b)
if(!a.length) throw Error('No input frames recorded')
console.log({frames:a.length,p50:a[Math.ceil(a.length*.5)-1],p95:a[Math.ceil(a.length*.95)-1],peak:a.at(-1)})
JS
