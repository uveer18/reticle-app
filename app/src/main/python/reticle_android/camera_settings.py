"""Explicit, idle-only Sony setting reads and writes over the bound Android transport."""

import json

from .bridge import AndroidCameraLink, AndroidRpcClient, _SocketPoolGuard


# Stable UI keys for familiar controls. The live method list determines which
# settings exist. Never construct a setter name from UI input.
_CONTROLS = {
    "ExposureMode": ("exposure", "Exposure mode"),
    "IsoSpeedRate": ("iso", "ISO"),
    "ShutterSpeed": ("shutter", "Shutter speed"),
    "FNumber": ("aperture", "Aperture"),
    "ExposureCompensation": ("ev", "Exposure compensation"),
    "WhiteBalance": ("wb", "White balance"),
    "FocusMode": ("focus", "Focus mode"),
    # Optional firmware extensions only. Never use stopLiveview (phone stream)
    # or PostviewImageSize (file transfer) to control the physical LCD.
    "AutoReview": ("review", "Auto review"),
    "FinderMonitor": ("finder", "Finder / monitor"),
    "MonitorDisplay": ("monitor", "Camera monitor"),
}


def _settings(methods):
    return {
        key: (suffix, title)
        for suffix, (key, title) in _CONTROLS.items()
        if "getAvailable" + suffix in methods and "set" + suffix in methods
    }


def _choices(key, result):
    """Map camera candidates to display labels and typed setter arguments."""
    if not result:
        return "", {}
    current = result[0]
    if isinstance(current, dict) and isinstance(current.get("candidate"), list):
        # Some firmware wraps the current value and its candidates in one object.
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
        index, high, low, step = result[:4]
        divisor = {1: 3, 2: 2}.get(step)
        if divisor is None or not 0 <= high - low <= 10000:
            return "", {}
        def label(i):
            return f"{i / divisor:+.1f} EV" if i else "0 EV"
        return label(index), {label(i): [i] for i in range(low, high + 1)}
    if not isinstance(values, list):
        return "", {}
    if key == "wb":
        # Sony v1.0 reports nested candidates. Kelvin is sent only for a supported range.
        def mode(item):
            return item.get("whiteBalanceMode") if isinstance(item, dict) else item
        options = {}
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
        return (f"{kelvin} K" if kelvin > 0 else mode(current)), options
    def display(value):
        if isinstance(value, bool):
            return "On" if value else "Off"
        return f"f/{value}" if key == "aperture" else str(value)
    return display(current), {display(x): [x] for x in values if isinstance(x, (str, int, float))}


def controls_json(endpoint, local_ipv4, simulated, udn, is_current, key=None, selection=None):
    guard = _SocketPoolGuard(is_simulated=simulated, network_bound=True, local_ipv4=local_ipv4)
    try:
        if not is_current.call():
            raise ValueError("Stale camera request")
        if key is not None and udn:
            link = AndroidCameraLink(endpoint=endpoint, guard=guard)
            link.connect(endpoint)
            identity, _ = link.verify_identity(timeout=4.0)
            if identity is None or identity.udn != udn:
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

        methods = available()

        def read(name):
            suffix, _ = methods[name]
            result = call("getAvailable" + suffix)
            if not isinstance(result, list):
                return "", {}
            try:
                return _choices(name, result)
            except (ValueError, TypeError, IndexError, KeyError, AttributeError):
                return "", {}

        if key is not None:
            if key not in methods:
                return json.dumps({"error": "Setting no longer available. Refresh the controls."})
            _, choices = read(key)
            if selection not in choices:
                return json.dumps({"error": "That value is no longer available. Refresh the controls."})
            if call("set" + methods[key][0], choices[selection]) not in ([0], []):
                return json.dumps({"error": "Change not confirmed. Check the camera and refresh."})
            methods = available()

        rows = []
        for name, (_, title) in methods.items():
            current, choices = read(name)
            if choices:
                rows.append(dict(key=name, title=title, value=current, options=list(choices)))
        message = None
        if key is not None and not any(row["key"] == key and row["value"] == selection for row in rows):
            message = "Camera has not confirmed this value yet. Refresh to check."
        return json.dumps({"controls": rows, "error": message})
    except Exception:
        return json.dumps({"error": "Could not verify camera settings. Check the connection and refresh."})
    finally:
        guard.close_all()
