package com.example

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock

/**
 * Pure decision policy for dynamic foreground (MainActivity) <-> background (PlaybackService)
 * notification handoff, kept independent of Android framework classes for unit testing.
 */
object PlaybackHandoffPolicy {
    enum class PlaybackTarget {
        FOREGROUND_ACTIVITY,
        BACKGROUND_SERVICE,
        NONE
    }

    fun resolveTarget(
        isFinishing: Boolean,
        isAppInForeground: Boolean,
        bgMusicEnabled: Boolean,
        hasActiveMedia: Boolean
    ): PlaybackTarget {
        if (isFinishing || !hasActiveMedia) return PlaybackTarget.NONE
        return if (isAppInForeground) {
            PlaybackTarget.FOREGROUND_ACTIVITY
        } else if (bgMusicEnabled) {
            PlaybackTarget.BACKGROUND_SERVICE
        } else {
            PlaybackTarget.NONE
        }
    }

    fun shouldSkipForegroundNotificationPost(
        force: Boolean,
        alreadyPosted: Boolean,
        lastPlaying: Boolean?,
        lastTitle: String,
        currentPlaying: Boolean,
        currentTitle: String
    ): Boolean {
        return !force && alreadyPosted && lastPlaying == currentPlaying && lastTitle == currentTitle
    }

    fun shouldDetachOnDestroy(
        isForegroundActive: Boolean,
        detachedForForeground: Boolean
    ): Boolean {
        return isForegroundActive && !detachedForForeground
    }

    fun shouldCancelNotificationOnDestroy(keepNotification: Boolean): Boolean {
        return !keepNotification
    }

    fun shouldRestartBackgroundServiceOnDestroy(
        isFinishing: Boolean,
        isAppInForeground: Boolean,
        bgMusicEnabled: Boolean,
        hasActiveMedia: Boolean,
        stopRequested: Boolean
    ): Boolean {
        return !isFinishing && !isAppInForeground && bgMusicEnabled && hasActiveMedia && !stopRequested
    }
}

/**
 * Background-music keep-alive and permanent MediaSession notification service.
 *
 * Implements:
 *  - Official MediaSession with transport controls (Play, Pause, Skip, Seek).
 *  - Standard Notification.MediaStyle with session token and live position scrubber bar.
 *  - Permanent, persistent notification that does not throttle or get suppressed by Android OS.
 *  - Stays active in low-power idle mode when paused in background so the user can resume anytime.
 */
class PlaybackService : Service() {

    companion object {
        const val CHANNEL_ID = "pulse_horizon_playback"
        const val NOTIFICATION_ID = 4711

        const val ACTION_PLAY_PAUSE = "com.pulsehorizon.browser.ACTION_PLAY_PAUSE"
        const val ACTION_PREV = "com.pulsehorizon.browser.ACTION_PREV"
        const val ACTION_NEXT = "com.pulsehorizon.browser.ACTION_NEXT"

        const val EXTRA_PLAYING = "extra_playing"
        const val EXTRA_POS_MS = "extra_pos_ms"
        const val EXTRA_DUR_MS = "extra_dur_ms"
        const val EXTRA_TITLE = "extra_title"

        @Volatile var instance: PlaybackService? = null
        @Volatile var stopRequested: Boolean = false

        // In-process callback to MainActivity for transport controls
        var mediaCallback: MediaControlCallback? = null

        @Volatile
        private var sharedSession: MediaSession? = null

        fun getOrCreateSharedSession(context: Context): MediaSession? {
            sharedSession?.let { return it }
            return try {
                val appCtx = context.applicationContext ?: context
                MediaSession(appCtx, "PulseHorizonSession").apply {
                    setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
                    setSessionActivity(buildOpenAppPendingIntent(appCtx, 21))
                    setCallback(object : MediaSession.Callback() {
                        override fun onPlay() {
                            instance?.let {
                                it.isPlaying = true
                                it.syncPlaybackState()
                                it.updateNotification()
                            }
                            mediaCallback?.onPlay()
                        }

                        override fun onPause() {
                            instance?.let {
                                it.isPlaying = false
                                it.syncPlaybackState()
                                it.updateNotification()
                            }
                            mediaCallback?.onPause()
                        }

                        override fun onSkipToNext() {
                            mediaCallback?.onSkipNext()
                        }

                        override fun onSkipToPrevious() {
                            mediaCallback?.onSkipPrev()
                        }

                        override fun onSeekTo(pos: Long) {
                            instance?.let {
                                it.currentPositionMs = pos
                                it.syncPlaybackState()
                            }
                            mediaCallback?.onSeekTo(pos)
                        }
                    })
                    isActive = true
                    sharedSession = this
                }
            } catch (_: Exception) {
                null
            }
        }

        fun releaseSharedSession() {
            try {
                sharedSession?.isActive = false
                sharedSession?.release()
            } catch (_: Exception) {}
            sharedSession = null
        }

        fun buildOpenAppPendingIntent(context: Context, requestCode: Int = 21): PendingIntent {
            val appCtx = context.applicationContext ?: context
            val open = Intent(appCtx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            return PendingIntent.getActivity(appCtx, requestCode, open, pFlags)
        }
    }

    interface MediaControlCallback {
        fun onPlay()
        fun onPause()
        fun onSkipNext()
        fun onSkipPrev()
        fun onSeekTo(posMs: Long)
    }

    private var mediaSession: MediaSession? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var isRunning = false
    @Volatile private var isDestroyed = false
    @Volatile private var isForegroundActive = false
    @Volatile private var detachedForForeground = false
    @Volatile private var lastStartId = 0
    @Volatile private var isPlaying = true
    @Volatile private var currentBeatLevel = 0f
    @Volatile private var currentPositionMs = 0L
    @Volatile private var currentDurationMs = 0L
    @Volatile private var mediaTitle = "Pulse Horizon"
    @Volatile private var mediaArtist = "Audio is playing"

    private val pendingForegroundStopRunnable = Runnable {
        val host = MainActivity.instance
        if (!isDestroyed && stopRequested && host != null && host.isAppInForeground && !host.isFinishing) {
            if (lastStartId > 0) stopSelf(lastStartId) else stopSelf()
        }
    }

    // Small art badge for media metadata
    private val artWidth = 64
    private val artHeight = 64
    private val artBitmap = Bitmap.createBitmap(artWidth, artHeight, Bitmap.Config.ARGB_8888)
    private val artCanvas = Canvas(artBitmap)
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val artRect = RectF()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        isRunning = true
        isDestroyed = false
        MainActivity.instance?.let { host ->
            isPlaying = host.isAnyMusicPlayingForService()
            val hostTitle = host.currentNotificationTitle()
            if (hostTitle.isNotBlank()) mediaTitle = hostTitle
        }
        createChannel()
        setupMediaSession()
        renderArt()
        showNotification()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        mainHandler.removeCallbacks(pendingForegroundStopRunnable)
        stopRequested = false
        detachedForForeground = false
        setupMediaSession()

        var stateChanged = false
        var titleChanged = false
        if (intent != null && intent.hasExtra(EXTRA_PLAYING)) {
            val newPlaying = intent.getBooleanExtra(EXTRA_PLAYING, isPlaying)
            stateChanged = (newPlaying != isPlaying)
            isPlaying = newPlaying
            currentPositionMs = intent.getLongExtra(EXTRA_POS_MS, currentPositionMs)
            currentDurationMs = intent.getLongExtra(EXTRA_DUR_MS, currentDurationMs)
            val title = intent.getStringExtra(EXTRA_TITLE)
            if (!title.isNullOrBlank()) {
                titleChanged = (title != mediaTitle)
                mediaTitle = title
            }
            syncPlaybackState()
            syncMetadata()
        }
        val action = intent?.action
        when (action) {
            ACTION_PLAY_PAUSE -> {
                if (isPlaying) {
                    mediaSession?.controller?.transportControls?.pause()
                } else {
                    mediaSession?.controller?.transportControls?.play()
                }
            }
            ACTION_PREV -> {
                mediaSession?.controller?.transportControls?.skipToPrevious()
            }
            ACTION_NEXT -> {
                mediaSession?.controller?.transportControls?.skipToNext()
            }
        }
        val startedFg = if (!isForegroundActive || stateChanged || titleChanged || action != null) {
            showNotification()
        } else {
            true
        }
        if (!startedFg) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val host = MainActivity.instance
        if (host != null && host.isAppInForeground && !host.isFinishing) {
            detachAndScheduleStopForForeground(delayMs = 0L)
            host.refreshForegroundNotificationAfterServiceStop()
        }
        return START_NOT_STICKY
    }

    fun isDetachedForForeground(): Boolean = detachedForForeground

    fun detachAndScheduleStopForForeground(delayMs: Long = 250L) {
        mainHandler.removeCallbacks(pendingForegroundStopRunnable)
        stopRequested = true
        detachedForForeground = true
        if (isForegroundActive) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    stopForeground(STOP_FOREGROUND_DETACH)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(false)
                }
            } catch (_: Exception) {}
            isForegroundActive = false
        }
        if (delayMs <= 0L) {
            val host = MainActivity.instance
            if (!isDestroyed && stopRequested && host != null && host.isAppInForeground && !host.isFinishing) {
                if (lastStartId > 0) stopSelf(lastStartId) else stopSelf()
            }
        } else {
            mainHandler.postDelayed(pendingForegroundStopRunnable, delayMs)
        }
    }

    fun reattachForBackground(playing: Boolean, posMs: Long, durMs: Long, title: String): Boolean {
        if (isDestroyed) return false
        mainHandler.removeCallbacks(pendingForegroundStopRunnable)
        val stateChanged = (isPlaying != playing)
        val titleChanged = (title.isNotBlank() && title != mediaTitle)
        val needsForegroundReattach = !isForegroundActive || detachedForForeground || stopRequested
        stopRequested = false
        detachedForForeground = false
        setupMediaSession()
        isPlaying = playing
        currentPositionMs = posMs
        currentDurationMs = durMs
        if (title.isNotBlank()) mediaTitle = title
        syncPlaybackState()
        syncMetadata()
        return if (needsForegroundReattach || stateChanged || titleChanged) {
            showNotification()
        } else {
            true
        }
    }

    fun showNotification(): Boolean {
        val notification = buildNotification()
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isForegroundActive = true
            detachedForForeground = false
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun setupMediaSession() {
        try {
            val session = getOrCreateSharedSession(applicationContext)
            session?.isActive = true
            mediaSession = session
            syncPlaybackState()
            syncMetadata()
        } catch (_: Exception) {}
    }

    private fun syncPlaybackState() {
        val session = mediaSession ?: return
        try {
            val state = if (isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
            val speed = if (isPlaying) 1.0f else 0.0f
            val actions = PlaybackState.ACTION_PLAY or
                    PlaybackState.ACTION_PAUSE or
                    PlaybackState.ACTION_PLAY_PAUSE or
                    PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                    PlaybackState.ACTION_SKIP_TO_NEXT or
                    PlaybackState.ACTION_SEEK_TO

            val pbState = PlaybackState.Builder()
                .setActions(actions)
                .setState(state, currentPositionMs, speed, SystemClock.elapsedRealtime())
                .build()

            session.setPlaybackState(pbState)
        } catch (_: Exception) {}
    }

    private fun syncMetadata() {
        val session = mediaSession ?: return
        try {
            val meta = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, mediaTitle)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, mediaArtist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, currentDurationMs)
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, artBitmap)
                .build()
            session.setMetadata(meta)
        } catch (_: Exception) {}
    }

    fun updateBeatLevel(beat: Float) {
        currentBeatLevel = beat.coerceIn(0f, 1f)
    }

    fun updatePlaybackState(playing: Boolean, posMs: Long, durMs: Long, title: String) {
        val stateChanged = (isPlaying != playing)
        val titleChanged = (title.isNotBlank() && title != mediaTitle)
        isPlaying = playing
        currentPositionMs = posMs
        currentDurationMs = durMs
        if (title.isNotBlank()) mediaTitle = title

        syncPlaybackState()
        syncMetadata()

        if ((stateChanged || titleChanged) && !detachedForForeground && !stopRequested) {
            updateNotification()
        }
    }

    private fun renderArt() {
        artCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        artPaint.color = Color.parseColor("#7000FF") // Neon Purple
        artRect.set(0f, 0f, artWidth.toFloat(), artHeight.toFloat())
        artCanvas.drawRoundRect(artRect, 16f, 16f, artPaint)
        artPaint.color = Color.parseColor("#00F0FF") // Cyan accent
        artRect.set(12f, 12f, (artWidth - 12).toFloat(), (artHeight - 12).toFloat())
        artCanvas.drawRoundRect(artRect, 10f, 10f, artPaint)
    }

    private fun updateNotification() {
        if (!isRunning || isDestroyed || detachedForForeground || stopRequested) return
        try {
            val mgr = getSystemService(NotificationManager::class.java)
            mgr?.notify(NOTIFICATION_ID, buildNotification())
        } catch (_: Exception) {}
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            val mgr = getSystemService(NotificationManager::class.java)
            if (mgr?.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "Playback",
                    NotificationManager.IMPORTANCE_LOW
                )
                ch.description = "Audio playback controls"
                ch.setShowBadge(false)
                mgr?.createNotificationChannel(ch)
            }
        } catch (_: Exception) {}
    }

    private fun buildNotification(): Notification {
        val pi = try { buildOpenAppPendingIntent(this, 21) } catch (_: Exception) { null }
        if (pi != null) {
            try { mediaSession?.setSessionActivity(pi) } catch (_: Exception) {}
        }

        val prevPi = getServicePendingIntent(ACTION_PREV, 101)
        val playPausePi = getServicePendingIntent(ACTION_PLAY_PAUSE, 102)
        val nextPi = getServicePendingIntent(ACTION_NEXT, 103)

        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, CHANNEL_ID)
        else
            @Suppress("DEPRECATION") Notification.Builder(this)

        b.setContentTitle(mediaTitle)
            .setContentText(if (isPlaying) mediaArtist else "Paused")
            .setSmallIcon(R.drawable.ic_media_play)
            .setLargeIcon(artBitmap)
            .apply { if (pi != null) setContentIntent(pi) }
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .setOngoing(isPlaying)

        val session = mediaSession
        if (session != null) {
            val mediaStyle = Notification.MediaStyle()
                .setMediaSession(session.sessionToken)
                .setShowActionsInCompactView(0, 1, 2)
            b.setStyle(mediaStyle)
        }

        b.addAction(
            Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_media_prev),
                "Previous",
                prevPi
            ).build()
        )
        b.addAction(
            Notification.Action.Builder(
                Icon.createWithResource(
                    this,
                    if (isPlaying) R.drawable.ic_media_pause else R.drawable.ic_media_play
                ),
                if (isPlaying) "Pause" else "Play",
                playPausePi
            ).build()
        )
        b.addAction(
            Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_media_next),
                "Next",
                nextPi
            ).build()
        )

        return b.build()
    }

    private fun getServicePendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, PlaybackService::class.java).apply {
            this.action = action
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        else PendingIntent.FLAG_UPDATE_CURRENT
        return PendingIntent.getService(this, requestCode, intent, flags)
    }

    override fun onDestroy() {
        isRunning = false
        isDestroyed = true
        mainHandler.removeCallbacksAndMessages(null)
        val wasFgStop = detachedForForeground
        val host = MainActivity.instance
        val keepNotification = host != null && !host.isFinishing && (host.isAppInForeground || host.hasActiveMedia())
        try {
            if (PlaybackHandoffPolicy.shouldDetachOnDestroy(isForegroundActive, wasFgStop)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    stopForeground(if (keepNotification) STOP_FOREGROUND_DETACH else STOP_FOREGROUND_REMOVE)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(!keepNotification)
                }
                isForegroundActive = false
            }
            if (PlaybackHandoffPolicy.shouldCancelNotificationOnDestroy(keepNotification)) {
                val mgr = getSystemService(NotificationManager::class.java)
                mgr?.cancel(NOTIFICATION_ID)
            }
        } catch (_: Exception) {}
        val keepSessionAlive = host != null && !host.isFinishing && (host.isAppInForeground || host.hasActiveMedia())
        if (!keepSessionAlive) {
            releaseSharedSession()
        }
        mediaSession = null
        if (instance === this) {
            instance = null
        }
        if (host != null && !host.isFinishing) {
            if (wasFgStop && host.isAppInForeground) {
                host.markPlaybackServiceStopped()
            } else {
                mainHandler.post {
                    host.onPlaybackServiceDestroyed(wasForegroundStop = wasFgStop)
                }
            }
        }
        super.onDestroy()
    }
}
