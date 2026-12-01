"""
config.py – Persistent configuration for Tock Bridge.

Stores:
  - pairing_key (AES-256)
  - session_key (persisted once paired so devices auto-reconnect on same WiFi)
  - pinned_apps
  - paired flag + paired_device_name
"""

import json
from pathlib import Path

import crypto

CONFIG_DIR = Path.home() / ".tockbridge"
CONFIG_FILE = CONFIG_DIR / "config.json"


def _ensure_dir():
    CONFIG_DIR.mkdir(exist_ok=True)


def _load() -> dict:
    _ensure_dir()
    if CONFIG_FILE.exists():
        try:
            return json.loads(CONFIG_FILE.read_text())
        except Exception:
            pass
    return {}


def _save(data: dict):
    _ensure_dir()
    CONFIG_FILE.write_text(json.dumps(data, indent=2))


def _hex(b: bytes) -> str:
    return b.hex()


def _unhex(s: str) -> bytes:
    return bytes.fromhex(s)


class Config:
    def __init__(self):
        self._data = _load()
        self._ensure_pairing_key()
        self._ensure_session_key()

    def _ensure_pairing_key(self):
        if "pairing_key" not in self._data:
            self._data["pairing_key"] = _hex(crypto.generate_key())
            _save(self._data)

    def _ensure_session_key(self):
        if not self._data.get("session_key"):
            self._data["session_key"] = _hex(crypto.generate_key())
            _save(self._data)

    @property
    def pairing_key(self) -> bytes:
        return _unhex(self._data["pairing_key"])

    @property
    def session_key(self) -> bytes:
        return _unhex(self._data["session_key"])

    def get_pinned_apps(self) -> list[str]:
        return self._data.get("pinned_apps", [])

    def set_pinned_apps(self, apps: list[str]):
        self._data["pinned_apps"] = apps
        _save(self._data)

    def get_app_order(self) -> list[str]:
        return list(self._data.get("app_order", []))

    def set_app_order(self, ids: list[str]):
        self._data["app_order"] = list(ids)
        _save(self._data)

    def get_agent_approvals_enabled(self) -> bool:
        return bool(self._data.get("agent_approvals_enabled", True))

    def set_agent_approvals_enabled(self, enabled: bool):
        self._data["agent_approvals_enabled"] = bool(enabled)
        _save(self._data)

    def is_paired(self) -> bool:
        return bool(self._data.get("paired", False))

    def paired_device(self) -> str:
        return self._data.get("paired_device", "")

    def mark_paired(self, device_name: str = ""):
        self._data["paired"] = True
        if device_name:
            self._data["paired_device"] = device_name
        _save(self._data)

    def unpair(self):
        self._data.pop("paired", None)
        self._data.pop("paired_device", None)
        self._data["session_key"] = _hex(crypto.generate_key())
        _save(self._data)


# Singleton
config = Config()
