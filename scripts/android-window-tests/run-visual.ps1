#requires -Version 7.0
[CmdletBinding(DefaultParameterSetName='Build')]
param(
  [Parameter(ParameterSetName='Build')][switch]$BuildOnly,
  [Parameter(ParameterSetName='Run')][string]$Serial,
  [Parameter(ParameterSetName='Run')][string]$ReleaseApk,
  [ValidateSet('all','live','reader','look','badge','locator','frame','hybrid','gap')][string]$Suite='all'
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
$visualScenarios = @('CANVAS','MIXED','RECORDS','NO_TARGET','BLIND')
$lookScenarios = @('GOOD','DENIED','TAP','EXTRA_ACTION','OUTSIDE','GROUP','HISTORY','DUPLICATE',
  'GROUP_LABEL','HISTORY_LABEL','INSTRUCTION','NO_TARGET','NO_FRIENDS')
$badgeScenarios = @('PARENT','NO_TITLE','PLAIN_TITLE','HEADING','NO_TARGET','DARK_NO_TARGET','GROUP_ONLY','HISTORY_ONLY','MISLEADING_BADGE','NO_BADGE','GROUP_BADGE')
$locatorScenarios = @('CHECK_NODELESS','CHECK_PARENT','LOOK_LIGHT','LOOK_DARK','LOOK_PARENT',
    'NO_IMAGES','NO_GRANTS','INVALID_LINE','GROUP_ROW','GROUP_BADGE','OUTSIDE','EXTRA_ACTION','GROUP_SECTION')
$hybridScenarios = @('HEADER_ONLY','NATIVE_OTHER','BAR_SECOND','DARK_NEIGHBOUR','DARK_SIDE','PARENT_SECOND','GROUP_TRAP','HISTORY_TRAP')
$gapScenarios = @('BADGE_GAP','EMPTY_READING','NULL_READING','BAR_GAP','NO_IMAGES','NO_GRANTS','GROUP_TRAP','HISTORY_TRAP')
$cases = @(
  @{ Id='gap'; Package='app.kivio.qa67.gapvisual'; Pass='GAP PASS'; Scenarios=$gapScenarios }
  @{ Id='hybrid'; Package='app.kivio.qa67.hybridvisual'; Pass='QA67 HYBRIDVISUAL PASS'; Scenarios=$hybridScenarios }
  @{ Id='live'; Package='app.kivio.qa62.livevisual'; Pass='QA62 LIVEVISUAL PASS'; Scenarios=$visualScenarios }
  @{ Id='reader'; Package='app.kivio.qa62.readervisual'; Pass='QA62 READERVISUAL PASS'; Scenarios=$visualScenarios }
  @{ Id='look'; Package='app.kivio.qa62.lookvisual'; Pass='QA62 LOOKVISUAL PASS'; Scenarios=$lookScenarios }
  @{ Id='badge'; Package='app.kivio.qa67.badgevisual'; Pass='QA67 BADGEVISUAL PASS'; Scenarios=$badgeScenarios }
  @{ Id='locator'; Package='app.kivio.qa67.locatorvisual'; Pass='QA67 LOCATORVISUAL PASS'; Scenarios=$locatorScenarios }
  @{ Id='frame'; Package='app.kivio.qa67.framevisual'; Pass='QA67 FRAMEVISUAL PASS'; Scenarios=@('CANVAS','MIXED','BLIND') }
) | Where-Object { $Suite -eq 'all' -or $_.Id -eq $Suite }
function Invoke-VisualTool([string]$Program, [string[]]$Arguments) {
  & $Program @Arguments
  if ($LASTEXITCODE -ne 0) { throw "$Program failed with exit code $LASTEXITCODE" }
}
function Invoke-VisualAdb([string[]]$Arguments) {
  if (!$runTests -or !$Serial) { throw 'A QA emulator was not selected.' }
  Invoke-VisualTool $adb (@('-s',$Serial) + $Arguments)
}
function Assert-VisualEmulator {
  if ((Invoke-VisualAdb @('shell','getprop','ro.hardware')) -cne 'ranchu' -or
      (Invoke-VisualAdb @('shell','getprop','ro.product.cpu.abi')) -cne 'x86_64' -or
      [int](Invoke-VisualAdb @('shell','getprop','ro.build.version.sdk')) -lt 34) {
    throw 'Only a dedicated API 34+ x86_64 ranchu emulator is supported.'
  }
  if ((Invoke-VisualAdb @('shell','settings','get','global','airplane_mode_on')) -cne '1' -or
      (Invoke-VisualAdb @('shell','ip','route')) -or
      !((Invoke-VisualAdb @('shell','dumpsys','connectivity')) -cmatch '^\s*Active default network: none\s*$')) {
    throw 'The visual QA emulator must be offline with airplane mode enabled.'
  }
  if ((Invoke-VisualAdb @('shell','settings','get','secure','enabled_accessibility_services')) -cne 'null') {
    throw 'Use a clean QA emulator with no enabled accessibility services.'
  }
  $focus = @(@(Invoke-VisualAdb @('shell','dumpsys','window')) -cmatch '^\s*mCurrentFocus=')
  if ($focus.Count -ne 1 -or $focus[0] -cnotmatch '\su0 (?:com\.android\.launcher3|app\.kivio\.qa62\.(?:entry|detour|fixture|posts|wake|livevisual|readervisual|lookvisual)|app\.kivio\.qa67\.(?:badgevisual|locatorvisual|framevisual|hybridvisual|gapvisual))/') {
    throw 'Expected the QA launcher or a synthetic fixture in the foreground.'
  }
  $path = @(Invoke-VisualAdb @('shell','pm','path',$releasePackage))
  if ($path.Count -ne 1 -or $path[0] -cnotmatch '\Apackage:(/data/app/[a-zA-Z0-9_.=/~+-]+/base\.apk)\z') {
    throw "Expected an installed single release APK for $releasePackage."
  }
  $digest = (Invoke-VisualAdb @('shell','sha256sum',$Matches[1])) -split '\s+'
  if ($digest[0] -ne $releaseHash) { throw 'Installed APK differs from -ReleaseApk.' }
}

function Assert-ContactVisualResult([string[]]$Lines,[hashtable]$Case) {
  $scenes = $Case.Scenarios
  if ($Case.Id -eq 'gap') {
    if (@($Lines -ceq 'GAP SUMMARY reads=8/8 verified=8/8 failures=0').Count -ne 1 -or
        @($Lines -cmatch '^CONTACT_HIT ').Count -ne 4 -or @($Lines -cmatch '^POINT ').Count -ne 4 -or
        @($Lines -cmatch '^OPENED ').Count -ne 4 -or @($Lines -cmatch '^REJECTED ').Count -ne 4 -or
        @($Lines -cmatch '^NEGATIVE ').Count -ne 4 -or @($Lines -cmatch '^ROWS ').Count -ne 8 -or
        @($Lines -cmatch '^OCR ').Count -ne 8 -or @($Lines -cmatch '^LOSS ').Count -ne 8 -or
        @($Lines -cmatch '^CALLS ').Count -ne 8 -or @($Lines -cmatch '^LEGACY ').Count) {
      throw 'Incomplete gap result'
    }
    foreach ($scene in $scenes) {
      $positive=$scene -in $scenes[0..3]
      $trap=$scene -in $scenes[6..7]
      $touches=[int]$positive
      $bar=[int]($scene -eq 'BAR_GAP')
      $canText=($scene -ne 'NO_GRANTS').ToString().ToLowerInvariant()
      $canLook=($positive -or $trap).ToString().ToLowerInvariant()
      $kept=switch ($scene) { 'EMPTY_READING' {'0'} 'NULL_READING' {'null'} default {'[1-9]\d*'} }
      if(@($Lines -cmatch "^LOSS $scene raw=[1-9]\d* kept=$kept name=(?:removed|natural-gap) suppressed=\d+ text=$canText image=$canLook$").Count -ne 1 -or
         @($Lines -cmatch "^ROWS $scene eligible=$bar$").Count -ne 1 -or
         @($Lines -cmatch "^OCR $scene .+").Count -ne 1){
        throw "Missing real OCR, access state, or row evidence for $scene"
      }
      $calls=@($Lines -cmatch "^CALLS $scene ")
      if($calls.Count -ne 1 -or $calls[0] -cnotmatch "^CALLS $scene check=0 look=([01]) unsafe=0$"){
        throw "Unexpected reading requests for $scene"
      }
      $look=[int]$Matches[1]
      if(($positive -and !$look) -or (!$positive -and !$trap -and $look)){
        throw "Expected direct visual recovery only when authorized for $scene"
      }
      $visual=if($look){' LOOK'}else{''}
      if(@($Lines -cmatch "^OK $scene \(\d+ms\) query=1 unsafe=0 touches=$touches sequence=PASS OCR$visual(?: RESAMPLE)?(?: PASS){2,13}\s*$").Count -ne 1){
        throw "Missing or invalid sequence for $scene"
      }
      $blank=$scene -in 'EMPTY_READING','NULL_READING'
      $hints=if($blank){'0'}else{'[1-9]\d*'}
      if(@($Lines -cmatch "^PAYLOAD $scene LOOK size=\d+x\d+ hints=$hints JPEG$").Count -ne $look -or
         @($Lines -cmatch "^MASK $scene checked rows=[1-9]\d* hidden group and history$").Count -ne [int]($look -and !$blank) -or
         @($Lines -cmatch "^SINGLE $scene identical JPEG$").Count -ne [int]($look -and $blank)){
        throw "Missing image handling evidence for $scene"
      }
      if($positive){
        if(@($Lines -cmatch "^OPENED $scene 青山 verified-title$").Count -ne 1 -or
           @($Lines -cmatch "^REJECTED $scene repaint and windows \d+ -> \d+$").Count -ne 1 -or
           @($Lines -cmatch "^POINT $scene \d+,\d+$").Count -ne 1 -or
           @($Lines -cmatch "^CONTACT_HIT $scene window=\d+ own=true other=false$").Count -ne 1){
          throw "Unverified touch, destination or stale rejection for $scene"
        }
      }elseif(@($Lines -cmatch "^NEGATIVE $scene (?:REVIEW|STOP) no contact or tap$").Count -ne 1){
        throw "Unverified negative for $scene"
      }
    }
    return
  }
  if ($Case.Id -eq 'hybrid') {
    if (@($Lines -ceq 'HYBRID VISUAL SUMMARY friends=6/6 verification=8/8 failures=0').Count -ne 1 -or
        @($Lines -cmatch '^CONTACT_HIT ').Count -ne 5 -or @($Lines -cmatch '^POINT ').Count -ne 5 -or
        @($Lines -cmatch '^OPENED ').Count -ne 6 -or @($Lines -cmatch '^REJECTED ').Count -ne 6 -or
        @($Lines -cmatch '^NEGATIVE ').Count -ne 2 -or @($Lines -cmatch '^INDEX ').Count -ne 6 -or
        @($Lines -cmatch '^SEEN ').Count -ne 8) { throw 'Incomplete hybrid result' }
    foreach ($scene in $scenes) {
      if(@($Lines -cmatch "^OK $scene \(\d+ms\) query=1 unsafe=0 sequence=PASS OCR (?:PASS|RESAMPLE)(?: PASS){1,12}\s*$").Count -ne 1){
        throw "Missing or invalid result for $scene"
      }
      $readable=[int]($scene -eq 'NATIVE_OTHER')
      $side=[int]($scene -eq 'DARK_SIDE')
      if(@($Lines -cmatch "^OWNERS $scene full=[1-9]\d* side=$side readable=$readable$").Count -ne 1 -or
         @($Lines -cmatch "^PROBE $scene step=OCR native=$readable$").Count -ne 1 -or
         @($Lines -cmatch "^SEEN $scene row=.+ name=.+ badge=.+$").Count -ne 1){
        throw "Missing native or drawn evidence for $scene"
      }
      $extent=@($Lines -cmatch "^CROP $scene ")
      if($extent.Count -ne 1 -or $extent[0] -cnotmatch "^CROP $scene top=(\d+) bottom=(\d+) subject=(\d+)\.\.(\d+) rows=\d+$" -or
          [int]$Matches[1] -gt [int]$Matches[3] -or [int]$Matches[2] -lt [int]$Matches[4] -or
          [int]$Matches[3] -ge [int]$Matches[4]){throw "Subject outside the crop in $scene"}
      if($scene -in $scenes[0..5]){
        $expected = if($scene -eq 'PARENT_SECOND'){'parent'}else{'pixels'}
        $title = if($scene -in 'DARK_NEIGHBOUR','DARK_SIDE'){'Ne₇晴川'}else{'A₃松石'}
        if(@($Lines -cmatch "^OPENED $scene $expected $title title-only$").Count -ne 1 -or
           @($Lines -cmatch "^INDEX $scene \d+$").Count -ne 1 -or
           @($Lines -cmatch "^REJECTED $scene repaint and windows \d+ -> \d+$").Count -ne 1){
          throw "Unverified opening or stale target for $scene"
        }
        if($expected -eq 'pixels' -and (@($Lines -cmatch "^POINT $scene \d+,\d+$").Count -ne 1 -or
            @($Lines -cmatch "^CONTACT_HIT $scene window=\d+ own=true other=false$").Count -ne 1)){
          throw "Unverified synthetic touch for $scene"
        }
      }elseif(@($Lines -cmatch "^NEGATIVE $scene no contact or tap$").Count -ne 1){
        throw "Unverified negative for $scene"
      }
    }
    return
  }
  if ($Case.Id -eq 'badge') {
    if (@($Lines -cmatch '^CONTACT_HIT ').Count -ne 2 -or
        @($Lines -cmatch '^BADGE VISUAL SUMMARY friends=6/6 verification=11/11 failures=0$').Count -ne 1 -or
        @($Lines -cmatch '^REJECTED ').Count -ne 6 -or
        @($Lines -cmatch '^OPENED ').Count -ne 6 -or
        @($Lines -cmatch '^POINT ').Count -ne 2 -or
        @($Lines -cmatch '^NEGATIVE ').Count -ne 5) {
      throw 'Incomplete badge result'
    }
    foreach ($scene in $scenes) {
      if(@($Lines -cmatch "^OK $scene \(\d+ms\) query=1 unsafe=0 sequence=PASS OCR (?:PASS|RESAMPLE)(?: PASS){1,12}\s*$").Count -ne 1){
        throw "Missing or invalid result for $scene"
      }
      if($scene -in $scenes[0..5]){
        $expected = if($scene -in $scenes[4..5]){'pixels'}else{'parent'}
        if(@($Lines -cmatch "^OPENED $scene $expected .+ title-only$").Count -ne 1 -or
           @($Lines -cmatch "^REJECTED $scene repaint and windows \d+ -> \d+$").Count -ne 1){
          throw "Unverified opening or stale target for $scene"
        }
        if($expected -eq 'pixels' -and (@($Lines -cmatch "^POINT $scene \d+,\d+$").Count -ne 1 -or
            @($Lines -cmatch "^CONTACT_HIT $scene window=\d+ own=true other=false$").Count -ne 1)){
          throw "Unverified synthetic touch for $scene"
        }
      }elseif(@($Lines -cmatch "^NEGATIVE $scene no contact or tap$").Count -ne 1){
        throw "Unverified negative for $scene"
      }
    }
    return
  }
  if ($Case.Id -eq 'locator') {
    if (@($Lines -cmatch '^CONTACT_HIT ').Count -ne 3 -or
        @($Lines -cmatch '^CALLS ').Count -ne $scenes.Count -or
        @($Lines -cmatch '^LOCATOR VISUAL SUMMARY reads=13/13 verification=13/13 failures=0$').Count -ne 1 -or
        @($Lines -cmatch '^REJECTED ').Count -ne 5 -or
        @($Lines -cmatch '^OPENED ').Count -ne 5 -or
        @($Lines -cmatch '^POINT ').Count -ne 3 -or
        @($Lines -cmatch '^NO_OPEN ').Count -ne 8) {
      throw 'Incomplete locator result'
    }
    $total=0
    foreach ($scene in $scenes) {
      $calls=@($Lines -cmatch "^CALLS $scene ")
      if($calls.Count -ne 1 -or $calls[0] -cnotmatch ' check=([01]) look=([01]) unsafe=0$'){
        throw "Missing request counts for $scene"
      }
      $check=[int]$Matches[1]
      $look=[int]$Matches[2]
      $total+=$check+$look
      if(($scene -ne 'GROUP_SECTION' -and $check -ne [int]($scene -ne 'NO_GRANTS')) -or
          ($scene -notin 'INVALID_LINE','GROUP_SECTION' -and $look -ne [int]($scene -notin 'CHECK_NODELESS','CHECK_PARENT','NO_IMAGES','NO_GRANTS')) -or
          $look -gt $check -or
          @($Lines -cmatch "^PAYLOAD $scene CHECK size=[1-9]\d*x[1-9]\d* hints=\d+ text only$").Count -ne $check -or
          @($Lines -cmatch "^MASK $scene checked rows=[1-9]\d* hidden group and history$").Count -ne $look -or
          @($Lines -cmatch "^PAYLOAD $scene LOOK size=[1-9]\d*x[1-9]\d* hints=\d+ masked JPEG$").Count -ne $look){
        throw "Permission or payload mismatch in $scene"
      }
      $path="^OK $scene \(\d+ms\) query=1 unsafe=0 sequence=PASS OCR"
      if($check){$path+='(?: RESAMPLE)* CHECK'}
      if($look){$path+='(?: RESAMPLE)* LOOK'}
      if(@($Lines -cmatch ($path+'(?: RESAMPLE)* PASS(?: PASS){1,12}\s*$')).Count -ne 1){
        throw "Unexpected worker sequence for $scene"
      }
      if($scene -in $scenes[0..4]){
        $expected = if($scene -in 'CHECK_PARENT','LOOK_PARENT'){'parent'}else{'pixels'}
        if(@($Lines -cmatch "^OPENED $scene $expected .+ title-only$").Count -ne 1 -or
            @($Lines -cmatch "^REJECTED $scene repaint and windows \d+ -> \d+$").Count -ne 1){
          throw "Unverified opening or stale target for $scene"
        }
        if($expected -eq 'pixels' -and (@($Lines -cmatch "^POINT $scene \d+,\d+$").Count -ne 1 -or
            @($Lines -cmatch "^CONTACT_HIT $scene window=\d+ own=true other=false$").Count -ne 1)){
          throw "Unverified touch for $scene"
        }
      }elseif(@($Lines -cmatch "^NO_OPEN $scene decision=(?:WAIT|REVIEW|STOP) no tap$").Count -ne 1){
        throw "Unverified negative for $scene"
      }
    }
    if(@($Lines -cmatch '^PAYLOAD ').Count -ne $total){throw 'Unexpected additional payload'}
    return
  }
  if ($Case.Id -eq 'frame') {
    if (@($Lines -ceq 'FRAME VISUAL SUMMARY second=3/3 verification=3/3 failures=0').Count -ne 1) {
      throw 'Incomplete frame result'
    }
    foreach($scene in $scenes){
      $name=if($scene -eq 'BLIND'){'林青山'}else{'青荷'}
      $transport=@($Lines -cmatch "^TRANSPORT $scene ")
      if($transport.Count -ne 1 -or
         $transport[0] -cnotmatch "^TRANSPORT $scene RGBA_8888 (\d+)x(\d+) preview=(\d+)x(\d+) rowBytes=(\d+) writerStride=(\d+) readerStride=(\d+)$" -or
         [int]$Matches[1] -le [int]$Matches[3] -or [int]$Matches[2] -le [int]$Matches[4] -or
         [int]$Matches[1]*4 -ne [int]$Matches[5] -or [int]$Matches[5] -gt [int]$Matches[6] -or
         [int]$Matches[5] -gt [int]$Matches[7]){
        throw "Missing full-resolution RGBA transport for $scene"
      }
      if(@($Lines -ceq "EXACT $scene row=2 name=$name original=verified frames=3 review=required").Count -ne 1 -or
         @($Lines -ceq "INVALIDATION $scene copied=blocked replaced=blocked cleared=blocked inFlight=exact").Count -ne 1 -or
         @($Lines -cmatch "^OK $scene \(\d+ms\) query=1 unsafe=0 sequence=OCR (?:RESAMPLE )?PASS\s*$").Count -ne 1){
        throw "Missing second-row OCR, review, or invalidation evidence for $scene"
      }
    }
    return
  }
}

function Assert-VisualResult([string[]]$Lines,[hashtable]$Case) {
  $marks = @($Lines -cmatch '^(?:QA(?:62|67) |GAP (?:PASS|FAIL))')
  $codes = @($Lines -cmatch '^INSTRUMENTATION_CODE:')
  $checks = [regex]::Escape($Case.Pass) + ': [1-9]\d* checks over [1-9]\d* trees\. No composer or send action\.$'
  if ($marks.Count -ne 1 -or $marks[0] -cnotmatch "^$checks" -or
      $codes.Count -ne 1 -or $codes[0] -cne 'INSTRUMENTATION_CODE: -1' -or
      @($Lines -ceq 'Verified release SHA-256').Count -ne 1 -or
      @($Lines -ceq 'Release MlKitInitProvider attached, native=true').Count -ne 1 -or
      @($Lines -cmatch '^OK ').Count -ne $Case.Scenarios.Count -or
      $Lines -match '\bFAIL(?:ED|URE)?\b|INSTRUMENTATION_(?:FAILED|ABORTED)|Exception\b|Error\b|failures=[1-9]|shortMsg=|Process crashed') {
    throw "Missing or contradictory result for $($Case.Id)."
  }
  if ($Case.Id -in 'badge','locator','frame','hybrid','gap') {
    Assert-ContactVisualResult $Lines $Case
    return
  }
  $summary = switch ($Case.Id) {
    live   { 'LIVE VISUAL SUMMARY friends=3/3 verification=5/5 failures=0' }
    reader { 'READER VISUAL SUMMARY friends=3/3 verification=5/5 failures=0' }
    look   { 'LOOK SUMMARY offline=13/13 verification=13/13 failures=0' }
  }
  if (@($Lines -ceq $summary).Count -ne 1) { throw "Expected $summary." }
  $payloads = @($Lines -cmatch '^PAYLOAD ')
  $bindings = @($Lines -cmatch '^BOUND ')
  if (($Case.Id -eq 'live' -and $bindings.Count -ne 3) -or
      ($Case.Id -eq 'reader' -and @($Lines -ceq 'INVALIDATION changed pixels and changed nodes both rejected').Count -ne 1) -or
      ($Case.Id -eq 'look' -and $payloads.Count -ne 10) -or
      ($Case.Id -ne 'look' -and $payloads.Count)) {
    throw "Incomplete visual evidence for $($Case.Id)."
  }
  foreach ($scene in $Case.Scenarios) {
    $pattern = "^OK $scene \(\d+ms\) query=1 unsafe=0"
    if ($Case.Id -eq 'live' -and $scene -in 'CANVAS','MIXED','BLIND') {
      $bound = @($bindings -cmatch "^BOUND $scene ")
      if ($bound.Count -ne 1 -or $bound[0] -cnotmatch ' 2/2 rows, stale targets rejected, windows (\d+) -> (\d+)$' -or
          $Matches[1] -eq $Matches[2]) { throw "Unverified target or window change in $scene." }
    } elseif ($Case.Id -eq 'reader') {
      $pattern += ' sequence=PASS OCR (?:PASS|RESAMPLE)(?: PASS){1,12}'
    } elseif ($Case.Id -eq 'look') {
      $pattern += ' sequence=PASS OCR'
      if ($scene -notin 'DENIED','NO_TARGET','NO_FRIENDS') {
        $payload = "^PAYLOAD $scene exact JPEG [1-9]\d*x[1-9]\d* regions=2 ocr=(?:[1-9]|[1-3]\d|40) no editor/draft/history$"
        if (@($payloads -cmatch $payload).Count -ne 1) { throw "Invalid cropped image request for $scene." }
        $pattern += ' LOOK(?: (?:RESAMPLE|PASS)){0,9} PASS'
      } else {
        $pattern += ' (?:RESAMPLE|PASS)(?: (?:RESAMPLE|PASS)){0,9} PASS'
      }
    }
    if (@($Lines -cmatch ($pattern + '\s*$')).Count -ne 1) {
      throw "Expected exactly one successful $($Case.Id) result for $scene with a single query and no unsafe actions."
    }
  }
}

if ($runTests) {
  $apk = (Resolve-Path -LiteralPath $ReleaseApk).Path
  Invoke-VisualTool "$jdk/java$ext" @('-jar',"$bt/lib/apksigner.jar",'verify',$apk)
  $info = Invoke-VisualTool "$bt/aapt2$ext" @('dump','badging',$apk)
  if (!($info -cmatch "^package: name='app\.kivio\.mobile\.local' ") -or $info -match '^application-debuggable' -or
      !($info -cmatch "^native-code: .*'x86_64'")) {
    throw "Expected a non-debuggable x86_64 release APK for $releasePackage."
  }
  $archive = [IO.Compression.ZipFile]::OpenRead($apk)
  try {
    if (!$archive.GetEntry('lib/x86_64/libmlkit_google_ocr_pipeline.so') -or
        !($archive.Entries.FullName -cmatch '^assets/mlkit-google-ocr-models/.+/Hani_ctc/optical/conv_model\.fb$')) {
      throw 'Expected the bundled Chinese ML Kit recognizer in the QA release.'
    }
  } finally { $archive.Dispose() }
  $releaseHash = (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash
  Assert-VisualEmulator
}

# Keep only a disposable QA key here. Never load a production or user signing key.
$base = Join-Path ([IO.Path]::GetTempPath()) 'kivio-android-window-tests'
$output = Join-Path $base ([guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $output -Force | Out-Null
$signer = Join-Path $base 'qa62-only.p12'
if (!(Test-Path -LiteralPath $signer)) {
  Invoke-VisualTool "$jdk/keytool$ext" @('-genkeypair','-alias','qa62','-keyalg','RSA','-keysize','2048',
    '-validity','365','-keystore',$signer,'-storetype','PKCS12','-storepass','android','-dname','CN=Kivio synthetic QA')
}
foreach ($case in $cases) {
  $src = Join-Path $PSScriptRoot "$($case.Id)-visual"
  $package = $case.Package
  [xml]$xml = Get-Content -LiteralPath "$src/AndroidManifest.xml" -Raw -Encoding utf8
  $ns = 'http://schemas.android.com/apk/res/android'
  $minApi = $xml.manifest.'uses-sdk'.GetAttribute('minSdkVersion',$ns)
  if ($xml.SelectNodes('/manifest/*[starts-with(name(),"uses-permission")]').Count -ne 0 -or
      $xml.SelectNodes('/manifest/instrumentation').Count -ne 1 -or
      $xml.manifest.instrumentation.GetAttribute('name',$ns) -cne '.Replay' -or
      $xml.SelectNodes('/manifest/application/*[self::activity or self::service]').Count -ne 2 -or
      $xml.SelectNodes('/manifest/application/*[self::receiver or self::provider or self::activity-alias]').Count -ne 0 -or
      $xml.manifest.application.service.GetAttribute('exported',$ns) -cne 'false' -or
      $xml.manifest.application.GetAttribute('allowBackup',$ns) -cne 'false' -or
      $xml.manifest.package -cne $package -or
      $xml.manifest.instrumentation.GetAttribute('targetPackage',$ns) -cne $package -or
      $xml.manifest.application.activity.GetAttribute('exported',$ns) -cne 'false') {
    throw "Expected a private self-instrumented fixture for $package."
  }
  $work = Join-Path $output $case.Id
  $classes = Join-Path $work 'classes'
  $dex = Join-Path $work 'dex'
  $apk = Join-Path $work "$($case.Id).apk"
  New-Item -ItemType Directory -Path $classes,$dex -Force | Out-Null
  Invoke-VisualTool "$jdk/javac$ext" @('-encoding','UTF-8','--release','11','-classpath',$androidJar,
    '-d',$classes,"$src/Replay.java","$src/VisualActivity.java")
  $files = @(Get-ChildItem -LiteralPath $classes -Filter '*.class' -File -Recurse | ForEach-Object { $_.FullName })
  Invoke-VisualTool "$jdk/java$ext" (@('-Xmx400m','-cp',"$bt/lib/d8.jar",'com.android.tools.r8.D8',
    '--lib',$androidJar,'--min-api',$minApi,'--output',$dex) + $files)
  Invoke-VisualTool "$bt/aapt2$ext" @('link','-o',"$work/base.apk",'-I',$androidJar,'--manifest',"$src/AndroidManifest.xml")
  Invoke-VisualTool "$jdk/jar$ext" @('--update','--file',"$work/base.apk",'-C',$dex,'classes.dex')
  Invoke-VisualTool "$bt/zipalign$ext" @('-f','4',"$work/base.apk","$work/aligned.apk")
  Invoke-VisualTool "$jdk/java$ext" @('-jar',"$bt/lib/apksigner.jar",'sign','--ks',$signer,'--ks-key-alias','qa62',
    '--ks-pass','pass:android','--v4-signing-enabled','false','--out',$apk,"$work/aligned.apk")
  Invoke-VisualTool "$jdk/java$ext" @('-jar',"$bt/lib/apksigner.jar",'verify',$apk)
  Invoke-VisualTool "$bt/zipalign$ext" @('-c','4',$apk)
  $badging = Invoke-VisualTool "$bt/aapt2$ext" @('dump','badging',$apk)
  if (!($badging -cmatch ("^package: name='" + [regex]::Escape($package) + "' ")) -or
      $badging -match '^uses-permission') { throw "Unexpected package or permission in $apk" }
  Write-Output "Built $apk"
  if (!$runTests) { continue }

  Assert-VisualEmulator
  $install = Invoke-VisualAdb @('install','-r','--no-incremental',$apk)
  if (!($install -cmatch '^Success$')) { throw "Cannot install $package. $install" }
  Assert-VisualEmulator
  $result = @(Invoke-VisualAdb @('shell','am','instrument','-w','-r','-e','releaseSha256',$releaseHash,"$package/.Replay"))
  Write-Output $result
  Assert-VisualResult $result $case
  Assert-VisualEmulator
}
