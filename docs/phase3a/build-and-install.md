# Reproducible Build & Installation Instructions

## 1. Prerequisites

| Tool | Required Version | Notes |
| --- | --- | --- |
| JDK | Java 17 (LTS) | Set `JAVA_HOME` to JDK 17 (e.g., `C:\Program Files\Java\jdk-17.0.20`) |
| Android SDK | Platform `android-36` (`compileSdk = 36`), Build-Tools `35.0.0+` | Configure `sdk.dir` in `local.properties` or `ANDROID_HOME` |
| Python (build host) | Python `3.11` | Must match Chaquopy target runtime `version = "3.11"` (`py -3.11` on Windows or `python3.11` on Linux/macOS) |
| Git | Any modern version | Required to initialize the `vendor/reticle` submodule |

## 2. Clone & Initialize Pinned Submodule

```bash
git clone --recurse-submodules https://github.com/uveer18/reticle-app.git
cd reticle-app
# Or if already cloned:
git submodule update --init --recursive
```

Verify the pinned engine revision:

```bash
git submodule status
# Expected: 9a80ef0ce0fd8e675c2b4c9bbe23e160dca5fd96 vendor/reticle
```

## 3. Configure Local Release Signing

Release builds sign automatically with APK Signature Scheme v2/v3 when local credentials are provided via **either**:

1. A git-ignored `keystore.properties` file at the repository root (see `keystore.properties.example`):
   ```properties
   storeFile=signing/reticle-release.jks
   storePassword=<your-store-password>
   keyAlias=reticle-release
   keyPassword=<your-key-password>
   ```
2. Environment variables: `RETICLE_KEYSTORE_PATH`, `RETICLE_KEYSTORE_PASSWORD`, `RETICLE_KEY_ALIAS`, `RETICLE_KEY_PASSWORD`.

To generate a new local PKCS12 keystore (never commit `signing/` or `keystore.properties`):

```powershell
mkdir signing
& "$env:JAVA_HOME\bin\keytool.exe" -genkeypair -v `
  -keystore signing/reticle-release.jks -storetype PKCS12 `
  -alias reticle-release -keyalg RSA -keysize 4096 -validity 10000
```

If no signing credentials are configured, `assembleRelease` produces an unsigned release APK suitable for CI build checks.

## 4. Build APKs

### Signed Release APK (`arm64-v8a` default, R8 + Resource Shrinking)

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-17.0.20"
# Pre-release candidate build (includes loopback simulator by default)
.\gradlew.bat assembleRelease

# Production GA build (excludes loopback simulator)
.\gradlew.bat assembleRelease "-Preticle.includeSimulator=false"
```

Output: `app/build/outputs/apk/release/app-release.apk` (`~24.18 MiB`, V3-signed when configured).

### Dual-ABI Debug APK (`arm64-v8a` + `x86_64`, includes debug-only loopback simulator)

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-17.0.20"
.\gradlew.bat assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`

### Single-ABI Debug APK (`arm64-v8a` only)

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-17.0.20"
.\gradlew.bat assembleDebug "-Preticle.abi=arm64-v8a"
```

> Override the build-host Python 3.11 binary explicitly if needed:
> `.\gradlew.bat assembleRelease "-Preticle.buildPython=C:/Path/To/Python311/python.exe"`

## 5. Run Automated Tests & Lint

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-17.0.20"

# Android JVM, Robolectric & Compose UI tests (47 tests) + Debug/Release Lint
.\gradlew.bat testDebugUnitTest lintDebug lintRelease

# Python engine regression & Android bridge integration tests (16 tests)
python -m unittest discover -s tests/python -v
```

## 6. Generate & Verify SHA-256 Checksum

```powershell
(Get-FileHash app\build\outputs\apk\release\app-release.apk -Algorithm SHA256).Hash.ToLower()
```

Verify APK signature via Android SDK `apksigner`:

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\build-tools\35.0.0\apksigner.bat" verify --verbose --print-certs app\build\outputs\apk\release\app-release.apk
```

## 7. Install on Device (via ADB)

Enable **USB Debugging** on the phone, connect via USB, and run:

```powershell
adb devices
# If switching from debug to release signature, uninstall the debug build first:
# adb uninstall com.reticle.app
adb install -r app\build\outputs\apk\release\app-release.apk
```

Launch **Reticle** once while the phone still has internet connectivity so Google Play Services can verify/prepare the Google Code Scanner module before joining the Sony camera's offline `DIRECT-` Wi-Fi network.
