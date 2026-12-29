# PulseBeam — Features & How It Works

An offline, end-to-end encrypted Android ↔ Windows file transfer and remote PC control studio inside **Study-volt**. It requires **no internet, no cloud account, no router Wi-Fi, no USB cable, and no Windows app installer**.

---

## How the Direct Link Works (Step by Step)

1. **Private Hotspot Starts:** The phone spins up an isolated Android **Local-Only Hotspot** (or reuses your active portable hotspot if one is already running) and keeps it alive with a background foreground service so transfers don't drop if you switch apps or lock the screen.
2. **Offline QR & Setup:** The **Connect** screen shows your temporary hotspot credentials, a configurable IPv4 portal port, device readiness diagnostics, and scannable offline QR codes to join the Wi-Fi and open the portal URL.
3. **Browser Portal Opens on Windows:** Once Windows joins the hotspot and opens the local portal URL in any browser, it automatically negotiates an encrypted session (**X25519 + HKDF-SHA256** key exchange with **ChaCha20-Poly1305 AEAD**) before exchanging file lists, uploads, or downloads.
4. **One-Tap Pairing:** Scan the browser's QR login code from the phone to approve the encrypted session in one tap, or fall back to the 6-digit emergency PIN.
5. **Windows Companion (Optional Remote Control):** Inside the web portal, click **Download PulseBeam-Remote.cmd** and double-click it on Windows. It authenticates back to the phone using a per-session 256-bit encrypted key to unlock remote mouse, keyboard, clipboard, screen sharing, and app launching.

---

## File Transfer Features

- **Two-Way Offline Transfer (Phone ↔ PC)**
  - **Phone → PC:** Pick multiple files from your phone. Each file is prepared and SHA-256 hashed in the background, then listed for instant encrypted download inside the Windows browser portal.
  - **PC → Phone:** Upload files from the Windows browser in encrypted 1 MB chunks. Every upload is decrypted and checked against its SHA-256 digest before being saved — preventing silent corruption.
- **Live Transfer Progress & History**
  Shows active transfer progress, speed, direction, and a received-files history list with one-tap clear.
- **Configurable Session Controls**
  Adjust **Auto-Off Idle Timer**, **Require PIN** toggle, **Verify SHA-256 Checksums** toggle, **Preferred Portal TCP Port**, and **Device Label** — saved persistently across launches.

---

## Remote PC Control Features

Once the Windows companion (`PulseBeam-Remote.cmd`) connects, the **Remote** screen unlocks:

- **Precision Touchpad**
  Velocity-accelerated, latency-adaptive cursor movement that stays accurate during slow drags and moves quickly across large monitors:
  - **1-finger drag:** Move cursor
  - **1-tap:** Left click
  - **2-tap:** Right click
  - **2-finger drag:** Smooth scroll
  - **Drag Lock:** Hold and drag to select text areas, then copy straight from the touchpad bar
- **Dynamic Cursor Sensitivity**
  Slider to tune pointer speed in real time.
- **Live Keyboard & Auto-Open Input**
  Type directly into Windows from your phone keyboard. When enabled, focusing a text input on Windows automatically signals the phone to open the Android keyboard.
- **Dynamic Two-Way Clipboard Sync**
  Copy on Windows and it syncs straight to your phone clipboard; copy on your phone and it pushes automatically to Windows (with echo protection to avoid loops).
- **Dynamic PC Live View & Scroll Sync**
  Stream your phone screen to Windows (via Android MediaProjection) or view live Windows screen updates with synchronized scrolling.
- **Touch App Launcher & Quick System Actions**
  One-tap buttons to lock the PC, open the Start Menu, or launch 8 built-in Windows tools (**Files**, **Browser**, **Notepad**, **Terminal**, **Calculator**, **Settings**, **Task Mgr**, **Snipping**).

---

## Security Design

- **100% Local Network:** Traffic stays exclusively on the phone's isolated Wi-Fi hotspot subnet — never routed through external servers.
- **Authenticated Encryption Everywhere:**
  - Portal metadata, file listings, 1 MB upload chunks, binary downloads, and `PulseBeam-Remote.cmd` delivery use **ChaCha20-Poly1305 AEAD**.
  - Remote PC TCP commands and low-latency UDP mouse/scroll packets use a per-session 256-bit **ChaCha20-Poly1305** key.
- **Zero Silent Corruption:** Streaming SHA-256 checksum verification catches corrupted transfers automatically.
- **Idle Auto-Off Watchdog:** Automatically shuts down the hotspot and servers after inactivity to save battery.
