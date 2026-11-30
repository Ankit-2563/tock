"""
apps_linux.py – Linux app discovery via .desktop files.

Scans /usr/share/applications and ~/.local/share/applications for
XDG .desktop entries, extracts their icons from the system icon theme
using `gtk.IconTheme` or falls back to searching common icon dirs.
"""

import os
import base64
import subprocess
import configparser
import io
from dataclasses import dataclass
from pathlib import Path

try:
    from PIL import Image
    HAS_PIL = True
except ImportError:
    HAS_PIL = False

DESKTOP_DIRS = [
    Path("/usr/share/applications"),
    Path("/usr/local/share/applications"),
    Path.home() / ".local/share/applications",
    Path("/var/lib/snapd/desktop/applications"),
    Path("/var/lib/flatpak/exports/share/applications"),
]

ICON_DIRS = [
    Path("/usr/share/icons/hicolor/128x128/apps"),
    Path("/usr/share/icons/hicolor/64x64/apps"),
    Path("/usr/share/icons/Papirus/128x128/apps"),
    Path("/usr/share/pixmaps"),
]


@dataclass
class RemoteApp:
    id: str
    name: str
    icon_b64: str
    path: str    # Exec value from .desktop


def _find_icon(icon_name: str) -> str | None:
    for d in ICON_DIRS:
        for ext in ("png", "svg", "xpm"):
            p = d / f"{icon_name}.{ext}"
            if p.exists():
                return str(p)
    return None


def _icon_b64(icon_name: str, size: int = 128) -> str:
    if not icon_name or not HAS_PIL:
        return ""
    # Absolute path
    if os.path.isabs(icon_name) and os.path.exists(icon_name):
        path = icon_name
    else:
        path = _find_icon(icon_name)
    if not path:
        return ""
    try:
        img = Image.open(path).convert("RGBA").resize((size, size))
        buf = io.BytesIO()
        img.save(buf, format="PNG")
        return base64.b64encode(buf.getvalue()).decode()
    except Exception:
        return ""


def _parse_desktop(path: Path) -> RemoteApp | None:
    cfg = configparser.ConfigParser(strict=False)
    try:
        cfg.read(str(path))
    except Exception:
        return None
    sect = "Desktop Entry"
    if not cfg.has_section(sect):
        return None
    if cfg.get(sect, "Type", fallback="") != "Application":
        return None
    if cfg.get(sect, "NoDisplay", fallback="false").lower() == "true":
        return None
    name = cfg.get(sect, "Name", fallback="").strip()
    exec_raw = cfg.get(sect, "Exec", fallback="").strip()
    icon = cfg.get(sect, "Icon", fallback="").strip()
    if not name or not exec_raw:
        return None
    # Strip field codes like %u %F %i from Exec
    exec_cmd = " ".join(p for p in exec_raw.split() if not p.startswith("%"))
    app_id = f"linux.{path.stem}"
    return RemoteApp(
        id=app_id,
        name=name,
        icon_b64=_icon_b64(icon),
        path=exec_cmd,
    )


def list_apps() -> list[RemoteApp]:
    apps: list[RemoteApp] = []
    seen: set[str] = set()
    for d in DESKTOP_DIRS:
        if not d.exists():
            continue
        for f in sorted(d.glob("*.desktop")):
            app = _parse_desktop(f)
            if app and app.id not in seen:
                seen.add(app.id)
                apps.append(app)
    return apps


def launch_app(app_id: str, all_apps: list[RemoteApp]) -> bool:
    for app in all_apps:
        if app.id == app_id:
            try:
                cmd = app.path.split()
                subprocess.Popen(
                    cmd,
                    stdout=subprocess.DEVNULL,
                    stderr=subprocess.DEVNULL,
                    start_new_session=True
                )
                return True
            except Exception:
                return False
    return False
