#requires -Version 7.0
[CmdletBinding(DefaultParameterSetName='Build')]
param(
  [Parameter(ParameterSetName='Build')][switch]$BuildOnly,
  [Parameter(ParameterSetName='Run')][string]$Serial,
  [Parameter(ParameterSetName='Run')][string]$ReleaseApk,
  [ValidateSet('all','launch','entry','detour','contacts','posts','wake')][string]$Suite='all'
)
$ErrorActionPreference = 'Stop'
$runTests = $PSCmdlet.ParameterSetName -eq 'Run'
if ($runTests -and ($Serial -cnotmatch '\Aemulator-[1-9][0-9]{3,4}\z' -or !$ReleaseApk)) {
  throw 'Provide both -Serial emulator-PORT and -ReleaseApk for a dedicated QA emulator.'
}
$sdk = $env:ANDROID_HOME
if (!$sdk) { $sdk = $env:ANDROID_SDK_ROOT }
if (!$env:JAVA_HOME -or !$sdk) { throw 'Set JAVA_HOME and ANDROID_HOME first.' }
$jdk = Join-Path $env:JAVA_HOME 'bin'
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
$ext = if ($IsWindows) { '.exe' } else { '' }
$adb = "$sdk/platform-tools/adb$ext"
$releasePackage = 'app.kivio.mobile.local'
$cases = @(
  @{ Id='entry'; Package='app.kivio.qa62.entry'; Activity='EntryActivity'; Pass='QA62 ENTRY PASS' }
  @{ Id='detour'; Package='app.kivio.qa62.detour'; Activity='DetourActivity'; Pass='QA62 DETOUR PASS' }
  @{ Id='contacts'; Package='app.kivio.qa62.fixture'; Activity='FixtureActivity'; Pass='QA62 PASS' }
  @{ Id='posts'; Package='app.kivio.qa62.posts'; Activity='PostsActivity'; Pass='QA62 POSTS PASS' }
  @{ Id='wake'; Package='app.kivio.qa62.wake'; Activity='WakeActivity'; Pass='QA62 WAKE PASS' }
) | Where-Object { $Suite -eq 'all' -or $_.Id -eq $Suite }

function Invoke-WindowTool([string]$Program, [string[]]$Arguments) {
  & $Program @Arguments
  if ($LASTEXITCODE -ne 0) { throw "$Program failed with exit code $LASTEXITCODE" }
}
function Invoke-WindowAdb([string[]]$Arguments) {
  if (!$runTests -or !$Serial) { throw 'A QA emulator was not selected.' }
  Invoke-WindowTool $adb (@('-s',$Serial) + $Arguments)
}
function Assert-WindowEmulator {
  if ((Invoke-WindowAdb @('shell','getprop','ro.hardware')) -cne 'ranchu' -or
      [int](Invoke-WindowAdb @('shell','getprop','ro.build.version.sdk')) -lt 34) {
    throw 'Only a dedicated API 34+ ranchu emulator is supported.'
  }
  $path = @(Invoke-WindowAdb @('shell','pm','path',$releasePackage))
  if ($path.Count -ne 1 -or $path[0] -cnotmatch '\Apackage:(/data/app/[a-zA-Z0-9_.=/~+-]+/base\.apk)\z') {
    throw "Expected an installed single release APK for $releasePackage."
  }
  $digest = (Invoke-WindowAdb @('shell','sha256sum',$Matches[1])) -split '\s+'
  if ($digest[0] -ne $releaseHash) { throw 'Installed APK differs from -ReleaseApk.' }
}
function Assert-WindowResult([string[]]$Lines,[string]$Pass) {
  $marks = @($Lines -cmatch ('^' + [regex]::Escape($Pass) + ': [1-9][0-9]* '))
  $codes = @($Lines -cmatch '^INSTRUMENTATION_CODE:')
  if ($marks.Count -ne 1 -or $codes.Count -ne 1 -or $codes[0] -cne 'INSTRUMENTATION_CODE: -1' -or
      $Lines -match '^(FAIL |QA62 (?:ENTRY |DETOUR |WAKE |POSTS )?FAIL|INSTRUMENTATION_FAILED)') {
    throw "Missing or contradictory result for $Pass."
  }
  if ($Pass -ceq 'QA62 DETOUR PASS' -and
      (@($Lines -cmatch '^Verified release SHA-256$').Count -ne 1 -or @($Lines -cmatch '^OK ').Count -ne 4)) {
    throw 'Expected the release hash check and all four detour cases.'
  }
}

# A fixture can load a subset of the release DEX without ever starting the
# React root. Check the real launcher after initialization, including Link.
function Assert-WindowLaunch {
  $component = (Invoke-WindowAdb @('shell','cmd','package','resolve-activity','--brief',
    '-a','android.intent.action.MAIN','-c','android.intent.category.LAUNCHER','-p',$releasePackage) |
    Select-Object -Last 1).Trim()
  if ($component -cne "$releasePackage/.MainActivity") { throw 'Unexpected release launcher.' }
  $result = Invoke-WindowAdb @('shell','am','start','-S','-W','-a','android.intent.action.MAIN',
    '-c','android.intent.category.LAUNCHER','-n',$component)
  if (!($result -match '^Status: ok')) { throw 'Release launcher failed to start.' }
  $process = (Invoke-WindowAdb @('shell','pidof','-s',$releasePackage) | Select-Object -First 1)
  if ($process -notmatch '^[1-9][0-9]*$') { throw 'No release process.' }
  $packagePattern = [regex]::Escape($releasePackage)
  $focus = "mCurrentFocus=.*$packagePattern/($packagePattern)?\.MainActivity\b"
  $ready = $false
  try {
    Start-Sleep -Seconds 3
    for ($pass = 0; $pass -lt 4; $pass++) {
      if ((Invoke-WindowAdb @('shell','pidof','-s',$releasePackage)) -ne $process -or
          !(Invoke-WindowAdb @('shell','dumpsys','window') | Select-String $focus)) {
        throw 'Release launcher exited or lost focus during initialization. Check the Android crash buffer.'
      }
      # Some Android builds discard /dev/tty dumps. Never print the tree,
      # and remove the dedicated emulator's temporary file even on failure.
      $dump = '/data/local/tmp/kivio-launch-' + [guid]::NewGuid().ToString('N') + '.xml'
      try {
        $status = Invoke-WindowAdb @('shell','uiautomator','dump','--compressed',$dump)
        if (!($status -match 'dumped to:')) { continue }
        [xml]$doc = (Invoke-WindowAdb @('shell','cat',$dump)) -join ''
      } finally {
        Invoke-WindowAdb @('shell','rm','-f',$dump)
      }
      $actions = $doc.SelectNodes("//node[@package='$releasePackage' and @enabled='true' and (@clickable='true' or @class='android.widget.EditText')]")
      if ($actions.Count -ge 2) { $ready = $true; break }
    }
    if (!$ready) { throw 'Release UI did not become interactive.' }
    Start-Sleep -Seconds 2
    if ((Invoke-WindowAdb @('shell','pidof','-s',$releasePackage)) -ne $process -or
        !(Invoke-WindowAdb @('shell','dumpsys','window') | Select-String $focus)) {
      throw 'Release launcher did not stay open.'
    }
    Write-Output 'LAUNCH PASS: release process, focused activity and interactive UI verified.'
  } finally {
    if (Invoke-WindowAdb @('shell','dumpsys','window') | Select-String $focus) {
      Invoke-WindowAdb @('shell','input','keyevent','HOME')
    }
  }
}

if ($runTests) {
  $apk = (Resolve-Path -LiteralPath $ReleaseApk).Path
  $info = Invoke-WindowTool "$bt/aapt2$ext" @('dump','badging',$apk)
  if (!($info -cmatch "^package: name='app\.kivio\.mobile\.local' ") -or $info -match '^application-debuggable') {
    throw "Expected a non-debuggable release APK for $releasePackage."
  }
  $releaseHash = (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash
  Assert-WindowEmulator
  if ($Suite -in 'all','launch') { Assert-WindowLaunch }
}
if ($Suite -eq 'launch') { return }

# Keep only a disposable QA key here. Never load a production or user signing key.
$base = Join-Path ([IO.Path]::GetTempPath()) 'kivio-android-window-tests'
$output = Join-Path $base ([guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $output -Force | Out-Null
$signer = Join-Path $base 'qa62-only.p12'
if (!(Test-Path -LiteralPath $signer)) {
  Invoke-WindowTool "$jdk/keytool$ext" @('-genkeypair','-alias','qa62','-keyalg','RSA','-keysize','2048',
    '-validity','365','-keystore',$signer,'-storetype','PKCS12','-storepass','android','-dname','CN=Kivio synthetic QA')
}
foreach ($case in $cases) {
  $src = Join-Path $PSScriptRoot $case.Id
  $package = $case.Package
  [xml]$xml = Get-Content -LiteralPath "$src/AndroidManifest.xml" -Raw -Encoding utf8
  $ns = 'http://schemas.android.com/apk/res/android'
  $minApi = $xml.manifest.'uses-sdk'.GetAttribute('minSdkVersion',$ns)
  if ($xml.manifest.package -cne $package -or
      $xml.manifest.instrumentation.GetAttribute('targetPackage',$ns) -cne $package -or
      $xml.manifest.application.activity.GetAttribute('exported',$ns) -cne 'false') {
    throw "Expected a private self-instrumented fixture for $package."
  }
  $work = Join-Path $output $case.Id
  $classes = Join-Path $work 'classes'
  $dex = Join-Path $work 'dex'
  $apk = Join-Path $work "$($case.Id).apk"
  New-Item -ItemType Directory -Path $classes,$dex -Force | Out-Null
  Invoke-WindowTool "$jdk/javac$ext" @('-encoding','UTF-8','--release','11','-classpath',$androidJar,
    '-d',$classes,"$src/Replay.java","$src/$($case.Activity).java")
  $files = @(Get-ChildItem -LiteralPath $classes -Filter '*.class' -File -Recurse | ForEach-Object { $_.FullName })
  Invoke-WindowTool "$jdk/java$ext" (@('-Xmx400m','-cp',"$bt/lib/d8.jar",'com.android.tools.r8.D8',
    '--lib',$androidJar,'--min-api',$minApi,'--output',$dex) + $files)
  Invoke-WindowTool "$bt/aapt2$ext" @('link','-o',"$work/base.apk",'-I',$androidJar,'--manifest',"$src/AndroidManifest.xml")
  Invoke-WindowTool "$jdk/jar$ext" @('--update','--file',"$work/base.apk",'-C',$dex,'classes.dex')
  Invoke-WindowTool "$bt/zipalign$ext" @('-f','4',"$work/base.apk","$work/aligned.apk")
  Invoke-WindowTool "$jdk/java$ext" @('-jar',"$bt/lib/apksigner.jar",'sign','--ks',$signer,'--ks-key-alias','qa62',
    '--ks-pass','pass:android','--v4-signing-enabled','false','--out',$apk,"$work/aligned.apk")
  Invoke-WindowTool "$jdk/java$ext" @('-jar',"$bt/lib/apksigner.jar",'verify',$apk)
  Invoke-WindowTool "$bt/zipalign$ext" @('-c','4',$apk)
  $badging = Invoke-WindowTool "$bt/aapt2$ext" @('dump','badging',$apk)
  if (!($badging -cmatch ("^package: name='" + [regex]::Escape($package) + "' ")) -or
      $badging -match '^uses-permission') { throw "Unexpected package or permission in $apk" }
  Write-Output "Built $apk"
  if (!$runTests) { continue }

  Assert-WindowEmulator
  $install = Invoke-WindowAdb @('install','-r','--no-incremental',$apk)
  if (!($install -cmatch '^Success$')) { throw "Cannot install $package. $install" }
  $instrument = @('shell','am','instrument','-w','-r')
  if ($case.Id -eq 'detour') { $instrument += @('-e','releaseSha256',$releaseHash) }
  $result = @(Invoke-WindowAdb ($instrument + "$package/.Replay"))
  Write-Output $result
  Assert-WindowResult $result $case.Pass
}
