"""Explicit, idle-only Sony setting reads and writes over the bound Android transport."""

from __future__ import annotations

import json
import re

import requests

from engine.camera import parse_descriptor_device_ids

from .bridge import AndroidCameraLink, AndroidRpcClient, _SocketPoolGuard, _SourceAddressHttpAdapter

MAX_SHOOTING_CONTROLS = 7

# Ordered priority list of familiar camera controls. The live camera method list
# determines which settings exist, and results are strictly capped at MAX_SHOOTING_CONTROLS (7).
# Never construct a setter name from UI input.
_CONTROLS: list[tuple[str, str, str]] = [
    ("ShutterSpeed", "shutter", "Shutter speed"),
    ("FNumber", "aperture", "Aperture"),
    ("IsoSpeedRate", "iso", "ISO"),
    ("ExposureCompensation", "ev", "EV"),
    ("ContShootingMode", "drive", "Drive mode"),
    ("ExposureMode", "exposure", "Exposure mode"),
    ("WhiteBalance", "wb", "White balance"),
    ("FocusMode", "focus", "Focus mode"),
    ("SelfTimer", "timer", "Self-timer"),
    ("StillQuality", "quality", "File format"),
    # Optional firmware extensions only. Never use stopLiveview (phone stream)
    # or PostviewImageSize (file transfer) to control the physical LCD.
    ("AutoReview", "review", "Auto review"),
    ("FinderMonitor", "finder", "Finder / monitor"),
    ("MonitorDisplay", "monitor", "Camera monitor"),
]

_UUID_RE = re.compile(r"[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")


def _normalize_id(raw: str | None) -> str | None:
    if not raw:
        return None
    text = raw.strip()
    if not text:
        return None
    match = _UUID_RE.search(text)
    if match:
        return match.group(0).lower()
    return text.lower()


def _fetch_live_udn(descriptor_location: str, guard: _SocketPoolGuard, timeout: float = 3.0) -> str | None:
    """Re-read UPnP descriptor XML over the bound camera Wi-Fi interface to confirm live UDN."""
    sess = requests.Session()
    sess.trust_env = False
    try:
        if not guard.is_simulated:
            if not guard.is_network_bound() or not guard.local_ipv4:
                return None
            adapter = _SourceAddressHttpAdapter(guard.local_ipv4)
            sess.mount("http://", adapter)
            sess.mount("https://", adapter)
        resp = sess.get(descriptor_location, timeout=timeout)
        resp.raise_for_status()
        live_udn, live_serial = parse_descriptor_device_ids(resp.text)
        return live_udn or live_serial
    except Exception:  # noqa: BLE001
        return None
    finally:
        try:
            sess.close()
        except Exception:  # noqa: BLE001
            pass


def _settings(methods: set[str]) -> list[tuple[str, str, str]]:
    return [
        (key, suffix, title)
        for suffix, key, title in _CONTROLS
        if ("getAvailable" + suffix) in methods and ("set" + suffix) in methods
    ]


def _choices(key: str, result: list) -> tuple[str, dict[str, list]]:
    """Map camera candidates to display labels and typed setter arguments."""
    if not result:
        return "", {}
    current = result[0]
    if isinstance(current, dict) and isinstance(current.get("candidate"), list):
        # Some firmware wraps the current value and its candidates in one object
        # (e.g. ContShootingMode, StillQuality).
        fields = current.keys() - {"candidate"}
        if len(fields) != 1:
            return "", {}
        field = next(iter(fields))
        values = current["candidate"]
        return str(current[field]), {str(v): [{field: v}] for v in values}
    if len(result) < 2:
        return "", {}
    values = result[1]
    if key == "ev":
        if len(result) < 4:
            return "", {}
        index, high, low, step = result[:4]
        divisor = {1: 3, 2: 2}.get(step)
        if divisor is None or not 0 <= high - low <= 10000:
            return "", {}

        def label(i: int) -> str:
            return f"{i / divisor:+.1f} EV" if i else "0 EV"

        return label(index), {label(i): [i] for i in range(low, high + 1)}
    if not isinstance(values, list):
        return "", {}
    if key == "wb":
        # Sony v1.0 reports nested candidates. Kelvin is sent only for a supported range.
        def mode(item):
            return item.get("whiteBalanceMode") if isinstance(item, dict) else item

        options: dict[str, list] = {}
        for item in values:
            name = mode(item)
            if not isinstance(name, str):
                continue
            limits = item.get("colorTemperatureRange") if isinstance(item, dict) else None
            if limits:
                high, low, step = limits
                if step > 0 and 0 < low <= high <= 50000:
                    for k in range(low, high + 1, step):
                        options[f"{k} K"] = [name, True, k]
            else:
                options[name] = [name, False, -1]
        kelvin = current.get("colorTemperature", -1) if isinstance(current, dict) else -1
        return (f"{kelvin} K" if kelvin > 0 else str(mode(current))), options

    def display(value) -> str:
        if isinstance(value, bool):
            return "On" if value else "Off"
        if key == "aperture":
            return f"f/{value}"
        if key == "timer":
            return "Off" if value == 0 else f"{value}s"
        return str(value)

    return display(current), {display(x): [x] for x in values if isinstance(x, (str, int, float, bool))}


def controls_json(
    endpoint,
    local_ipv4,
    simulated,
    udn,
    is_current,
    key=None,
    selection=None,
    descriptor_location=None,
):
    guard = _SocketPoolGuard(is_simulated=simulated, network_bound=True, local_ipv4=local_ipv4)
    try:
        if not is_current.call():
            raise ValueError("Stale camera request")

        # Verify camera identity before applying a setting change.
        # Note: SonyCameraLink.verify_identity() only populates UDN when descriptor_location is known.
        if key is not None:
            link = AndroidCameraLink(endpoint=endpoint, guard=guard)
            link.connect(endpoint)
            identity, _ = link.verify_identity(timeout=4.0)
            if identity is None:
                return json.dumps({"error": "Camera unavailable. Reconnect before adjusting settings."})
            expected_id = _normalize_id(udn)
            if expected_id and descriptor_location:
                live_udn = _fetch_live_udn(descriptor_location, guard, timeout=3.0)
                live_id = _normalize_id(live_udn)
                if live_id is None or live_id != expected_id:
                    return json.dumps({"error": "Camera identity changed. Reconnect before adjusting settings."})
            elif expected_id and identity.udn:
                if _normalize_id(identity.udn) != expected_id:
                    return json.dumps({"error": "Camera identity changed. Reconnect before adjusting settings."})

        client = AndroidRpcClient(endpoint, guard=guard)

        def call(method, params=None):
            if not is_current.call():
                raise ValueError("Stale connection")
            reply = client.call(method, params, timeout=3.0)
            return reply.result if reply.ok else None

        def available():
            result = call("getAvailableApiList")
            if not result or not isinstance(result[0], list):
                raise ValueError("Camera unavailable")
            return _settings({name for name in result[0] if isinstance(name, str)})

        methods_list = available()
        methods_by_key = {k: (suffix, title) for k, suffix, title in methods_list}

        def read(name: str):
            suffix, _ = methods_by_key[name]
            result = call("getAvailable" + suffix)
            if not isinstance(result, list):
                return "", {}
            try:
                return _choices(name, result)
            except (ValueError, TypeError, IndexError, KeyError, AttributeError):
                return "", {}

        if key is not None:
            if key not in methods_by_key:
                return json.dumps({"error": "Setting no longer available. Refresh the controls."})
            _, choices = read(key)
            if selection not in choices:
                return json.dumps({"error": "That value is no longer available. Refresh the controls."})
            if call("set" + methods_by_key[key][0], choices[selection]) not in ([0], []):
                return json.dumps({"error": "Change not confirmed. Check the camera and refresh."})
            methods_list = available()
            methods_by_key = {k: (suffix, title) for k, suffix, title in methods_list}

        rows = []
        still_quality = None
        confirmed_selection = False
        for name, _, title in methods_list:
            current, choices = read(name)
            if name == "quality" and current:
                still_quality = current
            if key is not None and name == key and current == selection:
                confirmed_selection = True
            if choices and len(rows) < MAX_SHOOTING_CONTROLS:
                rows.append(dict(key=name, title=title, value=current, options=list(choices)))

        message = None
        if key is not None and not confirmed_selection:
            message = "Camera has not confirmed this value yet. Refresh to check."
        return json.dumps({"controls": rows, "stillQuality": still_quality, "error": message})
    except Exception:
        return json.dumps({"error": "Could not verify camera settings. Check the connection and refresh."})
    finally:
        guard.close_all()
