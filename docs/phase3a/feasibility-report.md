# Reticle — Phase 3A Android Integration & Feasibility Report

**Date:** 2026-12-28
**Pinned Reticle Engine Revision:** `vendor/reticle @ 9a80ef0ce0fd8e675c2b4c9bbe23e160dca5fd96` (`phase2-complete-11-g9a80ef0`, unmodified)
**Android Toolchain:** AGP `8.9.1`, Gradle `8.11.1`, Kotlin `2.0.21`, Jetpack Compose BOM `2025.04.01`, Chaquopy `17.2.0`, Python `3.11`, `compileSdk = 36`, `targetSdk = 36`, `minSdk = 33`
**Primary Target Device:** Samsung Galaxy S24 Ultra (`arm64-v8a`, Android 16 / One UI)

> **Scope & Honesty Boundary:** Phase 3A validates Android architectural integration, packaging, deterministic automated behaviour, and preliminary desktop/build feasibility. **No physical Android device or physical Sony A7 II was attached in this build environment**, so all device-only runtime metrics (cold start on ART, Chaquopy init on Snapdragon 8 Gen 3, Doze/Samsung battery behaviour, Android 16 Live Updates / Samsung Now Bar rendering, physical Sony QR/NFC payloads, and physical Wi-Fi socket routing) are explicitly marked **Pending physical Galaxy S24 Ultra validation** and must not be inferred from desktop measurements.

---

## 1. Measurement Provenance Separation

| Metric | Value | Provenance | Status |
| --- | --- | --- | --- |
| Dual-ABI Debug APK size (`arm64-v8a` + `x86_64`) | `62.70 MiB` (`65,748,057 B`) | **Actual Android build output** | Measured |
| Single-ABI Release APK size (`arm64-v8a`, unminified) | `41.17 MiB` (`43,173,359 B`) | **Actual Android build output** | Measured |
| Embedded Python + Chaquopy + `requests` (`arm64-v8a` release) | `20.79 MiB` (`50.5%` of APK) | **Actual Android APK audit** | Measured |
| Compiled Reticle engine + bridge (`app.imy`, release) | `131.2 KiB` (`0.13 MiB`) | **Actual Android APK audit** | Measured |
| `requests==2.32.3` + deps (`requirements-common.imy`) | `638.5 KiB` (`0.62 MiB`) | **Actual Android APK audit** | Measured |
| Python stdlib + bootstrap assets (`arm64-v8a`) | `8.33 MiB` | **Actual Android APK audit** | Measured |
| Python + Chaquopy native `.so` libs (`arm64-v8a`) | `11.71 MiB` | **Actual Android APK audit** | Measured |
| Unminified Android DEX (Compose + GMS Code Scanner + Kotlin) | `19.57 MiB` (`47.5%` of release APK) | **Actual Android APK audit** | Measured |
| Bridge JSON snapshot decode overhead (50 frames, 255 snapshots) | `p50 = 37.3 µs`, `p95 = 43.2 µs` | **Desktop Python 3.14 simulation** | Measured (desktop) |
| 10 repeated simulated sessions (200 frames) Python heap delta | `+418.9 KiB` -> `+1,101.9 KiB` (plateaued) | **Desktop Python 3.14 `tracemalloc`** | Measured (desktop) |
| 5 simulated network disruptions Python heap delta | `+1,200.9 KiB` -> `+1,149.8 KiB` (flat) | **Desktop Python 3.14 `tracemalloc`** | Measured (desktop) |
| Interval scheduler jitter (`50 ms` interval, 20 frames) | `p50 = 6.93 ms`, `max = 14.23 ms` | **Desktop Python 3.14 (Windows timer)** | Measured (desktop) |
| Cold Android application startup on Galaxy S24 Ultra | — | **Physical Android device** | **Pending Galaxy S24 Ultra validation** |
| Chaquopy Python 3.11 initialization latency on ART | — | **Physical Android device** | **Pending Galaxy S24 Ultra validation** |
| Idle and active Android PSS / RSS memory usage | — | **Physical Android device** | **Pending Galaxy S24 Ultra validation** |
| Android memory growth across repeated sessions / Activity recreations | — | **Physical Android device** | **Pending Galaxy S24 Ultra validation** |
| Screen-off & Doze execution / Samsung One UI battery behaviour | — | **Physical Android device** | **Pending Galaxy S24 Ultra validation** |
| Idle CPU activity & preliminary battery consumption | — | **Physical Android device** | **Pending Galaxy S24 Ultra validation** |
| Physical Sony A7 II socket routing & dual-network isolation | — | **Physical Android + A7 II** | **Pending Galaxy S24 Ultra validation** |
| Android 16 Live Updates / Samsung Now Bar promotion rendering | — | **Physical Android 16 device** | **Pending Galaxy S24 Ultra validation** |

> All physical runtime metrics are instrumented inside the prototype's **Diagnostics** drawer (`RuntimeDiagnostics`, `MemoryMetricsSampler`, `NotificationDeliveryStatus`) so they can be recorded directly during the Galaxy S24 Ultra checklist run.

---

## 2. APK Packaging Audit (Section 1 Verification)

Both built APKs were programmatically audited with `zipfile`:

- **`app/build/outputs/apk/release/app-release-unsigned.apk` (`arm64-v8a`):**
  - `assets/chaquopy/app.imy` contains **only** compiled `.pyc` modules for:
    - `vendor/reticle/engine/*` (10 modules)
    - `vendor/reticle/protocol/*` (7 modules)
    - `vendor/reticle/recorder.py`
    - `app/src/main/python/reticle_android/{__init__,bridge}.py`
  - **Verified absent from release APK:** `sim_camera.pyc`, `docs/`, `run.py`, Phase 0/1/2 tests, benchmarks, traces, `.git/`.
- **`app/build/outputs/apk/debug/app-debug.apk` (`arm64-v8a` + `x86_64`):**
  - Identical engine staging plus debug-only `reticle_android/sim_camera.pyc` for offline Android UI/service verification without touching a physical camera shutter.

---

## 3. Automated Validation Summary (Section 14)

| Test Suite | Type | Command | Result |
| --- | --- | --- | --- |
| `CameraConnectionManagerTest` | JVM unit (fake `PlatformNetworkAdapter`) | `.\gradlew.bat testDebugUnitTest` | **6/6 PASS** (`0.128 s`) |
| `NotificationPolicyAndControllerTest` | JVM + Robolectric (SDK 34) | `.\gradlew.bat testDebugUnitTest` | **3/3 PASS** |
| `SonyPayloadDecoderTest` | JVM + Robolectric (SDK 34) | `.\gradlew.bat testDebugUnitTest` | **7/7 PASS** (`0.189 s`) |
| `SessionCoordinatorTest` | JVM unit (fake bridge + fake network) | `.\gradlew.bat testDebugUnitTest` | **2/2 PASS** (`0.015 s`) |
| `ActivityAndServiceLifecycleTest` | Robolectric Activity recreation + Service | `.\gradlew.bat testDebugUnitTest` | **3/3 PASS** (`3.855 s`) |
| `EngineRegressionTests` + `AndroidBridgeIntegrationTests` | Desktop Python + loopback HTTP simulator | `python -m unittest discover -s tests/python -v` | **12/12 PASS** (`8.330 s`) |
| Android instrumented (`androidTest`) | Emulator / physical device | — | **Not run (no ADB device attached)** |
| Physical hardware tests | Galaxy S24 Ultra + Sony A7 II | See [hardware-validation-checklist.md](hardware-validation-checklist.md) | **Pending manual approval & execution** |

**Coverage across Section 14 checklist:**
- Duplicate session starts, repeated start/stop cycles, resource cleanup: `SessionCoordinatorTest` + `AndroidBridgeIntegrationTests`
- Activity recreation & background/foreground transitions: `ActivityAndServiceLifecycleTest`
- Network acquisition/release, pairing cancellation/rejection, stale/delayed/duplicate callbacks, bind failure: `CameraConnectionManagerTest`
- Notification permission denial, silent progress/recovery/cancel updates, single-alert completion & intervention, stale/repeated notification actions: `NotificationPolicyAndControllerTest`, `SessionCoordinatorTest`
- Network loss while idle, network loss during capture (`AMBIGUOUS` never retriggered), recovery budget preservation (3 attempts / 60 s), camera identity mismatch, critical storage intervention, RAW gate, cancel while waiting, cancel during active `40403` exposure, strict cellular fallback block: `EngineRegressionTests`, `AndroidBridgeIntegrationTests`

---

## 4. Known Limitations & Unresolved Technical Questions

1. **Physical socket binding verification on Android + Chaquopy:** `ConnectivityManager.bindProcessToNetwork(network)` sets the Android process-level `fwmark` for all native BSD sockets created by CPython (`socket.socket` / `urllib3` / `requests`), and `AndroidRpcClient` additionally enforces a strict network gate (`is_network_bound()`) and `trust_env = False`. While architecturally sound, actual kernel routing with simultaneous 5G cellular + offline Sony `DIRECT-` Wi-Fi must be confirmed on the Galaxy S24 Ultra.
2. **Sony A7 II physical QR and NFC payload variants:** `SonyPayloadDecoder` implements Sony `W01:S:...;P:...;C:...;M:...;`, standard `WIFI:...`, and NFC Forum WFA WSC (`application/vnd.wfa.wsc` TLV `0x1045` / `0x1027`), with automatic fallback to manual pairing. Compatibility cannot be claimed until verified against physical Sony A7 II (`Smart Remote Control SR/4.30`) QR and NFC payloads.
3. **Android 16 Live Updates & Samsung One UI Now Bar:** `SessionNotificationController` targets API 36 `Notification.ProgressStyle`, declares `POST_PROMOTED_NOTIFICATIONS`, sets `android.requestPromotedOngoing = true`, and checks `canPostPromotedNotifications()` / `hasPromotableCharacteristics()`. Promotion and Samsung Now Bar rendering remain system-controlled and require on-device visual verification.
4. **Doze & Samsung One UI background throttling:** A `connectedDevice` foreground service plus scoped `PARTIAL_WAKE_LOCK` prevents normal CPU sleep during active sessions, but Samsung One UI's aggressive battery optimization ("Sleeping apps" / "Deep sleeping apps") can still kill or throttle processes unless the user sets Battery to **Unrestricted** or excludes Reticle. Multi-hour screen-off jitter and battery drain must be measured on hardware.
5. **No durable process-death crash recovery in Phase 3A:** By design (Section 11), `CaptureForegroundService` returns `START_NOT_STICKY` and does not auto-restart or replay interrupted sessions. Write-ahead capture-intent journaling is designed in [process-death-persistence-design.md](process-death-persistence-design.md) for Phase 3B.
6. **Chaquopy ABI & 16 KB page-size alignment:** Chaquopy `17.2.0` + Python `3.11` builds cleanly for `arm64-v8a` and `x86_64`. Before Play Store / Android 15+ 16 KB page-size distribution in Phase 3C, verify native `.so` 16 KB ELF alignment (and evaluate Python 3.13 in Chaquopy if required by future Google Play checks).
7. **Unminified Compose DEX size:** Release APK currently has `isMinifyEnabled = false` (`19.57 MiB` DEX) to keep Phase 3A diagnostics transparent; enabling R8 shrinking + resource shrinking in Phase 3C should reduce total `arm64-v8a` APK size from `~41 MiB` to `~25–28 MiB`.

---

## 5. Evidence-Based Recommendation: Retain Python + Chaquopy?

**Preliminary Phase 3A Recommendation: RETAIN Python (`vendor/reticle`) + Chaquopy for Phase 3B, pending Galaxy S24 Ultra physical validation.**

**Evidence supporting retention:**
1. **Zero engine duplication & zero upstream changes:** All 5 hardware-validated state machines, timing policies, error classifications, and Sony A7 II workarounds (`40403` pacing, post-`startRecMode` settling, nested `storageInformation`, UDN matching) execute directly from the pinned `vendor/reticle` submodule (`131.2 KiB` compiled `.pyc`).
2. **Clean build and packaging:** Chaquopy `17.2.0` + AGP `8.9.1` + SDK `36` + Python `3.11` + `requests==2.32.3` built cleanly for both `debug` and `release` (`lintVitalRelease` passed with 0 errors / 0 warnings).
3. **Acceptable APK overhead for a specialized astrophotography tool:** Embedded Python + Chaquopy adds **`20.79 MiB`** to a single-ABI `arm64-v8a` APK (`41.17 MiB` unminified; estimated `~25–28 MiB` with R8). For a personal/niche Sony camera controller installed on a 256 GB+ Galaxy S24 Ultra, `~21 MiB` is negligible compared to the correctness risk of porting and re-validating five state machines on physical hardware.
4. **Negligible runtime/bridge overhead vs. physical camera latency:** Phase 2 proved Python engine compute is `0.08 ms`/frame (`< 0.003%` of a `3,586 ms` short RAW shot), and Phase 3A desktop measurements show JSON snapshot bridge decoding takes `37 µs` (`p50`) with flat memory across repeated sessions and network disruptions.

**Criteria that WOULD justify revisiting a Kotlin/Java port in Phase 3B/3C:**
- Physical Galaxy S24 Ultra testing reveals a genuine Android runtime blocker (e.g., CPython `socket` ignoring `bindProcessToNetwork`, unacceptable Chaquopy cold-init latency `> 5 s`, excessive idle battery drain or native PSS memory pressure under One UI causing premature LMKD kills, or Play Store 16 KB page-size incompatibility unresolvable by Chaquopy).
- Unless such empirical device evidence emerges during the hardware checklist run, **do not port the engine to Kotlin/Java/Rust**.
