# Tock Bridge

Companion desktop app for the **Tock** Android clock app.

Swipe **up** from the Tock clock face → a launcher panel appears showing pinned apps from your Mac / Windows / Linux machine. Tap any icon → the app opens on your desktop instantly.

---

## Downloads

| Platform | Download |
|---|---|
| **Android** | [Tock-v2.0.0.apk](https://github.com/Ankit-2563/tock/releases/download/v2.0.0/Tock-v2.0.0.apk) |
| **macOS** | [TockBridge.dmg](https://github.com/Ankit-2563/tock/releases/download/v2.0.0/TockBridge.dmg) |
| **Windows** | [TockBridge.exe](https://github.com/Ankit-2563/tock/releases/download/v2.0.0/TockBridge.exe) |
| **Linux (.deb)** | [tock-bridge_1.0.0_amd64.deb](https://github.com/Ankit-2563/tock/releases/download/v2.0.0/tock-bridge_1.0.0_amd64.deb) |
| **Linux (binary)** | [tock-bridge](https://github.com/Ankit-2563/tock/releases/download/v2.0.0/tock-bridge) |

> Browse all releases: [GitHub Releases](https://github.com/Ankit-2563/tock/releases)

---

## How it works

```
Android (Tock)              Same WiFi              Desktop (Tock Bridge)
     |                                                    |
     |──── UDP broadcast (discover) ──────────────────────▶|
     |◀─── UDP reply (IP + port + fingerprint) ────────────|
     |                                                    |
     |──── POST /pair  {pin}  (AES-GCM encrypted) ────────▶|
     |◀─── 200 OK  {sessionKey}  ──────────────────────────|
     |                                                    |
     |──── GET  /apps   (encrypted) ──────────────────────▶|
     |◀─── [{id, name, icon_b64, …}]  ────────────────────|
     |                                                    |
     |──── POST /launch {appId}  (encrypted) ─────────────▶|
     |◀─── 200 OK  ────────────────────────────────────────|
```

**Security**
- AES-256-GCM for every request/response body
- HMAC-SHA256 `X-Tock-Sig` header on every request
- 6-digit PIN pairing (phone generates code, enter it on desktop)
- Session key rotates every 24 h
- Auto-reconnect on same WiFi after first pair

**Port:** `7439`
**Discovery:** UDP broadcast on `255.255.255.255:7440`

---

## Desktop Setup

### Option 1 — Install from release (recommended)

Download the installer for your platform from the table above, then:

- **macOS**: Open the `.dmg`, drag `TockBridge` to `Applications`, launch it — it appears in your menu bar.
- **Windows**: Run `TockBridge.exe` — it appears in your system tray.
- **Linux**: Install the `.deb` with `sudo dpkg -i tock-bridge_1.0.0_amd64.deb`, or run the standalone `tock-bridge` binary directly.

### Option 2 — Run from source

```bash
cd bridge
pip install -r requirements.txt
python tock_bridge/main.py
```

### Option 3 — Build a standalone installer

```bash
pip install pyinstaller

# macOS
./build/build_mac.sh

# Windows
build\build_windows.bat

# Linux
./build/build_linux.sh
```

---

## Pairing

1. Install **Tock** on your Android phone.
2. Launch **Tock Bridge** on your computer (same WiFi network).
3. On the phone, swipe **up** on the clock face — a 6-digit pairing code appears.
4. Click **Enter Pairing Code…** in the Tock Bridge menu bar / system tray and type the code.
5. Done — your desktop apps appear in the Hot Apps grid. After the first pair, reconnection is automatic.
