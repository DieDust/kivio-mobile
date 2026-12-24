# Optional developer-only transport for a single task on a USB-authorized device.
# This script never grants permissions, changes settings or installs any code.
[CmdletBinding()]
param(
  [string] $Serial,
  [string] $Adb = 'adb'
)
$ErrorActionPreference = 'Stop'
$null = Get-Command -Name $Adb -CommandType Application -ErrorAction Stop
$lines = @(& $Adb devices)
if ($LASTEXITCODE) { throw 'Unable to list devices. Install Android SDK Platform Tools.' }
$devices = @($lines | ForEach-Object {
  if ($_ -match '^([A-Za-z0-9_.:-]+)\s+device\s*$') { $Matches[1] }
})
if (!$Serial) {
  if ($devices.Count -ne 1) { throw 'Choose exactly one authorized device with -Serial.' }
  $Serial = $devices[0]
}
if ($devices -cnotcontains $Serial) { throw 'Device not authorized or not connected.' }
$packages = @(& $Adb -s $Serial shell pm path app.kivio.mobile.local)
if ($LASTEXITCODE -or $packages.Count -lt 1 -or
    $packages[0].Trim() -cnotmatch '^package:(/data/app/[A-Za-z0-9_=/~+.-]+/base\.apk)$') {
  throw 'Kivio is missing or installed outside the expected location.'
}
$apk = $Matches[1]
Write-Output "Starting one display session on $Serial. Leave this terminal open during the test."
& $Adb -s $Serial shell "CLASSPATH=$apk /system/bin/app_process /system/bin app.kivio.agent.DisplayHost"
if ($LASTEXITCODE) { throw 'The device closed the display helper.' }
Write-Output 'Display session closed. Check Kivio for the task result.'
