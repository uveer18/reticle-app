# Reticle Android (`reticle-app`) — Phase 3A Prototype

Native Android (Kotlin + Jetpack Compose) integration and feasibility prototype for **[Reticle](https://github.com/uveer18/Reticle)**, embedding the authoritative Python capture engine via **Chaquopy** (`17.2.0`, Python `3.11`) from the pinned Git submodule at `vendor/reticle`.

## Repository Boundary

- **`vendor/reticle`** (pinned at `9a80ef0ce0fd8e675c2b4c9bbe23e160dca5fd96`): Authoritative Python capture engine (`engine/`), Sony `ScalarWebAPI` protocol adapter (`protocol/`), and JSONL recorder (`recorder.py`). Unmodified.
- **`reticle-app`** (this repository): Native Android UI/ViewModel, `connectedDevice` Foreground Service, local-only Wi-Fi `CameraConnectionManager`, minimal Chaquopy Python bridge, Android 16 `Notification.ProgressStyle` Live Updates controller, automated tests, and Phase 3A documentation.

## Documentation & Deliverables

- **Android Architecture:** [docs/architecture/android-architecture.md](docs/architecture/android-architecture.md)
- **Editable Mermaid Diagrams (`07`–`14`):** [docs/architecture/diagrams/mermaid/](docs/architecture/diagrams/mermaid/)
- **Reproducible Build & Install Guide:** [docs/phase3a/build-and-install.md](docs/phase3a/build-and-install.md)
- **Feasibility & Preliminary Performance Report:** [docs/phase3a/feasibility-report.md](docs/phase3a/feasibility-report.md)
- **Phase 3B Process-Death Persistence Design (Design Only):** [docs/phase3a/process-death-persistence-design.md](docs/phase3a/process-death-persistence-design.md)
- **Galaxy S24 Ultra + Sony A7 II Hardware Validation Checklist:** [docs/phase3a/hardware-validation-checklist.md](docs/phase3a/hardware-validation-checklist.md)

## Quick Build & Test

```powershell
# 1. Ensure submodule is initialized
git submodule update --init --recursive

# 2. Build dual-ABI debug APK (arm64-v8a + x86_64)
$env:JAVA_HOME = "C:\Program Files\Java\jdk-17.0.20"
.\gradlew.bat assembleDebug

# 3. Build single-ABI arm64-v8a release APK (for Galaxy S24 Ultra, excludes debug simulator)
.\gradlew.bat assembleRelease "-Preticle.abi=arm64-v8a"

# 4. Run Android JVM & Robolectric tests (21 tests)
.\gradlew.bat testDebugUnitTest

# 5. Run Python engine regression & Android bridge integration tests (12 tests)
python -m unittest discover -s tests/python -v
```
