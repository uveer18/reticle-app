# Changelog

All notable changes to `reticle-app` are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

---

## [0.9.0-rc.2] — 2027-01-02 (Release Candidate)

> **Pre-release candidate:** Pending Phase 3D multi-hour astrophotography endurance validation and physical process-death testing before `1.0.0`.

### Changed
- Re-enabled the local **Debug Sony simulator** toggle exclusively under **Settings → Debug → Debug Sony simulator** (removing duplicate entries from the Offline menu and Diagnostics) in pre-release candidate `release` builds via Gradle property `reticle.includeSimulator` (defaults to `true` for pre-release candidates; override with `-Preticle.includeSimulator=false` for final `1.0.0` GA builds).
- Updated simulated camera labels to **Demo** (header chip), **Demo α7 II** (Model), and **Loopback** (Camera Wi-Fi) so demo sessions are clearly distinguished from physical hardware.
- Synced `vendor/reticle` submodule to `9a6636b4e4aee91b0eab8d4254a4ff123f5a0605` (README documentation updates; zero engine code changes).
- Packaged `sim_camera.py` into release Chaquopy assets when `reticle.includeSimulator=true` (`+16 KiB`, total R8 release APK `24.18 MiB`) and consolidated `network_security_config.xml` to permit local cleartext HTTP strictly for `192.168.122.1`, `127.0.0.1`, and `localhost` while denying all external cleartext traffic.
- Bumped `versionCode` to `3` and `versionName` to `0.9.0-rc.2`.

---

## [0.9.0-rc.1] — 2027-01-01 (Release Candidate — Phase 3E)

> **Pre-release candidate:** Pending Phase 3D multi-hour astrophotography endurance validation and physical process-death testing before `1.0.0`.

### Added
- R8 code shrinking (`isMinifyEnabled = true`) and resource shrinking (`isShrinkResources = true`) for release builds, with Chaquopy and bridge ProGuard rules preserving Python JNI callbacks and reflection.
- Local release signing configuration (`keystore.properties` or `RETICLE_KEYSTORE_*` environment variables, V2/V3 APK signing) plus `keystore.properties.example` template.
- Android 12+ `data_extraction_rules.xml` explicitly excluding cloud backups and device-to-device transfers.
- Build-variant-scoped `network_security_config.xml`: release builds deny global cleartext traffic and permit cleartext HTTP strictly for `192.168.122.1`; debug builds additionally allow `127.0.0.1` / `localhost` for the loopback simulator.
- Production GitHub README with architecture, protocol, scheduling, lifecycle, persistence, compatibility, verified UI screenshots (`docs/screenshots/`), and explicit validation matrix.
- Release candidate notes (`docs/releases/v0.9.0-rc.1.md`) and SHA-256 artifact verification workflow.

### Changed
- Default release ABI packaging optimized to `arm64-v8a` (overridable via `-Preticle.abi=...`), cutting single-ABI release APK size from `41.17 MiB` (unminified) / `64.46 MiB` (dual-ABI debug) down to **`24.16 MiB`** (`-91.2%` DEX reduction via R8).
- Moved Compose preview fixtures (`ReticlePreviews.kt`) and `androidx.compose.ui:ui-tooling-preview` to `debug` source/dependencies so preview code is excluded from release APKs.
- Removed unused `androidx.fragment:fragment-ktx` and `androidx.lifecycle:lifecycle-viewmodel-compose` dependencies (retaining a clean `androidx.fragment:fragment:1.8.6` transitive constraint for ActivityResult compatibility).
- Removed unused `android.permission.NFC` permission, optional NFC hardware feature, and unused `NfcPairingHandler` initialization from `ReticleApplication` (physical Sony A7 II NFC emits proprietary `application/x-sony-pmm`).
- Added defensive `WIFI:` payload redaction in `DiagnosticLog.sanitize()` and updated `QrScannerCoordinator` log wording.
- Fixed Android Lint errors in `ReticleHaptics` (`WrongConstant` and API 33 `TOGGLE_ON`/`TOGGLE_OFF` guards) and `SessionRenderTest`, enabling `lintDebug` and `lintRelease` with zero errors.
- Updated `versionCode` to `2` and `versionName` to `0.9.0-rc.1`.

### Fixed
- Fixed offline camera popover closing immediately on open due to combined disconnect/battery `LaunchedEffect` keys (with Compose UI regression test).
- Fixed `"Camera identity changed"` false rejection when applying shooting controls on the physical Sony A7 II by preserving `descriptorLocation` and verifying UDN over a source-IP-bound HTTP session.
- Fixed default Material 3 gray ripple fill bleeding inside custom focus borders, eliminated vertical shift when toggling `All values` vs `Cancel / Apply` in Shooting controls, and ensured focus borders clear immediately before the camera popover closes.

---

## [0.3.3-phase3c] — 2027-01-01 (Phase 3C — Production UI & Camera Controls)

### Added
- Redesigned minimalist Jetpack Compose UI: circular `ProgressDial` with inner shadowed dial touching the red hand and per-digit blur transitions, tactile `MechanicalWheel` controls with hardware haptics, glass-backdrop `CameraPopover`, true-black OLED dark theme, inline Settings Appearance, and 2D Hue × Luminance custom accent picker.
- Predictive Back Gesture visual support across screens and overlays.
- Idle-only **Shooting controls** screen (`camera_settings.py` + `ShootingScreen.kt`), supporting up to 7 prioritized live camera parameters (including EV, Drive mode, Self-timer, File format) with bold option rows and live UDN verification.
- Live camera battery percentage indicator and actual camera still-format reporting (`RAW`, `RAW+JPEG`, etc.) via idle-only `getEvent` probe when opening the camera menu.
- Local session history persistence (`SessionHistory`) and expandable session details (`Acknowledged`, `Failed`, `Ambiguous`, `Remaining`, `Recoveries`, `Format`).
- Launcher adaptive icon + monochrome themed icon matching the Reticle mark.

---

## [0.3.0-phase3a] — 2026-12-29 (Phase 3A — Android Integration & Physical Validation)

### Added
- Native Kotlin + Jetpack Compose Android shell embedding the unmodified `uveer18/Reticle` Python engine (`vendor/reticle @ 9a80ef0ce0fd8e675c2b4c9bbe23e160dca5fd96`) via Chaquopy `17.2.0` (Python `3.11`).
- `connectedDevice` Foreground Service (`CaptureForegroundService`) and single-session `SessionCoordinator` (`STOPPED -> STARTING -> ACTIVE -> STOPPING -> STOPPED`, `START_NOT_STICKY`, scoped `PARTIAL_WAKE_LOCK`).
- Local-only `CameraConnectionManager` (`WifiNetworkSpecifier`, monotonic request generations, `PAIRING -> SERVICE` lease handoff, scoped `MulticastLock`) with kernel-verified dual-network isolation (camera Wi-Fi + LTE cellular internet).
- Source-IP-pinned Python HTTP/UPnP sockets (`_SourceAddressHttpAdapter`) and ordered `onLost` teardown preventing cellular fallback races.
- Google Code Scanner Sony `W01:` QR pairing (reconstructing `DIRECT-<suffix>:<model>`) and Manual Wi-Fi pairing without `CAMERA` permission.
- Android 16/17 `Notification.ProgressStyle` promoted Live Updates (`FLAG_PROMOTED_ONGOING = true` verified on Galaxy S24 Ultra) with standard Android 13–15 fallback.
- Physical Sony A7 II (`SR/4.30`) + Samsung Galaxy S24 Ultra validation: RAW gate (`0` shutters), 3-frame short exposure, 3-frame immediate mode, 30 s long exposure (`4` API calls), and safe cancellation while waiting and mid-exposure.
- Architecture documentation (`07`–`14` editable Mermaid sources), feasibility report, Phase 3B write-ahead persistence design, and hardware validation checklist.
