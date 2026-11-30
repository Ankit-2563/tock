"""
main.py – Entry point for Tock Bridge desktop companion.

Dispatches to the platform-specific tray implementation.
"""

import sys
import os

# Allow sibling imports when run directly
sys.path.insert(0, os.path.dirname(__file__))

if sys.platform == "darwin":
    from tray_mac import run
elif sys.platform == "win32":
    from tray_win_linux import run
else:
    from tray_win_linux import run

if __name__ == "__main__":
    run()
