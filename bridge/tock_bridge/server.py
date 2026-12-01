"""
server.py – Flask HTTP API for Tock Bridge.

All authenticated request/response bodies are AES-256-GCM encrypted (base64-encoded),
and every authenticated request carries an X-Tock-Sig HMAC-SHA256 header.

Pairing flow (Mobile displays 6-digit PIN -> User enters PIN in Desktop app):
  1. Mobile POSTs /pair_init  { "pin": "482910", "device_name": "Pixel 8" }
  2. User clicks "Enter Pairing Code..." in Desktop menu bar / tray and enters "482910"
  3. Mobile polls GET /pair_status?pin=482910 -> receives { "paired": true, "session_key": "..." }
"""

import os
import json
import sys
import time
import base64
import threading
from pathlib import Path
from flask import Flask, request, jsonify, Response

import crypto
import config as cfg_mod
import system_stats
import agent_approvals

config = cfg_mod.config
app = Flask(__name__)

# Platform-specific app module
if sys.platform == "darwin":
    import apps_mac as _apps_mod
elif sys.platform == "win32":
    import apps_windows as _apps_mod
else:
    import apps_linux as _apps_mod

_apps_lock = threading.Lock()
_app_cache: list = []
_app_cache_ts: float = 0.0
_app_cache_fp: str = ""
_CACHE_TTL = 300.0  # 5 minutes in memory
_DISK_CACHE = cfg_mod.CONFIG_DIR / "apps_cache_v3.json"

# Pending pairing state (set by mobile /pair_init, confirmed by desktop UI)
_pair_lock = threading.Lock()
_pending_pin: str = ""
_pending_device: str = ""
_pending_confirmed: bool = False


def clear_pending_pair():
    global _pending_pin, _pending_device, _pending_confirmed
    with _pair_lock:
        _pending_pin = ""
        _pending_device = ""
        _pending_confirmed = False


def has_pending_pair() -> tuple[bool, str]:
    with _pair_lock:
        return bool(_pending_pin) and not _pending_confirmed, _pending_device


def confirm_pairing_code(entered_pin: str) -> tuple[bool, str]:
    """Called by the desktop tray UI when the user enters the 6-digit code from mobile."""
    global _pending_confirmed
    cleaned = "".join(ch for ch in entered_pin if ch.isdigit())
    with _pair_lock:
        if not _pending_pin:
            return False, "No phone waiting to pair. Open Tock and swipe up first."
        if cleaned != _pending_pin:
            return False, "Incorrect pairing code. Check the code on your phone."
        _pending_confirmed = True
        config.mark_paired(_pending_device)
        return True, f"Paired with {_pending_device or 'Tock'}"


def _load_disk_cache() -> tuple[str, list]:
    if not _DISK_CACHE.exists():
        return "", []
    try:
        raw = json.loads(_DISK_CACHE.read_text())
        if isinstance(raw, dict):
            fp = str(raw.get("fp", ""))
            items = raw.get("apps", [])
        else:
            fp = ""
            items = raw
        apps = [
            _apps_mod.RemoteApp(
                id=it["id"],
                name=it["name"],
                icon_b64=it.get("icon_b64", ""),
                path=it["path"],
            )
            for it in items
        ]
        return fp, apps
    except Exception:
        return "", []


def _save_disk_cache(fp: str, apps: list):
    try:
        cfg_mod.CONFIG_DIR.mkdir(exist_ok=True)
        payload = {
            "fp": fp,
            "apps": [
                {"id": a.id, "name": a.name, "icon_b64": a.icon_b64, "path": a.path}
                for a in apps
            ],
        }
        tmp_path = _DISK_CACHE.with_suffix(".tmp")
        tmp_path.write_text(json.dumps(payload))
        os.replace(tmp_path, _DISK_CACHE)
    except Exception:
        pass


def _get_apps(force_refresh: bool = False):
    global _app_cache, _app_cache_ts, _app_cache_fp
    with _apps_lock:
        now = time.time()
        current_fp = (
            _apps_mod.discovery_fingerprint()
            if hasattr(_apps_mod, "discovery_fingerprint")
            else ""
        )

        if not force_refresh:
            if _app_cache and current_fp == _app_cache_fp and (now - _app_cache_ts) <= _CACHE_TTL:
                return _app_cache
            if not _app_cache:
                disk_fp, disk_apps = _load_disk_cache()
                if disk_apps and (not current_fp or disk_fp == current_fp):
                    _app_cache = disk_apps
                    _app_cache_fp = disk_fp
                    _app_cache_ts = now
                    return _app_cache

        discovered = _apps_mod.list_apps()
        _app_cache = discovered
        _app_cache_fp = current_fp
        _app_cache_ts = now
        if discovered:
            _save_disk_cache(current_fp, discovered)
        return _app_cache


def _apply_saved_order(apps: list, saved_order: list[str]) -> list:
    if not saved_order:
        return apps
    rank = {app_id: idx for idx, app_id in enumerate(saved_order)}
    ordered = [a for a in apps if a.id in rank]
    ordered.sort(key=lambda a: rank[a.id])
    new_apps = [a for a in apps if a.id not in rank]
    return ordered + new_apps


def _enc(data: dict | list) -> Response:
    raw = json.dumps(data).encode()
    ct = crypto.encrypt(config.session_key, raw)
    b64 = base64.b64encode(ct).decode()
    return Response(b64, mimetype="text/plain")


def _dec_body() -> dict | None:
    try:
        raw = base64.b64decode(request.data)
        plain = crypto.decrypt(config.session_key, raw)
        return json.loads(plain)
    except Exception:
        return None


def _verify_sig() -> bool:
    sig = request.headers.get("X-Tock-Sig", "")
    return crypto.hmac_verify(config.session_key, request.data, sig)


# ─── Routes ───────────────────────────────────────────────────────────────────

@app.get("/ping")
def ping():
    import socket
    return jsonify({
        "status": "ok",
        "hostname": socket.gethostname(),
        "paired": config.is_paired(),
        "fingerprint": _fingerprint(),
    })


def _fingerprint() -> str:
    import hashlib
    return hashlib.sha256(config.pairing_key).hexdigest()[:16]


@app.post("/pair_init")
def pair_init():
    """Mobile registers its displayed 6-digit PIN and device name."""
    global _pending_pin, _pending_device, _pending_confirmed
    body = request.get_json(force=True, silent=True) or {}
    pin = str(body.get("pin", "")).strip()
    device_name = str(body.get("device_name", "Phone")).strip()
    if len(pin) != 6 or not pin.isdigit():
        return jsonify({"error": "invalid_pin"}), 400

    with _pair_lock:
        _pending_pin = pin
        _pending_device = device_name
        _pending_confirmed = False

    return jsonify({"status": "waiting_for_desktop"})


@app.get("/pair_status")
def pair_status():
    """Mobile polls this to see if the user entered the matching PIN on desktop."""
    pin = request.args.get("pin", "").strip()
    with _pair_lock:
        if _pending_confirmed and pin == _pending_pin:
            return jsonify({
                "paired": True,
                "session_key": config.session_key.hex(),
                "fingerprint": _fingerprint(),
            })
    return jsonify({"paired": False})


@app.route("/pair", methods=["GET", "POST"])
def pair_web_fallback():
    """Loopback-only browser fallback for entering the 6-digit pairing PIN."""
    if not _is_loopback():
        return jsonify({"error": "loopback_only"}), 403
    msg = ""
    ok = False
    if request.method == "POST":
        code = str(request.form.get("pin", "")).strip()
        ok, msg = confirm_pairing_code(code)
    status_html = (
        f'<p style="color:{"#22c55e" if ok else "#ef4444"};font-weight:600">{msg}</p>'
        if msg else ""
    )
    html = f"""<!doctype html>
<html><head><meta charset="utf-8"><title>Pair Tock Phone</title>
<style>body{{font-family:system-ui,sans-serif;background:#14191c;color:#f8f7f9;display:flex;justify-content:center;align-items:center;height:100vh;margin:0}}
.card{{background:#1e252a;padding:28px 32px;border-radius:14px;width:320px;box-shadow:0 12px 32px rgba(0,0,0,.4)}}
input{{width:100%;box-sizing:border-box;font-size:24px;letter-spacing:6px;text-align:center;padding:10px;border-radius:8px;border:1px solid #3a444c;background:#14191c;color:#fff;margin:14px 0}}
button{{width:100%;padding:10px;border:0;border-radius:8px;background:#ff4411;color:#fff;font-size:15px;font-weight:600;cursor:pointer}}</style>
</head><body><div class="card">
<h2 style="margin:0 0 8px">Pair Tock Phone</h2>
<p style="margin:0;color:#b0b8bf;font-size:14px">Enter the 6-digit code shown on your phone:</p>
<form method="post">
<input name="pin" maxlength="6" inputmode="numeric" autofocus autocomplete="off" placeholder="000000" />
<button type="submit">Pair Device</button>
</form>{status_html}</div></body></html>"""
    return Response(html, mimetype="text/html")


@app.get("/apps")
def get_apps():
    if not config.is_paired():
        return jsonify({"error": "not_paired"}), 401
    if not _verify_sig():
        return jsonify({"error": "bad_sig"}), 403

    force = request.args.get("refresh") == "1"
    apps = _get_apps(force_refresh=force)
    pinned = config.get_pinned_apps()
    if pinned:
        apps = [a for a in apps if a.id in pinned]
    apps = _apply_saved_order(apps, config.get_app_order())

    payload = [
        {"id": a.id, "name": a.name, "icon_b64": a.icon_b64}
        for a in apps
    ]
    return _enc(payload)


@app.post("/launch")
def launch():
    if not config.is_paired():
        return jsonify({"error": "not_paired"}), 401
    if not _verify_sig():
        return jsonify({"error": "bad_sig"}), 403

    body = _dec_body()
    if not body:
        return jsonify({"error": "bad_body"}), 400

    app_id = body.get("id", "")
    apps = _get_apps()
    ok = _apps_mod.launch_app(app_id, apps)
    return _enc({"ok": ok})


@app.post("/pin_apps")
def pin_apps():
    if not config.is_paired():
        return jsonify({"error": "not_paired"}), 401
    if not _verify_sig():
        return jsonify({"error": "bad_sig"}), 403

    body = _dec_body()
    if not body or "ids" not in body:
        return jsonify({"error": "bad_body"}), 400

    config.set_pinned_apps(body["ids"])
    return _enc({"ok": True})


@app.post("/reorder_apps")
def reorder_apps():
    if not config.is_paired():
        return jsonify({"error": "not_paired"}), 401
    if not _verify_sig():
        return jsonify({"error": "bad_sig"}), 403

    body = _dec_body()
    if not body or "ids" not in body or not isinstance(body["ids"], list):
        return jsonify({"error": "bad_body"}), 400

    config.set_app_order([str(x) for x in body["ids"]])
    return _enc({"ok": True})


@app.get("/system_stats")
def get_system_stats():
    if not config.is_paired():
        return jsonify({"error": "not_paired"}), 401
    if not _verify_sig():
        return jsonify({"error": "bad_sig"}), 403

    enabled = config.get_agent_approvals_enabled()
    if enabled:
        agent_approvals.store.touch_phone()

    payload = {
        "stats": system_stats.monitor.snapshot(),
        "approvals": agent_approvals.store.snapshot() if enabled else [],
        "approvals_enabled": enabled,
        "hooks": agent_approvals.hooks_status(),
        "server_now_ms": agent_approvals.now_ms(),
    }
    return _enc(payload)


@app.post("/agent_decide")
def agent_decide():
    if not config.is_paired():
        return jsonify({"error": "not_paired"}), 401
    if not _verify_sig():
        return jsonify({"error": "bad_sig"}), 403

    body = _dec_body()
    if not body:
        return jsonify({"error": "bad_body"}), 400

    approval_id = str(body.get("id") or "")
    decision = str(body.get("decision") or "")
    value = body.get("value")
    ok = agent_approvals.store.decide(
        approval_id,
        decision,
        str(value) if value is not None else None,
    )
    return _enc({"ok": ok})


@app.post("/agent_hooks")
def agent_hooks():
    if not config.is_paired():
        return jsonify({"error": "not_paired"}), 401
    if not _verify_sig():
        return jsonify({"error": "bad_sig"}), 403

    body = _dec_body()
    if body is None:
        return jsonify({"error": "bad_body"}), 400

    if "enabled" in body:
        config.set_agent_approvals_enabled(bool(body["enabled"]))
    if "install" in body:
        agent_approvals.configure_all_hooks(bool(body["install"]))
    if body.get("test"):
        agent_approvals.store.enqueue_test_card(
            source="Claude Code",
            tool_name="Bash",
            command="pytest bridge/tests/test_discovery_and_order.py",
        )

    return _enc({
        "ok": True,
        "approvals_enabled": config.get_agent_approvals_enabled(),
        "hooks": agent_approvals.hooks_status(),
    })


def _is_loopback() -> bool:
    addr = (request.remote_addr or "").strip()
    return addr in ("127.0.0.1", "::1", "::ffff:127.0.0.1")


def _hook_reply(result: dict | None) -> Response:
    if result is None:
        return Response("", status=200, mimetype="application/json")
    return Response(json.dumps(result), status=200, mimetype="application/json")


@app.post("/api/hooks/claude/permission")
def hook_claude_permission():
    if not _is_loopback():
        return jsonify({"error": "loopback_only"}), 403
    if not config.get_agent_approvals_enabled():
        return _hook_reply(None)
    payload = request.get_json(force=True, silent=True) or {}
    res = agent_approvals.handle_claude_or_codex_permission(
        payload, agent_approvals.store, source="Claude Code"
    )
    return _hook_reply(res)


@app.post("/api/hooks/claude/continued")
def hook_claude_continued():
    if not _is_loopback():
        return jsonify({"error": "loopback_only"}), 403
    payload = request.get_json(force=True, silent=True) or {}
    withdrawn = agent_approvals.handle_claude_continued(payload, agent_approvals.store)
    return jsonify({"withdrawn": withdrawn})


@app.post("/api/hooks/codex/permission")
def hook_codex_permission():
    if not _is_loopback():
        return jsonify({"error": "loopback_only"}), 403
    if not config.get_agent_approvals_enabled():
        return _hook_reply(None)
    payload = request.get_json(force=True, silent=True) or {}
    res = agent_approvals.handle_claude_or_codex_permission(
        payload, agent_approvals.store, source="Codex"
    )
    return _hook_reply(res)


@app.post("/api/hooks/cursor/permission")
def hook_cursor_permission():
    if not _is_loopback():
        return jsonify({"error": "loopback_only"}), 403
    if not config.get_agent_approvals_enabled():
        return _hook_reply(None)
    payload = request.get_json(force=True, silent=True) or {}
    res = agent_approvals.handle_cursor_permission(payload, agent_approvals.store)
    return _hook_reply(res)


def run_server(host="0.0.0.0", port=7439):
    # Warm up app & icon cache and start live PC telemetry monitor in background
    system_stats.monitor.start()
    threading.Thread(target=_get_apps, daemon=True).start()
    app.run(host=host, port=port, debug=False, use_reloader=False, threaded=True)
