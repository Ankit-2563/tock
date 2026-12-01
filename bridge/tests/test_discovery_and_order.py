"""Unit & integration tests for macOS, Windows, Linux discovery and order persistence."""

import io
import json
import os
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from PIL import Image

_TEST_HOME = tempfile.mkdtemp(prefix="tockbridge_test_home_")
os.environ["HOME"] = _TEST_HOME

sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "tock_bridge"))

import apps_linux
import apps_mac
import apps_windows
import server


class TestMacDiscovery(unittest.TestCase):
    def test_discovers_builtin_and_user_apps_without_duplicates(self):
        if sys.platform != "darwin":
            self.skipTest("macOS only")
        apps = apps_mac.list_apps()
        self.assertGreater(len(apps), 10)
        names = {a.name for a in apps}
        # Built-in Apple apps from /System/Applications and CoreServices
        self.assertTrue(
            {"Finder", "Calculator", "Calendar"}.intersection(names),
            f"Expected built-in Apple apps in {sorted(names)[:20]}",
        )
        # No duplicate IDs or paths
        ids = [a.id.lower() for a in apps]
        self.assertEqual(len(ids), len(set(ids)))
        paths = [a.path for a in apps]
        self.assertEqual(len(paths), len(set(paths)))
        # Icons retrieved for built-in apps and kept compact (~128px PNG, not 2MB raw icns)
        finder = next((a for a in apps if a.name == "Finder"), None)
        terminal = next((a for a in apps if a.name == "Terminal"), None)
        self.assertIsNotNone(finder)
        self.assertIsNotNone(terminal)
        if apps_mac.HAS_APPKIT:
            self.assertTrue(20 < len(finder.icon_b64) < 120_000)
            self.assertTrue(20 < len(terminal.icon_b64) < 120_000)

    def test_unreadable_directory_does_not_crash_discovery(self):
        with patch.object(Path, "exists", side_effect=PermissionError("denied")):
            self.assertEqual(apps_mac._collect_app_bundles(), [])

    def test_fingerprint_is_stable_when_unchanged(self):
        if sys.platform != "darwin":
            self.skipTest("macOS only")
        self.assertEqual(apps_mac.discovery_fingerprint(), apps_mac.discovery_fingerprint())


class TestWindowsDiscovery(unittest.TestCase):
    def test_merges_shortcuts_and_builtin_uwp_without_duplicates(self):
        lnk_apps = [
            apps_windows.RemoteApp("win.lnk.chrome", "Google Chrome", "abc", r"C:\Chrome\chrome.exe"),
        ]
        reg_apps = [
            apps_windows.RemoteApp("win.reg.chrome", "Google Chrome", "def", r"C:\Chrome\chrome.exe"),
            apps_windows.RemoteApp("win.reg.vlc", "VLC media player", "ghi", r"C:\VLC\vlc.exe"),
        ]
        uwp_apps = [
            apps_windows.RemoteApp(
                "win.uwp.microsoft_windowscalculator",
                "Calculator",
                "",
                "shell:AppsFolder\\Microsoft.WindowsCalculator_8wekyb3d8bbwe!App",
            ),
            apps_windows.RemoteApp(
                "win.uwp.windows_immersivecontrolpanel",
                "Settings",
                "",
                "shell:AppsFolder\\windows.immersivecontrolpanel_cw5n1h2txyewy!microsoft.windows.immersivecontrolpanel",
            ),
        ]

        with (
            patch.object(apps_windows, "_read_start_menu_shortcuts", return_value=lnk_apps),
            patch.object(apps_windows, "_read_registry_apps", return_value=reg_apps),
            patch.object(apps_windows, "_read_start_apps", return_value=uwp_apps),
        ):
            apps = apps_windows.list_apps()

        names = [a.name for a in apps]
        self.assertEqual(names.count("Google Chrome"), 1)
        self.assertIn("Calculator", names)
        self.assertIn("Settings", names)
        self.assertIn("VLC media player", names)
        # Shortcut icon preferred over registry duplicate
        chrome = next(a for a in apps if a.name == "Google Chrome")
        self.assertEqual(chrome.icon_b64, "abc")

    def test_launch_uwp_uses_explorer(self):
        uwp = apps_windows.RemoteApp("win.uwp.calc", "Calculator", "", "shell:AppsFolder\\Calc!App")
        with patch.object(apps_windows.subprocess, "Popen") as mock_popen:
            ok = apps_windows.launch_app("win.uwp.calc", [uwp])
            self.assertTrue(ok)
            mock_popen.assert_called_once()
            self.assertEqual(mock_popen.call_args[0][0], ["explorer.exe", "shell:AppsFolder\\Calc!App"])

    def test_uwp_manifest_logo_extraction(self):
        with tempfile.TemporaryDirectory() as tmp:
            pkg = Path(tmp)
            assets = pkg / "Assets"
            assets.mkdir()
            img_buf = io.BytesIO()
            Image.new("RGBA", (64, 64), (0, 128, 255, 255)).save(img_buf, format="PNG")
            (assets / "Square150x150Logo.scale-200.png").write_bytes(img_buf.getvalue())
            (pkg / "AppxManifest.xml").write_text(
                '<?xml version="1.0" encoding="utf-8"?>'
                '<Package xmlns="http://schemas.microsoft.com/appx/manifest/foundation/windows10">'
                "<Properties><Logo>Assets\\StoreLogo.png</Logo></Properties>"
                '<Applications><Application Id="App">'
                '<VisualElements Square150x150Logo="Assets\\Square150x150Logo.png" />'
                "</Application></Applications></Package>"
            )
            b64 = apps_windows._find_uwp_logo_b64(str(pkg))
            self.assertTrue(len(b64) > 20)


class TestLinuxDiscovery(unittest.TestCase):
    def test_xdg_discovery_dedup_icons_and_dynamic_update(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            user_data = root / "user_share"
            sys_data = root / "sys_share"
            user_apps = user_data / "applications"
            sys_apps = sys_data / "applications"
            icon_dir = sys_data / "icons" / "hicolor" / "128x128" / "apps"
            user_apps.mkdir(parents=True)
            sys_apps.mkdir(parents=True)
            icon_dir.mkdir(parents=True)

            # Create valid 32x32 PNG icon
            img_buf = io.BytesIO()
            Image.new("RGBA", (32, 32), (255, 0, 0, 255)).save(img_buf, format="PNG")
            (icon_dir / "firefox.png").write_bytes(img_buf.getvalue())

            # System entries including DBusActivatable built-in app without Exec
            (sys_apps / "firefox.desktop").write_text(
                "[Desktop Entry]\nType=Application\nName=Firefox System\nExec=/usr/bin/firefox %u\nIcon=firefox\n"
            )
            (sys_apps / "org.gnome.Terminal.desktop").write_text(
                "[Desktop Entry]\nType=Application\nName=Terminal\nDBusActivatable=true\nIcon=utilities-terminal\n"
            )
            (sys_apps / "hidden.desktop").write_text(
                "[Desktop Entry]\nType=Application\nName=HiddenHelper\nExec=/bin/true\nNoDisplay=true\n"
            )
            # User override for same desktop id
            (user_apps / "firefox.desktop").write_text(
                '[Desktop Entry]\nType=Application\nName=Firefox Custom\nExec="/opt/firefox/ff" %U\nIcon=firefox\n'
            )

            env = {
                "XDG_DATA_HOME": str(user_data),
                "XDG_DATA_DIRS": str(sys_data),
            }
            with (
                patch.object(apps_linux, "_DEFAULT_DATA_DIRS", ()),
                patch.dict(os.environ, env),
            ):
                apps_linux.discovery_fingerprint()
                apps = apps_linux.list_apps()
                self.assertEqual([a.name for a in apps], ["Firefox Custom", "Terminal"])
                self.assertEqual(apps[0].path, "/opt/firefox/ff")
                self.assertTrue(len(apps[0].icon_b64) > 10)
                self.assertEqual(apps[1].path, "gtk-launch org.gnome.Terminal.desktop")

                # Adding a new app updates directory mtime -> fingerprint changes
                os.utime(sys_apps, (1000, 1000))
                fp_before = apps_linux.discovery_fingerprint()
                (sys_apps / "calc.desktop").write_text(
                    "[Desktop Entry]\nType=Application\nName=Calculator\nExec=gnome-calculator\nIcon=missing-icon\n"
                )
                os.utime(sys_apps, (2000, 2000))
                fp_after = apps_linux.discovery_fingerprint()
                self.assertNotEqual(fp_before, fp_after)

                apps2 = apps_linux.list_apps()
                self.assertEqual([a.name for a in apps2], ["Calculator", "Firefox Custom", "Terminal"])
                # Missing icon handled gracefully as empty string
                calc = next(a for a in apps2 if a.name == "Calculator")
                self.assertEqual(calc.icon_b64, "")


class TestServerOrderPersistence(unittest.TestCase):
    def test_apply_saved_order_preserves_custom_and_appends_new(self):
        a = apps_mac.RemoteApp("id.a", "Alpha", "", "/a")
        b = apps_mac.RemoteApp("id.b", "Beta", "", "/b")
        c = apps_mac.RemoteApp("id.c", "Gamma", "", "/c")
        d = apps_mac.RemoteApp("id.d", "Delta", "", "/d")

        # User arranged [Gamma, Alpha] before Delta was installed and Beta was kept after
        ordered = server._apply_saved_order([a, b, c, d], ["id.c", "id.removed", "id.a", "id.b"])
        self.assertEqual([x.id for x in ordered], ["id.c", "id.a", "id.b", "id.d"])

    def test_dynamic_refresh_on_fingerprint_change_and_reorder_endpoint(self):
        import crypto
        app1 = apps_mac.RemoteApp("app.one", "One", "", "/one")
        app2 = apps_mac.RemoteApp("app.two", "Two", "", "/two")
        app3 = apps_mac.RemoteApp("app.three", "Three", "", "/three")

        server.config.mark_paired("Pixel")
        server._app_cache = []
        server._app_cache_fp = ""

        with (
            patch.object(server._apps_mod, "discovery_fingerprint", side_effect=["fp1", "fp1", "fp2"]),
            patch.object(server._apps_mod, "list_apps", side_effect=[[app1, app2], [app1, app2, app3]]),
        ):
            # Initial discovery
            first = server._get_apps()
            self.assertEqual([a.id for a in first], ["app.one", "app.two"])
            # Same fingerprint -> cached (no list_apps call)
            second = server._get_apps()
            self.assertEqual([a.id for a in second], ["app.one", "app.two"])

            # Reorder via encrypted /reorder_apps endpoint
            client = server.app.test_client()
            key = server.config.session_key
            raw = json.dumps({"ids": ["app.two", "app.one"]}).encode()
            b64_body = base64_b = __import__("base64").b64encode(crypto.encrypt(key, raw))
            sig = crypto.hmac_sign(key, b64_body)
            resp = client.post("/reorder_apps", data=b64_body, headers={"X-Tock-Sig": sig})
            self.assertEqual(resp.status_code, 200)

            # Fingerprint changed -> dynamic refresh keeps custom order + appends app3
            sig_get = crypto.hmac_sign(key, b"")
            apps_resp = client.get("/apps", headers={"X-Tock-Sig": sig_get})
            self.assertEqual(apps_resp.status_code, 200)
            dec = json.loads(
                crypto.decrypt(key, __import__("base64").b64decode(apps_resp.data))
            )
            self.assertEqual([a["id"] for a in dec], ["app.two", "app.one", "app.three"])


if __name__ == "__main__":
    unittest.main()
