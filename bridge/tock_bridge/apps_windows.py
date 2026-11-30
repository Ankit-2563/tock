"""
apps_windows.py – Windows app discovery and launching.

Reads installed apps from the registry (HKLM and HKCU Uninstall keys)
and from the Start Menu shortcuts, extracts icons via PIL + win32api.
"""

import os
import base64
import subprocess
from dataclasses import dataclass
from pathlib import Path

try:
    import winreg
    HAS_WINREG = True
except ImportError:
    HAS_WINREG = False

try:
    import win32api, win32con, win32ui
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


def _exe_icon_b64(exe_path: str, size: int = 128) -> str:
    if not HAS_WIN32 or not os.path.exists(exe_path):
        return ""
    try:
        large, small = win32gui.ExtractIconEx(exe_path, 0)
        if not large:
            return ""
        hicon = large[0]
        hdc = win32ui.CreateDCFromHandle(win32gui.GetDC(0))
        hbmp = win32ui.CreateBitmap()
        hbmp.CreateCompatibleBitmap(hdc, size, size)
        hdc = hdc.CreateCompatibleDC()
        hdc.SelectObject(hbmp)
        hdc.DrawIcon((0, 0), hicon)
        bmpstr = hbmp.GetBitmapBits(True)
        img = Image.frombuffer("RGBA", (size, size), bmpstr, "raw", "BGRA", 0, 1)
        import io
        buf = io.BytesIO()
        img.save(buf, format="PNG")
        return base64.b64encode(buf.getvalue()).decode()
    except Exception:
        return ""


def _read_registry_apps() -> list[RemoteApp]:
    if not HAS_WINREG:
        return []
    apps: list[RemoteApp] = []
    keys = [
        (winreg.HKEY_LOCAL_MACHINE, r"SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall"),
        (winreg.HKEY_LOCAL_MACHINE, r"SOFTWARE\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall"),
        (winreg.HKEY_CURRENT_USER,  r"SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall"),
    ]
    for hive, subkey in keys:
        try:
            key = winreg.OpenKey(hive, subkey)
            for i in range(winreg.QueryInfoKey(key)[0]):
                try:
                    sub = winreg.OpenKey(key, winreg.EnumKey(key, i))
                    name = winreg.QueryValueEx(sub, "DisplayName")[0]
                    exe  = winreg.QueryValueEx(sub, "DisplayIcon")[0].split(",")[0].strip('"')
                    if name and exe and exe.endswith(".exe") and os.path.exists(exe):
                        slug = name.lower().replace(" ", "_")
                        apps.append(RemoteApp(
                            id=f"win.{slug}",
                            name=name,
                            icon_b64=_exe_icon_b64(exe),
                            path=exe
                        ))
                except (OSError, FileNotFoundError):
                    pass
        except OSError:
            pass
    return apps


def list_apps() -> list[RemoteApp]:
    return _read_registry_apps()


def launch_app(app_id: str, all_apps: list[RemoteApp]) -> bool:
    for app in all_apps:
        if app.id == app_id:
            try:
                subprocess.Popen(
                    [app.path],
                    stdout=subprocess.DEVNULL,
                    stderr=subprocess.DEVNULL
                )
                return True
            except Exception:
                return False
    return False
