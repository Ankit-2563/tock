# Tock Bridge

Companion desktop app for the **Tock** Android clock app.

Swipe **up** from the Tock clock face → a Hot Apps launcher grid appears showing apps from your Mac / Windows / Linux machine. Tap any icon → the app opens on your desktop instantly.

## Downloads

- **macOS (`.dmg`):** [TockBridge.dmg](https://github.com/Ankit-2563/tock/releases/download/v2.0.0/TockBridge.dmg)
- **Windows (`.exe`):** [TockBridge.exe](https://github.com/Ankit-2563/tock/releases/download/v2.0.0/TockBridge.exe)
- **Linux (`.deb`):** [tock-bridge_1.0.0_amd64.deb](https://github.com/Ankit-2563/tock/releases/download/v2.0.0/tock-bridge_1.0.0_amd64.deb)
- **Linux (binary):** [tock-bridge](https://github.com/Ankit-2563/tock/releases/download/v2.0.0/tock-bridge)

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
- 6-digit PIN pairing (shown in desktop menu bar)
- Session key rotates every 24 h

**Port:** `7439`  
**Discovery:** UDP broadcast on `255.255.255.255:7440`

---

## Desktop Setup

### macOS (menu bar app)
```bash
cd bridge
pip install -r requirements.txt
python tock_bridge/main.py
```
The 🕐 Tock icon appears in your menu bar. Click → **Show PIN** to pair.

### Windows / Linux (system tray)
```bash
pip install -r requirements.txt
python tock_bridge/main.py
```

### Build a standalone .app (macOS)
```bash
pip install pyinstaller
./build/build_mac.sh
```

---

## Android Setup

1. Install Tock on your phone.
2. Open Tock → swipe up on the clock face.
3. Tap **Connect** → enter the 6-digit PIN shown in the menu bar.
4. Done — your pinned apps appear instantly.
