# Study-volt (Merged Pulse Horizon + PulseBeam) — Features & How It Works

**Study-volt** combines the **Pulse Horizon** privacy browser and the **PulseBeam** offline E2EE file transfer & remote PC studio into **one Android app**.

---

## How the Merged App Works

1. **Main Launcher (Pulse Horizon Browser)**
   Opening the app launches the Pulse Horizon browser directly — giving you fast WebView browsing, the Bento Home Screen, tabs/Incognito/bookmarks hub, split-engine search compare, Privacy Shield, 64 MB auto-clear cache, Weather Studio, and the no-mic MP4 Music Visualizer.
2. **One-Tap Jump to PulseBeam Studio**
   Open **Device Connect** inside the browser and tap **Start Hotspot (PulseBeam)** at the top of the menu. This launches the **full PulseBeam Studio** right inside the same app — no second APK to install.
3. **Full Background Reliability**
   While PulseBeam is active, a dedicated foreground service keeps the Local-Only Hotspot, encrypted web portal, and remote PC connection running even if you switch back to browsing in Pulse Horizon or lock your phone screen.
4. **Seamless Return to Browsing**
   PulseBeam runs as its own studio screen inside the same app, so you can browse normally in Pulse Horizon while keeping your Windows transfer portal or remote PC session alive.

---

## Feature Breakdown (What You Get in One APK)

| Area | What It Does |
|---|---|
| **Browsing & Productivity** | Immersive WebView, Bento Home Screen, Tabs / Incognito / Bookmarks hub, Split Compare search, Link Preview, Reader Mode, Read Aloud (TTS), Article Translation, Find in Page, Universal Downloads, Save as PDF/HTML, Share QR, Voice Search, Home Screen Widget |
| **Privacy & Security** | Privacy Shield (ad/tracker blocking, URL parameter stripping, anti-fingerprinting, optional HTTPS-only), isolated Incognito mode, 64 MB auto-clear cache, Biometric/Pattern App Lock, 5 themes + Algorithmic Dark Mode |
| **Media & Weather** | Local Music Player with background playback, no-mic PCM beat analysis & 720×720 MP4 Disk Visualizer export, Weather Studio with 11 animated sky scenes & weather alerts |
| **Direct Hotspot Transfer** | Isolated Local-Only Wi-Fi Hotspot (zero internet/router/cloud), encrypted browser portal (X25519 + ChaCha20-Poly1305), chunked Phone ↔ PC transfers, streaming SHA-256 verification, offline Wi-Fi QR & browser QR login, persistent session settings & idle auto-off |
| **Windows Remote PC** | Download `PulseBeam-Remote.cmd` directly from the browser portal (no Windows installer), precision velocity-accelerated touchpad, drag-lock text selection, live keyboard with auto-open on Windows input focus, dynamic two-way clipboard sync, live screen share & scroll sync, Lock PC, Start Menu, and 8 one-tap PC app launchers |
| **PC Pairing Hub** | Classic Device Connect options (Scan to Connect, Transfer History, Send File to PC, Remote PC, Disconnect) alongside the top **Start Hotspot (PulseBeam)** launcher |

---

## Real-World Workflow (Phone + Windows)

1. Open **Study-volt** → **Device Connect** → **Start Hotspot (PulseBeam)**.
2. Tap to start the hotspot, check **Device Readiness**, and note the Wi-Fi name/password (or scan the Wi-Fi QR).
3. Connect Windows to that hotspot and open the shown **Portal URL** in a browser.
4. Scan the browser's QR code with the phone (or enter the 6-digit PIN) to unlock encrypted two-way file transfers.
5. Click **Download PulseBeam-Remote.cmd** in the portal and double-click it on Windows to connect the **Remote** screen (touchpad, keyboard, clipboard sync, screen share, app launcher).

---

## Current Integration Notes to Watch

- **Active Badge Sync:** Right now the **Start Hotspot (PulseBeam)** row in Device Connect reads an older internal flag from the browser shell rather than the live PulseBeam Studio session state, so it may still display `"Start Hotspot (PulseBeam)"` instead of `"PulseBeam Hotspot (Active)"` while a session is running.
- **Portal Timeout Check:** On some Android devices, the Local-Only Hotspot finishes assigning its real IPv4 gateway address a moment after starting. If the Windows browser times out opening the portal URL, verify that the IP shown on the phone matches Windows' **Default Gateway** (`ipconfig` after joining the hotspot) and check that Windows Firewall allows local connections on the hotspot network.
- **Two Separate Remote Paths:** Device Connect still offers both **Start Hotspot (PulseBeam)** (direct offline hotspot + `PulseBeam-Remote.cmd`) and the original **Scan to Connect / Remote PC** pairing flow. Keeping both lets you choose direct offline mode or existing Wi-Fi pairing.
