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

Verify the pinned engine revision matches Phase 3A:

```bash
git submodule status
# Expected: 9a80ef0ce0fd8e675c2b4c9bbe23e160dca5fd96 vendor/reticle
```

## 3. Build APKs

### Dual-ABI Debug APK (`arm64-v8a` + `x86_64`, includes debug-only loopback simulator)

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-17.0.20"
.\gradlew.bat assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`

### Single-ABI Galaxy S24 Ultra APK (`arm64-v8a` only — smaller footprint)

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-17.0.20"
.\gradlew.bat assembleDebug "-Preticle.abi=arm64-v8a"
```

### Release APK (excludes debug-only simulator)

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-17.0.20"
.\gradlew.bat assembleRelease "-Preticle.abi=arm64-v8a"
```

> Override the build-host Python 3.11 binary explicitly if needed:
> `.\gradlew.bat assembleDebug "-Preticle.buildPython=C:/Path/To/Python311/python.exe"`

## 4. Run Automated Tests

### Android / JVM Unit & Robolectric Lifecycle Tests

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-17.0.20"
.\gradlew.bat testDebugUnitTest
```

### Python Engine Regression & Android Bridge Integration Tests

```powershell
python -m unittest discover -s tests/python -v
```

## 5. Install on Samsung Galaxy S24 Ultra (via ADB)

Enable **USB Debugging** on the phone, connect via USB, and run:

```powershell
adb devices
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

Launch **Reticle** while the phone still has internet connectivity so Google Play Services can verify/prepare the Google Code Scanner module before joining the Sony camera's offline `DIRECT-` Wi-Fi network.
