"""Deterministic Python engine regression + Android bridge integration tests.

Runs against:
- The pinned authoritative Reticle engine in ``vendor/reticle/``
- The Android bridge module in ``app/src/main/python/reticle_android/bridge.py``
- The debug Sony HTTP simulator in ``app/src/debug/python/reticle_android/sim_camera.py``

Executed with Python 3.11 (matching the Chaquopy Android runtime version).
"""

from __future__ import annotations

import json
import sys
import threading
import time
import tracemalloc
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(REPO_ROOT / "vendor" / "reticle"))
sys.path.insert(0, str(REPO_ROOT / "app" / "src" / "main" / "python"))
sys.path.insert(0, str(REPO_ROOT / "app" / "src" / "debug" / "python"))

from engine.camera import CameraIdentity, CameraSnapshot, ShutterCallOutcome, ShutterResponse  # noqa: E402
from engine.frame import FrameAllocator, FrameBudgetExhausted  # noqa: E402
from engine.policy import DEFAULT_POLICY, Policy  # noqa: E402
from engine.recovery import UserDecision  # noqa: E402
from engine.scheduler import CaptureScheduler, SchedulerMode  # noqa: E402
from engine.state import (  # noqa: E402
    ENGINE_TRANSITIONS,
    EngineState,
    FrameState,
    IllegalTransition,
    RecoveryState,
    SessionState,
    StateMachine,
)
from reticle_android.bridge import (  # noqa: E402
    AndroidRpcClient,
    AndroidSessionController,
    _SocketPoolGuard,
    discover_and_verify_json,
    runtime_info_json,
)
from reticle_android.sim_camera import DebugSonySimulator  # noqa: E402


class ControllableSonyServer:
    """Configurable loopback Sony HTTP server for fault-injection bridge tests."""

    def __init__(self) -> None:
        self.lock = threading.Lock()
        self.app_name = "Smart Remote Control SIM/4.30"
        self.api_version = "2.1.4"
        self.udn = "uuid:000000001000-1010-8000-TESTCAMERA01"
        self.camera_status = "IDLE"
        self.storage_status = "Normal"
        self.act_delay_s = 0.0
        self.await_delay_s = 0.0
        self.act_responses: list[dict[str, Any] | str] = []
        self.await_responses: list[dict[str, Any] | str] = []
        self.event_responses: list[dict[str, Any] | str] = []
        self.act_calls = 0
        self.await_calls = 0
        self.event_calls = 0
        self.act_entered = threading.Event()
        self.await_entered = threading.Event()
        self.server: ThreadingHTTPServer | None = None
        self.thread: threading.Thread | None = None
        self.endpoint = ""

    def start(self) -> str:
        ctrl = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, format: str, *args: Any) -> None:  # noqa: A002
                return

            def do_POST(self) -> None:
                length = int(self.headers.get("Content-Length", "0"))
                raw = self.rfile.read(length) if length > 0 else b"{}"
                req = json.loads(raw.decode("utf-8"))
                method = req.get("method", "")
                req_id = req.get("id", 1)
                resp = ctrl._dispatch(method, req_id)
                if resp == "DROP":
                    self.connection.close()
                    return
                body = json.dumps(resp).encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        port = self.server.server_address[1]
        self.endpoint = f"http://127.0.0.1:{port}/sony/camera"
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        return self.endpoint

    def stop(self) -> None:
        if self.server is not None:
            self.server.shutdown()
            self.server.server_close()
            self.server = None
        if self.thread is not None:
            self.thread.join(timeout=2.0)

    def _dispatch(self, method: str, req_id: int) -> dict[str, Any] | str:
        if method == "getApplicationInfo":
            return {"id": req_id, "result": [self.app_name, self.api_version]}
        if method == "getVersions":
            return {"id": req_id, "result": [["1.0"]]}
        if method == "getMethodTypes":
            return {
                "id": req_id,
                "results": [
                    ["getApplicationInfo", [], ["string", "string"], "1.0"],
                    ["getEvent", ["bool"], ["{...}*"], "1.0"],
                    ["actTakePicture", [], ["string*"], "1.0"],
                    ["awaitTakePicture", [], ["string*"], "1.0"],
                    ["getShutterSpeed", [], ["string"], "1.0"],
                ],
            }
        if method == "getAvailableApiList":
            return {"id": req_id, "result": [["getEvent", "actTakePicture", "awaitTakePicture", "getShutterSpeed"]]}
        if method == "getShutterSpeed":
            return {"id": req_id, "result": ["1/100"]}
        if method == "getEvent":
            with self.lock:
                self.event_calls += 1
                if self.event_responses:
                    nxt = self.event_responses.pop(0)
                    if nxt == "DROP":
                        return "DROP"
                    return {"id": req_id, **nxt}
                status = self.camera_status
                storage = self.storage_status
            apis = ["getEvent"] + (["actTakePicture"] if status == "IDLE" else [])
            return {
                "id": req_id,
                "result": [
                    {"type": "availableApiList", "names": apis},
                    {"type": "cameraStatus", "cameraStatus": status},
                    {"type": "shootMode", "currentShootMode": "still"},
                    {"type": "shutterSpeed", "currentShutterSpeed": "1/100"},
                    [{"type": "storageInformation", "storageID": storage, "status": storage, "recordTarget": storage == "Normal"}],
                ],
            }
        if method == "actTakePicture":
            with self.lock:
                self.act_calls += 1
                nxt = self.act_responses.pop(0) if self.act_responses else None
                delay = self.act_delay_s
            self.act_entered.set()
            if delay > 0:
                time.sleep(delay)
            if nxt == "DROP":
                return "DROP"
            if isinstance(nxt, dict):
                return {"id": req_id, **nxt}
            return {"id": req_id, "result": [["http://127.0.0.1/postview.jpg"]]}
        if method == "awaitTakePicture":
            with self.lock:
                self.await_calls += 1
                nxt = self.await_responses.pop(0) if self.await_responses else None
                delay = self.await_delay_s
            self.await_entered.set()
            if delay > 0:
                time.sleep(delay)
            if nxt == "DROP":
                return "DROP"
            if isinstance(nxt, dict):
                return {"id": req_id, **nxt}
            return {"id": req_id, "result": [["http://127.0.0.1/postview_long.jpg"]]}
        return {"id": req_id, "error": [12, f"Unsupported {method}"]}


class FakeNetworkHooks:
    def __init__(self, *, bound: bool = True, reconnect_results: list[bool] | None = None) -> None:
        self.bound = bound
        self.reconnect_results = list(reconnect_results or [])
        self.reconnect_calls = 0
        self.multicast_acquires = 0
        self.multicast_releases = 0
        self.controller: AndroidSessionController | None = None
        self.generation = 1

    def isNetworkBound(self) -> bool:
        return self.bound

    def getLocalIpv4(self) -> str:
        return "192.168.122.10"

    def acquireMulticastLock(self) -> bool:
        self.multicast_acquires += 1
        return True

    def releaseMulticastLock(self) -> None:
        self.multicast_releases += 1

    def requestCameraNetworkForRecovery(self, timeout_seconds: float) -> bool:
        self.reconnect_calls += 1
        ok = self.reconnect_results.pop(0) if self.reconnect_results else True
        if ok:
            self.bound = True
            self.generation += 1
            if self.controller is not None:
                self.controller.notify_network_bound(self.generation, "192.168.122.10")
        return ok


class EngineRegressionTests(unittest.TestCase):
    """Preserves authoritative vendor/reticle engine behavioral invariants."""

    def test_state_machine_rejects_illegal_transition(self) -> None:
        sm = StateMachine("engine", EngineState.UNKNOWN, ENGINE_TRANSITIONS)
        with self.assertRaises(IllegalTransition):
            sm.transition(EngineState.CAPTURING, "must not skip IDLE")

    def test_frame_budgets_are_non_resettable_and_ack_survives_readiness_fault(self) -> None:
        alloc = FrameAllocator(policy=DEFAULT_POLICY)
        frame = alloc.allocate()
        frame.consume_shutter_attempt()
        frame.record_retry("code 51")
        frame.consume_shutter_attempt()
        frame.record_retry("code 51")
        frame.consume_shutter_attempt()
        self.assertFalse(frame.can_attempt_shutter)
        with self.assertRaises(FrameBudgetExhausted):
            frame.consume_shutter_attempt()
        frame.acknowledge("ok")
        frame.note_post_ack_readiness_fault("WAITING_READY timeout")
        self.assertEqual(frame.state, FrameState.ACKNOWLEDGED)

    def test_immediate_queue_limit_and_interval_no_catchup_bursts(self) -> None:
        imm = CaptureScheduler(SchedulerMode.IMMEDIATE, target_count=10)
        self.assertEqual([imm.enqueue_immediate(now=0.0) for _ in range(7)], [True, True, True, True, True, False, False])

        interval = CaptureScheduler(SchedulerMode.INTERVAL, target_count=5, interval_s=5.0)
        interval.start(now=0.0)
        slot1 = interval.try_dispatch(gate_open=True, now=12.0)
        self.assertIsNotNone(slot1)
        assert slot1 is not None
        self.assertEqual(slot1.skipped_slots, 2)
        self.assertAlmostEqual(interval.next_due_at or 0.0, 15.0)

    def test_camera_identity_mismatch_rejected(self) -> None:
        cam_a = CameraIdentity(endpoint="http://192.168.122.1:8080/sony/camera", model_name="ILCE-7M2", udn="uuid:AAA")
        cam_b = CameraIdentity(endpoint="http://192.168.122.1:8080/sony/camera", model_name="ILCE-7M2", udn="uuid:BBB")
        cam_a_moved = CameraIdentity(endpoint="http://192.168.122.2:8080/sony/camera", model_name="ILCE-7M2", udn="uuid:AAA")
        self.assertFalse(cam_a.matches(cam_b))
        self.assertTrue(cam_a.matches(cam_a_moved))


class AndroidBridgeIntegrationTests(unittest.TestCase):
    """End-to-end deterministic tests for Android bridge, recovery, and simulator."""

    def test_idle_shooting_controls_use_live_values_and_never_fire(self):
        from reticle_android.camera_settings import controls_json

        class Guard:
            active = True

            def call(self):
                return self.active

        guard = Guard()
        sim = DebugSonySimulator()
        endpoint = sim.start()
        self.addCleanup(sim.stop)

        def request(key=None, value=None):
            return json.loads(controls_json(endpoint, None, True, None, guard, key, value))

        self.assertEqual(7, len(request()["controls"]))
        for key, value in [("iso", "400"), ("shutter", "1/25"), ("aperture", "f/5.6"),
                           ("wb", "Daylight"), ("ev", "+0.7 EV"), ("focus", "MF"), ("exposure", "Aperture")]:
            result = request(key, value)
            self.assertIsNone(result["error"])
            self.assertEqual(value, next(r["value"] for r in result["controls"] if r["key"] == key))
        # Add camera capabilities after connection, including numeric and string values.
        sim.settings["IsoSpeedRate"][1].append("12800")
        sim.settings["AutoReview"] = [2, [0, 2, 10]]
        sim.settings["FinderMonitor"] = ["Auto", ["Auto", "Viewfinder", "Monitor"]]
        sim.settings["WhiteBalance"][1].append(
            {"whiteBalanceMode": "Color Temperature", "colorTemperatureRange": [9900, 2500, 100]})
        rows = {r["key"]: r for r in request()["controls"]}
        self.assertEqual("12800", rows["iso"]["options"][-1])
        self.assertIn("9900 K", rows["wb"]["options"])
        self.assertIsNone(request("review", "0")["error"])
        self.assertEqual(0, sim.settings["AutoReview"][0])
        self.assertIsNone(request("finder", "Viewfinder")["error"])
        sim.settings.pop("FinderMonitor")
        self.assertTrue(request("finder", "Auto")["error"])
        self.assertTrue(request("iso", "999")["error"])
        self.assertTrue(request("actTakePicture", "0")["error"])
        guard.active = False
        self.assertTrue(request("iso", "800")["error"])
        self.assertEqual("400", sim.settings["IsoSpeedRate"][0])
        self.assertEqual(0, sim._shots)

    def test_runtime_info_and_debug_simulator_session(self) -> None:
        info = json.loads(runtime_info_json())
        self.assertEqual(info["maxSessionFrames"], 9999)
        self.assertEqual(info["maxShutterAttempts"], 3)
        self.assertEqual(info["maxFrameRequests"], 20)

        sim = DebugSonySimulator(exposure_delay_s=0.01, long_exposure_40403_count=1)
        endpoint = sim.start()
        try:
            disc = json.loads(discover_and_verify_json(None, endpoint, None, True))
            self.assertTrue(disc["ok"])
            self.assertTrue(disc["readyForCapture"])

            snapshots: list[dict[str, Any]] = []
            cfg = json.dumps({
                "mode": "INTERVAL",
                "targetFrames": 3,
                "intervalSeconds": 0.05,
                "rawConfirmedOnCamera": True,
                "endpointOverride": endpoint,
                "isSimulated": True,
            })
            ctrl = AndroidSessionController(
                session_id="S-sim-1",
                config_json=cfg,
                snapshot_callback=lambda s: snapshots.append(json.loads(s)),
                initial_network_bound=True,
            )
            final = json.loads(ctrl.run_blocking())
            self.assertEqual(final["sessionState"], "COMPLETED")
            self.assertEqual(final["finalizedFrames"], 3)
            self.assertEqual(final["acknowledged"], 3)
            self.assertEqual(final["failed"], 0)
            self.assertEqual(final["ambiguous"], 0)
            self.assertGreaterEqual(len(snapshots), 4)
        finally:
            sim.stop()

    def test_cellular_fallback_strictly_blocked_when_unbound(self) -> None:
        guard = _SocketPoolGuard(is_simulated=False, network_bound=False)
        client = AndroidRpcClient("http://192.168.122.1:8080/sony/camera", guard=guard)
        result = client.call("getEvent", [False])
        self.assertFalse(result.ok)
        self.assertIn("blocked cellular fallback", result.transport_error or "")
        guard.close_all()

    def test_source_ip_binding_blocks_unbound_or_missing_interface_sockets(self) -> None:
        # 1. Bound flag True but missing local Wi-Fi IPv4 -> refused before socket creation
        guard_no_ip = _SocketPoolGuard(is_simulated=False, network_bound=True, local_ipv4=None)
        client_no_ip = AndroidRpcClient("http://192.168.122.1:8080/sony/camera", guard=guard_no_ip)
        res_no_ip = client_no_ip.call("getEvent", [False])
        self.assertFalse(res_no_ip.ok)
        self.assertIn("local IPv4 unavailable", res_no_ip.transport_error or "")
        guard_no_ip.close_all()

        # 2. Bound to an IP not owned by any active OS interface (simulates wlan0 disappearing mid-call)
        # -> kernel rejects bind() immediately instead of falling back to default/cellular route!
        guard_stale_ip = _SocketPoolGuard(is_simulated=False, network_bound=True, local_ipv4="192.0.2.254")
        client_stale = AndroidRpcClient("http://192.168.122.1:8080/sony/camera", guard=guard_stale_ip)
        res_stale = client_stale.call("getEvent", [False], timeout=1.0)
        self.assertFalse(res_stale.ok)
        self.assertIsNotNone(res_stale.transport_error)
        guard_stale_ip.close_all()

    def test_raw_gate_and_critical_storage_trigger_intervention_and_terminate(self) -> None:
        server = ControllableSonyServer()
        server.storage_status = "No Media"
        endpoint = server.start()
        try:
            interventions: list[dict[str, Any]] = []
            cfg = json.dumps({
                "mode": "IMMEDIATE",
                "targetFrames": 2,
                "rawConfirmedOnCamera": True,
                "endpointOverride": endpoint,
                "isSimulated": True,
            })
            ctrl = AndroidSessionController(
                session_id="S-storage",
                config_json=cfg,
                snapshot_callback=lambda s: _capture_intervention(s, interventions, ctrl, "TERMINATE"),
                initial_network_bound=True,
            )
            final = json.loads(ctrl.run_blocking())
            self.assertEqual(final["sessionState"], "TERMINATED")
            self.assertEqual(server.act_calls, 0)
            self.assertEqual(len(interventions), 1)
            self.assertTrue(interventions[0]["critical"])
            self.assertIn("No Media", interventions[0]["reason"])
        finally:
            server.stop()

    def test_network_loss_during_capture_marks_ambiguous_never_retriggers_and_recovers(self) -> None:
        server = ControllableSonyServer()
        # Frame 1 drops mid-shutter -> AMBIGUOUS; Frame 2 succeeds after recovery.
        server.act_responses = ["DROP"]
        endpoint = server.start()
        try:
            fast_policy = Policy(recovery_attempt_delays_s=(0.0, 0.05, 0.05))
            cfg = json.dumps({
                "mode": "IMMEDIATE",
                "targetFrames": 2,
                "rawConfirmedOnCamera": True,
                "endpointOverride": endpoint,
                "isSimulated": True,
            })
            ctrl = AndroidSessionController(
                session_id="S-amb",
                config_json=cfg,
                initial_network_bound=True,
                policy=fast_policy,
            )
            final = json.loads(ctrl.run_blocking())
            self.assertEqual(final["sessionState"], "COMPLETED")
            self.assertEqual(final["finalizedFrames"], 2)
            self.assertEqual(final["ambiguous"], 1)
            self.assertEqual(final["acknowledged"], 1)
            self.assertEqual(final["failed"], 0)
            # Exactly 2 shutter calls total (ambiguous F0001 was NEVER retriggered!)
            self.assertEqual(server.act_calls, 2)
            self.assertEqual(final["summary"]["recovery"]["successful"], 1)
        finally:
            server.stop()

    def test_network_loss_while_idle_wakes_and_recovers_via_android_hooks(self) -> None:
        server = ControllableSonyServer()
        endpoint = server.start()
        try:
            fast_policy = Policy(recovery_attempt_delays_s=(0.0, 0.05, 0.05))
            hooks = FakeNetworkHooks(bound=True, reconnect_results=[False, True])
            cfg = json.dumps({
                "mode": "INTERVAL",
                "targetFrames": 2,
                "intervalSeconds": 2.0,
                "rawConfirmedOnCamera": True,
                "endpointOverride": endpoint,
                "isSimulated": False,  # Exercise hardware network gate & recovery hooks against loopback server
            })
            ctrl = AndroidSessionController(
                session_id="S-idle-loss",
                config_json=cfg,
                network_hooks=hooks,
                initial_network_bound=True,
                initial_local_ipv4="127.0.0.1",
                policy=fast_policy,
            )
            hooks.controller = ctrl
            # Force non-simulated guard on loopback for this test to validate hardware gate + hooks!
            ctrl._guard._is_simulated = False
            ctrl._guard._bound = True

            lost_triggered = threading.Event()

            def on_snap(raw: str) -> None:
                snap = json.loads(raw)
                if snap["acknowledged"] == 1 and not lost_triggered.is_set():
                    lost_triggered.set()
                    hooks.bound = False
                    ctrl.notify_network_lost(2)

            ctrl._snapshot_callback = on_snap
            t0 = time.monotonic()
            final = json.loads(ctrl.run_blocking())
            elapsed = time.monotonic() - t0

            self.assertEqual(final["sessionState"], "COMPLETED")
            self.assertEqual(final["acknowledged"], 2)
            # Recovery took 2 attempts (1 failed reconnect + 1 succeeded) strictly inside Python RecoveryManager
            self.assertEqual(hooks.reconnect_calls, 2)
            self.assertEqual(final["summary"]["recovery"]["attempts"], 2)
            self.assertEqual(final["summary"]["recovery"]["successful"], 1)
            self.assertLess(elapsed, 4.0)
        finally:
            server.stop()

    def test_recovery_exhausted_preserves_3_attempt_budget_and_awaits_user_decision(self) -> None:
        server = ControllableSonyServer()
        server.act_responses = ["DROP"]
        endpoint = server.start()
        try:
            fast_policy = Policy(recovery_attempt_delays_s=(0.0, 0.02, 0.02))
            hooks = FakeNetworkHooks(bound=True, reconnect_results=[False, False, False, True])
            interventions: list[dict[str, Any]] = []
            cfg = json.dumps({
                "mode": "IMMEDIATE",
                "targetFrames": 2,
                "rawConfirmedOnCamera": True,
                "endpointOverride": endpoint,
                "isSimulated": False,
            })
            ctrl = AndroidSessionController(
                session_id="S-exhaust",
                config_json=cfg,
                network_hooks=hooks,
                initial_network_bound=True,
                initial_local_ipv4="127.0.0.1",
                policy=fast_policy,
            )
            hooks.controller = ctrl
            ctrl._guard._is_simulated = False
            ctrl._guard._bound = True

            dropped = threading.Event()

            def on_snap(raw: str) -> None:
                snap = json.loads(raw)
                if snap["ambiguous"] == 1 and not dropped.is_set():
                    dropped.set()
                    hooks.bound = False
                    ctrl.notify_network_lost(2)
                if snap.get("intervention") is not None:
                    interventions.append(snap["intervention"])
                    # User authorizes RECONNECT on the 4th attempt (which succeeds)
                    threading.Thread(target=lambda: ctrl.submit_user_decision("RECONNECT"), daemon=True).start()

            ctrl._snapshot_callback = on_snap
            final = json.loads(ctrl.run_blocking())
            self.assertEqual(final["sessionState"], "COMPLETED")
            self.assertEqual(final["ambiguous"], 1)
            self.assertEqual(final["acknowledged"], 1)
            self.assertEqual(len(interventions), 1)
            # 3 automatic attempts + 1 user-authorized reconnect attempt = 4 total
            self.assertEqual(hooks.reconnect_calls, 4)
            self.assertEqual(final["summary"]["recovery"]["attempts"], 4)
            self.assertEqual(final["summary"]["recovery"]["user_interventions"], 1)
        finally:
            server.stop()

    def test_cancel_while_waiting_and_cancel_during_active_exposure(self) -> None:
        # 1. Cancel while waiting in a 30s interval
        server = ControllableSonyServer()
        endpoint = server.start()
        try:
            cfg = json.dumps({
                "mode": "INTERVAL",
                "targetFrames": 5,
                "intervalSeconds": 30.0,
                "rawConfirmedOnCamera": True,
                "endpointOverride": endpoint,
                "isSimulated": True,
            })
            ctrl = AndroidSessionController(session_id="S-cancel-wait", config_json=cfg, initial_network_bound=True)

            def cancel_after_first(raw: str) -> None:
                snap = json.loads(raw)
                if snap["acknowledged"] == 1:
                    ctrl.request_cancel("user stopped while waiting")

            ctrl._snapshot_callback = cancel_after_first
            t0 = time.monotonic()
            final = json.loads(ctrl.run_blocking())
            self.assertEqual(final["sessionState"], "TERMINATED")
            self.assertEqual(final["acknowledged"], 1)
            self.assertEqual(server.act_calls, 1)
            self.assertLess(time.monotonic() - t0, 2.0)
        finally:
            server.stop()

        # 2. Cancel during active 40403 long exposure
        server2 = ControllableSonyServer()
        server2.act_responses = [{"error": [40403, "Long shooting"]}]
        server2.await_delay_s = 0.25
        server2.await_responses = [{"error": [40403, "Still capturing"]}]
        endpoint2 = server2.start()
        try:
            cfg2 = json.dumps({
                "mode": "IMMEDIATE",
                "targetFrames": 3,
                "rawConfirmedOnCamera": True,
                "endpointOverride": endpoint2,
                "isSimulated": True,
            })
            ctrl2 = AndroidSessionController(session_id="S-cancel-exp", config_json=cfg2, initial_network_bound=True)
            worker_res: list[dict[str, Any]] = []
            t = threading.Thread(target=lambda: worker_res.append(json.loads(ctrl2.run_blocking())))
            t.start()
            self.assertTrue(server2.await_entered.wait(timeout=3.0))
            ctrl2.request_cancel("user stopped during long exposure")
            t.join(timeout=5.0)
            self.assertFalse(t.is_alive())
            final2 = worker_res[0]
            self.assertEqual(final2["sessionState"], "TERMINATED")
            self.assertEqual(server2.act_calls, 1)
            self.assertEqual(final2["ambiguous"], 1)
        finally:
            server2.stop()

    def test_repeated_sessions_cleanup_and_bounded_memory(self) -> None:
        sim = DebugSonySimulator(exposure_delay_s=0.0)
        endpoint = sim.start()
        tracemalloc.start()
        try:
            baseline_cur, _ = tracemalloc.get_traced_memory()
            for idx in range(5):
                cfg = json.dumps({
                    "mode": "IMMEDIATE",
                    "targetFrames": 10,
                    "rawConfirmedOnCamera": True,
                    "endpointOverride": endpoint,
                    "isSimulated": True,
                })
                ctrl = AndroidSessionController(session_id=f"S-mem-{idx}", config_json=cfg, initial_network_bound=True)
                final = json.loads(ctrl.run_blocking())
                self.assertEqual(final["sessionState"], "COMPLETED")
                self.assertEqual(final["acknowledged"], 10)
                self.assertEqual(len(ctrl._guard._sessions), 0)
            after_cur, peak = tracemalloc.get_traced_memory()
            growth_kib = (after_cur - baseline_cur) / 1024.0
            self.assertLess(growth_kib, 2048.0, f"Unexpected memory growth: {growth_kib:.1f} KiB")
        finally:
            tracemalloc.stop()
            sim.stop()

    def test_snapshot_exposes_interval_and_next_slot_without_extra_sony_calls(self) -> None:
        server = ControllableSonyServer()
        endpoint = server.start()
        try:
            snapshots: list[dict[str, Any]] = []
            cfg = json.dumps({
                "mode": "INTERVAL",
                "targetFrames": 2,
                "intervalSeconds": 1.2,
                "rawConfirmedOnCamera": True,
                "endpointOverride": endpoint,
                "isSimulated": True,
            })
            ctrl = AndroidSessionController(
                session_id="S-deadline-check",
                config_json=cfg,
                snapshot_callback=lambda s: snapshots.append(json.loads(s)),
                initial_network_bound=True,
            )
            final = json.loads(ctrl.run_blocking())
            self.assertEqual(final["sessionState"], "COMPLETED")
            self.assertEqual(final["acknowledged"], 2)
            # Every running snapshot carries authoritative intervalSeconds, and waiting snapshots
            # carry a bounded non-negative nextSlotRemainingSeconds for smooth UI hand interpolation.
            interval_snaps = [s for s in snapshots if s.get("intervalSeconds") is not None]
            self.assertTrue(interval_snaps, "Expected intervalSeconds in session snapshots")
            self.assertAlmostEqual(interval_snaps[0]["intervalSeconds"], 1.2, places=2)
            waiting_snaps = [
                s for s in snapshots
                if s.get("nextSlotRemainingSeconds") is not None and s["nextSlotRemainingSeconds"] > 0.0
            ]
            self.assertTrue(waiting_snaps, "Expected nextSlotRemainingSeconds during interval wait")
            self.assertLessEqual(waiting_snaps[0]["nextSlotRemainingSeconds"], 1.25)
            # Zero polling between scheduled slots: 2 frames should stay well within bounded API calls.
            self.assertEqual(server.act_calls, 2)
            self.assertLessEqual(final["summary"]["total_api_requests"], 6)
        finally:
            server.stop()

    def test_camera_controls_apply_cap_battery_and_format(self) -> None:
        from reticle_android.camera_settings import MAX_SHOOTING_CONTROLS, controls_json

        sim = DebugSonySimulator(exposure_delay_s=0.0)
        sim.settings["ContShootingMode"] = [
            {"contShootingMode": "Single", "candidate": ["Single", "Continuous", "Spd Priority Cont."]},
        ]
        sim.settings["SelfTimer"] = [0, [0, 2, 10]]
        endpoint = sim.start()
        try:
            disc = json.loads(discover_and_verify_json(None, endpoint, None, True))
            self.assertTrue(disc["ok"])
            self.assertEqual(disc["stillQuality"], "RAW+JPEG")
            self.assertEqual(disc["batteryPercent"], 75)

            class AlwaysCurrent:
                def call(self) -> bool:
                    return True

            # Initial read: 9 available controls on sim, capped strictly at MAX_SHOOTING_CONTROLS (7), includes EV & Drive mode
            read_res = json.loads(
                controls_json(endpoint, "127.0.0.1", True, sim.udn, AlwaysCurrent(), None, None, None)
            )
            self.assertIsNone(read_res.get("error"))
            rows = read_res["controls"]
            self.assertEqual(len(rows), MAX_SHOOTING_CONTROLS)
            keys = [r["key"] for r in rows]
            self.assertIn("ev", keys)
            self.assertIn("drive", keys)

            # Applying a setting with real UDN succeeds (regression test for false identity mismatch bug)
            apply_res = json.loads(
                controls_json(endpoint, "127.0.0.1", True, sim.udn, AlwaysCurrent(), "drive", "Continuous", None)
            )
            self.assertIsNone(apply_res.get("error"))
            drive_row = next(r for r in apply_res["controls"] if r["key"] == "drive")
            self.assertEqual(drive_row["value"], "Continuous")

            # Applying EV works too
            ev_res = json.loads(
                controls_json(endpoint, "127.0.0.1", True, sim.udn, AlwaysCurrent(), "ev", "+1.0 EV", None)
            )
            self.assertIsNone(ev_res.get("error"))
            ev_row = next(r for r in ev_res["controls"] if r["key"] == "ev")
            self.assertEqual(ev_row["value"], "+1.0 EV")
        finally:
            sim.stop()


def _capture_intervention(
    raw: str,
    bucket: list[dict[str, Any]],
    ctrl: AndroidSessionController,
    decision: str,
) -> None:
    snap = json.loads(raw)
    if snap.get("intervention") is not None and not bucket:
        bucket.append(snap["intervention"])
        threading.Thread(target=lambda: ctrl.submit_user_decision(decision), daemon=True).start()


if __name__ == "__main__":
    unittest.main(verbosity=2)
