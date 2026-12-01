"""
apps_windows.py – Windows app discovery and launching.

Discovers:
  1. Start Menu shortcuts (.lnk) in system and user Programs folders
  2. Built-in Windows & Microsoft Store apps via Get-StartApps (shell:AppsFolder)
  3. Registered desktop apps in HKLM / HKCU Uninstall & App Paths registry keys
Extracts icons via win32gui/PIL cleanly and deduplicates entries.
"""

import base64
import io
import json
import os
import re
import subprocess
from dataclasses import dataclass
from pathlib import Path

try:
    import winreg
    HAS_WINREG = True
except ImportError:
    HAS_WINREG = False

try:
    import win32api
    import win32con
    import win32gui
    import win32ui
    from PIL import Image
    HAS_WIN32 = True
except ImportError:
    HAS_WIN32 = False


@dataclass
class RemoteApp:
    id: str
    name: str
    icon_b64: str
    path: str


_SKIP_NAME_PATTERNS = (
    "uninstall",
    "remove ",
    "readme",
    "help",
    "documentation",
    "manual",
    "release notes",
    "license",
    "website",
)


def _should_skip_name(name: str) -> bool:
    lower = name.strip().lower()
    if not lower or lower == "tockbridge":
        return True
    return any(p in lower for p in _SKIP_NAME_PATTERNS)


def _exe_icon_b64(exe_path: str, size: int = 128) -> str:
    if not HAS_WIN32 or not exe_path or not os.path.exists(exe_path):
        return ""
    large = []
    small = []
    try:
        large, small = win32gui.ExtractIconEx(exe_path, 0)
        hicon = large[0] if large else (small[0] if small else None)
        if not hicon:
            return ""
        hdc_screen = win32gui.GetDC(0)
        hdc = win32ui.CreateDCFromHandle(hdc_screen)
        hbmp = win32ui.CreateBitmap()
        hbmp.CreateCompatibleBitmap(hdc, size, size)
        memdc = hdc.CreateCompatibleDC()
        memdc.SelectObject(hbmp)
        memdc.DrawIcon((0, 0), hicon)
        bmpstr = hbmp.GetBitmapBits(True)
        img = Image.frombuffer("RGBA", (size, size), bmpstr, "raw", "BGRA", 0, 1)
        buf = io.BytesIO()
        img.save(buf, format="PNG")
        return base64.b64encode(buf.getvalue()).decode()
    except Exception:
        return ""
    finally:
        for h in large + small:
            try:
                win32gui.DestroyIcon(h)
            except Exception:
                pass


def _slug(text: str) -> str:
    return re.sub(r"[^a-z0-9]+", "_", text.lower()).strip("_")


def _read_start_menu_shortcuts() -> list[RemoteApp]:
    """Resolve .lnk files in ProgramData and AppData Start Menu via PowerShell."""
    if os.name != "nt":
        return []
    ps_script = r"""
    $dirs = @(
        "$env:ProgramData\Microsoft\Windows\Start Menu\Programs",
        "$env:AppData\Microsoft\Windows\Start Menu\Programs"
    )
    $sh = New-Object -ComObject WScript.Shell
    $out = @()
    foreach ($d in $dirs) {
        if (Test-Path $d) {
            Get-ChildItem -Path $d -Filter *.lnk -Recurse -ErrorAction SilentlyContinue | ForEach-Object {
                try {
                    $sc = $sh.CreateShortcut($_.FullName)
                    if ($sc.TargetPath -and $sc.TargetPath.ToLower().EndsWith(".exe")) {
                        $out += [PSCustomObject]@{
                            Name = $_.BaseName
                            Target = $sc.TargetPath
                            Icon = $sc.IconLocation
                        }
                    }
                } catch {}
            }
        }
    }
    $out | ConvertTo-Json -Compress
    """
    try:
        res = subprocess.run(
            ["powershell", "-NoProfile", "-Command", ps_script],
            capture_output=True, text=True, timeout=15
        )
        if res.returncode != 0 or not res.stdout.strip():
            return []
        data = json.loads(res.stdout)
        if isinstance(data, dict):
            data = [data]
    except Exception:
        return []

    apps: list[RemoteApp] = []
    for item in data:
        name = str(item.get("Name") or "").strip()
        target = str(item.get("Target") or "").strip().strip('"')
        icon_loc = str(item.get("Icon") or "").split(",")[0].strip().strip('"')
        if _should_skip_name(name) or not target or not os.path.exists(target):
            continue
        icon_src = icon_loc if icon_loc and os.path.exists(icon_loc) else target
        apps.append(
            RemoteApp(
                id=f"win.lnk.{_slug(name)}",
                name=name,
                icon_b64=_exe_icon_b64(icon_src),
                path=target,
            )
        )
    return apps


def _read_start_apps() -> list[RemoteApp]:
    """Discover built-in Windows & Microsoft Store apps via Get-StartApps."""
    if os.name != "nt":
        return []
    ps_script = "Get-StartApps | ConvertTo-Json -Compress"
    try:
        res = subprocess.run(
            ["powershell", "-NoProfile", "-Command", ps_script],
            capture_output=True, text=True, timeout=15
        )
        if res.returncode != 0 or not res.stdout.strip():
            return []
        data = json.loads(res.stdout)
        if isinstance(data, dict):
            data = [data]
    except Exception:
        return []

    apps: list[RemoteApp] = []
    for item in data:
        name = str(item.get("Name") or "").strip()
        appid = str(item.get("AppID") or "").strip()
        if not name or not appid or _should_skip_name(name):
            continue
        # If AppID points directly to an exe path, use it for icon + launch
        if appid.lower().endswith(".exe") and os.path.exists(appid):
            apps.append(
                RemoteApp(
                    id=f"win.app.{_slug(name)}",
                    name=name,
                    icon_b64=_exe_icon_b64(appid),
                    path=appid,
                )
            )
        else:
            apps.append(
                RemoteApp(
                    id=f"win.uwp.{_slug(appid)}",
                    name=name,
                    icon_b64="",
                    path=f"shell:AppsFolder\\{appid}",
                )
            )
    return apps


def _read_registry_apps() -> list[RemoteApp]:
    if not HAS_WINREG:
        return []
    apps: list[RemoteApp] = []
    keys = [
        (winreg.HKEY_LOCAL_MACHINE, r"SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall"),
        (winreg.HKEY_LOCAL_MACHINE, r"SOFTWARE\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall"),
        (winreg.HKEY_CURRENT_USER, r"SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall"),
    ]
    for hive, subkey in keys:
        try:
            key = winreg.OpenKey(hive, subkey)
            for i in range(winreg.QueryInfoKey(key)[0]):
                try:
                    sub = winreg.OpenKey(key, winreg.EnumKey(key, i))
                    name = str(winreg.QueryValueEx(sub, "DisplayName")[0]).strip()
                    exe = str(winreg.QueryValueEx(sub, "DisplayIcon")[0]).split(",")[0].strip().strip('"')
                    if (
                        not _should_skip_name(name)
                        and exe
                        and exe.lower().endswith(".exe")
                        and os.path.exists(exe)
                    ):
                        apps.append(
                            RemoteApp(
                                id=f"win.reg.{_slug(name)}",
                                name=name,
                                icon_b64=_exe_icon_b64(exe),
                                path=exe,
                            )
                        )
                except (OSError, FileNotFoundError):
                    pass
        except OSError:
            pass
    return apps


def discovery_fingerprint() -> str:
    """Fast directory mtime fingerprint for Windows Start Menu changes."""
    if os.name != "nt":
        return "non-windows"
    parts: list[str] = []
    for env_key in ("ProgramData", "AppData"):
        base = os.environ.get(env_key, "")
        if not base:
            continue
        p = Path(base) / "Microsoft" / "Windows" / "Start Menu" / "Programs"
        try:
            st = p.stat()
            parts.append(f"{p}:{int(st.st_mtime)}")
        except OSError:
            parts.append(f"{p}:missing")
    return "|".join(parts)


def list_apps() -> list[RemoteApp]:
    """Merge Start Menu shortcuts, registry desktop apps, and built-in/Store apps cleanly."""
    merged: list[RemoteApp] = []
    seen_names: set[str] = set()
    seen_paths: set[str] = set()

    # Prioritize shortcuts (richest .exe icons) -> registry -> StartApps (built-in & UWP)
    for source in (_read_start_menu_shortcuts(), _read_registry_apps(), _read_start_apps()):
        for app in source:
            norm_name = app.name.strip().lower()
            norm_path = app.path.strip().lower()
            if norm_name in seen_names or norm_path in seen_paths:
                continue
            seen_names.add(norm_name)
            seen_paths.add(norm_path)
            merged.append(app)

    merged.sort(key=lambda a: a.name.lower())
    return merged


def launch_app(app_id: str, all_apps: list[RemoteApp]) -> bool:
    for app in all_apps:
        if app.id == app_id:
            try:
                if app.path.startswith("shell:AppsFolder\\"):
                    subprocess.Popen(
                        ["explorer.exe", app.path],
                        stdout=subprocess.DEVNULL,
                        stderr=subprocess.DEVNULL,
                    )
                else:
                    subprocess.Popen(
                        [app.path],
                        stdout=subprocess.DEVNULL,
                        stderr=subprocess.DEVNULL,
                    )
                return True
            except Exception:
                return False
    return False
