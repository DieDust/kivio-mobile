#requires -Version 7.0
[CmdletBinding(DefaultParameterSetName='Build')]
param(
  [Parameter(ParameterSetName='Build')][switch]$BuildOnly,
  [Parameter(ParameterSetName='Check')][switch]$SelfTest,
  [Parameter(ParameterSetName='Device')][ValidateSet('Export','Replay')][string]$Mode,
  [Parameter(ParameterSetName='Device')][string]$Serial,
  [Parameter(ParameterSetName='Device')][string]$ReleaseApk,
  [Parameter(ParameterSetName='Device')][string]$Run,
  [ValidateSet('all','blind','interactive')][string]$Suite='all'
)
$ErrorActionPreference = 'Stop'
$device = $PSCmdlet.ParameterSetName -eq 'Device'
$Suite = $Suite.ToLowerInvariant()
if ($device) {
  if ($Suite -eq 'all' -or !$Mode -or !$ReleaseApk -or $Serial -cnotmatch '\Aemulator-[1-9][0-9]{3,4}\z') {
    throw 'Use one suite, -Mode Export or Replay, -Serial emulator-PORT and -ReleaseApk.'
  }
  if ($Mode -eq 'Replay' -and $Run -cnotmatch '\A[0-9a-f]{24}\z') { throw 'Replay requires a 24-digit lowercase hex -Run ID.' }
  if ($Mode -eq 'Export' -and $PSBoundParameters.ContainsKey('Run')) { throw 'Export always uses a new run ID.' }
}
$releasePackage = 'app.kivio.mobile.local'
$packages = @{ blind='app.kivio.qa67.blindcards'; interactive='app.kivio.qa67.blindwindows' }
$selected = @('blind','interactive') | Where-Object { $Suite -eq 'all' -or $_ -eq $Suite }
. "$PSScriptRoot/results.ps1"

function Invoke-BlindTool([string]$Program, [string[]]$Arguments) {
  & $Program @Arguments
  if ($LASTEXITCODE -ne 0) { throw "$Program failed with exit code $LASTEXITCODE" }
}

function Assert-BlindManifest([string]$Id) {
  $src = Join-Path $PSScriptRoot $Id
  $package = $packages[$Id]
  [xml]$doc = Get-Content -Raw -LiteralPath "$src/AndroidManifest.xml" -Encoding utf8
  $ns = 'http://schemas.android.com/apk/res/android'
  $app = $doc.manifest.application
  if ($doc.manifest.package -cne $package -or
      $doc.SelectNodes('/manifest/*[starts-with(name(),"uses-permission")]').Count -ne 0 -or
      $doc.SelectNodes('/manifest/instrumentation').Count -ne 1 -or
      $doc.manifest.instrumentation.GetAttribute('name',$ns) -cne '.Replay' -or
      $doc.manifest.instrumentation.GetAttribute('targetPackage',$ns) -cne $package -or
      $doc.manifest.'uses-sdk'.GetAttribute('minSdkVersion',$ns) -cne '33' -or
      $doc.SelectNodes('/manifest/queries/*').Count -ne 1 -or
      $doc.manifest.queries.package.GetAttribute('name',$ns) -cne $releasePackage -or
      $doc.SelectNodes('/manifest/application').Count -ne 1 -or
      $app.GetAttribute('allowBackup',$ns) -cne 'false' -or
      $app.GetAttribute('usesCleartextTraffic',$ns) -cne 'false' -or
      $app.HasAttribute('name',$ns) -or $app.HasAttribute('debuggable',$ns)) {
    throw "Expected a permission-free, self-instrumented fixture for $package."
  }
  if ($Id -eq 'blind') {
    if ($app.SelectNodes('*').Count -ne 0) { throw 'The card reader has no Android components.' }
  } elseif ($app.SelectNodes('*').Count -ne 2 -or
      $app.SelectNodes('activity').Count -ne 1 -or $app.SelectNodes('service').Count -ne 1 -or
      $app.activity.GetAttribute('name',$ns) -cne '.VisualActivity' -or
      $app.activity.GetAttribute('exported',$ns) -cne 'false' -or
      $app.service.GetAttribute('name',$ns) -cne 'com.google.mlkit.common.internal.MlKitComponentDiscoveryService' -or
      $app.service.GetAttribute('exported',$ns) -cne 'false') {
    throw 'Expected a private synthetic activity and non-exported ML Kit metadata.'
  }
}

foreach ($id in $selected) { Assert-BlindManifest $id }
if ($SelfTest -or $device) {
  $python = if ($IsWindows) { 'python' } else { 'python3' }
}
if ($SelfTest) {
  Invoke-BlindTool $python @('-B',"$PSScriptRoot/test_host.py",'-q')
  . "$PSScriptRoot/test_results.ps1"
  Write-Output 'Host checks passed. No emulator or model used.'
  return
}

$sdk = $env:ANDROID_HOME
if (!$sdk) { $sdk = $env:ANDROID_SDK_ROOT }
if (!$sdk -or !$env:JAVA_HOME) { throw 'Set ANDROID_HOME and JAVA_HOME before building.' }
$jdk = Join-Path $env:JAVA_HOME 'bin'
$ext = if ($IsWindows) { '.exe' } else { '' }
$platform = Get-ChildItem -LiteralPath "$sdk/platforms" -Directory |
  Where-Object { $_.Name -match '^android-(\d+)(?:\.\d+)?$' -and [int]$Matches[1] -ge 34 -and
    (Test-Path -LiteralPath "$($_.FullName)/android.jar") } |
  Sort-Object { [double]$_.Name.Substring(8) } -Descending | Select-Object -First 1
$tools = Get-ChildItem -LiteralPath "$sdk/build-tools" -Directory |
  Where-Object { $_.Name -match '^\d+\.\d+\.\d+$' -and ([version]$_.Name).Major -ge 34 } |
  Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1
if (!$tools -or !$platform) { throw 'Install Android SDK platform and build-tools 34 or newer.' }
$androidJar = Join-Path $platform.FullName 'android.jar'
$bt = $tools.FullName
$adb = "$sdk/platform-tools/adb$ext"
$base = Join-Path ([IO.Path]::GetTempPath()) 'kivio-android-blind-tests'
$signer = Join-Path $base 'synthetic-only.p12'

function Invoke-BlindAdb([string[]]$Arguments) {
  if (!$device -or $Serial -cnotmatch '\Aemulator-[1-9][0-9]{3,4}\z') { throw 'Missing QA emulator.' }
  Invoke-BlindTool $adb (@('-s',$Serial) + $Arguments)
}

function Assert-BlindInstalled([string]$Package, [string]$Expected) {
  $paths = @(Invoke-BlindAdb @('shell','pm','path',$Package))
  if ($paths.Count -ne 1 -or $paths[0] -cnotmatch '\Apackage:(/data/app/(?:[a-zA-Z0-9_=~+.-]+/)+base\.apk)\z' -or
      $Matches[1].Contains('..')) {
    throw "Expected one installed base APK for $Package."
  }
  $value = @(Invoke-BlindAdb @('shell','sha256sum',$Matches[1]))
  if ($value.Count -ne 1 -or ($value[0] -split '\s+')[0] -ne $Expected) {
    throw "Installed $Package differs from the selected APK."
  }
}

function Assert-BlindEmulator {
  if ((Invoke-BlindAdb @('shell','getprop','ro.hardware')) -cne 'ranchu' -or
      (Invoke-BlindAdb @('shell','getprop','ro.product.cpu.abi')) -cne 'x86_64' -or
      [int](Invoke-BlindAdb @('shell','getprop','ro.build.version.sdk')) -lt 34) {
    throw 'Expected a dedicated API 34+ x86_64 ranchu emulator.'
  }
  if ((Invoke-BlindAdb @('shell','settings','get','global','airplane_mode_on')) -cne '1' -or
      (Invoke-BlindAdb @('shell','ip','route')) -or
      !((Invoke-BlindAdb @('shell','dumpsys','connectivity')) -cmatch '^\s*Active default network: none\s*$')) {
    throw 'The emulator must be offline with airplane mode enabled.'
  }
  if ((Invoke-BlindAdb @('shell','settings','get','secure','enabled_accessibility_services')) -cne 'null') {
    throw 'Use a clean emulator with no enabled accessibility services.'
  }
  $focus = @(@(Invoke-BlindAdb @('shell','dumpsys','window')) -cmatch '^\s*mCurrentFocus=')
  if ($focus.Count -ne 1 -or $focus[0] -cnotmatch '\su0 (?:com\.android\.launcher3|app\.kivio\.qa62\.(?:entry|detour|fixture|posts|wake|livevisual|readervisual|lookvisual)|app\.kivio\.qa67\.(?:badgevisual|locatorvisual|framevisual|hybridvisual|gapvisual|blindvisual|interactivevisual|blindcards|blindwindows))/') {
    throw 'Expected the QA launcher or a known synthetic fixture in the foreground.'
  }
  Assert-BlindInstalled $releasePackage $releaseHash
}

function Assert-BlindRelease([string]$File) {
  Invoke-BlindTool "$jdk/java$ext" @('-jar',"$bt/lib/apksigner.jar",'verify',$File)
  $info = @(Invoke-BlindTool "$bt/aapt2$ext" @('dump','badging',$File))
  if (!($info -cmatch "^package: name='app\.kivio\.mobile\.local' ") -or $info -match '^application-debuggable' -or
      !($info -cmatch "^native-code: .*'x86_64'")) {
    throw "Expected a non-debuggable x86_64 release APK for $releasePackage."
  }
  if ($Suite -eq 'interactive') {
    $archive = [IO.Compression.ZipFile]::OpenRead($File)
    try {
      if (!$archive.GetEntry('lib/x86_64/libmlkit_google_ocr_pipeline.so') -or
          !($archive.Entries.FullName -cmatch '^assets/mlkit-google-ocr-models/.+/Hani_ctc/optical/conv_model\.fb$')) {
        throw 'The interactive suite needs the bundled Chinese ML Kit recognizer.'
      }
    } finally { $archive.Dispose() }
  }
}

function New-BlindApk([string]$Id, [string]$BuildDir, [string]$File) {
  $src = Join-Path $PSScriptRoot $Id
  $classes = Join-Path $BuildDir 'classes'
  $dex = Join-Path $BuildDir 'dex'
  New-Item -ItemType Directory -Path $classes,$dex -Force | Out-Null
  if (!(Test-Path -LiteralPath $signer)) {
    # Only a temporary non-production test key. No personal or release signing material.
    Invoke-BlindTool "$jdk/keytool$ext" @('-genkeypair','-alias','blindqa','-keyalg','RSA','-keysize','2048',
      '-validity','365','-keystore',$signer,'-storetype','PKCS12','-storepass','android','-dname','CN=Kivio synthetic blind tests')
  }
  $sources = @("$src/Replay.java")
  if ($Id -eq 'interactive') { $sources += "$src/VisualActivity.java" }
  Invoke-BlindTool "$jdk/javac$ext" (@('-encoding','UTF-8','--release','11','-classpath',$androidJar,
    '-d',$classes) + $sources)
  $files = @(Get-ChildItem -LiteralPath $classes -Filter '*.class' -File -Recurse | ForEach-Object { $_.FullName })
  Invoke-BlindTool "$jdk/java$ext" (@('-Xmx400m','-cp',"$bt/lib/d8.jar",'com.android.tools.r8.D8',
    '--lib',$androidJar,'--min-api','33','--output',$dex) + $files)
  Invoke-BlindTool "$bt/aapt2$ext" @('link','-o',"$BuildDir/base.apk",'-I',$androidJar,'--manifest',"$src/AndroidManifest.xml")
  Invoke-BlindTool "$jdk/jar$ext" @('--update','--file',"$BuildDir/base.apk",'-C',$dex,'classes.dex')
  Invoke-BlindTool "$bt/zipalign$ext" @('-f','4',"$BuildDir/base.apk","$BuildDir/aligned.apk")
  Invoke-BlindTool "$jdk/java$ext" @('-jar',"$bt/lib/apksigner.jar",'sign','--ks',$signer,'--ks-key-alias','blindqa',
    '--ks-pass','pass:android','--v4-signing-enabled','false','--out',$File,"$BuildDir/aligned.apk")
}

function Assert-BlindFixture([string]$File, [string]$Package) {
  $verify = @(Invoke-BlindTool "$jdk/java$ext" @('-jar',"$bt/lib/apksigner.jar",'verify','--verbose','--print-certs',$File))
  $cert = (Invoke-BlindTool "$jdk/keytool$ext" @('-exportcert','-rfc','-alias','blindqa','-keystore',$signer,'-storepass','android')) -join ''
  if ($cert -cnotmatch '-----BEGIN CERTIFICATE-----([a-zA-Z0-9+/=]+)-----END CERTIFICATE-----') {
    throw 'Cannot identify the temporary fixture signer.'
  }
  $sha = [Security.Cryptography.SHA256]::Create()
  try {
    $fingerprint = [BitConverter]::ToString($sha.ComputeHash([Convert]::FromBase64String($Matches[1]))).Replace('-','')
  } finally { $sha.Dispose() }
  Assert-BlindSigner $verify $fingerprint
  Invoke-BlindTool "$bt/zipalign$ext" @('-c','4',$File)
  $info = @(Invoke-BlindTool "$bt/aapt2$ext" @('dump','badging',$File))
  if (!($info -cmatch ("^package: name='" + [regex]::Escape($Package) + "' ")) -or
      $info -match '^uses-permission|^launchable-activity|^application-debuggable') {
    throw "Unexpected package, permissions or visible launcher in $File"
  }
}

if ($device) {
  $release = (Resolve-Path -LiteralPath $ReleaseApk).Path
  Assert-BlindRelease $release
  $releaseHash = (Get-FileHash -LiteralPath $release -Algorithm SHA256).Hash
}
foreach ($id in $selected) {
  $package = $packages[$id]
  if ($Mode -ne 'Replay') { $Run = [guid]::NewGuid().ToString('N').Substring(0,24) }
  $folder = Join-Path $base "$id/$Run"
  $work = Join-Path $folder 'build'
  $apk = Join-Path $work "$id.apk"
  if ($Mode -ne 'Replay') {
    if (Test-Path -LiteralPath $folder) { throw 'Run directory already exists.' }
    New-BlindApk $id $work $apk
    Write-Output "Built $apk"
  }
  Assert-BlindFixture $apk $package
  if (!$device) { continue }

  $fixtureHash = (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash
  $options = @('-e','releaseSha256',$releaseHash,'-e','run',$Run,'-e','mode',$Mode.ToLowerInvariant())
  $checker = @('-B',"$PSScriptRoot/check.py",$id,$Mode.ToLowerInvariant(),$folder,$releaseHash,$fixtureHash)
  $expected = @{ frames=@{} }
  if ($Mode -eq 'Replay') {
    $signature = (Get-Content -Raw -LiteralPath "$folder/meta.json" -Encoding utf8 | ConvertFrom-Json).requests
    if ($signature -isnot [string] -or $signature -cnotmatch '\A[a-f0-9]{64}\z') { throw 'Missing request SHA-256.' }
    $answer = @(Invoke-BlindTool $python ($checker + @($signature)))
    if ($answer.Count -ne 1 -or $answer[0] -cnotmatch '\A[A-Za-z0-9_-]{1,18000}\z') { throw 'Invalid replay inputs.' }
    $options += @('-e','answers',$answer[0])
    $expected.requests = $signature
    if ($id -eq 'blind') { $options += @('-e','payloadSha256',$signature) }
    else {
      foreach ($key in Get-BlindIds $Run 3) {
        $expected.frames[$key] = (Get-Content -Raw -LiteralPath "$folder/wire/$key-frame.json" -Encoding utf8 | ConvertFrom-Json).sha256
      }
    }
    $log = Join-Path $folder ('replay-' + [guid]::NewGuid().ToString('N') + '.txt')
  } else {
    $log = Join-Path $folder 'export.txt'
  }

  Assert-BlindEmulator
  $install = @(Invoke-BlindAdb @('install','-r','--no-incremental',$apk))
  if (!($install -cmatch '^Success$')) { throw "Failed to install $package. $install" }
  Assert-BlindEmulator
  Assert-BlindInstalled $package $fixtureHash
  $lines = @(Invoke-BlindAdb (@('shell','am','instrument','-w','-r') + $options + @("$package/.Replay")))
  $lines | Set-Content -LiteralPath $log -Encoding utf8
  Write-Output $lines
  Write-Output "Log $log"
  Assert-BlindEmulator
  Assert-BlindInstalled $package $fixtureHash
  Assert-BlindResult $id $Mode $Run $lines $expected
  if ($Mode -eq 'Export') {
    $signature = @($lines -cmatch '^REQUESTS [a-f0-9]{64}$')[0].Substring(9)
    foreach ($name in 'public','followup','wire') {
      Invoke-BlindAdb @('pull',"/sdcard/Android/data/$package/files/$Run/$name","$folder/$name")
    }
    Invoke-BlindTool $python ($checker + @($signature))
    Write-Output "Run $Run"
    Write-Output "Public prompts in $folder/public"
    Write-Output "Record answers in $folder/responses.json and any requested followups in $folder/followups.json"
  }
}
