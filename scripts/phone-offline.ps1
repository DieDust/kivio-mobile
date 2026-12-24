param([Parameter(Mandatory)][string]$Cache, [switch]$WithEmulator)
$ErrorActionPreference = 'Stop'
New-Item -ItemType Directory -Force $Cache | Out-Null
$Cache = (Resolve-Path $Cache).Path
if (!$env:ANDROID_NDK_HOME) { $env:ANDROID_NDK_HOME="$env:ANDROID_HOME\ndk\27.1.12297006" }
$env:PATH="$env:ANDROID_HOME\cmake\3.22.1\bin;$env:PATH"
$source = "$Cache\llama.cpp-b6500"
$module = "$PSScriptRoot\..\modules\kivio-agent"
if (!(Test-Path "$Cache\llama.tar.gz")) {
  curl.exe -fsSL --retry 3 -o "$Cache\llama.tar.gz" 'https://codeload.github.com/ggml-org/llama.cpp/tar.gz/refs/tags/b6500'
}
if ((Get-FileHash "$Cache\llama.tar.gz").Hash -ne 'F2A188B194F25178460EECDA7A7619B34D0B53421588FAA2E6F0287A96674F28') { throw "llama.cpp archive mismatch" }
if (!(Test-Path "$source\CMakeLists.txt")) { tar.exe -xf "$Cache\llama.tar.gz" -C $Cache }
$abis=@('arm64-v8a')
if ($WithEmulator) { $abis+='x86_64' }
foreach ($abi in $abis) {
  $build = "$Cache\$abi"
  cmake.exe -S "$module\offline" -B $build -G Ninja "-DCMAKE_TOOLCHAIN_FILE=$env:ANDROID_NDK_HOME\build\cmake\android.toolchain.cmake" "-DANDROID_ABI=$abi" -DANDROID_PLATFORM=android-24 -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release "-DLLAMA_SOURCE=$source"
  if ($LASTEXITCODE) {throw 'CMake configure failed'}
  cmake.exe --build $build --target kivio_local -j 7
  if ($LASTEXITCODE) {throw 'CMake build failed'}
  $out = "$module\android\src\main\jniLibs\$abi"
  New-Item -ItemType Directory -Force $out | Out-Null
  Copy-Item -LiteralPath "$build\libkivio_local.so" -Destination $out
}
