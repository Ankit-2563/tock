"""
tray_mac.py – macOS menu bar app using rumps.

Lives in the top-right menu bar. Users click "Enter Pairing Code…" and type
the 6-digit code displayed on the Tock mobile Hot Apps screen.
"""

import rumps
import threading
import sys
import os

sys.path.insert(0, os.path.dirname(__file__))

import config as cfg_mod
import discovery
import server as srv
import agent_approvals

config = cfg_mod.config


class TockBridgeApp(rumps.App):
    def __init__(self):
        super().__init__("Tock", quit_button=None)
        self._stop_event = threading.Event()
        self._rebuild_menu()

    def _rebuild_menu(self):
        paired = config.is_paired()
        pending, pending_dev = srv.has_pending_pair()

        if paired:
            dev = config.paired_device() or "Phone"
            status = f"Connected to {dev}"
        elif pending:
            status = f"Pair request from {pending_dev or 'Phone'}"
        else:
            status = "Waiting for Tock on WiFi..."

        hooks = agent_approvals.hooks_status()
        any_hooks = any(hooks.values())
        hooks_label = (
            "Remove AI Agent Hooks"
            if any_hooks
            else "Enable AI Agent Hooks (Claude / Codex / Cursor)"
        )

        self.menu.clear()
        self.menu = [
            rumps.MenuItem(status, callback=None),
            rumps.MenuItem("Enter Pairing Code…", callback=self._enter_pin),
            None,
            rumps.MenuItem(hooks_label, callback=self._toggle_hooks),
            rumps.MenuItem("Send Test Agent Prompt", callback=self._test_agent_prompt),
            None,
            rumps.MenuItem("Refresh Apps Cache", callback=self._refresh_apps),
            rumps.MenuItem("Unpair Device", callback=self._unpair),
            None,
            rumps.MenuItem("About Tock Bridge", callback=self._about),
            rumps.MenuItem("Quit", callback=self._quit),
        ]

    def _enter_pin(self, _):
        win = rumps.Window(
            title="Pair Tock Phone",
            message="Enter the 6-digit pairing code shown on your phone:",
            default_text="",
            ok="Pair",
            cancel="Cancel",
            dimensions=(220, 28),
        )
        resp = win.run()
        if resp.clicked:
            ok, msg = srv.confirm_pairing_code(resp.text)
            self._rebuild_menu()
            if ok:
                rumps.notification("Tock Bridge", "Paired", msg)
            else:
                rumps.alert("Pairing Failed", msg)

    def _toggle_hooks(self, _):
        any_hooks = any(agent_approvals.hooks_status().values())
        res = agent_approvals.configure_all_hooks(not any_hooks)
        self._rebuild_menu()
        if any(res.values()):
            rumps.notification("Tock Bridge", "AI Agent Hooks Installed", "Claude Code, Codex & Cursor prompts can now be approved on your phone.")
        else:
            rumps.notification("Tock Bridge", "AI Agent Hooks Removed", "Agent prompts returned to terminal-only mode.")

    def _test_agent_prompt(self, _):
        agent_approvals.store.enqueue_test_card(
            source="Claude Code",
            tool_name="Bash",
            command="git status && pytest bridge/tests/test_discovery_and_order.py",
        )
        rumps.notification("Tock Bridge", "Test Approval Sent", "Swipe right-to-left in Tock on your phone to Allow or Deny.")

    def _refresh_apps(self, _):
        threading.Thread(target=lambda: srv._get_apps(force_refresh=True), daemon=True).start()
        rumps.notification("Tock Bridge", "Refreshing Apps", "Updated installed apps & icons cache.")

    def _unpair(self, _):
        config.unpair()
        srv.clear_pending_pair()
        self._rebuild_menu()
        rumps.notification("Tock Bridge", "Device unpaired", "Swipe up in Tock to pair again.")

    def _about(self, _):
        rumps.alert("Tock Bridge", "Local encrypted launcher bridge for Tock.\n\nPort: 7439 (HTTP) / 7440 (UDP)")

    def _quit(self, _):
        self._stop_event.set()
        rumps.quit_application()

    @rumps.timer(5)
    def _refresh_menu(self, _):
        self._rebuild_menu()


def run():
    stop = threading.Event()
    t_disc = threading.Thread(
        target=discovery.start_discovery_listener,
        args=(config.pairing_key, stop),
        daemon=True
    )
    t_http = threading.Thread(
        target=srv.run_server,
        daemon=True
    )
    t_disc.start()
    t_http.start()

    TockBridgeApp().run()
