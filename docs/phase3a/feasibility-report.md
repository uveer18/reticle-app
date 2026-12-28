# Reticle — Phase 3A Android Integration & Feasibility Report

**Date:** 2026-12-28 / 2026-12-29
**Pinned Reticle Engine Revision:** `vendor/reticle @ 9a80ef0ce0fd8e675c2b4c9bbe23e160dca5fd96` (`phase2-complete-11-g9a80ef0`, unmodified)
**Android Toolchain:** AGP `8.9.1`, Gradle `8.11.1`, Kotlin `2.0.21`, Jetpack Compose BOM `2025.04.01`, Chaquopy `17.2.0`, Python `3.11.17`, `compileSdk = 36`, `targetSdk = 36`, `minSdk = 33`
**Physical Android Test Device:** Samsung Galaxy S24 Ultra (`SM-S928B`, Android `17` / API `37`, One UI `9.0` [`90000`], `arm64-v8a`, security patch `2026-11-05`)

> **Scope & Honesty Boundary:** All Android runtime, packaging, Chaquopy initialization, ART memory, scheduler jitter, foreground-service lifecycle, wake-lock release, idle CPU, and Android 16/17 Live Updates measurements below were **measured directly on the physical Samsung Galaxy S24 Ultra** (using the debug-only loopback Sony HTTP simulator so zero physical Sony A7 II shutters were actuated). Physical Sony A7 II camera-coupled tests (camera Wi-Fi `bindProcessToNetwork` kernel routing with 5G cellular active, real Sony QR/NFC payloads, multi-hour screen-off battery drain under One UI Doze, and physical `.ARW` capture verification) remain explicitly marked **Pending physical Sony A7 II session**.

---

## 1. Measurement Provenance Separation

### 1.1 Physical Android Device Measurements (Galaxy S24 Ultra, `SM-S928B`, Android 17 / API 37)

| Metric | Measured Value | Provenance |
| --- | --- | --- |
| Cold app launch — first run after install (`am start -W -S`) | `739 ms` (`WaitTime: 742 ms`) | **Physical Galaxy S24 Ultra** |
| Cold app launch — steady state (3 runs: `588`, `526`, `506 ms`) | `p50 = 526 ms` (range `506–588 ms`) | **Physical Galaxy S24 Ultra** |
| Chaquopy Python `3.11.17` + Reticle `1.0.0` + `requests 2.32.3` init (4 cold runs: `546`, `583`, `391`, `593 ms`, off-main-thread) | `391–593 ms` (median `565 ms`) | **Physical Galaxy S24 Ultra** |
| Google Code Scanner module availability while online | `READY` (zero `CAMERA` permission requested) | **Physical Galaxy S24 Ultra** |
| Foreground idle memory (`dumpsys meminfo`, debug Compose QHD+ surface) | Total PSS `206.3 MiB` (`Native Heap 26.8 MiB`, `Java Heap 14.5 MiB`, `Graphics 94.8 MiB`) | **Physical Galaxy S24 Ultra** |
| Background idle memory (after `KEYCODE_HOME`) | Total PSS `120.3 MiB` (`Native Heap 18.9 MiB`, `Java Heap 18.0 MiB`, `Graphics 3.5 MiB`) | **Physical Galaxy S24 Ultra** |
| Idle background CPU over `10 s` (`/proc/<pid>/stat`) | **`0 ms`** (`utime_delta = 0`, `stime_delta = 0`) | **Physical Galaxy S24 Ultra** |
| Python/Kotlin bridge JSON snapshot parse latency (`50` frames, `255` snapshots) | `p50 = 141–154 µs`, `p95 = 204–230 µs`, `max = 555–1,454 µs` | **Physical Galaxy S24 Ultra** (`connectedDebugAndroidTest`) |
| Memory growth across 5 repeated sessions (`100` frames, Run 1 / Run 2) | Native PSS `17.9 -> 17.9 MiB` (`0.0 MiB` delta) / `24.7 -> 24.9 MiB` (`+0.2 MiB`); Java heap GC'd cleanly (`28.1 -> 3.4 MiB`) | **Physical Galaxy S24 Ultra** (`connectedDebugAndroidTest`) |
| Interval scheduler jitter (`250 ms` interval, `15` frames, `0` missed slots) | **`p50 = 0.44 ms`**, **`p95 = 1.98 ms`**, **`max = 1.98 ms`** | **Physical Galaxy S24 Ultra** (`connectedDebugAndroidTest`) |
| Safe cancellation during active `40403` long exposure | `512–542 ms`, `finalized = 1`, `ambiguous = 1`, zero duplicate shutter | **Physical Galaxy S24 Ultra** (`connectedDebugAndroidTest`) |
| Activity recreation + background/foreground during live Foreground Service | Same `sessionId` preserved, `6/6 ACKNOWLEDGED`, `COMPLETED`, zero duplicate workers | **Physical Galaxy S24 Ultra** (`connectedDebugAndroidTest`) |
| Scoped `PARTIAL_WAKE_LOCK` (`Reticle:CaptureSession`) lifecycle (`dumpsys power`) | Acquired during `ACTIVE` (`1.43 s`, `2.67 s`), cleanly released (`REL`) on teardown, `0` leaked locks | **Physical Galaxy S24 Ultra** (`dumpsys power`) |
| Android 16/17 `Notification.ProgressStyle` Live Updates (permission granted) | `canPostPromotedNotifications = true`, `hasPromotableCharacteristics = true`, **`FLAG_PROMOTED_ONGOING = true`**, silent channel, ongoing removed on completion | **Physical Galaxy S24 Ultra** (`connectedDebugAndroidTest`) |
| Notification permission denied (`POST_NOTIFICATIONS` revoked) | `activeNotifPresent = false`, `lastNotificationDelivered = false` (`POST_NOTIFICATIONS denied; progress notification not delivered`), zero crash | **Physical Galaxy S24 Ultra** (`connectedDebugAndroidTest`) |

### 1.2 Actual Android Build / APK Packaging Measurements

| Metric | Measured Value | Provenance |
| --- | --- | --- |
| Dual-ABI Debug APK size (`arm64-v8a` + `x86_64`) | `62.70 MiB` (`65,748,057 B`) | **Actual Android build output** |
| Single-ABI Release APK size (`arm64-v8a`, unminified) | `41.17 MiB` (`43,173,359 B`) | **Actual Android build output** |
| Embedded Python + Chaquopy + `requests` (`arm64-v8a` release) | `20.79 MiB` (`50.5%` of release APK) | **Actual Android APK audit** |
| Compiled Reticle engine + bridge (`app.imy`, release) | `131.2 KiB` (`0.13 MiB`) | **Actual Android APK audit** |
| `requests==2.32.3` + deps (`requirements-common.imy`) | `638.5 KiB` (`0.62 MiB`) | **Actual Android APK audit** |
| Python stdlib + bootstrap assets (`arm64-v8a`) | `8.33 MiB` | **Actual Android APK audit** |
| Python + Chaquopy native `.so` libs (`arm64-v8a`) | `11.71 MiB` | **Actual Android APK audit** |
| Unminified Android DEX (Compose + GMS Code Scanner + Kotlin) | `19.57 MiB` (`47.5%` of release APK) | **Actual Android APK audit** |

### 1.3 Desktop Python Simulation Measurements

| Metric | Measured Value | Provenance |
| --- | --- | --- |
| Bridge JSON snapshot decode overhead (50 frames, 255 snapshots) | `p50 = 37.3 µs`, `p95 = 43.2 µs` | **Desktop Python 3.14 simulation** |
| 10 repeated simulated sessions (200 frames) Python heap delta | `+418.9 KiB` -> `+1,101.9 KiB` (plateaued) | **Desktop Python 3.14 `tracemalloc`** |
| 5 simulated network disruptions Python heap delta | `+1,200.9 KiB` -> `+1,149.8 KiB` (flat) | **Desktop Python 3.14 `tracemalloc`** |
| Interval scheduler jitter (`50 ms` interval, 20 frames) | `p50 = 6.93 ms`, `max = 14.23 ms` | **Desktop Python 3.14 (Windows timer)** |

### 1.4 Metrics Pending Physical Sony A7 II & Extended Field Session

| Metric | Status |
| --- | --- |
| Physical Sony A7 II Wi-Fi socket routing (`bindProcessToNetwork`) with simultaneous 5G cellular | **Pending physical Sony A7 II session** |
| Physical Sony A7 II QR (`W01:`) and NFC (`application/vnd.wfa.wsc`) payload compatibility | **Pending physical Sony A7 II session** |
| Multi-minute / multi-hour screen-off Doze execution & Samsung One UI battery drain (`mAh` / `%`) | **Pending extended field session** |
| Lock-screen & Samsung One UI Now Bar visual appearance of promoted Live Update | **Pending visual confirmation on S24 Ultra** (OS promotion flag `FLAG_PROMOTED_ONGOING=true` already verified programmatically) |
| Physical `.ARW` capture, Wi-Fi drop recovery, and manual 1,000-frame astrophotography endurance | **Pending physical Sony A7 II session** |

---

## 2. APK Packaging Audit (Section 1 Verification)

Both built APKs were programmatically audited with `zipfile`:

- **`app/build/outputs/apk/release/app-release-unsigned.apk` (`arm64-v8a`):**
  - `assets/chaquopy/app.imy` contains **only** compiled `.pyc` modules for `vendor/reticle/engine/*` (10 modules), `vendor/reticle/protocol/*` (7 modules), `vendor/reticle/recorder.py`, and `app/src/main/python/reticle_android/{__init__,bridge}.py`.
  - **Verified absent from release APK:** `sim_camera.pyc`, `docs/`, `run.py`, Phase 0/1/2 tests, benchmarks, traces, `.git/`.
- **`app/build/outputs/apk/debug/app-debug.apk` (`arm64-v8a` + `x86_64`):**
  - Identical engine staging plus debug-only `reticle_android/sim_camera.pyc` for offline Android UI/service verification without touching a physical camera shutter.

---

## 3. Automated Validation Summary (Section 14)

| Test Suite | Environment | Command | Result |
| --- | --- | --- | --- |
| `CameraConnectionManagerTest` | JVM unit (fake `PlatformNetworkAdapter`) | `.\gradlew.bat testDebugUnitTest` | **6/6 PASS** (`0.128 s`) |
| `NotificationPolicyAndControllerTest` | JVM + Robolectric (SDK 34) | `.\gradlew.bat testDebugUnitTest` | **3/3 PASS** |
| `SonyPayloadDecoderTest` | JVM + Robolectric (SDK 34) | `.\gradlew.bat testDebugUnitTest` | **7/7 PASS** (`0.189 s`) |
| `SessionCoordinatorTest` | JVM unit (fake bridge + fake network) | `.\gradlew.bat testDebugUnitTest` | **2/2 PASS** (`0.015 s`) |
| `ActivityAndServiceLifecycleTest` | Robolectric Activity recreation + Service | `.\gradlew.bat testDebugUnitTest` | **3/3 PASS** (`3.855 s`) |
| `EngineRegressionTests` + `AndroidBridgeIntegrationTests` | Desktop Python + loopback HTTP simulator | `python -m unittest discover -s tests/python -v` | **12/12 PASS** (`5.302 s`) |
| `Phase3AOnDeviceFeasibilityTest` | **Physical Galaxy S24 Ultra (`SM-S928B`, Android 17)** | `.\gradlew.bat connectedDebugAndroidTest` | **6/6 PASS** (`0` failures, `0` skipped) |
| Physical Sony A7 II hardware tests | Galaxy S24 Ultra + Sony A7 II | See [hardware-validation-checklist.md](hardware-validation-checklist.md) | **Pending manual approval & execution** |

---

## 4. Known Limitations & Unresolved Technical Questions

1. **Physical Sony A7 II Wi-Fi socket routing under dual-network (Wi-Fi + 5G):** `ConnectivityManager.bindProcessToNetwork(network)` + `_SocketPoolGuard.is_network_bound()` + `trust_env = False` are implemented and verified in unit/bridge tests, but actual kernel routing on One UI 9.0 with simultaneous 5G cellular and offline Sony `DIRECT-` Wi-Fi must be confirmed against the physical A7 II.
2. **Physical Sony A7 II QR and NFC payloads:** `SonyPayloadDecoder` decodes Sony `W01:`, standard `WIFI:`, and NFC WFA WSC (`application/vnd.wfa.wsc` TLV `0x1045` / `0x1027`) with automatic fallback to manual pairing. Do not claim hardware QR/NFC compatibility until tested against physical A7 II payloads.
3. **Extended screen-off Doze & One UI battery management:** Wake-lock scoping (`Reticle:CaptureSession`) and `0 ms` idle CPU are verified on the S24 Ultra, but multi-hour screen-off astrophotography runs should still be tested under both One UI *Optimized* and *Unrestricted* battery profiles to confirm zero Doze deferral or LMKD kills.
4. **No durable process-death crash recovery in Phase 3A:** By design (Section 11), `CaptureForegroundService` returns `START_NOT_STICKY` and never auto-restarts or replays interrupted sessions. Write-ahead capture-intent journaling is specified in [process-death-persistence-design.md](process-death-persistence-design.md) for Phase 3B.
5. **16 KB page-size & R8 optimization for Phase 3C:** Release APK currently has `isMinifyEnabled = false` (`19.57 MiB` DEX); enabling R8 in Phase 3C will shrink DEX significantly, and Play Store distribution will require verifying 16 KB ELF alignment across Chaquopy native `.so` binaries (or moving to Python 3.13 in Chaquopy).

---

## 5. Evidence-Based Recommendation: Retain Python + Chaquopy?

**Recommendation: RETAIN Python (`vendor/reticle`) + Chaquopy for Phase 3B.**

**Physical Galaxy S24 Ultra evidence:**
1. **Zero engine duplication & zero upstream changes:** All 5 hardware-validated state machines, timing policies, error classifications, and Sony A7 II workarounds execute verbatim from the pinned `vendor/reticle` submodule (`131.2 KiB` compiled `.pyc`).
2. **Fast startup & sub-millisecond bridge/scheduler performance on ARM64 ART:** Steady-state cold launch is `506–588 ms`, off-main-thread Chaquopy Python `3.11.17` init is `391–593 ms`, bridge JSON parsing is `0.14–0.15 ms` (`p50`), and physical ARM64 interval scheduler jitter is **`0.44 ms` `p50` (`1.98 ms` max)** — `< 0.06%` of a single physical Sony A7 II short RAW capture (`3,586 ms`).
3. **Flat native memory & zero idle CPU:** Embedded Python native heap PSS sits at `17.9–26.8 MiB` with **`0.0–0.2 MiB` growth** across 5 repeated sessions (100 frames) and **`0 ms` idle CPU** over 10 seconds in the background.
4. **Full Android 16/17 Live Updates compatibility:** `Notification.ProgressStyle` was natively promoted by Android 17 / One UI 9.0 (`FLAG_PROMOTED_ONGOING = true`) while running the Python engine inside a `connectedDevice` foreground service.
5. **Acceptable APK size:** Embedded Python + Chaquopy adds `20.79 MiB` to the `arm64-v8a` release APK (`41.17 MiB` unminified; estimated `~25–28 MiB` with R8), which is well within acceptable bounds for a specialized astrophotography controller on a Galaxy S24 Ultra.

Revisit a Kotlin/Java port **only** if subsequent physical Sony A7 II testing uncovers an unresolvable platform blocker (such as kernel socket routing ignoring `bindProcessToNetwork` or multi-hour One UI battery/LMKD intolerance).
