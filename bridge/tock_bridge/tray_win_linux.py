"""
tray_win_linux.py – Windows / Linux system tray using pystray.

Users click "Enter Pairing Code…" and type the 6-digit code shown on mobile.
"""

import sys
import os
import threading
import webbrowser

sys.path.insert(0, os.path.dirname(__file__))

import config as cfg_mod
import discovery
import server as srv
import agent_approvals
import system_stats

config = cfg_mod.config

try:
    from PIL import Image, ImageDraw
    import pystray
    if sys.platform == "win32":
        import pystray._win32  # ensure PyInstaller bundles Windows tray backend
    HAS_TRAY = True
except Exception as _tray_err:
    print(f"Tray backend unavailable: {_tray_err}")
    HAS_TRAY = False


def _create_icon_image(size=64) -> "Image.Image":
    img = Image.new("RGBA", (size, size), (0x14, 0x19, 0x1C, 255))
    draw = ImageDraw.Draw(img)
    half = size // 2
    draw.pieslice([0, -half, size, half], start=90, end=180, fill=(0xEB, 0x3C, 0x11, 255))
    draw.pieslice([0, -half, size, half], start=0, end=90, fill=(0xFF, 0x44, 0x11, 255))
    draw.pieslice([0, half, size, size + half], start=180, end=360, fill=(0xF8, 0xF7, 0xF9, 255))
    return img


_pin_dialog_lock = threading.Lock()


def _prompt_pin_dialog() -> str | None:
    try:
        import tkinter as tk

        result = {"code": None}
        root = tk.Tk()
        root.title("Pair Tock Phone")
        root.resizable(False, False)
        root.attributes("-topmost", True)

        frame = tk.Frame(root, padx=18, pady=14)
        frame.pack(fill="both", expand=True)

        tk.Label(
            frame,
            text="Enter the 6-digit pairing code shown on your phone:",
        ).pack(anchor="w", pady=(0, 8))

        var = tk.StringVar()
        entry = tk.Entry(frame, textvariable=var, width=16, font=("Segoe UI", 14), justify="center")
        entry.pack(fill="x", pady=(0, 12))

        def submit(_event=None):
            result["code"] = var.get()
            root.destroy()

        def cancel(_event=None):
            root.destroy()

        btn_row = tk.Frame(frame)
        btn_row.pack(fill="x")
        tk.Button(btn_row, text="Cancel", width=10, command=cancel).pack(side="right", padx=(6, 0))
        tk.Button(btn_row, text="Pair", width=10, command=submit).pack(side="right")

        root.bind("<Return>", submit)
        root.bind("<Escape>", cancel)
        root.protocol("WM_DELETE_WINDOW", cancel)

        # Center on screen and force focus so Windows accepts keyboard input immediately
        root.update_idletasks()
        w, h = root.winfo_width(), root.winfo_height()
        x = (root.winfo_screenwidth() - w) // 2
        y = (root.winfo_screenheight() - h) // 2
        root.geometry(f"+{x}+{y}")
        root.deiconify()
        root.lift()
        root.focus_force()
        entry.focus_set()

        root.mainloop()
        return result["code"]
    except Exception:
        if sys.stdin is not None and getattr(sys.stdin, "isatty", lambda: False)():
            return input("Enter 6-digit pairing code from phone: ")
        webbrowser.open("http://127.0.0.1:7439/pair")
        return None


def _build_menu(stop_event: threading.Event | None = None):
    paired = config.is_paired()

    def enter_pin(icon, item):
        def _worker():
            if not _pin_dialog_lock.acquire(blocking=False):
                return
            try:
                code = _prompt_pin_dialog()
                if code:
                    ok, msg = srv.confirm_pairing_code(code)
                    print(msg)
                    icon.menu = _build_menu(stop_event)
            finally:
                _pin_dialog_lock.release()

        threading.Thread(target=_worker, daemon=True).start()

    any_hooks = any(agent_approvals.hooks_status().values())
    hooks_label = (
        "Remove AI Agent Hooks"
        if any_hooks
        else "Enable AI Agent Hooks (Claude / Codex / Cursor)"
    )

    def toggle_hooks(icon, item):
        agent_approvals.configure_all_hooks(not any(agent_approvals.hooks_status().values()))
        icon.menu = _build_menu(stop_event)

    def test_agent_prompt(icon, item):
        agent_approvals.store.enqueue_test_card(
            source="Claude Code",
            tool_name="Bash",
            command="git status && pytest bridge/tests/test_discovery_and_order.py",
        )

    def refresh_apps(icon, item):
        threading.Thread(target=lambda: srv._get_apps(force_refresh=True), daemon=True).start()

    def unpair(icon, item):
        config.unpair()
        srv.clear_pending_pair()
        icon.menu = _build_menu(stop_event)

    def quit_app(icon, item):
        if stop_event is not None:
            stop_event.set()
        try:
            system_stats.monitor.stop()
        except Exception:
            pass
        try:
            icon.stop()
        except Exception:
            pass
        os._exit(0)

    return pystray.Menu(
        pystray.MenuItem(
            f"Connected to {config.paired_device() or 'Phone'}" if paired else "Waiting for Tock on WiFi...",
            lambda i, it: None,
            enabled=False
        ),
        pystray.MenuItem("Enter Pairing Code…", enter_pin),
        pystray.Menu.SEPARATOR,
        pystray.MenuItem(hooks_label, toggle_hooks),
        pystray.MenuItem("Send Test Agent Prompt", test_agent_prompt),
        pystray.Menu.SEPARATOR,
        pystray.MenuItem("Refresh Apps Cache", refresh_apps),
        pystray.MenuItem("Unpair Device", unpair),
        pystray.Menu.SEPARATOR,
        pystray.MenuItem("Quit Tock Bridge", quit_app),
    )


def run():
    if not HAS_TRAY:
        print("pystray / Pillow not installed. Running headless.")
        stop = threading.Event()
        t_disc = threading.Thread(
            target=discovery.start_discovery_listener,
            args=(config.pairing_key, stop),
            daemon=True
        )
        t_disc.start()
        srv.run_server()
        return

    stop = threading.Event()
    t_disc = threading.Thread(
        target=discovery.start_discovery_listener,
        args=(config.pairing_key, stop),
        daemon=True
    )
    t_http = threading.Thread(target=srv.run_server, daemon=True)
    t_disc.start()
    t_http.start()

    icon = pystray.Icon(
        "tock_bridge",
        icon=_create_icon_image(),
        title="Tock Bridge",
        menu=_build_menu(stop)
    )
    icon.run()
