"""Minimal Android <-> Reticle Python engine bridge.

Architectural guarantees:
* Wraps the authoritative ``vendor/reticle`` engine (``CaptureSession``,
  ``CaptureEngine``, ``CaptureScheduler``, ``RecoveryManager``, ``LogicalFrame``)
  without duplicating any state-machine rules or timing constants.
* Enforces a strict Android camera-network gate on every HTTP and SSDP socket
  so camera traffic never silently falls back to cellular/default networks.
* Closes ``requests.Session`` connection pools on network loss, reconnect, and
  session teardown to eliminate stale sockets and memory accumulation.
* Coordinates Android Wi-Fi reacquisition strictly inside ``RecoveryManager``'s
  bounded 3-attempt / 60-second policy (zero nested retries).
* Uses condition-variable blocking waits (zero busy loops) and emits compact,
  deduplicated immutable JSON snapshots on meaningful engine events.
"""

from __future__ import annotations

import json
import threading
import time
from collections import deque
from dataclasses import dataclass
from typing import Any, Callable

import requests
from requests.adapters import HTTPAdapter

from engine.camera import (
    CameraIdentity,
    CameraSnapshot,
    EndpointCandidate,
    RawConfigResult,
    ShutterCallOutcome,
    ShutterResponse,
    SonyCameraLink,
    parse_descriptor_device_ids,
)
from engine.frame import LogicalFrame
from engine.policy import DEFAULT_POLICY, MAX_SESSION_FRAMES, Policy
from engine.recovery import UserDecision
from engine.scheduler import SchedulerMode
from engine.session import CaptureSession, InterventionRequest, SessionSummary
from engine.state import EngineState, RecoveryState, SessionState
from protocol import descriptor as _descriptor
from protocol import ssdp as _ssdp
from protocol.rpc import DEFAULT_TIMEOUT, RpcClient, RpcResult

# Bounded in-memory diagnostic trace for Android sessions.
MAX_BRIDGE_TRACE_RECORDS = 500


class _SocketPoolGuard:
    """Tracks camera network binding state and closes stale HTTP socket pools."""

    def __init__(self, *, is_simulated: bool, network_bound: bool, local_ipv4: str | None = None) -> None:
        self._lock = threading.Lock()
        self._is_simulated = is_simulated
        self._bound = True if is_simulated else network_bound
        self._generation = 0
        self._local_ipv4 = local_ipv4
        self._sessions: list[requests.Session] = []

    @property
    def is_simulated(self) -> bool:
        return self._is_simulated

    def is_network_bound(self) -> bool:
        if self._is_simulated:
            return True
        with self._lock:
            return self._bound

    @property
    def local_ipv4(self) -> str | None:
        with self._lock:
            return self._local_ipv4

    @property
    def generation(self) -> int:
        with self._lock:
            return self._generation

    def register_session(self, session: requests.Session) -> None:
        with self._lock:
            self._sessions.append(session)

    def _drain_sessions_locked(self) -> list[requests.Session]:
        sessions = list(self._sessions)
        self._sessions.clear()
        return sessions

    def close_all(self) -> None:
        with self._lock:
            sessions = self._drain_sessions_locked()
        for sess in sessions:
            try:
                sess.close()
            except Exception:  # noqa: BLE001
                pass

    def on_network_lost(self, generation: int) -> None:
        if self._is_simulated:
            return
        with self._lock:
            if generation >= self._generation:
                self._generation = generation
                self._bound = False
            sessions = self._drain_sessions_locked()
        for sess in sessions:
            try:
                sess.close()
            except Exception:  # noqa: BLE001
                pass

    def on_network_bound(self, generation: int, local_ipv4: str | None) -> None:
        if self._is_simulated:
            return
        with self._lock:
            if generation < self._generation:
                return
            self._generation = generation
            self._bound = True
            self._local_ipv4 = local_ipv4
            sessions = self._drain_sessions_locked()
        for sess in sessions:
            try:
                sess.close()
            except Exception:  # noqa: BLE001
                pass


class _SourceAddressHttpAdapter(HTTPAdapter):
    """HTTPAdapter binding every outbound socket to the camera Wi-Fi local IPv4.

    Eliminates TOCTOU races between Python's ``is_network_bound()`` check and
    Android's ``bindProcessToNetwork(null)``: even if the process binding clears
    mid-call, a socket bound to the camera Wi-Fi interface IPv4 cannot silently
    fall back to cellular ``rmnet_data*``.
    """

    def __init__(self, source_ip: str, **kwargs: Any) -> None:
        self._source_address = (source_ip, 0)
        super().__init__(**kwargs)

    def init_poolmanager(self, connections: int, maxsize: int, block: bool = False, **pool_kwargs: Any) -> Any:
        pool_kwargs["source_address"] = self._source_address
        return super().init_poolmanager(connections, maxsize, block=block, **pool_kwargs)

    def proxy_manager_for(self, proxy: str, **proxy_kwargs: Any) -> Any:
        proxy_kwargs["source_address"] = self._source_address
        return super().proxy_manager_for(proxy, **proxy_kwargs)


class AndroidRpcClient(RpcClient):
    """RpcClient that enforces camera-network binding and tracks session teardown."""

    def __init__(self, endpoint: str, *, guard: _SocketPoolGuard, recorder: Any = None) -> None:
        sess = requests.Session()
        # Disable trust_env so Android proxy/env settings never hijack local camera HTTP.
        sess.trust_env = False
        self._bound_source_ip: str | None = None
        super().__init__(endpoint, recorder=recorder, session=sess)
        self._guard = guard
        if not self.is_simulated:
            local_ip = guard.local_ipv4
            if local_ip:
                adapter = _SourceAddressHttpAdapter(local_ip)
                sess.mount("http://", adapter)
                sess.mount("https://", adapter)
                self._bound_source_ip = local_ip
        guard.register_session(sess)

    def call(
        self,
        method: str,
        params: Any | None = None,
        *,
        version: str = "1.0",
        timeout: float = DEFAULT_TIMEOUT,
    ) -> RpcResult:
        if not self.is_simulated:
            if not self._guard.is_network_bound():
                return RpcResult(
                    method=method,
                    endpoint=self.endpoint,
                    http_status=None,
                    latency_ms=0.0,
                    payload=None,
                    transport_error="camera Wi-Fi network not bound (blocked cellular fallback)",
                    timed_out=False,
                )
            # Ensure outbound socket is source-bound to the current camera Wi-Fi IPv4.
            current_ip = self._guard.local_ipv4
            if not current_ip:
                return RpcResult(
                    method=method,
                    endpoint=self.endpoint,
                    http_status=None,
                    latency_ms=0.0,
                    payload=None,
                    transport_error="camera Wi-Fi local IPv4 unavailable (refusing unbound socket)",
                    timed_out=False,
                )
            if current_ip != self._bound_source_ip:
                adapter = _SourceAddressHttpAdapter(current_ip)
                self.session.mount("http://", adapter)
                self.session.mount("https://", adapter)
                self._bound_source_ip = current_ip
        return super().call(method, params, version=version, timeout=timeout)


class AndroidInterruptibleClock:
    """Event-driven monotonic clock with zero busy loops.

    Wakes immediately on cancellation, immediate-mode enqueue, or a newly
    signaled Android network-loss event (when not inside recovery backoff).
    """

    def __init__(self) -> None:
        self._cond = threading.Condition()
        self._pending_idle_loss = False
        self._in_recovery = False
        self._on_idle_network_loss: Callable[[], None] | None = None

    def set_idle_network_loss_handler(self, handler: Callable[[], None]) -> None:
        with self._cond:
            self._on_idle_network_loss = handler

    def set_in_recovery(self, in_recovery: bool) -> None:
        with self._cond:
            self._in_recovery = in_recovery

    def notify_wake(self) -> None:
        with self._cond:
            self._cond.notify_all()

    def notify_network_lost(self) -> None:
        with self._cond:
            self._pending_idle_loss = True
            self._cond.notify_all()

    def clear_network_loss(self) -> None:
        with self._cond:
            self._pending_idle_loss = False

    def now(self) -> float:
        return time.monotonic()

    def sleep(self, seconds: float, wake: threading.Event | None = None) -> None:
        if seconds <= 0:
            self._maybe_dispatch_idle_loss()
            return
        deadline = time.monotonic() + seconds
        while True:
            if wake is not None and wake.is_set():
                return
            with self._cond:
                if self._pending_idle_loss and not self._in_recovery:
                    self._pending_idle_loss = False
                    handler = self._on_idle_network_loss
                    break
                remaining = deadline - time.monotonic()
                if remaining <= 0:
                    return
                # Wait in bounded condition slices only if an external Event could be set
                # outside our bridge; bridge-driven wake/cancel/loss wakes immediately.
                wait_slice = min(remaining, 0.25) if wake is not None else remaining
                self._cond.wait(timeout=wait_slice)
                if wake is not None and wake.is_set():
                    return
                if self._pending_idle_loss and not self._in_recovery:
                    self._pending_idle_loss = False
                    handler = self._on_idle_network_loss
                    break
                if time.monotonic() >= deadline:
                    return
        if handler is not None:
            handler()

    def _maybe_dispatch_idle_loss(self) -> None:
        handler: Callable[[], None] | None = None
        with self._cond:
            if self._pending_idle_loss and not self._in_recovery:
                self._pending_idle_loss = False
                handler = self._on_idle_network_loss
        if handler is not None:
            handler()


class AndroidCameraLink:
    """CameraLink adapter wrapping authoritative ``SonyCameraLink`` for Android."""

    def __init__(
        self,
        endpoint: str,
        *,
        guard: _SocketPoolGuard,
        network_hooks: Any = None,
        descriptor_info: EndpointCandidate | None = None,
    ) -> None:
        self._guard = guard
        self._network_hooks = network_hooks
        self._in_recovery = False
        self._recovery_attempt_token = 0
        self._reacquired_for_token = -1
        self._inner = SonyCameraLink(
            endpoint=endpoint,
            client_factory=self._make_client,
            discover_fn=self._android_discover,
            descriptor_info=descriptor_info,
        )

    def _make_client(self, endpoint: str) -> RpcClient:
        # Flush stale sessions from prior endpoint connections before creating a new one.
        self._guard.close_all()
        return AndroidRpcClient(endpoint, guard=self._guard)

    def set_recovery_context(self, *, in_recovery: bool, attempt_token: int) -> None:
        self._in_recovery = in_recovery
        self._recovery_attempt_token = attempt_token

    def _ensure_network_for_recovery(self, timeout_s: float) -> bool:
        if self._guard.is_simulated or self._guard.is_network_bound():
            return True
        if not self._in_recovery or self._network_hooks is None:
            return False
        if self._reacquired_for_token == self._recovery_attempt_token:
            return self._guard.is_network_bound()
        self._reacquired_for_token = self._recovery_attempt_token
        try:
            ok = bool(self._network_hooks.requestCameraNetworkForRecovery(float(max(1.0, min(timeout_s, 20.0)))))
        except Exception:  # noqa: BLE001
            ok = False
        return ok and self._guard.is_network_bound()

    def _android_discover(self) -> list[EndpointCandidate]:
        if self._guard.is_simulated:
            ep = self._inner.endpoint
            return [EndpointCandidate(endpoint=ep, model_name="SIM-ILCE-7M2")] if ep else []

        if not self._guard.is_network_bound():
            if not self._ensure_network_for_recovery(10.0):
                return []

        local_ipv4 = self._guard.local_ipv4
        if not local_ipv4 and self._network_hooks is not None:
            try:
                local_ipv4 = self._network_hooks.getLocalIpv4()
            except Exception:  # noqa: BLE001
                local_ipv4 = None

        acquired = False
        if self._network_hooks is not None:
            try:
                acquired = bool(self._network_hooks.acquireMulticastLock())
            except Exception:  # noqa: BLE001
                acquired = False

        candidates: list[EndpointCandidate] = []
        seen: set[str] = set()
        desc_session = requests.Session()
        desc_session.trust_env = False
        try:
            if not local_ipv4:
                return []
            desc_adapter = _SourceAddressHttpAdapter(local_ipv4)
            desc_session.mount("http://", desc_adapter)
            desc_session.mount("https://", desc_adapter)
            items = _ssdp.discover(local_ipv4, mx=2, attempts=2, settle_seconds=0.8)
            for item in items:
                if not self._guard.is_network_bound():
                    break
                try:
                    response = desc_session.get(item.location, timeout=_descriptor.DESCRIPTOR_TIMEOUT)
                    response.raise_for_status()
                    xml_text = response.text
                    desc = _descriptor.parse_device_description(xml_text, location=item.location)
                    udn, serial = parse_descriptor_device_ids(xml_text)
                except Exception:  # noqa: BLE001
                    continue
                ep = desc.camera_endpoint
                if ep and ep not in seen:
                    seen.add(ep)
                    candidates.append(
                        EndpointCandidate(
                            endpoint=ep,
                            model_name=desc.model_name,
                            friendly_name=desc.friendly_name,
                            location=desc.location,
                            udn=udn,
                            serial_number=serial,
                            usn=item.headers.get("usn"),
                        )
                    )
        finally:
            try:
                desc_session.close()
            except Exception:  # noqa: BLE001
                pass
            if acquired and self._network_hooks is not None:
                try:
                    self._network_hooks.releaseMulticastLock()
                except Exception:  # noqa: BLE001
                    pass
        return candidates

    # ---- CameraLink protocol delegation

    @property
    def endpoint(self) -> str:
        return self._inner.endpoint

    @property
    def is_simulated(self) -> bool:
        return self._guard.is_simulated or self._inner.is_simulated

    def connect(self, endpoint: str) -> None:
        self._inner.connect(endpoint)

    def discover(self, *, timeout: float | None = None) -> list[EndpointCandidate]:
        if not self._guard.is_simulated and not self._guard.is_network_bound():
            if not self._ensure_network_for_recovery(timeout if timeout is not None else 10.0):
                return []
        return self._inner.discover(timeout=timeout)

    def verify_identity(self, *, timeout: float | None = None) -> tuple[CameraIdentity | None, str | None]:
        if not self._guard.is_simulated and not self._guard.is_network_bound():
            if not self._ensure_network_for_recovery(timeout if timeout is not None else 10.0):
                return None, "camera Wi-Fi network unavailable"
        return self._inner.verify_identity(timeout=timeout)

    def ensure_rec_mode(self, *, timeout: float | None = None) -> tuple[bool, str]:
        return self._inner.ensure_rec_mode(timeout=timeout)

    def ensure_raw_capture(
        self,
        *,
        enforce: bool = True,
        timeout: float | None = None,
    ) -> RawConfigResult:
        return self._inner.ensure_raw_capture(enforce=enforce, timeout=timeout)

    def read_snapshot(self, *, timeout: float = 10.0) -> CameraSnapshot:
        return self._inner.read_snapshot(timeout=timeout)

    def read_shutter_speed(self) -> tuple[str | None, float | None]:
        return self._inner.read_shutter_speed()

    def take_picture(self, *, timeout: float = 40.0) -> ShutterResponse:
        # If Android already reported network loss BEFORE any shutter bytes were
        # written to a socket, this is definitively not triggered (safe retry after recovery).
        if not self._guard.is_simulated and not self._guard.is_network_bound():
            return ShutterResponse(
                outcome=ShutterCallOutcome.DEFINITIVE_RETRYABLE,
                error_code=40401,
                error_message="camera Wi-Fi lost before shutter transmission",
            )
        return self._inner.take_picture(timeout=timeout)

    def await_picture(self, *, timeout: float = 60.0) -> ShutterResponse:
        return self._inner.await_picture(timeout=timeout)


class _BridgeTrace:
    """Bounded trace listener translating engine state transitions to Android snapshots."""

    def __init__(self, controller: "AndroidSessionController") -> None:
        self._controller = controller
        self.records: deque[dict[str, Any]] = deque(maxlen=MAX_BRIDGE_TRACE_RECORDS)

    def event(self, kind: str, **fields: Any) -> None:
        entry = {"kind": kind, **fields}
        self.records.append(entry)
        if kind == "transition":
            machine = fields.get("machine")
            src = fields.get("src")
            dst = fields.get("dst")
            reason = fields.get("reason", "")
            self._controller.on_machine_transition(machine, src, dst, reason, fields)


class AndroidSessionController:
    """Single-session bridge object coordinating Python engine execution for Android."""

    def __init__(
        self,
        *,
        session_id: str,
        config_json: str,
        network_hooks: Any = None,
        snapshot_callback: Any = None,
        initial_network_bound: bool = False,
        initial_local_ipv4: str | None = None,
        policy: Policy = DEFAULT_POLICY,
    ) -> None:
        self.session_id = session_id
        self._config = json.loads(config_json)
        self._network_hooks = network_hooks
        self._snapshot_callback = snapshot_callback
        self._policy = policy

        mode_str = str(self._config.get("mode", "INTERVAL")).upper()
        self._mode = SchedulerMode.INTERVAL if mode_str == "INTERVAL" else SchedulerMode.IMMEDIATE
        self._target_frames = int(self._config.get("targetFrames", 1))
        if not (1 <= self._target_frames <= MAX_SESSION_FRAMES):
            raise ValueError(f"targetFrames must be in 1..{MAX_SESSION_FRAMES}")
        interval_val = self._config.get("intervalSeconds")
        self._interval_s = float(interval_val) if interval_val is not None else None
        self._require_raw = bool(self._config.get("requireRaw", True))
        self._enforce_raw = bool(self._config.get("enforceRaw", True))
        self._raw_confirmed = bool(self._config.get("rawConfirmedOnCamera", False))
        self._auto_refill_immediate = bool(self._config.get("autoRefillImmediate", True))
        self._endpoint = str(self._config.get("endpointOverride") or "")
        self._is_simulated = bool(self._config.get("isSimulated", False)) or (
            "127.0.0.1" in self._endpoint or "localhost" in self._endpoint
        )

        self._guard = _SocketPoolGuard(
            is_simulated=self._is_simulated,
            network_bound=initial_network_bound,
            local_ipv4=initial_local_ipv4,
        )
        self._clock = AndroidInterruptibleClock()
        self._trace = _BridgeTrace(self)
        self._camera = AndroidCameraLink(
            endpoint=self._endpoint,
            guard=self._guard,
            network_hooks=network_hooks,
        )

        self._session = CaptureSession(
            self._camera,
            target_frames=self._target_frames,
            mode=self._mode,
            interval_s=self._interval_s,
            auto_refill_immediate=self._auto_refill_immediate,
            require_raw=self._require_raw,
            enforce_raw=self._enforce_raw,
            raw_confirmed_on_camera=self._raw_confirmed,
            policy=self._policy,
            clock=self._clock,
            trace=self._trace,
            intervention_handler=self._handle_intervention,
            on_frame_finalized=self._on_frame_finalized,
            on_frame_completed=self._on_frame_completed,
        )
        self._clock.set_idle_network_loss_handler(self._handle_idle_network_loss_on_worker)

        self._decision_cond = threading.Condition()
        self._pending_decision: UserDecision | None = None
        self._cancelled = False
        self._intervention_seq = 0
        self._active_intervention: dict[str, Any] | None = None
        self._recovery_attempt_token = 0
        self._current_recovery_attempt = 0
        self._last_error: str | None = None
        self._last_snapshot_sig: tuple[Any, ...] | None = None
        self._started_mono = time.monotonic()
        self._summary: SessionSummary | None = None

    def _handle_idle_network_loss_on_worker(self) -> None:
        """Runs strictly on the Python worker thread when woken from an idle sleep."""
        if (
            self._session.engine.state is EngineState.IDLE
            and not self._session.engine.has_active_transaction
            and self._session.recovery.is_inactive
        ):
            self._last_error = "Camera Wi-Fi network lost"
            self._session.engine.mark_unknown("Android camera Wi-Fi lost while idle")

    def on_machine_transition(
        self,
        machine: str | None,
        src: str | None,
        dst: str | None,
        reason: str,
        fields: dict[str, Any],
    ) -> None:
        if machine == "recovery":
            if dst == RecoveryState.RECOVERING.value:
                self._recovery_attempt_token += 1
                self._current_recovery_attempt = int(fields.get("attempt", 1 if src != dst else self._current_recovery_attempt + 1))
                self._clock.set_in_recovery(True)
                self._camera.set_recovery_context(in_recovery=True, attempt_token=self._recovery_attempt_token)
            else:
                self._current_recovery_attempt = 0
                self._clock.set_in_recovery(False)
                self._camera.set_recovery_context(in_recovery=False, attempt_token=self._recovery_attempt_token)
            if dst == RecoveryState.AWAITING_USER.value:
                self._last_error = reason
            self._emit_snapshot(force=True)
            return

        # Skip noisy scheduler self-loops to avoid unnecessary JNI bridge traffic.
        if machine == "scheduler" and src == dst:
            return
        if machine == "engine" and src == dst and dst == EngineState.WAITING_READY.value:
            return

        if machine in ("session", "engine"):
            if dst == EngineState.UNKNOWN.value and reason:
                self._last_error = reason
            self._emit_snapshot(force=(machine == "session"))

    def _on_frame_finalized(self, frame: LogicalFrame) -> None:
        self._emit_snapshot(force=True)

    def _on_frame_completed(self, frame: LogicalFrame) -> None:
        self._emit_snapshot(force=False)

    def _handle_intervention(self, req: InterventionRequest) -> UserDecision:
        with self._decision_cond:
            if self._cancelled:
                return UserDecision.TERMINATE
            self._intervention_seq += 1
            self._pending_decision = None
            self._active_intervention = {
                "sequence": self._intervention_seq,
                "phase": req.phase,
                "reason": req.reason,
                "critical": req.critical,
                "finalizedFrames": req.finalized_frames,
                "targetFrames": req.target_frames,
                "activeFrameId": req.active_frame_id,
            }
            self._last_error = req.reason

        self._emit_snapshot(force=True)

        with self._decision_cond:
            while self._pending_decision is None and not self._cancelled:
                self._decision_cond.wait()
            decision = UserDecision.TERMINATE if self._cancelled else (self._pending_decision or UserDecision.TERMINATE)
            self._pending_decision = None
            self._active_intervention = None

        self._emit_snapshot(force=True)
        return decision

    # ---- Commands from Kotlin (thread-safe, non-blocking)

    def request_cancel(self, reason: str = "Stopped by user") -> None:
        with self._decision_cond:
            self._cancelled = True
            self._pending_decision = UserDecision.TERMINATE
            self._decision_cond.notify_all()
        self._session.cancel(reason)
        self._clock.notify_wake()

    def submit_immediate(self) -> bool:
        accepted = self._session.submit_immediate()
        if accepted:
            self._clock.notify_wake()
        return accepted

    def submit_user_decision(self, decision_str: str) -> bool:
        normalized = decision_str.strip().upper()
        decision = UserDecision.RECONNECT if normalized == "RECONNECT" else UserDecision.TERMINATE
        with self._decision_cond:
            if self._active_intervention is None:
                return False
            self._pending_decision = decision
            self._decision_cond.notify_all()
        self._clock.notify_wake()
        return True

    def notify_network_lost(self, generation: int) -> None:
        self._guard.on_network_lost(generation)
        self._clock.notify_network_lost()

    def notify_network_bound(self, generation: int, local_ipv4: str | None) -> None:
        self._guard.on_network_bound(generation, local_ipv4)
        self._clock.clear_network_loss()

    # ---- Execution (runs on dedicated non-UI worker thread)

    def run_blocking(self) -> str:
        self._started_mono = time.monotonic()
        self._emit_snapshot(force=True)
        try:
            self._summary = self._session.run()
            self._emit_snapshot(force=True)
            return json.dumps(self._build_snapshot_dict())
        finally:
            self._guard.close_all()

    # ---- Snapshot projection

    def _estimate_remaining_s(self, finalized: int, elapsed_s: float) -> float | None:
        remaining = max(0, self._target_frames - finalized)
        if remaining == 0:
            return 0.0
        if self._mode is SchedulerMode.INTERVAL and self._interval_s is not None:
            per_frame = self._interval_s
            if finalized > 0:
                observed = elapsed_s / finalized
                per_frame = max(per_frame, observed)
            return round(remaining * per_frame, 1)
        if finalized > 0 and elapsed_s > 0:
            return round((elapsed_s / finalized) * remaining, 1)
        return None

    def _build_snapshot_dict(self) -> dict[str, Any]:
        sess = self._session
        elapsed_s = round(max(0.0, time.monotonic() - self._started_mono), 1)
        finalized = sess.finalized_count
        active_frame = sess.engine.active_frame
        raw_val = sess._raw_validation.as_dict() if sess._raw_validation is not None else None
        ident = sess.identity.as_dict() if sess.identity is not None else None
        summary_dict = self._summary.as_dict() if self._summary is not None else None

        return {
            "sessionId": self.session_id,
            "sessionState": sess.state.value,
            "engineState": sess.engine.state.value,
            "schedulerState": sess.scheduler.state.value,
            "recoveryState": sess.recovery.state.value,
            "mode": self._mode.value,
            "intervalSeconds": self._interval_s,
            "nextSlotRemainingSeconds": (
                round(sess.scheduler.seconds_until_due(), 3)
                if sess.state is SessionState.RUNNING
                and self._mode is SchedulerMode.INTERVAL
                and sess.scheduler.seconds_until_due() is not None
                else None
            ),
            "targetFrames": self._target_frames,
            "finalizedFrames": finalized,
            "acknowledged": sess._acknowledged,
            "failed": sess._failed,
            "ambiguous": sess._ambiguous,
            "currentFrameId": active_frame.frame_id if active_frame is not None else None,
            "activeEndpoint": sess._cached_endpoint or self._camera.endpoint or None,
            "cameraIdentity": ident,
            "rawValidation": raw_val,
            "recoveryEpisodes": sess.recovery.episodes,
            "recoveryAttempts": sess.recovery.total_attempts,
            "currentRecoveryAttempt": self._current_recovery_attempt,
            "intervention": self._active_intervention,
            "summary": summary_dict,
            "elapsedSeconds": elapsed_s,
            "estimatedRemainingSeconds": self._estimate_remaining_s(finalized, elapsed_s),
            "isSimulated": self._is_simulated,
            "lastError": self._last_error,
            "traceCount": len(self._trace.records),
            "updatedAtEpochMs": int(time.time() * 1000),
        }

    def _emit_snapshot(self, *, force: bool = False) -> None:
        if self._snapshot_callback is None:
            return
        snap = self._build_snapshot_dict()
        sig = (
            snap["sessionState"],
            snap["engineState"],
            snap["schedulerState"],
            snap["recoveryState"],
            snap["finalizedFrames"],
            snap["acknowledged"],
            snap["failed"],
            snap["ambiguous"],
            snap["currentFrameId"],
            snap["currentRecoveryAttempt"],
            snap["intervention"]["sequence"] if snap["intervention"] else 0,
            snap["summary"] is not None,
        )
        if not force and sig == self._last_snapshot_sig:
            return
        self._last_snapshot_sig = sig
        payload = json.dumps(snap)
        try:
            if callable(self._snapshot_callback):
                self._snapshot_callback(payload)
            else:
                self._snapshot_callback.onSnapshotJson(payload)
        except Exception:  # noqa: BLE001
            pass


# ---- Top-level Chaquopy entry points


def runtime_info_json() -> str:
    """Return engine and runtime version metadata for diagnostics."""
    import sys
    import engine

    return json.dumps(
        {
            "engineVersion": engine.__version__,
            "pythonVersion": sys.version.split()[0],
            "requestsVersion": requests.__version__,
            "maxSessionFrames": MAX_SESSION_FRAMES,
            "maxShutterAttempts": DEFAULT_POLICY.max_shutter_attempts,
            "maxFrameRequests": DEFAULT_POLICY.max_frame_requests,
            "recoveryMaxAttempts": DEFAULT_POLICY.recovery_max_attempts,
            "recoveryWindowSeconds": DEFAULT_POLICY.recovery_window_s,
        }
    )


def discover_and_verify_json(
    local_ipv4: str | None,
    endpoint_override: str | None,
    network_hooks: Any = None,
    is_simulated: bool = False,
) -> str:
    """Discover camera via SSDP (or connect directly) and verify identity + readiness."""
    guard = _SocketPoolGuard(
        is_simulated=is_simulated or bool(endpoint_override and ("127.0.0.1" in endpoint_override or "localhost" in endpoint_override)),
        network_bound=True,
        local_ipv4=local_ipv4,
    )
    link = AndroidCameraLink(
        endpoint=endpoint_override or "",
        guard=guard,
        network_hooks=network_hooks,
    )
    try:
        endpoint = endpoint_override or ""
        if not endpoint:
            candidates = link.discover(timeout=6.0)
            if not candidates:
                return json.dumps({"ok": False, "error": "No Sony camera discovered via SSDP on camera Wi-Fi"})
            endpoint = candidates[0].endpoint

        link.connect(endpoint)
        identity, err = link.verify_identity(timeout=8.0)
        if identity is None:
            return json.dumps({"ok": False, "endpoint": endpoint, "error": err or "Identity verification failed"})

        snap = link.read_snapshot(timeout=8.0)
        # On Sony A7 II (Smart Remote Control SR/4.30), camera boots NotReady until startRecMode.
        # Use the authoritative engine policy settle window (zero shutter calls) to confirm readiness.
        if snap.ok and snap.camera_status == "NotReady" and not snap.critical_intervention_reason:
            rec_ok, _ = link.ensure_rec_mode(timeout=8.0)
            if rec_ok:
                settle_deadline = time.monotonic() + DEFAULT_POLICY.rec_mode_settle_timeout_s
                while True:
                    snap = link.read_snapshot(timeout=8.0)
                    if snap.is_ready_for_capture or snap.critical_intervention_reason or not snap.ok:
                        break
                    remaining = settle_deadline - time.monotonic()
                    if remaining <= 0:
                        break
                    time.sleep(min(DEFAULT_POLICY.rec_mode_settle_interval_s, remaining))

        raw_res = link.ensure_raw_capture(enforce=False, timeout=8.0)
        battery_percent, battery_status, event_quality = _probe_extended_camera_info(link)
        actual_quality = raw_res.current_quality or snap.still_quality or event_quality
        return json.dumps(
            {
                "ok": True,
                "endpoint": identity.endpoint,
                "identity": identity.as_dict(),
                "cameraStatus": snap.camera_status,
                "readyForCapture": snap.is_ready_for_capture,
                "storageStatus": snap.storage_status,
                "criticalIntervention": snap.critical_intervention_reason,
                "rawValidation": raw_res.as_dict(),
                "stillQuality": actual_quality,
                "batteryPercent": battery_percent,
                "batteryStatus": battery_status,
                "snapshotLatencyMs": round(snap.latency_ms, 1),
                "isSimulated": link.is_simulated,
            }
        )
    except Exception as exc:  # noqa: BLE001
        return json.dumps({"ok": False, "error": f"{type(exc).__name__}: {exc}"})
    finally:
        guard.close_all()


def _probe_extended_camera_info(link: AndroidCameraLink) -> tuple[int | None, str | None, str | None]:
    """Read optional batteryInfo and stillQuality via a single non-polling getEvent v1.3 call.

    Never fails discovery if the camera firmware does not expose v1.3 or batteryInfo.
    """
    battery_percent: int | None = None
    battery_status: str | None = None
    still_quality: str | None = None
    try:
        camera = link._inner._camera
        if camera is None:
            return None, None, None
        versions = camera.capabilities.supported.get("getEvent", [])
        ver = "1.3" if "1.3" in versions else ("1.2" if "1.2" in versions else "1.0")
        ev = camera.rpc.call("getEvent", [False], version=ver, timeout=4.0)
        if ev.ok and isinstance(ev.result, list):
            for entry in ev.result:
                if not isinstance(entry, dict):
                    continue
                etype = entry.get("type")
                if etype == "stillQuality" and entry.get("stillQuality"):
                    still_quality = str(entry["stillQuality"])
                elif etype == "batteryInfo":
                    infos = entry.get("batteryInfo")
                    if isinstance(infos, list) and infos:
                        active = next(
                            (b for b in infos if isinstance(b, dict) and b.get("status") == "active"),
                            infos[0] if isinstance(infos[0], dict) else None,
                        )
                        if active:
                            num = active.get("levelNumer")
                            den = active.get("levelDenom")
                            if isinstance(num, (int, float)) and isinstance(den, (int, float)) and den > 0:
                                battery_percent = max(0, min(100, round(100.0 * float(num) / float(den))))
                            add_status = active.get("additionalStatus") or active.get("status")
                            if add_status:
                                battery_status = str(add_status)
        if still_quality is None and "getAvailableStillQuality" in camera.capabilities.available:
            sq = camera.rpc.call("getAvailableStillQuality", timeout=3.0)
            if sq.ok and isinstance(sq.result, list) and sq.result and isinstance(sq.result[0], dict):
                val = sq.result[0].get("stillQuality")
                if val:
                    still_quality = str(val)
    except Exception:  # noqa: BLE001
        pass
    return battery_percent, battery_status, still_quality


def refresh_battery_json(
    endpoint: str | None,
    local_ipv4: str | None,
    is_simulated: bool = False,
) -> str:
    """Single idle-only getEvent probe for fresh batteryInfo and stillQuality when opening camera menu."""
    if not endpoint:
        return json.dumps({"ok": False})
    sim = is_simulated or ("127.0.0.1" in endpoint or "localhost" in endpoint)
    guard = _SocketPoolGuard(is_simulated=sim, network_bound=True, local_ipv4=local_ipv4)
    try:
        link = AndroidCameraLink(endpoint=endpoint, guard=guard)
        link.connect(endpoint)
        camera = link._inner._camera
        if camera is None:
            return json.dumps({"ok": False})
        # Probe getEvent v1.3 first, falling back to v1.0 if camera firmware does not accept v1.3.
        battery_percent: int | None = None
        battery_status: str | None = None
        still_quality: str | None = None
        for ver in ("1.3", "1.0"):
            ev = camera.rpc.call("getEvent", [False], version=ver, timeout=3.0)
            if ev.ok and isinstance(ev.result, list):
                for entry in ev.result:
                    if not isinstance(entry, dict):
                        continue
                    etype = entry.get("type")
                    if etype == "stillQuality" and entry.get("stillQuality"):
                        still_quality = str(entry["stillQuality"])
                    elif etype == "batteryInfo":
                        infos = entry.get("batteryInfo")
                        if isinstance(infos, list) and infos:
                            active = next(
                                (b for b in infos if isinstance(b, dict) and b.get("status") == "active"),
                                infos[0] if isinstance(infos[0], dict) else None,
                            )
                            if active:
                                num = active.get("levelNumer")
                                den = active.get("levelDenom")
                                if isinstance(num, (int, float)) and isinstance(den, (int, float)) and den > 0:
                                    battery_percent = max(0, min(100, round(100.0 * float(num) / float(den))))
                                add_status = active.get("additionalStatus") or active.get("status")
                                if add_status:
                                    battery_status = str(add_status)
                break
        return json.dumps(
            {
                "ok": True,
                "batteryPercent": battery_percent,
                "batteryStatus": battery_status,
                "stillQuality": still_quality,
            }
        )
    except Exception:  # noqa: BLE001
        return json.dumps({"ok": False})
    finally:
        guard.close_all()


def create_session_controller(
    session_id: str,
    config_json: str,
    network_hooks: Any,
    snapshot_callback: Any,
    initial_network_bound: bool,
    initial_local_ipv4: str | None,
) -> AndroidSessionController:
    """Factory called by ChaquopyEngineBridge on Android."""
    return AndroidSessionController(
        session_id=session_id,
        config_json=config_json,
        network_hooks=network_hooks,
        snapshot_callback=snapshot_callback,
        initial_network_bound=initial_network_bound,
        initial_local_ipv4=initial_local_ipv4,
    )
