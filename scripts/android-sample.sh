#!/usr/bin/env bash
# Run on a dedicated AVD after installing an APK. Never clears app data or changes device configuration.
set -euo pipefail
serial=${TEST_SERIAL:-emulator-5554}
id=${TEST_PACKAGE:-app.kivio.mobile.lab.integration}
case "$id" in app.kivio.mobile|app.kivio.mobile.lab.integration) ;; *) exit 2;; esac
device() { adb -s "$serial" "$@"; }
samples=${1:-30}
out="artifacts/${id}-starts.csv"
mkdir -p artifacts
printf 'index,am_cold_ms,pss_kib,am_resume_wait_ms\n' > "$out"
for ((i=1;i<=samples;i++)); do
  device shell am force-stop "$id"
  cold=$(device shell am start -W -n "$id/app.kivio.mobile.MainActivity" | awk '/^TotalTime:/{print $2}')
  sleep 1
  pss=$(device shell dumpsys meminfo "$id" | awk '/TOTAL PSS:/{print $3;exit}')
  device shell input keyevent HOME
  sleep .8
  warm=$(device shell am start -W -n "$id/app.kivio.mobile.MainActivity" | awk '/^WaitTime:/{print $2}')
  printf '%s,%s,%s,%s\n' "$i" "$cold" "$pss" "$warm" >> "$out"
  sleep .5
done
node - "$out" <<'JS'
const file=require('fs').readFileSync(process.argv[2],'utf8').trim().split(/\r?\n/)
const columns=file.shift().split(',')
for (const key of columns.slice(1)) {
 const data=file.map(row=>row.split(',')[columns.indexOf(key)]).filter(Boolean).map(Number).filter(Number.isFinite).sort((a,b)=>a-b)
 console.log(key,{samples:data.length,p50:data[Math.ceil(data.length*.5)-1],p95:data[Math.ceil(data.length*.95)-1],peak:data.at(-1)})
}
JS
