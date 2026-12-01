"""
apps_linux.py – Linux app discovery via XDG .desktop files.

Scans $XDG_DATA_HOME/applications and $XDG_DATA_DIRS/*/applications
(plus Flatpak/Snap application exports) recursively, parses Desktop Entry
fields according to the freedesktop spec, extracts icons cleanly across
XDG icon themes, and launches detached processes.
"""

import base64
import configparser
import io
import os
import shlex
import shutil
import subprocess
from dataclasses import dataclass
from pathlib import Path

try:
    from PIL import Image
    HAS_PIL = True
except ImportError:
    HAS_PIL = False


@dataclass
class RemoteApp:
    id: str
    name: str
    icon_b64: str
    path: str    # Exec command without % field codes


def _desktop_dirs() -> list[Path]:
    dirs: list[Path] = []
    xdg_home = Path(os.environ.get("XDG_DATA_HOME") or (Path.home() / ".local/share"))
    dirs.append(xdg_home / "applications")
    dirs.append(Path.home() / ".local/share/flatpak/exports/share/applications")

    xdg_data_dirs = os.environ.get(
        "XDG_DATA_DIRS",
        "/usr/local/share:/usr/share:/var/lib/snapd/desktop:/var/lib/flatpak/exports/share",
    )
    for raw in xdg_data_dirs.split(":"):
        if raw.strip():
            dirs.append(Path(raw.strip()) / "applications")

    # Preserve order while deduplicating paths
    seen: set[str] = set()
    unique: list[Path] = []
    for d in dirs:
        s = str(d)
        if s not in seen:
            seen.add(s)
            unique.append(d)
    return unique


def _icon_search_dirs() -> list[Path]:
    base_data = [
        Path(os.environ.get("XDG_DATA_HOME") or (Path.home() / ".local/share")),
        Path.home() / ".local/share/flatpak/exports/share",
    ]
    for raw in os.environ.get(
        "XDG_DATA_DIRS",
        "/usr/local/share:/usr/share:/var/lib/snapd/desktop:/var/lib/flatpak/exports/share",
    ).split(":"):
        if raw.strip():
            base_data.append(Path(raw.strip()))

    icon_dirs: list[Path] = []
    themes = ("hicolor", "Papirus", "Adwaita", "breeze")
    sizes = ("256x256", "128x128", "64x64", "48x48", "512x512")
    for bd in base_data:
        for theme in themes:
            for sz in sizes:
                icon_dirs.append(bd / "icons" / theme / sz / "apps")
        icon_dirs.append(bd / "pixmaps")

    # Flatpak / distro icons root
    icon_dirs.append(Path("/usr/share/pixmaps"))
    return [d for d in icon_dirs if d.exists()]


def _find_icon(icon_name: str, icon_dirs: list[Path]) -> str | None:
    if os.path.isabs(icon_name) and os.path.exists(icon_name):
        return icon_name
    for d in icon_dirs:
        for ext in ("png", "xpm", "jpg"):
            p = d / f"{icon_name}.{ext}"
            if p.exists():
                return str(p)
    return None


def _icon_b64(icon_name: str, icon_dirs: list[Path], size: int = 128) -> str:
    if not icon_name or not HAS_PIL:
        return ""
    path = _find_icon(icon_name, icon_dirs)
    if not path:
        return ""
    try:
        img = Image.open(path).convert("RGBA").resize((size, size))
        buf = io.BytesIO()
        img.save(buf, format="PNG")
        return base64.b64encode(buf.getvalue()).decode()
    except Exception:
        return ""


def _parse_desktop(path: Path, icon_dirs: list[Path]) -> RemoteApp | None:
    cfg = configparser.ConfigParser(interpolation=None, strict=False)
    try:
        cfg.read(str(path), encoding="utf-8")
    except Exception:
        return None
    sect = "Desktop Entry"
    if not cfg.has_section(sect):
        return None
    if cfg.get(sect, "Type", fallback="").strip() != "Application":
        return None
    if cfg.get(sect, "NoDisplay", fallback="false").strip().lower() == "true":
        return None
    if cfg.get(sect, "Hidden", fallback="false").strip().lower() == "true":
        return None

    try_exec = cfg.get(sect, "TryExec", fallback="").strip()
    if try_exec and not (os.path.isabs(try_exec) and os.path.exists(try_exec)) and not shutil.which(try_exec):
        return None

    name = cfg.get(sect, "Name", fallback="").strip()
    exec_raw = cfg.get(sect, "Exec", fallback="").strip()
    icon = cfg.get(sect, "Icon", fallback="").strip()
    if not name or not exec_raw or name.lower() == "tockbridge":
        return None

    # Properly parse Exec line with quotes and strip freedesktop % field codes
    try:
        tokens = shlex.split(exec_raw)
    except ValueError:
        tokens = exec_raw.split()
    cleaned_tokens = [t for t in tokens if not (len(t) == 2 and t.startswith("%"))]
    if not cleaned_tokens:
        return None

    exec_cmd = shlex.join(cleaned_tokens)
    app_id = f"linux.{path.stem}"
    return RemoteApp(
        id=app_id,
        name=name,
        icon_b64=_icon_b64(icon, icon_dirs),
        path=exec_cmd,
    )


def discovery_fingerprint() -> str:
    parts: list[str] = []
    for d in _desktop_dirs():
        try:
            st = d.stat()
            parts.append(f"{d}:{int(st.st_mtime)}")
        except OSError:
            parts.append(f"{d}:missing")
    return "|".join(parts)


def list_apps() -> list[RemoteApp]:
    apps: list[RemoteApp] = []
    seen_ids: set[str] = set()
    seen_names: set[str] = set()
    icon_dirs = _icon_search_dirs()

    for d in _desktop_dirs():
        if not d.exists():
            continue
        try:
            files = sorted(d.rglob("*.desktop"), key=lambda p: p.name.lower())
        except OSError:
            continue
        for f in files:
            app = _parse_desktop(f, icon_dirs)
            if not app:
                continue
            norm_name = app.name.lower()
            if app.id in seen_ids or norm_name in seen_names:
                continue
            seen_ids.add(app.id)
            seen_names.add(norm_name)
            apps.append(app)

    apps.sort(key=lambda a: a.name.lower())
    return apps


def launch_app(app_id: str, all_apps: list[RemoteApp]) -> bool:
    for app in all_apps:
        if app.id == app_id:
            try:
                cmd = shlex.split(app.path)
                subprocess.Popen(
                    cmd,
                    stdout=subprocess.DEVNULL,
                    stderr=subprocess.DEVNULL,
                    start_new_session=True,
                )
                return True
            except Exception:
                return False
    return False
