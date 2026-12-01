"""
apps_windows.py – Windows app discovery and launching.

Discovers:
  1. Start Menu shortcuts (.lnk) in system and user Programs folders
  2. Built-in Windows & Microsoft Store apps via Get-StartApps (shell:AppsFolder) + AppxManifest PNG logos
  3. Registered desktop apps in HKLM / HKCU Uninstall & App Paths registry keys
  4. Core built-in Windows tools fallback (File Explorer, Command Prompt, PowerShell, Notepad, etc.)
Extracts crisp 128x128 icons cleanly and deduplicates entries.
"""

import base64
import io
import json
import os
import re
import subprocess
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from pathlib import Path

try:
    import winreg
    HAS_WINREG = True
except ImportError:
    HAS_WINREG = False

try:
    from PIL import Image
    HAS_PIL = True
except ImportError:
    HAS_PIL = False

try:
    import win32con
    import win32gui
    import win32ui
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


def _image_file_to_b64(img_path: str, size: int = 128) -> str:
    if not HAS_PIL or not img_path or not os.path.exists(img_path):
        return ""
    try:
        img = Image.open(img_path).convert("RGBA").resize((size, size), Image.Resampling.LANCZOS)
        buf = io.BytesIO()
        img.save(buf, format="PNG", optimize=True)
        return base64.b64encode(buf.getvalue()).decode()
    except Exception:
        return ""


def _exe_icon_b64(exe_path: str, size: int = 128) -> str:
    if not HAS_WIN32 or not HAS_PIL or not exe_path or not os.path.exists(exe_path):
        return ""
    large = []
    small = []
    hdc_screen = None
    hdc = None
    memdc = None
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
        try:
            win32gui.DrawIconEx(
                memdc.GetSafeHdc(), 0, 0, hicon, size, size, 0, 0, win32con.DI_NORMAL
            )
        except Exception:
            memdc.DrawIcon((0, 0), hicon)
        bmpstr = hbmp.GetBitmapBits(True)
        img = Image.frombuffer("RGBA", (size, size), bmpstr, "raw", "BGRA", 0, 1)
        buf = io.BytesIO()
        img.save(buf, format="PNG", optimize=True)
        return base64.b64encode(buf.getvalue()).decode()
    except Exception:
        return ""
    finally:
        for h in large + small:
            try:
                win32gui.DestroyIcon(h)
            except Exception:
                pass
        for dc in (memdc, hdc):
            if dc is not None:
                try:
                    dc.DeleteDC()
                except Exception:
                    pass
        if hdc_screen is not None:
            try:
                win32gui.ReleaseDC(0, hdc_screen)
            except Exception:
                pass


def _slug(text: str) -> str:
    return re.sub(r"[^a-z0-9]+", "_", text.lower()).strip("_")


def _run_powershell_json(ps_script: str, timeout: int = 20):
    if os.name != "nt":
        return []
    full_script = "[Console]::OutputEncoding = [System.Text.Encoding]::UTF8\n" + ps_script
    for shell in ("powershell", "pwsh"):
        try:
            kwargs = {
                "capture_output": True,
                "text": True,
                "encoding": "utf-8",
                "errors": "replace",
                "timeout": timeout,
            }
            if os.name == "nt":
                kwargs["creationflags"] = getattr(subprocess, "CREATE_NO_WINDOW", 0x08000000)
            res = subprocess.run(
                [shell, "-NoProfile", "-NonInteractive", "-Command", full_script],
                **kwargs,
            )
            if res.returncode == 0 and res.stdout.strip():
                data = json.loads(res.stdout)
                return [data] if isinstance(data, dict) else (data if isinstance(data, list) else [])
        except FileNotFoundError:
            continue
        except Exception:
            return []
    return []


def _read_start_menu_shortcuts() -> list[RemoteApp]:
    """Resolve .lnk files in ProgramData and AppData Start Menu via PowerShell."""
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
                    $target = [Environment]::ExpandEnvironmentVariables([string]$sc.TargetPath)
                    if ($target -and $target.ToLower().EndsWith(".exe")) {
                        $out += [PSCustomObject]@{
                            Name = $_.BaseName
                            Target = $target
                            Icon = [Environment]::ExpandEnvironmentVariables([string]$sc.IconLocation)
                        }
                    }
                } catch {}
            }
        }
    }
    $out | ConvertTo-Json -Depth 3 -Compress
    """
    data = _run_powershell_json(ps_script)
    apps: list[RemoteApp] = []
    for item in data:
        name = str(item.get("Name") or "").strip()
        target = os.path.expandvars(str(item.get("Target") or "").strip().strip('"'))
        icon_loc = os.path.expandvars(str(item.get("Icon") or "").split(",")[0].strip().strip('"'))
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


def _load_appx_install_locations() -> dict[str, str]:
    """Map PackageFamilyName -> InstallLocation for UWP/Store logo lookup."""
    ps_script = (
        "Get-AppxPackage | Where-Object { $_.InstallLocation } | "
        "Select-Object PackageFamilyName, InstallLocation | ConvertTo-Json -Depth 2 -Compress"
    )
    rows = _run_powershell_json(ps_script, timeout=15)
    out: dict[str, str] = {}
    for row in rows:
        pfn = str(row.get("PackageFamilyName") or "").strip()
        loc = str(row.get("InstallLocation") or "").strip()
        if pfn and loc and os.path.isdir(loc):
            out[pfn.lower()] = loc
    return out


def _find_uwp_logo_b64(install_dir: str) -> str:
    manifest = Path(install_dir) / "AppxManifest.xml"
    if not manifest.exists():
        return ""
    candidates: list[str] = []
    try:
        root = ET.fromstring(manifest.read_text(encoding="utf-8", errors="replace"))
        for elem in root.iter():
            tag = elem.tag.rsplit("}", 1)[-1]
            if tag == "Logo" and elem.text:
                candidates.append(elem.text.strip())
            elif tag == "VisualElements":
                for attr in ("Square150x150Logo", "Square44x44Logo", "AppList"):
                    val = elem.attrib.get(attr)
                    if val:
                        candidates.append(val.strip())
    except Exception:
        return ""

    base = Path(install_dir)
    for rel in candidates:
        rel_norm = rel.replace("\\", os.sep)
        exact = base / rel_norm
        if exact.exists():
            b64 = _image_file_to_b64(str(exact))
            if b64:
                return b64
        parent = exact.parent
        stem = exact.stem
        if parent.exists():
            matches = sorted(
                [p for p in parent.glob(f"{stem}*.png") if "contrast" not in p.name.lower()],
                key=lambda p: p.stat().st_size,
                reverse=True,
            )
            for m in matches:
                b64 = _image_file_to_b64(str(m))
                if b64:
                    return b64
    return ""


def _read_start_apps() -> list[RemoteApp]:
    """Discover built-in Windows & Microsoft Store apps via Get-StartApps."""
    data = _run_powershell_json("Get-StartApps | ConvertTo-Json -Depth 3 -Compress", timeout=20)
    if not data:
        return []
    appx_locations = _load_appx_install_locations() if HAS_PIL else {}

    apps: list[RemoteApp] = []
    for item in data:
        name = str(item.get("Name") or "").strip()
        appid = str(item.get("AppID") or "").strip()
        if not name or not appid or _should_skip_name(name):
            continue
        expanded = os.path.expandvars(appid)
        if expanded.lower().endswith(".exe") and os.path.exists(expanded):
            apps.append(
                RemoteApp(
                    id=f"win.app.{_slug(name)}",
                    name=name,
                    icon_b64=_exe_icon_b64(expanded),
                    path=expanded,
                )
            )
        else:
            pfn = appid.split("!", 1)[0].lower()
            install_dir = appx_locations.get(pfn, "")
            icon_b64 = _find_uwp_logo_b64(install_dir) if install_dir else ""
            apps.append(
                RemoteApp(
                    id=f"win.uwp.{_slug(appid)}",
                    name=name,
                    icon_b64=icon_b64,
                    path=f"shell:AppsFolder\\{appid}",
                )
            )
    return apps


def _read_registry_apps() -> list[RemoteApp]:
    if not HAS_WINREG:
        return []
    apps: list[RemoteApp] = []
    uninstall_keys = [
        (winreg.HKEY_LOCAL_MACHINE, r"SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall"),
        (winreg.HKEY_LOCAL_MACHINE, r"SOFTWARE\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall"),
        (winreg.HKEY_CURRENT_USER, r"SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall"),
    ]
    for hive, subkey in uninstall_keys:
        try:
            key = winreg.OpenKey(hive, subkey)
            for i in range(winreg.QueryInfoKey(key)[0]):
                try:
                    sub = winreg.OpenKey(key, winreg.EnumKey(key, i))
                    name = str(winreg.QueryValueEx(sub, "DisplayName")[0]).strip()
                    exe = os.path.expandvars(
                        str(winreg.QueryValueEx(sub, "DisplayIcon")[0]).split(",")[0].strip().strip('"')
                    )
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

    app_paths_keys = [
        (winreg.HKEY_LOCAL_MACHINE, r"SOFTWARE\Microsoft\Windows\CurrentVersion\App Paths"),
        (winreg.HKEY_CURRENT_USER, r"SOFTWARE\Microsoft\Windows\CurrentVersion\App Paths"),
    ]
    for hive, subkey in app_paths_keys:
        try:
            key = winreg.OpenKey(hive, subkey)
            for i in range(winreg.QueryInfoKey(key)[0]):
                try:
                    subname = winreg.EnumKey(key, i)
                    sub = winreg.OpenKey(key, subname)
                    exe = os.path.expandvars(str(winreg.QueryValueEx(sub, "")[0]).strip().strip('"'))
                    display = Path(subname).stem.replace("_", " ").strip()
                    if (
                        display
                        and not _should_skip_name(display)
                        and exe
                        and exe.lower().endswith(".exe")
                        and os.path.exists(exe)
                    ):
                        apps.append(
                            RemoteApp(
                                id=f"win.apppath.{_slug(display)}",
                                name=display,
                                icon_b64=_exe_icon_b64(exe),
                                path=exe,
                            )
                        )
                except (OSError, FileNotFoundError):
                    pass
        except OSError:
            pass
    return apps


def _read_builtin_win_fallbacks() -> list[RemoteApp]:
    """Ensure essential built-in Windows apps are always present even on locked-down hosts."""
    if os.name != "nt":
        return []
    windir = Path(os.environ.get("WINDIR", r"C:\Windows"))
    sys32 = windir / "System32"
    candidates = [
        ("win.builtin.explorer", "File Explorer", windir / "explorer.exe"),
        ("win.builtin.cmd", "Command Prompt", sys32 / "cmd.exe"),
        ("win.builtin.powershell", "Windows PowerShell", sys32 / "WindowsPowerShell" / "v1.0" / "powershell.exe"),
        ("win.builtin.notepad", "Notepad", sys32 / "notepad.exe"),
        ("win.builtin.mspaint", "Paint", sys32 / "mspaint.exe"),
        ("win.builtin.calc", "Calculator", sys32 / "calc.exe"),
        ("win.builtin.taskmgr", "Task Manager", sys32 / "taskmgr.exe"),
        ("win.builtin.control", "Control Panel", sys32 / "control.exe"),
    ]
    apps: list[RemoteApp] = []
    for app_id, name, exe_path in candidates:
        if exe_path.exists():
            apps.append(
                RemoteApp(
                    id=app_id,
                    name=name,
                    icon_b64=_exe_icon_b64(str(exe_path)),
                    path=str(exe_path),
                )
            )
    return apps


def discovery_fingerprint() -> str:
    """Fast directory mtime fingerprint for Windows Start Menu & Store apps."""
    if os.name != "nt":
        return "non-windows"
    parts: list[str] = []
    dirs = []
    for env_key in ("ProgramData", "AppData"):
        base = os.environ.get(env_key, "")
        if base:
            dirs.append(Path(base) / "Microsoft" / "Windows" / "Start Menu" / "Programs")
    local_app = os.environ.get("LocalAppData", "")
    if local_app:
        dirs.append(Path(local_app) / "Packages")
    for p in dirs:
        try:
            st = p.stat()
            parts.append(f"{p}:{int(st.st_mtime)}")
        except OSError:
            parts.append(f"{p}:missing")
    return "|".join(parts)


def list_apps() -> list[RemoteApp]:
    """Merge Start Menu shortcuts, built-in/Store apps, registry apps, and built-in fallbacks."""
    merged: list[RemoteApp] = []
    seen_names: set[str] = set()
    seen_paths: set[str] = set()

    for source in (
        _read_start_menu_shortcuts(),
        _read_start_apps(),
        _read_registry_apps(),
        _read_builtin_win_fallbacks(),
    ):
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
