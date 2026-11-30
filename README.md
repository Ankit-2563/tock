# Tock — Minimalist StandBy Clock & Hot Apps Bridge

A minimalist, distraction-free StandBy clock for Android built with Jetpack Compose, featuring smooth rolling odometer digits, Timer & Alarm controls, Time Saved tracking, and **Tock Bridge** for launching desktop apps on your Mac, Windows, or Linux computer over WiFi.

---

## Downloads

| Platform | Installer | Direct Download |
|---|---|---|
| **Android** | APK (`v2.0.0`) | [Download Tock-v2.0.0.apk](https://github.com/Ankit-2563/tock/releases/download/v2.0.0/Tock-v2.0.0.apk) |
| **macOS** | `.dmg` (Apple Silicon / Menu Bar app) | [Download TockBridge.dmg](https://github.com/Ankit-2563/tock/releases/download/v2.0.0/TockBridge.dmg) |
| **Windows** | `.exe` (System Tray app) | [Download TockBridge.exe](https://github.com/Ankit-2563/tock/releases/download/v2.0.0/TockBridge.exe) |
| **Linux (Debian/Ubuntu)** | `.deb` package | [Download tock-bridge_1.0.0_amd64.deb](https://github.com/Ankit-2563/tock/releases/download/v2.0.0/tock-bridge_1.0.0_amd64.deb) |
| **Linux (Standalone)** | Executable binary | [Download tock-bridge](https://github.com/Ankit-2563/tock/releases/download/v2.0.0/tock-bridge) |

> Browse all releases: [GitHub Releases](https://github.com/Ankit-2563/tock/releases)

---

## Features

- **No Drama Clock Face**: Clean `#FEFEFE` surface, SF Pro Display typography, vertical rolling odometer digit transitions, and subtle OLED burn-in orbital shifting.
- **Gestures on Clock Screen**:
  - **Double-tap**: Open Timer & Alarm settings (snapping per-digit scroll wheels with mechanical ratchet audio & haptics).
  - **Swipe down**: View **Time Saved** focus sessions chart (Today / Week / Month).
  - **Swipe up**: Open **Hot Apps** to launch apps on your paired Mac, Windows, or Linux computer over encrypted WiFi (AES-256-GCM + HMAC-SHA256).
  - **Triple-tap**: Return to Tock Home & Settings.
- **Default Clock App Sync**: Upcoming alarms set in your device's default Clock app are shown automatically alongside active timers and alarms.
- **Screen Saver (`DreamService`)**: Supports native Android StandBy/charging activation (`Settings → Display → Screen Saver`).

---

## Tock Bridge Setup (Mac / Windows / Linux)

1. Download and launch **Tock Bridge** on your computer from the links above (on macOS, drag `TockBridge.app` to `Applications` and open it; it lives in the top menu bar).
2. Open **Tock** on your phone on the **same WiFi** and swipe **up** from the clock face — a 6-digit pairing code appears.
3. Click **Enter Pairing Code…** in the Tock Bridge menu bar / tray on your computer and type the 6-digit code.
4. After the first pair, your phone and computer reconnect automatically whenever on the same WiFi.

See [bridge/README.md](bridge/README.md) for running from source or building desktop installers.

---

## Building Android from Source

```bash
cd android
./gradlew assembleDebug
```
