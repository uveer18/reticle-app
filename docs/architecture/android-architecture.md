# Reticle — Android Integration Architecture

## 1. Repository & Ownership Boundary

Reticle is split cleanly across two repositories:

- **`uveer18/Reticle` (`vendor/reticle`, pinned at `9a6636b4e4aee91b0eab8d4254a4ff123f5a0605`)**: Authoritative, platform-independent Python capture engine (`engine/`), Sony `ScalarWebAPI` transport/discovery layer (`protocol/`), and JSONL recorder (`recorder.py`).
- **`uveer18/reticle-app`**: Native Android Kotlin + Jetpack Compose application hosting the embedded Python engine via Chaquopy (`17.2.0`, Python `3.11`).

**Ownership boundary (Diagram 07):**
- **Android (Kotlin)** owns UI, ViewModel projection, foreground-service lifecycle (`connectedDevice`), local-only camera Wi-Fi network requests/binding/callbacks, scoped multicast and partial wake locks, notification channels, and Android 16 `Notification.ProgressStyle` Live Updates.
- **Python (`vendor/reticle`)** owns all five capture state machines (`CaptureEngine`, `CaptureScheduler`, `RecoveryManager`, `CaptureSession`, `LogicalFrame`), Sony JSON-RPC/SSDP/UPnP protocol semantics, frame retry/API budgets, exposure-aware `40403` waiting, readiness freshness, and bounded 3-attempt / 60-second recovery policy.

No capture state machine is duplicated in Kotlin, and no upstream engine source files were modified.

## 2. Packaging Boundary

Gradle task `stageReticleEngine` (`app/build.gradle.kts`) stages **only** the required runtime modules from `vendor/reticle` into `app/build/generated/reticle_python/`:

- `vendor/reticle/engine/*.py`
- `vendor/reticle/protocol/*.py`
- `vendor/reticle/recorder.py`

Excluded from APK packaging: `docs/`, `run.py`, `.git/`, `__pycache__/`, Phase 0/1/2 tests, benchmark harnesses, traces, and development artifacts.

Debug builds (`app/src/debug/python/reticle_android/sim_camera.py` and `app/src/debug/java/com/reticle/app/ui/ReticlePreviews.kt`) include a loopback Sony HTTP test double and Compose preview catalog so UI, foreground service, bridge, and Android 16+ notifications can be exercised without actuating a physical camera shutter. Release builds always exclude Compose preview fixtures (`ReticlePreviews.kt`), enable R8 code shrinking (`isMinifyEnabled = true`) and resource shrinking (`isShrinkResources = true`), default to single-ABI `arm64-v8a` packaging, and restrict cleartext HTTP in `network_security_config.xml` strictly to `192.168.122.1`, `127.0.0.1`, and `localhost`. Pre-release candidate builds (`0.9.0-rc.2`) include `sim_camera.py` (`BuildConfig.ENABLE_DEBUG_SIMULATOR = true`) via `-Preticle.includeSimulator=true` (override with `-Preticle.includeSimulator=false` for final GA builds).

The sole third-party Python package installed via Chaquopy `pip` is `requests==2.32.3` (matching `vendor/reticle/requirements.txt`).

## 3. Component Mapping to Architecture Diagrams

| Diagram | Editable Mermaid Source | Implementation |
| --- | --- | --- |
| `07` Android system architecture | [07-android-system-architecture.mmd](diagrams/mermaid/07-android-system-architecture.mmd) | `ReticleApplication.kt`, `MainViewModel.kt`, `CaptureForegroundService.kt`, `SessionCoordinator.kt`, `CameraConnectionManager.kt`, `ChaquopyEngineBridge.kt`, `SessionNotificationController.kt`, `reticle_android/bridge.py` |
| `08` Foreground service lifecycle | [08-foreground-service-lifecycle.mmd](diagrams/mermaid/08-foreground-service-lifecycle.mmd) | `CaptureForegroundService.kt`, `SessionCoordinator.kt` (`STOPPED -> STARTING -> ACTIVE -> STOPPING -> STOPPED`, `START_NOT_STICKY`, `FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE`) |
| `09` Camera pairing workflow | [09-camera-pairing-workflow.mmd](diagrams/mermaid/09-camera-pairing-workflow.mmd) | `SonyPayloadDecoder.kt`, `QrScannerCoordinator.kt`, `NfcPairingHandler.kt`, `CameraConnectionManager.kt`, `MainViewModel.kt` |
| `10` Network connection lifecycle | [10-network-connection-lifecycle.mmd](diagrams/mermaid/10-network-connection-lifecycle.mmd) | `CameraConnectionManager.kt` (`DISCONNECTED -> CONNECTING -> BOUND -> LOST / RELEASING -> DISCONNECTED`, monotonic request generation, lease handoff `PAIRING -> SERVICE`) |
| `11` Android capture session | [11-android-capture-session.mmd](diagrams/mermaid/11-android-capture-session.mmd) | `SessionCoordinator.kt`, `ChaquopyEngineBridge.kt`, `reticle_android/bridge.py`, `vendor/reticle/engine/session.py` |
| `12` Android recovery sequence | [12-android-recovery-sequence.mmd](diagrams/mermaid/12-android-recovery-sequence.mmd) | `CameraConnectionManager.kt`, `SessionCoordinator.kt`, `reticle_android/bridge.py` (`AndroidCameraLink`, `AndroidInterruptibleClock`), `vendor/reticle/engine/recovery.py` |
| `13` Notification behaviour | [13-notification-behaviour.mmd](diagrams/mermaid/13-notification-behaviour.mmd) | `SessionNotificationController.kt`, `NotificationPolicyTracker` |
| `14` Process-death recovery (Phase 3B design) | [14-process-death-recovery.mmd](diagrams/mermaid/14-process-death-recovery.mmd) | Design-only in [process-death-persistence-design.md](../phase3a/process-death-persistence-design.md) |

## 4. Threading, Bridge, and Socket Isolation Model

1. **Dedicated Python worker thread:** `ChaquopyEngineBridge` executes `AndroidSessionController.run_blocking()` on a single non-UI worker thread (`reticle-py-worker-<sessionId>`). The UI and Android main thread never invoke blocking camera RPCs.
2. **Thread-safe control delivery:** Cancellation (`request_cancel`), immediate-mode queueing (`submit_immediate`), user intervention decisions (`submit_user_decision`), and connectivity signals (`notify_network_lost`, `notify_network_bound`) use Python `threading.Condition` / `threading.Event` and never mutate `CaptureEngine` state asynchronously from Android callbacks.
3. **Safe idle wake on Wi-Fi loss:** `AndroidInterruptibleClock` waits on a condition variable (zero busy loops). When Android reports `onLost`, `notify_network_lost()` closes active `requests.Session` connection pools and wakes `sleep()`. Only on the Python worker thread — and only if `engine.state == IDLE` with no active transaction — does it transition `IDLE -> UNKNOWN`, immediately triggering `CaptureSession._run_loop()`'s normal recovery path. If `engine.state` is `CAPTURING` or `WAITING_READY`, the in-flight RPC or backoff loop resolves through the engine's own `AMBIGUOUS` / post-ACK readiness fault rules.
4. **No cellular fallback:** `AndroidPlatformNetworkAdapter` constructs `NetworkRequest` with `TRANSPORT_WIFI`, `removeCapability(NET_CAPABILITY_INTERNET)`, and `WifiNetworkSpecifier`, binding the process via `ConnectivityManager.bindProcessToNetwork(network)` without touching global cellular settings. Inside Python, `_SourceAddressHttpAdapter` pins every camera HTTP and UPnP descriptor socket to `(local_ipv4, 0)`, disables `requests.Session.trust_env`, checks `_SocketPoolGuard.is_network_bound()` before every RPC, and receives `onNetworkLost` *before* `bindProcessToNetwork(null)` to eliminate TOCTOU routing windows.
5. **Single recovery policy:** During `RecoveryState.RECOVERING`, `AndroidCameraLink` issues at most one `requestCameraNetworkForRecovery()` call per Python recovery attempt (tracked by attempt token), keeping the 3-attempt / 60-second policy exclusively inside Python's `RecoveryManager`.
6. **Idle-only shooting controls & status probe:** `reticle_android/camera_settings.py` queries live `getAvailableApiList` + per-control candidates (capped at 7 prioritized settings) and re-verifies the live camera `UDN` over a source-IP-bound session before applying any parameter change. `bridge.refresh_battery_json()` performs a single idle-only `getEvent` probe for `batteryInfo` and `stillQuality` when the connected camera menu opens.

## 5. Pairing Payload Decoding & Security Rules

- **Manual pairing** (SSID + WPA2 passphrase) is always available and validated before requesting Wi-Fi.
- **QR pairing (physically verified on Sony A7 II `SR/4.30`):** Uses Google Code Scanner (`GmsBarcodeScanning` + `ModuleInstallClient`) without requesting `CAMERA` permission; module availability is checked while online before connecting to the offline camera Wi-Fi AP. `SonyPayloadDecoder` supports Sony `W01:S:<4-char-or-full>;P:...;C:<model>;M:...;` (reconstructing `DIRECT-<suffix>:<model>`) and standard `WIFI:T:...;S:...;P:...;;` formats.
- **NFC pairing (excluded from release UI & manifest):** Physical Sony A7 II NFC tags emit a proprietary undocumented `application/x-sony-pmm` (41 B) record rather than standard WFA WSC (`application/vnd.wfa.wsc`). Consequently, `android.permission.NFC` and runtime NFC entry points are removed from the production app; `SonyPayloadDecoder` retains unit-tested WSC/W01 parsing support for future reference.
- **Secret handling & data extraction rules:** `PairingCredentials.toString()` redacts passwords, `DiagnosticLog.sanitize()` scrubs credential patterns (`password`/`passphrase`/`key`/`psk`/`P:`/`WIFI:`), raw QR payloads are never logged, and `data_extraction_rules.xml` (`allowBackup="false"`) prevents cloud backup or device-to-device transfer of app-private data.

## 6. Notifications & Android 16 Live Updates

- **Two channels:**
  - `reticle_capture_progress` (`IMPORTANCE_DEFAULT`, sound `null`, vibration disabled): satisfies Android 16 Live Updates promotion eligibility (`importance != IMPORTANCE_MIN`) while ensuring all progress, automatic recovery, and recovery-success updates remain silent.
  - `reticle_capture_alerts` (`IMPORTANCE_HIGH`): alerts once for session `COMPLETED` or a new `SUSPENDED` / `AWAITING_USER` intervention sequence.
- **Android 16 (API 36+):** Uses `Notification.ProgressStyle` with a determinate `Segment(targetFrames)`, `setProgress(finalizedFrames)`, `setShortCriticalText("$finalized/$target")`, `android.requestPromotedOngoing = true`, `canPostPromotedNotifications()`, and `hasPromotableCharacteristics()`, falling back transparently to a standard ongoing determinate progress notification when unavailable or on Android 13–15.
- **Actions:** Session-scoped `PendingIntent`s carry `EXTRA_SESSION_ID`; stale or duplicate commands are safely ignored. `Reconnect` launches `MainActivity` (`ACTION_OPEN_RECONNECT_FLOW`) so Android Wi-Fi consent is always requested through a legitimate user-visible flow.
