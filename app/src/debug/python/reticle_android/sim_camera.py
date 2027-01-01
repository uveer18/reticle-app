"""Debug-only local Sony ScalarWebAPI HTTP simulator.

Packaged ONLY in the ``debug`` source set (excluded from ``release`` builds)
so Android UI, Foreground Service, Chaquopy bridge, and Android 16 Live Updates
can be exercised safely without actuating a physical Sony A7 II shutter.
"""

from __future__ import annotations

import json
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any


_METHODS = [
    ["getApplicationInfo", [], ["string", "string"], "1.0"],
    ["getVersions", [], ["string*"], "1.0"],
    ["getMethodTypes", ["string"], ["string*"], "1.0"],
    ["getAvailableApiList", [], ["string*"], "1.0"],
    ["getEvent", ["bool"], ["{...}*"], "1.0"],
    ["getEvent", ["bool"], ["{...}*"], "1.3"],
    ["startRecMode", [], ["int"], "1.0"],
    ["actTakePicture", [], ["string*"], "1.0"],
    ["awaitTakePicture", [], ["string*"], "1.0"],
    ["getShutterSpeed", [], ["string"], "1.0"],
]


class DebugSonySimulator:
    """Lightweight loopback Sony A7 II ScalarWebAPI test double."""

    def __init__(
        self,
        *,
        exposure_delay_s: float = 0.25,
        long_exposure_40403_count: int = 0,
        storage_status: str = "Normal",
        udn: str = "uuid:000000001000-1010-8000-SIMULATEDA7M2",
    ) -> None:
        self.exposure_delay_s = exposure_delay_s
        self.long_exposure_40403_count = long_exposure_40403_count
        self.storage_status = storage_status
        self.udn = udn
        self._lock = threading.Lock()
        self._remaining_40403 = 0
        self._shots = 0
        self.still_quality = "RAW+JPEG"
        self.settings = {
            "ShutterSpeed": ["1/100", ["1/25", "1/50", "1/100", "1/200", "1\"", "30\""]],
            "FNumber": ["4.0", ["2.8", "4.0", "5.6", "8.0"]],
            "IsoSpeedRate": ["AUTO", ["AUTO", "100", "200", "400", "800", "1600"]],
            "ExposureCompensation": [0, 6, -6, 1],
            "ExposureMode": ["Manual", ["Manual", "Aperture", "Shutter"]],
            "WhiteBalance": [
                {"whiteBalanceMode": "Auto WB", "colorTemperature": -1},
                [{"whiteBalanceMode": name, "colorTemperatureRange": []} for name in ("Auto WB", "Daylight", "Cloudy")],
            ],
            "FocusMode": ["AF-S", ["AF-S", "MF"]],
        }
        self._status = "IDLE"
        self._server: ThreadingHTTPServer | None = None
        self._thread: threading.Thread | None = None
        self.endpoint = ""

    def start(self) -> str:
        sim = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, format: str, *args: Any) -> None:  # noqa: A002
                return

            def do_POST(self) -> None:
                length = int(self.headers.get("Content-Length", "0"))
                raw = self.rfile.read(length) if length > 0 else b"{}"
                req = json.loads(raw.decode("utf-8"))
                method = req.get("method", "")
                req_id = req.get("id", 1)
                resp = sim._handle_rpc(method, req_id, req.get("params", []))
                body = json.dumps(resp).encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

        self._server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        port = self._server.server_address[1]
        self.endpoint = f"http://127.0.0.1:{port}/sony/camera"
        self._thread = threading.Thread(
            target=self._server.serve_forever,
            name="reticle-debug-sim",
            daemon=True,
        )
        self._thread.start()
        return self.endpoint

    def stop(self) -> None:
        if self._server is not None:
            try:
                self._server.shutdown()
                self._server.server_close()
            except Exception:  # noqa: BLE001
                pass
            self._server = None
        if self._thread is not None:
            self._thread.join(timeout=2.0)
            self._thread = None

    def _handle_rpc(self, method: str, req_id: int, params=None) -> dict[str, Any]:
        for suffix, values in self.settings.items():
            if method == "getAvailable" + suffix:
                return {"id": req_id, "result": values}
            if method == "set" + suffix and params:
                with self._lock:
                    if self._status != "IDLE":
                        return {"id": req_id, "error": [1, "Busy"]}
                    if suffix == "WhiteBalance":
                        values[0] = {"whiteBalanceMode": params[0], "colorTemperature": params[2]}
                    elif isinstance(values[0], dict) and "candidate" in values[0] and isinstance(params[0], dict):
                        updated = dict(values[0])
                        updated.update(params[0])
                        values[0] = updated
                    else:
                        values[0] = params[0]
                return {"id": req_id, "result": [0]}
        if method == "getApplicationInfo":
            return {"id": req_id, "result": ["Smart Remote Control SIM/1.0", "2.1.4"]}
        if method == "getVersions":
            return {"id": req_id, "result": [["1.0"]]}
        if method == "getMethodTypes":
            return {"id": req_id, "results": _METHODS}
        if method == "getAvailableApiList":
            return {
                "id": req_id,
                "result": [["getApplicationInfo", "getVersions", "getMethodTypes", "getAvailableApiList", "getEvent", "actTakePicture", "awaitTakePicture", "getShutterSpeed",
                            *[prefix + name for name in self.settings for prefix in ("getAvailable", "set")]]],
            }
        if method == "getShutterSpeed":
            return {"id": req_id, "result": [self.settings["ShutterSpeed"][0]]}
        if method == "startRecMode":
            with self._lock:
                self._status = "IDLE"
            return {"id": req_id, "result": [0]}
        if method == "getEvent":
            with self._lock:
                status = self._status
                storage = self.storage_status
            apis = ["getEvent", "getAvailableApiList"]
            if status == "IDLE":
                apis.append("actTakePicture")
            return {
                "id": req_id,
                "result": [
                    {"type": "availableApiList", "names": apis},
                    {"type": "cameraStatus", "cameraStatus": status},
                    {"type": "shootMode", "currentShootMode": "still"},
                    {"type": "shutterSpeed", "currentShutterSpeed": self.settings["ShutterSpeed"][0]},
                    {"type": "stillQuality", "stillQuality": self.still_quality},
                    {
                        "type": "batteryInfo",
                        "batteryInfo": [
                            {
                                "batteryID": "activeBattery",
                                "status": "active",
                                "additionalStatus": "normal",
                                "levelNumer": 3,
                                "levelDenom": 4,
                            }
                        ],
                    },
                    [{"type": "storageInformation", "storageID": "Memory Card 1" if storage == "Normal" else storage, "status": storage, "recordTarget": storage == "Normal", "numberOfRecordableImages": 500 if storage == "Normal" else 0}],
                ],
            }
        if method == "actTakePicture":
            if self.exposure_delay_s > 0:
                time.sleep(self.exposure_delay_s)
            with self._lock:
                if self.long_exposure_40403_count > 0:
                    self._remaining_40403 = self.long_exposure_40403_count
                    self._status = "StillCapturing"
                    return {"id": req_id, "error": [40403, "Long shooting"]}
                self._shots += 1
                shot_no = self._shots
                self._status = "IDLE"
            return {"id": req_id, "result": [[f"http://127.0.0.1/sim_postview_{shot_no}.jpg"]]}
        if method == "awaitTakePicture":
            if self.exposure_delay_s > 0:
                time.sleep(self.exposure_delay_s)
            with self._lock:
                if self._remaining_40403 > 1:
                    self._remaining_40403 -= 1
                    return {"id": req_id, "error": [40403, "Long shooting"]}
                self._remaining_40403 = 0
                self._shots += 1
                shot_no = self._shots
                self._status = "IDLE"
            return {"id": req_id, "result": [[f"http://127.0.0.1/sim_postview_{shot_no}.jpg"]]}
        return {"id": req_id, "error": [12, f"No Such Method: {method}"]}


_ACTIVE_SIM: DebugSonySimulator | None = None
_SIM_LOCK = threading.Lock()


def start_debug_simulator(exposure_delay_s: float = 0.25, long_exposure_40403: int = 0) -> str:
    global _ACTIVE_SIM
    with _SIM_LOCK:
        if _ACTIVE_SIM is not None:
            _ACTIVE_SIM.stop()
        _ACTIVE_SIM = DebugSonySimulator(
            exposure_delay_s=exposure_delay_s,
            long_exposure_40403_count=long_exposure_40403,
        )
        return _ACTIVE_SIM.start()


def stop_debug_simulator() -> None:
    global _ACTIVE_SIM
    with _SIM_LOCK:
        if _ACTIVE_SIM is not None:
            _ACTIVE_SIM.stop()
            _ACTIVE_SIM = None
