# Windows Android NDK build. Run from a shell with ANDROID_HOME and Rust installed.
param([switch]$WithEmulator)
$ErrorActionPreference = 'Stop'
if (!$env:ANDROID_NDK_HOME) { $env:ANDROID_NDK_HOME = "$env:ANDROID_HOME\ndk\27.1.12297006" }
$bin = "$env:ANDROID_NDK_HOME\toolchains\llvm\prebuilt\windows-x86_64\bin"
if (!(Test-Path "$bin\clang.exe")) { throw 'Android NDK not found' }
$env:PATH = "$bin;$env:ANDROID_HOME\cmake\3.22.1\bin;$env:PATH"
$env:CARGO_NET_GIT_FETCH_WITH_CLI = 'true'
$module = Join-Path $PSScriptRoot '..\modules\kivio-agent'
if (!$env:CARGO_TARGET_DIR) { $env:CARGO_TARGET_DIR = "$module\rust\target" }

function Build-PhoneLibrary([string]$arch, [string]$abi) {
  $target = "$arch-linux-android"
  $suffix = $target.Replace('-', '_')
  $prefix = 'CARGO_TARGET_' + $suffix.ToUpperInvariant()
  Set-Item "Env:CC_$suffix" "$bin\clang.exe"
  Set-Item "Env:CXX_$suffix" "$bin\clang++.exe"
  Set-Item "Env:CFLAGS_$suffix" "--target=$($target)24"
  Set-Item "Env:CXXFLAGS_$suffix" "--target=$($target)24"
  Set-Item "Env:AR_$suffix" "$bin\llvm-ar.exe"
  Set-Item "Env:$($prefix)_LINKER" "$bin\clang.exe"
  Set-Item "Env:$($prefix)_RUSTFLAGS" "-C link-arg=--target=$($target)24 -C link-arg=-Wl,-z,max-page-size=16384"
  Set-Item "Env:CMAKE_TOOLCHAIN_FILE_$suffix" "$env:ANDROID_NDK_HOME\build\cmake\android.toolchain.cmake"
  Set-Item "Env:CMAKE_GENERATOR_$suffix" 'Ninja'
  $env:ANDROID_ABI = $abi
  $env:ANDROID_PLATFORM = 'android-24'
  cargo build --locked --manifest-path "$module\rust\Cargo.toml" --target $target --release -j 6
  if ($LASTEXITCODE) { throw "Failed to compile $target" }
  $output = "$module\android\src\main\jniLibs\$abi"
  New-Item -ItemType Directory -Force $output | Out-Null
  Copy-Item -LiteralPath "$env:CARGO_TARGET_DIR\$target\release\libkivio_phone.so" -Destination $output
}
Build-PhoneLibrary 'aarch64' 'arm64-v8a'
if ($WithEmulator) { Build-PhoneLibrary 'x86_64' 'x86_64' }
