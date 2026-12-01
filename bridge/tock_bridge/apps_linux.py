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


_DEFAULT_DATA_DIRS = (
    "/usr/local/share",
    "/usr/share",
    "/var/lib/snapd/desktop",
    "/var/lib/flatpak/exports/share",
)


def _data_bases() -> list[Path]:
    bases: list[Path] = []
    xdg_home = Path(os.environ.get("XDG_DATA_HOME") or (Path.home() / ".local/share"))
    bases.append(xdg_home)
    bases.append(Path.home() / ".local/share/flatpak/exports/share")

    env_dirs = os.environ.get("XDG_DATA_DIRS", "")
    for raw in env_dirs.split(":"):
        if raw.strip():
            bases.append(Path(raw.strip()))
    # Always append standard XDG system dirs if not already listed
    for raw in _DEFAULT_DATA_DIRS:
        bases.append(Path(raw))

    seen: set[str] = set()
    unique: list[Path] = []
    for b in bases:
        s = str(b)
        if s not in seen:
            seen.add(s)
            unique.append(b)
    return unique


def _desktop_dirs() -> list[Path]:
    return [b / "applications" for b in _data_bases()]


def _icon_search_dirs() -> list[Path]:
    base_data = _data_bases()
    preferred_themes = ("Yaru", "Adwaita", "hicolor", "Papirus", "breeze", "elementary")
    sizes = ("256x256", "128x128", "512x512", "96x96", "64x64", "48x48", "32x32", "scalable")

    icon_dirs: list[Path] = []
    seen: set[str] = set()

    def add_if_exists(p: Path):
        sp = str(p)
        if sp not in seen:
            try:
                if p.exists():
                    seen.add(sp)
                    icon_dirs.append(p)
            except OSError:
                pass

    for bd in base_data:
        icons_root = bd / "icons"
        themes = list(preferred_themes)
        try:
            if icons_root.exists():
                for child in sorted(icons_root.iterdir(), key=lambda p: p.name.lower()):
                    if child.is_dir() and child.name not in themes:
                        themes.append(child.name)
        except OSError:
            pass
        for theme in themes:
            for sz in sizes:
                add_if_exists(icons_root / theme / sz / "apps")
                add_if_exists(icons_root / theme / sz / "categories")
            # Also support <theme>/apps/<size> layouts (used by some Papirus/Breeze packages)
            for sz in ("128", "64", "48", "scalable"):
                add_if_exists(icons_root / theme / "apps" / sz)
        add_if_exists(bd / "pixmaps")

    add_if_exists(Path("/usr/share/pixmaps"))
    return icon_dirs


def _find_icon(icon_name: str, icon_dirs: list[Path]) -> str | None:
    if os.path.isabs(icon_name) and os.path.exists(icon_name):
        return icon_name
    for d in icon_dirs:
        for ext in ("png", "xpm", "jpg", "svg"):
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
    if path.lower().endswith(".svg"):
        rsvg = shutil.which("rsvg-convert")
        if rsvg:
            try:
                res = subprocess.run(
                    [rsvg, "-w", str(size), "-h", str(size), path],
                    capture_output=True,
                    timeout=3,
                )
                if res.returncode == 0 and res.stdout:
                    return base64.b64encode(res.stdout).decode()
            except Exception:
                pass
        return ""
    try:
        img = Image.open(path).convert("RGBA").resize((size, size))
        buf = io.BytesIO()
        img.save(buf, format="PNG", optimize=True)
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
    if try_exec:
        try:
            te_bin = shlex.split(try_exec)[0]
        except ValueError:
            te_bin = try_exec.split()[0]
        if not (os.path.isabs(te_bin) and os.path.exists(te_bin)) and not shutil.which(te_bin):
            return None

    name = cfg.get(sect, "Name", fallback="").strip()
    exec_raw = cfg.get(sect, "Exec", fallback="").strip()
    dbus_activatable = cfg.get(sect, "DBusActivatable", fallback="false").strip().lower() == "true"
    icon = cfg.get(sect, "Icon", fallback="").strip()
    if not name or name.lower() == "tockbridge":
        return None

    if exec_raw:
        try:
            tokens = shlex.split(exec_raw)
        except ValueError:
            tokens = exec_raw.split()
        cleaned_tokens = [t for t in tokens if not (len(t) == 2 and t.startswith("%"))]
        if not cleaned_tokens:
            return None
        exec_cmd = shlex.join(cleaned_tokens)
    elif dbus_activatable:
        exec_cmd = f"gtk-launch {shlex.quote(path.name)}"
    else:
        return None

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
        try:
            if not d.exists():
                continue
        except OSError:
            continue
        files: list[Path] = []
        try:
            for root_dir, dirnames, filenames in os.walk(str(d), followlinks=True):
                dirnames.sort()
                for fn in sorted(filenames):
                    if fn.endswith(".desktop"):
                        files.append(Path(root_dir) / fn)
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
                # Fallback to gtk-launch with .desktop stem if direct command fails
                desktop_id = app.id.removeprefix("linux.") + ".desktop"
                gtk_launch = shutil.which("gtk-launch")
                if gtk_launch:
                    try:
                        subprocess.Popen(
                            [gtk_launch, desktop_id],
                            stdout=subprocess.DEVNULL,
                            stderr=subprocess.DEVNULL,
                            start_new_session=True,
                        )
                        return True
                    except Exception:
                        pass
                return False
    return False
