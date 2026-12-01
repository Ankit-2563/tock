"""
main.py – Entry point for Tock Bridge desktop companion.

Dispatches to the platform-specific tray implementation.
"""

import os
import sys
import traceback
from pathlib import Path

# Redirect None stdio in windowed/frozen builds (Windows --windowed / macOS .app)
# so Flask/Click/logging never crash with AttributeError on sys.stdout/stderr.
def _setup_windowed_stdio():
    if sys.stdout is not None and sys.stderr is not None:
        return
    try:
        log_dir = Path.home() / ".tockbridge"
        log_dir.mkdir(exist_ok=True)
        log_path = log_dir / "bridge.log"
        if log_path.exists() and log_path.stat().st_size > 1_000_000:
            log_path.write_text("", encoding="utf-8")
        stream = open(log_path, "a", encoding="utf-8", buffering=1)
        if sys.stdout is None:
            sys.stdout = stream
        if sys.stderr is None:
            sys.stderr = stream
    except Exception:
        devnull = open(os.devnull, "w", encoding="utf-8")
        if sys.stdout is None:
            sys.stdout = devnull
        if sys.stderr is None:
            sys.stderr = devnull


_setup_windowed_stdio()

# Allow sibling imports when run directly
sys.path.insert(0, os.path.dirname(__file__))

if sys.platform == "darwin":
    from tray_mac import run
elif sys.platform == "win32":
    from tray_win_linux import run
else:
    from tray_win_linux import run

if __name__ == "__main__":
    try:
        run()
    except Exception:
        traceback.print_exc()
        raise
