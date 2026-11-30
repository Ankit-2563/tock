"""
apps_mac.py – macOS app discovery and launching.

Lists installed .app bundles from /Applications (and ~/Applications),
extracts their icons via AppKit, and launches them with `open -a`.
"""

import os
import subprocess
import base64
import io
from pathlib import Path
from dataclasses import dataclass

try:
    from AppKit import NSWorkspace, NSImage
    from Foundation import NSData
    HAS_APPKIT = True
except ImportError:
    HAS_APPKIT = False


@dataclass
class RemoteApp:
    id: str           # bundle ID or path slug
    name: str
    icon_b64: str     # PNG bytes as base64
    path: str         # /Applications/Foo.app


def _icon_to_png_b64(app_path: str, size: int = 128) -> str:
    """Extract the app icon and return it as a base64-encoded 128×128 PNG."""
    if not HAS_APPKIT:
        return ""
    try:
        ws = NSWorkspace.sharedWorkspace()
        icon: NSImage = ws.iconForFile_(app_path)
        icon.setSize_((size, size))
        tiff = icon.TIFFRepresentation()
        # Convert TIFF → PNG via NSBitmapImageRep
        from AppKit import NSBitmapImageRep, NSPNGFileType
        rep = NSBitmapImageRep.imageRepWithData_(tiff)
        props = {NSBitmapImageRep.representationUsingType_properties_: None}
        from AppKit import NSDictionary
        png_data: NSData = rep.representationUsingType_properties_(
            NSPNGFileType, None
        )
        if png_data:
            return base64.b64encode(bytes(png_data)).decode()
    except Exception:
        pass
    return ""


def _bundle_id(app_path: str) -> str:
    """Read CFBundleIdentifier from Info.plist."""
    plist = os.path.join(app_path, "Contents", "Info.plist")
    if not os.path.exists(plist):
        return Path(app_path).stem.lower().replace(" ", ".")
    try:
        result = subprocess.run(
            ["defaults", "read", plist, "CFBundleIdentifier"],
            capture_output=True, text=True, timeout=3
        )
        bid = result.stdout.strip()
        if bid:
            return bid
    except Exception:
        pass
    return Path(app_path).stem.lower().replace(" ", ".")


_SYSTEM_SKIP = {
    "MRT.app", "Stocks.app", "Chess.app", "DVD Player.app",
    "Ticket Viewer.app", "Directory Utility.app", "Migration Assistant.app",
    "Wireless Diagnostics.app",
}


def list_apps() -> list[RemoteApp]:
    """Return all user-visible installed applications."""
    search_dirs = [
        Path("/Applications"),
        Path.home() / "Applications",
    ]
    apps: list[RemoteApp] = []
    seen: set[str] = set()

    for base in search_dirs:
        if not base.exists():
            continue
        for app_path in sorted(base.glob("*.app")):
            name = app_path.stem
            if name in _SYSTEM_SKIP:
                continue
            bid = _bundle_id(str(app_path))
            if bid in seen:
                continue
            seen.add(bid)
            icon = _icon_to_png_b64(str(app_path))
            apps.append(RemoteApp(
                id=bid,
                name=name,
                icon_b64=icon,
                path=str(app_path),
            ))

    return apps


def launch_app(app_id: str, all_apps: list[RemoteApp]) -> bool:
    """Launch an app by bundle ID."""
    for app in all_apps:
        if app.id == app_id:
            try:
                subprocess.Popen(
                    ["open", app.path],
                    stdout=subprocess.DEVNULL,
                    stderr=subprocess.DEVNULL,
                    start_new_session=True
                )
                return True
            except Exception:
                return False
    return False
