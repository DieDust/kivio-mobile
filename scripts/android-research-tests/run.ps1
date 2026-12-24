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
$package='app.kivio.qa.research'
$product='app.kivio.mobile.local'
$checks=@(
    'JNI prepareResearch research stopResearch isolated cancelled one-shot malformed phone scheduled'
    'PublicQuery Android regex Latin Han operators privacy'
    'ResearchReview Android regex quote prerelease retry scope'
    'PublicDocument stable marker nightly sidebar dependency'
    'Device-first failure retry web-done phone-pending once'
    'Web-first no-repeat independent phone completion once'
    'Cancel before-first and after-first late deliveries suppressed'
)
function Assert-ResearchResult([string[]]$Lines,[string]$ApkHash,[string]$NativeHash){
    $expected=@("OK installed APK $ApkHash","OK installed x86_64 library $NativeHash")
    $expected+=@($checks | ForEach-Object {"OK $_"})
    $expected+=@('RESEARCH PASS','INSTRUMENTATION_CODE: -1')
    $actual=@($Lines -cnotmatch '^(?:INSTRUMENTATION_RESULT: stream=)?\s*$')
    if($ApkHash -cnotmatch '\A[0-9a-f]{64}\z' -or $NativeHash -cnotmatch '\A[0-9a-f]{64}\z' -or
       $actual.Count -ne $expected.Count -or ($actual -join "`n") -cne ($expected -join "`n")){
        throw 'Incomplete or unexpected instrumentation output. Check both digests and all test results.'
    }
}
function Assert-ResearchManifest([xml]$Doc){
    $ns='http://schemas.android.com/apk/res/android'
    $app=$Doc.manifest.application
    if($Doc.manifest.package -cne $package -or
       $Doc.SelectNodes('/manifest/*[starts-with(name(),"uses-permission")]').Count -ne 0 -or
       $Doc.SelectNodes('/manifest/instrumentation').Count -ne 1 -or
       $Doc.manifest.instrumentation.GetAttribute('name',$ns) -cne '.Replay' -or
       $Doc.manifest.instrumentation.GetAttribute('targetPackage',$ns) -cne $package -or
       $Doc.SelectNodes('/manifest/queries/*').Count -ne 1 -or
       $Doc.manifest.queries.package.GetAttribute('name',$ns) -cne $product -or
       $Doc.SelectNodes('/manifest/application').Count -ne 1 -or
       $app.GetAttribute('allowBackup',$ns) -cne 'false' -or
       $app.GetAttribute('usesCleartextTraffic',$ns) -cne 'false' -or
       $app.HasAttribute('name',$ns) -or $app.HasAttribute('debuggable',$ns) -or
       $app.SelectNodes('*').Count -ne 0){
        throw 'Expected a permission-free, self-instrumented test with no components.'
    }
}
$xml=Get-Content -Raw -LiteralPath "$PSScriptRoot/AndroidManifest.xml" -Encoding utf8
Assert-ResearchManifest $xml
if($SelfTest){
    $apkHash='a'*64
    $libHash='b'*64
    $proof=@('INSTRUMENTATION_RESULT: stream=',"OK installed APK $apkHash","OK installed x86_64 library $libHash")
    $proof+=@($checks | ForEach-Object {"OK $_"})
    $proof+=@('RESEARCH PASS','','INSTRUMENTATION_CODE: -1')
    Assert-ResearchResult $proof $apkHash $libHash
    function Assert-Rejected([scriptblock]$Attempt){
        try{& $Attempt}catch{return}
        throw "Invalid test input accepted by $Attempt"
    }
    foreach($row in $proof -cmatch '^OK |^RESEARCH |^INSTRUMENTATION_CODE:'){
        Assert-Rejected {Assert-ResearchResult ($proof -cne $row) $apkHash $libHash}
        Assert-Rejected {Assert-ResearchResult ($proof+$row) $apkHash $libHash}
    }
    Assert-Rejected {Assert-ResearchResult $proof $libHash $libHash}
    Assert-Rejected {Assert-ResearchResult $proof $apkHash $apkHash}
    Assert-Rejected {Assert-ResearchResult ($proof -creplace 'phone-pending','phone-done') $apkHash $libHash}
    Assert-Rejected {Assert-ResearchResult ($proof -creplace 'CODE: -1','CODE: 0') $apkHash $libHash}
    Assert-Rejected {Assert-ResearchResult ($proof+'INSTRUMENTATION_FAILED') $apkHash $libHash}
    Assert-Rejected {Assert-ResearchManifest ($xml.Replace('<queries>','<uses-permission android:name="android.permission.INTERNET"/><queries>'))}
    Assert-Rejected {Assert-ResearchManifest ($xml.Replace("targetPackage=""$package""","targetPackage=""$product"""))}
    Write-Output 'Host checks passed for valid and invalid proofs and manifests. No SDK or device used.'
    return
}
if($run -and ($Serial -cnotmatch '\Aemulator-[1-9][0-9]{3,4}\z' -or $AvdName -cnotmatch '\A[A-Za-z0-9_.-]+\z' -or !$ReleaseApk)){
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
function Invoke-ResearchTool([string]$Program,[string[]]$Arguments){
    & $Program @Arguments
    if($LASTEXITCODE -ne 0){throw "$Program failed ($LASTEXITCODE)."}
}
function Invoke-ResearchAdb([string[]]$Arguments){
    if(!$run -or !$Serial){throw 'No QA emulator was selected.'}
    Invoke-ResearchTool "$sdk/platform-tools/adb$ext" (@('-s',$Serial)+$Arguments)
}
function Assert-InstalledHash([string]$PackageName,[string]$Expected){
    $paths=@(Invoke-ResearchAdb @('shell','pm','path',$PackageName))
    if($paths.Count -ne 1 -or $paths[0] -cnotmatch '\Apackage:(/data/app/[a-zA-Z0-9_.=/~+-]+/base\.apk)\z'){
        throw "Expected one installed APK for $PackageName."
    }
    $hash=(Invoke-ResearchAdb @('shell','sha256sum',$Matches[1])) -split '\s+'
    if($hash[0] -ne $Expected){throw "Unexpected APK digest for $PackageName."}
}
function Assert-ResearchEmulator {
    if((Invoke-ResearchAdb @('shell','getprop','ro.boot.qemu.avd_name')) -cne $AvdName -or
       (Invoke-ResearchAdb @('shell','getprop','ro.hardware')) -cne 'ranchu' -or
       (Invoke-ResearchAdb @('shell','getprop','ro.product.cpu.abi')) -cne 'x86_64' -or
       [int](Invoke-ResearchAdb @('shell','getprop','ro.build.version.sdk')) -lt 34){
        throw 'Use the named isolated API 34+ x86_64 emulator.'
    }
    if((Invoke-ResearchAdb @('shell','settings','get','global','airplane_mode_on')) -cne '1' -or
       (Invoke-ResearchAdb @('shell','ip','route')) -or
       !((Invoke-ResearchAdb @('shell','dumpsys','connectivity')) -cmatch '^\s*Active default network: none\s*$') -or
       (Invoke-ResearchAdb @('shell','settings','get','secure','enabled_accessibility_services')) -cne 'null'){
        throw 'Keep the emulator offline, with airplane mode on and accessibility services disabled.'
    }
}
if($run){
    $source=(Resolve-Path -LiteralPath $ReleaseApk).Path
    Invoke-ResearchTool "$jdk/java$ext" @('-jar',"$bt/lib/apksigner.jar",'verify',$source)
    $manifest=Invoke-ResearchTool "$bt/aapt2$ext" @('dump','badging',$source)
    if(!($manifest -cmatch "^package: name='app\.kivio\.mobile\.local' ") -or
       ($manifest -match '^application-debuggable') -or !($manifest -cmatch "^native-code: .*'x86_64'")){
        throw 'Expected a non-debuggable x86_64 Kivio release.'
    }
    $releaseHash=(Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash.ToLowerInvariant()
    $zip=[IO.Compression.ZipFile]::OpenRead($source)
    try{
        $entries=@($zip.Entries | Where-Object {$_.FullName -ceq 'lib/x86_64/libkivio_phone.so'})
        if($entries.Count -ne 1 -or !$entries[0].Length){throw 'Expected one packaged x86_64 phone library.'}
        $library=$entries[0].Open()
        try{$nativeHash=(Get-FileHash -InputStream $library -Algorithm SHA256).Hash.ToLowerInvariant()}
        finally{$library.Dispose()}
    }finally{$zip.Dispose()}
    Assert-ResearchEmulator
    Assert-InstalledHash $product $releaseHash
}
$work=Join-Path ([IO.Path]::GetTempPath()) ('kivio-research-'+[guid]::NewGuid().ToString('N'))
$classes=Join-Path $work 'classes'
$dex=Join-Path $work 'dex'
$apk=Join-Path $work 'research.apk'
$signer=Join-Path $work 'test-only.p12'
New-Item -ItemType Directory -Path $classes,$dex -Force | Out-Null
Invoke-ResearchTool "$jdk/javac$ext" @('-encoding','UTF-8','--release','11','-classpath',$androidJar,
    '-d',$classes,"$PSScriptRoot/Replay.java","$PSScriptRoot/Flow.java")
$files=@(Get-ChildItem -LiteralPath $classes -Filter '*.class' -File -Recurse | ForEach-Object {$_.FullName})
Invoke-ResearchTool "$jdk/java$ext" (@('-Xmx400m','-cp',"$bt/lib/d8.jar",'com.android.tools.r8.D8',
    '--lib',$androidJar,'--min-api','34','--output',$dex) + $files)
Invoke-ResearchTool "$bt/aapt2$ext" @('link','-o',"$work/base.apk",'-I',$androidJar,
    '--manifest',"$PSScriptRoot/AndroidManifest.xml")
Invoke-ResearchTool "$jdk/jar$ext" @('--update','--file',"$work/base.apk",'-C',$dex,'classes.dex')
Invoke-ResearchTool "$bt/zipalign$ext" @('-f','4',"$work/base.apk","$work/aligned.apk")
try{
    Invoke-ResearchTool "$jdk/keytool$ext" @('-genkeypair','-alias','research','-keyalg','RSA','-keysize','2048',
        '-validity','7','-keystore',$signer,'-storetype','PKCS12','-storepass','android','-dname','CN=Kivio offline research tests')
    Invoke-ResearchTool "$jdk/java$ext" @('-jar',"$bt/lib/apksigner.jar",'sign','--ks',$signer,'--ks-key-alias','research',
        '--ks-pass','pass:android','--v4-signing-enabled','false','--out',$apk,"$work/aligned.apk")
}finally{
    if(Test-Path -LiteralPath $signer){Remove-Item -LiteralPath $signer}
}
Invoke-ResearchTool "$jdk/java$ext" @('-jar',"$bt/lib/apksigner.jar",'verify',$apk)
Invoke-ResearchTool "$bt/zipalign$ext" @('-c','4',$apk)
$info=Invoke-ResearchTool "$bt/aapt2$ext" @('dump','badging',$apk)
if(!($info -cmatch "^package: name='app\.kivio\.qa\.research' ") -or $info -match '^uses-permission'){
    throw 'Unexpected test package or permissions.'
}
$fixtureHash=(Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash.ToLowerInvariant()
if(!$run){Write-Output "Built signed permission-free fixture $apk SHA-256 $fixtureHash";return}

# With a local native build, also compare the ELF before or after AGP's strip step.
# An APK-only checkout still verifies the packaged entry against the loaded library.
$local="$PSScriptRoot/../../modules/kivio-agent/android/src/main/jniLibs/x86_64/libkivio_phone.so"
if((Test-Path -LiteralPath $local) -and (Get-FileHash -LiteralPath $local).Hash -ine $nativeHash){
    $strip=Get-ChildItem -Path "$sdk/ndk/*/toolchains/llvm/prebuilt/*/bin/llvm-strip$ext" -File |
        Sort-Object FullName -Descending | Select-Object -First 1
    if(!$strip){throw 'Install the NDK that produced the release to check its stripped library.'}
    $copy="$work/stripped.so"
    try{
        Invoke-ResearchTool $strip.FullName @('--strip-unneeded','-o',$copy,$local)
        if((Get-FileHash -LiteralPath $copy).Hash -ine $nativeHash){throw 'Local native library differs from the release APK.'}
    }finally{
        if(Test-Path -LiteralPath $copy){Remove-Item -LiteralPath $copy}
    }
}
Assert-ResearchEmulator
Assert-InstalledHash $product $releaseHash
if(Invoke-ResearchAdb @('shell','pm','list','packages',$package)){
    throw 'Refusing to replace a pre-existing test installation.'
}
$installed=Invoke-ResearchAdb @('install','--no-incremental',$apk)
if(!($installed -ceq 'Success')){throw 'Test installation failed.'}
try{
    Assert-ResearchEmulator
    Assert-InstalledHash $product $releaseHash
    Assert-InstalledHash $package $fixtureHash
    $result=@(Invoke-ResearchAdb @('shell','am','instrument','-w','-r','-e','apkSha',$releaseHash,
        '-e','soSha',$nativeHash,"$package/.Replay"))
    Write-Output $result
    Assert-ResearchResult $result $releaseHash $nativeHash
    Assert-InstalledHash $product $releaseHash
}finally{
    Assert-ResearchEmulator
    Assert-InstalledHash $package $fixtureHash
    if(!((Invoke-ResearchAdb @('uninstall',$package)) -ceq 'Success') -or
       (Invoke-ResearchAdb @('shell','pm','list','packages',$package))){
        throw 'Test fixture cleanup failed.'
    }
    Write-Output 'Removed temporary research fixture.'
}
