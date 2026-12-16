param([switch]$Release)
$ErrorActionPreference = 'Stop'
Set-Location (Join-Path $PSScriptRoot '..')
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" }
if (!$env:JAVA_HOME) { $env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr' }
$bin = "$env:JAVA_HOME\bin"
$bt = "$sdk\build-tools\35.0.0"
$android = "$sdk\platforms\android-35\android.jar"
$out = Join-Path $env:TEMP ('phm-apk-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path "$out\classes","$out\assets","$out\dex" | Out-Null
function Invoke-AndroidBuildStep {
    param([string]$Program)
    & $Program @args
    if ($LASTEXITCODE -ne 0) { throw "$Program failed with $LASTEXITCODE" }
}
if (!(Test-Path frontend/node_modules/.bin/esbuild.cmd)) {
    Invoke-AndroidBuildStep npm.cmd --prefix frontend ci --ignore-scripts --no-audit --no-fund
}
Invoke-AndroidBuildStep npm.cmd --prefix frontend run build
Copy-Item -LiteralPath frontend/index.html,frontend/dist/main.js,frontend/dist/main.css -Destination "$out\assets"
$script = Get-Content -LiteralPath android/network-engine/manage.sh -Raw
[IO.File]::WriteAllText("$out\assets\manage.sh",$script.Replace([string][char]13,''),[Text.UTF8Encoding]::new($false))
Copy-Item -LiteralPath THIRD_PARTY_NOTICES.md,LICENSE -Destination "$out\assets"
Invoke-AndroidBuildStep "$bt\aapt2.exe" compile --dir android/app/res -o "$out\res.zip"
Invoke-AndroidBuildStep "$bt\aapt2.exe" link -I $android --manifest android/app/AndroidManifest.xml -A "$out\assets" -o "$out\base.apk" "$out\res.zip"
$sources = (Get-ChildItem android/app -Filter *.java).FullName
Invoke-AndroidBuildStep "$bin\javac.exe" -encoding UTF-8 --release 11 -classpath $android -d "$out\classes" @sources
Invoke-AndroidBuildStep "$bin\jar.exe" cf "$out\code.jar" -C "$out\classes" .
Invoke-AndroidBuildStep "$bt\d8.bat" --lib $android --min-api 29 --output "$out\dex" "$out\code.jar"
Invoke-AndroidBuildStep "$bin\jar.exe" uf "$out\base.apk" -C "$out\dex" classes.dex
Invoke-AndroidBuildStep "$bt\zipalign.exe" -f 4 "$out\base.apk" "$out\aligned.apk"
$apk = "$env:LOCALAPPDATA\PocketHotspotManager\PocketHotspot.apk"
New-Item -ItemType Directory -Force (Split-Path $apk) | Out-Null
if ($Release) {
    if (!$env:PHM_KEYSTORE -or !$env:PHM_KEY_PASSWORD -or !$env:PHM_KEY_ALIAS) { throw "Set the release signing variables first." }
    $apk = "$env:LOCALAPPDATA\PocketHotspotManager\PocketHotspot-release.apk"
    Invoke-AndroidBuildStep "$bt\apksigner.bat" sign --ks $env:PHM_KEYSTORE --ks-key-alias $env:PHM_KEY_ALIAS --ks-pass env:PHM_KEY_PASSWORD --key-pass env:PHM_KEY_PASSWORD --out $apk "$out\aligned.apk"
} else {
    $debugKey = "$env:USERPROFILE\.android\debug.keystore"
    if (!(Test-Path -LiteralPath $debugKey)) {
        New-Item -ItemType Directory -Force (Split-Path $debugKey) | Out-Null
        Invoke-AndroidBuildStep "$bin\keytool.exe" -genkeypair -keystore $debugKey -storepass android -keypass android -alias androiddebugkey -keyalg RSA -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
    }
    Invoke-AndroidBuildStep "$bt\apksigner.bat" sign --ks "$env:USERPROFILE\.android\debug.keystore" --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android --out $apk "$out\aligned.apk"
}
Invoke-AndroidBuildStep "$bt\apksigner.bat" verify $apk
Write-Output $apk
