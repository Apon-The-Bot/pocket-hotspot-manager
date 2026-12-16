# Build Pocket Hotspot Manager on Windows

Use PowerShell, Git, a JDK with Java 11 language support (JDK 17 or 21 recommended), Node.js with npm and the Android SDK. Install SDK Platform 35, Build Tools 35.0.0 and Platform Tools. For native checks install NDK 27.1.12297006. The scripts use ANDROID_HOME and JAVA_HOME, falling back to the default Windows Android SDK and Android Studio JBR paths.

```powershell
git clone https://github.com/Apon-The-Bot/pocket-hotspot-manager.git
Set-Location pocket-hotspot-manager
npm.cmd --prefix frontend ci --ignore-scripts --no-audit --no-fund
./scripts/build-app.ps1
```

The script bundles the dashboard, compiles Java and builds a locally signed APK at `%LOCALAPPDATA%\PocketHotspotManager\PocketHotspot.apk`. It creates the standard development keystore if needed. Never distribute the development key. The build does not install anything on a phone.

For your own release, set PHM_KEYSTORE to a private keystore path, PHM_KEY_ALIAS to its alias and PHM_KEY_PASSWORD to the shared key and store password via a private process environment. Run `./scripts/build-app.ps1 -Release`. Keep the keystore outside the checkout. Future updates require the same key. The release filename is PocketHotspot-release.apk.

## Offline checks and dashboard

With Python 3 and the build prerequisites above, install the browser test dependencies and run the checks from the project root.

```powershell
./scripts/check.ps1
python -B tests/test_backup_boot.py
python -m pip install playwright
python -m playwright install chromium
python -B tests/dashboard.py
```

Use `python -B tests/dashboard.py --screenshots` to regenerate the sample screenshots. The browser fixtures only run in tests.

## Optional hardware tests

`./scripts/check.ps1 -Phone` adds read-only diagnostics on one USB-authorized phone. Keep output private. `./scripts/build-checks.ps1` builds a separate instrumentation package for development-signed builds. Instrumentation stops the target process. Use an isolated test phone with no active rules, a maintenance window and an independent control connection. Never install the test package on a production hotspot.

## Project map

| Path | Purpose |
| --- | --- |
| android/app | Android service, WebView, Soft AP helper, SQLite and policy logic |
| android/network-engine/manage.sh | Managed Wi-Fi filters and counters |
| frontend/src | Offline React dashboard |
| scripts | Build, verification and historical lavender-only research tools |
| tests | JVM, native, Android and browser tests |

For contributions, describe the behavior change and tests run. Keep real client records, signed packages, keys, firmware, backups and device logs out of commits.
