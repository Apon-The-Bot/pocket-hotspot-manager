param([switch]$Phone)
$ErrorActionPreference = 'Stop'
Set-Location (Join-Path $PSScriptRoot '..')
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" }
$jdk = if ($env:JAVA_HOME) { $env:JAVA_HOME } else { 'C:\Program Files\Android\Android Studio\jbr' }
$llvm = "$sdk\ndk\27.1.12297006\toolchains\llvm\prebuilt\windows-x86_64"
$inc = "$llvm\sysroot\usr\include"
$out = Join-Path $env:TEMP 'phm-lavender-build'
New-Item -ItemType Directory -Force $out | Out-Null
function Invoke-CheckedTool {
    param([string]$Program)
    & $Program @args
    if ($LASTEXITCODE -ne 0) { throw "$Program exited with $LASTEXITCODE" }
}
Invoke-CheckedTool "$jdk\bin\javac.exe" -d $out android/network-engine/Inspect.java tests/DiscoveryTest.java
Invoke-CheckedTool "$jdk\bin\java.exe" -ea -cp $out DiscoveryTest
Invoke-CheckedTool "$jdk\bin\javac.exe" -d $out android/app/Policy.java tests/PolicyTest.java
Invoke-CheckedTool "$jdk\bin\java.exe" -ea -cp $out bd.phm.pocket.PolicyTest
Invoke-CheckedTool "$llvm\bin\clang.exe" -target bpfel -O2 -Wall -Werror -I "$inc\aarch64-linux-android" -I $inc -c android/network-engine/meter.c -o "$out\meter.o"
Invoke-CheckedTool "$llvm\bin\clang.exe" -target wasm32 -ffreestanding -O2 -Wall -Werror -nostdlib '-Wl,--no-entry,--export=run' tests/rates.c -o "$out\rates.wasm"
Invoke-CheckedTool node -e "const code=new WebAssembly.Instance(new WebAssembly.Module(require('fs').readFileSync(process.argv[1]))).exports.run(); if(code) throw Error('rates.c line '+code); console.log('Offline meter checks passed')" "$out\rates.wasm"
if ($Phone) {
    $env:PHM_ADB = "$sdk\platform-tools\adb.exe"
    Invoke-CheckedTool "$jdk\bin\java.exe" -cp $out Inspect
}
