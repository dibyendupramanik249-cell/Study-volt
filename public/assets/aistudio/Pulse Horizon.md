# Pulse Horizon — Features & How It Works

A lightweight, privacy-first Android WebView browser built for everyday speed, distraction-free reading, local media visualization, and built-in Weather Studio — with no third-party ad SDKs and an automatic 64 MB disk cache cap.

---

## Core Browsing & Home Experience

- **Immersive WebView Shell**
  Toolbars auto-hide as you scroll to maximize screen space. Supports pull-down hard reload, pinch-to-zoom, Desktop site toggle, and smooth gesture navigation.
- **Redesigned Home Screen & Unified Hub**
  Opens to a clean Bento-style dashboard featuring a search/address bar, pinned shortcuts, quick feature launch cards, and a **3-way segmented hub**:
  - **Tabs:** Switch between open tabs with captured visual thumbnails and undo accidental closes via an undo bar.
  - **Incognito:** Check private session status, open a new private tab, or wipe private data in one tap.
  - **Bookmarks:** Browse, open, and manage synced bookmarks directly from the Home Screen.
- **Split-Screen Compare & Link Preview**
  Run the same search query across two search engines side-by-side in one view, or peek at links in an overlay preview without losing your place on the current page.
- **Reading & Language Tools**
  - **Find in Page:** Search and jump through text matches on any webpage.
  - **Reader Mode & Read Aloud (TTS):** Strip clutter into a clean reading view and have articles read aloud.
  - **Article Translation:** Detects readable articles and offers inline translation into your preferred language.
- **Universal Download Engine & Page Saving**
  Downloads regular links and JavaScript `blob:` files with proper filenames and file classification, plus one-tap **Save as PDF / HTML** and **Share as QR Code**.
- **Voice Search & Home Screen Widget**
  Includes a built-in voice input button for hands-free searching and a native Android home screen widget for quick browser access.

---

## Privacy, Security & Performance

- **Privacy Shield**
  Blocks ads and known trackers at the network level, strips tracking parameters from URLs, applies document-start anti-fingerprinting scripts, blocks third-party cookies, and offers an optional **HTTPS-only** mode.
- **Incognito Mode**
  Disables form history, WebView databases, and persistent cache for the session. Injects session-isolation scripts at document start and wipes temporary data when you exit private browsing.
- **Bounded 64 MB Auto-Clear Cache**
  Periodically measures the app's cache footprint (internal cache, code cache, external cache, and WebView cache) and automatically runs deep Chromium cache cleanup whenever usage crosses 64 MB.
- **App Lock & Biometrics**
  Protects the browser behind Android biometric authentication (fingerprint/face) or a custom pattern lock.
- **Themes & Algorithmic Dark Mode**
  Ships with 5 visual themes (**Dark**, **Light**, **Frosted Glass**, **Super Glass**, and **Classic Cyan**) plus algorithmic darkening for bright websites.

---

## Built-In Signature Studios

- **Local Music Player & No-Mic MP4 Visualizer**
  Play local audio tracks in the background with playback notification controls. The **Disk Visualizer** decodes audio straight to PCM samples and analyzes beats offline — exporting **720×720 H.264/AAC MP4** music videos **without needing microphone permission**. (Microphone permission is only requested optionally if you use Voice Search or live system-wide Edge Glow.)
- **Weather Studio**
  Interactive weather overlay featuring animated Lottie scenes for 11 sky conditions (clear day/night, partly cloudy, cloudy, fog, drizzle, rain, heavy rain, thunderstorm, snow), custom canvas atmospheric effects, and scheduled background weather alerts.

---

## Device Connect Entry Point

The **Device Connect** hub brings together PC pairing and local transfer actions in one menu:
- **Start Hotspot (PulseBeam)** — Launches the built-in encrypted hotspot transfer & remote PC studio.
- **Scan to Connect** — Scan a PC's QR code or enter IP and PIN manually.
- **File Transfer / Received History** — View files exchanged with a paired PC.
- **Send File to PC** — Pick documents, photos, or media to share.
- **Remote PC** — Trackpad, clicks, keyboard, and media controls for a paired PC.
- **Disconnect Paired PC** — Appears whenever a PC is currently paired.
