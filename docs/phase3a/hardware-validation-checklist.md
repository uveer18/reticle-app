# Reticle Phase 3A — Physical Hardware Validation Checklist

**Target phone:** Samsung Galaxy S24 Ultra (`SM-S928B`, Android `17` / API `37`, One UI `9.0`, `arm64-v8a`)
**Target camera:** Sony A7 II (`ILCE-7M2`, `Smart Remote Control SR/4.30 __SAK__`, API `2.1.4`, UDN `uuid:000000001000-1010-8000-9E50D15C5474`)

> **Safety notice:** Do **not** run a 1,000-frame or 9,999-frame automated endurance test on the physical shutter; reserve 1,000-frame endurance for an actual astrophotography session.

## 1. Installation, Cold Start & Offline Preparation

- [x] Install debug `arm64-v8a` APK via `adb install -r`. *(Verified on `SM-S928B`)*
- [x] Launch app while online; verified cold startup (`506–711 ms` steady state), Chaquopy Python `3.11.17` init (`391–619 ms` off-main-thread), idle PSS (`206.3 MiB` foreground / `120.3 MiB` background; Native Heap `18.9–26.8 MiB`), `0 ms` idle CPU over `10 s`, and Google Code Scanner `READY` before joining camera Wi-Fi.
- [x] Grant `POST_NOTIFICATIONS` permission; verified `canPostPromotedNotifications = true`, `hasPromotableCharacteristics = true`, and `FLAG_PROMOTED_ONGOING = true` on Android 17 / One UI 9.0.
- [x] Test denying `POST_NOTIFICATIONS`; verified zero crash and honest `POST_NOTIFICATIONS denied; progress notification not delivered`.

## 2. Camera Pairing & Payload Verification (Section 6)

- [x] **Manual pairing:** Bound `DIRECT-fEE0:ILCE-7M2` (`192.168.122.82`), SSDP + `startRecMode` settled to `IDLE` (`Ready: true`), UDN `uuid:000000001000-1010-8000-9E50D15C5474`, `RAW API: UNSUPPORTED_BY_API`, zero passwords logged.
- [x] **QR pairing:** Fixed `W01:S:<4-char>;C:<model>` SSID reconstruction (`DIRECT-fEE0:ILCE-7M2`); Google Code Scanner paired cleanly without `CAMERA` permission and zero payload logging.
- [x] **NFC pairing (OBSERVED / Unsupported proprietary format):** Physical A7 II NFC emits `application/x-sony-pmm(41B)` + `android.com:pkg(28B)` AAR rather than WFA WSC; safely rejected without logging credentials, clean fallback to QR / Manual.
- [x] **Abandon & repeat:** Verified `Release -> DISCONNECTED -> Re-pair -> BOUND`, and retained healthy `BOUND` lease across consecutive sessions until explicit **Release**.

## 3. Network Routing & Dual-Network Isolation (Section 7)

- [x] Direct kernel proof while `BOUND` to `DIRECT-fEE0:ILCE-7M2` with LTE mobile data active:
  - `Active default network: 142` (`MOBILE[LTE]`, `rmnet_data0`, table `1030`) + simultaneous `ping 8.8.8.8` (`45.9 ms`) and `ping 1.1.1.1` (`38.3 ms`).
  - Ephemeral camera Wi-Fi `network{143}` (`wlan0`, `192.168.122.82/24`, `mMatchLocalOnlySpecifiers=true`, `Uid: 10272`, table `1044`, no `INTERNET` capability).
  - Hardened Python HTTP/UPnP sockets with `source_address=(local_ipv4, 0)` and `onNetworkLost` before `bindProcessToNetwork(null)`.

## 4. Short & Long Exposure Capture, Lease Handoff & RAW Gate (Sections 5 & 8)

- [x] **RAW gate check (`S-9bfb4b40`):** Unchecked RAW confirmation suspended immediately with **0 shutter actuations** and **0 API calls**.
- [x] **Short exposure (`S-45775fa6`):** `3 × 8 s @ 1/100 s` -> **`3/3 ACKNOWLEDGED`**, `8` API calls (`max/frame = 3`), `20.266 s`, lease transferred `PAIRING -> SERVICE` without reconnecting.
- [x] **Immediate mode:** `3` frames sequential without overlap (user-confirmed).
- [x] **Long exposure (`S-3415379f`):** `1 × 30"` (LENR off) -> **`1/1 ACKNOWLEDGED`**, **`4` frame API requests (`<= 5` target met)**, `36.9 s`.
- [x] **Cancel while waiting (`S-25335682`):** Stopped via notification/UI after Frame 1 -> clean silent `TERMINATED`, `1` shutter total (`3.9 s`).
- [x] **Cancel during exposure (`S-2377ba25`):** Stopped mid-`15"` exposure -> safe resolution (`ACK=1`, `19.4 s`), zero Frame 2 shutter actuation.
- [ ] Verify offline `.ARW` files on camera SD card correspond 1-to-1 with acknowledged frames.

## 5. Android Lifecycle, Screen-Off & Samsung Battery Behaviour (Section 8)

- [x] Activity recreation & background/foreground transitions verified on S24 Ultra (`Phase3AOnDeviceFeasibilityTest`, `6/6 ACKNOWLEDGED`, zero duplicate workers).
- [x] Scoped `PARTIAL_WAKE_LOCK` (`Reticle:CaptureSession`) acquire/release verified via `dumpsys power` and `reticle-diag.jsonl`.
- [ ] Lock phone for ~5 minutes during a physical Sony A7 II interval session and inspect dispatch jitter / One UI battery behaviour. *(Deferred to next physical camera session; extended unplugged battery testing belongs to Phase 3D.)*

## 6. Wi-Fi Disruption, Recovery & User Intervention (Section 9)

- [ ] Physical Wi-Fi drop during interval wait (cached endpoint + SSDP rediscovery + UDN verify + rebase). *(Deferred; verified in automated bridge tests & Phase 1 desktop A7 II validation.)*
- [ ] Physical Wi-Fi drop during long exposure (`AMBIGUOUS`, never retriggered). *(Deferred; verified in automated bridge tests & Phase 1 desktop A7 II validation.)*
- [ ] Recovery exhaustion (`3 attempts / 60 s`) + user Reconnect/Terminate. *(Deferred; verified in automated bridge tests.)*
- [ ] Remove SD card before starting (critical storage intervention, 0 shutters). *(Deferred; verified in automated bridge tests & Phase 1 desktop A7 II validation.)*

## 7. Android 16/17 Live Updates & Samsung Now Bar (Section 10)

- [x] Verified `FLAG_PROMOTED_ONGOING = true`, silent progress updates, notification-shade **Stop** action (`S-25335682`), single intervention alert (`S-9bfb4b40:1`), single completion alert (`S-45775fa6`), and ongoing removal on session end.
- [ ] Visual confirmation of lock-screen & Samsung One UI 9.0 Now Bar appearance during a multi-minute locked-screen session. *(Deferred to next physical camera session.)*
