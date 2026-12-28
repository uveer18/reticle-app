# Reticle Phase 3A — Physical Hardware Validation Checklist

**Target phone:** Samsung Galaxy S24 Ultra (Android 16 / One UI, `arm64-v8a`)
**Target camera:** Sony A7 II (`ILCE-7M2`, `Smart Remote Control SR/4.30 __SAK__`, API `2.1.4`)

> **Safety notice:** No physical shutter operations were executed automatically during Phase 3A development. Run the tests below interactively with the camera in **M** mode, **RAW** quality, and **Smart Remote Control** open. Do **not** run a 1,000-frame or 9,999-frame automated endurance test on the physical shutter; reserve 1,000-frame endurance for an actual astrophotography session.

## 1. Installation, Cold Start & Offline Preparation

- [ ] Install debug/release `arm64-v8a` APK via `adb install -r`.
- [ ] Launch app while online (cellular or home Wi-Fi); verify Diagnostics panel records:
  - Cold startup latency (`coldStartElapsedMs`)
  - Chaquopy Python 3.11 init latency (`pythonInitMs`)
  - Idle Java Heap & Native PSS (`MiB`)
  - Google Code Scanner module status reaches `READY` **before** joining offline camera Wi-Fi.
- [ ] Grant `POST_NOTIFICATIONS` permission; verify Diagnostics shows `Notifications: Granted` and records Android 16 `canPostPromotedNotifications()` status (`Permitted` vs `Disallowed/Fallback`).
- [ ] Separately test denying `POST_NOTIFICATIONS`; verify app does not crash and reports `POST_NOTIFICATIONS denied; ... not delivered`.

## 2. Camera Pairing & Payload Verification (Section 6)

- [ ] **Manual pairing:** Enter Sony A7 II `DIRECT-xxxx:ILCE-7M2` SSID and password; approve Android's native Wi-Fi dialog. Confirm:
  - No warning demanding internet validation blocks pairing.
  - Connection state reaches `BOUND` with `192.168.122.x` local IPv4.
  - SSDP discovery + identity verification reports `ILCE-7M2`, matching `UDN`, `IDLE`, and `RAW API: UNSUPPORTED_BY_API`.
  - Check local diagnostic log (`filesDir/logs/reticle-diag.jsonl`): confirm **zero** Wi-Fi passwords appear anywhere.
- [ ] **QR pairing:** Display Sony Smart Remote Control QR code on camera LCD, tap **Scan QR**. Record:
  - Whether Google Code Scanner succeeds without requesting `CAMERA` permission.
  - Whether `SonyPayloadDecoder` decodes the exact A7 II QR payload or falls back cleanly to manual entry.
  - Verify raw QR payload is NOT logged.
- [ ] **NFC pairing:** Tap Galaxy S24 Ultra NFC antenna to Sony A7 II N-mark while app is open. Record:
  - Whether `NfcAdapter.enableReaderMode` receives the NDEF tag (`application/vnd.wfa.wsc` or `W01:`).
  - Whether credentials decode accurately and converge into native Wi-Fi approval, or fall back cleanly to manual entry.
- [ ] **Abandon & repeat:** Tap **Release** before starting a session, then pair again; verify clean `BOUND -> RELEASING -> DISCONNECTED -> CONNECTING -> BOUND` transition.

## 3. Network Routing & Dual-Network Isolation (Section 7)

- [ ] While `BOUND` to camera Wi-Fi (`DIRECT-...`) with 5G/LTE cellular enabled:
  - Verify another app (e.g., browser) still has cellular internet access if supported by One UI / Android routing.
  - Verify Reticle camera RPCs route exclusively over the camera Wi-Fi interface (confirm camera responds and `snapshotLatencyMs` matches direct Wi-Fi ~100–150 ms).
  - Turn off camera Wi-Fi / exit Smart Remote Control: confirm `ConnectionState` transitions `BOUND -> LOST` and Reticle **never** sends HTTP/SSDP traffic over cellular.

## 4. Short & Long Exposure Capture, Lease Handoff & RAW Gate (Sections 5 & 8)

- [ ] **RAW gate check:** Leave "Confirm RAW is configured on camera" **unchecked** and tap **Start Capture**. Confirm session suspends/rejects with **0 shutter actuations**.
- [ ] **Lease handoff check:** Check RAW confirmation, set `INTERVAL`, `3` frames, `8 s` interval, camera shutter `1/100 s`. Tap **Start Capture**. Confirm:
  - No second Android Wi-Fi approval dialog appears (lease transfers `PAIRING -> SERVICE` cleanly).
  - All 3 frames reach `ACKNOWLEDGED`, progress shows `3/3`, and 3 `.ARW` files appear on the SD card.
- [ ] **Long exposure (`40403`):** Set camera to `15"` or `30"` (LENR off), `1` frame. Confirm `40403 -> awaitTakePicture` completes cleanly as `ACKNOWLEDGED` in `<= 5` API requests.
- [ ] **Cancel while waiting:** Start `5` frames @ `15 s`, tap **Stop** (from UI and separately from notification) during wait after Frame 1. Confirm immediate silent termination with only `1` shutter actuation.
- [ ] **Cancel during exposure:** Start `2` frames @ `15"` shutter, tap **Stop** mid-exposure. Confirm Frame 1 resolves without triggering Frame 2.

## 5. Android Lifecycle, Screen-Off & Samsung Battery Behaviour (Section 8)

- [ ] Rotate screen / recreate Activity during an active session: confirm live progress restores immediately and no duplicate engine worker is created.
- [ ] Navigate to Home screen and use another app during a 5-frame interval session: confirm capture continues uninterrupted.
- [ ] Lock phone / turn screen off for 3–5 minutes during a `30 s` interval session (`6–10` frames):
  - Record interval dispatch jitter and whether Samsung One UI / Doze throttles or delays wakes.
  - Note Galaxy S24 Ultra battery setting used (`Optimized` vs `Unrestricted` under App Info -> Battery).
  - Record battery percentage / mAh delta and PSS memory after session completion.

## 6. Wi-Fi Disruption, Recovery & User Intervention (Section 9)

- [ ] **Wi-Fi drop while idle:** During an interval wait, temporarily toggle camera off/back on (or walk out of range and return within 30 s). Confirm automatic recovery (`RECOVERING`), silent notification update, UDN match, schedule rebase, and resumption without catch-up bursts.
- [ ] **Wi-Fi drop during long exposure:** Drop Wi-Fi mid-15 s exposure. Confirm Frame 1 is finalized `AMBIGUOUS`, **never** retriggered (verify on SD card), and recovery proceeds to Frame 2.
- [ ] **Recovery exhaustion & intervention:** Keep camera off past 3 attempts / 60 s. Confirm:
  - Notification alerts **once** (`User decision required`) with `Reconnect` and `Terminate` actions.
  - Tapping `Reconnect` opens the user-visible UI flow and presents Android's Wi-Fi approval dialog if needed.
  - Tapping `Terminate` cleans up lease, wake lock, and ongoing notification.
- [ ] **Critical storage fault:** Remove SD card from A7 II before starting. Confirm immediate critical intervention with **0 shutter actuations**.

## 7. Android 16 Live Updates & Samsung Now Bar (Section 10)

- [ ] Inspect ongoing notification during an active session on Galaxy S24 Ultra (Android 16):
  - Notification shade: determinate progress bar (`finalized/target`), separate `ACK / FAIL / AMB` counts, current status, ETA/elapsed, `Stop` button.
  - Status bar chip & lock screen: verify whether Android 16 promoted Live Update chip (`X/Y`) and/or Samsung Now Bar renders; record `canPostPromotedNotifications()`, `hasPromotableCharacteristics()`, and visual behaviour honestly.
  - Confirm **zero** sounds or vibrations on every frame update, automatic recovery, recovery success, and user cancellation.
  - Confirm alert sound/vibration fires **once** on session `COMPLETED` and **once** per new intervention.
  - Confirm ongoing notification disappears completely after completion or stop.
