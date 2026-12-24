#requires -Version 7.0
[CmdletBinding(DefaultParameterSetName='Build')]
param(
    [Parameter(ParameterSetName='Build')][switch]$BuildOnly,
    [Parameter(ParameterSetName='Check')][switch]$SelfTest,
    [Parameter(ParameterSetName='Run')][string]$Serial,
    [Parameter(ParameterSetName='Run')][string]$AvdName,
    [Parameter(ParameterSetName='Run')][string]$ReleaseApk
)
$ErrorActionPreference='Stop'
$run=$PSCmdlet.ParameterSetName -eq 'Run'
$package='app.kivio.qa72.receipts'
$product='app.kivio.mobile.local'
$cases=[ordered]@{
    BEFORE=0; UNCHANGED=0; CLEARED=0; INCOMING=0; LEFT_AND_OTHER=0; GROUP_TITLE=0
    RIGHT=1; STABLE=1; WRAPPED_TEXT=1; DARK=1; LATIN=1; SOFT_WRAP=1
    OLD_DRAFT=1; OLD_STILL=1; OLD_NEW=2; FAILED=0
    QQ_OLD_DRAFT=1; QQ_CLEARED=1; QQ_CLEARED_AGAIN=1; QQ_NEW=2; QQ_STABLE=2; QQ_ICON_FAILED=0
}
$wideCases=[ordered]@{MIXED_DRAFT=0; MIXED_INCOMING=0; MIXED_UNKNOWN=0; MIXED_RIGHT=1; MIXED_STABLE=1; MIXED_ICON_FAILED=0}
$failures=@('FAILED','QQ_ICON_FAILED','MIXED_ICON_FAILED')
$deltas=@('BEFORE UNCHANGED 0','BEFORE CLEARED 0','BEFORE INCOMING 0','BEFORE RIGHT 1',
    'RIGHT STABLE 0','OLD_DRAFT OLD_STILL 0','OLD_DRAFT OLD_NEW 1',
    'QQ_OLD_DRAFT QQ_CLEARED 0','QQ_CLEARED QQ_CLEARED_AGAIN 0','QQ_OLD_DRAFT QQ_NEW 1','QQ_NEW QQ_STABLE 0')
$states=@('BEFORE UNCHANGED CLEARED confirmed=false blocked=false',
    'BEFORE INCOMING LEFT_AND_OTHER confirmed=false blocked=false',
    'OLD_DRAFT OLD_STILL OLD_NEW confirmed=false blocked=false',
    'BEFORE RIGHT FAILED confirmed=false blocked=true',
    'BEFORE RIGHT STABLE confirmed=true blocked=false',
    'QQ_OLD_DRAFT QQ_CLEARED QQ_CLEARED_AGAIN confirmed=false blocked=false',
    'QQ_OLD_DRAFT QQ_NEW QQ_STABLE confirmed=true blocked=false',
    'QQ_OLD_DRAFT QQ_NEW QQ_ICON_FAILED confirmed=false blocked=true',
    'QQ_OLD_DRAFT QQ_CLEARED QQ_NEW QQ_STABLE confirmed=true blocked=false')
$pass="QA72 RECEIPTS PASS reads=$($cases.Count) deltas=$($deltas.Count) sequences=$($states.Count) touches=0 sends=0"
$wideStates=@('MIXED_DRAFT MIXED_INCOMING MIXED_UNKNOWN confirmed=false blocked=false',
    'MIXED_UNKNOWN MIXED_RIGHT MIXED_STABLE confirmed=false blocked=false',
    'MIXED_DRAFT MIXED_RIGHT MIXED_STABLE confirmed=true blocked=false',
    'MIXED_DRAFT MIXED_RIGHT MIXED_ICON_FAILED confirmed=false blocked=true')
$widePass="WIDE PASS reads=$($wideCases.Count) sequences=$($wideStates.Count)"
function Assert-ReceiptResult([string[]]$Lines,[string]$Digest,[string]$Build){
    if($Digest -cnotmatch '^[0-9a-f]{64}$' -or $Build -cnotmatch '^[1-9]\d*$' -or
       @($Lines -ceq "$product installed build $Build").Count -ne 1 -or
       @($Lines -cmatch '^app\.kivio\.mobile\.local installed build ').Count -ne 1 -or
       @($Lines -ceq "Verified release SHA-256 $Digest").Count -ne 1 -or
       @($Lines -ceq 'Release MlKitInitProvider attached, native=true').Count -ne 1 -or
       @($Lines -cmatch '^INSTRUMENTATION_CODE:').Count -ne 1 -or
       @($Lines -ceq 'INSTRUMENTATION_CODE: -1').Count -ne 1 -or
       @($Lines -ceq $pass).Count -ne 1 -or @($Lines -cmatch '^QA72 RECEIPTS PASS ').Count -ne 1 -or
       @($Lines -cmatch '^OK ').Count -ne $cases.Count -or @($Lines -cmatch '^DELTA ').Count -ne $deltas.Count -or
       @($Lines -cmatch '^STATE ').Count -ne $states.Count -or
       @($Lines -ceq $widePass).Count -ne 1 -or @($Lines -cmatch '^WIDE PASS ').Count -ne 1 -or
       @($Lines -cmatch '^WIDE OK ').Count -ne $wideCases.Count -or @($Lines -cmatch '^WIDE STATE ').Count -ne $wideStates.Count -or
       $Lines -match '^FAIL |QA72 RECEIPTS FAIL|INSTRUMENTATION_(?:FAILED|ABORTED)|Exception\b|Error\b|shortMsg=|Process crashed'){
        throw 'Missing proof or instrumentation failure.'
    }
    foreach($scene in ($cases+$wideCases).Keys){
        $blocked=($scene -cin $failures).ToString().ToLowerInvariant()
        $label=if($wideCases.Contains($scene)){'WIDE OK'}else{'OK'}
        if(@($Lines -cmatch "^$label $scene matches=$(($cases+$wideCases)[$scene]) blocked=$blocked ms=\d+$").Count -ne 1){
            throw "Unexpected OCR count or failure state for $scene"
        }
    }
    foreach($delta in $deltas){
        if(@($Lines -ceq "DELTA $delta").Count -ne 1){throw "Missing comparison $delta"}
    }
    foreach($state in $states){
        if(@($Lines -ceq "STATE $state").Count -ne 1){throw "Missing state transition $state"}
    }
    foreach($state in $wideStates){
        if(@($Lines -ceq "WIDE STATE $state").Count -ne 1){throw "Missing wide transition $state"}
    }
}
if($SelfTest){
    $hash='a'*64
    $lines=@('app.kivio.mobile.local installed build 1',"Verified release SHA-256 $hash",
      'Release MlKitInitProvider attached, native=true')
    foreach($scene in ($cases+$wideCases).Keys){
        $blocked=($scene -cin $failures).ToString().ToLowerInvariant()
        $label=if($wideCases.Contains($scene)){'WIDE OK'}else{'OK'}
        $lines+="$label $scene matches=$(($cases+$wideCases)[$scene]) blocked=$blocked ms=10"
    }
    $lines+=@($deltas|ForEach-Object{"DELTA $_"})
    $lines+=@($states|ForEach-Object{"STATE $_"})
    $lines+=@($wideStates|ForEach-Object{"WIDE STATE $_"})
    $lines+=@($widePass,$pass,'INSTRUMENTATION_CODE: -1')
    Assert-ReceiptResult $lines $hash '1'
    foreach($needle in 'matches=2','blocked=true','DELTA BEFORE RIGHT 1','touches=0','OK INCOMING',
        'confirmed=true','release SHA-256','INSTRUMENTATION_CODE: -1','installed build 1',
        'OK QQ_ICON_FAILED matches=0 blocked=true','STATE QQ_OLD_DRAFT QQ_NEW QQ_ICON_FAILED',
        'STATE QQ_OLD_DRAFT QQ_NEW QQ_STABLE','DELTA QQ_OLD_DRAFT QQ_NEW 1',
        'STATE QQ_OLD_DRAFT QQ_CLEARED QQ_NEW QQ_STABLE','sequences=9','WIDE PASS reads=6',
        'WIDE OK MIXED_UNKNOWN matches=0','WIDE OK MIXED_INCOMING matches=0','WIDE OK MIXED_RIGHT matches=1',
        'WIDE STATE MIXED_DRAFT MIXED_RIGHT MIXED_ICON_FAILED','WIDE STATE MIXED_DRAFT MIXED_RIGHT MIXED_STABLE',
        'WIDE STATE MIXED_UNKNOWN MIXED_RIGHT MIXED_STABLE'){
        $rejected=$false
        try{Assert-ReceiptResult ($lines -creplace [Regex]::Escape($needle),'incorrect') $hash '1'}catch{$rejected=$true}
        if(!$rejected){throw "Accepted broken proof for $needle"}
    }
    Write-Output 'Host log checks passed. No product, emulator or model used.'
    return
}
if($run -and ($Serial -cnotmatch '^emulator-[1-9][0-9]{3,4}$' -or $AvdName -cnotmatch '^[A-Za-z0-9_.-]+$' -or !$ReleaseApk)){
    throw 'Supply -Serial emulator-PORT, -AvdName and -ReleaseApk for an isolated QA emulator.'
}
$sdk=if($env:ANDROID_HOME){$env:ANDROID_HOME}else{$env:ANDROID_SDK_ROOT}
if(!$sdk -or !$env:JAVA_HOME){throw 'Set JAVA_HOME and ANDROID_HOME.'}
$ext=if($IsWindows){'.exe'}else{''}
$jdk=Join-Path $env:JAVA_HOME 'bin'
$platform=Get-ChildItem "$sdk/platforms" -Directory |
    Where-Object {$_.Name -match '^android-(\d+)(?:\.\d+)?$' -and [int]$Matches[1] -ge 34 -and
                 (Test-Path -LiteralPath "$($_.FullName)/android.jar")} |
    Sort-Object {[double]$_.Name.Substring(8)} -Descending | Select-Object -First 1
$tools=Get-ChildItem "$sdk/build-tools" -Directory |
    Where-Object {$_.Name -match '^\d+\.\d+\.\d+$' -and ([version]$_.Name).Major -ge 34} |
    Sort-Object {[version]$_.Name} -Descending | Select-Object -First 1
if(!$platform -or !$tools){throw 'Android SDK platform and build-tools 34 or newer required.'}
$androidJar="$($platform.FullName)/android.jar"
$bt=$tools.FullName
function Invoke-ReceiptTool([string]$Program,[string[]]$Arguments){
    & $Program @Arguments
    if($LASTEXITCODE -ne 0){throw "$Program failed ($LASTEXITCODE)."}
}
function Invoke-ReceiptAdb([string[]]$Arguments){
    if(!$run -or !$Serial){throw 'No QA emulator was selected.'}
    Invoke-ReceiptTool "$sdk/platform-tools/adb$ext" (@('-s',$Serial)+$Arguments)
}
function Assert-InstalledHash([string]$PackageName,[string]$Expected){
    $paths=@(Invoke-ReceiptAdb @('shell','pm','path',$PackageName))
    if($paths.Count -ne 1 -or $paths[0] -cnotmatch '\Apackage:(/data/app/[a-zA-Z0-9_.=/~+-]+/base\.apk)\z'){
        throw "Expected one installed APK for $PackageName."
    }
    $hash=(Invoke-ReceiptAdb @('shell','sha256sum',$Matches[1])) -split '\s+'
    if($hash[0] -ne $Expected){throw "Unexpected APK digest for $PackageName."}
}
function Assert-ReceiptEmulator {
    if((Invoke-ReceiptAdb @('shell','getprop','ro.boot.qemu.avd_name')) -cne $AvdName -or
       (Invoke-ReceiptAdb @('shell','getprop','ro.hardware')) -cne 'ranchu' -or
       (Invoke-ReceiptAdb @('shell','getprop','ro.product.cpu.abi')) -cne 'x86_64' -or
       [int](Invoke-ReceiptAdb @('shell','getprop','ro.build.version.sdk')) -lt 34){
        throw 'Use the named isolated API 34+ x86_64 emulator.'
    }
    if((Invoke-ReceiptAdb @('shell','settings','get','global','airplane_mode_on')) -cne '1' -or
       (Invoke-ReceiptAdb @('shell','ip','route')) -or
       !((Invoke-ReceiptAdb @('shell','dumpsys','connectivity')) -cmatch '^\s*Active default network: none\s*$') -or
       (Invoke-ReceiptAdb @('shell','settings','get','secure','enabled_accessibility_services')) -cne 'null'){
        throw 'Keep the emulator offline, with airplane mode on and accessibility services disabled.'
    }
    $focus=@(@(Invoke-ReceiptAdb @('shell','dumpsys','window')) -cmatch '^\s*mCurrentFocus=')
    if($focus.Count -ne 1 -or $focus[0] -cnotmatch '\su0 (?:com\.android\.launcher3|app\.kivio\.qa72\.receipts)/'){
        throw 'The QA launcher must be in the foreground.'
    }
    Assert-InstalledHash $product $releaseHash
}
if($run){
    $source=(Resolve-Path -LiteralPath $ReleaseApk).Path
    Invoke-ReceiptTool "$jdk/java$ext" @('-jar',"$bt/lib/apksigner.jar",'verify',$source)
    $manifest=Invoke-ReceiptTool "$bt/aapt2$ext" @('dump','badging',$source)
    $packageInfo=@($manifest -cmatch "^package: name='app\.kivio\.mobile\.local' ")
    if($packageInfo.Count -ne 1 -or $packageInfo[0] -cnotmatch " versionCode='([1-9]\d*)'" -or
       ($manifest -match '^application-debuggable') -or !($manifest -cmatch "^native-code: .*'x86_64'")){
        throw 'Expected a non-debuggable x86_64 Kivio release.'
    }
    $releaseBuild=$Matches[1]
    $releaseHash=(Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash.ToLowerInvariant()
    Assert-ReceiptEmulator
}
[xml]$manifest=Get-Content -Raw -LiteralPath "$PSScriptRoot/AndroidManifest.xml" -Encoding utf8
$ns='http://schemas.android.com/apk/res/android'
if($manifest.manifest.package -cne $package -or
   $manifest.SelectNodes('/manifest/*[starts-with(name(),"uses-permission")]').Count -ne 0 -or
   $manifest.SelectNodes('/manifest/instrumentation').Count -ne 1 -or
   $manifest.manifest.instrumentation.GetAttribute('name',$ns) -cne '.Replay' -or
   $manifest.manifest.instrumentation.GetAttribute('targetPackage',$ns) -cne $package -or
   $manifest.manifest.application.GetAttribute('allowBackup',$ns) -cne 'false' -or
   $manifest.SelectNodes('/manifest/application/*').Count -ne 2 -or
   $manifest.manifest.application.activity.GetAttribute('exported',$ns) -cne 'false' -or
   $manifest.manifest.application.service.GetAttribute('exported',$ns) -cne 'false'){
    throw 'Expected a permission-free private self-instrumented fixture.'
}
$work=Join-Path ([IO.Path]::GetTempPath()) ('kivio-receipts-'+[guid]::NewGuid().ToString('N'))
$classes=Join-Path $work 'classes'
$dex=Join-Path $work 'dex'
$apk=Join-Path $work 'receipts.apk'
$signer=Join-Path $work 'test-only.p12'
New-Item -ItemType Directory -Path $classes,$dex -Force | Out-Null
Invoke-ReceiptTool "$jdk/javac$ext" @('-encoding','UTF-8','--release','11','-classpath',$androidJar,
    '-d',$classes,"$PSScriptRoot/Replay.java","$PSScriptRoot/ReceiptActivity.java")
$files=@(Get-ChildItem -LiteralPath $classes -Filter '*.class' -File -Recurse | ForEach-Object {$_.FullName})
Invoke-ReceiptTool "$jdk/java$ext" (@('-Xmx400m','-cp',"$bt/lib/d8.jar",'com.android.tools.r8.D8',
    '--lib',$androidJar,'--min-api','34','--output',$dex) + $files)
Invoke-ReceiptTool "$bt/aapt2$ext" @('link','-o',"$work/base.apk",'-I',$androidJar,
    '--manifest',"$PSScriptRoot/AndroidManifest.xml")
Invoke-ReceiptTool "$jdk/jar$ext" @('--update','--file',"$work/base.apk",'-C',$dex,'classes.dex')
Invoke-ReceiptTool "$bt/zipalign$ext" @('-f','4',"$work/base.apk","$work/aligned.apk")
try{
    Invoke-ReceiptTool "$jdk/keytool$ext" @('-genkeypair','-alias','receipts','-keyalg','RSA','-keysize','2048',
        '-validity','7','-keystore',$signer,'-storetype','PKCS12','-storepass','android','-dname','CN=Kivio synthetic receipt tests')
    Invoke-ReceiptTool "$jdk/java$ext" @('-jar',"$bt/lib/apksigner.jar",'sign','--ks',$signer,'--ks-key-alias','receipts',
        '--ks-pass','pass:android','--v4-signing-enabled','false','--out',$apk,"$work/aligned.apk")
}finally{
    if(Test-Path -LiteralPath $signer){Remove-Item -LiteralPath $signer}
}
Invoke-ReceiptTool "$jdk/java$ext" @('-jar',"$bt/lib/apksigner.jar",'verify',$apk)
Invoke-ReceiptTool "$bt/zipalign$ext" @('-c','4',$apk)
$info=Invoke-ReceiptTool "$bt/aapt2$ext" @('dump','badging',$apk)
if(!($info -cmatch "^package: name='app\.kivio\.qa72\.receipts' ") -or $info -match '^uses-permission'){
    throw 'Unexpected test package or permissions.'
}
if(!$run){Write-Output "Built $apk"; return}
Assert-ReceiptEmulator
if(Invoke-ReceiptAdb @('shell','pm','list','packages',$package)){
    throw 'Refusing to replace a pre-existing test installation.'
}
$fixtureHash=(Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash.ToLowerInvariant()
$installed=Invoke-ReceiptAdb @('install','--no-incremental',$apk)
if(!($installed -ceq 'Success')){throw 'Test installation failed.'}
try{
    Assert-ReceiptEmulator
    Assert-InstalledHash $package $fixtureHash
    $result=@(Invoke-ReceiptAdb @('shell','am','instrument','-w','-r','-e','releaseSha256',$releaseHash,"$package/.Replay"))
    Write-Output $result
    Assert-ReceiptResult $result $releaseHash $releaseBuild
}finally{
    Assert-ReceiptEmulator
    Assert-InstalledHash $package $fixtureHash
    if(!((Invoke-ReceiptAdb @('uninstall',$package)) -ceq 'Success')){throw 'Test fixture cleanup failed.'}
}
