# Reticle — Phase 3B Durable State & Process-Death Persistence Design

> **Status:** Design specification only (Phase 3A deliverable). **Not implemented in Phase 3A.** Do not claim durable crash-recovery guarantees until Phase 3B is implemented and validated.

## 1. Fundamental Physical Constraint

A local SQLite/Room database transaction on Android **cannot** make a remote physical shutter operation on a Sony A7 II atomic. Once a TCP/HTTP `actTakePicture` request is transmitted across Wi-Fi, the phone can be killed by Android LMKD, battery optimization, or power loss at any instruction boundary — before, during, or after the camera actuates its mechanical shutter.

Therefore, Reticle Phase 3B adopts a **conservative write-ahead capture-intent model** (Diagram 14, [14-process-death-recovery.mmd](../architecture/diagrams/mermaid/14-process-death-recovery.mmd)):

- **Never** automatically restart an interrupted capture session on process restart (`START_NOT_STICKY` remains mandatory).
- **Never** automatically replay an unresolved shutter operation.
- **Always** classify an unresolved shutter intent as `AMBIGUOUS` exactly once on restart.
- Offer **explicit manual continuation** of the remaining logical frame count only after reconnecting and re-verifying camera identity (`UDN`), readiness (`IDLE` + `actTakePicture`), and RAW configuration.

## 2. Write-Ahead Capture-Intent Protocol

1. **Session creation:** Persist a `capture_sessions` row (`session_id`, `mode`, `target_frames`, `interval_s`, `expected_udn`, `cached_endpoint`, `raw_validation_status`, `status = ACTIVE`, `created_at_epoch_ms`) before transitioning `INITIALIZING -> RUNNING`.
2. **Pre-shutter write-ahead intent:** Before calling `actTakePicture` for logical frame `Fxxxx` (attempt `k`), durably commit (`fsync` / SQLite `WAL` with `SYNCHRONOUS = FULL`) a `frame_intents` row:
   - `(session_id, frame_id, sequence, attempt_no, state = INTENT_PENDING, shutter_attempts, api_requests, committed_at_ms)`
   - **Rule:** `actTakePicture` must **never** be transmitted until this commit succeeds.
3. **Definitive outcome persistence:** Immediately upon finalizing a logical frame (`ACKNOWLEDGED`, `FAILED`, or `AMBIGUOUS`), durably commit the terminal outcome to `frame_intents` (`state = FINALIZED`, `outcome`, `outcome_reason`, `finalized_at_ms`) and update session aggregates (`acknowledged_count`, `failed_count`, `ambiguous_count`, `remaining_frames`) in one atomic local transaction.
   - Because `ACKNOWLEDGED` is finalized immediately before `WAITING_READY` polling (Engine Requirement 1.4.6), the `ACKNOWLEDGED` commit happens **before** entering `WAITING_READY`.
4. **Process restart inspection:** On cold app start (or ViewModel init), inspect `capture_sessions` for any session still marked `ACTIVE` or `SUSPENDED`:
   - If an `INTENT_PENDING` row exists for the session:
     - Transition that frame row atomically to `FINALIZED` with `outcome = AMBIGUOUS`, `outcome_reason = "Android process died with unresolved shutter intent"`, incrementing `ambiguous_count` and decrementing `remaining_frames` **exactly once**.
   - Transition the interrupted session row to `INTERRUPTED_AWAITING_USER` (idempotent; repeated restarts do not re-count the frame).
5. **User presentation & manual continuation:**
   - Display restored durable progress: `Finalized = ACK + FAILED + AMBIGUOUS`, plus `Remaining = target_frames - Finalized`, and clearly highlight the `AMBIGUOUS` frame if one existed.
   - Present two explicit choices: **Dismiss / Finalize Summary** or **Continue Remaining (`Remaining` frames)**.
   - If the user chooses **Continue Remaining**:
     1. Re-establish camera Wi-Fi pairing/binding via `CameraConnectionManager`.
     2. Discover/probe endpoint and verify `CameraIdentity.matches(expected_udn)`.
     3. Verify camera readiness (`IDLE` + `actTakePicture`, no critical storage fault) and RAW configuration.
     4. Start a fresh foreground-service session with `target_frames = Remaining` (starting fresh logical frame sequence linked via `parent_session_id`, never replaying the ambiguous frame).

## 3. Failure-Window Analysis

| Failure Window | What Happened Physically | Durable Journal State on Restart | Phase 3B Recovery Action | Safety Property |
| --- | --- | --- | --- | --- |
| **W1: Process death BEFORE intent persistence** | Shutter RPC was never sent. | No `INTENT_PENDING` row exists for next frame. | Next frame was never started; `Remaining` includes it cleanly. | Zero duplicate shutters; exact count preserved. |
| **W2: Process death AFTER intent persistence, BEFORE sending RPC** | Local intent committed, but TCP write never happened (camera did not fire). | `INTENT_PENDING` exists. | Classified `AMBIGUOUS` once; `Remaining` decremented by 1; never auto-replayed. | Conservative: prefers 1 under-captured ambiguous frame over risking an undetected duplicate; user can manually capture extra frames. |
| **W3: Process death AFTER sending RPC, BEFORE receiving response** | Camera may or may not have fired (or is mid-30s exposure). | `INTENT_PENDING` exists. | Classified `AMBIGUOUS` once; never auto-replayed. | Prevents duplicate exposure or overlapping shutter while camera is still exposing/saving. |
| **W4: Process death AFTER receiving ACK, BEFORE outcome persistence** | Camera confirmed shutter and saved RAW to SD; process died before local SQLite commit. | `INTENT_PENDING` exists (local commit did not complete). | Classified `AMBIGUOUS` once; never auto-replayed. | Conservative: avoids re-shooting an already-captured frame; RAW file remains safely on camera SD card. |
| **W5: Process death AFTER ACK persistence, DURING `WAITING_READY`** | Camera confirmed shutter and local journal already committed `ACKNOWLEDGED`. | Row is already `FINALIZED (ACKNOWLEDGED)`. | Restored as `ACKNOWLEDGED`; no frame misclassified as ambiguous; `Remaining` exact. | Preserves Requirement 1.4.6 across crashes. |
| **W6: Process death DURING recovery or resource release** | No `INTENT_PENDING` row (any prior frame already finalized, or definitive retryable rejection rolled back intent only if definitively rejected before death). | No unresolved intent, or prior frame finalized. | Session marked `INTERRUPTED_AWAITING_USER`; OS automatically reclaims Android network callback, `bindProcessToNetwork`, multicast lock, and wake lock on process death. | Clean teardown; no orphaned locks; user chooses whether to continue remaining frames. |

## 4. Proposed Integration Points (Without Breaking Phase 3A Boundaries)

To keep the Python engine authoritative without putting SQLite/Room inside `vendor/reticle`:

1. **Optional `CaptureJournal` hook (requires future Phase 3B upstream review & approval before touching `vendor/reticle`):**
   - `CaptureEngine` invokes `journal.record_shutter_intent(frame)` immediately after `frame.consume_shutter_attempt()` and immediately before `self._camera.take_picture()`, and `CaptureSession` invokes `journal.record_frame_outcome(frame)` inside `_finalize_frame_accounting()`.
   - On desktop / existing tests, `journal` defaults to `NullJournal` (zero behaviour change).
   - On Android, `ChaquopyEngineBridge` passes a synchronous Kotlin `RoomCaptureJournal` implementation backed by Android Room / SQLite (`PRAGMA synchronous = FULL`, `journal_mode = WAL`).
2. **Crash-recovery inspector in Kotlin:**
   - `InterruptedSessionInspector` runs on `Dispatchers.IO` during app launch (never inside `CaptureForegroundService.onStartCommand`) to resolve any `INTENT_PENDING` rows exactly once and expose a `StateFlow<InterruptedSessionBanner?>` to `MainViewModel`.
3. **Explicit non-goals for Phase 3B:**
   - No background auto-resume via `START_STICKY`, `WorkManager`, or `AlarmManager`.
   - No automatic shutter reconciliation by polling or downloading postview/SD card images.
