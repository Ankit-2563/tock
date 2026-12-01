"""Tests for cross-platform PC system telemetry and AI agent approval workflows."""

import base64
import json
import os
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path
from unittest.mock import patch

_TEST_HOME = tempfile.mkdtemp(prefix="tockbridge_stats_home_")
os.environ["HOME"] = _TEST_HOME

sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "tock_bridge"))

import agent_approvals
import crypto
import server
import system_stats


class TestSystemStatsParsers(unittest.TestCase):
    def test_mac_parsers_extract_ram_battery_gpu_and_net(self):
        vm = (
            "Mach Virtual Memory Statistics: (page size of 16384 bytes)\n"
            "Pages active:                                120000.\n"
            "Pages wired down:                            100000.\n"
            "Pages purgeable:                              10000.\n"
            "Anonymous pages:                             200000.\n"
            "Pages occupied by compressor:                 50000.\n"
        )
        used_gb, total_gb = system_stats.parse_mac_vm_stat(vm, 8 * 1024**3)
        self.assertEqual(total_gb, 8.0)
        self.assertGreater(used_gb, 4.0)
        self.assertLessEqual(used_gb, 8.0)

        batt_pct, charging = system_stats.parse_mac_pmset_battery(
            "Now drawing from 'Battery Power'\n -InternalBattery-0 (id=123)\t67%; discharging; 5:10 remaining"
        )
        self.assertEqual(batt_pct, 67)
        self.assertFalse(charging)

        batt_pct2, charging2 = system_stats.parse_mac_pmset_battery(
            "Now drawing from 'AC Power'\n -InternalBattery-0 (id=123)\t92%; charging; 0:25 remaining"
        )
        self.assertEqual(batt_pct2, 92)
        self.assertTrue(charging2)

        gpu_name, gpu_pct = system_stats.parse_mac_ioreg_gpu(
            '+-o AGXAccelerator <class AGXAccelerator>\n"model" = "Apple M1"\n"Device Utilization %" = 38\n'
        )
        self.assertEqual(gpu_name, "Apple M1")
        self.assertEqual(gpu_pct, 38.0)

        rx, tx = system_stats.parse_mac_netstat(
            "Name Mtu Network Address Ipkts Ierrs Ibytes Opkts Oerrs Obytes Coll\n"
            "lo0 16384 <Link#1> 100 0 99999 100 0 88888 0\n"
            "en0 1500 <Link#6> aa:bb:cc 500 0 250000 300 0 120000 0\n"
        )
        self.assertEqual((rx, tx), (250000, 120000))

    def test_linux_and_nvidia_parsers(self):
        idle, total = system_stats.parse_linux_stat("cpu  100 20 50 800 30 0 0 0 0 0\n")
        self.assertEqual(idle, 830)
        self.assertEqual(total, 1000)

        used, tot = system_stats.parse_linux_meminfo(
            "MemTotal:       16777216 kB\nMemFree:         2097152 kB\nMemAvailable:    8388608 kB\n"
        )
        self.assertEqual((used, tot), (8.0, 16.0))

        rx, tx = system_stats.parse_linux_net_dev(
            "Inter-| Receive | Transmit\n"
            " face |bytes packets errs drop fifo frame compressed multicast|bytes packets\n"
            "    lo: 1000 10 0 0 0 0 0 0 1000 10 0 0 0 0 0 0\n"
            "  eth0: 500000 100 0 0 0 0 0 0 250000 80 0 0 0 0 0 0\n"
        )
        self.assertEqual((rx, tx), (500000, 250000))

        name, util, temp = system_stats.parse_nvidia_smi_line("NVIDIA GeForce RTX 4070, 42, 61")
        self.assertEqual(name, "NVIDIA GeForce RTX 4070")
        self.assertEqual(util, 42.0)
        self.assertEqual(temp, 61.0)

    def test_detect_active_agents_and_live_snapshot(self):
        detected = system_stats.detect_active_agent_names("zsh\nclaude\nCursor\npython3\n")
        self.assertIn("Claude Code", detected)
        self.assertIn("Cursor", detected)

        snap = system_stats.monitor.snapshot()
        self.assertTrue(snap["hostname"])
        self.assertGreater(snap["ram_total_gb"], 0.0)
        self.assertGreater(snap["disk_total_gb"], 0.0)


class TestAgentApprovalsAndHooks(unittest.TestCase):
    def test_risk_classification_fail_closed(self):
        self.assertFalse(agent_approvals.is_high_risk("Read"))
        self.assertFalse(agent_approvals.is_high_risk("Grep"))
        self.assertTrue(agent_approvals.is_high_risk("Bash"))
        self.assertTrue(agent_approvals.is_high_risk("Edit"))
        self.assertTrue(agent_approvals.is_high_risk("mcp__github__create_issue"))

    def test_permission_wait_and_phone_allow_deny(self):
        store = agent_approvals.ApprovalStore()
        # No phone connected -> immediately returns None (falls back to terminal)
        payload = {
            "tool_name": "Bash",
            "tool_input": {"command": "git status"},
            "cwd": "/tmp/demo",
            "session_id": "sess-1",
        }
        self.assertIsNone(agent_approvals.handle_claude_or_codex_permission(payload, store, "Claude Code"))

        # Connect phone and resolve asynchronously via decide()
        store.touch_phone()
        results: list = []

        def _ask():
            results.append(
                agent_approvals.handle_claude_or_codex_permission(payload, store, "Claude Code", timeout_sec=30)
            )

        t = threading.Thread(target=_ask)
        t.start()
        deadline = time.time() + 2.0
        snap = []
        while time.time() < deadline:
            snap = store.snapshot()
            if snap:
                break
            time.sleep(0.02)

        self.assertEqual(len(snap), 1)
        self.assertTrue(snap[0]["high_risk"])
        self.assertEqual(snap[0]["project"], "demo")
        self.assertTrue(store.decide(snap[0]["id"], "allow"))
        t.join(timeout=2.0)

        self.assertEqual(
            results[0],
            {
                "hookSpecificOutput": {
                    "hookEventName": "PermissionRequest",
                    "decision": {"behavior": "allow"},
                }
            },
        )

    def test_cursor_translation_and_withdraw_on_continued(self):
        store = agent_approvals.ApprovalStore()
        store.touch_phone()

        cursor_req = {
            "hook_event_name": "beforeShellExecution",
            "command": "rm -rf dist",
            "cwd": "/Users/dev/project",
            "conversation_id": "conv-9",
        }
        out: list = []
        t = threading.Thread(
            target=lambda: out.append(agent_approvals.handle_cursor_permission(cursor_req, store, timeout_sec=30))
        )
        t.start()

        deadline = time.time() + 2.0
        snap = []
        while time.time() < deadline:
            snap = store.snapshot()
            if snap:
                break
            time.sleep(0.02)
        self.assertEqual(len(snap), 1)
        self.assertTrue(store.decide(snap[0]["id"], "deny"))
        t.join(timeout=2.0)

        self.assertEqual(out[0]["permission"], "deny")

    def test_hook_install_and_uninstall_preserves_existing_hooks(self):
        with tempfile.TemporaryDirectory() as tmp:
            fake_home = Path(tmp)
            claude_file = fake_home / ".claude" / "settings.json"
            claude_file.parent.mkdir(parents=True)
            claude_file.write_text(
                json.dumps(
                    {
                        "theme": "dark",
                        "hooks": {
                            "PermissionRequest": [
                                {"matcher": "*", "hooks": [{"type": "command", "command": "echo existing"}]}
                            ]
                        },
                    }
                )
            )
            with patch.object(Path, "home", return_value=fake_home):
                status_on = agent_approvals.configure_all_hooks(True, port=7439)
                self.assertEqual(status_on, {"claude": True, "codex": True, "cursor": True})
                saved = json.loads(claude_file.read_text())
                self.assertEqual(saved["theme"], "dark")
                self.assertEqual(len(saved["hooks"]["PermissionRequest"]), 2)

                status_off = agent_approvals.configure_all_hooks(False, port=7439)
                self.assertEqual(status_off, {"claude": False, "codex": False, "cursor": False})
                saved_after = json.loads(claude_file.read_text())
                self.assertEqual(len(saved_after["hooks"]["PermissionRequest"]), 1)
                self.assertEqual(saved_after["hooks"]["PermissionRequest"][0]["hooks"][0]["command"], "echo existing")

    def test_encrypted_system_stats_and_decide_endpoints(self):
        server.config.mark_paired("Pixel 8")
        client = server.app.test_client()
        key = server.config.session_key

        card = agent_approvals.store.enqueue_test_card(
            source="Claude Code",
            tool_name="Bash",
            command="echo hi",
            timeout_sec=30,
        )

        sig_get = crypto.hmac_sign(key, b"")
        resp = client.get("/system_stats", headers={"X-Tock-Sig": sig_get})
        self.assertEqual(resp.status_code, 200)
        dec = json.loads(crypto.decrypt(key, base64.b64decode(resp.data)))
        self.assertIn("stats", dec)
        self.assertTrue(any(a["id"] == card.id for a in dec["approvals"]))

        raw = json.dumps({"id": card.id, "decision": "allow"}).encode()
        b64_body = base64.b64encode(crypto.encrypt(key, raw))
        sig_post = crypto.hmac_sign(key, b64_body)
        dec_resp = client.post("/agent_decide", data=b64_body, headers={"X-Tock-Sig": sig_post})
        self.assertEqual(dec_resp.status_code, 200)
        dec_out = json.loads(crypto.decrypt(key, base64.b64decode(dec_resp.data)))
        self.assertTrue(dec_out["ok"])


if __name__ == "__main__":
    unittest.main()
