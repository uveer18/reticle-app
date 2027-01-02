# Reticle Android (`reticle-app`)

**Fault-tolerant wireless intervalometer and remote capture application for Sony cameras on Android, powered by the authoritative [Reticle](https://github.com/uveer18/Reticle) Python capture engine.**

[![Version](https://img.shields.io/badge/version-0.9.0--rc.2-red)](#release-status)
[![Android](https://img.shields.io/badge/Android-13%2B%20(API%2033%E2%80%9336)-3DDC84)](#supported-hardware--compatibility)
[![Engine](https://img.shields.io/badge/Reticle%20Engine-Python%203.11%20%2F%20Chaquopy-3776AB)](#architecture--engineering-decisions)

> **Release Status (`0.9.0-rc.2` — Release Candidate):** Phase 3A (Android integration & physical Sony A7 II capture), Phase 3B (persistence architecture accepted; physical process-death testing outstanding), Phase 3C (production UI), and Phase 3E (release engineering) are complete. **Phase 3D multi-hour astrophotography endurance validation is deferred until an actual field session**; this build remains a pre-1.0 release candidate until field endurance and remaining physical checks are completed.

---

## Overview & Motivation

Reticle was built for wireless long-exposure astrophotography on the **Sony A7 II (`ILCE-7M2`)** controlled from a **Samsung Galaxy S24 Ultra** without external hardware triggers or microcontrollers.

Sony's legacy `ScalarWebAPI` exposes no native intervalometer command, returns `40403` during long exposures, requires explicit readiness verification, and can leave in-flight shutters ambiguous when camera Wi-Fi drops. Reticle replaces fragile sleep-loop intervalometers with five explicit state machines running unmodified inside Android via Chaquopy—keeping live view off, avoiding unnecessary polling or image transfers, preserving mobile internet on the phone while connected to the offline camera AP, and prioritizing shutter safety over throughput.

---

## Features

- **Authoritative Capture Engine:** Embeds the unmodified `uveer18/Reticle` Python engine (`vendor/reticle`) with all five state machines preserved verbatim.
- **Interval & Immediate Modes:** Monotonic interval scheduling (`0.1 s` to `3600.0 s`, up to `9,999` logical frames) without catch-up bursts, plus bounded immediate queueing (`max 5` pending).
- **Idle Shooting Controls:** Adjust up to 7 live camera parameters (Shutter speed, Aperture, ISO, EV, Drive mode, White balance, Focus mode, Self-timer, File format—filtered to currently available camera options) directly from the phone when connected and idle, with live camera identity verification before applying.
- **Camera Status & RAW Safety Gate:** Displays live camera readiness, actual still format (e.g. `RAW`, `RAW+JPEG`), and camera battery percentage when exposed by firmware. Blocks capture with zero shutter actuations until RAW configuration is verified or explicitly confirmed by the operator.
- **QR & Manual Camera Pairing:** Scans Sony `W01:` QR codes via Google Code Scanner (no `CAMERA` permission required) or connects via manual SSID/password using Android's native `WifiNetworkSpecifier` approval dialog.
- **Dual-Network Isolation:** Routes Sony HTTP/SSDP traffic exclusively over the camera's local-only Wi-Fi network while allowing other apps on the phone to retain cellular internet.
- **Background Execution & Android 16/17 Live Updates:** Runs capture inside a single `connectedDevice` foreground service with scoped `PARTIAL_WAKE_LOCK`, silent ongoing progress updates, Android 16+ `Notification.ProgressStyle` promoted Live Updates (with standard fallback on Android 13–15), and single alerts for completion or required intervention.
- **Tactile Night-Friendly UI:** Mechanical vertical wheels with hardware haptics, true-black OLED dark mode, custom 2D Hue × Luminance accent color picker, predictive back gesture support, local session history, and bounded local diagnostics (no telemetry or cloud services).

---

## Application Screenshots

*Rendered directly from Reticle's Compose UI (`SessionRenderTest` native Skia renders of the current production screens):*

| Ready (Light) | Camera Menu | Active Capture & Details | Dark Mode (OLED) |
| :---: | :---: | :---: | :---: |
| ![Ready screen](docs/screenshots/01-ready-light.png) | ![Camera menu popover](docs/screenshots/02-camera-menu.png) | ![Capturing with expanded details](docs/screenshots/03-capturing-details.png) | ![Dark mode capturing](docs/screenshots/04-capturing-dark.png) |

---

## Architecture & Engineering Decisions

Reticle enforces a strict boundary across two repositories:

- **[`uveer18/Reticle`](https://github.com/uveer18/Reticle)** (Git submodule pinned at `vendor/reticle @ 9a6636b4e4aee91b0eab8d4254a4ff123f5a0605`): Authoritative platform-independent Python capture engine (`engine/`), Sony `ScalarWebAPI` protocol adapter (`protocol/`), and JSONL recorder (`recorder.py`). Unmodified.
- **`uveer18/reticle-app`** (this repository): Native Kotlin + Jetpack Compose application, `connectedDevice` Foreground Service, local-only `CameraConnectionManager`, minimal Chaquopy bridge (`reticle_android/bridge.py`, `camera_settings.py`), Android 16+ `SessionNotificationController`, and release packaging.

### Why Python + Chaquopy Is Retained

Phase 2 benchmarks demonstrated that engine compute is `< 0.1 ms` per frame while a single physical Sony A7 II RAW capture takes `~3,586 ms` (`> 1,000x` larger). Phase 3A and Phase 3E physical measurements on the Samsung Galaxy S24 Ultra confirmed zero runtime blockers for embedding Python `3.11` via Chaquopy:

- **R8 Release APK (`arm64-v8a`):** `24.18 MiB` total (embedded Python + Chaquopy + `requests` = `20.82 MiB`; minified Android DEX = `2.42 MiB`; compiled Reticle engine + bridge + optional loopback simulator `app.imy` = `~138 KiB`).
- **Release Cold Start (`SM-S928B`):** `168–201 ms` steady-state (`320 ms` first run after install).
- **Off-Main-Thread Python Init:** `391–619 ms` (median `583 ms`), zero UI blocking.
- **ARM64 Scheduler Jitter (`250 ms` interval, simulated):** `p50 = 0.44 ms`, `p95 = 1.98 ms`.
- **Bridge Snapshot Parse Latency:** `p50 = 141–154 µs`, `p95 = 204–230 µs`.
- **Background Idle CPU (`10 s` window):** `0 ms`.

Retaining the authoritative Python engine eliminates cross-language behavioral drift across five complex state machines.

### Component Responsibilities & Diagrams

| Component | Layer | Responsibility | Architecture Diagram |
| --- | --- | --- | --- |
| **UI & ViewModel** | Kotlin / Compose | Pairing flows, wheels, shooting controls, `StateFlow` projection, user intervention decisions (zero direct camera RPCs) | [07 System Architecture](docs/architecture/diagrams/07-Reticle-Android-Architecture.png) |
| **Foreground Service & Coordinator** | Kotlin | Owns exactly one active capture session (`STOPPED -> STARTING -> ACTIVE -> STOPPING -> STOPPED`), scoped `PARTIAL_WAKE_LOCK`, and clean resource release | [08 Foreground Service](docs/architecture/diagrams/08-Reticle-Foreground-Service.png) |
| **Pairing & Connection Manager** | Kotlin | Sony QR/manual decoding, `WifiNetworkSpecifier`, request-generation tracking, `PAIRING -> SERVICE` lease handoff, scoped `MulticastLock` | [09 Camera Pairing](docs/architecture/diagrams/09-Reticle-Camera-Pairing.png) · [10 Network Lifecycle](docs/architecture/diagrams/10-Reticle-Network-Lifecycle.png) |
| **Chaquopy Bridge** | Kotlin + Python | Dedicated off-main-thread worker (`reticle-py-worker-<id>`), immutable JSON snapshots, thread-safe cancel/decision/network signaling | [11 Capture Sequence](docs/architecture/diagrams/11-Reticle-Android-Capture-Sequence.png) |
| **Recovery Coordination** | Kotlin + Python | Coordinates Android `onLost` / reconnect hooks with Python's 3-attempt / 60-second `RecoveryManager` without nested retry loops | [12 Recovery Sequence](docs/architecture/diagrams/12-Reticle-Android-Recovery-Sequence.png) |
| **Notification Controller** | Kotlin | Silent progress updates, Android 16+ `Notification.ProgressStyle` Live Updates, single completion/intervention alerts, session-scoped actions | [13 Notification Behaviour](docs/architecture/diagrams/13-Reticle-Notification-Behaviour.png) |
| **Process-Death Recovery** | Design / Phase 3B | Conservative write-ahead capture-intent specification (`INTENT_PENDING -> AMBIGUOUS` once on restart) | [14 Process-Death Recovery](docs/architecture/diagrams/14-Reticle-Process-Death-Recovery.png) |

Detailed architecture notes live in [docs/architecture/android-architecture.md](docs/architecture/android-architecture.md) and editable Mermaid sources in [docs/architecture/diagrams/mermaid/](docs/architecture/diagrams/mermaid/).

---

## Camera Communication Protocol

- **Discovery & Identity:** Uses SSDP multicast (`M-SEARCH` for `urn:schemas-sony-com:service:ScalarWebAPI:1`) over a scoped Android `WifiManager.MulticastLock` (acquired only during discovery and released immediately), then fetches the UPnP device descriptor XML to pin the camera's unique `UDN` (`uuid:...`) and `camera` JSON-RPC endpoint (`http://192.168.122.1:8080/sony/camera`).
- **Recorder Mode & Readiness:** Invokes `startRecMode` when the A7 II boots `NotReady`, then verifies `IDLE` status, `actTakePicture` in `getAvailableApiList`, storage health, and RAW configuration (`getStillQuality` when supported, or explicit operator RAW confirmation on A7 II `SR/4.30` where `RAW API` is `UNSUPPORTED_BY_API`).
- **Exposure-Aware Capture:** Uses single-attempt JSON-RPC calls with `actTakePicture`. When long exposures return Sony error `40403` (*Long shooting in progress*), the engine transitions cleanly to `awaitTakePicture` with exposure-aware pacing rather than retrying the shutter, keeping a 30-second physical exposure to `4` API calls (well under the `20`-request frame cap).
- **Strict Socket Isolation (No Cellular Fallback):**
  - `CameraConnectionManager` requests Wi-Fi with `TRANSPORT_WIFI`, removes `NET_CAPABILITY_INTERNET`, and calls `ConnectivityManager.bindProcessToNetwork(network)` without touching cellular settings.
  - Inside Python, `_SourceAddressHttpAdapter` pins every camera HTTP and UPnP socket to `(local_ipv4, 0)` on `wlan0`, disables `requests.Session.trust_env`, checks `_SocketPoolGuard.is_network_bound()` before each RPC, and closes active connection pools when Android reports `onLost` *before* `bindProcessToNetwork(null)` executes.
- **Idle-Only Shooting Controls & Battery Probe:** When no capture session is running, `camera_settings.py` queries `getAvailableApiList` + per-parameter available candidates (capped strictly at 7 prioritized controls) and re-verifies the live camera UDN before invoking any setter. Opening the connected camera popover triggers a single idle-only `getEvent` probe for `batteryInfo` and `stillQuality`.

---

## Capture Scheduling & Timing Model

All five authoritative state machines execute inside `vendor/reticle`:

1. **Capture Engine (`engine/engine.py`):** Single active capture transaction, readiness freshness (`500 ms`), `60 s` `WAITING_READY` timeout, `40403` long-exposure handling, and post-ACK outcome preservation (an `ACKNOWLEDGED` frame remains `ACKNOWLEDGED` even if a subsequent readiness check fails).
2. **Logical Frame Lifecycle (`engine/frame.py`):** Non-resettable budgets of `3` shutter attempts and `20` API requests per logical frame; single terminal classification (`ACKNOWLEDGED`, `FAILED`, or `AMBIGUOUS`).
3. **Capture Scheduler (`engine/scheduler.py`):** Monotonic clock deadlines; overruns and recovery pauses skip missed slots and rebase the schedule while preserving remaining logical frame count—never emitting catch-up bursts. Immediate mode enforces a maximum pending queue of `5`.
4. **Recovery Manager (`engine/recovery.py`):** Owns the bounded `3` automatic recovery attempts within `60 s` policy (cached endpoint probe -> SSDP rediscovery -> UDN identity verification -> readiness verification). Suspends into `AWAITING_USER` when exhausted or on critical faults (e.g., storage error, identity mismatch, unconfirmed RAW).
5. **Session Lifecycle (`engine/session.py`):** Coordinates initialization, safe cancellation (including mid-exposure resolution without triggering a next frame), and terminal summaries.

**Progress definition:** `Finalized = ACKNOWLEDGED + FAILED + AMBIGUOUS`. A session completes when `Finalized == target_frames` (maximum theoretical ceiling: `9,999` logical frames). The three outcome counts are always reported separately; ambiguous shutter operations are never automatically replayed.

---

## Android Foreground Service & Lifecycle Management

- **Service State Machine:** `STOPPED -> STARTING -> ACTIVE -> STOPPING -> STOPPED`, using `foregroundServiceType="connectedDevice"` and `START_NOT_STICKY` (never auto-restarting an interrupted session after OS process death).
- **Single-Session Ownership:** Duplicate Start requests are rejected; Activity recreation, backgrounding, or screen-off transitions rebind passively to the existing `SessionCoordinator` without spawning a second Python worker.
- **Network Lease Handoff:** A camera paired in `PAIRING` transfers its live `BOUND` Wi-Fi lease directly to `SERVICE` on session start without reconnecting, and returns a healthy `BOUND` lease back to `PAIRING` on completion until the user explicitly disconnects.
- **Power & Wake Locks:** Acquires a scoped `PARTIAL_WAKE_LOCK` (`Reticle:CaptureSession`) only while a session is `ACTIVE` and guarantees idempotent release on teardown. The app never forces the screen on or modifies display sleep settings.
- **Notifications & Android 16+ Live Updates:**
  - `reticle_capture_progress` (`IMPORTANCE_DEFAULT`, silent, vibration disabled): single updated ongoing notification using `Notification.ProgressStyle` (`android.requestPromotedOngoing = true`) on Android 16+ where permitted, falling back seamlessly to a determinate progress notification on Android 13–15 or when promotion is denied.
  - `reticle_capture_alerts` (`IMPORTANCE_HIGH`): alerts once for `COMPLETED` or each new `SUSPENDED` / `AWAITING_USER` intervention sequence. Progress, automatic recovery, recovery success, and user-initiated cancellation remain silent.
  - Session-scoped `PendingIntent` actions (`EXTRA_SESSION_ID`) ignore stale or duplicate taps; `Reconnect` routes through `MainActivity` so Android Wi-Fi approval dialogs are always presented in a legitimate foreground flow.

---

## Persistence & Recovery Semantics

- **Within-Process Network Recovery (Implemented & Unit-Tested):** Wi-Fi drops while idle wake `AndroidInterruptibleClock` immediately without busy loops and route through Python's `RecoveryManager`. Wi-Fi drops during `CAPTURING` preserve in-flight classification (`AMBIGUOUS` when shutter outcome cannot be verified; never auto-retriggered).
- **Local Session History & Preferences (Implemented):** Completed/terminated session summaries and UI appearance preferences are stored locally in app-private storage (`allowBackup="false"` + `data_extraction_rules.xml` excluding all cloud backups and device transfers).
- **Process-Death Recovery (Phase 3B Architecture Accepted; Physical Process-Death Verification Outstanding):**
  - Because a local database transaction cannot make a remote physical camera shutter atomic, the agreed Phase 3B model ([process-death-persistence-design.md](docs/phase3a/process-death-persistence-design.md), [Diagram 14](docs/architecture/diagrams/14-Reticle-Process-Death-Recovery.png)) uses conservative write-ahead shutter intents (`INTENT_PENDING` persisted before `actTakePicture`, finalized on outcome, classified `AMBIGUOUS` once on restart, never auto-replayed, with explicit manual continuation of remaining frames after re-verifying camera UDN, readiness, and RAW status).
  - Do **not** assume physical process-death crash recovery is end-to-end verified on hardware until dedicated physical process-death testing is completed.

---

## Supported Hardware & Compatibility

| Target | Version / Details | Verification Status |
| --- | --- | --- |
| **Android OS** | Android 13+ (`minSdk = 33`, `targetSdk = 36`, `compileSdk = 36`) | **Verified** on Android 17 / API 37 (One UI 9.0) & Robolectric API 34 |
| **Primary Phone** | Samsung Galaxy S24 Ultra (`SM-S928B`, `arm64-v8a`) | **Physically verified** (release & debug installs, Live Updates, dual-network isolation) |
| **Primary Camera** | Sony A7 II (`ILCE-7M2`, `Smart Remote Control SR/4.30`, API `2.1.4`) | **Physically verified** (QR & Manual pairing, RAW gate, short/30 s long exposures, cancellation, idle shooting controls) |
| **Other Sony `ScalarWebAPI` Cameras** | A7 / A6000 / RX100 series with Smart Remote Control | **Unverified** (expected to work where `ScalarWebAPI` matches, but not physically tested) |
| **ABI Packaging** | Release: `arm64-v8a` default (`-Preticle.abi` override supported); Debug: `arm64-v8a` + `x86_64` | **Verified** |

---

## Installation & Build Instructions

### Prerequisites

- **JDK 17** (`JAVA_HOME` pointing to JDK 17)
- **Android SDK** Platform `android-36`, Build-Tools `35.0.0+` (`sdk.dir` in `local.properties` or `ANDROID_HOME`)
- **Python 3.11** on build host (`py -3.11` on Windows or `python3.11` on Linux/macOS, matching Chaquopy `3.11`)
- **Git** with submodule support

### 1. Clone & Initialize Submodule

```bash
git clone --recurse-submodules https://github.com/uveer18/reticle-app.git
cd reticle-app
# Verify pinned engine revision:
git submodule status
# Expected: 9a6636b4e4aee91b0eab8d4254a4ff123f5a0605 vendor/reticle
```

### 2. Configure Local Release Signing (Optional for Signed Release Builds)

Copy `keystore.properties.example` to `keystore.properties` (git-ignored) and fill in your local keystore details—or provide `RETICLE_KEYSTORE_PATH`, `RETICLE_KEYSTORE_PASSWORD`, `RETICLE_KEY_ALIAS`, and `RETICLE_KEY_PASSWORD` as environment variables. **Never commit keystores or `keystore.properties`.**

```properties
storeFile=signing/reticle-release.jks
storePassword=<your-store-password>
keyAlias=reticle-release
keyPassword=<your-key-password>
```

### 3. Build & Verify

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-17.0.20"

# Signed, R8-minified, resource-shrunk single-ABI (arm64-v8a) release APK (includes loopback simulator in RC builds)
.\gradlew.bat assembleRelease

# Production GA build without loopback simulator
.\gradlew.bat assembleRelease "-Preticle.includeSimulator=false"

# Dual-ABI debug APK (arm64-v8a + x86_64, includes debug-only loopback simulator)
.\gradlew.bat assembleDebug

# Android unit, Robolectric & Compose UI tests + lint
.\gradlew.bat testDebugUnitTest lintDebug lintRelease

# Python engine regression & Android bridge integration tests
python -m unittest discover -s tests/python -v
```

### 4. Install on Device (ADB)

```powershell
adb install -r app\build\outputs\apk\release\app-release.apk
```

Launch Reticle once while online so Google Play Services can verify/prepare the Google Code Scanner module before joining the Sony camera's offline `DIRECT-` Wi-Fi network. See [docs/phase3a/build-and-install.md](docs/phase3a/build-and-install.md) for full checksum verification and troubleshooting instructions.

---

## Testing & Validation Status

Reticle strictly separates **automated/simulated tests**, **physical hardware verification**, and **unverified/deferred tests**:

| Validation Area | Status | Evidence & Scope |
| --- | --- | --- |
| **Python engine & Android bridge tests** (`tests/python`) | **PASS (`16/16`)** | Automated desktop Python: state-machine constraints, budgets, RAW gate, cancel waiting/mid-exposure, network loss & recovery, socket IP pinning, shooting controls cap/battery/format |
| **Android JVM, Robolectric & Compose UI tests** (`testDebugUnitTest`) | **PASS (`47/47`)** | Automated JVM/Robolectric: `CameraConnectionManagerTest` (7), `SonyPayloadDecoderTest` (8), `NotificationPolicyAndControllerTest` (3), `SessionCoordinatorTest` (3), `SessionHistoryTest` (1), `ActivityAndServiceLifecycleTest` (3), `MechanicalWheelAndControlsTest` (10), `SessionRenderTest` (3), `SessionUiBehaviorTest` (9) |
| **Android Lint (`lintDebug`, `lintRelease`)** | **PASS (`0` errors)** | Verified on release candidate `0.9.0-rc.2` |
| **Physical S24 Ultra on-device instrumented feasibility** (`Phase3AOnDeviceFeasibilityTest`) | **PASS (`6/6`)** | Physical `SM-S928B` (API 37) with debug simulator: `0.44 ms` p50 jitter, `0 ms` idle CPU, flat `17.9–24.9 MiB` native PSS across 5 repeated sessions, `FLAG_PROMOTED_ONGOING = true`, Activity recreation, wake lock cleanup |
| **Physical S24 Ultra R8 release APK install & startup** | **PASS** | V3-signed `24.16 MiB` APK installed cleanly on `SM-S928B`; cold start `168–201 ms` steady-state (`320 ms` first run), zero runtime errors |
| **Physical Sony A7 II pairing & kernel dual-network isolation** | **PASS** | Manual & Sony `W01:` QR pairing, SSDP + UDN verification, `startRecMode`, simultaneous LTE internet + isolated `mMatchLocalOnlySpecifiers=true` camera Wi-Fi (`dumpsys connectivity` + `ping`) |
| **Physical Sony A7 II controlled captures** | **PASS** | RAW gate (`0` shutters), 3× `1/100 s` @ `8 s` (`3/3 ACK`, `8` API calls), 3× immediate, 1× `30"` long exposure (`1/1 ACK`, `4` API calls), cancel while waiting (`1/3`, no frame 2), cancel mid-`15"` exposure (`1/2`, no frame 2), live shooting controls (`7` options) |
| **Physical Sony A7 II Wi-Fi drop recovery, SD removal & 5-min screen-off run** | **UNVERIFIED / DEFERRED** | Automated bridge & Phase 1 desktop A7 II recovery passed; physical phone-to-A7 II Wi-Fi drop, SD card removal, and lock-screen Samsung Now Bar visual check deferred |
| **Physical process-death recovery (Phase 3B)** | **UNVERIFIED / OUTSTANDING** | Phase 3B architecture accepted; end-to-end physical LMKD/process-kill verification remains outstanding |
| **Multi-hour unplugged astrophotography endurance & battery drain (Phase 3D)** | **DEFERRED** | Explicitly deferred to an actual astrophotography field session (no fabricated battery or 1,000-frame hardware endurance claims) |

See [docs/phase3a/feasibility-report.md](docs/phase3a/feasibility-report.md) and [docs/phase3a/hardware-validation-checklist.md](docs/phase3a/hardware-validation-checklist.md) for raw logs and per-test provenance.

---

## Known Limitations

- **Sony A7 II NFC unsupported:** Physical Sony A7 II NFC tags emit a proprietary undocumented `application/x-sony-pmm` (41 B) payload rather than standard WFA WSC; NFC pairing and `android.permission.NFC` are excluded from the release app in favor of verified QR and Manual pairing.
- **No cross-device shutter atomicity:** A local Android database transaction cannot make a remote camera shutter atomic; Reticle conservatively prefers classifying an interrupted shutter as `AMBIGUOUS` rather than risking duplicate exposures.
- **API acknowledgement vs. SD card file integrity:** `ACKNOWLEDGED` confirms Sony `ScalarWebAPI` shutter completion; offline inspection of `.ARW` files on the camera SD card remains a user check.
- **Camera firmware exposure limits:** Features unavailable over Sony `SR/4.30` Wi-Fi (such as rear LCD monitor toggle or Auto Review toggle) cannot be changed remotely; Reticle displays on-camera menu instructions in Shooting controls.
- **Pending field validation:** Multi-hour unplugged battery drain, thermal behavior, Samsung One UI Doze interaction over extended sessions (Phase 3D), physical Wi-Fi drop/SD removal spot-checks, and physical process-death recovery verification are still outstanding before a `1.0.0` GA release.
- **No live view or image transfer:** By design—Reticle does not stream live view, download postview JPEGs, or transfer RAW files to the phone.

---

## License & Documentation Index

- **Architecture Overview:** [docs/architecture/android-architecture.md](docs/architecture/android-architecture.md)
- **Build & Install Guide:** [docs/phase3a/build-and-install.md](docs/phase3a/build-and-install.md)
- **Phase 3A Feasibility & Physical Validation Report:** [docs/phase3a/feasibility-report.md](docs/phase3a/feasibility-report.md)
- **Phase 3B Process-Death Persistence Design:** [docs/phase3a/process-death-persistence-design.md](docs/phase3a/process-death-persistence-design.md)
- **Hardware Validation Checklist:** [docs/phase3a/hardware-validation-checklist.md](docs/phase3a/hardware-validation-checklist.md)
- **Changelog:** [CHANGELOG.md](CHANGELOG.md)
- **Release Notes (`0.9.0-rc.2` Draft):** [docs/releases/v0.9.0-rc.2.md](docs/releases/v0.9.0-rc.2.md)

Created by **Udayveer Singh**.
