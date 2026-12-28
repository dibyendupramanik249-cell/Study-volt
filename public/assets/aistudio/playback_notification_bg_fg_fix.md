# Why the Playback Notification Fix Was Applied (FG <-> BG Dynamic Switching)

## Symptom
When repeatedly switching Pulse Horizon between the foreground (`fg`) and background (`bg`) while music is playing, the media playback notification (`NOTIFICATION_ID = 4711`) disappeared even though audio continued playing.

The dynamic architecture is intentionally preserved:
- **Foreground (`isAppInForeground == true`)**: `PlaybackService` does not stay running; `MainActivity` owns notification `4711` directly via `NotificationManager.notify`.
- **Background (`isAppInForeground == false`)**: `PlaybackService` runs as a `FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK` foreground service and owns notification `4711` via `startForeground`.

---

## Root Causes Found & Why Each Edit Was Applied

### 1. Asynchronous `stopService()` / `stopForeground(STOP_FOREGROUND_DETACH)` / `startForegroundService()` Race (`Playbackservice.kt`, `Mainactivity.kt`)
- **What went wrong**:
  - On `bg -> fg`, `MainActivity.syncPlaybackService()` called `stopService(...)` (asynchronous IPC) and *immediately* called `NotificationManager.notify(4711, ...)` **before** `PlaybackService.onDestroy()` ran `stopForeground(STOP_FOREGROUND_DETACH)`. `PlaybackService.onDestroy()` then detached notification `4711` *after* the activity posted it, and scheduled another duplicate `refreshForegroundNotificationAfterServiceStop()`.
  - On rapid `bg -> fg -> bg` switches, `PlaybackService.onStartCommand()`'s delayed `stopSelf()` did not set `stopRequested = true`, and an earlier `stopService()` could complete `onDestroy()` *after* `MainActivity.onPause()` had already set `isAppInForeground = false`, leaving `PlaybackService` dead in the background with no active foreground service.
- **Why this edit fixes it**:
  - Added `PlaybackService.detachAndScheduleStopForForeground(delayMs)` so `stopForeground(STOP_FOREGROUND_DETACH)` runs **synchronously first** before `MainActivity` posts notification `4711`, and schedules a guarded `stopSelf(lastStartId)` after 250ms only if the app is still in the foreground.
  - Added `PlaybackService.reattachForBackground(...)` so switching back `fg -> bg` cancels the pending stop and re-promotes the existing `PlaybackService` cleanly (and refreshes `startId` via `startForegroundService` if it had been stopping/detached).
  - Updated `PlaybackService.onDestroy()` to avoid double-detaching when `detachedForForeground` already detached, and to notify `MainActivity.onPlaybackServiceDestroyed(...)` so if the app switched back to background during teardown, `PlaybackService` is restarted cleanly.

### 2. Android Notification Enqueue Rate-Limiting From 1-Second Foreground Polling (`Mainactivity.kt`, `Playbackservice.kt`)
- **What went wrong**:
  - `mediaPoll` ran every 1000ms in the foreground and called `syncPlaybackService()` -> `postForegroundNotification()` -> `NotificationManager.notify(4711, ...)` unconditionally every second, plus 2-3 extra `notify(4711)` calls per `bg -> fg` switch. Repeated `bg <-> fg` switching hit Android's per-package notification enqueue rate limiter, causing Android's `NotificationManagerService` to silently drop `notify(4711)` updates.
- **Why this edit fixes it**:
  - Added `PlaybackHandoffPolicy.shouldSkipForegroundNotificationPost(...)` in `MainActivity.postForegroundNotification(force)` so `MediaSession` position/state still updates live every second, while `NotificationManager.notify(4711, ...)` is only called when taking over from `PlaybackService` (`force = true`) or when `isPlaying` or the track title actually changes.
  - Added `.setOnlyAlertOnce(true)` to both `MainActivity.postForegroundNotification()` and `PlaybackService.buildNotification()`, and unified channel metadata (`"Playback"` / `"Audio playback controls"`).
  - Seeded `PlaybackService.onCreate()` from `MainActivity.instance` so `onCreate()` and `onStartCommand()` don't emit duplicate notifications on startup.

### 3. Stale `fgMediaSession` Reference After `releaseSharedSession()` (`Mainactivity.kt`)
- **What went wrong**:
  - `MainActivity.setupForegroundMediaSession()` returned early whenever `fgMediaSession != null`. If `PlaybackService.releaseSharedSession()` ran during an earlier stop, `fgMediaSession` still held the released `MediaSession`, producing a broken `MediaStyle` notification on subsequent playback.
- **Why this edit fixes it**:
  - `setupForegroundMediaSession()` now always reconciles `fgMediaSession` against `PlaybackService.getOrCreateSharedSession(applicationContext)`.

### 4. False-Negative Media Resets During Transitions (`Mainactivity.kt`)
- **What went wrong**:
  - `mediaWatchdog` remained scheduled across `onPause()`, so if `mediaPoll` was throttled in background (>4s), the watchdog could fire right after `onResume()` before `probeMediaPlaying` returned, resetting `musicPlaying`, `mediaPlaying`, and `hasPageMedia` to `false` and cancelling the notification.
  - `probeMediaPlaying` treated WebView `evaluateJavascript` failures (`"null"` / empty / missing `";"`) as `kind = 0` (`hasPageMedia = false`), cancelling the notification during page/lifecycle transitions.
  - `onResume()` with AppLock `relockNow == true` returned early before `syncPlaybackService()`, and `startMusicPositionReporter()` passed `musicNotifTitle` instead of `currentNotificationTitle()`.
- **Why this edit fixes it**:
  - Removed `mediaWatchdog` callbacks in `onPause()` and refreshed `lastMediaReportAt` on `onResume()` / `dismissAppLockOverlay()` when `hasActiveMedia()` is true.
  - Added `evalFailed` handling to `MediaProbeResult` and required 2 consecutive valid empty probes in background before clearing `hasPageMedia`.
  - Ensured `syncPlaybackService()` also runs on AppLock `relockNow` and `pickerOpen` / `internalBiometric` pauses, and aligned `startMusicPositionReporter()` with `currentNotificationTitle()`.
