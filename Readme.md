# Pulse Horizon (Android)

**A lightweight, privacy-first Android WebView browser packing split-engine search, live Weather Studio, QR Connect, and a no-mic MP4 music visualizer into a single compact APK.**

![Version](https://img.shields.io/badge/version-7.1-0A84FF)
![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-34D399)
![License](https://img.shields.io/badge/license-GPL%20v3-blue)

Built with Kotlin, a programmatic Android View hierarchy, and the system WebView — no Jetpack Compose runtime bloat, no third-party ad SDKs, and R8 + resource shrinking enabled on both debug and release builds.

## Demo & Screenshots

> **Hackathon Judges — Drop your media links here before submitting:**
- **60-Second Demo Video:** `https://your-demo-video-link`
- **Screenshots:**
  | Home Screen (Bento Grid) | Split Compare Search | Weather Studio | Music & Disk Visualizer |
  | :---: | :---: | :---: | :---: |
  | `![Home](docs/screenshots/home.png)` | `![Split](docs/screenshots/split.png)` | `![Weather](docs/screenshots/weather.png)` | `![Visualizer](docs/screenshots/visualizer.png)` |

## Verified Features (In This Repository)

### Core Browsing
- **Programmatic WebView shell** (`Mainactivity.kt`) with immersive auto-hiding chrome, pull-down hard reload, pinch-to-zoom, and Desktop mode toggle.
- **Multi-tab switcher & Undo** with captured tab thumbnails (no external screenshot APIs), close-all undo bar, and unified native + Home Screen bookmark sync.
- **Split-screen Compare & Link Preview** (`SplitLinkPreviewController.kt`, `SearchCompareHelper.kt`) — run one search across two search engines side-by-side or preview links without leaving the page.
- **Find in page, Reader Mode & Read Aloud (TTS)** (`BrowserPageTools.kt`) plus **Article Translation** (`ArticleTranslateController.kt`).
- **Universal Download Engine** (`UniversalDownloadService.kt`, `DownloadFileClassifier.kt`) — proper filenames and MIME types, including blob downloads via `AndroidBlobBridge`.
- **Save page as PDF / HTML** and **Share QR code** (`SmartQrScannerDialog.kt` using ZXing Embedded ~149 KB camera wrapper + `zxing:core`).

### Privacy, Security & Performance
- **Privacy Shield** (`PrivacyShieldModule.kt`, `BrowserPrivacyExtras.kt`) — network-level ad/tracker blocking, document-start fingerprinting protection, third-party cookie blocking, tracking-parameter stripping, and optional HTTPS-only mode.
- **Incognito Mode** — disables form/DB/cache persistence and isolates session storage with document-start scripts and disk cleanup on exit.
- **Bounded 64 MB auto-clear cache** (`cacheBudgetBytes` in `Mainactivity.kt`) — measures `cacheDir`, `codeCacheDir`, `externalCacheDir`, and `app_webview` periodically and performs deep Chromium cache cleanup when over budget.
- **App Lock & Biometrics** (`AppLockManager.kt`, `AppLockUi.kt`, `PatternLockView.kt`) with AndroidX Biometric + pattern lock support.
- **Algorithmic Web Dark Mode** and **5 built-in themes** — Dark, Light, Frosted Glass, Super Glass, and Classic Cyan.

### Signature Features
- **Local Music Player & Disk Visualizer + MP4 Export** (`LocalMusicPlayerHelper.kt`, `DiskVisualizerView.kt`, `DiskVisualizerOverlay.kt`, `DiskVisualizerExporter.kt`, `BeatTimeline.kt`, `VisualizerTemplateRenderer.kt`) — decodes local audio directly to PCM and exports 720×720 H.264/AAC MP4 animations **with zero microphone permission required**.
  - *Note on permissions:* `RECORD_AUDIO` in `AndroidManifest.xml` is only used optionally for the **Voice Search** button (`ParthaVoiceInputManager.kt`) and the live global **Edge Glow** audio visualizer (`AudioVisualizationService.kt` via Android's `Visualizer` API).
- **Weather Experience Studio** (`WeatherExperienceOverlay.kt`, `WeatherSceneCanvasView.kt`, `WeatherRepository.kt`, `WeatherAlertManager.kt`, `WeatherAlertJobService.kt`) with bundled Lottie weather animations in `app/src/main/assets/lottie_weather/`.
- **Unified Tabs, Incognito & Bookmarks Hub** inside `home.html` — segmented switcher for **Tabs**, **Incognito** (with live status & one-tap wipe/new private tab), and **Bookmarks**.
- **Local Device Transfer (PulseBeam E2EE)** (`crypto/E2eeCipher.kt`, `network/LocalHotspotController.kt`, `network/LocalTransferServer.kt`, `network/PortalHtml.kt`, `qr/QrPayloadHelper.kt`, `data/FileStorageHelper.kt`, `data/IntegrityUtils.kt`, `model/TransferModels.kt`) — direct phone ↔ PC Local-Only Hotspot file transfer with X25519 + ChaCha20-Poly1305 encryption and offline Wi-Fi QR pairing (no internet or cloud).
- **Device Connect & QR Pairing** (`DeviceConnectController.kt`) and a native **Home Screen Widget** (`PulseHorizonWidgetProvider.kt`).

### Not Included in This Repo (Separate / Planned)
To keep this README strictly grounded in what is actually checked in:
- The **Electron Windows desktop build** (`PULSE-HORIZON-FOR-WINDOWS`) lives in a separate repository.
- **Git Manager / GitHub Copilot vibe-coding workflow** and the custom **Meridian search engine** are planned/external and are **not** present in this Android repo yet.

## Tech Stack
- **Language:** Kotlin 2.2.10 (JVM 17), HTML/CSS/JS (bundled WebView assets)
- **Build:** Android Gradle Plugin `9.1.1`, `compileSdk = 37`, `targetSdk = 37`, `minSdk = 26`, R8 + resource shrinking enabled
- **UI & Media:** Programmatic Android Views, `androidx.appcompat:1.7.0`, `androidx.webkit:1.11.0`, `androidx.biometric:1.1.0`, Lottie `6.6.2`, ZXing Android Embedded `4.3.0`, custom fonts (`Inter`, `Plus Jakarta Sans`, `JetBrains Mono`)
- **AI & Cloud (Optional):** Firebase BOM `34.17.0` (`firebase-ai`, `firebase-config`, `firebase-auth`, `firebase-firestore`, App Check), AndroidX Credentials / Google ID, Kotlin Coroutines `1.10.2`
- **Testing:** JUnit `4.13.2` (10 unit test files in `app/src/test/java/com/example/`)

## Project Structure

```text
.
├── .github/workflows/
│   ├── Build.yml                    # GitHub Actions APK build & optional release publishing
│   └── build-signing-key.yml
├── app/
│   ├── build.gradle.kts             # App config (versionName 7.1, versionCode 8, R8 shrinking)
│   ├── proguard-rules.pro
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml  # Permissions, services, widget receiver, FileProvider
│       │   ├── assets/
│       │   │   ├── home.html        # Redesigned New Tab / Home Screen (5 themes + Bento grid)
│       │   │   ├── terms.html       # Terms & onboarding screen
│       │   │   └── lottie_weather/  # 11 bundled weather condition JSON animations
│       │   ├── java/com/example/
│       │   │   ├── Mainactivity.kt              # Core browser shell, tabs, menus, JS bridges
│       │   │   ├── AudioVisualizationService.kt # Live global Visualizer API service (optional mic)
│       │   │   ├── DiskVisualizerExporter.kt    # No-mic 720×720 MP4 visualizer exporter
│       │   │   ├── DiskVisualizerOverlay.kt     # Visualizer overlay & controls
│       │   │   ├── WeatherExperienceOverlay.kt  # Weather Studio UI & canvas scenes
│       │   │   ├── PrivacyShieldModule.kt       # Tracker/ad & fingerprint blocking
│       │   │   ├── BrowserPrivacyExtras.kt      # Incognito isolation & web darkening
│       │   │   ├── BrowserPageTools.kt          # Find-in-page, Reader mode, TTS
│       │   │   ├── ArticleTranslateController.kt
│       │   │   ├── SplitLinkPreviewController.kt
│       │   │   ├── UniversalDownloadService.kt
│       │   │   ├── DeviceConnectController.kt
│       │   │   ├── SmartQrScannerDialog.kt
│       │   │   ├── AppLockManager.kt / AppLockUi.kt
│       │   │   └── engine/                      # BrowserLifecycleObserver, CustomChromeClient
│       │   └── res/                             # Fonts, drawables, widget layout, icons
│       └── test/java/com/example/               # JUnit unit tests
├── gradle/libs.versions.toml
└── Readme.md
```

## Setup & Build Instructions

> **Requirements:** Android 8.0 (API 26) or newer, **JDK 17**, **AGP 9.1.1**.

### Option 1: GitHub Actions (No Local SDK Required)
1. Fork or clone this repository.
2. Open **Actions** → **Build Android APK** → **Run workflow**.
3. Choose `debug`, `release`, or `both`.
4. Download the generated artifact: **`pulse-horizon-debug`** or **`pulse-horizon-release`**.

*(Optional CI secrets: `GOOGLE_SERVICES_JSON` / `GOOGLE_SERVICES_JSON_BASE64`, `APPCHECK_DEBUG_TOKEN`, `DEBUG_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`. Without `google-services.json`, Gradle skips the `com.google.gms.google-services` plugin automatically.)*

### Option 2: Local Build & Unit Tests
```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

The debug APK is written to `app/build/outputs/apk/debug/`.

## Known Maintenance Notes
- `public/assets/aistudio/` contains design reference documents used during AI-assisted development — remove or move it out before shipping production store bundles.
- `app/src/main/java/com/example/engine/BrowserLifecycleObserver.kt` and `CustomChromeClient.kt` are currently uninstantiated legacy helpers retained for reference.

## License & Third-Party Notices

Licensed under the **GNU General Public License v3.0** — see [`LICENSE`](LICENSE).

Design reference skills in `public/assets/aistudio/` originate from:
- `emilkowalski/skills` (MIT License)
- `dickwu/apple-design-skill` (MIT License)

## Contact

**Dibyendu Pramanik** — [dibyendupramanik249@gmail.com](mailto:dibyendupramanik249@gmail.com)
