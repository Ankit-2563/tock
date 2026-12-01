"""
apps_mac.py – macOS app discovery and launching.

Discovers built-in Apple applications, system utilities, and user-installed
applications across /Applications, ~/Applications, /System/Applications,
/System/Applications/Utilities, and Finder.app using Info.plist (plistlib)
and AppKit icons.
"""

import base64
import os
import plistlib
import subprocess
from dataclasses import dataclass
from pathlib import Path

try:
    from AppKit import (
        NSBitmapImageRep,
        NSCalibratedRGBColorSpace,
        NSCompositingOperationCopy,
        NSGraphicsContext,
        NSImageInterpolationHigh,
        NSPNGFileType,
        NSWorkspace,
    )
    HAS_APPKIT = True
except ImportError:
    HAS_APPKIT = False


@dataclass
class RemoteApp:
    id: str           # bundle ID or path slug
    name: str
    icon_b64: str     # PNG bytes as base64
    path: str         # /Applications/Foo.app


_EXACT_SKIP_NAMES = {
    "MRT",
    "TockBridge",
}

_SEARCH_ROOTS = [
    (Path("/Applications"), 2),
    (Path.home() / "Applications", 2),
    (Path("/System/Applications"), 2),
    (Path("/System/Cryptexes/App/System/Applications"), 2),
]

_EXTRA_BUNDLES = [
    Path("/System/Library/CoreServices/Finder.app"),
    Path("/System/Library/CoreServices/Applications/Keychain Access.app"),
]


def _icon_to_png_b64(app_path: str, size: int = 128) -> str:
    """Render the app icon cleanly at size x size pixels and return base64 PNG."""
    if not HAS_APPKIT:
        return ""
    try:
        ws = NSWorkspace.sharedWorkspace()
        icon = ws.iconForFile_(app_path)
        if icon is None:
            return ""
        icon.setSize_((size, size))

        rep = NSBitmapImageRep.alloc().initWithBitmapDataPlanes_pixelsWide_pixelsHigh_bitsPerSample_samplesPerPixel_hasAlpha_isPlanar_colorSpaceName_bytesPerRow_bitsPerPixel_(
            None, size, size, 8, 4, True, False, NSCalibratedRGBColorSpace, 0, 0
        )
        if rep is not None:
            ctx = NSGraphicsContext.graphicsContextWithBitmapImageRep_(rep)
            if ctx is not None:
                NSGraphicsContext.saveGraphicsState()
                try:
                    NSGraphicsContext.setCurrentContext_(ctx)
                    ctx.setImageInterpolation_(NSImageInterpolationHigh)
                    icon.drawInRect_fromRect_operation_fraction_(
                        ((0, 0), (size, size)),
                        ((0, 0), (0, 0)),
                        NSCompositingOperationCopy,
                        1.0,
                    )
                finally:
                    NSGraphicsContext.restoreGraphicsState()
                png_data = rep.representationUsingType_properties_(NSPNGFileType, None)
                if png_data:
                    return base64.b64encode(bytes(png_data)).decode()

        # Fallback if explicit bitmap context could not be allocated
        tiff = icon.TIFFRepresentation()
        if tiff is None:
            return ""
        fallback_rep = NSBitmapImageRep.imageRepWithData_(tiff)
        if fallback_rep is None:
            return ""
        png_data = fallback_rep.representationUsingType_properties_(NSPNGFileType, None)
        if png_data:
            return base64.b64encode(bytes(png_data)).decode()
    except Exception:
        pass
    return ""


def _read_plist(app_path: Path) -> dict:
    plist_path = app_path / "Contents" / "Info.plist"
    if not plist_path.exists():
        return {}
    try:
        with open(plist_path, "rb") as f:
            data = plistlib.load(f)
            return data if isinstance(data, dict) else {}
    except Exception:
        return {}


def _is_truthy(val) -> bool:
    if isinstance(val, bool):
        return val
    if isinstance(val, (int, float)):
        return val != 0
    if isinstance(val, str):
        return val.strip().lower() in ("1", "true", "yes")
    return False


def _collect_app_bundles() -> list[Path]:
    candidates: list[Path] = []

    def walk_dir(directory: Path, depth: int):
        if depth <= 0:
            return
        try:
            if not directory.exists():
                return
            entries = sorted(directory.iterdir(), key=lambda p: p.name.lower())
        except OSError:
            return
        for entry in entries:
            try:
                if entry.name.startswith("."):
                    continue
                if entry.suffix == ".app":
                    candidates.append(entry)
                elif entry.is_dir() and not entry.is_symlink() and depth > 1:
                    walk_dir(entry, depth - 1)
            except OSError:
                continue

    for root, max_depth in _SEARCH_ROOTS:
        walk_dir(root, max_depth)

    for extra in _EXTRA_BUNDLES:
        try:
            if extra.exists():
                candidates.append(extra)
        except OSError:
            continue

    return candidates


def discovery_fingerprint() -> str:
    """Fast mtime fingerprint across macOS application directories."""
    parts: list[str] = []
    dirs = [
        Path("/Applications"),
        Path.home() / "Applications",
        Path("/System/Applications"),
        Path("/System/Applications/Utilities"),
        Path("/System/Cryptexes/App/System/Applications"),
    ]
    for d in dirs:
        try:
            st = d.stat()
            parts.append(f"{d}:{int(st.st_mtime)}:{st.st_size}")
        except OSError:
            parts.append(f"{d}:missing")
    return "|".join(parts)


def list_apps() -> list[RemoteApp]:
    """Discover all user-facing built-in, system, and user-installed macOS apps."""
    apps: list[RemoteApp] = []
    seen_ids: set[str] = set()
    seen_paths: set[str] = set()

    for app_path in _collect_app_bundles():
        try:
            resolved = os.path.realpath(str(app_path))
        except OSError:
            continue
        if resolved in seen_paths or not os.path.exists(resolved):
            continue

        plist = _read_plist(Path(resolved))
        # Skip pure background daemons / menu-bar-only helpers unless explicitly known apps
        if _is_truthy(plist.get("LSBackgroundOnly")) or _is_truthy(plist.get("LSUIElement")):
            continue

        stem_name = app_path.stem
        if stem_name in _EXACT_SKIP_NAMES:
            continue

        display_name = (
            str(plist.get("CFBundleDisplayName") or "").strip()
            or str(plist.get("CFBundleName") or "").strip()
            or stem_name
        )
        # Prefer clean .app folder name when CFBundleName is overly short or internal
        name = stem_name if stem_name else display_name

        bid = str(plist.get("CFBundleIdentifier") or "").strip()
        if not bid:
            bid = f"mac.{stem_name.lower().replace(' ', '.')}"

        norm_bid = bid.lower()
        if norm_bid in seen_ids:
            continue

        seen_paths.add(resolved)
        seen_ids.add(norm_bid)

        icon = _icon_to_png_b64(resolved)
        apps.append(
            RemoteApp(
                id=bid,
                name=name,
                icon_b64=icon,
                path=resolved,
            )
        )

    apps.sort(key=lambda a: a.name.lower())
    return apps


def launch_app(app_id: str, all_apps: list[RemoteApp]) -> bool:
    """Launch a macOS app by bundle ID."""
    for app in all_apps:
        if app.id == app_id:
            try:
                subprocess.Popen(
                    ["open", "-a", app.path],
                    stdout=subprocess.DEVNULL,
                    stderr=subprocess.DEVNULL,
                    start_new_session=True,
                )
                return True
            except Exception:
                return False
    return False
