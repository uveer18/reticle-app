# Reticle — Phase 3A Android Integration & Feasibility Report

**Date:** 2026-12-28 / 2026-12-29
**Pinned Reticle Engine Revision:** `vendor/reticle @ 9a80ef0ce0fd8e675c2b4c9bbe23e160dca5fd96` (`phase2-complete-11-g9a80ef0`, unmodified)
**Android Toolchain:** AGP `8.9.1`, Gradle `8.11.1`, Kotlin `2.0.21`, Jetpack Compose BOM `2025.04.01`, Chaquopy `17.2.0`, Python `3.11.17`, `compileSdk = 36`, `targetSdk = 36`, `minSdk = 33`
**Physical Android Device:** Samsung Galaxy S24 Ultra (`SM-S928B`, Android `17` / API `37`, One UI `9.0` [`90000`], `arm64-v8a`, security patch `2026-11-05`)
**Physical Camera:** Sony A7 II (`ILCE-7M2`, `Smart Remote Control SR/4.30 __SAK__`, API `2.1.4`, UDN `uuid:000000001000-1010-8000-9E50D15C5474`, SSID `DIRECT-fEE0:ILCE-7M2`, BSSID `9e:50:d1:5c:54:74`)

> **Provenance & Honesty Boundary:** Physical camera tests, physical Android runtime tests (using the debug-only loopback simulator), actual APK packaging audits, and desktop Python measurements are strictly separated below. Tests not executed during tonight's physical session are explicitly marked **`SKIPPED`** rather than inferred. API `ACKNOWLEDGED` counts are distinguished from offline SD card `.ARW` file inspection.

---

## 1. Physical Sony A7 II + Galaxy S24 Ultra Validation Results

### 1.1 Pairing & Dual-Network Isolation (Non-Shutter)

| Test | Status | Evidence & Notes |
| --- | --- | --- |
| Manual SSID/password pairing (`DIRECT-fEE0:ILCE-7M2`) | **PASS** | Bound `wlan0` (`192.168.122.82/24`), SSDP discovered `http://192.168.122.1:8080/sony/camera`, UDN `uuid:000000001000-1010-8000-9E50D15C5474`, `startRecMode` settled to `IDLE` (`Ready: true`), zero passwords in logs. |
| Actual Sony A7 II QR payload decoding | **PASS** (after fix) | Physical A7 II QR encodes 4-char suffix (`S:fEE0`) + model (`C:ILCE-7M2`) rather than full SSID. Fixed `SonyPayloadDecoder.decodeSonyW01` to reconstruct `DIRECT-fEE0:ILCE-7M2`; Google Code Scanner (no `CAMERA` permission) then paired end-to-end through native Android approval dialog. |
| Actual Sony A7 II NFC payload decoding | **OBSERVED** (unsupported proprietary format; clean fallback) | Physical A7 II NFC tag emits `application/x-sony-pmm(41B)` + `android.com:pkg(28B)` AAR rather than WFA WSC (`application/vnd.wfa.wsc`). Safely rejected with zero credential bytes logged; clean fallback to QR / Manual. |
| Native Android Wi-Fi approval dialog | **PASS** | Presented via `WifiNetworkSpecifier` without requiring `NET_CAPABILITY_INTERNET` or bypassing OS consent. |
| SSDP discovery & scoped `MulticastLock` | **PASS** | `Acquired scoped Wi-Fi MulticastLock for SSDP` -> `Released Wi-Fi MulticastLock` (`3.14–3.33 s`), discovered `SonyImagingDevice` over `wlan0` (`192.168.122.82`). |
| Camera identity & readiness verification | **PASS** (after fix) | Exact physical UDN `uuid:000000001000-1010-8000-9E50D15C5474` verified; added pairing-time `ensure_rec_mode()` + existing 4 s settle window in `discover_and_verify_json()` so A7 II transitions `NotReady -> IDLE` (`Ready: true`, `Storage: Normal`, `RAW API: UNSUPPORTED_BY_API`). |
| Abandonment & clean reconnection | **PASS** | `Released camera network lease from BOUND` -> re-paired cleanly (`gen=5`, bound in `1.0 s`). Fixed stale `"Waiting for Android Wi-Fi approval…"` UI banner on rejection/cancel, and retained healthy `BOUND` lease across consecutive sessions until user taps **Release**. |
| Dual-network isolation (camera Wi-Fi + cellular internet) | **PASS** (kernel-verified) | Direct `dumpsys connectivity` & `ip route` proof while `BOUND`: `Active default network: 142` (`MOBILE[LTE]`, `rmnet_data0`, `100.82.7.54/30`, table `1030`) coexisted with isolated ephemeral camera Wi-Fi `network{143}` (`wlan0`, `192.168.122.82/24`, `mMatchLocalOnlySpecifiers=true`, `Requesting package name: com.reticle.app`, `Uid: 10272`, table `1044`, no `INTERNET` capability). Simultaneous `ping 8.8.8.8` (`2/2`, `45.9 ms`) and `ping 1.1.1.1` (`2/2`, `38.3 ms`) succeeded over cellular. |
| Cellular fallback & binding-transition race prevention | **PASS** (hardened + unit-tested) | Fixed TOCTOU race between Python `is_network_bound()` and `bindProcessToNetwork(null)` by (1) source-binding every camera HTTP/UPnP socket to `(local_ipv4, 0)` (`_SourceAddressHttpAdapter`) and (2) delivering `onNetworkLost` to Python *before* calling `bindProcessToNetwork(null)`. |

### 1.2 Controlled Physical Capture Validation (Sony A7 II, M Mode, RAW, LENR OFF)

| Test | Session ID | Status | Measured Physical Result |
| --- | --- | --- | --- |
| **RAW gate** (RAW unconfirmed, 1 frame) | `S-9bfb4b40` | **PASS** | `SUSPENDED` / `AWAITING_USER` (`Critical Intervention Required`), `Finalized 0/1`, **`0` API calls**, **`0` shutter actuations**, single intervention alert (`S-9bfb4b40:1`), clean user termination. |
| **Short exposure** (3 frames, `1/100 s`, `8 s` interval) | `S-45775fa6` | **PASS** | `COMPLETED`, **`3/3 ACKNOWLEDGED`** (`0` fail, `0` amb, `0` retries), `8` API calls (`max/frame = 3`), `0` missed / `0` late, session init `741 ms`, total `20.266 s` (`ACK` at `3.6 s`, `11.7 s`, `20.1 s`), 1 completion alert, `PARTIAL_WAKE_LOCK` released. |
| **Immediate mode** (3 frames, `1/100 s`) | *(user-confirmed; USB unplugged before log pull)* | **PASS** | Sequential 3-frame capture completed without overlap; stayed `BOUND` afterward. |
| **Cancellation while waiting** (`3` frames, `15 s`, stopped after Frame 1) | `S-25335682` | **PASS** | `TERMINATED`, `Finalized 1/3 (ACK=1, FAIL=0, AMB=0)`, `1` API call, `elapsed = 3.9 s`, `Reason: Stopped from notification/UI`, zero Frame 2 shutter actuation; notification-shade **Stop** action verified live. |
| **Long exposure `30 s`** (1 frame, `30"`, LENR off, `35 s` interval) | `S-3415379f` | **PASS** | `COMPLETED`, **`1/1 ACKNOWLEDGED`** (`0` fail, `0` amb, `0` retries), **`4` frame API requests (`<= 5` NFR 3 target met)**, `elapsed = 36.9 s`. |
| **Cancellation during exposure** (`2` frames, `15"`, stopped mid-exposure) | `S-2377ba25` | **PASS** | `TERMINATED`, `Finalized 1/2 (ACK=1, FAIL=0, AMB=0)`, `2` API calls, `elapsed = 19.4 s`, `Reason: Stopped from UI`, safe resolution of Frame 1 with **zero Frame 2 shutter actuation**. |
| Offline SD card `.ARW` file integrity check | — | **OBSERVED / Pending offline check** | All captures above reflect verified Sony API `ACKNOWLEDGED` outcomes; physical `.ARW` card inspection remains a separate user check. |

### 1.3 Physical Recovery & Extended Lock-Screen Tests (Deferred to Next Hardware Session)

| Test | Status | Notes |
| --- | --- | --- |
| Physical Wi-Fi drop during interval wait / long exposure, cached endpoint + SSDP rediscovery, recovery exhaustion (`3 attempts / 60 s`), SD card removal | **SKIPPED** (user ended physical session) | All recovery state-machine & bridge paths passed deterministic automated tests (`test_android_bridge_and_engine.py`, `CameraConnectionManagerTest`, `SessionCoordinatorTest`) and Phase 1 desktop A7 II validation; schedule in next physical session before Phase 3B sign-off. |
| Physical 5-minute locked-screen Sony A7 II interval session & manual Samsung Now Bar visual check | **SKIPPED** (user ended physical session) | OS promotion flag (`FLAG_PROMOTED_ONGOING = true`), wake-lock acquire/release (`dumpsys power`), Activity recreation, and `0 ms` background idle CPU were verified on the physical S24 Ultra below; 5-minute screen-off field test with physical A7 II remains pending. |

---

## 2. Physical Galaxy S24 Ultra Runtime Measurements (Debug Loopback Simulator & OS Telemetry)

Measured directly on **SM-S928B (Android 17 / API 37, One UI 9.0, `arm64-v8a`)**:

| Metric | Measured Value | Provenance |
| --- | --- | --- |
| Cold app launch — first run after install (`am start -W -S`) | `739 ms` (`WaitTime: 742 ms`) | **Physical Galaxy S24 Ultra** |
| Cold app launch — steady state (`588`, `526`, `506`, `632`, `711 ms`) | `p50 = 588 ms` (range `506–711 ms`) | **Physical Galaxy S24 Ultra** |
| Chaquopy Python `3.11.17` + Reticle `1.0.0` + `requests 2.32.3` init (off-main-thread) | `391–619 ms` (median `583 ms`) | **Physical Galaxy S24 Ultra** |
| Google Code Scanner module availability while online | `READY` (zero `CAMERA` permission) | **Physical Galaxy S24 Ultra** |
| Foreground idle memory (`dumpsys meminfo`, debug Compose QHD+ surface) | Total PSS `206.3 MiB` (`Native Heap 26.8 MiB`, `Java Heap 14.5 MiB`, `Graphics 94.8 MiB`) | **Physical Galaxy S24 Ultra** |
| Background idle memory (after `KEYCODE_HOME`) | Total PSS `120.3 MiB` (`Native Heap 18.9 MiB`, `Java Heap 18.0 MiB`, `Graphics 3.5 MiB`) | **Physical Galaxy S24 Ultra** |
| Idle background CPU over `10 s` (`/proc/<pid>/stat`) | **`0 ms`** (`utime_delta = 0`, `stime_delta = 0`) | **Physical Galaxy S24 Ultra** |
| Python/Kotlin bridge JSON snapshot parse latency (`50` frames, `255` snapshots) | `p50 = 141–154 µs`, `p95 = 204–230 µs` | **Physical Galaxy S24 Ultra** (`connectedDebugAndroidTest`) |
| Memory growth across 5 repeated sessions (`100` frames) | Native PSS `17.9 -> 17.9 MiB` (`0.0 MiB`) / `24.7 -> 24.9 MiB` (`+0.2 MiB`); Java heap GC'd cleanly (`28.1 -> 3.4 MiB`) | **Physical Galaxy S24 Ultra** (`connectedDebugAndroidTest`) |
| ARM64 interval scheduler jitter (`250 ms` interval, `15` frames, `0` missed) | **`p50 = 0.44 ms`**, **`p95 = 1.98 ms`**, **`max = 1.98 ms`** | **Physical Galaxy S24 Ultra** (`connectedDebugAndroidTest`) |
| Activity recreation + background/foreground during live Foreground Service | Same `sessionId` preserved, `6/6 ACKNOWLEDGED`, `COMPLETED`, zero duplicate workers | **Physical Galaxy S24 Ultra** (`connectedDebugAndroidTest`) |
| Scoped `PARTIAL_WAKE_LOCK` (`Reticle:CaptureSession`) | Acquired during `ACTIVE`, cleanly released (`REL`) on teardown, `0` leaked locks | **Physical Galaxy S24 Ultra** (`dumpsys power` + `reticle-diag.jsonl`) |
| Android 16/17 `Notification.ProgressStyle` Live Updates (permission granted) | `canPostPromotedNotifications = true`, `hasPromotableCharacteristics = true`, **`FLAG_PROMOTED_ONGOING = true`**, silent progress, ongoing removed on completion | **Physical Galaxy S24 Ultra** (`connectedDebugAndroidTest`) |
| Notification permission denied (`POST_NOTIFICATIONS` revoked) | `activeNotifPresent = false`, `lastNotificationDelivered = false`, zero crash | **Physical Galaxy S24 Ultra** (`connectedDebugAndroidTest`) |

---

## 3. Actual APK Packaging Audit & Desktop Measurements

- **Single-ABI Release APK (`arm64-v8a`, unminified):** `41.17 MiB` (`43,173,359 B`), passes `lintVitalRelease` with 0 errors/warnings.
  - Embedded Python `3.11` + Chaquopy + `requests==2.32.3`: **`20.79 MiB`** (`50.5%` of APK: native `.so` `11.71 MiB`, stdlib/bootstrap `8.33 MiB`, `requests` deps `0.62 MiB`, compiled Reticle engine + bridge `app.imy` **`131.2 KiB`**).
  - Unminified Android DEX (Compose + GMS Code Scanner + Kotlin): `19.57 MiB` (R8 minification deferred to Phase 3C).
  - **Verified excluded from release APK:** `sim_camera.pyc`, `docs/`, `run.py`, tests, benchmarks, traces, `.git/`.
- **Dual-ABI Debug APK (`arm64-v8a` + `x86_64`):** `62.70 MiB` (`65,748,057 B`), includes debug-only `sim_camera.pyc`.
- **Desktop Python 3.14 simulation measurements:** JSON snapshot decode `p50 = 37.3 µs` (`p95 = 43.2 µs`); 10 repeated sessions & 5 network disruptions plateaued at `~1.1 MiB` Python heap; Windows desktop 50 ms jitter `p50 = 6.93 ms`.

---

## 4. Firmware & Android-Specific Findings + Fixes Applied

1. **Sony A7 II `W01:` QR code omits `DIRECT-` prefix and model in `S:`:** Physical QR encodes `S:fEE0` + `C:ILCE-7M2` while broadcasting `DIRECT-fEE0:ILCE-7M2`. Fixed in `SonyPayloadDecoder.kt` with unit test coverage (`decodesSonyW01QrPayloadWithShortSuffixAndModel`).
2. **Sony A7 II NFC tag uses proprietary `application/x-sony-pmm(41B)`:** Does not emit standard WFA WSC (`application/vnd.wfa.wsc`). Documented honestly; safely rejected without logging payload bytes and falls back to QR/Manual.
3. **Sony A7 II boots `NotReady` until `startRecMode`:** Added `ensure_rec_mode()` + existing 4 s settle window to pairing-time `discover_and_verify_json()` in `bridge.py` (zero shutters, no new constants).
4. **TOCTOU network-binding race hardened:** Bound every camera HTTP and UPnP descriptor socket to `source_address=(local_ipv4, 0)` (`_SourceAddressHttpAdapter`) and reordered `CameraConnectionManager.handleLost()` to notify Python *before* `bindProcessToNetwork(null)` (regression tests added in both Python and Kotlin).
5. **UX & logging refinements from live testing:** Cleared stale `"Waiting for Android Wi-Fi approval…"` banner when connection fails/disconnects; preserved healthy `BOUND` lease across consecutive sessions (`SERVICE -> PAIRING`) until user taps **Release**; fixed `DiagnosticLog.sanitize()` so `http://` URLs are not matched by the `P:` password redaction rule.
6. **Android 17 / One UI 9.0 Live Updates compatibility:** Confirmed `POST_PROMOTED_NOTIFICATIONS` and `Notification.ProgressStyle` natively earn `FLAG_PROMOTED_ONGOING = true` on `SM-S928B` (API 37).

---

## 5. Automated Regression Suite Summary

| Test Suite | Environment | Result |
| --- | --- | --- |
| `CameraConnectionManagerTest` | JVM unit | **7/7 PASS** |
| `SonyPayloadDecoderTest` | JVM + Robolectric | **8/8 PASS** |
| `NotificationPolicyAndControllerTest` | JVM + Robolectric | **3/3 PASS** |
| `SessionCoordinatorTest` | JVM unit | **2/2 PASS** |
| `ActivityAndServiceLifecycleTest` | Robolectric | **3/3 PASS** |
| `EngineRegressionTests` + `AndroidBridgeIntegrationTests` | Desktop Python | **13/13 PASS** |
| `Phase3AOnDeviceFeasibilityTest` | Physical Galaxy S24 Ultra (`SM-S928B`, API 37) | **6/6 PASS** |

---

## 6. Remaining Limitations & Phase 3A Acceptance Recommendation

**Remaining limitations:**
1. Physical Sony A7 II NFC (`application/x-sony-pmm`, 41 B) is proprietary/undocumented; QR and Manual pairing are hardware-verified.
2. Physical Sony A7 II Wi-Fi drop recovery, SD card removal, and 5-minute locked-screen field run were deferred at the end of tonight's session (should be spot-checked before production release, though engine/bridge recovery and on-device wake-lock/lifecycle are already verified).
3. No durable process-death crash recovery in Phase 3A (`START_NOT_STICKY`, design documented in [process-death-persistence-design.md](process-death-persistence-design.md)).
4. Extended battery drain (unplugged, USB disconnected) belongs to Phase 3D; R8 shrinking and 16 KB ELF page-size audit belong to Phase 3C.

**Explicit Phase 3A Acceptance Recommendation:**
- **ACCEPT Phase 3A integration feasibility** and **RETAIN Python (`vendor/reticle`) + Chaquopy** for Phase 3B.
- Physical testing on the Samsung Galaxy S24 Ultra (Android 17 / One UI 9.0) + Sony A7 II (`SR/4.30`) proved zero runtime blockers: kernel-isolated dual-network routing (simultaneous LTE internet + `mMatchLocalOnlySpecifiers=true` camera Wi-Fi), `506–711 ms` cold launch, `391–619 ms` off-main-thread Python init, `0.44 ms` ARM64 scheduler jitter, `0 ms` background idle CPU, flat `17.9–24.9 MiB` native PSS across repeated sessions, native Android 17 Live Updates promotion (`FLAG_PROMOTED_ONGOING = true`), `3/3` short RAW (`20.27 s`, `8` API calls), `1/1` 30 s long RAW (`4` API calls, `<= 5` target met), `0`-shutter RAW gating, and safe cancellation both while waiting and mid-exposure — all running the unmodified authoritative `vendor/reticle` engine.
- Ready to proceed to **Phase 3B (Durable State & Write-Ahead Process-Death Recovery)** upon your approval (with the remaining physical Wi-Fi drop / 5-minute lock-screen checks queued for your next camera session).
