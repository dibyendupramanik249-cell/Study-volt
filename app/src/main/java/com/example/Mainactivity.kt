package com.example

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.ClipData
import android.content.ComponentCallbacks2
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.util.Rational
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Path
import android.graphics.SweepGradient
import android.media.MediaScannerConnection
import android.media.MediaPlayer
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadata
import android.media.audiofx.Visualizer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.SystemClock
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.MediaStore
import android.util.Base64
import android.util.Patterns
import android.view.ActionMode
import android.view.Gravity
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.inputmethod.InputMethodManager
import android.webkit.*
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.FrameLayout
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.widget.ScrollView
import android.widget.TextView
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.graphics.Insets
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.ScriptHandler
import android.widget.ArrayAdapter
import android.widget.ListView
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.Charset
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import android.annotation.TargetApi
import android.content.ClipboardManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity(), ComponentCallbacks2 {

    private lateinit var rootLayout: FrameLayout
    private lateinit var topChromeWrapper: LinearLayout
    private lateinit var topBarHost: FrameLayout
    private var topBarBlurView: GlassUiHelper.LiveGlassBlurView? = null
    private lateinit var topBar: LinearLayout
    // v52: Help & Feedback page — a Google Apps Script web app (see
    // Feedback-Backend.gs). After deploying it, replace the placeholder
    // with your /exec URL and rebuild. Zero RAM cost: the button just
    // opens a webpage in the browser itself, user-initiated only.
    private val feedbackUrl = "https://script.google.com/macros/s/AKfycbyB3RHMnSI0bV9w2vSN6acr80GfBNRfy1gl6LpbG7_PQBIJI8eWaJD7lrF8VfYiUVYm/exec"

    private var chromeHidden = false
    private var chromeToggleGen = 0
    private var lastManualShowAt = 0L
    // v71: is the soft keyboard up right now?
    private var imeVisible = false
    private var lastStripTap = 0L
    private var lastStripTapX = 0f
    private var lastStripTapY = 0f
    private var swallowDoubleTapGesture = false
    private var imeWasVisible = false
    private var tabAnimGen = 0
    private var lastRenderedTabCount = -1
    private lateinit var webView: WebView
    private lateinit var urlBar: EditText
    private lateinit var progressBar: ProgressBar
    // v135: the Home button in the toolbar
    private lateinit var homeBtn: Button

    // --- v66: TABS -------------------------------------------------------
    // One live WebView, exactly as before. Every OTHER tab is a record
    // (url + title) held in memory only, so it costs no RAM and dies with
    // the process on exit - the wipe-everything promise is untouched.
    // Switching tabs saves the current page's url/title, then reloads the
    // target's url in the same WebView. That is Chrome's discard model.
    private data class TabRecord(
        var url: String,
        var title: String,
        var isDesktop: Boolean = false,
        var autoHide: Boolean = true,
        // v84: a few bytes each. Scroll position and the text typed into the
        // page's own fields, captured before the tab is discarded so it can
        // be put back when you return.
        var scrollY: Int = 0,
        var formJson: String = ""
    ) {
        // v172: the tab's own preview picture (small JPEG), taken when you leave it.
        var thumb: ByteArray? = null
    }
    private val tabs = mutableListOf<TabRecord>()
    private var activeTab = 0
    // v84: set when a tab switch is under way, so the page can be restored
    private var pendingRestore = false
    private lateinit var tabStrip: HorizontalScrollView
    // v130: the Chrome-style tab button in the toolbar
    private lateinit var tabCountBtn: Button
    private lateinit var tabRow: LinearLayout
    private val homeUrl = "file:///android_asset/home.html"
    // v122: the terms page is bundled in the app. No Google page, no
    // "Report abuse", no internet needed, and Get Started lands on home.html.
    private val termsUrl = "file:///android_asset/terms.html"
    private var homeVoiceManager: ParthaVoiceInputManager? = null
    private var homeVoiceScope: CoroutineScope? = null
    private var pendingVoiceAudioCallback: ((Boolean) -> Unit)? = null
    private val reqVoiceAudioPermission = 4712

    // --- v67: three-dot menu + settings ---
    private lateinit var menuBtn: Button
    private var threeDotMenuOverlay: FrameLayout? = null
    private var threeDotMenuCard: FrameLayout? = null
    private var threeDotMenuBlur: GlassUiHelper.LiveGlassBlurView? = null
    private var threeDotMenuOpen = false
    private var threeDotMenuPanelWidth = 0
    private var themeDocScriptHandler: ScriptHandler? = null
    private var privacyShieldScriptHandler: ScriptHandler? = null
    private var incognitoScriptHandler: ScriptHandler? = null
    private var incognitoBadge: TextView? = null
    private var searchContainer: LinearLayout? = null
    private var searchLeadingBtn: ImageView? = null
    private var clearSearchBtn: ImageView? = null
    private var goSearchBtn: ImageView? = null
    private var autoHideBar = false

    // --- v85: ad/tracker blocking is now switchable, and counted ---
    private var adBlockEnabled = true
    private var fingerprintBlockEnabled = true
    private var thirdPartyCookiesBlocked = false
    private var stripTrackingParamsEnabled = true
    private var httpsOnlyEnabled = false
    private var forceWebDarkEnabled = false
    private var incognitoMode = false
    private val httpExceptionHosts = HashSet<String>()
    private val httpsUpgradedHosts = HashSet<String>()
    private val sitePermissionsStore by lazy { BrowserPrivacyExtras.SitePermissionsStore(prefs) }
    private val findInPageController by lazy { BrowserPageTools.FindInPageController(this) { webView } }
    private val readerTtsController by lazy { BrowserPageTools.ReaderAndTtsController(this, prefs) }
    @Volatile private var lastWebTouchNormX = 0.5f
    @Volatile private var lastWebTouchNormY = 0.5f
    private val splitPreviewController by lazy {
        SplitLinkPreviewController(
            activity = this,
            rootLayoutProvider = { rootLayout },
            mainWebViewProvider = { webView },
            topMarginProvider = {
                val superGlass = GlassUiHelper.isSuperGlass(themeMode)
                if (!::topChromeWrapper.isInitialized || chromeHidden || superGlass || topBar.visibility != View.VISIBLE) {
                    0
                } else {
                    topChromeWrapper.height.coerceAtLeast(0)
                }
            },
            isDarkProvider = { isDarkNow() },
            isIncognitoProvider = { incognitoMode },
            themeModeProvider = { themeMode },
            colorsProvider = { currentPreviewColors() },
            dialogThemeProvider = { dialogTheme() },
            showStyledDialog = { b -> showStyledDialog(b) },
            onOpenInNewTab = { url -> newTabWithUrl(url) },
            onStateChanged = { isOpen ->
                if (!isOpen) updateWebViewTopMargin()
            }
        )
    }
    private val articleTranslateController by lazy {
        ArticleTranslateController(
            activity = this,
            rootLayoutProvider = { rootLayout },
            webViewProvider = { webView },
            themeModeProvider = { themeMode },
            colorsProvider = { currentPreviewColors() },
            dialogThemeProvider = { dialogTheme() },
            showStyledDialog = { b -> showStyledDialog(b) },
            onLoadUrl = { url -> loadInput(url) }
        )
    }
    private val deviceConnectController: DeviceConnectController by lazy {
        DeviceConnectController(
            activity = this,
            prefs = prefs,
            themeModeProvider = { themeMode },
            isDarkProvider = { isDarkNow() },
            dialogThemeProvider = { dialogTheme() },
            showStyledDialog = { b -> showStyledDialog(b) },
            onLaunchQrScanner = { onScanned -> startQrScan(onScanned, pcOnly = true) },
            onPickFilesForPc = { deviceSendFilesLauncher.launch(arrayOf("*/*")) },
            onReturnToMenu = { showMenu() },
            onOpenUrlFromPc = { url, _ -> loadInput(url) },
            onOpenPulseBeamHotspot = {
                startActivity(android.content.Intent(this, PulseBeamActivity::class.java))
            },
            isPulseBeamActive = {
                com.example.service.TransferSessionManager.getInstance(this).hotspotStatus.value is com.example.model.HotspotStatus.Active
            }
        )
    }
    private var musicPlaybackSpeed = 1.0f
    private val musicSleepTimer by lazy {
        MusicExtrasHelper.SleepTimer {
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                try {
                    if (musicDecoding) musicStop()
                    pausePageMedia()
                    Toast.makeText(applicationContext, "Music sleep timer stopped playback", Toast.LENGTH_SHORT).show()
                } catch (_: Exception) {}
            }
        }
    }
    private var pullToRefreshEnabled = false
    private var safeBrowsingEnabled = true
    private val appLockManager by lazy { AppLockManager(this) }
    private var appLockOverlay: AppLockOverlay? = null
    private var lastPausedAtMs: Long = 0L
    private var pendingInitialLaunch: Boolean = false
    private var pendingWidgetIntent: Intent? = null
    private var shouldAutoPromptOnResume: Boolean = false
    private var pausedForInternalBiometric: Boolean = false
    private val trackedDialogs = ArrayList<java.lang.ref.WeakReference<android.app.Dialog>>()
    private lateinit var reloadIndicator: ReloadAnimationView

    // v101: Music mode plays the file ITSELF - our own decoder + AudioTrack.
    // Why: Android's Visualizer API is gated behind RECORD_AUDIO, so anything
    // built on it needs the microphone permission. Decoding the audio
    // ourselves means we already hold the samples: no API, no permission.
    // Memory: playing an MP3 needs a codec either way - MediaPlayer used one,
    // we use one. Nothing extra is kept, and it is all released on stop.
    private var decoderThread: Thread? = null
    // A4 (v165): each playback gets its OWN cancellation token.
    //
    // v164 removed the join() that killed the old thread, and replaced it with
    // the shared musicDecoding flag. But musicPlay() sets that flag straight
    // back to true, so the OLD thread saw "true" again and KEPT RUNNING - two
    // decoder threads, two AudioTracks, one shared reference. Worse than the
    // bug I was fixing.
    //
    // A token per song cannot be resurrected: stopping song A cancels A only.
    private class MusicJob { @Volatile var cancelled = false }
    private var musicJob: MusicJob? = null
    // A5: the small undo bar at the bottom
    private var undoBar: FrameLayout? = null
    private var undoBlurView: GlassUiHelper.LiveGlassBlurView? = null
    private var undoRowView: LinearLayout? = null
    private var undoLabelView: TextView? = null
    private var undoBtnView: TextView? = null
    private var downloadPillBar: LinearLayout? = null
    private var downloadPillTitleView: TextView? = null
    private var downloadPillOpenBtn: TextView? = null
    private var downloadPillCloseBtn: ImageView? = null
    private var downloadPillAction: (() -> Unit)? = null
    private val downloadPillHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val hideDownloadPillRunnable = Runnable { hideDownloadPillBar() }
    // A5 (v165): the bar hangs off the CONTENT view as an overlay. v164 pushed
    // it into rootLayout - the browser's own layout - which is the only way my
    // change could have disturbed the tab UI.
    private var glowLayerRef: FrameLayout? = null
    private var pendingUndo: TabRecord? = null
    private var pendingUndoIndex: Int = -1
    private var pendingUndoAll: List<TabRecord>? = null
    private var undoReplacedLastTabWithBlank: Boolean = false
    private var undoSecondsLeft: Int = 0
    // v74: the bottom bar is now generic — tab undo, bookmark undo and the
    // finished-download notice all reuse it instead of a second widget.
    private var barAction: (() -> Unit)? = null
    private var barActionLabel: String = "UNDO"
    private var pendingBookmarkUndo: Bookmark? = null
    private var pendingBookmarkUndoIndex: Int = -1
    @Volatile private var currentWebUrl: String? = null
    @Volatile private var switcherModalOpen: Boolean = false
    private val undoHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val hideUndoRunnable = Runnable { hideUndoBar() }
    private val undoTickRunnable: Runnable = object : Runnable {
        override fun run() {
            try {
                undoSecondsLeft--
                if (undoSecondsLeft > 0) {
                    undoBtnView?.text = "$barActionLabel (${undoSecondsLeft}s)"
                    undoHandler.postDelayed(this, 1000L)
                } else {
                    hideUndoBar()
                }
            } catch (_: Exception) {
                hideUndoBar()
            }
        }
    }
    // v117: the theme. Dark / Light / System.
    private var themeMode = "system"
    private var colBg = 0
    private var colSurface = 0
    private var colLine = 0
    private var colText = 0
    private var colDim = 0
    private var colAccent = Color.parseColor("#007AFF")

    private fun applePalette(): ApplePalette = AppleDesignTokens.palette(this, themeMode, isDarkNow())
    @Volatile private var musicDecoding = false
    private var musicTrack: AudioTrack? = null
    @Volatile private var musicAmp = 0f
    // SAMPLE-ACCURATE beat sync (ported from the version whose beats you verified).
    // The decoder thread measures the bass/full level of every ~10 ms of PCM and tags
    // it with its frame position. The UI thread asks the AudioTrack which frame is
    // playing NOW and consumes EVERY chunk up to it (peak-held), so no hit is skipped.
    private class BeatAnalyzer {
        private val n = 4096
        private val ringPos = LongArray(n)
        private val ringBass = FloatArray(n)
        private val ringFull = FloatArray(n)
        @Volatile private var head = 0L
        @Volatile var sampleRate = 44100
            private set
        @Volatile var framesWritten = 0L
            private set

        // writer-side state (decoder thread only)
        private var lp = 0f
        private var accB = 0.0
        private var accF = 0.0
        private var cnt = 0

        // reader-side state (UI thread only)
        private var readIdx = 0L
        var bassPeak = 0f
        var bassPrev = 0f
        var fullPeak = 0f
        var fullPrev = 0f

        // result of the last poll()
        var outBass = 0f
        var outFull = 0f

        fun reset(sr: Int) {
            sampleRate = sr
            framesWritten = 0L
            head = 0L
            readIdx = 0L
            lp = 0f; accB = 0.0; accF = 0.0; cnt = 0
            bassPeak = 0f; bassPrev = 0f; fullPeak = 0f; fullPrev = 0f; outBass = 0f; outFull = 0f
        }

        // 16-bit little-endian interleaved PCM, already written to the AudioTrack.
        fun feed(b: ByteArray, off: Int, len: Int, ch: Int) {
            val sr = sampleRate
            val win = (sr / 100).coerceAtLeast(64)
            val a = 1f - Math.exp(-2.0 * Math.PI * 150.0 / sr).toFloat()
            val frameBytes = ch * 2
            var i = off
            val end = off + (len / frameBytes) * frameBytes
            var fw = framesWritten
            while (i < end) {
                var sum = 0
                var c = 0
                while (c < ch) {
                    val lo = b[i].toInt() and 0xFF
                    val hi = b[i + 1].toInt()
                    sum += (hi shl 8) or lo
                    i += 2
                    c++
                }
                val mono = sum / ch / 32768f
                lp += a * (mono - lp)
                accB += (lp * lp).toDouble()
                accF += (mono * mono).toDouble()
                cnt++
                fw++
                if (cnt >= win) {
                    val h = head
                    val ix = (h % n).toInt()
                    ringPos[ix] = fw
                    ringBass[ix] = Math.sqrt(accB / cnt).toFloat()
                    ringFull[ix] = Math.sqrt(accF / cnt).toFloat()
                    head = h + 1
                    accB = 0.0; accF = 0.0; cnt = 0
                }
            }
            framesWritten = fw
        }

        // Consume every chunk that has been played up to playedFrames.
        // Returns false if nothing new was due (outBass/outFull keep last values).
        fun poll(playedFrames: Long): Boolean {
            val h = head
            if (h - readIdx > n - 8) readIdx = h - (n - 8)
            var mb = 0f
            var mf = 0f
            var got = false
            while (readIdx < h) {
                val ix = (readIdx % n).toInt()
                if (ringPos[ix] > playedFrames) break
                if (ringBass[ix] > mb) mb = ringBass[ix]
                if (ringFull[ix] > mf) mf = ringFull[ix]
                got = true
                readIdx++
            }
            if (got) { outBass = mb; outFull = mf }
            return got
        }
    }
    // one analyzer PER SONG, so a cancelled old song can never feed the new one
    @Volatile private var beatAnalyzer: BeatAnalyzer? = null
    // Extra delay (ms) for outputs that add latency AFTER the AudioTrack reports a
    // frame as played (Bluetooth speakers, some DACs). 0 = wired / phone speaker.
    private var syncOffsetMs = 0
    // FAST-BEAT haptics for the main glow (the disk overlay keeps its own slider and
    // is skipped here while open, so nothing vibrates twice). Fires on the RISING edge
    // of a hit only, with a 70 ms gap so 0.1-0.2 s hits each get their own tap.
    private var glowHapticsOn = true
    private var lastGlowHapticMs = 0L
    private val glowVibrator: android.os.Vibrator? by lazy {
        try { getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator } catch (_: Throwable) { null }
    }
    private fun glowHaptic(strength: Float) {
        val v = glowVibrator ?: return
        try {
            if (!v.hasVibrator()) return
            val st = strength.coerceIn(0.15f, 1f)
            val ms = (12 + 18 * st).toLong()
            val amp = if (v.hasAmplitudeControl()) (60 + 195 * st).toInt().coerceIn(1, 255)
                      else android.os.VibrationEffect.DEFAULT_AMPLITUDE
            v.vibrate(android.os.VibrationEffect.createOneShot(ms, amp))
        } catch (_: Throwable) {}
    }
    private val audioTs = android.media.AudioTimestamp()
    // true while a system file picker is open: onPause must NOT tear music down
    @Volatile private var pickerOpen = false
    // v103: the smoothed beat level that actually drives the glow.
    private var beatLevel = 0f

    // Real-time beat sync via AudioVisualizationService (Android Visualizer API) + Browser Takeover -> BeatAnalyzer
    private var lastVisRetryAtMs = 0L
    @Volatile private var lastMediaHintAtMs = 0L
    private val reqEdgeGlowAudioPermission = 4713
    @Volatile private var autoTakeoverActive = false
    @Volatile private var autoTakeoverSourceUrl: String = ""
    @Volatile private var takeoverCheckBusy = false
    private var lastTakeoverAttemptMs = 0L
    private val failedTakeoverUrls = HashSet<String>()
    private var ramBlobStream: FileOutputStream? = null
    private var ramBlobTempFile: File? = null
    private var ramBlobStreamId: Int = 0
    @Volatile private var activeMseDataSource: StreamingMediaDataSource? = null
    @Volatile private var activeMseStreamId: Int = 0

    private class StreamingMediaDataSource(private val backingFile: File) : MediaDataSource() {
        private val lock = Object()
        private var raf: java.io.RandomAccessFile? = java.io.RandomAccessFile(backingFile, "rw")
        private var writtenBytes = 0L
        private var eof = false
        private var closed = false

        fun append(bytes: ByteArray) {
            synchronized(lock) {
                if (closed) return
                try {
                    val f = raf ?: return
                    f.seek(writtenBytes)
                    f.write(bytes)
                    writtenBytes += bytes.size
                    lock.notifyAll()
                } catch (_: Exception) {}
            }
        }

        fun markEof() {
            synchronized(lock) {
                eof = true
                lock.notifyAll()
            }
        }

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (size <= 0) return 0
            synchronized(lock) {
                while (!closed && position >= writtenBytes && !eof) {
                    try {
                        lock.wait(500L)
                    } catch (_: InterruptedException) {
                        return -1
                    }
                }
                if (closed) return -1
                if (position >= writtenBytes) return -1
                val avail = (writtenBytes - position).coerceAtMost(size.toLong()).toInt()
                return try {
                    val f = raf ?: return -1
                    f.seek(position)
                    f.read(buffer, offset, avail)
                } catch (_: Exception) {
                    -1
                }
            }
        }

        override fun getSize(): Long {
            synchronized(lock) {
                return if (eof) writtenBytes else -1L
            }
        }

        override fun close() {
            synchronized(lock) {
                closed = true
                try { raf?.close() } catch (_: Exception) {}
                raf = null
                try { backingFile.delete() } catch (_: Exception) {}
                lock.notifyAll()
            }
        }
    }

    @Volatile private var blockedCount = 0

    // --- v86: BOOKMARKS -----------------------------------------------------
    // The one thing that deliberately survives closing the app, because the
    // user asked for it. Kept in filesDir (not the cache), so the exit wipe
    // leaves it alone - and it is only ever written when you press the star.
    private data class Bookmark(var title: String, var url: String)
    private val bookmarks = mutableListOf<Bookmark>()
    private val bookmarkFile: File get() = File(filesDir, "bookmarks.txt")
    private val prefs by lazy { getSharedPreferences("pulse_horizon", MODE_PRIVATE) }

    // --- v69: media features (all OFF until the user turns them on) ---
    private var mediaPlaying = false
    // v152: when the page last reported media. If the WebView is throttled or
    // the page navigates, the probe callback never arrives and these flags
    // froze true - which is why the music animation started and never stopped.
    private var lastMediaReportAt = 0L
    // v145: the app's OWN decoder position. The notification's timeline used to
    // be fed by the page, which cannot report it reliably - so pausing and
    // playing showed 0 while the audio carried on. These track the truth.
    @Volatile private var musicPosMs = 0L
    @Volatile private var musicDurMs = 0L
    @Volatile private var musicNotifTitle = "Pulse Horizon"
    private var musicPosThread: Thread? = null
    @Volatile private var musicStartMs = 0L
    @Volatile private var musicSampleRate = 44100
    @Volatile private var activeDecodedUri: String = ""
    @Volatile private var localMusicTitle: String = ""
    private var pausedSeekPendingMs: Long = -1L
    // v74: true only when the thing playing is AUDIO (a song), not a video.
    // The edge glow is music-only, exactly as you asked.
    private var musicPlaying = false
    private var bgMusicEnabled = false
    private var musicAnimEnabled = false
    private var serviceRunning = false
    @Volatile var isAppInForeground = false
    private var accountChooserActive = false
    // v142: true when the account flow started from the home screen, so we
    // know to bring the user back to the home screen and not to Google.
    private var accountReturnHome = false
    // v143: when the account flow started. The interception is only allowed
    // inside a short window, so an ABANDONED flow can never hijack a later
    // visit to google.com from some other site.
    private var accountFlowAt = 0L
    private val accountFlowWindowMs = 3 * 60 * 1000L
    private fun accountFlowLive(): Boolean =
        accountChooserActive && (System.currentTimeMillis() - accountFlowAt) < accountFlowWindowMs

    // v104: PiP Mini Video Player & MediaSession sync
    // v116: PiP is OFF. It never worked for a WebView, and entering it hid
    // the edge glow and could leave the app stuck in a dead state.
    private var pipEnabled = false
    @Volatile private var isVideoPlaying = false
    @Volatile private var videoPlayingState = false
    private var videoWidth = 0
    private var videoHeight = 0
    private var lastMediaPosMs = 0L
    private var lastMediaDurMs = 0L
    private var lastMediaTitle = ""
    @Volatile private var currentTrackPalette: VisualizerColorPalette? = null
    @Volatile private var currentTrackPaletteKey = ""
    private val paletteLoadGen = AtomicLong(0L)

    companion object {
        const val ACTION_PIP_PLAY_PAUSE = "com.pulsehorizon.browser.PIP_PLAY_PAUSE"
        @Volatile var instance: MainActivity? = null
    }

    // --- v73: the EDGE GLOW ------------------------------------------------
    // Continuous colourful band travelling around the frame (Top -> Right -> Bottom -> Left)
    // and growing/shrinking dynamically with the beat (small / medium / big).
    // Sits in an inset layer above all web content, completely non-clickable.
    private val edgeViews = mutableListOf<View>()
    private var glowInner: FrameLayout? = null
    private var edgeWaveView: EdgeGlowView? = null
    private var glowBeatPhase = 0f

    private class EdgeGlowView(context: Context) : View(context) {
        private val baseColors = intArrayOf(
            Color.argb(255, 255, 0, 80),     // Neon Red/Pink
            Color.argb(255, 255, 120, 0),    // Orange
            Color.argb(255, 255, 230, 0),    // Yellow
            Color.argb(255, 0, 255, 120),    // Green
            Color.argb(255, 0, 220, 255),    // Cyan
            Color.argb(255, 60, 80, 255),    // Blue
            Color.argb(255, 200, 0, 255),    // Purple/Magenta
            Color.argb(255, 255, 0, 80)      // Seamless loop
        )
        private val positions = floatArrayOf(
            0.00f, 0.14f, 0.28f, 0.43f, 0.57f, 0.72f, 0.86f, 1.00f
        )
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        private val boundsRect = RectF()
        private val matrix = Matrix()
        private var sweepShader: SweepGradient? = null

        private var travelAngle = 0f
        private var cornerRadius = 0f
        private var baseThickness = 0f

        // Corner bead-drop wave formation: all 4 corners round smoothly inward
        // like liquid bead drops when a beat hits; calm when there is no beat.
        private var wavePhase = 0f
        private var windLevel = 0f
        private var lastBeat = 0f
        private var gust = 0f
        private val wavePath = Path()
        private val linePath = Path()
        private val WAVE_N = 192
        private val xs = FloatArray(WAVE_N)
        private val ys = FloatArray(WAVE_N)
        private val baseNx = FloatArray(WAVE_N)
        private val baseNy = FloatArray(WAVE_N)
        private val cornerWeight = FloatArray(WAVE_N)
        private val ixs = FloatArray(WAVE_N)
        private val iys = FloatArray(WAVE_N)
        private var hasGeometry = false
        private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }

        init {
            isClickable = false
            isFocusable = false
            baseThickness = 14f * resources.displayMetrics.density
            cornerRadius = 24f * resources.displayMetrics.density
        }

        private fun rebuildGeometry(w: Int, h: Int) {
            if (w <= 0 || h <= 0) {
                hasGeometry = false
                return
            }
            val cx = w / 2f
            val cy = h / 2f
            val inset = baseThickness * 1.35f
            val a = cx - inset
            val b = cy - inset
            if (a <= 1f || b <= 1f) {
                hasGeometry = false
                return
            }
            val ex = 2.0 / 6.0
            linePath.reset()
            var i = 0
            while (i < WAVE_N) {
                val th = (i.toFloat() / WAVE_N) * 6.2831855f
                val c = Math.cos(th.toDouble())
                val sn = Math.sin(th.toDouble())
                val px = cx + (a * Math.signum(c) * Math.pow(Math.abs(c), ex)).toFloat()
                val py = cy + (b * Math.signum(sn) * Math.pow(Math.abs(sn), ex)).toFloat()
                xs[i] = px
                ys[i] = py
                val dx = px - cx
                val dy = py - cy
                val len = Math.sqrt((dx * dx + dy * dy).toDouble()).toFloat()
                baseNx[i] = if (len > 0.001f) dx / len else 0f
                baseNy[i] = if (len > 0.001f) dy / len else 0f
                // Peak = 1.0 at all 4 corners (pi/4, 3pi/4, 5pi/4, 7pi/4), tapering to 0 on straight edges
                val s2 = Math.abs(Math.sin(2.0 * th))
                cornerWeight[i] = Math.pow(s2, 2.4).toFloat()
                if (i == 0) linePath.moveTo(px, py) else linePath.lineTo(px, py)
                i++
            }
            linePath.close()
            hasGeometry = true
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w <= 0 || h <= 0) {
                hasGeometry = false
                return
            }
            val cx = w / 2f
            val cy = h / 2f
            val shader = SweepGradient(cx, cy, baseColors, positions)
            sweepShader = shader
            strokePaint.shader = shader
            glowPaint.shader = shader
            wavePaint.shader = shader
            rebuildGeometry(w, h)
        }

        /** How much time this call represents, in units of the old 33 ms tick.
         *  1.0 at 30 Hz, 0.5 at 60 Hz. Every advance below is multiplied by
         *  it, so the animation runs at the SAME SPEED at any frame rate. */
        var timeScale = 1f

        /** THE VIBRATION. Its own fast phase, advanced by TIME so the tremor
         *  is the same speed at 30 or 60 fps - the mistake I made three times
         *  with the other per-tick amounts. */
        private var tremorPhase = 0f

        fun updateWave(beat: Float, pulse: Float) {
            travelAngle = (travelAngle + 3.2f * timeScale) % 360f

            val cx = width / 2f
            val cy = height / 2f
            matrix.setRotate(travelAngle, cx, cy)
            sweepShader?.setLocalMatrix(matrix)

            // v118: THE WIND. The surface always rolls, but faster and higher
            // when the music is loud. Quiet = a slow, low ripple.
            wavePhase += (0.045f + 0.11f * beat) * timeScale
            tremorPhase = (tremorPhase + 1.0365f * timeScale) % 6.2831855f

            val rise = (beat - lastBeat) / (if (timeScale < 0.05f) 0.05f else timeScale)
            if (rise > 0.06f) {
                gust = (gust + rise * 2.4f).coerceAtMost(1.3f)
                if (tremorPhase > 1.0f) tremorPhase = 0f
            }
            lastBeat = beat
            gust *= Math.pow(0.90, timeScale.toDouble()).toFloat()
            windLevel = beat

            val thickness = baseThickness * (0.48f + 1.15f * beat)
            strokePaint.strokeWidth = thickness
            glowPaint.strokeWidth = thickness * 1.8f

            val alphaInt = (255 * pulse).toInt().coerceIn(0, 255)
            strokePaint.alpha = alphaInt
            glowPaint.alpha = (alphaInt * 0.45f).toInt()
            wavePaint.alpha = (alphaInt * 0.85f).toInt()

            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            if (visibility != VISIBLE || !hasGeometry || width <= 0 || height <= 0) return

            // No beat -> no corner bead-drop reaction
            val beatEnergy = (windLevel + gust * 1.15f - 0.06f).coerceAtLeast(0f)
            val amp = baseThickness * (3.6f * beatEnergy)

            var i = 0
            while (i < WAVE_N) {
                val u = i.toFloat() / WAVE_N
                val cw = cornerWeight[i]
                val ripple = 0.85f + 0.15f * Math.sin((wavePhase + u * 25.1327f).toDouble()).toFloat()
                val rise = amp * cw * ripple
                ixs[i] = xs[i] - baseNx[i] * rise
                iys[i] = ys[i] - baseNy[i] * rise
                i++
            }

            wavePath.reset()
            wavePath.moveTo(xs[0], ys[0])
            i = 1
            while (i < WAVE_N) {
                wavePath.lineTo(xs[i], ys[i])
                i++
            }
            i = WAVE_N - 1
            while (i >= 0) {
                wavePath.lineTo(ixs[i], iys[i])
                i--
            }
            wavePath.close()
            canvas.drawPath(wavePath, wavePaint)

            canvas.drawPath(linePath, glowPaint)
            canvas.drawPath(linePath, strokePaint)
        }
    }

    // v172: true while the app's own decoder is PAUSED (notification, headset button).
    // The poll below used to treat "decoder exists" as "music is playing", so it
    // switched the edge glow straight back on after you paused.
    private var musicDecoderPaused = false

    private var mediaPoll = object : Runnable {
        override fun run() {
            if (isFinishing) return
            probeMediaPlaying { res ->
                lastMediaReportAt = System.currentTimeMillis()
                if (res.evalFailed) {
                    return@probeMediaPlaying
                }
                val kind = res.kind
                val isCurrentlyPlaying = (kind > 0 && !res.isPaused) || (musicDecoding && !musicDecoderPaused)
                val isMusic = ((kind == 1) && !res.isPaused) || (musicDecoding && !musicDecoderPaused)
                val isVideo = (kind == 2)
                val hasMedia = (kind > 0) || musicDecoding

                isVideoPlaying = isVideo
                if (isVideo) {
                    val prevPlaying = videoPlayingState
                    videoPlayingState = !res.isPaused
                    videoWidth = res.videoWidth
                    videoHeight = res.videoHeight
                    if (prevPlaying != videoPlayingState) {
                        updatePipParams()
                    }
                }

                if (hasMedia) {
                    consecutiveBgEmptyProbeCount = 0
                    if (isCurrentlyPlaying != mediaPlaying || isMusic != musicPlaying) {
                        mediaPlaying = isCurrentlyPlaying
                        musicPlaying = isMusic
                        updateEdgeGlow()
                    }
                    hasPageMedia = true
                    if (res.currentTime > 0 || res.duration > 0) {
                        lastMediaPosMs = (res.currentTime * 1000L).toLong()
                        lastMediaDurMs = (res.duration * 1000L).toLong()
                    }
                    if (res.title.isNotBlank()) lastMediaTitle = res.title
                    if (isMusic && !res.isPaused && !musicDecoding) {
                        if (kotlin.math.abs(musicPlaybackSpeed - 1.0f) > 0.01f) {
                            MusicExtrasHelper.applySpeedToWebMedia(webView, musicPlaybackSpeed)
                        }
                        refreshTrackPaletteFromWebMetadata(
                            title = res.title.ifBlank { lastMediaTitle },
                            artist = res.artist,
                            album = res.album,
                            artworkUrl = res.artworkUrl
                        )
                    }

                    if (!isFinishing) {
                        syncPlaybackService()
                        if (!isAppInForeground) {
                            PlaybackService.instance?.updatePlaybackState(
                                playing = isCurrentlyPlaying,
                                posMs = lastMediaPosMs,
                                durMs = lastMediaDurMs,
                                title = lastMediaTitle
                            )
                        }
                    }
                } else {
                    val delayBgClear = !isAppInForeground && !musicDecoding && hasPageMedia && consecutiveBgEmptyProbeCount < 1
                    if (delayBgClear) {
                        consecutiveBgEmptyProbeCount++
                    } else {
                        consecutiveBgEmptyProbeCount = 0
                        if (isCurrentlyPlaying != mediaPlaying || isMusic != musicPlaying) {
                            mediaPlaying = isCurrentlyPlaying
                            musicPlaying = isMusic
                            updateEdgeGlow()
                        }
                        hasPageMedia = false
                        if (!musicDecoding) {
                            syncPlaybackService()
                        }
                    }
                }
                if (isAppInForeground && musicAnimEnabled && isMusic && !res.isPaused &&
                    !musicDecoding && !takeoverCheckBusy
                ) {
                    maybeTakeoverStreamingAudio()
                }
                ensureStreamVisualizerHealthy()
            }
            if (isAppInForeground || (bgMusicEnabled && hasActiveMedia())) {
                webView.postDelayed(this, 1000L)
            }
        }
    }

    // Drives the edge glow. Smooth, continuous colourful band travelling around
    // the frame (Top -> Right -> Bottom -> Left) and growing/shrinking with the beat.
    // MUSIC ONLY: a video will never light the edges. Runs only while music is playing.
    // v152: THE WATCHDOG. The media probe lives in the page, and when the page
    // is throttled or has navigated away the callback never comes back. Without
    // this, musicPlaying stayed true for ever and the glow never went out.
    // Four seconds without a report means nothing is playing.
    private val mediaWatchdog = object : Runnable {
        override fun run() {
            try {
                if (isAppInForeground &&
                    lastMediaReportAt > 0L &&
                    System.currentTimeMillis() - lastMediaReportAt > 4000L &&
                    !musicDecoding &&
                    (musicPlaying || mediaPlaying || hasPageMedia)
                ) {
                    musicPlaying = false
                    mediaPlaying = false
                    hasPageMedia = false
                    updateEdgeGlow()
                    syncPlaybackService()
                }
            } catch (_: Exception) {}
            if (isAppInForeground) {
                webView.postDelayed(this, 1000L)
            }
        }
    }

    /** last frame time, so the glow can be time-based, not tick-based */
    private var lastGlowTickNs = 0L

    private val glowRunnable = object : Runnable {
        override fun run() {
            if (!musicPlaying && !musicDecoding && diskVisualizerOverlay == null) return

            val nowNs = System.nanoTime()
            val dtSec = if (lastGlowTickNs == 0L) 0.033f
                        else ((nowNs - lastGlowTickNs) / 1000000000.0).toFloat().coerceIn(0.001f, 0.1f)
            lastGlowTickNs = nowNs
            // CLASSIC SPEED: 1.0 = one 60 Hz frame, exactly how the first build ran.
            // (The newer code used 1.0 = 33 ms, which made every wave move half as fast.)
            val k = dtSec / 0.0167f

            val pulse: Float
            if (musicDecoding || diskVisualizerOverlay != null) {
                val tr = musicTrack
                val a = beatAnalyzer
                if (tr != null && a != null) {
                    try {
                        val sr = a.sampleRate
                        var played: Long
                        if (tr.getTimestamp(audioTs)) {
                            val elapsedNs = System.nanoTime() - audioTs.nanoTime
                            played = audioTs.framePosition + (elapsedNs * sr / 1_000_000_000L)
                        } else {
                            played = tr.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                        }
                        played -= (syncOffsetMs.toLong() * sr / 1000L)
                        if (a.poll(played)) {
                            // Adaptive gain: follows the loudest bass seen recently,
                            // so quiet and loud tracks both fill the whole range.
                            val b = a.outBass
                            a.bassPeak = if (b > a.bassPeak) b
                                         else a.bassPeak * Math.pow(0.5, (dtSec / 6f).toDouble()).toFloat()
                            val peak = a.bassPeak + 1e-4f
                            val norm = b / peak
                            val flux = ((b - a.bassPrev) / peak).coerceAtLeast(0f)
                            a.bassPrev = b
                            val target = (0.55f * norm * norm + 1.4f * flux).coerceIn(0f, 1f)
                            if (glowHapticsOn && diskVisualizerOverlay == null && flux > 0.30f && norm > 0.5f) {
                                val nowMs = android.os.SystemClock.uptimeMillis()
                                if (nowMs - lastGlowHapticMs > 110L) {
                                    lastGlowHapticMs = nowMs
                                    glowHaptic(flux)
                                }
                            }
                            if (target > beatLevel) beatLevel = target
                        }
                    } catch (_: Throwable) {}
                }
                // Frame-rate independent release (~110 ms half-life): punchy but smooth.
                beatLevel *= Math.pow(0.5, (dtSec / 0.11f).toDouble()).toFloat()
                pulse = (0.25f + 0.75f * beatLevel).coerceIn(0.20f, 1f)
            } else {
                val nowMs = SystemClock.uptimeMillis()
                val visFrame = AudioVisualizationService.consumePendingVisFrame(nowMs, 1600L)
                val webFrame = AudioVisualizationService.consumePendingWebFrame(nowMs, 1600L)
                val useActiveWebPcm = AudioVisualizationService.hasRecentActiveWebPcmSignal(nowMs, 350L)
                val hasVisRecent = AudioVisualizationService.hasRecentVisSignal(nowMs, 1600L)
                val activeFrame = when {
                    useActiveWebPcm -> webFrame
                    hasVisRecent -> visFrame
                    else -> visFrame ?: webFrame
                }
                if (activeFrame != null) {
                    if (activeFrame.targetBeat > beatLevel) beatLevel = activeFrame.targetBeat
                    if (glowHapticsOn && diskVisualizerOverlay == null &&
                        activeFrame.fluxStrength > 0.30f
                    ) {
                        if (nowMs - lastGlowHapticMs > 110L) {
                            lastGlowHapticMs = nowMs
                            glowHaptic(activeFrame.fluxStrength)
                        }
                    }
                }
                if (AudioVisualizationService.hasRecentSignal(nowMs, 1600L)) {
                    // Match local BeatAnalyzer's exact 110 ms half-life & pulse curve
                    beatLevel *= Math.pow(0.5, (dtSec / 0.11f).toDouble()).toFloat()
                    pulse = (0.25f + 0.75f * beatLevel).coerceIn(0.20f, 1f)
                } else {
                    beatLevel *= Math.pow(0.5, (dtSec / 0.11f).toDouble()).toFloat()
                    if (beatLevel < 0.01f) beatLevel = 0f
                    pulse = 0.22f
                }
            }

            if (musicAnimEnabled && diskVisualizerOverlay == null) {
                edgeWaveView?.timeScale = k
                edgeWaveView?.updateWave(beatLevel, pulse)
            }
            diskVisualizerOverlay?.visualizerView?.let { dv ->
                // The disk keeps its own original timing (33 ms units), so its file stays untouched.
                dv.timeScale = dtSec / 0.033f
                dv.updateWave(beatLevel, pulse)
            }
            // v104: Keep notification live level meter in sync with the exact same beat
            PlaybackService.instance?.updateBeatLevel(beatLevel)
            // STEP 2b: THE CLOCK. 30 Hz timer -> the display's own frame
            // callback, once per drawn frame, locked to vsync.
            webView.postOnAnimation(this)
        }
    }

    private var isDesktopMode = false
    private var defaultUserAgent: String = ""
    private val desktopUserAgent = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"

    private var fileUploadCallback: ValueCallback<Array<Uri>>? = null
    private var cameraOutputUri: Uri? = null

    private var pendingDownload: DownloadTask? = null

    // --- Offline auto-recovery state (issue 3) ---
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var mainFrameFailedOffline = false
    // v135: the address that failed while offline, for the offline page's Try again
    private var lastFailedUrl: String? = null

    // --- Blank-page watchdog state (v12) ---
    private var watchdogAttempts = 0
    private var watchdogUrl: String? = null

    // --- Bounded session cache (v16, relaxed to 64 MB for smooth site loading) ---
    private val cacheBudgetBytes = 64L * 1024 * 1024 // 64 MB cap

    // v64: remember system downloads so we can offer Open immediately
    private var lastDownloadId: Long = -1L
    private var lastDownloadedName: String = ""
    private val activeSystemDownloads = ConcurrentHashMap<Long, String>()

    private data class DownloadHistoryRecord(
        val fileName: String,
        val mimeType: String,
        val uriString: String,
        val filePath: String,
        val sizeBytes: Long,
        val timestampMs: Long,
        val dmId: Long = -1L
    )
    private val downloadHistoryLock = Any()
    private var requestedDownloadNotificationPerm = false

    @Volatile private var cacheCheckBusy = false
    private var navigationCounter = 0

    // --- New-window capture (issue 2) ---
    private var popupCaptureWebView: WebView? = null

    // v34: blob: URLs that already went through one full in-page retry.
    // Prevents a consent-dialog loop when the image simply cannot be saved.
    private val blobPageRetried = HashSet<String>()

    // --- Chunked blob download state (corrupted-download fix) ---
    private var blobOutputStream: FileOutputStream? = null
    private var blobTempFile: File? = null
    // v21: chunk integrity + real file type (see handleBlobChunk / sniffFileType)
    private var blobNextOffset = 0L
    private var blobDetectedMime = ""
    private var blobDetectedExt = ""
    @Volatile private var lastSavedTime = 0L
    @Volatile private var lastSavedName = ""

    data class DownloadTask(
        val url: String,
        val userAgent: String,
        val contentDisposition: String,
        val mimeType: String
    )

    private var musicInputView: EditText? = null
    private var currentMusicUri: String = ""

    // v104: Music mode can now take a file from this phone, not just a link.
    private val musicFileLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {}
            val uriStr = uri.toString()
            currentMusicUri = uriStr
            musicInputView?.setText(uriStr)
            musicInputView?.setSelection(uriStr.length)
        }
    }

    private var diskVisualizerOverlay: DiskVisualizerOverlay? = null
    private var weatherOverlay: WeatherExperienceOverlay? = null
    private val weatherRepo: WeatherRepository by lazy { WeatherRepository(prefs) }
    private var weatherCity: WeatherModels.WeatherCityLocation = WeatherModels.DEFAULT_CITY
    private var weatherSnapshot: WeatherModels.WeatherSnapshot? = null
    private var weatherUseFahrenheit: Boolean = false
    private var weatherScope: CoroutineScope? = null

    private val visSongLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {}
            val uriStr = uri.toString()
            currentMusicUri = uriStr
            musicPlay(uriStr)
            if (diskVisualizerOverlay == null) {
                showDiskVisualizerOverlay(null)
            }
        }
    }

    private val deviceSendFilesLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (!uris.isNullOrEmpty()) {
            deviceConnectController.handlePickedFilesForPc(uris)
        }
    }

    private val pulseBeamSendFilesLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (!uris.isNullOrEmpty()) {
            stagePulseBeamFiles(uris)
        }
    }

    private var pendingQrScanConsumer: ((String) -> Unit)? = null
    private var pendingQrScanPcOnly: Boolean = false

    private val cameraPermissionForQrLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchSmartQrScanner()
        } else {
            pendingQrScanConsumer = null
            pendingQrScanPcOnly = false
            Toast.makeText(this, "Camera permission needed to scan QR codes", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startQrScan(onResult: ((String) -> Unit)? = null, pcOnly: Boolean = false) {
        pendingQrScanConsumer = onResult
        pendingQrScanPcOnly = pcOnly
        if (checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            launchSmartQrScanner()
        } else {
            cameraPermissionForQrLauncher.launch(android.Manifest.permission.CAMERA)
        }
    }

    private fun launchSmartQrScanner() {
        val customConsumer = pendingQrScanConsumer
        val pcOnly = pendingQrScanPcOnly
        pendingQrScanConsumer = null
        pendingQrScanPcOnly = false
        try {
            val dialog = SmartQrScannerDialog(
                context = this,
                onQrSelected = { scannedText ->
                    if (customConsumer != null) {
                        customConsumer(scannedText)
                    } else {
                        handleQrScanResult(scannedText)
                    }
                },
                isSuperGlass = GlassUiHelper.isSuperGlass(themeMode),
                titleText = if (pcOnly) "Scan PC QR" else "Scan Code",
                defaultHintText = if (pcOnly) "Point at your PC's pairing QR code" else "Point at a QR code or barcode",
                qrValidator = if (pcOnly) { code -> DeviceConnectController.isValidPcPairingQr(code) } else null,
                invalidQrHintText = "Only PC pairing QR codes can be scanned here"
            )
            trackDialog(dialog)
            dialog.show()
        } catch (_: Exception) {
            qrScannerUnavailable()
        }
    }

    // v158: THE SIZE FIX.
    //
    // There used to be two more scanners behind this one - Google's GMS code
    // scanner (~10 MB) and ZXing (~1 MB) - kept only in case the smart scanner
    // failed to open. Together they were about 11 MB of the APK, carried for a
    // path that should never run.
    //
    // They are gone. If the smart scanner cannot open there is nothing useful a
    // different scanner would do, so we just say so plainly.
    private fun qrScannerUnavailable() {
        try {
            Toast.makeText(
                this,
                "Could not open the QR scanner on this device",
                Toast.LENGTH_SHORT
            ).show()
        } catch (_: Exception) {}
    }

    private fun isWebUrl(input: String): Boolean {
        val trimmed = input.trim()
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("ftp://", ignoreCase = true) ||
            trimmed.startsWith("file://", ignoreCase = true)
        ) {
            return true
        }
        if (!trimmed.contains(" ") && trimmed.contains(".") && Patterns.WEB_URL.matcher(trimmed).matches()) {
            return true
        }
        return false
    }

    private fun handleQrScanResult(rawResult: String) {
        val content = rawResult.trim()
        if (content.isEmpty()) return

        if (DeviceConnectController.isValidPcPairingQr(content)) {
            deviceConnectController.handleScannedDevicePayload(content)
            return
        }

        val isUrl = isWebUrl(content)
        val pairedPc = deviceConnectController.getPairedDevice()
        val pal = applePalette()
        val dp = resources.displayMetrics.density
        val title = if (isUrl) "QR Code: Web Link" else "QR Code: Text"

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (14 * dp).toInt(), (20 * dp).toInt(), (10 * dp).toInt())
        }

        val typeBadge = TextView(this).apply {
            text = if (isUrl) "URL DETECTED" else "SCANNED TEXT"
            AppleType.apply(this, AppleType.Role.CAPTION_1, bold = true)
            setTextColor(pal.accent)
            setPadding(0, 0, 0, (6 * dp).toInt())
        }
        container.addView(typeBadge)

        val textView = TextView(this).apply {
            text = content
            AppleType.apply(this, AppleType.Role.BODY)
            setTextColor(pal.textPrimary)
            setTextIsSelectable(true)
            maxLines = 10
        }
        val scrollView = ScrollView(this).apply {
            addView(textView)
        }
        container.addView(scrollView)

        var qrDialogRef: AlertDialog? = null
        if (isUrl && pairedPc != null) {
            val sendCard = AppleUi.createGroupedCard(this, pal, 16f).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (14 * dp).toInt() }
            }
            sendCard.addView(
                AppleUi.createDisclosureRow(
                    context = this,
                    palette = pal,
                    title = "Send URL to ${pairedPc.name}",
                    subtitle = "Open this link on your connected PC (${pairedPc.displayEndpoint})",
                    icon = AppleUi.symbolDrawable(this, "send", pal.teal, 20f),
                    iconBg = pal.teal
                ) {
                    qrDialogRef?.dismiss()
                    deviceConnectController.sendUrlToPc(content)
                }
            )
            container.addView(sendCard)
        }

        val builder = AlertDialog.Builder(this, dialogTheme())
            .setTitle(title)
            .setView(container)

        if (isUrl) {
            builder.setPositiveButton("Open in Browser") { _, _ ->
                loadInput(content)
            }
            builder.setNeutralButton("Copy URL") { _, _ ->
                copyQrText(content)
            }
            builder.setNegativeButton("Cancel", null)
        } else {
            builder.setPositiveButton("Copy") { _, _ ->
                copyQrText(content)
            }
            builder.setNeutralButton("Search Web") { _, _ ->
                loadInput(content)
            }
            builder.setNegativeButton("Cancel", null)
        }

        qrDialogRef = showStyledDialog(builder)
    }

    private fun copyQrText(text: String) {
        try {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText("Pulse Horizon QR", text)
            clipboard.setPrimaryClip(clip)
            Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(this, "Failed to copy", Toast.LENGTH_SHORT).show()
        }
    }

    private fun newTabWithUrl(url: String) {
        syncActiveTab()
        tabs.add(TabRecord(url, url, false, autoHideBar))
        activeTab = tabs.size - 1
        renderTabs()
        applyDeskMode(false)
        applyAutoHideNow()
        webView.loadUrl(url)
    }

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val data = result.data
            val pickedUri = data?.data ?: data?.clipData?.getItemAt(0)?.uri
            if (pickedUri != null) {
                fileUploadCallback?.onReceiveValue(arrayOf(pickedUri))
                cameraOutputUri?.let { uri ->
                    try { contentResolver.delete(uri, null, null) } catch (_: Exception) {}
                }
            } else if (cameraOutputUri != null) {
                val hasContent = try {
                    contentResolver.openInputStream(cameraOutputUri!!)?.use { it.read() != -1 } ?: false
                } catch (_: Exception) {
                    false
                }

                if (hasContent) {
                    fileUploadCallback?.onReceiveValue(arrayOf(cameraOutputUri!!))
                } else {
                    val thumb = result.data?.extras?.get("data") as? Bitmap
                    if (thumb != null) {
                        try {
                            contentResolver.openOutputStream(cameraOutputUri!!)?.use { out ->
                                thumb.compress(Bitmap.CompressFormat.JPEG, 90, out)
                            }
                            fileUploadCallback?.onReceiveValue(arrayOf(cameraOutputUri!!))
                        } catch (_: Exception) {
                            fileUploadCallback?.onReceiveValue(null)
                        }
                    } else {
                        fileUploadCallback?.onReceiveValue(null)
                    }
                }
            } else {
                val results = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
                fileUploadCallback?.onReceiveValue(results)
            }
        } else {
            cameraOutputUri?.let { uri ->
                try { contentResolver.delete(uri, null, null) } catch (_: Exception) {}
            }
            fileUploadCallback?.onReceiveValue(null)
        }
        fileUploadCallback = null
        cameraOutputUri = null
    }

    // v146: rules on top of the built-in PrivacyShieldModule list. The built-in list
    // cannot know which sites a person needs, so they can add their own to block,
    // and allow a site so nothing is blocked on it at all. Allow always wins.
    private val userBlockHosts = hashSetOf<String>()
    private val userAllowHosts = hashSetOf<String>()

    private fun loadBlockerRules() {
        userBlockHosts.clear()
        userAllowHosts.clear()
        try {
            prefs.getString("user_block_hosts", "")?.split(",")?.forEach {
                if (it.isNotBlank()) userBlockHosts.add(it.trim().lowercase())
            }
            prefs.getString("user_allow_hosts", "")?.split(",")?.forEach {
                if (it.isNotBlank()) userAllowHosts.add(it.trim().lowercase())
            }
        } catch (_: Exception) {}
    }

    private fun saveBlockerRules() {
        try {
            prefs.edit()
                .putString("user_block_hosts", userBlockHosts.joinToString(","))
                .putString("user_allow_hosts", userAllowHosts.joinToString(","))
                .commit()
        } catch (_: Exception) {}
        updateDocumentStartPrivacyShieldHook()
    }

    // Allow wins. A site that has been allowed is never touched, so a page
    // someone needs cannot be broken by the list.
    private fun hostBlocked(host: String): Boolean {
        if (host.isEmpty()) return false
        return PrivacyShieldModule.evaluateRequest(
            requestUrl = "https://$host/",
            requestHost = host,
            pageUrl = currentWebUrl,
            isMainFrame = false,
            blockerEnabled = true,
            userBlockHosts = userBlockHosts,
            userAllowHosts = userAllowHosts
        ).shouldBlock
    }

    // Bridge for CHUNKED blob → file streaming. The old single-shot base64
    // transfer corrupted large files (multi-MB MP4 renders from Google Flow)
    // because of string-size limits on the JS→Java bridge.
    // ---- v166: only the bundled home page may call the home bridge --------
    // The bridges are attached to the one WebView the browser uses for every
    // page, so an ordinary website could otherwise reach these methods.
    private fun fromHomePage(): Boolean = try {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            // startsWith, not contains: a website whose address merely mentions
            // "android_asset/home.html" must not be treated as our own page.
            ::webView.isInitialized && webView.url?.startsWith("file:///android_asset/home.html") == true
        } else {
            currentWebUrl?.startsWith("file:///android_asset/home.html") == true
        }
    } catch (_: Exception) { false }

    private data class IconFetchTarget(val host: String, val fullUrl: String?)

    private val memIconCache = ConcurrentHashMap<String, String>()
    private val iconFetchExecutor = Executors.newFixedThreadPool(4)
    private val inFlightIconHosts = ConcurrentHashMap.newKeySet<String>()
    private val capturedIconHostsThisSession = ConcurrentHashMap.newKeySet<String>()

    private fun normalizeIconHost(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val trimmed = raw.trim()
        return try {
            val uriStr = if (!trimmed.startsWith("http://", true) && !trimmed.startsWith("https://", true)) {
                "https://$trimmed"
            } else trimmed
            (Uri.parse(uriStr).host ?: trimmed.substringBefore('/').substringBefore(':')).lowercase().trim()
        } catch (_: Exception) {
            trimmed.replace(Regex("^https?://", RegexOption.IGNORE_CASE), "")
                .substringBefore('/')
                .substringBefore(':')
                .lowercase()
                .trim()
        }
    }

    private fun safeIconFileKey(host: String): String =
        normalizeIconHost(host).replace(Regex("[^a-z0-9._-]"), "_")

    private fun prewarmHomeIcons() {
        iconFetchExecutor.execute {
            try {
                val iconDir = File(filesDir, "homeicons")
                if (iconDir.isDirectory) {
                    iconDir.listFiles()?.forEach { f ->
                        if (f.isFile && f.length() > 0L) {
                            val name = f.name
                            val ext = when {
                                name.endsWith(".svg", true) -> "svg"
                                name.endsWith(".png", true) -> "png"
                                else -> null
                            }
                            if (ext != null) {
                                val host = name.substringBeforeLast('.').lowercase()
                                if (host.isNotEmpty() && !memIconCache.containsKey(host)) {
                                    memIconCache[host] = dataUri(f.readBytes(), ext)
                                }
                            }
                        }
                    }
                }
                for (host in appIconPackages.keys) {
                    val norm = normalizeIconHost(host)
                    if (norm.isNotEmpty() && readCachedIconDataUri(norm, allowAppLookup = false) == null) {
                        val bytes = appIconFor(norm)
                        if (bytes != null && bytes.isNotEmpty()) {
                            saveCachedIconBytes(norm, bytes, "png")
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun readCachedIconDataUri(host: String, allowAppLookup: Boolean = true): String? {
        val norm = normalizeIconHost(host)
        if (norm.isEmpty()) return null
        val stripped = norm.removePrefix("www.")
        val withWww = "www.$stripped"
        val variants = linkedSetOf(norm, stripped, withWww)

        for (v in variants) {
            memIconCache[v]?.let { return it }
        }
        val iconDir = File(filesDir, "homeicons")
        if (iconDir.isDirectory) {
            for (v in variants) {
                val key = safeIconFileKey(v)
                val svgFile = File(iconDir, "$key.svg")
                if (svgFile.exists() && svgFile.length() > 0L) {
                    val uri = dataUri(svgFile.readBytes(), "svg")
                    memIconCache[v] = uri
                    memIconCache[norm] = uri
                    return uri
                }
                val pngFile = File(iconDir, "$key.png")
                if (pngFile.exists() && pngFile.length() > 0L) {
                    val uri = dataUri(pngFile.readBytes(), "png")
                    memIconCache[v] = uri
                    memIconCache[norm] = uri
                    return uri
                }
            }
        }
        if (allowAppLookup) {
            val fromApp = appIconFor(norm)
            if (fromApp != null && fromApp.isNotEmpty()) {
                return saveCachedIconBytes(norm, fromApp, "png")
            }
        }
        return null
    }

    private fun saveCachedIconBytes(host: String, bytes: ByteArray, ext: String): String {
        val norm = normalizeIconHost(host)
        val uri = dataUri(bytes, ext)
        if (norm.isEmpty()) return uri
        if (!incognitoMode) {
            try {
                val iconDir = File(filesDir, "homeicons")
                if (!iconDir.exists()) iconDir.mkdirs()
                val key = safeIconFileKey(norm)
                val targetFile = File(iconDir, "$key.$ext")
                val otherExt = if (ext == "svg") "png" else "svg"
                val otherFile = File(iconDir, "$key.$otherExt")
                if (otherFile.exists()) otherFile.delete()
                targetFile.writeBytes(bytes)
            } catch (_: Exception) {}
        }
        memIconCache[norm] = uri
        return uri
    }

    // ---- v127: home-page icons + shortcuts -------------------------------
    inner class HomeBridge {
        @JavascriptInterface
        fun getTiles(): String = try { prefs.getString("home_tiles", "") ?: "" } catch (_: Exception) { "" }
        @JavascriptInterface
        fun setTiles(json: String) { try { prefs.edit().putString("home_tiles", json).commit() } catch (_: Exception) {} }
        @JavascriptInterface
        fun wantIcons(hostsJson: String) {
            val targets = parseIconTargetsJson(hostsJson)
            if (targets.isNotEmpty()) {
                fetchHomeIconTargets(targets)
            } else {
                fetchHomeIcons(getHostsFromSavedShortcuts())
            }
        }
        @JavascriptInterface
        fun refreshIcon(urlOrHost: String) {
            val norm = normalizeIconHost(urlOrHost)
            if (norm.isEmpty()) return
            memIconCache.remove(norm)
            try {
                val iconDir = File(filesDir, "homeicons")
                val key = safeIconFileKey(norm)
                File(iconDir, "$key.png").delete()
                File(iconDir, "$key.svg").delete()
            } catch (_: Exception) {}
            val fullUrl = urlOrHost.trim().takeIf {
                it.startsWith("http://", true) || it.startsWith("https://", true)
            }
            fetchHomeIconTargets(listOf(IconFetchTarget(norm, fullUrl)))
        }
        @JavascriptInterface
        fun getIconsForHosts(hostsJson: String): String {
            return try {
                val out = org.json.JSONObject()
                val reqHosts = LinkedHashSet<String>()
                try {
                    val arr = org.json.JSONArray(hostsJson)
                    for (i in 0 until arr.length()) {
                        val h = normalizeIconHost(arr.optString(i))
                        if (h.isNotEmpty()) reqHosts.add(h)
                    }
                } catch (_: Exception) {}
                if (reqHosts.isEmpty()) {
                    for (h in getHostsFromSavedShortcuts()) {
                        val norm = normalizeIconHost(h)
                        if (norm.isNotEmpty()) reqHosts.add(norm)
                    }
                }
                for (h in reqHosts) {
                    val uri = readCachedIconDataUri(h, allowAppLookup = true)
                    if (uri != null) out.put(h, uri)
                }
                out.toString()
            } catch (_: Exception) { "{}" }
        }
        @JavascriptInterface
        fun getIcons(): String = getIconsForHosts("[]")
        @JavascriptInterface
        fun openAccountChooser() {
            runOnUiThread {
                // v161: THE ACCOUNT BUTTON, DONE PROPERLY.
                //
                // Before this, tapping showed the note AND launched Google's
                // sign-in page at the same time - so you got told there was no
                // account and then thrown at Google anyway.
                //
                // Now it is one question, asked fresh every single time you tap:
                // is there a Google session on this device?
                //
                //   NO  -> show the note. Every time you tap. Launch NOTHING.
                //   YES -> open Google's own account switcher.
                //
                // "Is there a session" is read from Google's OWN cookies, which
                // the browser already holds to keep you signed in. That is the
                // browser reading its own storage - the same thing it does on
                // every request. Nothing is read from Google's pages, no script
                // is injected into them, and nothing about the account leaves
                // the device.
                //
                // Because it is asked fresh each tap, there is no flag to go
                // stale: sign into any Google site in the browser and the very
                // next tap opens the switcher. Nothing to save, nothing to set.
                val hasGoogleAccount = try {
                    val c = CookieManager.getInstance()
                        .getCookie("https://accounts.google.com")
                    c != null && (c.contains("SID=") || c.contains("HSID=") ||
                        c.contains("SSID=") || c.contains("APISID="))
                } catch (_: Exception) { false }

                if (!hasGoogleAccount) {
                    try {
                        Toast.makeText(
                            this@MainActivity,
                            "No Google account yet. Sign in on any Google page in this browser " +
                                "and this button will open Google's account switcher.",
                            Toast.LENGTH_LONG
                        ).show()
                    } catch (_: Exception) {}
                    return@runOnUiThread
                }

                accountChooserActive = true
                accountFlowAt = System.currentTimeMillis()
                // v142: open Google's ACCOUNT SWITCHER. If the device has no
                // account, Google itself shows the sign-in page.
                //
                // The return target is where the user actually was:
                //   - on a real page  -> that page, so Google comes back to it
                //   - on the home screen -> Google's home, and we then bring
                //     them the rest of the way ourselves, because the home
                //     screen is a local file Google cannot return to.
                val here = try { webView.url } catch (_: Exception) { null }
                val onRealPage = here != null &&
                    (here.startsWith("http://") || here.startsWith("https://"))
                accountReturnHome = !onRealPage
                val back = if (onRealPage) here!! else "https://www.google.com/"
                loadInput(
                    "https://accounts.google.com/AccountChooser?continue=" + Uri.encode(back)
                )
            }
        }

        @JavascriptInterface
        fun openQrScanner() {
            runOnUiThread {
                startQrScan()
            }
        }

        @JavascriptInterface
        fun sendToPC() {
            runOnUiThread {
                if (!fromHomePage()) return@runOnUiThread
                deviceConnectController.showDeviceHub(fromMenu = true)
            }
        }

        @JavascriptInterface
        fun isIncognito(): Boolean = incognitoMode

        @JavascriptInterface
        fun setIncognitoMode(enabled: Boolean) {
            runOnUiThread {
                if (!fromHomePage()) return@runOnUiThread
                this@MainActivity.setIncognitoMode(enabled)
            }
        }

        @JavascriptInterface
        fun openLocalDeviceTransfer() {
            runOnUiThread {
                if (!fromHomePage()) return@runOnUiThread
                this@MainActivity.openLocalDeviceTransferDialog()
            }
        }

        // ---- v166: the home page drives the real browser state -----------
        // Tabs and bookmarks used to exist twice - once in the app, once in
        // the page's localStorage - so the two screens disagreed. These
        // methods make the app's copy the only copy.

        @JavascriptInterface
        fun openNewTab() {
            runOnUiThread {
                if (!fromHomePage()) return@runOnUiThread
                newTab()
            }
        }

        @JavascriptInterface
        fun switchToTabAt(index: Int) {
            runOnUiThread {
                if (!fromHomePage()) return@runOnUiThread
                switchToTab(index)
            }
        }

        @JavascriptInterface
        fun closeTabAt(index: Int) {
            runOnUiThread {
                if (!fromHomePage()) return@runOnUiThread
                closeTab(index)
            }
        }

        @JavascriptInterface
        fun closeAllTabs() {
            runOnUiThread {
                if (!fromHomePage()) return@runOnUiThread
                closeAllTabsNow()
            }
        }

        @JavascriptInterface
        fun setTabSwitcherOpen(open: Boolean) {
            switcherModalOpen = open
        }

        // Called when the tab screen opens: capture the CURRENT tab first so
        // its card shows what is actually on screen (the home tab included).
        // The page's own tab button calls this BEFORE it shows the tab screen.
        // When the empty home tab is on screen we take its real picture first,
        // then tell the page it may open - otherwise the screenshot would
        // contain the tab screen itself.
        @JavascriptInterface
        fun captureBeforeTabs() {
            runOnUiThread {
                if (!fromHomePage()) return@runOnUiThread
                val ready = {
                    webView.evaluateJavascript(
                        "try{ var f=window.__phTabsReady; window.__phTabsReady=null; if(f) f(); }catch(e){}",
                        null
                    )
                }
                if (isHomeScreenCapturable(activeTab)) {
                    captureCurrentTabThumbnailAsync(activeTab) {
                        renderTabs()
                        ready()
                    }
                } else {
                    renderTabs()
                    ready()
                }
            }
        }

        @JavascriptInterface
        fun refreshTabPreviews() {
            runOnUiThread {
                if (!fromHomePage()) return@runOnUiThread
                captureCurrentTabThumbnailAsync { renderTabs() }
                renderTabs()
            }
        }

        @JavascriptInterface
        fun getBookmarks(): String = try {
            val arr = org.json.JSONArray()
            for (b in bookmarks) {
                arr.put(org.json.JSONObject().apply {
                    put("title", b.title)
                    put("url", b.url)
                })
            }
            arr.toString()
        } catch (_: Exception) { "[]" }

        @JavascriptInterface
        fun addBookmarkFromPage(url: String?, title: String?) {
            if (!fromHomePage()) return
            runOnUiThread { addBookmarkFromHome(url ?: "", title ?: "") }
        }

        @JavascriptInterface
        fun deleteBookmarkByUrl(url: String?) {
            if (!fromHomePage()) return
            val u = url ?: return
            runOnUiThread {
                val idx = bookmarks.indexOfFirst { it.url == u }
                if (idx >= 0) {
                    val removed = bookmarks.removeAt(idx)
                    saveBookmarks()
                    pendingBookmarkUndo = removed
                    pendingBookmarkUndoIndex = idx
                    presentActionBar("\"${removed.title.ifBlank { "Bookmark" }}\" closed", "UNDO", 5) {
                        val back = pendingBookmarkUndo
                        if (back != null) {
                            val at = pendingBookmarkUndoIndex.coerceIn(0, bookmarks.size)
                            bookmarks.add(at, back)
                            saveBookmarks()
                            pendingBookmarkUndo = null
                            pendingBookmarkUndoIndex = -1
                        }
                    }
                }
            }
        }

        @JavascriptInterface
        fun restoreBookmark(url: String?, title: String?) {
            if (!fromHomePage()) return
            runOnUiThread { addBookmarkFromHome(url ?: "", title ?: "") }
        }

        @JavascriptInterface
        fun clearBookmarks() {
            if (!fromHomePage()) return
            runOnUiThread {
                bookmarks.clear()
                saveBookmarks()
            }
        }

        // v167: the page's overlay was dismissed - put the website back.
        @JavascriptInterface
        fun overlayClosed() {
            if (!fromHomePage()) return
            runOnUiThread { returnFromHomeOverlay() }
        }

        @JavascriptInterface
        fun getTheme(): String = try {
            when (themeMode.lowercase()) {
                "classic" -> "classic"
                "super_glass" -> "super_glass"
                "glass" -> "glass"
                "light" -> "light"
                "dark" -> "dark"
                else -> if (isDarkNow()) "dark" else "light"
            }
        } catch (_: Exception) { "dark" }

        @JavascriptInterface
        fun openWeather() {
            runOnUiThread {
                if (!fromHomePage()) return@runOnUiThread
                this@MainActivity.openWeatherStudio()
            }
        }

        @JavascriptInterface
        fun getWeatherSummaryJson(): String {
            return try {
                buildWeatherSummaryJson()
            } catch (_: Exception) {
                ""
            }
        }

        @JavascriptInterface
        fun startVoiceSearch(languageTag: String?) {
            if (!fromHomePage()) return
            runOnUiThread {
                getOrCreateHomeVoiceManager().start(languageTag)
            }
        }

        @JavascriptInterface
        fun stopVoiceSearch() {
            if (!fromHomePage()) return
            runOnUiThread {
                homeVoiceManager?.stop()
            }
        }

        @JavascriptInterface
        fun getLocalPlayerStateJson(): String {
            if (!fromHomePage()) return ""
            return try {
                buildLocalMusicStateJson()
            } catch (_: Exception) {
                ""
            }
        }

        @JavascriptInterface
        fun toggleLocalMusic() {
            if (!fromHomePage()) return
            runOnUiThread {
                if (isLocalMusicSessionActive()) {
                    handleMediaToggle()
                }
            }
        }

        @JavascriptInterface
        fun rewindLocalMusic() {
            if (!fromHomePage()) return
            runOnUiThread {
                if (isLocalMusicSessionActive()) {
                    seekLocalMusicTo(musicPosMs - 10_000L)
                }
            }
        }

        @JavascriptInterface
        fun forwardLocalMusic() {
            if (!fromHomePage()) return
            runOnUiThread {
                if (isLocalMusicSessionActive()) {
                    seekLocalMusicTo(musicPosMs + 10_000L)
                }
            }
        }

        @JavascriptInterface
        fun seekLocalMusic(posMs: Long) {
            if (!fromHomePage()) return
            runOnUiThread {
                if (isLocalMusicSessionActive()) {
                    seekLocalMusicTo(posMs)
                }
            }
        }

        @JavascriptInterface
        fun stopLocalMusic() {
            if (!fromHomePage()) return
            runOnUiThread {
                if (isLocalMusicSessionActive()) {
                    musicStop()
                }
            }
        }

        @JavascriptInterface
        fun cycleLocalMusicSpeed() {
            if (!fromHomePage()) return
            runOnUiThread {
                if (isLocalMusicSessionActive()) {
                    cycleLocalMusicSpeedFromHome()
                }
            }
        }

        @JavascriptInterface
        fun openLocalMusicVisualizer() {
            if (!fromHomePage()) return
            runOnUiThread {
                openLocalMusicVisualizerFromHome()
            }
        }

        @JavascriptInterface
        fun openLocalMusicMenu() {
            if (!fromHomePage()) return
            runOnUiThread {
                showMusic(fromMenu = false)
            }
        }

        @JavascriptInterface
        fun openSplitCompare(rawQuery: String?, primaryEngineId: String?, secondaryEngineId: String?) {
            runOnUiThread {
                if (!fromHomePage()) return@runOnUiThread
                val plan = SearchCompareHelper.buildComparePlan(
                    rawQuery = rawQuery,
                    primaryId = primaryEngineId,
                    secondaryId = secondaryEngineId
                )
                if (plan == null) {
                    Toast.makeText(applicationContext, "Enter a question to compare", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                pendingHomeOverlay = null
                overlayShowing = false
                loadInput(plan.primaryUrl)
                splitPreviewController.open(
                    rawUrl = plan.secondaryUrl,
                    customLabel = "${plan.secondaryEngine.name} · ${plan.query}"
                )
                webView.post {
                    if (!isFinishing && splitPreviewController.isOpen) {
                        splitPreviewController.syncLayout()
                    }
                }
            }
        }

        @JavascriptInterface
        fun triggerHaptic(kind: String?) {
            if (!fromHomePage()) return
            webView.post { AppleMotion.hapticByKind(webView, kind) }
        }
    }

    private fun getOrCreateHomeVoiceManager(): ParthaVoiceInputManager {
        homeVoiceManager?.let { return it }
        val voiceScope = homeVoiceScope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO).also {
            homeVoiceScope = it
        }
        return ParthaVoiceInputManager(
            context = this,
            scope = voiceScope,
            onRequestPermission = { callback ->
                runOnUiThread {
                    if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        callback(true)
                    } else {
                        pendingVoiceAudioCallback = callback
                        requestPermissions(
                            arrayOf(android.Manifest.permission.RECORD_AUDIO),
                            reqVoiceAudioPermission
                        )
                    }
                }
            },
            onTranscribeAudioFallback = { _ ->
                Result.failure(IllegalStateException("Cloud speech transcription disabled."))
            },
            onStateChanged = { state, detail ->
                if (::webView.isInitialized) {
                    val js = "window.__homeVoiceState && window.__homeVoiceState(${org.json.JSONObject.quote(state)}, ${org.json.JSONObject.quote(detail)});"
                    webView.post { try { webView.evaluateJavascript(js, null) } catch (_: Exception) {} }
                }
            },
            onTranscript = { text, isFinal ->
                if (::webView.isInitialized) {
                    val js = "window.__homeVoiceTranscript && window.__homeVoiceTranscript(${org.json.JSONObject.quote(text)}, $isFinal);"
                    webView.post { try { webView.evaluateJavascript(js, null) } catch (_: Exception) {} }
                }
            },
            onLevelChanged = { level ->
                if (::webView.isInitialized) {
                    val clamped = level.coerceIn(0f, 1f)
                    val js = "window.__homeVoiceLevel && window.__homeVoiceLevel($clamped);"
                    webView.post { try { webView.evaluateJavascript(js, null) } catch (_: Exception) {} }
                }
            }
        ).also {
            homeVoiceManager = it
        }
    }

    inner class TermsBridge {
        @JavascriptInterface
        fun acceptTerms() {
            runOnUiThread {
                onTermsAccepted()
            }
        }

        @JavascriptInterface
        fun triggerHaptic(kind: String?) {
            webView.post {
                val url = try { webView.url } catch (_: Exception) { null }
                if (url != null && url.contains("android_asset/terms.html")) {
                    AppleMotion.hapticByKind(webView, kind)
                }
            }
        }
    }

    private fun isTermsAccepted(): Boolean {
        return getSharedPreferences("pulse_horizon", MODE_PRIVATE).getBoolean("terms_accepted", false)
    }

    private fun onTermsAccepted() {
        try { if (::webView.isInitialized) AppleMotion.hapticConfirm(webView) } catch (_: Exception) {}
        val firstRunPrefs = getSharedPreferences("pulse_horizon", MODE_PRIVATE)
        firstRunPrefs.edit().putBoolean("terms_accepted", true).apply()

        // Request permissions after user has read & agreed to the terms
        checkRequiredPermissions()

        // Navigate to home screen
        if (tabs.isNotEmpty()) {
            tabs[activeTab.coerceIn(0, tabs.size - 1)] = TabRecord(homeUrl, "New tab", false, autoHideBar)
        } else {
            tabs.add(TabRecord(homeUrl, "New tab", false, autoHideBar))
            activeTab = 0
        }
        renderTabs()
        webView.loadUrl(homeUrl)
    }

    private fun getHostsFromSavedShortcuts(): List<String> {
        val hosts = ArrayList<String>()
        fun addHost(raw: String?) {
            if (raw.isNullOrBlank()) return
            val trimmed = raw.trim()
            val uriStr = if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) "https://$trimmed" else trimmed
            try {
                val host = Uri.parse(uriStr).host?.lowercase()?.trim()
                if (!host.isNullOrBlank() && !hosts.contains(host)) hosts.add(host)
            } catch (_: Exception) {}
        }

        try {
            val rawTiles = prefs.getString("home_tiles", "") ?: ""
            if (rawTiles.isNotEmpty()) {
                val obj = org.json.JSONObject(rawTiles)
                val tiles = obj.optJSONArray("tiles")
                if (tiles != null) {
                    for (i in 0 until tiles.length()) {
                        val tile = tiles.optJSONObject(i) ?: continue
                        if (tile.optBoolean("folder", false)) {
                            val apps = tile.optJSONArray("apps")
                            if (apps != null) {
                                for (j in 0 until apps.length()) {
                                    val a = apps.optJSONObject(j) ?: continue
                                    addHost(a.optString("url"))
                                }
                            }
                        } else {
                            addHost(tile.optString("url"))
                        }
                    }
                }
            }
        } catch (_: Exception) {}

        if (hosts.isEmpty()) {
            val defaultHosts = listOf(
                "www.google.com", "maps.google.com", "meet.google.com", "photos.google.com",
                "mail.google.com", "calendar.google.com", "www.youtube.com", "drive.google.com"
            )
            for (h in defaultHosts) if (!hosts.contains(h)) hosts.add(h)
        }
        return hosts
    }

    private val appIconPackages = mapOf(
        "www.google.com"      to "com.google.android.googlequicksearchbox",
        "google.com"          to "com.google.android.googlequicksearchbox",
        "maps.google.com"     to "com.google.android.apps.maps",
        "meet.google.com"     to "com.google.android.apps.tachyon",
        "photos.google.com"   to "com.google.android.apps.photos",
        "mail.google.com"     to "com.google.android.gm",
        "calendar.google.com" to "com.google.android.calendar",
        "www.youtube.com"     to "com.google.android.youtube",
        "youtube.com"         to "com.google.android.youtube",
        "m.youtube.com"       to "com.google.android.youtube",
        "drive.google.com"    to "com.google.android.apps.docs"
    )

    private fun parseIconTargetsJson(rawJson: String?): List<IconFetchTarget> {
        val out = ArrayList<IconFetchTarget>()
        val seen = HashSet<String>()
        if (rawJson.isNullOrBlank() || rawJson == "null" || rawJson == "[]") return out
        try {
            val arr = org.json.JSONArray(rawJson)
            for (i in 0 until arr.length()) {
                val elem = arr.opt(i)
                if (elem is org.json.JSONObject) {
                    val urlStr = elem.optString("url").trim().takeIf { it.isNotEmpty() }
                    val host = normalizeIconHost(elem.optString("host").ifBlank { urlStr })
                    if (host.isNotEmpty() && seen.add(host)) {
                        out.add(IconFetchTarget(host, urlStr))
                    }
                } else {
                    val s = elem?.toString()?.trim().orEmpty()
                    val host = normalizeIconHost(s)
                    val fullUrl = s.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
                    if (host.isNotEmpty() && seen.add(host)) {
                        out.add(IconFetchTarget(host, fullUrl))
                    }
                }
            }
        } catch (_: Exception) {}
        return out
    }

    private fun injectHomeIcons() {
        try {
            webView.evaluateJavascript("(typeof phShortcutTargets === 'function' ? phShortcutTargets() : (typeof phHosts === 'function' ? phHosts() : ''))") { res ->
                try {
                    val inner = if (res != null && res.startsWith("\"")) org.json.JSONTokener(res).nextValue() as String else (res ?: "")
                    val targets = parseIconTargetsJson(inner)
                    if (targets.isEmpty()) {
                        fetchHomeIcons(getHostsFromSavedShortcuts())
                    } else {
                        fetchHomeIconTargets(targets)
                    }
                } catch (_: Exception) {
                    fetchHomeIcons(getHostsFromSavedShortcuts())
                }
            }
        } catch (_: Exception) {
            fetchHomeIcons(getHostsFromSavedShortcuts())
        }
    }

    private fun fetchHomeIcons(hosts: List<String>) {
        val targets = hosts.mapNotNull { raw ->
            val h = normalizeIconHost(raw)
            if (h.isEmpty()) null
            else IconFetchTarget(h, raw.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) })
        }
        fetchHomeIconTargets(targets)
    }

    private fun fetchHomeIconTargets(targetsInput: List<IconFetchTarget>) {
        val targets = if (targetsInput.isEmpty()) {
            getHostsFromSavedShortcuts().map { IconFetchTarget(normalizeIconHost(it), null) }.filter { it.host.isNotEmpty() }
        } else {
            targetsInput
        }
        if (targets.isEmpty()) return

        iconFetchExecutor.execute {
            try {
                val immediateMap = LinkedHashMap<String, String>()
                val missing = ArrayList<IconFetchTarget>()
                for (t in targets) {
                    val cachedUri = readCachedIconDataUri(t.host, allowAppLookup = true)
                    if (cachedUri != null) {
                        immediateMap[t.host] = cachedUri
                    } else {
                        missing.add(t)
                    }
                }
                if (immediateMap.isNotEmpty()) {
                    val json = org.json.JSONObject(immediateMap as Map<*, *>).toString()
                    webView.post {
                        try {
                            if (webView.url?.contains("android_asset/home.html") == true) {
                                webView.evaluateJavascript("window.phSetIcons && phSetIcons($json);", null)
                            }
                        } catch (_: Exception) {}
                    }
                }
                for (t in missing) {
                    if (!inFlightIconHosts.add(t.host)) continue
                    iconFetchExecutor.execute {
                        try {
                            val fetched = fetchFaviconData(t.host, t.fullUrl)
                            if (fetched != null && fetched.first.isNotEmpty()) {
                                val uri = saveCachedIconBytes(t.host, fetched.first, fetched.second)
                                webView.post {
                                    try {
                                        if (webView.url?.contains("android_asset/home.html") == true) {
                                            webView.evaluateJavascript(
                                                "window.phOneIcon && phOneIcon(${org.json.JSONObject.quote(t.host)},${org.json.JSONObject.quote(uri)});",
                                                null
                                            )
                                        }
                                    } catch (_: Exception) {}
                                }
                            }
                        } catch (_: Exception) {
                        } finally {
                            inFlightIconHosts.remove(t.host)
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun dataUri(bytes: ByteArray, ext: String = "png"): String {
        val mime = if (ext.equals("svg", ignoreCase = true)) "image/svg+xml" else "image/png"
        return "data:$mime;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun appIconFor(host: String): ByteArray? {
        val norm = normalizeIconHost(host)
        if (norm.isEmpty()) return null
        val stripped = norm.removePrefix("www.")
        val pkg = appIconPackages[norm]
            ?: appIconPackages[stripped]
            ?: appIconPackages["www.$stripped"]
            ?: return null
        return try {
            val d = packageManager.getApplicationIcon(pkg)
            val size = 128
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, size, size); d.draw(Canvas(bmp))
            val bos = java.io.ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 100, bos); bmp.recycle()
            bos.toByteArray()
        } catch (_: Exception) { null }
    }

    private var lastFavReason = ""

    private fun decodeDataIconUri(rawUri: String): Pair<ByteArray, String>? {
        val trimmed = rawUri.trim()
        if (!trimmed.startsWith("data:", ignoreCase = true)) return null
        val comma = trimmed.indexOf(',')
        if (comma <= 5 || comma >= trimmed.length - 1) return null
        val meta = trimmed.substring(5, comma).lowercase()
        val payload = trimmed.substring(comma + 1)
        val bytes = try {
            if (meta.contains(";base64")) {
                Base64.decode(payload, Base64.DEFAULT)
            } else {
                Uri.decode(payload).toByteArray(Charsets.UTF_8)
            }
        } catch (_: Exception) { return null }
        return decodeIconBytes(bytes, meta.substringBefore(';'), null)
    }

    private fun decodeIconBytes(raw: ByteArray, contentType: String?, sourceUrl: String?): Pair<ByteArray, String>? {
        if (raw.isEmpty() || raw.size > 450_000) return null
        val ct = contentType?.lowercase().orEmpty()
        val urlLower = sourceUrl?.lowercase().orEmpty()
        val prefix = try {
            String(raw, 0, raw.size.coerceAtMost(512), Charsets.UTF_8).trimStart().lowercase()
        } catch (_: Exception) { "" }

        if (ct.contains("svg") || urlLower.substringBefore('?').endsWith(".svg") ||
            prefix.startsWith("<svg") || (prefix.startsWith("<?xml") && prefix.contains("<svg"))
        ) {
            if (prefix.contains("<svg") || raw.size > 20) {
                return Pair(raw, "svg")
            }
            return null
        }

        var bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size)
        if (bmp == null) {
            // Some multi-resolution .ico files wrap a PNG frame; extract embedded PNG if present
            val pngSig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
            outer@ for (i in 0..(raw.size - pngSig.size)) {
                for (j in pngSig.indices) {
                    if (raw[i + j] != pngSig[j]) continue@outer
                }
                bmp = BitmapFactory.decodeByteArray(raw, i, raw.size - i)
                if (bmp != null) break
            }
        }
        if (bmp == null) return null

        val maxDim = 192
        val outBmp = if (bmp.width > maxDim || bmp.height > maxDim) {
            val scale = maxDim.toFloat() / maxOf(bmp.width, bmp.height).toFloat()
            val nw = (bmp.width * scale).toInt().coerceAtLeast(1)
            val nh = (bmp.height * scale).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bmp, nw, nh, true).also {
                if (it !== bmp) bmp.recycle()
            }
        } else {
            bmp
        }
        val bos = java.io.ByteArrayOutputStream()
        outBmp.compress(Bitmap.CompressFormat.PNG, 100, bos)
        outBmp.recycle()
        val pngBytes = bos.toByteArray()
        return if (pngBytes.isNotEmpty()) Pair(pngBytes, "png") else null
    }

    private fun fetchUrlBytes(
        urlStr: String,
        sendSiteCookiesForHost: String?,
        acceptHeader: String,
        maxBytes: Int
    ): Triple<ByteArray, String?, String>? {
        return try {
            val conn = URL(urlStr).openConnection() as HttpURLConnection
            conn.connectTimeout = 3500
            conn.readTimeout = 4000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("Accept", acceptHeader)
            if (sendSiteCookiesForHost != null) {
                try {
                    val reqHost = URL(urlStr).host?.lowercase().orEmpty()
                    if (reqHost == sendSiteCookiesForHost || reqHost.endsWith(".$sendSiteCookiesForHost") ||
                        sendSiteCookiesForHost.endsWith(".$reqHost")
                    ) {
                        val cookies = CookieManager.getInstance().getCookie(urlStr)
                        if (!cookies.isNullOrEmpty()) conn.setRequestProperty("Cookie", cookies)
                    }
                } catch (_: Exception) {}
            }
            conn.setRequestProperty(
                "User-Agent",
                if (defaultUserAgent.isNotEmpty()) defaultUserAgent
                else "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Mobile Safari/537.36"
            )
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                return null
            }
            val ct = conn.contentType
            val finalUrl = conn.url?.toString() ?: urlStr
            val buf = java.io.ByteArrayOutputStream()
            val tmp = ByteArray(8192)
            conn.inputStream.use { input ->
                var total = 0
                while (total < maxBytes) {
                    val n = input.read(tmp, 0, minOf(tmp.size, maxBytes - total))
                    if (n <= 0) break
                    buf.write(tmp, 0, n)
                    total += n
                }
            }
            conn.disconnect()
            Triple(buf.toByteArray(), ct, finalUrl)
        } catch (_: Exception) {
            null
        }
    }

    private fun extractHtmlAttr(tag: String, attrName: String): String? {
        val m = java.util.regex.Pattern.compile(
            """\b$attrName\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+))""",
            java.util.regex.Pattern.CASE_INSENSITIVE
        ).matcher(tag)
        if (!m.find()) return null
        return (m.group(1) ?: m.group(2) ?: m.group(3))?.trim()
    }

    private fun fetchFaviconData(host: String, fullUrl: String? = null): Pair<ByteArray, String>? {
        val normHost = normalizeIconHost(host)
        if (normHost.isEmpty()) return null

        val candidateIconUrls = ArrayList<String>()
        var manifestUrl: String? = null
        var ogImageUrl: String? = null

        val pageTarget = fullUrl?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
            ?: "https://$normHost/"
        val htmlRes = fetchUrlBytes(
            pageTarget,
            normHost,
            "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8",
            220_000
        )
        if (htmlRes != null) {
            val contentType = htmlRes.second?.lowercase().orEmpty()
            val basePageUrl = htmlRes.third
            if (contentType.contains("html") || contentType.isEmpty()) {
                val html = String(htmlRes.first, Charsets.UTF_8)
                val headEnd = html.indexOf("</head>", ignoreCase = true)
                val scanHtml = if (headEnd > 0) html.substring(0, minOf(headEnd + 8, html.length)) else html.take(120_000)

                val scoredLinks = ArrayList<Pair<Int, String>>()
                val linkMatcher = java.util.regex.Pattern.compile(
                    "<link\\b[^>]*>",
                    java.util.regex.Pattern.CASE_INSENSITIVE
                ).matcher(scanHtml)
                while (linkMatcher.find()) {
                    val tag = linkMatcher.group()
                    val rel = extractHtmlAttr(tag, "rel")?.lowercase().orEmpty()
                    val href = extractHtmlAttr(tag, "href")?.takeIf { it.isNotEmpty() } ?: continue
                    val resolved = if (href.startsWith("data:", true)) href else try {
                        URL(URL(basePageUrl), href).toString()
                    } catch (_: Exception) { continue }

                    if (rel.contains("manifest") && manifestUrl == null) {
                        manifestUrl = resolved
                        continue
                    }
                    if (rel.contains("apple-touch-icon") || rel.split(Regex("\\s+")).any { it == "icon" } ||
                        rel.contains("shortcut icon") || rel.contains("mask-icon")
                    ) {
                        var score = when {
                            rel.contains("apple-touch-icon") -> 100
                            href.endsWith(".svg", true) || extractHtmlAttr(tag, "type")?.contains("svg", true) == true -> 90
                            rel.contains("icon") -> 75
                            else -> 50
                        }
                        val sizes = extractHtmlAttr(tag, "sizes")?.lowercase().orEmpty()
                        val sizeMatch = Regex("(\\d+)x\\d+").find(sizes)?.groupValues?.get(1)?.toIntOrNull()
                        if (sizeMatch != null) score += sizeMatch.coerceAtMost(256) / 4
                        scoredLinks.add(Pair(score, resolved))
                    }
                }
                scoredLinks.sortByDescending { it.first }
                for (pair in scoredLinks) {
                    if (!candidateIconUrls.contains(pair.second)) candidateIconUrls.add(pair.second)
                }

                val metaMatcher = java.util.regex.Pattern.compile(
                    "<meta\\b[^>]*>",
                    java.util.regex.Pattern.CASE_INSENSITIVE
                ).matcher(scanHtml)
                while (metaMatcher.find() && ogImageUrl == null) {
                    val tag = metaMatcher.group()
                    val prop = (extractHtmlAttr(tag, "property") ?: extractHtmlAttr(tag, "name"))?.lowercase().orEmpty()
                    if (prop == "og:image" || prop == "twitter:image") {
                        val content = extractHtmlAttr(tag, "content")?.takeIf { it.isNotEmpty() } ?: continue
                        ogImageUrl = try { URL(URL(basePageUrl), content).toString() } catch (_: Exception) { null }
                    }
                }
            }
        }

        // Direct common paths on host (catches Vite /favicon.svg & PWA sites cleanly)
        val directPaths = listOf(
            "https://$normHost/apple-touch-icon.png",
            "https://$normHost/favicon.svg",
            "https://$normHost/favicon.png",
            "https://$normHost/favicon.ico"
        )
        for (dp in directPaths) {
            if (!candidateIconUrls.contains(dp)) candidateIconUrls.add(dp)
        }

        for (candidate in candidateIconUrls) {
            if (candidate.startsWith("data:", true)) {
                decodeDataIconUri(candidate)?.let { return it }
                continue
            }
            val res = fetchUrlBytes(
                candidate,
                normHost,
                "image/svg+xml,image/png,image/webp,image/x-icon,image/*;q=0.8",
                450_000
            ) ?: continue
            decodeIconBytes(res.first, res.second, res.third)?.let { return it }
        }

        if (manifestUrl != null) {
            val manRes = fetchUrlBytes(manifestUrl, normHost, "application/manifest+json,application/json,*/*;q=0.8", 80_000)
            if (manRes != null && manRes.first.isNotEmpty()) {
                try {
                    val json = org.json.JSONObject(String(manRes.first, Charsets.UTF_8))
                    val icons = json.optJSONArray("icons")
                    if (icons != null) {
                        val manList = ArrayList<Pair<Int, String>>()
                        for (i in 0 until icons.length()) {
                            val obj = icons.optJSONObject(i) ?: continue
                            val src = obj.optString("src").trim().takeIf { it.isNotEmpty() } ?: continue
                            val resolved = try { URL(URL(manRes.third), src).toString() } catch (_: Exception) { continue }
                            val sz = Regex("(\\d+)x\\d+").find(obj.optString("sizes"))?.groupValues?.get(1)?.toIntOrNull() ?: 64
                            manList.add(Pair(sz, resolved))
                        }
                        manList.sortByDescending { it.first }
                        for (pair in manList) {
                            val res = fetchUrlBytes(pair.second, normHost, "image/png,image/svg+xml,image/*;q=0.8", 450_000) ?: continue
                            decodeIconBytes(res.first, res.second, res.third)?.let { return it }
                        }
                    }
                } catch (_: Exception) {}
            }
        }

        if (ogImageUrl != null) {
            val ogRes = fetchUrlBytes(ogImageUrl, normHost, "image/png,image/jpeg,image/webp,image/*;q=0.8", 450_000)
            if (ogRes != null) {
                decodeIconBytes(ogRes.first, ogRes.second, ogRes.third)?.let { return it }
            }
        }

        val fallbacks = listOf(
            "https://www.google.com/s2/favicons?sz=128&domain=$normHost",
            "https://t3.gstatic.com/faviconV2?client=SOCIAL&type=FAVICON&fallback_opts=TYPE,SIZE,URL&url=https://$normHost&size=128",
            "https://icons.duckduckgo.com/ip3/$normHost.ico"
        )
        for (fb in fallbacks) {
            val res = fetchUrlBytes(fb, null, "image/png,image/jpeg,image/*;q=0.8", 400_000) ?: continue
            decodeIconBytes(res.first, res.second, res.third)?.let { return it }
        }
        lastFavReason = "no source"
        return null
    }

    inner class BlobDownloadBridge {
        @JavascriptInterface
        fun processBlobChunk(base64Chunk: String, mimeType: String, offset: Long, totalSize: Long) {
            handleBlobChunk(base64Chunk, mimeType, offset, totalSize)
        }

        @JavascriptInterface
        fun finishBlob(mimeType: String, totalSize: Long) {
            finishBlobDownload(mimeType, totalSize, null)
        }

        @JavascriptInterface
        fun finishBlobWithName(mimeType: String, totalSize: Long, suggestedName: String?) {
            finishBlobDownload(mimeType, totalSize, suggestedName)
        }

        // v22: the old blob JS failed SILENTLY (only console.error) — the
        // user saw "Downloading..." but no file ever appeared. Now the page
        // reports the real reason, and we show it (suppressing if file was just saved).
        @JavascriptInterface
        fun blobFailed(message: String) {
            runOnUiThread {
                if (System.currentTimeMillis() - lastSavedTime < 8000L) {
                    return@runOnUiThread
                }
                val friendlyMsg = if (message.contains("block", ignoreCase = true) || message.contains("not found", ignoreCase = true)) {
                    "Download could not be completed"
                } else {
                    message
                }
                Toast.makeText(this@MainActivity, "Save failed: $friendlyMsg", Toast.LENGTH_SHORT).show()
            }
        }

        // v42: every in-app path failed (e.g. AI Studio files that reject our
        // direct downloader with 403) — hand the URL to the SYSTEM download
        // manager, a completely different network stack. No loop risk: this
        // never calls back into the direct downloader.
        @JavascriptInterface
        fun systemDownload(url: String, mimeType: String) {
            runOnUiThread {
                val ua = if (isDesktopMode) desktopUserAgent else defaultUserAgent
                val err = if (url.startsWith("http"))
                    enqueueSystemDownload(url, ua, "", mimeType, allowUnnamed = true)
                else "not a downloadable link"
                if (err == null) {
                    // enqueued — system shows progress + our toast
                } else {
                    Toast.makeText(this@MainActivity, "Save failed: $err", Toast.LENGTH_LONG).show()
                }
            }
        }

        // v26: the in-page image fetch was blocked (page policy/CORS) — fall
        // back to the direct downloader with browser-style headers. Must hop
        // to the main thread: WebView methods are main-thread-only.
        @JavascriptInterface
        fun pageImageFetchFailed(url: String) {
            runOnUiThread {
                // v34: blob: URLs must NEVER go to the native HTTP downloader —
                // Java's URLConnection can't speak the blob protocol (that
                // was the "unknown protocol: blob" error). Give the URL one
                // pass through the full in-page chain (registry -> fetch ->
                // XHR -> canvas); if that has already failed too, be honest.
                if (url.startsWith("blob:")) {
                    if (blobPageRetried.add(url)) {
                        executeDownload(
                            DownloadTask(
                                url,
                                if (isDesktopMode) desktopUserAgent else defaultUserAgent,
                                "",
                                ""
                            )
                        )
                    } else {
                        Toast.makeText(
                            this@MainActivity,
                            "Save failed: unable to save image",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                } else {
                    downloadMediaDirect(url, null)
                }
            }
        }

        // v35: direct bridge from DOM extraction to avoid canvas taint and download media directly
        @JavascriptInterface
        fun saveDirectMediaFromDom(imageUrl: String, mimeType: String?) {
            runOnUiThread {
                val safeMime = if (!mimeType.isNullOrEmpty()) mimeType else if (imageUrl.contains("video")) "video/mp4" else "image/jpeg"
                if (imageUrl.startsWith("blob:")) {
                    executeDownload(
                        DownloadTask(
                            imageUrl,
                            if (isDesktopMode) desktopUserAgent else defaultUserAgent,
                            "",
                            safeMime
                        )
                    )
                } else {
                    val task = DownloadTask(imageUrl, if (isDesktopMode) desktopUserAgent else defaultUserAgent, "", safeMime)
                    downloadMediaDirect(imageUrl, task)
                }
            }
        }

        // v28: ask before saving on-screen media
        @JavascriptInterface
        fun askSaveVisibleImage(imageUrl: String) {
            runOnUiThread {
                val isVideo = imageUrl.contains(".mp4") || imageUrl.contains(".webm") || imageUrl.contains("video")
                val label = if (isVideo) "video" else "image"
                val b = AlertDialog.Builder(this@MainActivity, dialogTheme())
                    .setTitle("Save $label")
                    .setMessage("Would you like to save the $label shown on screen?")
                    .setPositiveButton("Save $label") { _, _ ->
                        if (imageUrl.startsWith("blob:")) {
                            executeDownload(
                                DownloadTask(
                                    imageUrl,
                                    if (isDesktopMode) desktopUserAgent else defaultUserAgent,
                                    "",
                                    if (isVideo) "video/mp4" else "image/png"
                                )
                            )
                        } else {
                            val task = DownloadTask(
                                imageUrl,
                                if (isDesktopMode) desktopUserAgent else defaultUserAgent,
                                "",
                                if (isVideo) "video/mp4" else "image/png"
                            )
                            downloadMediaDirect(imageUrl, task)
                        }
                    }
                    .setNegativeButton("Cancel", null)
                showStyledDialog(b)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            BrowserApp.rotateSessionToken()
            UniversalDownloadService.resetForNewSession(this)
        }
        configureAppCheck(this, intent)
        // v117: the theme is decided BEFORE anything is built, and it is
        // applied IN PLACE later - never by recreating the screen.
        themeMode = prefs.getString("theme_mode", "system") ?: "system"
        AppleType.setSystemFontMode(themeMode == "system" || GlassUiHelper.isClassic(themeMode))
        lastNightMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val darkNow = when (themeMode) {
            "dark", "glass", GlassUiHelper.THEME_SUPER_GLASS, GlassUiHelper.THEME_CLASSIC -> true
            "light" -> false
            else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        }
        setTheme(
            if (darkNow) R.style.Theme_PulseHorizon_Dark
            else R.style.Theme_PulseHorizon_Light
        )
        val pal = AppleDesignTokens.palette(this, themeMode, darkNow)
        colBg = pal.bgCanvas
        colSurface = pal.surfacePrimary
        colLine = pal.hairline
        colText = pal.textPrimary
        colDim = pal.textSecondary
        colAccent = pal.accent

        window.statusBarColor = if (GlassUiHelper.isSuperGlass(themeMode)) pal.bgCanvas else pal.surfacePrimary
        window.navigationBarColor = colBg
        // v166: the window itself painted the system default colour until the
        // first layout - the other half of the theme flash on reload.
        try { window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(colBg)) } catch (_: Exception) {}

        rootLayout = FrameLayout(this).apply {
            setBackgroundColor(colBg)
        }

        setupWindowInsets()

        topBarHost = FrameLayout(this)
        topBarBlurView = GlassUiHelper.LiveGlassBlurView(
            context = this,
            cornerRadiusDp = 22f,
            sampleScale = 0.42f,
            blurRadius = 5
        ).apply {
            visibility = View.GONE
            setSourceProvider { if (::webView.isInitialized) webView else null }
        }
        topChromeWrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val dpTop = resources.displayMetrics.density
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(colSurface)
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = (58 * dpTop).toInt()
            setPadding((6 * dpTop).toInt(), (5 * dpTop).toInt(), (6 * dpTop).toInt(), (5 * dpTop).toInt())
        }

        homeBtn = Button(this).apply {
            text = ""
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            stateListAnimator = null
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(0, 0, 0, 0)
            contentDescription = "Home"
            tag = "home_button"
            setOnClickListener {
                if (!isTermsAccepted()) {
                    AppleMotion.hapticReject(this)
                    Toast.makeText(this@MainActivity, "Please read and agree to the terms to continue", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                AppleMotion.hapticSelection(this)
                if (::urlBar.isInitialized && urlBar.hasFocus()) {
                    urlBar.clearFocus()
                }
                try {
                    val onHome = webView.url?.startsWith("file:///android_asset/") == true
                    if (!onHome) {
                        syncActiveTab()
                        newTab()
                    }
                } catch (_: Exception) {}
            }
            AppleMotion.attachFluidPress(this, pressedScale = 0.90f, pressedAlpha = 0.78f)
        }
        topBar.addView(
            homeBtn,
            LinearLayout.LayoutParams((46 * dpTop).toInt(), (48 * dpTop).toInt()).apply {
                rightMargin = (2 * dpTop).toInt()
            }
        )

        val badgeView = TextView(this).apply {
            text = "Private"
            AppleType.apply(this, AppleType.Role.CAPTION_2, bold = true)
            setSingleLine(true)
            includeFontPadding = false
            contentDescription = "Incognito Mode active"
            tag = "incognito_badge"
            gravity = Gravity.CENTER
            minimumHeight = (24 * dpTop).toInt()
            setPadding((7 * dpTop).toInt(), (2 * dpTop).toInt(), (7 * dpTop).toInt(), (2 * dpTop).toInt())
            visibility = View.GONE
            setOnClickListener {
                AppleMotion.hapticTick(this)
                AlertDialog.Builder(this@MainActivity, dialogTheme())
                    .setTitle("Incognito Mode Active")
                    .setMessage("Browsing history, cookies, and site storage are not saved to local storage.")
                    .setPositiveButton("Turn Off") { _, _ ->
                        AppleMotion.hapticTick(this@apply)
                        setIncognitoMode(false)
                    }
                    .setNegativeButton("Keep On", null)
                    .let { showStyledDialog(it) }
            }
            AppleMotion.attachFluidPress(this, pressedScale = 0.94f, pressedAlpha = 0.84f)
        }
        incognitoBadge = badgeView

        val leadingBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "Search or exit search"
            tag = "search_leading_button"
            setOnClickListener {
                AppleMotion.hapticSelection(this)
                if (::urlBar.isInitialized && urlBar.hasFocus()) {
                    exitUrlBarSearch()
                } else {
                    focusUrlBarForSearch()
                }
            }
        }
        searchLeadingBtn = leadingBtn

        urlBar = EditText(this).apply {
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
            AppleType.apply(this, AppleType.Role.CALLOUT)
            includeFontPadding = false
            gravity = Gravity.CENTER_VERTICAL
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setTextColor(colText)
            setHintTextColor(colDim)
            hint = "Search or type URL"
            tag = "url_search_input"
            setBackgroundColor(Color.TRANSPARENT)
            setPadding((2 * dpTop).toInt(), (8 * dpTop).toInt(), (4 * dpTop).toInt(), (8 * dpTop).toInt())
            setSelectAllOnFocus(true)

            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    syncAddressBarState()
                }
            })

            setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    post {
                        if (hasFocus() && !text.isNullOrEmpty()) {
                            selectAll()
                        }
                    }
                } else if (text.isNullOrBlank() && ::webView.isInitialized) {
                    val restored = AddressBarUi.formatAddressText(webView.url)
                    if (restored.isNotEmpty()) {
                        setText(restored)
                    }
                }
                syncAddressBarState()
            }

            setOnEditorActionListener { _, actionId, event ->
                if (actionId == EditorInfo.IME_ACTION_GO ||
                    actionId == EditorInfo.IME_ACTION_SEARCH ||
                    actionId == EditorInfo.IME_ACTION_DONE ||
                    (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
                ) {
                    submitUrlBarSearch()
                    true
                } else {
                    false
                }
            }
        }

        val clearBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "Clear search"
            tag = "clear_url_button"
            visibility = View.GONE
            setOnClickListener {
                AppleMotion.hapticSelection(this)
                urlBar.setText("")
                focusUrlBarForSearch()
            }
        }
        clearSearchBtn = clearBtn

        val goBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "Search or go"
            tag = "go_search_button"
            visibility = View.GONE
            setOnClickListener {
                AppleMotion.hapticConfirm(this)
                submitUrlBarSearch()
            }
        }
        goSearchBtn = goBtn

        val pillBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = (48 * dpTop).toInt()
            setPadding((4 * dpTop).toInt(), 0, (4 * dpTop).toInt(), 0)
            isClickable = true
            tag = "search_capsule"
            setOnClickListener {
                AppleMotion.hapticSelection(this)
                focusUrlBarForSearch()
            }

            addView(leadingBtn, LinearLayout.LayoutParams((36 * dpTop).toInt(), (48 * dpTop).toInt()))
            addView(
                badgeView,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    leftMargin = (1 * dpTop).toInt()
                    rightMargin = (4 * dpTop).toInt()
                }
            )
            addView(urlBar, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
            addView(clearBtn, LinearLayout.LayoutParams((36 * dpTop).toInt(), (48 * dpTop).toInt()))
            addView(goBtn, LinearLayout.LayoutParams((40 * dpTop).toInt(), (48 * dpTop).toInt()))
        }
        AppleMotion.attachFluidPress(leadingBtn, pressedScale = 0.90f, pressedAlpha = 0.78f)
        AppleMotion.attachFluidPress(clearBtn, pressedScale = 0.90f, pressedAlpha = 0.78f)
        AppleMotion.attachFluidPress(goBtn, pressedScale = 0.90f, pressedAlpha = 0.80f)
        searchContainer = pillBox
        topBar.addView(pillBox, LinearLayout.LayoutParams(0, (48 * dpTop).toInt(), 1f))

        tabCountBtn = Button(this).apply {
            text = "1"
            AppleType.apply(this, AppleType.Role.CAPTION_1, bold = true, tabular = true)
            isAllCaps = false
            includeFontPadding = false
            gravity = Gravity.CENTER
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            stateListAnimator = null
            contentDescription = "Tabs"
            tag = "tab_count_button"
            setTextColor(colText)
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(0, 0, 0, 0)
            setOnClickListener {
                AppleMotion.hapticTick(this)
                openHomeOverlay("tabs")
            }
            AppleMotion.attachFluidPress(this, pressedScale = 0.90f, pressedAlpha = 0.78f)
        }

        menuBtn = Button(this).apply {
            text = ""
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            stateListAnimator = null
            contentDescription = "More options"
            tag = "menu_button"
            setTextColor(colText)
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(0, 0, 0, 0)
            setOnClickListener {
                AppleMotion.hapticTick(this)
                if (threeDotMenuOpen) dismissThreeDotMenu(immediate = false) else showMenu()
            }
            setupThreeDotSlideGesture(this)
        }

        topBar.addView(
            tabCountBtn,
            LinearLayout.LayoutParams((44 * dpTop).toInt(), (48 * dpTop).toInt()).apply {
                leftMargin = (2 * dpTop).toInt()
            }
        )
        topBar.addView(
            menuBtn,
            LinearLayout.LayoutParams((44 * dpTop).toInt(), (48 * dpTop).toInt()).apply {
                leftMargin = (2 * dpTop).toInt()
            }
        )

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
        }

        webView = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            // v70: the v68 attempt at helping the keyboard actually BROKE it.
            // Taking focus on every touch-up made the keyboard open and then
            // close again instantly, because focus bounced off the field the
            // user had just tapped. All of that is removed - the WebView
            // handles its own focus exactly as it did before v68.
            // v68: long-press the PAGE (not the address bar) for page actions.
            // On a link, an image or a text field we return false so WebView
            // keeps its own selection/copy behaviour.
            // v166: the WebView paints this before the first frame, so a
            // reload no longer flashes white / the wrong theme first.
            setBackgroundColor(colBg)
            setOnLongClickListener {
                val t = try { (it as? WebView)?.hitTestResult?.type ?: 0 } catch (_: Exception) { 0 }
                val extra = try { (it as? WebView)?.hitTestResult?.extra } catch (_: Exception) { null }
                val onImage = t == WebView.HitTestResult.IMAGE_TYPE || t == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
                val onContent = t == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
                        onImage ||
                        t == WebView.HitTestResult.EDIT_TEXT_TYPE

                if (onImage && !extra.isNullOrEmpty()) {
                    val options = arrayOf("Open image in new tab", "Save image", "Copy image URL")
                    val b = AlertDialog.Builder(this@MainActivity, dialogTheme())
                        .setTitle("Image options")
                        .setItems(options) { _, which ->
                            AppleMotion.hapticSelection(webView)
                            when (which) {
                                0 -> newTabWithUrl(extra)
                                1 -> downloadMediaDirect(extra, null)
                                2 -> {
                                    try {
                                        val cm = getSystemService(ClipboardManager::class.java)
                                        cm?.setPrimaryClip(ClipData.newPlainText("Image URL", extra))
                                        Toast.makeText(applicationContext, "Image URL copied", Toast.LENGTH_SHORT).show()
                                    } catch (_: Exception) {}
                                }
                            }
                        }
                    showStyledDialog(b)
                    true
                } else if (onContent) {
                    false
                } else {
                    val b = AlertDialog.Builder(this@MainActivity, dialogTheme())
                        .setTitle("Page")
                        .setItems(arrayOf("Reload", "← Back", "→ Forward")) { _, which ->
                            when (which) {
                                0 -> {
                                    AppleMotion.hapticTick(webView)
                                    try { webView.reload() } catch (_: Exception) {}
                                }
                                1 -> try {
                                    if (webView.canGoBack()) {
                                        AppleMotion.hapticSelection(webView)
                                        webView.goBack()
                                    } else {
                                        AppleMotion.hapticReject(webView)
                                    }
                                } catch (_: Exception) {}
                                2 -> try {
                                    if (webView.canGoForward()) {
                                        AppleMotion.hapticSelection(webView)
                                        webView.goForward()
                                    } else {
                                        AppleMotion.hapticReject(webView)
                                    }
                                } catch (_: Exception) {}
                            }
                        }
                    showStyledDialog(b)
                    true
                }
            }
        }
        attachWebViewPullToRefresh(webView)
        attachWebViewScrollBlurListener(webView)

        tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(colBg)
            gravity = Gravity.CENTER_VERTICAL
        }
        tabStrip = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(colBg)
            addView(
                tabRow,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        // v67: the visible tab strip is gone - tabs now live behind the
        // three-dot menu. The strip object is kept (detached) so the v66
        // helpers still work; nothing draws it.
        // v72: the backdrop must never drive the host's height. As a
        // MATCH_PARENT child of a WRAP_CONTENT FrameLayout it could measure
        // against the whole parent while the bar was still GONE, stretching a
        // blurred page sample over the screen. Start at 0, sync to the bar.
        topBarHost.addView(
            topBarBlurView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                0
            )
        )
        topBar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val barH = if (topBar.visibility == View.VISIBLE) topBar.height else 0
            val blurLp = topBarBlurView?.layoutParams as? FrameLayout.LayoutParams
            if (blurLp != null && blurLp.height != barH) {
                blurLp.height = barH
                topBarBlurView?.layoutParams = blurLp
            }
            topBarBlurView?.visibility = if (barH > 0 && GlassUiHelper.isSuperGlass(themeMode) && !chromeHidden) View.VISIBLE else View.GONE
        }
        topBarHost.addView(
            topBar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )
        topBarHost.clipChildren = true
        topBarHost.clipToPadding = true
        topChromeWrapper.clipChildren = true
        topChromeWrapper.clipToPadding = true
        topChromeWrapper.addView(
            topBarHost,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        topChromeWrapper.addView(
            progressBar,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        findInPageController.ensureAttached(topChromeWrapper)
        topChromeWrapper.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateWebViewTopMargin()
            if (GlassUiHelper.isSuperGlass(themeMode) && !chromeHidden) {
                topBarBlurView?.scheduleRefresh(20L)
            }
        }

        rootLayout.addView(
            webView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        rootLayout.addView(
            topChromeWrapper,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        )

        // v73: the edge glow. Four thin strips in a FrameLayout laid over the
        // whole screen. Not clickable, so taps go straight through to the page.
        val glowLayer = FrameLayout(this)
        glowLayerRef = glowLayer
        glowLayer.addView(
            rootLayout,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        // v104: an inner layer for the strips only. Its padding is set from the
        // system-bar insets, so the glow never runs under the status bar or the
        // gesture bar. rootLayout keeps its own padding, untouched.
        val inner = FrameLayout(this)
        glowInner = inner
        glowLayer.addView(
            inner,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        val waveView = EdgeGlowView(this).apply {
            visibility = View.GONE
        }
        edgeWaveView = waveView
        edgeViews.add(waveView)
        inner.addView(
            waveView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        reloadIndicator = ReloadAnimationView(this).apply {
            visibility = View.GONE
            setClassicMode(GlassUiHelper.isClassic(themeMode))
            setSuperGlassMode(GlassUiHelper.isSuperGlass(themeMode))
            setThemeColors(darkNow)
        }
        glowLayer.addView(
            reloadIndicator,
            FrameLayout.LayoutParams(
                (42f * resources.displayMetrics.density).toInt(),
                (42f * resources.displayMetrics.density).toInt(),
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                topMargin = (56f * resources.displayMetrics.density).toInt()
            }
        )
        setContentView(glowLayer)
        updateChromeAppearance()
        ViewCompat.requestApplyInsets(rootLayout)

        autoHideBar = prefs.getBoolean("auto_hide_bar", false)
        adBlockEnabled = prefs.getBoolean("ad_block", true)
        fingerprintBlockEnabled = prefs.getBoolean("fingerprint_block", true)
        thirdPartyCookiesBlocked = prefs.getBoolean("block_third_party_cookies", false)
        stripTrackingParamsEnabled = prefs.getBoolean("strip_tracking_params", true)
        httpsOnlyEnabled = prefs.getBoolean("https_only", false)
        forceWebDarkEnabled = prefs.getBoolean("force_web_dark", false)
        incognitoMode = prefs.getBoolean("incognito_mode", false)
        loadBlockerRules()
        pullToRefreshEnabled = prefs.getBoolean("pull_hard_reload", false)
        loadBookmarks()
        updateIncognitoUi()
        loadWeatherPreferencesAndPrefetch()
        // v69/v73: every media feature starts OFF unless the user switched it on.
        musicAnimEnabled = prefs.getBoolean("music_anim", false)
        bgMusicEnabled = prefs.getBoolean("bg_music", false)
        musicPlaybackSpeed = prefs.getFloat("music_playback_speed", 1.0f).coerceIn(0.5f, 2.5f)
        pipEnabled = prefs.getBoolean("mini_video_player", false)
        instance = this
        setupPlaybackServiceCallback()
        registerPipReceiver()
        tabs.clear()
        applyStrictEngineSettings()
        registerDocumentStartHooks()
        registerNetworkRecovery()
        if (deviceConnectController.getPairedDevice() != null) {
            deviceConnectController.ensureLanServerStarted()
        }
        prewarmHomeIcons()

        val termsAccepted = isTermsAccepted()
        if (termsAccepted) {
            tabs.add(TabRecord(homeUrl, "New tab", false, autoHideBar))
            activeTab = 0
            renderTabs()
        } else {
            tabs.add(TabRecord(termsUrl, "Terms of Service", false, autoHideBar))
            activeTab = 0
            renderTabs()
        }
        if (appLockManager.isLockEnabled()) {
            pendingInitialLaunch = true
            pendingWidgetIntent = intent
            webView.onPause()
            webView.pauseTimers()
            shouldAutoPromptOnResume = false
            showAppLockOverlay(autoPromptBiometric = true)
        } else {
            if (termsAccepted) {
                checkRequiredPermissions()
                webView.loadUrl(homeUrl)
            } else {
                webView.loadUrl(termsUrl)
            }
            handleWidgetIntent(intent)
        }
    }

    private fun showAppLockOverlay(autoPromptBiometric: Boolean) {
        val hostLayer = glowLayerRef ?: return
        appLockManager.stateMachine.isLocked = true
        try { window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) } catch (_: Exception) {}
        rootLayout.visibility = View.GONE
        dismissAllOpenDialogs()
        try { dismissThreeDotMenu(immediate = true) } catch (_: Exception) {}
        try { closeDiskVisualizerOverlay() } catch (_: Exception) {}
        try {
            urlBar.clearFocus()
            val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(hostLayer.windowToken, 0)
        } catch (_: Exception) {}

        val existing = appLockOverlay
        if (existing != null) {
            existing.bringToFront()
            if (autoPromptBiometric) existing.launchBiometricIfNeeded()
            return
        }
        val overlay = AppLockOverlay(
            activity = this,
            lockManager = appLockManager,
            colBg = colBg,
            colSurface = colSurface,
            colLine = colLine,
            colText = colText,
            colDim = colDim,
            colAccent = colAccent,
            onUnlocked = { dismissAppLockOverlay() }
        )
        appLockOverlay = overlay
        hostLayer.addView(
            overlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        overlay.bringToFront()
        if (autoPromptBiometric) {
            overlay.launchBiometricIfNeeded()
        }
    }

    private fun dismissAppLockOverlay() {
        val overlay = appLockOverlay ?: return
        appLockOverlay = null
        appLockManager.stateMachine.recordSuccess()
        try {
            (overlay.parent as? ViewGroup)?.removeView(overlay)
        } catch (_: Exception) {}
        rootLayout.visibility = View.VISIBLE
        try { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) } catch (_: Exception) {}
        webView.onResume()
        webView.resumeTimers()
        if (hasActiveMedia()) {
            lastMediaReportAt = System.currentTimeMillis()
        }
        syncPlaybackService()
        webView.removeCallbacks(mediaPoll)
        webView.post(mediaPoll)
        webView.removeCallbacks(mediaWatchdog)
        webView.postDelayed(mediaWatchdog, 1000L)
        if (pendingInitialLaunch) {
            pendingInitialLaunch = false
            if (isTermsAccepted()) {
                checkRequiredPermissions()
                webView.loadUrl(homeUrl)
            } else {
                webView.loadUrl(termsUrl)
            }
        }
        val queuedIntent = pendingWidgetIntent
        pendingWidgetIntent = null
        if (queuedIntent != null) {
            handleWidgetIntent(queuedIntent)
        }
        updateEdgeGlow()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val shouldDefer = appLockManager.isLockEnabled() && (
            appLockManager.stateMachine.isLocked ||
                appLockOverlay != null ||
                shouldAutoPromptOnResume ||
                (!isAppInForeground && appLockManager.isRelockOnBackgroundEnabled())
            )
        if (shouldDefer) {
            pendingWidgetIntent = intent
        } else {
            handleWidgetIntent(intent)
        }
    }

    private fun handleWidgetIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action ?: return
        intent.action = null   // handled once: a rotate / recreate must not replay it
        when (action) {
            PulseHorizonWidgetProvider.ACTION_WIDGET_SEARCH -> {
                rootLayout.post {
                    showChrome()
                    urlBar.requestFocus()
                    val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
                    imm?.showSoftInput(urlBar, InputMethodManager.SHOW_IMPLICIT)
                }
            }
            PulseHorizonWidgetProvider.ACTION_WIDGET_VISUALIZER -> {
                rootLayout.post {
                    if (diskVisualizerOverlay == null) {
                        showDiskVisualizerOverlay(null)
                    }
                }
            }
            UniversalDownloadService.ACTION_OPEN_DOWNLOADS -> {
                rootLayout.post {
                    showDownloads(fromMenu = false)
                }
            }
            WeatherAlertManager.ACTION_OPEN_WEATHER -> {
                rootLayout.post {
                    openWeatherStudio()
                }
            }
        }
    }

    private fun setupWindowInsets() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val bottom = maxOf(systemBars.bottom, ime.bottom)
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, bottom)
            glowInner?.setPadding(systemBars.left, systemBars.top, systemBars.right, bottom)

            val imeNow = insets.isVisible(WindowInsetsCompat.Type.ime())
            if (imeWasVisible && !imeNow) {
                view.post {
                    if (!isFinishing) {
                        if (urlBar.hasFocus()) urlBar.clearFocus()
                        hideChrome()
                    }
                }
            }
            imeVisible = imeNow
            imeWasVisible = imeNow
            WindowInsetsCompat.CONSUMED
        }
    }

    private fun checkRequiredPermissions() {
        // v102: RECORD_AUDIO is back, as you asked. Note the VISUALIZER does
        // not use it - it decodes the audio itself - so the beat works whether
        // or not this is granted.
        val permissions = mutableListOf(
            android.Manifest.permission.CAMERA,
            android.Manifest.permission.RECORD_AUDIO
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            permissions.add(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
            permissions.add(android.Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        val needed = permissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isNotEmpty()) {
            requestPermissions(needed.toTypedArray(), 101)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun applyStrictEngineSettings() {
        val s = webView.settings

        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.databaseEnabled = !incognitoMode
        @Suppress("DEPRECATION")
        s.saveFormData = !incognitoMode
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.useWideViewPort = true
        s.loadWithOverviewMode = true

        // Issue 2: allow new-window navigations (Google SERP tabs such as
        // "AI Mode" use target=_blank / window.open). Without multiple-window
        // support the request is silently swallowed and the tap does nothing.
        s.setSupportMultipleWindows(true)
        s.javaScriptCanOpenWindowsAutomatically = true
        // v55: pinch-to-zoom — lets the user zoom in/out on any page
        // (especially desktop-mode sites like the Apps Script editor,
        // which is otherwise unusable on a phone). No on-screen +/- buttons,
        // pinch only — clean like Chrome.
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false

        // v32: strip the "; wv" WebView marker from the user-agent. Google
        // sign-in pages reject WebView UAs with 403 disallowed_useragent —
        // presenting the plain Chrome-style UA keeps logins working inside
        // the browser. (Standard practice — every third-party browser ships a
        // modified UA.) All download headers use the same string.
        defaultUserAgent = s.userAgentString.replace("; wv", "")
        s.userAgentString = defaultUserAgent

        s.offscreenPreRaster = false
        s.mediaPlaybackRequiresUserGesture = true
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.START_SAFE_BROWSING)) {
                WebViewCompat.startSafeBrowsing(this) { _ -> }
            }
        } catch (_: Exception) {}
        // Session HTTP cache (user-approved): the cache lives on DISK, so the
        // RAM footprint is only a small in-memory index (well under 1 MB) —
        // the renderer, the trim-purge and the exit-wipe all stay unchanged.
        // Why: Google's mobile AI Mode ships a heavy JS bundle; with
        // LOAD_NO_CACHE every entry re-downloaded it (the 2-5s black page).
        // With LOAD_DEFAULT, the first entry of a session pays the download
        // once and every following entry loads it from disk. The exit-wipe
        // in onDestroy still erases everything when the browser closes.
        s.cacheMode = if (incognitoMode) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT

        // v128: THE REAL CAUSE OF THE MISSING ICONS.
        // The home page is loaded from a file:// URL. On modern Android a
        // file:// page is an opaque origin and the WebView BLOCKS it from
        // loading remote images - so the page's own icon fetch silently
        // returned nothing and every website tile fell back to the drawn
        // globe. These two lines lift that block for our own bundled page.
        // Safe here: the only file:// page we ever load is our own home page.
        try {
            s.allowFileAccessFromFileURLs = true
            s.allowUniversalAccessFromFileURLs = true
        } catch (_: Exception) {}

        BrowserPrivacyExtras.applyIncognitoWebSettings(webView, incognitoMode, thirdPartyCookiesBlocked)
        if (incognitoMode) {
            BrowserPrivacyExtras.clearWebStorageAndCookies(webView)
        }
        BrowserPrivacyExtras.applyWebDarkening(webView, isDarkNow(), forceWebDarkEnabled)
        findInPageController.attachFindListener(webView)

        // v64: hear about finished system downloads so Open is offered at once
        try {
            val dlFilter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(downloadCompleteReceiver, dlFilter, RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(downloadCompleteReceiver, dlFilter)
            }
        } catch (_: Exception) {}

        attachWebViewClientsAndBridges(webView)
    }

    inner class AudioAndMediaBridge {
        @JavascriptInterface
        fun onMediaStateHint() {
            val now = SystemClock.uptimeMillis()
            if (now - lastMediaHintAtMs < 120L) return
            lastMediaHintAtMs = now
            webView.post {
                if (!isFinishing) {
                    webView.removeCallbacks(mediaPoll)
                    webView.post(mediaPoll)
                }
            }
        }

        @JavascriptInterface
        fun isEdgeGlowWanted(): Boolean {
            return isAppInForeground && musicAnimEnabled && musicPlaying &&
                !musicDecoding && diskVisualizerOverlay == null
        }

        @JavascriptInterface
        fun onWebAudioFrame(bass: Float, full: Float) {
            AudioVisualizationService.feedWebAudioBands(
                bass = bass,
                lowMid = bass * 0.7f,
                full = full,
                nowMs = SystemClock.uptimeMillis()
            )
        }

        @JavascriptInterface
        fun onWebAudioBands(bass: Float, lowMid: Float, full: Float) {
            AudioVisualizationService.feedWebAudioBands(
                bass = bass,
                lowMid = lowMid,
                full = full,
                nowMs = SystemClock.uptimeMillis()
            )
        }

        @JavascriptInterface
        fun onWebAudioPcmBass(bassRms: Float, fullRms: Float) {
            AudioVisualizationService.feedWebPcmBassRms(
                bassRms = bassRms,
                fullRms = fullRms,
                nowMs = SystemClock.uptimeMillis()
            )
        }

        @JavascriptInterface
        fun markRamBlobMseOrFailed(srcUrl: String?) {
            val u = srcUrl?.trim()
            if (!u.isNullOrEmpty() && failedTakeoverUrls.size < 256) {
                failedTakeoverUrls.add(u)
            }
            takeoverCheckBusy = false
        }

        @JavascriptInterface
        fun beginRamBlobTakeover(blobUrl: String?, mimeType: String?): Int {
            return try {
                closeRamBlobStaging(deleteFile = true)
                val ext = when {
                    mimeType?.contains("mp4", true) == true || mimeType?.contains("aac", true) == true -> ".m4a"
                    mimeType?.contains("webm", true) == true -> ".webm"
                    mimeType?.contains("ogg", true) == true -> ".ogg"
                    mimeType?.contains("wav", true) == true -> ".wav"
                    else -> ".mp3"
                }
                val file = File(cacheDir, "ram_takeover_${System.currentTimeMillis()}$ext")
                ramBlobTempFile = file
                ramBlobStream = FileOutputStream(file)
                ramBlobStreamId += 1
                ramBlobStreamId
            } catch (_: Exception) {
                takeoverCheckBusy = false
                -1
            }
        }

        @JavascriptInterface
        fun pushRamBlobChunk(streamId: Int, b64Chunk: String?) {
            if (streamId != ramBlobStreamId || b64Chunk.isNullOrEmpty()) return
            try {
                val bytes = Base64.decode(b64Chunk, Base64.DEFAULT)
                ramBlobStream?.write(bytes)
            } catch (_: Exception) {
                closeRamBlobStaging(deleteFile = true)
                takeoverCheckBusy = false
            }
        }

        @JavascriptInterface
        fun beginMseTakeover(blobUrl: String?, mimeType: String?): Int {
            return try {
                activeMseDataSource?.close()
                activeMseDataSource = null
                val file = File(cacheDir, "mse_takeover_${System.currentTimeMillis()}.bin")
                val ds = StreamingMediaDataSource(file)
                ramBlobStreamId += 1
                val sid = ramBlobStreamId
                activeMseDataSource = ds
                activeMseStreamId = sid
                sid
            } catch (_: Exception) {
                takeoverCheckBusy = false
                -1
            }
        }

        @JavascriptInterface
        fun pushMseChunk(streamId: Int, b64Chunk: String?) {
            if (streamId != activeMseStreamId || b64Chunk.isNullOrEmpty()) return
            try {
                val bytes = Base64.decode(b64Chunk, Base64.DEFAULT)
                activeMseDataSource?.append(bytes)
            } catch (_: Exception) {}
        }

        @JavascriptInterface
        fun startMseTakeover(streamId: Int, blobUrl: String?, currentTimeSec: Double) {
            if (streamId != activeMseStreamId) {
                takeoverCheckBusy = false
                return
            }
            val ds = activeMseDataSource
            val orig = blobUrl ?: ""
            webView.post {
                takeoverCheckBusy = false
                if (!isFinishing && musicAnimEnabled && ds != null) {
                    val startMs = (currentTimeSec * 1000.0).toLong().coerceAtLeast(0L)
                    musicPlay(
                        url = "mse://$streamId",
                        startMs = startMs,
                        pausePage = false,
                        isAutoTakeover = true,
                        takeoverOriginalUrl = orig,
                        mseSource = ds
                    )
                } else {
                    ds?.close()
                    if (activeMseDataSource === ds) {
                        activeMseDataSource = null
                        activeMseStreamId = 0
                    }
                }
            }
        }

        @JavascriptInterface
        fun finishMseStream(streamId: Int) {
            if (streamId == activeMseStreamId) {
                activeMseDataSource?.markEof()
            }
        }

        @JavascriptInterface
        fun finishRamBlobTakeover(streamId: Int, blobUrl: String?, currentTimeSec: Double) {
            if (streamId != ramBlobStreamId) {
                takeoverCheckBusy = false
                return
            }
            val file = ramBlobTempFile
            try {
                ramBlobStream?.flush()
                ramBlobStream?.close()
            } catch (_: Exception) {}
            ramBlobStream = null
            val orig = blobUrl ?: ""
            webView.post {
                takeoverCheckBusy = false
                if (!isFinishing && musicAnimEnabled && file != null && file.exists() && file.length() > 16384L) {
                    val startMs = (currentTimeSec * 1000.0).toLong().coerceAtLeast(0L)
                    musicPlay(
                        url = Uri.fromFile(file).toString(),
                        startMs = startMs,
                        pausePage = false,
                        isAutoTakeover = true,
                        takeoverOriginalUrl = orig
                    )
                } else {
                    if (orig.isNotEmpty() && failedTakeoverUrls.size < 256) failedTakeoverUrls.add(orig)
                    try { file?.delete() } catch (_: Exception) {}
                }
            }
        }

        @JavascriptInterface
        fun onTakeoverPageEvent(eventType: String?, srcUrl: String?, currentTimeSec: Double) {
            val ev = eventType ?: return
            webView.post {
                if (!autoTakeoverActive || !musicDecoding) return@post
                when (ev) {
                    "pause" -> {
                        try { musicTrack?.pause() } catch (_: Exception) {}
                        musicDecoderPaused = true
                        musicPlaying = false
                        mediaPlaying = false
                        beatLevel = 0f
                        updateEdgeGlow()
                        syncPlaybackService()
                    }
                    "play" -> {
                        try { musicTrack?.play() } catch (_: Exception) {}
                        musicDecoderPaused = false
                        musicPlaying = true
                        mediaPlaying = true
                        startMusicPositionReporter()
                        updateEdgeGlow()
                        syncPlaybackService()
                    }
                    "seek" -> {
                        if (activeMseDataSource != null) {
                            musicStop()
                            return@post
                        }
                        val targetMs = (currentTimeSec * 1000.0).toLong().coerceAtLeast(0L)
                        val src = srcUrl?.takeIf { it.isNotEmpty() } ?: autoTakeoverSourceUrl
                        if (src.startsWith("http")) {
                            musicPlay(
                                url = src,
                                startMs = targetMs,
                                pausePage = false,
                                isAutoTakeover = true,
                                takeoverOriginalUrl = src
                            )
                        } else if (ramBlobTempFile?.exists() == true) {
                            musicPlay(
                                url = Uri.fromFile(ramBlobTempFile!!).toString(),
                                startMs = targetMs,
                                pausePage = false,
                                isAutoTakeover = true,
                                takeoverOriginalUrl = autoTakeoverSourceUrl
                            )
                        }
                    }
                    "changed", "ended" -> {
                        musicStop()
                    }
                }
            }
        }

        @JavascriptInterface
        fun savePageIcon(pageUrl: String?, payload: String?) {
            if (incognitoMode) return
            val pUrl = pageUrl?.trim() ?: return
            if (!pUrl.startsWith("http://", true) && !pUrl.startsWith("https://", true)) return
            val raw = payload?.trim() ?: return
            if (raw.isEmpty() || raw.length > 600_000) return
            val normHost = normalizeIconHost(pUrl)
            if (normHost.isEmpty()) return
            iconFetchExecutor.execute {
                try {
                    val decoded = when {
                        raw.startsWith("svg:", true) -> {
                            val svgBytes = raw.substring(4).toByteArray(Charsets.UTF_8)
                            decodeIconBytes(svgBytes, "image/svg+xml", ".svg")
                        }
                        raw.startsWith("data:", true) -> decodeDataIconUri(raw)
                        else -> null
                    }
                    if (decoded != null && decoded.first.isNotEmpty()) {
                        saveCachedIconBytes(normHost, decoded.first, decoded.second)
                        capturedIconHostsThisSession.add(normHost)
                    }
                } catch (_: Exception) {}
            }
        }
    }

    private fun attachWebViewClientsAndBridges(targetWebView: WebView) {
        targetWebView.addJavascriptInterface(BlobDownloadBridge(), "AndroidBlobBridge")
        targetWebView.addJavascriptInterface(HomeBridge(), "AndroidHome")
        targetWebView.addJavascriptInterface(TermsBridge(), "AndroidTerms")
        targetWebView.addJavascriptInterface(AudioAndMediaBridge(), "AndroidAudioTap")
        targetWebView.addJavascriptInterface(PrivacyShieldBridge(), "AndroidPrivacyShield")

        targetWebView.setOnLongClickListener {
            handleWebViewLongPress(targetWebView)
        }

        targetWebView.webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView?, title: String?) {
                super.onReceivedTitle(view, title)
                if (title != null && title.startsWith("PH_HOSTS:")) {
                    val raw = title.removePrefix("PH_HOSTS:")
                    try {
                        val arr = org.json.JSONArray(raw)
                        val hosts = ArrayList<String>()
                        for (i in 0 until arr.length()) {
                            val h = arr.getString(i).trim()
                            if (h.isNotEmpty() && !hosts.contains(h)) hosts.add(h)
                        }
                        if (hosts.isNotEmpty()) fetchHomeIcons(hosts) else fetchHomeIcons(getHostsFromSavedShortcuts())
                    } catch (_: Exception) {
                        fetchHomeIcons(getHostsFromSavedShortcuts())
                    }
                    return
                }
                val u = view?.url
                if (!title.isNullOrBlank() && u != null && !u.startsWith("file:///android_asset/") &&
                    !overlayShowing && pendingHomeOverlay == null && tabs.isNotEmpty()) {
                    tabs[activeTab.coerceIn(0, tabs.size - 1)].title = title.trim()
                }
            }

            // v127: capture the icon of every page that loads - exactly how
            // Chrome gets a site's favicon. Saved to filesDir/homeicons + memory cache.
            override fun onReceivedIcon(view: WebView?, icon: android.graphics.Bitmap?) {
                try {
                    if (incognitoMode || icon == null) return
                    val host = normalizeIconHost(view?.url)
                    if (host.isEmpty()) return
                    iconFetchExecutor.execute {
                        try {
                            val bos = java.io.ByteArrayOutputStream()
                            icon.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bos)
                            val bytes = bos.toByteArray()
                            if (bytes.isNotEmpty()) {
                                val uri = saveCachedIconBytes(host, bytes, "png")
                                webView.post {
                                    try {
                                        if (webView.url?.contains("android_asset/home.html") == true) {
                                            webView.evaluateJavascript(
                                                "window.phOneIcon && phOneIcon(" + org.json.JSONObject.quote(host) + "," +
                                                    org.json.JSONObject.quote(uri) + ");", null
                                            )
                                        }
                                    } catch (_: Exception) {}
                                }
                            }
                        } catch (_: Exception) {}
                    }
                } catch (_: Exception) {}
            }

            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress < 100) {
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = newProgress
                } else {
                    progressBar.visibility = View.GONE
                }
            }

            // Issue 2: Google's SERP tabs (e.g. "AI Mode") open via
            // target=_blank / window.open. Handing THIS WebView back through
            // the transport renders a blank/black page on modern WebView
            // builds, so instead we give WebView a throwaway hidden WebView
            // whose only job is to capture the target URL, then load that URL
            // into the main WebView. The temp view is destroyed right away,
            // so the memory cost is a few MB for a fraction of a second.
            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                val transport = resultMsg?.obj as? WebView.WebViewTransport
                if (transport == null || view == null || resultMsg == null) {
                    return false
                }
                val currentHost = BrowserPrivacyExtras.extractHostLower(view.url)
                if (currentHost.isNotEmpty() && !sitePermissionsStore.isPopupsAllowed(currentHost)) {
                    Toast.makeText(this@MainActivity, "Popup blocked for $currentHost", Toast.LENGTH_SHORT).show()
                    return false
                }

                try { popupCaptureWebView?.destroy() } catch (_: Exception) {}
                val temp = WebView(view.context).apply {
                    // Hidden background interceptor doesn't need hardware acceleration or GPU rendernodes
                    setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                }
                // FIX: a fresh WebView has JavaScript DISABLED by default — popup
                // flows that run scripts inside the popup before/while navigating
                // (suspected for AI Overview → "AI Mode") died silently. Give the
                // popup the same engine settings as the main view.
                temp.settings.javaScriptEnabled = true
                temp.settings.domStorageEnabled = true
                temp.settings.databaseEnabled = !incognitoMode
                @Suppress("DEPRECATION")
                temp.settings.saveFormData = !incognitoMode
                temp.settings.cacheMode = WebSettings.LOAD_NO_CACHE
                temp.settings.userAgentString = if (isDesktopMode) desktopUserAgent else defaultUserAgent
                CookieManager.getInstance().setAcceptCookie(!incognitoMode)
                CookieManager.getInstance().setAcceptThirdPartyCookies(temp, false)
                var captured = false
                temp.webViewClient = object : WebViewClient() {
                    override fun onRenderProcessGone(v: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                        try { v?.destroy() } catch (_: Exception) {}
                        if (popupCaptureWebView === v) popupCaptureWebView = null
                        return true
                    }

                    override fun shouldOverrideUrlLoading(v: WebView?, request: WebResourceRequest?): Boolean {
                        val target = request?.url?.toString() ?: return false
                        // CRITICAL: window.open flows (e.g. Google's AI Overview
                        // → "AI Mode") create the popup with about:blank FIRST and
                        // set its location afterwards. Blocking the blank load
                        // kills the whole flow — so let it through.
                        if (target == "about:blank" || target.startsWith("data:")) {
                            return false
                        }
                        // v22: some sites (e.g. gemini.google.com) trigger
                        // downloads as window.open("blob:...") popups — the
                        // old capture code swallowed those silently (no file,
                        // no error). Forward them to the main view's download
                        // pipeline: the blob is same-origin in the main page,
                        // so the injected fetch can read it.
                        if (!captured && target.startsWith("blob:")) {
                            captured = true
                            val dlTask = DownloadTask(
                                target,
                                if (isDesktopMode) desktopUserAgent else defaultUserAgent,
                                "",
                                ""
                            )
                            view.post { executeDownload(dlTask) }
                            v?.post {
                                try { v.destroy() } catch (_: Exception) {}
                                if (popupCaptureWebView === v) popupCaptureWebView = null
                            }
                            return true
                        }
                        if (!captured && (target.startsWith("http://") || target.startsWith("https://"))) {
                            val isMedia = target.contains("googleusercontent.com") ||
                                    target.contains("generativelanguage.googleapis.com") ||
                                    target.contains("storage.googleapis.com") ||
                                    target.contains("download=true") ||
                                    target.contains("=download") ||
                                    target.endsWith(".png") || target.endsWith(".jpg") || target.endsWith(".jpeg") ||
                                    target.endsWith(".webp") || target.endsWith(".mp4") || target.endsWith(".webm") || target.endsWith(".gif") || target.endsWith(".pdf") || target.endsWith(".zip") || target.endsWith(".apk") || target.endsWith(".mp3") || target.endsWith(".m4a") || target.endsWith(".wav") || target.endsWith(".ogg") || target.endsWith(".mov") || target.endsWith(".svg") || target.endsWith(".bmp") || target.endsWith(".txt") || target.endsWith(".rtf") || target.endsWith(".doc") || target.endsWith(".docx") || target.endsWith(".xls") || target.endsWith(".xlsx") || target.endsWith(".csv") || target.endsWith(".ppt") || target.endsWith(".pptx") || target.endsWith(".py") || target.endsWith(".kt") || target.endsWith(".xml") || target.endsWith(".bat") || target.endsWith(".exe") || target.endsWith(".jar")
                            captured = true
                            if (isMedia) {
                                val dlTask = DownloadTask(
                                    target,
                                    if (isDesktopMode) desktopUserAgent else defaultUserAgent,
                                    "",
                                    ""
                                )
                                view.post { executeDownload(dlTask) }
                            } else {
                                view.loadUrl(normalizeAiModeUrl(target))
                            }
                            v?.post {
                                try { v.destroy() } catch (_: Exception) {}
                                if (popupCaptureWebView === v) popupCaptureWebView = null
                            }
                        }
                        return true // the temp view never actually loads real content
                    }

                    // Fallback capture: POST navigations can bypass
                    // shouldOverrideUrlLoading on some WebView builds.
                    override fun onPageStarted(v: WebView?, url: String?, favicon: Bitmap?) {
                        super.onPageStarted(v, url, favicon)
                        v?.evaluateJavascript(getBlobInterceptionScript(), null)
                        if (!captured && url != null && url.startsWith("blob:")) {
                            captured = true
                            val dlTask = DownloadTask(
                                url,
                                if (isDesktopMode) desktopUserAgent else defaultUserAgent,
                                "",
                                ""
                            )
                            view.post { executeDownload(dlTask) }
                            v?.post {
                                try { v.destroy() } catch (_: Exception) {}
                                if (popupCaptureWebView === v) popupCaptureWebView = null
                            }
                        }
                        if (!captured && url != null &&
                            (url.startsWith("http://") || url.startsWith("https://"))
                        ) {
                            val isMedia = url.contains("googleusercontent.com") ||
                                    url.contains("generativelanguage.googleapis.com") ||
                                    url.contains("storage.googleapis.com") ||
                                    url.contains("download=true") ||
                                    url.contains("=download") ||
                                    url.endsWith(".png") || url.endsWith(".jpg") || url.endsWith(".jpeg") ||
                                    url.endsWith(".webp") || url.endsWith(".mp4") || url.endsWith(".webm") || url.endsWith(".gif") || url.endsWith(".pdf") || url.endsWith(".zip") || url.endsWith(".apk") || url.endsWith(".mp3") || url.endsWith(".m4a") || url.endsWith(".wav") || url.endsWith(".ogg") || url.endsWith(".mov") || url.endsWith(".svg") || url.endsWith(".bmp") || url.endsWith(".txt") || url.endsWith(".rtf") || url.endsWith(".doc") || url.endsWith(".docx") || url.endsWith(".xls") || url.endsWith(".xlsx") || url.endsWith(".csv") || url.endsWith(".ppt") || url.endsWith(".pptx") || url.endsWith(".py") || url.endsWith(".kt") || url.endsWith(".xml") || url.endsWith(".bat") || url.endsWith(".exe") || url.endsWith(".jar")
                            captured = true
                            if (isMedia) {
                                val dlTask = DownloadTask(
                                    url,
                                    if (isDesktopMode) desktopUserAgent else defaultUserAgent,
                                    "",
                                    ""
                                )
                                view.post { executeDownload(dlTask) }
                            } else {
                                view.loadUrl(normalizeAiModeUrl(url))
                            }
                            v?.post {
                                try { v.destroy() } catch (_: Exception) {}
                                if (popupCaptureWebView === v) popupCaptureWebView = null
                            }
                        }
                    }
                }
                temp.setDownloadListener { dlUrl, dlUserAgent, contentDisposition, mimetype, _ ->
                    val dlTask = DownloadTask(dlUrl, dlUserAgent, contentDisposition, mimetype)
                    view.post { executeDownload(dlTask) }
                    temp.post {
                        try { temp.destroy() } catch (_: Exception) {}
                        if (popupCaptureWebView === temp) popupCaptureWebView = null
                    }
                }
                popupCaptureWebView = temp
                transport.webView = temp
                resultMsg.sendToTarget()

                // If nothing was ever captured (dead popup), free the popup
                // slot and the memory after 15s — Chromium refuses to create
                // a new popup while one is still pending.
                temp.postDelayed({
                    if (popupCaptureWebView === temp) {
                        try { temp.destroy() } catch (_: Exception) {}
                        popupCaptureWebView = null
                    }
                }, 15_000L)
                return true
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                runOnUiThread {
                    val host = BrowserPrivacyExtras.extractHostLower(request?.origin?.toString() ?: currentWebUrl)
                    if (host.isNotEmpty() && !sitePermissionsStore.isMediaDevicesAllowed(host)) {
                        try { request?.deny() } catch (_: Exception) {}
                        Toast.makeText(this@MainActivity, "Camera/Mic blocked for $host", Toast.LENGTH_SHORT).show()
                    } else {
                        request?.grant(request.resources)
                    }
                }
            }

            // Geolocation: the app holds NO location permissions (removed at
            // the user's request) — but we still ANSWER the page instantly
            // with a denial. The DEFAULT implementation never answers at all,
            // which hangs any site that awaits navigator.geolocation forever.
            // An instant "denied" lets the page's promise settle and its
            // scripts continue normally.
            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?
            ) {
                callback?.invoke(origin, false, false)
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileUploadCallback?.onReceiveValue(null)
                fileUploadCallback = filePathCallback

                val captureRequested = try {
                    fileChooserParams?.isCaptureEnabled == true
                } catch (_: Exception) {
                    false
                }

                cameraOutputUri = if (captureRequested) {
                    try {
                        val values = ContentValues().apply {
                            put(MediaStore.Images.Media.TITLE, "IMG_${System.currentTimeMillis()}")
                            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                        }
                        contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    } catch (_: Exception) {
                        null
                    }
                } else {
                    null
                }

                val isSaveMode = fileChooserParams?.mode == WebChromeClient.FileChooserParams.MODE_SAVE
                val contentIntent = if (isSaveMode) {
                    fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = fileChooserParams?.acceptTypes?.firstOrNull()?.takeIf { it.isNotEmpty() } ?: "*/*"
                        val defaultFilename = fileChooserParams?.filenameHint?.takeIf { !it.isNullOrEmpty() } ?: "project.zip"
                        putExtra(Intent.EXTRA_TITLE, defaultFilename)
                    }
                } else {
                    fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        type = "*/*"
                        addCategory(Intent.CATEGORY_OPENABLE)
                    }
                }

                // NOTE: the camera is deliberately NOT injected into the chooser
                // via EXTRA_INITIAL_INTENTS anymore. Mixing ACTION_IMAGE_CAPTURE
                // into a chooser's initial intents breaks the returned result on
                // many Android 11+ devices — the picked file never reaches the
                // page and the site re-shows its upload menu. The camera is now
                // used only when the site explicitly requests capture
                // (<input type="file" capture>).
                var launchIntent = if (isSaveMode) {
                    contentIntent
                } else {
                    Intent(Intent.ACTION_CHOOSER).apply {
                        putExtra(Intent.EXTRA_INTENT, contentIntent)
                        putExtra(Intent.EXTRA_TITLE, "Select file")
                    }
                }

                if (captureRequested && cameraOutputUri != null) {
                    val captureIntent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                        putExtra(MediaStore.EXTRA_OUTPUT, cameraOutputUri)
                        clipData = ClipData.newUri(contentResolver, "photo", cameraOutputUri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    }
                    if (captureIntent.resolveActivity(packageManager) != null) {
                        val resInfoList = packageManager.queryIntentActivities(captureIntent, PackageManager.MATCH_DEFAULT_ONLY)
                        for (resolveInfo in resInfoList) {
                            val pkg = resolveInfo.activityInfo.packageName
                            grantUriPermission(pkg, cameraOutputUri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        launchIntent = captureIntent
                    }
                }

                try {
                    pickerOpen = true
                    fileChooserLauncher.launch(launchIntent)
                } catch (_: Exception) {
                    pickerOpen = false
                    fileUploadCallback?.onReceiveValue(null)
                    fileUploadCallback = null
                    return false
                }
                return true
            }
        }

        targetWebView.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            val task = DownloadTask(url, userAgent, contentDisposition, mimetype)
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
            ) {
                pendingDownload = task
                requestPermissions(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 102)
                return@setDownloadListener
            }
            executeDownload(task)
        }

        targetWebView.webViewClient = object : WebViewClient() {
            override fun onSafeBrowsingHit(view: WebView, request: android.webkit.WebResourceRequest, threatType: Int, callback: android.webkit.SafeBrowsingResponse) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        callback.backToSafety(true)
                    } else {
                        callback.proceed(false)
                    }
                } catch (_: Exception) {}
                Toast.makeText(this@MainActivity, "⚠️ Safe Browsing blocked malicious site / phishing attempt", Toast.LENGTH_LONG).show()
            }
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                if (view === webView) {
                    articleTranslateController.onPageStartedOrNavigated(url)
                }
                // v167: the overlay session lives only while the home page is
                // the page on screen. Anything else ends it, so a later Home
                // tap is not mistaken for "still showing the tab screen".
                if (url != null && !url.contains("android_asset/home.html")) {
                    clearOverlayState()
                    try { homeVoiceManager?.stop() } catch (_: Exception) {}
                }
                if (accountChooserActive && url != null && url.contains("myaccount.google.com")) {
                    accountChooserActive = false
                    accountReturnHome = false
                    view?.loadUrl(homeUrl)
                    // v144: a plain note, so nobody has to guess what that
                    // button is for or where their accounts live.
                    return
                }
                // v142: the account flow started on the home screen - bring the
                // user all the way back there, instead of leaving them on Google.
                if (accountFlowLive() && accountReturnHome && url != null &&
                    url.contains("google.com") &&
                    !url.contains("AccountChooser") && !url.contains("accounts.google.com")
                ) {
                    accountChooserActive = false
                    accountReturnHome = false
                    view?.loadUrl(homeUrl)
                    return
                }
                // v143: the user has moved on to a page that is nothing to do
                // with the account flow - drop the flags so a later google.com
                // redirect from any site is never intercepted.
                if (accountChooserActive && url != null &&
                    !url.contains("google.com") && !url.startsWith("file://")
                ) {
                    accountChooserActive = false
                    accountReturnHome = false
                }
                if (url != null && url.contains("accounts.google.com/AccountChooser")) {
                    accountChooserActive = true
                }
                // A new navigation is under way — reset the offline-failure flag.
                mainFrameFailedOffline = false
                if (autoTakeoverActive && url != null && url != currentWebUrl) {
                    musicStop(unmuteTakeover = false)
                }
                currentWebUrl = url
                if (url != null && url.startsWith("file:///android_asset/")) {
                    view?.settings?.javaScriptEnabled = true
                } else {
                    val pageHost = BrowserPrivacyExtras.extractHostLower(url)
                    view?.settings?.javaScriptEnabled = if (pageHost.isEmpty()) true else sitePermissionsStore.isJavaScriptEnabled(pageHost)
                }
                // v135: the home page is a local file - showing
                // "file:///android_asset/home.html" in the bar looks broken, so
                // the bar stays clean there.
                if (!urlBar.hasFocus()) {
                    urlBar.setText(AddressBarUi.formatAddressText(url))
                }
                syncAddressBarState()
                // v66: keep the active tab's record in step with navigation
                // (never overwrite a website tab's URL when loading home.html as a tab/bookmark overlay)
                val isOverlayLoad = (pendingHomeOverlay != null || overlayShowing) &&
                    url?.contains("android_asset/home.html") == true
                if (tabs.isNotEmpty() && !isOverlayLoad) {
                    tabs[activeTab.coerceIn(0, tabs.size - 1)].url = url ?: homeUrl
                }
                // Ensure blob registry and deferred revocation hooks are active as early as possible
                view?.evaluateJavascript(getBlobInterceptionScript(), null)
                if (url != null && url.startsWith("file:///android_asset/")) {
                    tellHomePageTheme()
                }
                // Blank-page watchdog (v12): arm the recovery check.
                scheduleBlankWatchdog(url)

                // Desktop-mode zoom fix: WebView CARRIES the previous page's
                // pinch-zoom level into the next page load (documented WebView
                // behaviour — no public reset API). Toggling overview mode off
                // and back on + initialScale(0) is the known way to force each
                // new desktop page to re-fit to the screen instead of loading
                // "zoomed in". Mobile pages reset naturally via their viewport
                // meta, so this only runs in desktop mode.
                if (isDesktopMode) {
                    view?.settings?.loadWithOverviewMode = false
                    view?.settings?.loadWithOverviewMode = true
                    view?.setInitialScale(0)
                }
            }

            // Re-arm the blank-page watchdog AFTER the page reports finished —
            // the blank hang can happen after a successful load event (the page
            // paints only its loading spinner and then never renders).
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                currentWebUrl = url
                try {
                    reloadIndicator.stopSpinning()
                    progressBar.isIndeterminate = false
                } catch (_: Exception) {}
                if (url != null && !url.startsWith("file:///android_asset/") &&
                    !overlayShowing && pendingHomeOverlay == null && tabs.isNotEmpty()) {
                    val idx = activeTab.coerceIn(0, tabs.size - 1)
                    tabs[idx].url = url
                    val t = view?.title?.trim()
                    if (!t.isNullOrBlank()) tabs[idx].title = t
                    webView.postDelayed({
                        if (!isFinishing && webView.url == url && !overlayShowing) {
                            captureCurrentTabThumbnailAsync(idx)
                        }
                    }, 450L)
                }
                // v148: the page just (re)loaded, so its tab screen is empty.
                // Push the real tabs again, or it looks like they were lost.
                if (url != null && url.startsWith("file:///android_asset/")) renderTabs()
                if (url != null && url.startsWith("file:///android_asset/")) tellHomePageTheme()
                if (GlassUiHelper.isSuperGlass(themeMode) && !chromeHidden) {
                    topBarBlurView?.scheduleRefresh(40L)
                    webView.postDelayed({ topBarBlurView?.scheduleRefresh(16L) }, 220L)
                }
                // v166: the home screen shows the SAME bookmarks as the 3-dot
                // menu - push the app's list on every load of the home page.
                if (url != null && url.contains("android_asset/home.html")) {
                    pushBookmarksToHome()
                    pushLocalMusicStateToHomePage()
                }
                // v167: the tab/bookmark button asked for this home visit - open
                // the page's own screen now that it is loaded.
                val overlay = pendingHomeOverlay
                if (url != null && url.contains("android_asset/home.html") && overlay != null) {
                    pendingHomeOverlay = null
                    overlayShowing = true
                    try {
                        webView.evaluateJavascript(overlayOpenJs(overlay), null)
                    } catch (_: Exception) {}
                }
                if (!incognitoMode) {
                    try { CookieManager.getInstance().flush() } catch (_: Exception) {}
                } else {
                    try {
                        CookieManager.getInstance().setAcceptCookie(false)
                        CookieManager.getInstance().removeAllCookies(null)
                        view?.clearFormData()
                    } catch (_: Exception) {}
                }
                if (url != null && url.contains("android_asset/home.html")) injectHomeIcons()
                if (url != null && url.contains("android_asset/terms.html")) {
                    if (isTermsAccepted()) {
                        view?.evaluateJavascript(
                            "try { localStorage.setItem('pulse_horizon_terms_accepted_v1', 'true'); var ov = document.getElementById('firstVisitOverlay'); if (ov) ov.classList.remove('active'); } catch(e){}",
                            null
                        )
                    } else {
                        view?.evaluateJavascript(
                            "try { localStorage.removeItem('pulse_horizon_terms_accepted_v1'); var ov = document.getElementById('firstVisitOverlay'); if (ov) ov.classList.add('active'); } catch(e){}",
                            null
                        )
                    }
                }
                // v84: we just arrived at a tab - put its scroll and typed text back
                if (pendingRestore) {
                    pendingRestore = false
                    restoreTabState()
                }
                scheduleBlankWatchdog(url)
                // v47: immersive browsing — once a page is open, the URL bar
                // and the system status bar step aside and the website takes
                // the whole screen. Touch the top of the screen to bring the
                // bar back (ready for a new URL).
                val manualGraceActive = System.currentTimeMillis() - lastManualShowAt < 2500L
                if (!urlBar.hasFocus() && !manualGraceActive) hideChrome(force = false)
                // v58: re-check shortly after the page settles - the URL bar
                // can still hold focus from typing when onPageFinished fires,
                // which used to leave the bar stuck on a fully loaded page.
                urlBar.postDelayed({
                    val stillGrace = System.currentTimeMillis() - lastManualShowAt < 2500L
                    if (!urlBar.hasFocus() && !stillGrace && !isFinishing) hideChrome(force = false)
                }, 600L)
                // Ensure hooks are alive even if page re-evaluated or dynamically modified
                view?.evaluateJavascript(getBlobInterceptionScript(), null)
                if (url != null && (url.startsWith("http://") || url.startsWith("https://"))) {
                    view?.evaluateJavascript(getMediaAndAudioTapScript(), null)
                    val tapFlag = if (musicAnimEnabled) "true" else "false"
                    view?.evaluateJavascript("try{window.__phAudioTapActive=$tapFlag;}catch(_){}", null)
                }
                // Bound the on-disk cache footprint cleanly in the background
                checkCacheBudget()
                // Live DOM favicon extraction (catches AI Studio / Vite SVG / authenticated icons)
                if (url != null && (url.startsWith("http://") || url.startsWith("https://"))) {
                    val finishedUrl = url
                    val finishedTitle = view?.title
                    val hostKey = normalizeIconHost(finishedUrl)
                    if (!incognitoMode && hostKey.isNotEmpty() && !capturedIconHostsThisSession.contains(hostKey)) {
                        webView.postDelayed({
                            if (!isFinishing && !incognitoMode && webView.url == finishedUrl) {
                                extractPageFaviconToBridge(webView)
                            }
                        }, 700L)
                    }
                    webView.postDelayed({
                        if (!isFinishing && webView.url == finishedUrl && !overlayShowing) {
                            articleTranslateController.checkAndOfferIfArticle(webView, finishedUrl)
                        }
                    }, 380L)
                } else {
                    articleTranslateController.hidePill()
                }
            }

            // Issue 1: the old code injected a viewport meta with width=1100
            // AFTER the page had already laid out and WebView had computed its
            // initial fit-zoom. Changing the viewport post-layout never
            // re-triggers the overview fit, so the page rendered wider than
            // the screen and the user had to pinch-zoom out manually.
            // Desktop mode is now driven purely by the desktop User-Agent +
            // useWideViewPort + loadWithOverviewMode, which lets WebView size
            // and fit the page correctly at load time.

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                var url = request?.url?.toString() ?: return false

                if (url.contains("myaccount.google.com")) {
                    if (accountChooserActive) {
                        accountChooserActive = false
                        accountReturnHome = false
                        view?.loadUrl(homeUrl)
                        return true
                    }
                }
                // v142: same as above, for the redirect path
                if (accountFlowLive() && accountReturnHome &&
                    url.contains("google.com") &&
                    !url.contains("AccountChooser") && !url.contains("accounts.google.com")
                ) {
                    accountChooserActive = false
                    accountReturnHome = false
                    view?.loadUrl(homeUrl)
                    return true
                }
                // v143: same as above, for the redirect path
                if (accountChooserActive &&
                    !url.contains("google.com") && !url.startsWith("file://")
                ) {
                    accountChooserActive = false
                    accountReturnHome = false
                }
                if (url.contains("accounts.google.com/AccountChooser")) {
                    accountChooserActive = true
                }

                // v166: ONE handler for every pulse:// action. There used to
                // be two identical copies of the tab block here (the second
                // unreachable), and no handler at all for "new tab" - which is
                // exactly why the home screen's New Tab button did nothing.
                if (url.startsWith("pulse://")) {
                    handlePulseUrl(url, view)
                    return true
                }

                // v123: a page loaded from file:// cannot navigate to another
                // file:// on modern Android - the platform blocks it - so the
                // bundled terms page's Submit hops to this marker URL instead
                // and the app loads the home page itself. file -> https is
                // always allowed, so this route cannot be blocked.
                if (url.startsWith("https://pulse-horizon.local/")) {
                    onTermsAccepted()
                    return true
                }

                // v121: the welcome page (terms + Get Started) finishes with
                // window.location.replace('https://www.google.com'). That single
                // hop is why the app opened Google instead of the home page.
                // Send it to the home page instead. Scoped tightly: only while
                // we are LEAVING the feedback/welcome page, and only for a bare
                // google.com - a user typing google.com is never touched.
                val leavingFeedback = (view?.url ?: "").startsWith(feedbackUrl)
                if (leavingFeedback &&
                    (url == "https://www.google.com" || url == "https://www.google.com/")
                ) {
                    view?.loadUrl(homeUrl)
                    return true
                }

                if (isDesktopMode && url.contains("://m.")) {
                    url = url.replace("://m.", "://www.")
                    view?.loadUrl(url)
                    return true
                }

                if (url.startsWith("blob:")) {
                    executeDownload(
                        DownloadTask(
                            url,
                            if (isDesktopMode) desktopUserAgent else defaultUserAgent,
                            "",
                            ""
                        )
                    )
                    return true
                }

                if (url.startsWith("http://") || url.startsWith("https://")) {
                    var rewrittenUrl = url
                    if (stripTrackingParamsEnabled) {
                        rewrittenUrl = BrowserPrivacyExtras.stripTrackingParams(rewrittenUrl)
                    }
                    if (httpsOnlyEnabled && rewrittenUrl.startsWith("http://", ignoreCase = true)) {
                        val upgraded = BrowserPrivacyExtras.upgradeToHttpsIfNeeded(rewrittenUrl, true, httpExceptionHosts)
                        if (upgraded != rewrittenUrl) {
                            httpsUpgradedHosts.add(BrowserPrivacyExtras.extractHostLower(upgraded))
                            rewrittenUrl = upgraded
                        }
                    }
                    if (rewrittenUrl != url) {
                        view?.loadUrl(rewrittenUrl)
                        return true
                    }
                    return false
                }
                if (url.startsWith("about:blank")) {
                    return false
                }

                try {
                    val intent = if (url.startsWith("intent:")) {
                        Intent.parseUri(url, Intent.URI_INTENT_SCHEME).apply {
                            // Never let a web page direct-launch a specific app
                            // component through an intent:// link.
                            component = null
                        }
                    } else {
                        Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    }
                    if (intent.resolveActivity(packageManager) != null) {
                        startActivity(intent)
                        return true
                    }
                    val fallback = intent.getStringExtra("browser_fallback_url")
                    if (!fallback.isNullOrEmpty() && fallback.startsWith("http")) {
                        view?.loadUrl(fallback)
                        return true
                    }
                    // Issue 2: intent:// links carry the real https URL in their
                    // data — recover it so navigations (e.g. Google AI Mode)
                    // never die silently when no app can handle the intent.
                    val embedded = intent.dataString
                    if (embedded != null &&
                        (embedded.startsWith("http://") || embedded.startsWith("https://"))
                    ) {
                        view?.loadUrl(embedded)
                        return true
                    }
                } catch (_: Exception) {}
                return true
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val url = request?.url ?: return null
                val host = url.host ?: ""

                val urlStr = url.toString()
                if (urlStr.startsWith("file:///android_asset/icons/")) {
                    val fileName = urlStr.substringAfter("file:///android_asset/icons/").substringBefore("?").substringBefore("#")
                    val iconHost = normalizeIconHost(fileName.removeSuffix(".png").removeSuffix(".svg").removeSuffix(".webp").removeSuffix(".ico"))
                    val fileKey = safeIconFileKey(iconHost)
                    try {
                        val stream = assets.open("icons/$fileName")
                        val mime = if (fileName.endsWith(".svg", true)) "image/svg+xml" else "image/png"
                        return WebResourceResponse(mime, null, stream)
                    } catch (_: Exception) {}
                    try {
                        val dir = File(filesDir, "homeicons")
                        val cachedSvg = File(dir, "$fileKey.svg")
                        if (cachedSvg.exists() && cachedSvg.length() > 0L) {
                            return WebResourceResponse("image/svg+xml", "UTF-8", java.io.FileInputStream(cachedSvg))
                        }
                        val cachedPng = File(dir, "$fileKey.png")
                        if (cachedPng.exists() && cachedPng.length() > 0L) {
                            return WebResourceResponse("image/png", null, java.io.FileInputStream(cachedPng))
                        }
                    } catch (_: Exception) {}
                    try {
                        val fromApp = appIconFor(iconHost)
                        if (fromApp != null && fromApp.isNotEmpty()) {
                            saveCachedIconBytes(iconHost, fromApp, "png")
                            return WebResourceResponse("image/png", null, ByteArrayInputStream(fromApp))
                        }
                    } catch (_: Exception) {}
                    return WebResourceResponse("image/png", "UTF-8", 404, "Not Found", null, ByteArrayInputStream(ByteArray(0)))
                }

                val decision = PrivacyShieldModule.evaluateRequest(
                    requestUrl = urlStr,
                    requestHost = host,
                    pageUrl = currentWebUrl,
                    isMainFrame = request.isForMainFrame,
                    blockerEnabled = adBlockEnabled,
                    userBlockHosts = userBlockHosts,
                    userAllowHosts = userAllowHosts,
                    refererUrl = request.requestHeaders?.get("Referer")
                )
                if (decision.shouldBlock) {
                    blockedCount++
                    PrivacyShieldModule.recordBlockedRequest(host, decision)
                    // Empty 200 + permissive CORS: pages XHR/load these tracking
                    // endpoints cross-origin. A CORS-less empty response makes
                    // scripts stall or retry; ACAO:* completes cleanly without data.
                    val mime = if (decision.isScriptMime) "application/javascript" else "text/plain"
                    val body = if (decision.isScriptMime) "/* blocked */".toByteArray(Charsets.UTF_8) else ByteArray(0)
                    return WebResourceResponse(mime, "utf-8", ByteArrayInputStream(body)).apply {
                        responseHeaders = mapOf("Access-Control-Allow-Origin" to "*")
                    }
                }

                // Desktop mode: responsive sites choose mobile/desktop layout by
                // VIEWPORT WIDTH, not by User-Agent — so the desktop UA alone
                // leaves them looking mobile. Rewrite the viewport meta inside
                // the HTML BEFORE the renderer lays the page out (the old
                // post-layout JS injection is what caused the zoom-in bug).
                if (isDesktopMode && request.isForMainFrame &&
                    request.method.equals("GET", ignoreCase = true) &&
                    (url.scheme == "https" || url.scheme == "http")
                ) {
                    val rewritten = forceDesktopViewport(url.toString(), request.requestHeaders)
                    if (rewritten != null) return rewritten
                    // fall through — on any failure WebView loads it normally
                }

                return super.shouldInterceptRequest(view, request)
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                val deadView = view ?: webView
                val lastUrl = deadView.url?.takeIf { it.isNotEmpty() } ?: urlBar.text?.toString()?.takeIf { it.isNotEmpty() } ?: "https://www.google.com"
                try {
                    (deadView.parent as? ViewGroup)?.removeView(deadView)
                    deadView.destroy()
                } catch (_: Exception) {}

                if (deadView === webView) {
                    val didCrash = detail?.didCrash() == true
                    webView = WebView(this@MainActivity).apply {
                        layoutParams = FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT
                        )
                        if (didCrash) {
                            // If renderer process crashed, fallback to software rendering
                            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                        }
                    }
                    rootLayout.addView(webView, 0)
                    attachWebViewPullToRefresh(webView)
                    attachWebViewScrollBlurListener(webView)
                    updateWebViewTopMargin()
                    applyStrictEngineSettings()
                    attachWebViewClientsAndBridges(webView)
                    registerDocumentStartHooks()
                    webView.loadUrl(lastUrl)
                }
                return true
            }

            // Issue 3: remember when the main document itself failed with a
            // connectivity-type error, so the network callback can retry once
            // data comes back.
            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    val failedUrl = request.url?.toString()
                    val errCode = error?.errorCode
                    val failedHost = BrowserPrivacyExtras.extractHostLower(failedUrl)
                    val isHttpsUpgradeFailure = httpsOnlyEnabled &&
                        failedUrl != null &&
                        failedUrl.startsWith("https://", ignoreCase = true) &&
                        failedHost in httpsUpgradedHosts &&
                        (errCode == WebViewClient.ERROR_FAILED_SSL_HANDSHAKE ||
                            errCode == WebViewClient.ERROR_CONNECT ||
                            errCode == WebViewClient.ERROR_TIMEOUT ||
                            errCode == WebViewClient.ERROR_IO ||
                            errCode == WebViewClient.ERROR_UNKNOWN)

                    if (isHttpsUpgradeFailure && failedUrl != null) {
                        httpsUpgradedHosts.remove(failedHost)
                        val b = AlertDialog.Builder(this@MainActivity, dialogTheme())
                            .setTitle("HTTPS Unavailable")
                            .setMessage("$failedHost failed to load over HTTPS.\n\nLoad the unencrypted HTTP page for this session?")
                            .setPositiveButton("Load HTTP anyway") { _, _ ->
                                httpExceptionHosts.add(failedHost)
                                webView.loadUrl("http://" + failedUrl.substring(8))
                            }
                            .setNegativeButton("Go Back") { _, _ ->
                                AppleMotion.hapticSelection(webView)
                                if (webView.canGoBack()) webView.goBack() else showOfflinePage()
                            }
                        showStyledDialog(b)
                    } else {
                        val offline = when (errCode) {
                            WebViewClient.ERROR_HOST_LOOKUP,
                            WebViewClient.ERROR_CONNECT,
                            WebViewClient.ERROR_TIMEOUT,
                            WebViewClient.ERROR_IO,
                            WebViewClient.ERROR_UNKNOWN -> true
                            else -> false
                        }
                        mainFrameFailedOffline = offline
                        if (offline) lastFailedUrl = failedUrl
                        // v135: instead of the WebView's own error screen - which is
                        // a black page in this app - show something readable.
                        if (offline) showOfflinePage()
                    }
                }
                try {
                    reloadIndicator.stopSpinning()
                    progressBar.isIndeterminate = false
                    progressBar.visibility = View.GONE
                } catch (_: Exception) {}
            }
        }
    }

    // AI Overview → AI Mode popups carry a heavy "continuation" URL — session
    // tokens tying the new view to the Overview conversation. Google's backend
    // STALLS the first answer-stream for such continuation URLs (the 2-5 minute
    // black page), while the CLEAN search URL (?q=...&udm=50) loads fast
    // (user-verified: the AI Mode tab bar and direct google.com/ai are always
    // fast, and both of those also go through the same popup capture). So when
    // a popup targets AI Mode, rebuild the clean URL for the same query —
    // same answer, no stall, and back-navigation still works. Non-AI-Mode
    // popups are captured untouched.
    private fun normalizeAiModeUrl(url: String): String {
        return try {
            val u = Uri.parse(url)
            if (u.getQueryParameter("udm") == "50") {
                val q = u.getQueryParameter("q")
                if (!q.isNullOrEmpty()) {
                    return "https://www.google.com/search?q=" + Uri.encode(q) + "&udm=50"
                }
            }
            url
        } catch (_: Exception) {
            url
        }
    }

    // ---- Blank-page watchdog (v12) ----
    // User-recorded bug: a Google search page downloaded everything but never
    // rendered — blank screen with Google's small spinner for minutes, network
    // idle (0.00 KB/s). The exact trigger varies (stale cache entry from the
    // session cache, a stalled in-page view transition, a Google flake), so
    // instead of guessing: RECOVER. 12s after a google.com/search page starts
    // (re-armed after it finishes), if the view has no scrollable content at
    // all — a real results page ALWAYS scrolls — reload once with the HTTP
    // cache bypassed. Max 2 attempts per URL, so it can never loop.
    private val blankCheckRunnable = object : Runnable {
        override fun run() {
            val url = webView.url ?: return
            if (url.contains("google.com/search") &&
                !webView.canScrollVertically(1) &&
                !webView.canScrollVertically(-1) &&
                watchdogAttempts < 2
            ) {
                watchdogAttempts++
                // Step 1: render-kick — the user-verified cure (pausing and
                // resuming the app unfreezes the page without reloading it).
                kickRenderer()
                // Step 2: if STILL blank 6s later, reload with the network
                // cache bypassed.
                webView.postDelayed({
                    if (webView.url == url &&
                        !webView.canScrollVertically(1) &&
                        !webView.canScrollVertically(-1)
                    ) {
                        Toast.makeText(applicationContext, "Page appeared blank — retrying", Toast.LENGTH_SHORT).show()
                        val oldMode = webView.settings.cacheMode
                        webView.settings.cacheMode = WebSettings.LOAD_NO_CACHE
                        webView.reload()
                        webView.postDelayed({
                            if (webView.settings.cacheMode == WebSettings.LOAD_NO_CACHE) {
                                webView.settings.cacheMode = oldMode
                            }
                        }, 8_000L)
                    }
                }, 6_000L)
            }
        }
    }

    // Reproduces the user's verified cure programmatically: pause the WebView
    // for ~120ms and resume it. This is the standard workaround for the Chromium
    // WebView compositor stall where a loaded page stops repainting entirely
    // (frozen spinner, no animation, network idle) until the app is backgrounded
    // and foregrounded (pressing Recents and returning).
    private fun kickRenderer() {
        try {
            webView.onPause()
            webView.postDelayed({
                try {
                    webView.onResume()
                    webView.invalidate()
                } catch (_: Exception) {}
            }, 120L)
        } catch (_: Exception) {}
    }

    // ---- Bounded session cache (v16, fixed v20) ----
    // The LOAD_DEFAULT session cache (v10) makes repeat AI Mode / site loads
    // fast, but it collects data on disk with no system-side size limit —
    // the user watched it grow in App Info. So: after each page load, measure
    // our full on-disk footprint on a background thread; above cacheBudgetBytes (64 MB), flush.


    // v47: immersive browsing. hideChrome() hands the whole screen to the
    // website (URL bar + Android status bar step aside, swipe gestures keep
    // working). Touching the top strip calls it back up, focused on an empty
    // URL bar, keyboard ready — the v45 tap-to-clear behavior chains into
    // this perfectly. Zero RAM/battery cost: pure visibility flags.
    private fun hideChrome(force: Boolean = false) {
        if (!force && !activeAutoHide()) return
        if (findInPageController.isOpen) return
        if (imeVisible) return
        chromeToggleGen++
        val gen = chromeToggleGen
        chromeHidden = true

        if (!::topChromeWrapper.isInitialized || !::topBar.isInitialized) return
        if (topBar.visibility != View.VISIBLE && (!::tabStrip.isInitialized || tabStrip.visibility != View.VISIBLE)) {
            updateWebViewTopMargin()
            return
        }

        val reduced = AppleMotion.isReducedMotion(this)
        val slideDist = topChromeWrapper.height.takeIf { it > 0 }?.toFloat()
            ?: (58f * resources.displayMetrics.density)

        if (reduced) {
            topChromeWrapper.animate().cancel()
            topChromeWrapper.translationY = 0f
            topChromeWrapper.alpha = 1f
            topBar.visibility = View.GONE
            topBarBlurView?.visibility = View.GONE
            if (::tabStrip.isInitialized) tabStrip.visibility = View.GONE
            updateWebViewTopMargin()
            return
        }

        // Expand WebView smoothly while topChromeWrapper glides out above it
        updateWebViewTopMargin()
        topChromeWrapper.animate().cancel()
        topChromeWrapper.animate()
            .translationY(-slideDist)
            .alpha(0f)
            .setDuration(180L)
            .setInterpolator(android.view.animation.DecelerateInterpolator(2.0f))
            .withEndAction {
                if (gen == chromeToggleGen && chromeHidden && !isFinishing) {
                    topBar.visibility = View.GONE
                    topBarBlurView?.visibility = View.GONE
                    if (::tabStrip.isInitialized) tabStrip.visibility = View.GONE
                    topChromeWrapper.translationY = 0f
                    topChromeWrapper.alpha = 1f
                    updateWebViewTopMargin()
                }
            }
            .start()
    }

    private fun showChrome() {
        chromeToggleGen++
        chromeHidden = false
        if (!::topChromeWrapper.isInitialized || !::topBar.isInitialized) return

        val wasHidden = topBar.visibility != View.VISIBLE
        topChromeWrapper.animate().cancel()
        topBar.visibility = View.VISIBLE
        if (GlassUiHelper.isSuperGlass(themeMode)) {
            topBar.post {
                if (!chromeHidden && topBar.visibility == View.VISIBLE) {
                    topBarBlurView?.visibility = View.VISIBLE
                    topBarBlurView?.scheduleRefresh(24L)
                }
            }
        }
        if (::tabStrip.isInitialized) tabStrip.visibility = View.VISIBLE
        updateWebViewTopMargin()

        if (wasHidden && !AppleMotion.isReducedMotion(this)) {
            val slideDist = topChromeWrapper.height.takeIf { it > 0 }?.toFloat()
                ?: (58f * resources.displayMetrics.density)
            topChromeWrapper.translationY = -slideDist
            topChromeWrapper.alpha = 0f
            AppleMotion.springTranslationY(topChromeWrapper, 0f, AppleMotion.SpringSpec.SNAPPY) {
                if (!chromeHidden && GlassUiHelper.isSuperGlass(themeMode)) {
                    topBarBlurView?.scheduleRefresh(16L)
                }
            }
            AppleMotion.springAlpha(topChromeWrapper, 1f, AppleMotion.SpringSpec.SNAPPY)
        } else {
            topChromeWrapper.translationY = 0f
            topChromeWrapper.alpha = 1f
        }

        try {
            val current = webView.url
            if (!current.isNullOrEmpty()) {
                urlBar.setText(if (current.startsWith("file:///android_asset/")) "" else current)
            }
        } catch (_: Exception) {}
    }

    private fun isPointInsideView(view: View?, rawX: Float, rawY: Float): Boolean {
        if (view == null || view.visibility != View.VISIBLE || view.width <= 0 || view.height <= 0) {
            return false
        }
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        return rawX >= loc[0] && rawX <= loc[0] + view.width &&
            rawY >= loc[1] && rawY <= loc[1] + view.height
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (swallowDoubleTapGesture) {
            val action = ev.actionMasked
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                swallowDoubleTapGesture = false
            }
            return true
        }

        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            val modalBlocking = imeVisible || threeDotMenuOpen || overlayShowing || switcherModalOpen ||
                diskVisualizerOverlay != null || weatherOverlay != null || appLockOverlay != null
            if (modalBlocking) {
                lastStripTap = 0L
                return super.dispatchTouchEvent(ev)
            }

            val hitInteractiveBtn = !chromeHidden && ::topBar.isInitialized && topBar.visibility == View.VISIBLE && (
                isPointInsideView(if (::menuBtn.isInitialized) menuBtn else null, ev.rawX, ev.rawY) ||
                    isPointInsideView(if (::tabCountBtn.isInitialized) tabCountBtn else null, ev.rawX, ev.rawY) ||
                    isPointInsideView(if (::homeBtn.isInitialized) homeBtn else null, ev.rawX, ev.rawY) ||
                    isPointInsideView(clearSearchBtn, ev.rawX, ev.rawY) ||
                    isPointInsideView(goSearchBtn, ev.rawX, ev.rawY) ||
                    isPointInsideView(searchLeadingBtn, ev.rawX, ev.rawY) ||
                    (isPointInsideView(urlBar, ev.rawX, ev.rawY) && urlBar.hasFocus())
                )

            if (hitInteractiveBtn) {
                lastStripTap = 0L
                return super.dispatchTouchEvent(ev)
            }

            val dp = resources.displayMetrics.density
            val topInset = if (::rootLayout.isInitialized) rootLayout.paddingTop else 0
            val barBottom = if (::topChromeWrapper.isInitialized && topBar.visibility == View.VISIBLE) {
                val loc = IntArray(2)
                topChromeWrapper.getLocationOnScreen(loc)
                (loc[1] + topChromeWrapper.height).toFloat()
            } else {
                topInset.toFloat()
            }

            val zoneTop = 0f
            val zoneBottom = if (chromeHidden) {
                topInset + (96f * dp)
            } else {
                maxOf(topInset + (96f * dp), barBottom + (56f * dp))
            }

            if (ev.rawY in zoneTop..zoneBottom) {
                val now = System.currentTimeMillis()
                val tapDist = kotlin.math.hypot((ev.rawX - lastStripTapX).toDouble(), (ev.rawY - lastStripTapY).toDouble())
                val maxDist = (52f * dp).toDouble()
                if (lastStripTap > 0L && (now - lastStripTap) < 420L && tapDist <= maxDist) {
                    lastStripTap = 0L
                    swallowDoubleTapGesture = true
                    // Cancel any in-flight first-tap / WebView touch sequence cleanly
                    try {
                        val cancelEv = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                        super.dispatchTouchEvent(cancelEv)
                        cancelEv.recycle()
                    } catch (_: Exception) {}

                    if (::topChromeWrapper.isInitialized) AppleMotion.hapticSnap(topChromeWrapper)
                    if (chromeHidden) {
                        lastManualShowAt = now
                        showChrome()
                    } else {
                        if (urlBar.hasFocus()) urlBar.clearFocus()
                        hideChrome(force = true)
                    }
                    return true
                }
                lastStripTap = now
                lastStripTapX = ev.rawX
                lastStripTapY = ev.rawY
            } else {
                lastStripTap = 0L
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    // v20 fix: clearCache() alone only purges the HTTP cache — the heavy
    // stuff under app_webview (Service Worker CacheStorage, GPUCache,
    // Code Cache) survived it, so the budget kept tripping while the
    // footprint never shrank. The flush now also runs the same deep clean
    // the exit-wipe uses. Cookies/login/history are untouched; the
    // exit-wipe still erases everything on close.
    private fun checkCacheBudget() {
        navigationCounter++
        if (navigationCounter % 8 != 0) return
        if (cacheCheckBusy) return
        cacheCheckBusy = true
        Thread {
            try {
                val dirs = mutableListOf<File>(cacheDir, codeCacheDir)
                externalCacheDir?.let { dirs.add(it) }
                val webviewDir = File(applicationInfo.dataDir, "app_webview")
                if (webviewDir.isDirectory) dirs.add(webviewDir)
                var total = 0L
                for (d in dirs) total += dirSize(d)
                if (total > cacheBudgetBytes) {
                    runOnUiThread {
                        try {
                            webView.clearCache(true)
                            WebStorage.getInstance().deleteAllData()
                        } catch (_: Exception) {}
                    }
                    try {
                        cleanDir(cacheDir)
                        cleanDir(codeCacheDir)
                        externalCacheDir?.let { cleanDir(it) }
                    } catch (_: Exception) {}
                    // v44: restored from v39 — the deep Chromium clean. clearCache
                    // + WebStorage miss Code Cache and GPUCache (the heaviest,
                    // fully re-creatable folders under app_webview).
                    try { cleanChromiumCache(webviewDir) } catch (_: Exception) {}
                }
            } catch (_: Exception) {
            } finally {
                cacheCheckBusy = false
            }
        }.start()
    }

    private fun dirSize(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        var size = 0L
        dir.listFiles()?.forEach {
            size += if (it.isDirectory) dirSize(it) else it.length()
        }
        return size
    }

    private fun scheduleBlankWatchdog(url: String?) {
        webView.removeCallbacks(blankCheckRunnable)
        if (url == null || !url.contains("google.com/search")) return
        if (watchdogUrl != url) {
            watchdogUrl = url
            watchdogAttempts = 0
        }
        webView.postDelayed(blankCheckRunnable, 12_000L)
    }

    // Issue 3: auto-recover from "webpage not available". Register a single
    // system network callback (no polling, no threads of our own — effectively
    // zero RAM). When a network becomes available and the last main-frame load
    // failed with a connectivity error, reload once.
    // v33: document-start instrumentation (from the Gemini engineering
    // report — the genuinely correct root-cause fix). Diagnosis: sites
    // create a blob: URL, fire the download click, then revoke the URL in
    // the SAME JS frame — while Android's download pipeline is still
    // catching up asynchronously. By the time we fetch the blob, the page
    // has already invalidated it → "site blocked the download". Fix:
    // hooks installed BEFORE any page script runs —
    //   - createObjectURL: keep a live reference to every Blob created
    //   - revokeObjectURL: defer the actual revocation by 45s so the
    //     download has time to read the bytes
    // Registered for ALL origins (a generic browser capability, no
    // site-specific targeting) and silently skipped on system WebViews
    // too old to support document-start scripts.
    private fun getBlobInterceptionScript(): String {
        return """
            (function() {
                try {
                    if (window.__pulseBlobHookInstalled) return;
                    window.__pulseBlobHookInstalled = true;
                    // v65: this guard Set used to be added to and never cleaned,
                    // so a URL stayed 'already downloading' forever and later
                    // failures were swallowed. Cleared on any completion.
                    window.__pulseStreamDone = function() {
                        try { if (window.__activeBlobStreams) window.__activeBlobStreams.clear(); } catch (_) {}
                    };
                    window.__blobRegistry = window.__blobRegistry || new Map();
                    window.__blobFilenames = window.__blobFilenames || new Map();
                    window.__activeBlobStreams = window.__activeBlobStreams || new Set();

                    function streamBlobWithBridge(BR, blob, customMime, customName) {
                        if (!BR || !blob) return;
                        var CHUNK = 262144;
                        var mime = customMime || blob.type || 'application/octet-stream';
                        var size = blob.size || 0;
                        var offset = 0;
                        var fileName = customName || '';

                        function next() {
                            var slice = blob.slice(offset, offset + CHUNK);
                            var reader = new FileReader();
                            reader.onloadend = function() {
                                if (reader.readyState === FileReader.DONE) {
                                    var s = reader.result;
                                    var b64 = s.substring(s.indexOf(',') + 1);
                                    BR.processBlobChunk(b64, mime, offset, size);
                                    offset += CHUNK;
                                    if (offset < size) {
                                        setTimeout(next, 0);
                                    } else {
                                        if (BR.finishBlobWithName) {
                                            window.__pulseStreamDone(); BR.finishBlobWithName(mime, size, fileName);
                                        } else {
                                            window.__pulseStreamDone(); BR.finishBlob(mime, size);
                                        }
                                    }
                                }
                            };
                            reader.readAsDataURL(slice);
                        }

                        if (size > 0) {
                            next();
                        } else {
                            if (BR.finishBlobWithName) {
                                window.__pulseStreamDone(); BR.finishBlobWithName(mime, 0, fileName);
                            } else {
                                window.__pulseStreamDone(); BR.finishBlob(mime, 0);
                            }
                        }
                    }

                    // Standard W3C File System Access API polyfill (used by modern web apps like Google AI Studio)
                    if (!window.showSaveFilePicker || !window.__pulseSavePickerHooked) {
                        try {
                            window.showSaveFilePicker = async function(options) {
                                var suggestedName = (options && options.suggestedName) || 'project.zip';
                                var BR = window.AndroidBlobBridge || (window.top && window.top.AndroidBlobBridge);
                                return {
                                    kind: 'file',
                                    name: suggestedName,
                                    getFile: async function() { return new Blob([], { type: 'application/zip' }); },
                                    queryPermission: async function() { return 'granted'; },
                                    requestPermission: async function() { return 'granted'; },
                                    createWritable: async function() {
                                        var chunks = [];
                                        return {
                                            write: async function(data) {
                                                if (data) {
                                                    if (data.type === 'write' && data.data !== undefined) {
                                                        chunks.push(data.data);
                                                    } else {
                                                        chunks.push(data);
                                                    }
                                                }
                                            },
                                            seek: async function() {},
                                            truncate: async function() {},
                                            close: async function() {
                                                var blob = new Blob(chunks, { type: 'application/zip' });
                                                if (BR) {
                                                    streamBlobWithBridge(BR, blob, 'application/zip', suggestedName);
                                                }
                                            }
                                        };
                                    }
                                };
                            };
                            window.__pulseSavePickerHooked = true;
                        } catch (_) {}
                    }

                    // Direct anchor download capture:
                    // Captures <a download> clicks synchronously at the moment of trigger,
                    // streaming the file cleanly and preventing duplicate download attempts.
                    function captureAnchorDownload(a, event) {
                        try {
                            if (!a) return;
                            var href = a.href || a.getAttribute('href') || '';
                            if (!href || href.indexOf('blob:') !== 0) return;
                            var downloadAttr = a.getAttribute('download') || a.download || '';
                            var filename = downloadAttr.trim();
                            if (!filename || filename === 'true') {
                                try {
                                    var p = new URL(href).pathname;
                                    filename = (window.__blobFilenames && (window.__blobFilenames.get(href) || window.__blobFilenames.get(p))) || 'project.zip';
                                } catch (_) {
                                    filename = 'project.zip';
                                }
                            }
                            if (filename && filename !== 'true') {
                                window.__blobFilenames.set(href, filename);
                                try {
                                    var p = new URL(href).pathname;
                                    if (p) window.__blobFilenames.set(p, filename);
                                } catch (_) {}
                            }

                            if (window.__activeBlobStreams && window.__activeBlobStreams.has(href)) {
                                if (event && typeof event.preventDefault === 'function') event.preventDefault();
                                return;
                            }
                            window.__activeBlobStreams = window.__activeBlobStreams || new Set();
                            window.__activeBlobStreams.add(href);

                            // Cancel default navigation to prevent WebView from firing a second duplicate download
                            if (event && typeof event.preventDefault === 'function') {
                                event.preventDefault();
                            }

                            var win = a.ownerDocument ? (a.ownerDocument.defaultView || window) : window;
                            var BR = win.AndroidBlobBridge || window.AndroidBlobBridge || (window.top && window.top.AndroidBlobBridge);
                            if (!BR) return;

                            function startStream(b) {
                                if (!b) return;
                                streamBlobWithBridge(BR, b, b.type, filename);
                            }

                            // 1. Check registry
                            var regBlob = (window.__blobRegistry && window.__blobRegistry.get(href)) ||
                                          (win.__blobRegistry && win.__blobRegistry.get(href)) ||
                                          (window.top && window.top.__blobRegistry && window.top.__blobRegistry.get(href));
                            if (regBlob) {
                                startStream(regBlob);
                                return;
                            }

                            // 2. Fetch immediately while the blob is alive
                            win.fetch(href).then(function(res) {
                                if (!res.ok && res.status !== 0) throw new Error('HTTP ' + res.status);
                                return res.blob();
                            }).then(function(b) {
                                if (b) {
                                    if (window.__blobRegistry) window.__blobRegistry.set(href, b);
                                    startStream(b);
                                }
                            }).catch(function() {
                                try {
                                    var xhr = new win.XMLHttpRequest();
                                    xhr.open('GET', href, true);
                                    xhr.responseType = 'blob';
                                    xhr.onload = function() {
                                        if (xhr.response) {
                                            if (window.__blobRegistry) window.__blobRegistry.set(href, xhr.response);
                                            startStream(xhr.response);
                                        }
                                    };
                                    xhr.onerror = function() {
                                        if (window.__lastZipBlob) {
                                            startStream(window.__lastZipBlob);
                                        }
                                    };
                                    xhr.send();
                                } catch (_) {
                                    if (window.__lastZipBlob) {
                                        startStream(window.__lastZipBlob);
                                    }
                                }
                            });
                        } catch (_) {}
                    }

                    var origClick = HTMLAnchorElement.prototype.click;
                    if (origClick && !origClick.__pulseHooked) {
                        HTMLAnchorElement.prototype.click = function() {
                            captureAnchorDownload(this, null);
                            return origClick.apply(this, arguments);
                        };
                        HTMLAnchorElement.prototype.click.__pulseHooked = true;
                    }

                    document.addEventListener('click', function(e) {
                        var el = e.target;
                        while (el && el.tagName !== 'A') {
                            el = el.parentElement;
                        }
                        if (el && el.tagName === 'A') {
                            var h = el.href || el.getAttribute('href') || '';
                            if (h.indexOf('blob:') === 0 || el.getAttribute('download') !== null) {
                                captureAnchorDownload(el, e);
                            }
                        }
                    }, true);

                    function installUrlHooks(targetObj) {
                        if (!targetObj) return;
                        var origCreate = targetObj.createObjectURL;
                        if (origCreate && !origCreate.__pulseHooked) {
                            targetObj.createObjectURL = function(blob) {
                                var u = origCreate.call(targetObj, blob);
                                try {
                                    if (blob && (blob instanceof Blob || typeof blob.slice === 'function' || blob.size !== undefined)) {
                                        window.__blobRegistry.set(u, blob);
                                        try {
                                            var p = new URL(u).pathname;
                                            if (p) window.__blobRegistry.set(p, blob);
                                        } catch (_) {}
                                        if (blob.type && blob.type.indexOf('zip') >= 0) {
                                            window.__lastZipBlob = blob;
                                            try { if (window.top) window.top.__lastZipBlob = blob; } catch (_) {}
                                        }
                                        if (blob.name) {
                                            window.__blobFilenames.set(u, blob.name);
                                        }
                                        // Bounded retention (3 min) auto-cleans memory with zero RAM leak
                                        setTimeout(function() {
                                            try {
                                                if (window.__blobRegistry) {
                                                    window.__blobRegistry.delete(u);
                                                    try {
                                                        var p = new URL(u).pathname;
                                                        window.__blobRegistry.delete(p);
                                                    } catch (_) {}
                                                }
                                            } catch (_) {}
                                        }, 180000);
                                    }
                                } catch (e) {}
                                return u;
                            };
                            targetObj.createObjectURL.__pulseHooked = true;
                        }

                        var origRevoke = targetObj.revokeObjectURL;
                        if (origRevoke && !origRevoke.__pulseHooked) {
                            targetObj.revokeObjectURL = function(u) {
                                // Defer revocation by 120s so Android download pipeline has plenty of time
                                setTimeout(function() {
                                    try { origRevoke.call(targetObj, u); } catch (e) {}
                                    try {
                                        if (window.__blobRegistry) {
                                            window.__blobRegistry.delete(u);
                                            try {
                                                var p = new URL(u).pathname;
                                                window.__blobRegistry.delete(p);
                                            } catch (_) {}
                                        }
                                    } catch (_) {}
                                }, 120000);
                            };
                            targetObj.revokeObjectURL.__pulseHooked = true;
                        }
                    }

                    installUrlHooks(window.URL);
                    if (window.webkitURL && window.webkitURL !== window.URL) {
                        installUrlHooks(window.webkitURL);
                    }
                } catch (e) {}
            })();
        """.trimIndent()
    }

    private fun getMediaAndAudioTapScript(): String {
        return """
            (function() {
              try {
                if (window.__phMediaTapInstalled) return;
                window.__phMediaTapInstalled = true;
                window.__phShadowRoots = window.__phShadowRoots || [];
                window.__phMediaEls = window.__phMediaEls || [];
                window.__phAudioCtxs = window.__phAudioCtxs || [];
                window.__phMediaSources = window.__phMediaSources || new Map();
                window.__blobRegistry = window.__blobRegistry || new Map();
                window.__phAudioTapActive = false;

                function hookObjectUrlForMedia(targetObj) {
                  try {
                    if (!targetObj || !targetObj.createObjectURL || targetObj.createObjectURL.__phMseUrlHooked) return;
                    var origCreate = targetObj.createObjectURL;
                    targetObj.createObjectURL = function(obj) {
                      var u = origCreate.call(targetObj, obj);
                      try {
                        if (obj && window.MediaSource && obj instanceof MediaSource) {
                          window.__phMediaSources.set(u, obj);
                          obj.__phBlobUrl = u;
                        } else if (obj && (obj instanceof Blob || typeof obj.slice === 'function')) {
                          window.__blobRegistry.set(u, obj);
                        }
                      } catch (_) {}
                      return u;
                    };
                    targetObj.createObjectURL.__phMseUrlHooked = true;
                  } catch (_) {}
                }
                hookObjectUrlForMedia(window.URL);
                if (window.webkitURL && window.webkitURL !== window.URL) hookObjectUrlForMedia(window.webkitURL);

                if (window.MediaSource && MediaSource.prototype.addSourceBuffer && !MediaSource.prototype.addSourceBuffer.__phHooked) {
                  var origAddSb = MediaSource.prototype.addSourceBuffer;
                  MediaSource.prototype.addSourceBuffer = function(mime) {
                    var sb = origAddSb.apply(this, arguments);
                    try {
                      sb.__phMime = (mime || '').toLowerCase();
                      sb.__phMediaSource = this;
                      sb.__phChunks = [];
                      sb.__phTotalBytes = 0;
                      sb.__phStreamingId = 0;
                      this.__phSourceBuffers = this.__phSourceBuffers || [];
                      this.__phSourceBuffers.push(sb);
                    } catch (_) {}
                    return sb;
                  };
                  MediaSource.prototype.addSourceBuffer.__phHooked = true;

                  var origEndOfStream = MediaSource.prototype.endOfStream;
                  if (origEndOfStream && !origEndOfStream.__phHooked) {
                    MediaSource.prototype.endOfStream = function() {
                      try {
                        var sbs = this.__phSourceBuffers || [];
                        for (var i = 0; i < sbs.length; i++) {
                          if (sbs[i].__phStreamingId > 0 && window.AndroidAudioTap && AndroidAudioTap.finishMseStream) {
                            AndroidAudioTap.finishMseStream(sbs[i].__phStreamingId);
                          }
                        }
                      } catch (_) {}
                      return origEndOfStream.apply(this, arguments);
                    };
                    MediaSource.prototype.endOfStream.__phHooked = true;
                  }
                }

                if (window.SourceBuffer && SourceBuffer.prototype.appendBuffer && !SourceBuffer.prototype.appendBuffer.__phHooked) {
                  var origAppend = SourceBuffer.prototype.appendBuffer;
                  SourceBuffer.prototype.appendBuffer = function(data) {
                    try {
                      if (!this.__phMime || this.__phMime.indexOf('video/') !== 0) {
                        var u8 = null;
                        if (data instanceof ArrayBuffer) u8 = new Uint8Array(data);
                        else if (data && data.buffer) u8 = new Uint8Array(data.buffer, data.byteOffset || 0, data.byteLength || data.buffer.byteLength);
                        if (u8 && u8.length > 0) {
                          var copy = new Uint8Array(u8);
                          this.__phChunks = this.__phChunks || [];
                          this.__phChunks.push(copy);
                          this.__phTotalBytes = (this.__phTotalBytes || 0) + copy.length;
                          while (this.__phTotalBytes > 48 * 1024 * 1024 && this.__phChunks.length > 2) {
                            var dropped = this.__phChunks.splice(1, 1)[0];
                            this.__phTotalBytes -= dropped.length;
                          }
                          if (this.__phStreamingId > 0 && window.AndroidAudioTap && AndroidAudioTap.pushMseChunk) {
                            var step = 24576;
                            for (var off = 0; off < copy.length; off += step) {
                              var slice = copy.subarray(off, Math.min(copy.length, off + step));
                              var bin = '';
                              for (var j = 0; j < slice.length; j++) bin += String.fromCharCode(slice[j]);
                              AndroidAudioTap.pushMseChunk(this.__phStreamingId, btoa(bin));
                            }
                          }
                        }
                      }
                    } catch (_) {}
                    return origAppend.apply(this, arguments);
                  };
                  SourceBuffer.prototype.appendBuffer.__phHooked = true;
                }

                function trackEl(el) {
                  try {
                    if (!el || window.__phMediaEls.indexOf(el) >= 0) return;
                    if (window.__phMediaEls.length > 24) {
                      window.__phMediaEls = window.__phMediaEls.filter(function(x){
                        try { return !x.ended && (!x.paused || x.isConnected); } catch(_) { return false; }
                      });
                    }
                    window.__phMediaEls.push(el);
                  } catch (_) {}
                }

                function pingNative() {
                  try {
                    if (window.AndroidAudioTap && AndroidAudioTap.onMediaStateHint) {
                      AndroidAudioTap.onMediaStateHint();
                    }
                  } catch (_) {}
                }

                if (Element.prototype.attachShadow) {
                  var origAttach = Element.prototype.attachShadow;
                  Element.prototype.attachShadow = function(init) {
                    var sr = origAttach.apply(this, arguments);
                    try {
                      if (window.__phShadowRoots.length > 64) {
                        window.__phShadowRoots = window.__phShadowRoots.filter(function(r){
                          try { return r && r.host && r.host.isConnected; } catch(_) { return false; }
                        });
                      }
                      window.__phShadowRoots.push(sr);
                    } catch (_) {}
                    return sr;
                  };
                }

                if (window.HTMLMediaElement && HTMLMediaElement.prototype.play) {
                  var origPlay = HTMLMediaElement.prototype.play;
                  HTMLMediaElement.prototype.play = function() {
                    trackEl(this);
                    pingNative();
                    return origPlay.apply(this, arguments);
                  };
                }

                if (window.Audio) {
                  var OrigAudio = window.Audio;
                  var WrappedAudio = function(src) {
                    var el = src !== undefined ? new OrigAudio(src) : new OrigAudio();
                    trackEl(el);
                    return el;
                  };
                  WrappedAudio.prototype = OrigAudio.prototype;
                  try { window.Audio = WrappedAudio; } catch (_) {}
                }

                ['play', 'playing', 'pause', 'ended'].forEach(function(ev) {
                  try {
                    document.addEventListener(ev, function(e) {
                      if (e && e.target && (e.target.tagName === 'AUDIO' || e.target.tagName === 'VIDEO')) {
                        trackEl(e.target);
                        pingNative();
                      }
                    }, true);
                  } catch (_) {}
                });

                function attachCtxTap(ctx) {
                  try {
                    if (!ctx || ctx.__phTapAttached || !ctx.createAnalyser) return;
                    ctx.__phTapAttached = true;
                    window.__phAudioCtxs.push(ctx);
                    var analyser = ctx.createAnalyser();
                    analyser.fftSize = 1024;
                    analyser.smoothingTimeConstant = 0.15;
                    ctx.__phAnalyser = analyser;
                    var td = new Float32Array(analyser.fftSize);
                    var sr = ctx.sampleRate || 48000;
                    var lpAlpha = 1 - Math.exp(-2 * Math.PI * 150 / sr);
                    var lp = 0;
                    var lastSent = 0;
                    function pump() {
                      try {
                        var tapActive = window.__phAudioTapActive || (window.AndroidAudioTap && AndroidAudioTap.isEdgeGlowWanted && AndroidAudioTap.isEdgeGlowWanted());
                        if (tapActive && ctx.state === 'running' && window.AndroidAudioTap && AndroidAudioTap.onWebAudioPcmBass) {
                          var now = performance.now();
                          if (now - lastSent >= 18) {
                            lastSent = now;
                            analyser.getFloatTimeDomainData(td);
                            var accB = 0, accF = 0;
                            for (var i = 0; i < td.length; i++) {
                              var s = td[i];
                              lp += lpAlpha * (s - lp);
                              accB += lp * lp;
                              accF += s * s;
                            }
                            var bassRms = Math.sqrt(accB / td.length);
                            var fullRms = Math.sqrt(accF / td.length);
                            AndroidAudioTap.onWebAudioPcmBass(bassRms, fullRms);
                          }
                        }
                      } catch (_) {}
                      if (ctx.state !== 'closed') setTimeout(pump, 20);
                    }
                    setTimeout(pump, 60);
                  } catch (_) {}
                }

                if (window.AudioNode && AudioNode.prototype.connect) {
                  var origConnect = AudioNode.prototype.connect;
                  AudioNode.prototype.connect = function(dest) {
                    var res = origConnect.apply(this, arguments);
                    try {
                      var ctx = this.context;
                      if (ctx && dest === ctx.destination && this !== ctx.__phAnalyser) {
                        attachCtxTap(ctx);
                        if (ctx.__phAnalyser && !this.__phTappedToAnalyser) {
                          this.__phTappedToAnalyser = true;
                          origConnect.call(this, ctx.__phAnalyser);
                        }
                      }
                    } catch (_) {}
                    return res;
                  };
                }
              } catch (_) {}
            })();
        """.trimIndent()
    }

    private fun extractPageFaviconToBridge(targetWebView: WebView) {
        try {
            val js = """
                (function() {
                  try {
                    if (!window.AndroidAudioTap || !AndroidAudioTap.savePageIcon) return;
                    var pageUrl = location.href || '';
                    if (!/^https?:\/\//i.test(pageUrl)) return;
                    var links = document.querySelectorAll('link[rel*="apple-touch-icon"], link[rel~="icon"], link[rel="shortcut icon"], link[rel="manifest"]');
                    var candidates = [];
                    var manifestHref = '';
                    for (var i = 0; i < links.length; i++) {
                      var l = links[i];
                      var rel = (l.getAttribute('rel') || '').toLowerCase();
                      var href = l.href || l.getAttribute('href') || '';
                      if (!href) continue;
                      if (rel.indexOf('manifest') >= 0) { if (!manifestHref) manifestHref = href; continue; }
                      var score = rel.indexOf('apple-touch-icon') >= 0 ? 100 : ((l.type || '').indexOf('svg') >= 0 || /\.svg(\?|$)/i.test(href) ? 90 : 75);
                      var szMatch = (l.getAttribute('sizes') || '').match(/(\d+)x\d+/);
                      if (szMatch) score += Math.min(256, parseInt(szMatch[1], 10) || 0) / 4;
                      candidates.push({ score: score, href: href });
                    }
                    candidates.sort(function(a, b) { return b.score - a.score; });

                    function sendFetched(url) {
                      if (!url) return Promise.resolve(false);
                      if (url.indexOf('data:') === 0) {
                        AndroidAudioTap.savePageIcon(pageUrl, url);
                        return Promise.resolve(true);
                      }
                      return fetch(url, { credentials: 'include' }).then(function(resp) {
                        if (!resp.ok) return false;
                        var ct = (resp.headers.get('content-type') || '').toLowerCase();
                        if (ct.indexOf('svg') >= 0 || /\.svg(\?|$)/i.test(url)) {
                          return resp.text().then(function(txt) {
                            if (txt && txt.indexOf('<svg') >= 0) {
                              AndroidAudioTap.savePageIcon(pageUrl, 'svg:' + txt);
                              return true;
                            }
                            return false;
                          });
                        }
                        return resp.blob().then(function(blob) {
                          if (!blob || blob.size === 0 || blob.size > 450000) return false;
                          return new Promise(function(resolve) {
                            var fr = new FileReader();
                            fr.onloadend = function() {
                              if (typeof fr.result === 'string' && fr.result.indexOf('data:') === 0) {
                                AndroidAudioTap.savePageIcon(pageUrl, fr.result);
                                resolve(true);
                              } else {
                                resolve(false);
                              }
                            };
                            fr.onerror = function() { resolve(false); };
                            fr.readAsDataURL(blob);
                          });
                        });
                      }).catch(function() { return false; });
                    }

                    (async function() {
                      for (var c = 0; c < candidates.length; c++) {
                        if (await sendFetched(candidates[c].href)) return;
                      }
                      if (manifestHref) {
                        try {
                          var mResp = await fetch(manifestHref, { credentials: 'include' });
                          if (mResp.ok) {
                            var man = await mResp.json();
                            if (man && Array.isArray(man.icons)) {
                              var sorted = man.icons.slice().sort(function(a, b) {
                                var sa = parseInt((a.sizes || '').split('x')[0], 10) || 64;
                                var sb = parseInt((b.sizes || '').split('x')[0], 10) || 64;
                                return sb - sa;
                              });
                              for (var k = 0; k < sorted.length; k++) {
                                var abs = new URL(sorted[k].src, manifestHref).toString();
                                if (await sendFetched(abs)) return;
                              }
                            }
                          }
                        } catch (_) {}
                      }
                      var og = document.querySelector('meta[property="og:image"], meta[name="twitter:image"]');
                      if (og && og.content) await sendFetched(og.content);
                    })();
                  } catch (_) {}
                })();
            """.trimIndent()
            targetWebView.evaluateJavascript(js, null)
        } catch (_: Exception) {}
    }

    private fun registerDocumentStartHooks() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        try {
            WebViewCompat.addDocumentStartJavaScript(webView, getBlobInterceptionScript(), setOf("*"))
        } catch (_: Exception) {}
        try {
            WebViewCompat.addDocumentStartJavaScript(webView, getMediaAndAudioTapScript(), setOf("*"))
        } catch (_: Exception) {}
        // v166: seed the theme before the page's own scripts run, so the very
        // first frame is already glass/light instead of the default skin.
        updateDocumentStartThemeHook()
        updateDocumentStartPrivacyShieldHook()
        updateDocumentStartIncognitoHook()
        applyVisibilityOverride()
    }

    inner class PrivacyShieldBridge {
        @JavascriptInterface
        fun reportFingerprint(surface: String?, host: String?) {
            if (!fingerprintBlockEnabled) return
            if (PrivacyShieldModule.isHostAllowed(host, userAllowHosts)) return
            PrivacyShieldModule.recordFingerprintAttempt(surface, host)
        }
    }

    private fun updateDocumentStartPrivacyShieldHook() {
        if (!::webView.isInitialized || !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        try {
            privacyShieldScriptHandler?.remove()
            privacyShieldScriptHandler = null
            if (fingerprintBlockEnabled) {
                privacyShieldScriptHandler = WebViewCompat.addDocumentStartJavaScript(
                    webView,
                    PrivacyShieldModule.buildAntiFingerprintScript(
                        salt = PrivacyShieldModule.sessionSalt,
                        userAllowHosts = userAllowHosts
                    ),
                    setOf("*")
                )
            }
        } catch (_: Exception) {}
    }

    private fun updateDocumentStartThemeHook() {
        if (!::webView.isInitialized || !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        try {
            themeDocScriptHandler?.remove()
            themeDocScriptHandler = null
            val mode = when (themeMode) {
                "glass" -> "glass"
                GlassUiHelper.THEME_SUPER_GLASS -> GlassUiHelper.THEME_SUPER_GLASS
                GlassUiHelper.THEME_CLASSIC -> GlassUiHelper.THEME_CLASSIC
                else -> if (isDarkNow()) "dark" else "light"
            }
            val sysFlag = if (themeMode == "system") "1" else "0"
            themeDocScriptHandler = WebViewCompat.addDocumentStartJavaScript(
                webView,
                "(function(){try{localStorage.setItem('ph_theme','" + mode +
                    "');localStorage.setItem('ph_system','" + sysFlag + "');}catch(e){}})();",
                setOf("*")
            )
        } catch (_: Exception) {}
    }

    private fun updateDocumentStartIncognitoHook() {
        if (!::webView.isInitialized || !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        try {
            incognitoScriptHandler?.remove()
            incognitoScriptHandler = null
            if (incognitoMode) {
                incognitoScriptHandler = WebViewCompat.addDocumentStartJavaScript(
                    webView,
                    BrowserPrivacyExtras.buildIncognitoIsolationScript(),
                    setOf("*")
                )
            }
        } catch (_: Exception) {}
    }

    private fun updateIncognitoUi() {
        try {
            val dp = resources.displayMetrics.density
            val dark = isDarkNow() || GlassUiHelper.isSuperGlass(themeMode)
            val focused = ::urlBar.isInitialized && urlBar.hasFocus()
            incognitoBadge?.apply {
                visibility = if (incognitoMode && !focused) View.VISIBLE else View.GONE
                setTextColor(if (dark) Color.parseColor("#E9D5FF") else Color.parseColor("#6B21A8"))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 10f * dp
                    setColor(if (dark) Color.argb(56, 168, 85, 247) else Color.argb(36, 147, 51, 234))
                    setStroke((1f * dp).toInt().coerceAtLeast(1), if (dark) Color.argb(165, 192, 132, 252) else Color.argb(140, 126, 34, 206))
                }
            }
            if (::urlBar.isInitialized) {
                urlBar.hint = if (incognitoMode) "Incognito · Search or type URL" else "Search or type URL"
            }
            syncAddressBarState()
        } catch (_: Exception) {}
    }

    private fun focusUrlBarForSearch() {
        try {
            if (!::urlBar.isInitialized) return
            showChrome()
            urlBar.requestFocus()
            val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(urlBar, InputMethodManager.SHOW_IMPLICIT)
            syncAddressBarState()
        } catch (_: Exception) {}
    }

    private fun exitUrlBarSearch() {
        try {
            if (!::urlBar.isInitialized) return
            val restored = if (::webView.isInitialized) AddressBarUi.formatAddressText(webView.url) else ""
            urlBar.setText(restored)
            urlBar.clearFocus()
            try {
                WindowCompat.getInsetsController(window, urlBar)?.hide(WindowInsetsCompat.Type.ime())
            } catch (_: Exception) {}
            val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(urlBar.windowToken, 0)
            syncAddressBarState()
        } catch (_: Exception) {}
    }

    private fun submitUrlBarSearch() {
        try {
            if (!::urlBar.isInitialized) return
            val query = urlBar.text?.toString().orEmpty()
            if (query.isBlank()) {
                focusUrlBarForSearch()
                return
            }
            urlBar.clearFocus()
            try {
                WindowCompat.getInsetsController(window, urlBar)?.hide(WindowInsetsCompat.Type.ime())
            } catch (_: Exception) {}
            val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(urlBar.windowToken, 0)
            loadInput(query)
            syncAddressBarState()
        } catch (_: Exception) {}
    }

    private fun syncAddressBarState() {
        try {
            if (!::topBar.isInitialized || !::urlBar.isInitialized) return
            val dp = resources.displayMetrics.density
            val superGlass = GlassUiHelper.isSuperGlass(themeMode)
            val classic = GlassUiHelper.isClassic(themeMode)
            val glass = themeMode == "glass"
            val dark = isDarkNow() || superGlass || glass || classic
            val focused = urlBar.hasFocus()
            val hasText = !urlBar.text.isNullOrEmpty()
            val currentUrl = if (::webView.isInitialized) webView.url else currentWebUrl
            val rippleColor = if (dark) Color.argb(46, 255, 255, 255) else Color.argb(32, 15, 23, 42)

            if (::homeBtn.isInitialized) homeBtn.visibility = if (focused) View.GONE else View.VISIBLE
            if (::tabCountBtn.isInitialized) tabCountBtn.visibility = if (focused) View.GONE else View.VISIBLE
            if (::menuBtn.isInitialized) menuBtn.visibility = if (focused) View.GONE else View.VISIBLE
            incognitoBadge?.visibility = if (incognitoMode && !focused) View.VISIBLE else View.GONE
            clearSearchBtn?.visibility = if (focused && hasText) View.VISIBLE else View.GONE
            goSearchBtn?.visibility = if (focused && hasText) View.VISIBLE else View.GONE

            searchContainer?.background = AddressBarUi.createSearchPillDrawable(
                density = dp,
                isSuperGlass = superGlass,
                isGlass = glass,
                isDark = dark,
                isFocused = focused,
                isIncognito = incognitoMode,
                colSurface = colSurface,
                colLine = colLine,
                colAccent = colAccent,
                isClassic = classic
            )

            val leadingMode = AddressBarUi.resolveLeadingMode(currentUrl, focused, incognitoMode)
            val isWebUrl = !currentUrl.isNullOrBlank() &&
                (currentUrl.startsWith("http://", ignoreCase = true) || currentUrl.startsWith("https://", ignoreCase = true))
            val leadingDrawable = when (leadingMode) {
                AddressBarUi.LeadingMode.BACK -> AddressBarUi.createBackArrowDrawable(dp, colText)
                AddressBarUi.LeadingMode.INCOGNITO -> {
                    val incCol = Color.parseColor("#C084FC")
                    if (isWebUrl) AddressBarUi.createLockDrawable(dp, incCol)
                    else AddressBarUi.createSearchDrawable(dp, incCol)
                }
                AddressBarUi.LeadingMode.HTTPS_LOCK -> AddressBarUi.createLockDrawable(dp, Color.parseColor("#34D399"))
                AddressBarUi.LeadingMode.HTTP_GLOBE -> AddressBarUi.createGlobeDrawable(dp, colDim)
                AddressBarUi.LeadingMode.SEARCH -> AddressBarUi.createSearchDrawable(dp, colDim)
            }
            searchLeadingBtn?.apply {
                setImageDrawable(leadingDrawable)
                background = AddressBarUi.createCircleRippleBackground(rippleColor)
            }

            clearSearchBtn?.apply {
                val circleFill = if (dark) Color.argb(46, 255, 255, 255) else Color.argb(28, 15, 23, 42)
                setImageDrawable(AddressBarUi.createClearDrawable(dp, circleFill, colText))
                background = AddressBarUi.createCircleRippleBackground(rippleColor)
            }

            goSearchBtn?.apply {
                val goBg = if (incognitoMode) Color.parseColor("#A855F7") else colAccent
                val r = Color.red(goBg) * 0.299f
                val g = Color.green(goBg) * 0.587f
                val b = Color.blue(goBg) * 0.114f
                val goArrow = if ((r + g + b) > 150f) Color.parseColor("#0F172A") else Color.WHITE
                setImageDrawable(AddressBarUi.createGoDrawable(dp, goBg, goArrow))
                background = AddressBarUi.createCircleRippleBackground(rippleColor)
            }

            if (::homeBtn.isInitialized) {
                homeBtn.background = AddressBarUi.createToolbarButtonBackground(
                    dp, rippleColor, AddressBarUi.createHomeDrawable(dp, colText)
                )
            }
            if (::tabCountBtn.isInitialized) {
                tabCountBtn.setTextColor(colText)
                tabCountBtn.background = AddressBarUi.createToolbarButtonBackground(
                    dp, rippleColor, AddressBarUi.createTabBoxDrawable(dp, colText)
                )
            }
            if (::menuBtn.isInitialized) {
                menuBtn.background = AddressBarUi.createToolbarButtonBackground(
                    dp, rippleColor, AddressBarUi.createThreeDotsDrawable(dp, colText)
                )
            }

            urlBar.setBackgroundColor(Color.TRANSPARENT)
            urlBar.setTextColor(colText)
            urlBar.setHintTextColor(colDim)
        } catch (_: Exception) {}
    }

    private fun setIncognitoMode(enabled: Boolean, showNotice: Boolean = true) {
        incognitoMode = enabled
        prefs.edit().putBoolean("incognito_mode", enabled).commit()
        if (::webView.isInitialized) {
            BrowserPrivacyExtras.applyIncognitoWebSettings(webView, enabled, thirdPartyCookiesBlocked)
        }
        updateDocumentStartIncognitoHook()
        updateIncognitoUi()
        if (::webView.isInitialized) {
            webView.post {
                try {
                    webView.evaluateJavascript("window.phSetIncognitoState && window.phSetIncognitoState($enabled);", null)
                } catch (_: Exception) {}
            }
        }
        if (enabled) {
            capturedIconHostsThisSession.clear()
        }
        synchronized(tabThumbnails) { tabThumbnails.clear() }
        tabs.forEach { t ->
            t.formJson = ""
            if (enabled) t.thumb = null
        }
        BrowserPrivacyExtras.clearWebStorageAndCookies(if (::webView.isInitialized) webView else null)
        val dataDir = File(applicationInfo.dataDir)
        Thread {
            try { BrowserPrivacyExtras.purgeIncognitoDiskFiles(dataDir) } catch (_: Exception) {}
        }.start()
        if (::webView.isInitialized) {
            val cur = try { webView.url } catch (_: Exception) { null }
            if (cur != null && (cur.startsWith("http://") || cur.startsWith("https://"))) {
                webView.reload()
            }
        }
        if (showNotice) {
            val msg = if (enabled) {
                "Incognito Mode ON — history & cookies won't be saved"
            } else {
                "Incognito Mode OFF — session data cleared"
            }
            Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
        }
    }

    // v77: THE VIDEO FREEZE.
    // Tells the page it is visible so background playback continues, while keeping
    // native vsync requestAnimationFrame untouched whenever the page is in the foreground.
    private val visibilityOverrideScript = """
        (function(){
          try {
            if (window.__pulseVisibilityHook) return;
            window.__pulseVisibilityHook = true;
            var hiddenDesc = null;
            try { hiddenDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'hidden'); } catch (e) {}
            var nativeHiddenGet = hiddenDesc && hiddenDesc.get ? hiddenDesc.get : null;
            var def = function(o, k, v) {
              try { Object.defineProperty(o, k, { get: function(){ return v; }, configurable: true }); } catch (e) {}
            };
            def(document, 'hidden', false);
            def(document, 'visibilityState', 'visible');
            def(document, 'webkitHidden', false);
            def(document, 'webkitVisibilityState', 'visible');
            def(document, 'wasDiscarded', false);
            def(Document.prototype, 'hidden', false);
            def(Document.prototype, 'visibilityState', 'visible');
            try { document.hasFocus = function(){ return true; }; } catch (e) {}
            var kill = function(n) {
              try { document.addEventListener(n, function(e){ e.stopImmediatePropagation(); }, true); } catch (e) {}
              try { window.addEventListener(n, function(e){ e.stopImmediatePropagation(); }, true); } catch (e) {}
            };
            kill('visibilitychange');
            kill('webkitvisibilitychange');
            kill('pagehide');
            kill('freeze');
            kill('blur');
            kill('focusout');
            var origRAF = window.requestAnimationFrame;
            var origCAF = window.cancelAnimationFrame;
            if (origRAF) {
              var rafTimers = {};
              var fakeSeq = 1000000;
              window.requestAnimationFrame = function(cb) {
                var isHidden = false;
                try { isHidden = !!(nativeHiddenGet && nativeHiddenGet.call(document)); } catch (_) {}
                if (!isHidden) return origRAF.call(window, cb);
                var fid = ++fakeSeq;
                rafTimers[fid] = setTimeout(function() {
                  delete rafTimers[fid];
                  try { cb(performance.now()); } catch (e) {}
                }, 16);
                return fid;
              };
              window.cancelAnimationFrame = function(id) {
                if (rafTimers[id]) {
                  clearTimeout(rafTimers[id]);
                  delete rafTimers[id];
                } else if (origCAF) {
                  try { origCAF.call(window, id); } catch (_) {}
                }
              };
            }
          } catch (e) {}
        })();
    """.trimIndent()

    // v78: addDocumentStartJavaScript returns a ScriptHandler, not an id
    // string, and you remove it by calling remove() on that handler. The v77
    // build failed on both of those - the CI log named the exact lines.
    private var visibilityHandler: ScriptHandler? = null

    private fun applyVisibilityOverride() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        val inPip = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode)
        val want = bgMusicEnabled || inPip || pipEnabled
        try {
            if (want && visibilityHandler == null) {
                visibilityHandler = WebViewCompat.addDocumentStartJavaScript(
                    webView, visibilityOverrideScript, setOf("*")
                )
            } else if (!want && visibilityHandler != null) {
                visibilityHandler?.remove()
                visibilityHandler = null
            }
        } catch (_: Exception) {
        }
    }

    private fun registerNetworkRecovery() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                runOnUiThread {
                    if (mainFrameFailedOffline && !isDestroyed) {
                        mainFrameFailedOffline = false
                        Toast.makeText(this@MainActivity, "Back online — reloading", Toast.LENGTH_SHORT).show()
                        webView.reload()
                    }
                }
            }
        }
        networkCallback = callback
        try {
            cm.registerNetworkCallback(
                NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build(),
                callback
            )
        } catch (e: Exception) {
            android.util.Log.w("MainActivity", "Failed to register network callback", e)
            networkCallback = null
        }
    }

    private fun executeDownload(task: DownloadTask) {
        val url = task.url

        // Handle client-side Blob URLs (Gemini, Google Flow, web video renderers, AI Studio project exports).
        if (url.startsWith("blob:")) {
            // Deduplication: If a file was saved in the last 8 seconds (e.g. via File System Access API),
            // do not trigger a duplicate secondary download attempt for the already-saved blob.
            if (System.currentTimeMillis() - lastSavedTime < 8000L) {
                return
            }
            val safeMime = task.mimeType.ifEmpty { "application/octet-stream" }
            val escapedUrl = url.replace("\\", "\\\\").replace("'", "\\'")
            val escapedMime = safeMime.replace("\\", "\\\\").replace("'", "\\'")
            val js = """
                (function() {
                    var BR = window.AndroidBlobBridge;
                    var targetUrl = '$escapedUrl';
                    var safeMime = '$escapedMime';

                    if (window.__activeBlobStreams && window.__activeBlobStreams.has(targetUrl)) {
                        return; // Stream already triggered by anchor download capture
                    }

                    function streamBlob(blob, customMime, customName) {
                        if (window.__activeBlobStreams) window.__activeBlobStreams.add(targetUrl);
                        var CHUNK = 262144;
                        var mime = customMime || blob.type || safeMime;
                        var size = blob.size;
                        var offset = 0;
                        var fileName = customName || (window.__blobFilenames && window.__blobFilenames.get(targetUrl)) || '';
                        if (!fileName) {
                            try {
                                var p = new URL(targetUrl).pathname;
                                if (p && window.__blobFilenames && window.__blobFilenames.get(p)) {
                                    fileName = window.__blobFilenames.get(p);
                                }
                            } catch (_) {}
                        }
                        if (!fileName && (mime.indexOf('zip') >= 0 || targetUrl.indexOf('zip') >= 0)) {
                            fileName = 'project.zip';
                        }
                        function next() {
                            var slice = blob.slice(offset, offset + CHUNK);
                            var reader = new FileReader();
                            reader.onloadend = function() {
                                if (reader.readyState === FileReader.DONE) {
                                    var s = reader.result;
                                    var b64 = s.substring(s.indexOf(',') + 1);
                                    BR.processBlobChunk(b64, mime, offset, size);
                                    offset += CHUNK;
                                    if (offset < size) {
                                        setTimeout(next, 0);
                                    } else {
                                        if (BR.finishBlobWithName) {
                                            window.__pulseStreamDone(); BR.finishBlobWithName(mime, size, fileName);
                                        } else {
                                            window.__pulseStreamDone(); BR.finishBlob(mime, size);
                                        }
                                    }
                                }
                            };
                            reader.readAsDataURL(slice);
                        }
                        if (size > 0) {
                            next();
                        } else {
                            if (BR.finishBlobWithName) {
                                window.__pulseStreamDone(); BR.finishBlobWithName(mime, 0, fileName);
                            } else {
                                window.__pulseStreamDone(); BR.finishBlob(mime, 0);
                            }
                        }
                    }
                    function fail(msg) {
                        // v65: do not swallow the error. Clearing the guard first
                        // means the real reason is reported instead of hidden.
                        window.__pulseStreamDone();
                        window.__pulseStreamDone(); BR.blobFailed(String(msg));
                    }

                    function lookupBlob(u) {
                        if (!u) return null;
                        function checkReg(reg) {
                            if (!reg) return null;
                            if (reg.has(u)) return reg.get(u);
                            try {
                                var p = new URL(u).pathname;
                                if (p && reg.has(p)) return reg.get(p);
                            } catch (_) {}
                            for (var entry of reg.entries()) {
                                if (entry[0] === u || u.indexOf(entry[0]) >= 0 || entry[0].indexOf(u) >= 0) {
                                    return entry[1];
                                }
                            }
                            return null;
                        }

                        var b = checkReg(window.__blobRegistry);
                        if (b) return b;

                        try {
                            if (window.top && window.top.__blobRegistry) {
                                var tb = checkReg(window.top.__blobRegistry);
                                if (tb) return tb;
                            }
                        } catch (_) {}

                        // Check across frame windows if present
                        try {
                            var frames = document.querySelectorAll('iframe');
                            for (var i = 0; i < frames.length; i++) {
                                try {
                                    var cwin = frames[i].contentWindow;
                                    if (cwin && cwin.__blobRegistry) {
                                        var fb = checkReg(cwin.__blobRegistry);
                                        if (fb) return fb;
                                    }
                                } catch (_) {}
                            }
                        } catch (_) {}

                        if (window.__lastZipBlob) return window.__lastZipBlob;
                        try { if (window.top && window.top.__lastZipBlob) return window.top.__lastZipBlob; } catch (_) {}

                        // If not found by URL, check if there is an active zip blob (AI Studio export)
                        if (window.__blobRegistry && window.__blobRegistry.size > 0) {
                            for (var entry of window.__blobRegistry.entries()) {
                                var bl = entry[1];
                                if (bl && bl.type && bl.type.indexOf('zip') >= 0) {
                                    return bl;
                                }
                            }
                            var all = Array.from(window.__blobRegistry.values());
                            return all[all.length - 1];
                        }
                        return null;
                    }

                    var targetBlob = lookupBlob(targetUrl);
                    if (targetBlob) {
                        streamBlob(targetBlob);
                        return;
                    }

                    // Visible media fallback for images and videos
                    function tryMedia() {
                        if (window.__lastZipBlob) {
                            streamBlob(window.__lastZipBlob, 'application/zip', 'project.zip');
                            return;
                        }
                        function collectMedia(root, acc) {
                            var list = root.querySelectorAll('img, video');
                            for (var i = 0; i < list.length; i++) { acc.push(list[i]); }
                            var all = root.querySelectorAll('*');
                            for (var j = 0; j < all.length; j++) {
                                if (all[j].shadowRoot) { collectMedia(all[j].shadowRoot, acc); }
                            }
                            return acc;
                        }
                        var media = collectMedia(document, []);
                        var best = null, bestArea = 0;
                        for (var i = 0; i < media.length; i++) {
                            var el = media[i];
                            var w = el.naturalWidth || el.videoWidth || el.clientWidth || 0;
                            var h = el.naturalHeight || el.videoHeight || el.clientHeight || 0;
                            if (w * h < 10000 && !el.duration) continue;
                            var r = el.getBoundingClientRect();
                            var vis = r.top < (window.innerHeight - 20) && r.bottom > 60;
                            var area = Math.max(r.width, w) * Math.max(r.height, h);
                            if (vis && area > bestArea) {
                                bestArea = area;
                                best = el;
                            }
                        }
                        if (best) {
                            var src = best.currentSrc || best.src || '';
                            if (!src && best.querySelector) {
                                var s = best.querySelector('source');
                                if (s) src = s.src || '';
                            }
                            if (src.indexOf('blob:') === 0) {
                                var mb = lookupBlob(src);
                                if (mb) {
                                    streamBlob(mb);
                                    return;
                                }
                            }
                            if (best.tagName && best.tagName.toLowerCase() === 'img') {
                                try {
                                    var c = document.createElement('canvas');
                                    c.width = best.naturalWidth || best.width || 300;
                                    c.height = best.naturalHeight || best.height || 300;
                                    var ctx = c.getContext('2d');
                                    ctx.drawImage(best, 0, 0);
                                    c.toBlob(function(b) {
                                        if (b) { streamBlob(b); }
                                        else if (src) { BR.saveDirectMediaFromDom(src, 'image/jpeg'); }
                                        else { fail('unable to read download content'); }
                                    }, 'image/png');
                                    return;
                                } catch (e) {
                                    if (src) {
                                        BR.saveDirectMediaFromDom(src, 'image/jpeg');
                                        return;
                                    }
                                }
                            }
                            if (src) {
                                BR.saveDirectMediaFromDom(src, best.tagName && best.tagName.toLowerCase() === 'video' ? 'video/mp4' : 'image/jpeg');
                                return;
                            }
                        }
                        var lateBlob = lookupBlob(targetUrl);
                        if (lateBlob) {
                            streamBlob(lateBlob);
                            return;
                        }
                        fail('unable to read download content');
                    }

                    function tryXhr() {
                        try {
                            var xhr = new XMLHttpRequest();
                            xhr.open('GET', targetUrl);
                            xhr.responseType = 'blob';
                            xhr.onload = function() {
                                if (xhr.response && xhr.response.size > 0) {
                                    streamBlob(xhr.response);
                                } else {
                                    tryMedia();
                                }
                            };
                            xhr.onerror = function() { tryMedia(); };
                            xhr.send();
                        } catch (e) { tryMedia(); }
                    }

                    try {
                        fetch(targetUrl)
                        .then(function(r) {
                            if (!r.ok && r.status !== 0) throw new Error('HTTP ' + r.status);
                            return r.blob();
                        })
                        .then(function(b) {
                            if (b && b.size > 0) {
                                streamBlob(b);
                            } else {
                                tryXhr();
                            }
                        })
                        .catch(tryXhr);
                    } catch (e) { tryXhr(); }
                })();
            """.trimIndent()
            webView.evaluateJavascript(js, null)
            return
        }

        // Handle inline Data URIs
        if (url.startsWith("data:")) {
            saveRawBase64(url, task.mimeType)
            return
        }

        // Universal background download service for all HTTP/HTTPS file types
        startUniversalDownload(
            url = url,
            userAgent = task.userAgent.ifBlank { if (isDesktopMode) desktopUserAgent else defaultUserAgent },
            contentDisposition = task.contentDisposition,
            mimeType = task.mimeType
        )
    }

    // v42: shared system-downloader path. Returns false when Android cannot
    // name the file (bare ".bin" — caller should use our own byte-sniffing
    // downloader) or when enqueueing fails outright.
    private fun enqueueSystemDownload(
        url: String,
        userAgent: String,
        contentDisposition: String,
        mimeType: String,
        allowUnnamed: Boolean = false
    ): String? { // null = success, otherwise the failure reason
        return try {
            val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
            if (!allowUnnamed && fileName.endsWith(".bin")) {
                // v41: Android could not identify this file (no extension in the
                // URL, no useful mime) — exam-paper sites do this and the file
                // lands as .bin. Use our own downloader instead: it reads the
                // actual bytes (%PDF -> .pdf, PK... -> zip family, ...) and also
                // respects the server's filename header.
                return "no recognizable file name"
            }
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            downloadsDir.mkdirs()

            val request = DownloadManager.Request(Uri.parse(url)).apply {
                // v64: if the server sent no type, derive it from the extension
                // so the notification's Open resolves to the right app.
                val effectiveMime = mimeType.ifEmpty { mimeFromName(fileName) }
                if (effectiveMime.isNotEmpty()) {
                    setMimeType(effectiveMime)
                }
                addRequestHeader("User-Agent", userAgent)
                val cookies = CookieManager.getInstance().getCookie(url)
                if (!cookies.isNullOrEmpty()) {
                    addRequestHeader("Cookie", cookies)
                }
                addRequestHeader("Referer", webView.url ?: url)
                setDescription("Downloading file...")
                setTitle(fileName)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                @Suppress("DEPRECATION")
                allowScanningByMediaScanner()
            }

            val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            val enqueuedId = dm.enqueue(request)
            lastDownloadId = enqueuedId
            lastDownloadedName = fileName
            activeSystemDownloads[enqueuedId] = fileName
            Toast.makeText(this, "Download started: $fileName", Toast.LENGTH_SHORT).show()
            null
        } catch (e: Exception) {
            e.message ?: "system download failed"
        }
    }

    // v23: "Save image" dialog for the long-press menu. Routes the image
    // URL through the right saver: data: URIs, blob: URLs (in-page path)
    // and everything else via our own direct downloader with cookies.
    private fun showSaveImageDialog(imageUrl: String) {
        val isVideo = imageUrl.contains(".mp4") || imageUrl.contains(".webm") || imageUrl.contains("video")
        val label = if (isVideo) "video" else "image"
        val b = AlertDialog.Builder(this, dialogTheme())
            .setTitle("Save $label")
            .setMessage("Download this $label to Downloads?")
            .setPositiveButton("Download") { _, _ ->
                when {
                    imageUrl.startsWith("data:") -> saveRawBase64(imageUrl, "")
                    imageUrl.startsWith("blob:") ->
                        executeDownload(
                            DownloadTask(
                                imageUrl,
                                if (isDesktopMode) desktopUserAgent else defaultUserAgent,
                                "",
                                if (isVideo) "video/mp4" else "image/png"
                            )
                        )
                    else -> downloadMediaDirect(imageUrl, null)
                }
            }
            .setNegativeButton("Cancel", null)
        showStyledDialog(b)
    }

    private fun downloadImageViaPage(url: String) {
        if (url.startsWith("blob:")) {
            executeDownload(DownloadTask(url, if (isDesktopMode) desktopUserAgent else defaultUserAgent, "", ""))
        } else {
            downloadMediaDirect(url, null)
        }
    }

    private fun downloadImageDirect(url: String) {
        downloadMediaDirect(url, null)
    }

    private fun fallbackToDomExtraction(failedUrl: String) {
        runOnUiThread {
            val escUrl = failedUrl.replace("'", "\\'")
            val js = """
                (function() {
                    var BR = window.AndroidBlobBridge;
                    if (!BR) return;
                    try {
                        var failedUrl = '$escUrl';
                        function sendBlob(blob, customMime) {
                            var CHUNK = 65536;
                            var mime = customMime || blob.type || 'image/png';
                            var size = blob.size;
                            var offset = 0;
                            function next() {
                                var slice = blob.slice(offset, Math.min(offset + CHUNK, size));
                                var reader = new FileReader();
                                reader.onloadend = function() {
                                    if (reader.readyState === FileReader.DONE) {
                                        var res = reader.result;
                                        var b64 = res.substring(res.indexOf(',') + 1);
                                        BR.processBlobChunk(b64, mime, offset, size);
                                        offset += CHUNK;
                                        if (offset < size) {
                                            setTimeout(next, 0);
                                        } else {
                                            window.__pulseStreamDone(); BR.finishBlob(mime, size);
                                        }
                                    }
                                };
                                reader.readAsDataURL(slice);
                            }
                            if (size > 0) { next(); } else { window.__pulseStreamDone(); BR.finishBlob(mime, 0); }
                        }

                        // 1. Direct registry lookup
                        if (window.__blobRegistry) {
                            if (window.__blobRegistry.has(failedUrl)) {
                                sendBlob(window.__blobRegistry.get(failedUrl));
                                return;
                            }
                            try {
                                var parsedPath = new URL(failedUrl, location.href).pathname;
                                if (parsedPath && window.__blobRegistry.has(parsedPath)) {
                                    sendBlob(window.__blobRegistry.get(parsedPath));
                                    return;
                                }
                            } catch (_) {}
                        }

                        // 2. Locate media element on screen
                        function collectMedia(root, acc) {
                            var list = root.querySelectorAll('img, video');
                            for (var i = 0; i < list.length; i++) { acc.push(list[i]); }
                            var all = root.querySelectorAll('*');
                            for (var j = 0; j < all.length; j++) {
                                if (all[j].shadowRoot) { collectMedia(all[j].shadowRoot, acc); }
                            }
                            return acc;
                        }
                        var imgs = collectMedia(document, []);
                        var target = null;
                        for (var i = 0; i < imgs.length; i++) {
                            var el = imgs[i];
                            var s = el.currentSrc || el.src || '';
                            if (s === failedUrl || (s && failedUrl.indexOf(s) !== -1) || (failedUrl.indexOf(s) !== -1)) {
                                target = el;
                                break;
                            }
                        }
                        if (!target) {
                            var bestArea = 0;
                            for (var j = 0; j < imgs.length; j++) {
                                var e = imgs[j];
                                var r = e.getBoundingClientRect();
                                var w = e.naturalWidth || e.videoWidth || r.width || 0;
                                var h = e.naturalHeight || e.videoHeight || r.height || 0;
                                var area = w * h;
                                if (area > bestArea && r.top < (window.innerHeight - 20) && r.bottom > 60) {
                                    bestArea = area;
                                    target = e;
                                }
                            }
                        }

                        if (target) {
                            var src = target.currentSrc || target.src || '';
                            if (!src && target.querySelector) {
                                var sTag = target.querySelector('source');
                                if (sTag) src = sTag.src || '';
                            }
                            var isVideo = target.tagName && target.tagName.toLowerCase() === 'video';
                            var defaultMime = isVideo ? 'video/mp4' : 'image/jpeg';

                            if (src && src.indexOf('blob:') === 0 && window.__blobRegistry && window.__blobRegistry.has(src)) {
                                sendBlob(window.__blobRegistry.get(src), defaultMime);
                                return;
                            }

                            if (src && src.indexOf('http') === 0) {
                                fetch(src, { credentials: 'include' })
                                    .then(function(r) {
                                        if (!r.ok) throw new Error('HTTP ' + r.status);
                                        return r.blob();
                                    })
                                    .then(function(b) {
                                        sendBlob(b, defaultMime);
                                    })
                                    .catch(function() {
                                        if (!isVideo && target.tagName && target.tagName.toLowerCase() === 'img') {
                                            try {
                                                var c = document.createElement('canvas');
                                                c.width = target.naturalWidth || target.width || 300;
                                                c.height = target.naturalHeight || target.height || 300;
                                                var ctx = c.getContext('2d');
                                                ctx.drawImage(target, 0, 0);
                                                c.toBlob(function(b) {
                                                    if (b) {
                                                        sendBlob(b, 'image/png');
                                                    } else {
                                                        BR.saveDirectMediaFromDom(src, defaultMime);
                                                    }
                                                }, 'image/png');
                                                return;
                                            } catch (_) {}
                                        }
                                        BR.saveDirectMediaFromDom(src, defaultMime);
                                    });
                                return;
                            } else if (src && src.indexOf('blob:') === 0) {
                                fetch(src)
                                    .then(function(r) { return r.blob(); })
                                    .then(function(b) { sendBlob(b, defaultMime); })
                                    .catch(function() {
                                        if (src.indexOf('http') === 0) { BR.systemDownload(src, defaultMime); }
                                        else { window.__pulseStreamDone(); BR.blobFailed('unable to read download content'); }
                                    });
                                return;
                            }
                        }
                        // v43: same-origin page-context fetch FIRST — runs
                        // inside the site with the full session, exactly how the
                        // site's own download button works. Only if that fails
                        // do we hand the URL to the system downloader.
                        if (failedUrl.indexOf('http') === 0) {
                            fetch(failedUrl, { credentials: 'include' })
                                .then(function(r) { if (!r.ok) { throw new Error('HTTP ' + r.status); } return r.blob(); })
                                .then(function(b) { sendBlob(b, (b && b.type) || ''); })
                                .catch(function() { BR.systemDownload(failedUrl, ''); });
                        } else {
                            window.__pulseStreamDone(); BR.blobFailed('media not found');
                        }
                    } catch (err) {
                        window.__pulseStreamDone(); BR.blobFailed(err && err.message ? err.message : 'unable to read download content');
                    }
                })();
            """.trimIndent()
            webView.evaluateJavascript(js, null)
        }
    }

    private fun getMergedGoogleCookies(targetUrl: String, refererUrl: String?): String {
        val cookieMgr = CookieManager.getInstance()
        val domains = listOf(
            targetUrl,
            refererUrl ?: "",
            "https://gemini.google.com",
            "https://www.google.com",
            "https://google.com",
            "https://accounts.google.com",
            "https://photos.google.com",
            "https://drive.google.com",
            "https://docs.google.com",
            "https://play.google.com"
        )
        val cookieMap = LinkedHashMap<String, String>()
        for (d in domains) {
            if (d.isNotEmpty()) {
                val c = cookieMgr.getCookie(d)
                if (!c.isNullOrEmpty()) {
                    for (pair in c.split(";")) {
                        val p = pair.trim()
                        val eq = p.indexOf('=')
                        if (eq > 0) {
                            val k = p.substring(0, eq).trim()
                            val v = p.substring(eq + 1).trim()
                            if (k.isNotEmpty() && v.isNotEmpty()) {
                                cookieMap[k] = v
                            }
                        }
                    }
                }
            }
        }
        return cookieMap.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun startUniversalDownload(
        url: String,
        userAgent: String,
        contentDisposition: String = "",
        mimeType: String = "",
        allowDomFallback: Boolean = true
    ) {
        if (url.isEmpty() || (!url.startsWith("http://") && !url.startsWith("https://"))) {
            runOnUiThread {
                Toast.makeText(this, "Save failed: invalid download address", Toast.LENGTH_LONG).show()
            }
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !requestedDownloadNotificationPerm &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestedDownloadNotificationPerm = true
            try {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4713)
            } catch (_: Exception) {}
        }
        val refererUrl = try { webView.url } catch (_: Exception) { null } ?: url
        val ua = userAgent.ifBlank { if (isDesktopMode) desktopUserAgent else defaultUserAgent }
        val mergedCookies = try { getMergedGoogleCookies(url, refererUrl) } catch (_: Exception) { "" }
        UniversalDownloadService.enqueue(
            context = this,
            url = url,
            userAgent = ua,
            contentDisposition = contentDisposition,
            mimeType = mimeType,
            refererUrl = refererUrl,
            cookiesHeader = mergedCookies,
            allowDomFallback = allowDomFallback
        )
        runOnUiThread {
            Toast.makeText(this, "Downloading in background...", Toast.LENGTH_SHORT).show()
        }
    }

    internal fun tryDomFallbackFromService(url: String) {
        fallbackToDomExtraction(url)
    }

    internal fun onServiceDownloadCompleted(
        fileName: String,
        mimeType: String,
        uri: Uri?,
        filePath: String?
    ) {
        showDownloadedDialog(uri, mimeType, fileName, filePath)
    }

    private fun downloadMediaDirect(url: String, task: DownloadTask? = null) {
        if (url.startsWith("data:")) {
            saveRawBase64(url, task?.mimeType ?: "")
            return
        }
        if (url.startsWith("blob:")) {
            executeDownload(
                DownloadTask(
                    url,
                    if (isDesktopMode) desktopUserAgent else defaultUserAgent,
                    "",
                    task?.mimeType ?: ""
                )
            )
            return
        }
        startUniversalDownload(
            url = url,
            userAgent = task?.userAgent ?: (if (isDesktopMode) desktopUserAgent else defaultUserAgent),
            contentDisposition = task?.contentDisposition ?: "",
            mimeType = task?.mimeType ?: ""
        )
    }

    // ---- Desktop-mode site compatibility (responsive-site fix) ----
    // Fetches the main-frame HTML ourselves, forces the viewport meta to
    // width=1100, and serves the modified document — all BEFORE the renderer
    // lays the page out, so the desktop layout renders with a correct fit-zoom
    // (unlike the old post-layout injection). Only the main document is
    // buffered (typically a few hundred KB, transient). Any failure returns
    // null, letting WebView load the page untouched.
    private fun forceDesktopViewport(url: String, headers: Map<String, String>): WebResourceResponse? {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 15_000
                instanceFollowRedirects = true
                for ((k, v) in headers) {
                    if (k.equals("Accept-Encoding", ignoreCase = true)) continue
                    try { setRequestProperty(k, v) } catch (_: Exception) {}
                }
                setRequestProperty("User-Agent", desktopUserAgent)
                setRequestProperty("Accept-Encoding", "identity") // plain text — no gzip juggling
                val cookies = CookieManager.getInstance().getCookie(url)
                if (!cookies.isNullOrEmpty()) setRequestProperty("Cookie", cookies)
            }
            if (conn.responseCode !in 200..299) return null

            // If the server ignored our "identity" request and compressed the
            // body anyway, bail out — serving compressed bytes as HTML would
            // corrupt the page.
            val encoding = conn.contentEncoding
            if (encoding != null && !encoding.equals("identity", ignoreCase = true)) return null

            // CRITICAL: WebResourceResponse needs the BARE mime type. Passing
            // the full header value ("text/html; charset=UTF-8") makes WebView
            // fail to recognise the document as HTML — it then renders the raw
            // source code as plain text. Strip everything after the ';'.
            val rawType = conn.contentType ?: "text/html"
            val mime = rawType.substringBefore(';').trim().ifEmpty { "text/html" }
            if (!mime.contains("html", ignoreCase = true)) return null

            val bytes = conn.inputStream.use { it.readBytes() }
            // Very large documents: serve as downloaded, skip the rewrite.
            if (bytes.size > 5_000_000) {
                return WebResourceResponse(mime, "utf-8", ByteArrayInputStream(bytes))
            }

            // Sniff the charset from the header AND the HTML head (the meta
            // charset tag) — decoding with the wrong charset would corrupt
            // every non-ASCII character in the page.
            val head = String(bytes.copyOfRange(0, minOf(2048, bytes.size)), charset("ISO-8859-1"))
            val charsetName = Regex("charset\\s*=\\s*[\\\"']?\\s*([A-Za-z0-9_\\\\-]+)")
                .find(rawType + " " + head)?.groupValues?.get(1)
                ?.takeIf { runCatching { Charset.isSupported(it) }.getOrDefault(false) } ?: "utf-8"

            val finalBytes: ByteArray = try {
                var html = String(bytes, charset(charsetName))
                val metaTag = Regex(
                    """<meta[^>]*name\s*=\s*("viewport"|'viewport')[^>]*>""",
                    RegexOption.IGNORE_CASE
                )
                val contentAttr = Regex(
                    """content\s*=\s*("[^"]*"|'[^']*')""",
                    RegexOption.IGNORE_CASE
                )
                var rewrote = false
                html = metaTag.replace(html) { m ->
                    val tag = m.value
                    val newTag = if (contentAttr.containsMatchIn(tag)) {
                        contentAttr.replace(tag, "content=\"width=1100\"")
                    } else {
                        tag.replaceFirst(">", " content=\"width=1100\">")
                    }
                    if (newTag != tag) rewrote = true
                    newTag
                }
                if (rewrote) html.toByteArray(charset(charsetName)) else bytes
            } catch (_: Exception) {
                bytes // any charset trouble → serve untouched bytes
            }

            return WebResourceResponse(mime, charsetName, ByteArrayInputStream(finalBytes))
        } catch (_: Exception) {
            return null
        } finally {
            conn?.disconnect()
        }
    }

    // ---- Chunked blob download (corrupted-file fix) ----
    // Chunks arrive sequentially from the page's single JS thread, so plain
    // append-writes are safe. Peak memory stays flat (one 256KB chunk at a
    // time) instead of holding the whole file in RAM as base64 + bytes.
    private fun handleBlobChunk(base64Chunk: String, mimeType: String, offset: Long, totalSize: Long) {
        try {
            val bytes = Base64.decode(base64Chunk, Base64.DEFAULT)
            if (offset == 0L) {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Downloading...", Toast.LENGTH_SHORT).show()
                }
                closeBlobStream()
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                downloadsDir.mkdirs()
                // Clean up stale .part files abandoned by interrupted
                // downloads (public dir + v31 cache-dir fallback alike).
                try {
                    downloadsDir.listFiles { f ->
                        f.name.endsWith(".part") && f.lastModified() < System.currentTimeMillis() - 3_600_000L
                    }?.forEach { it.delete() }
                } catch (_: Exception) {}
                try {
                    cacheDir.listFiles { f ->
                        f.name.endsWith(".part") && f.lastModified() < System.currentTimeMillis() - 3_600_000L
                    }?.forEach { it.delete() }
                } catch (_: Exception) {}
                val partName = "Pulse_Download_${System.currentTimeMillis()}.part"
                var f = File(downloadsDir, partName)
                blobOutputStream = try {
                    f.outputStream()
                } catch (_: Exception) {
                    // v31: Android 10 scoped storage blocks File writes into
                    // public Downloads — assemble in the app's private cache
                    // dir instead (auto-wiped on exit) and publish through
                    // MediaStore when the download finishes.
                    f = File(cacheDir, partName)
                    f.outputStream()
                }
                blobTempFile = f
                // v21: sniff the REAL type from the first chunk's magic bytes.
                // The page's blob.type is often empty or wrong — that gave
                // .mp4 names to webm videos (unplayable everywhere) and
                // indexed images with a wrong mime (hidden in Google Photos).
                val sniffed = sniffFileType(bytes)
                blobDetectedMime = sniffed.first
                blobDetectedExt = sniffed.second
                blobNextOffset = bytes.size.toLong()
            } else {
                // v21: chunk integrity. A dropped or misordered chunk used
                // to append silently misaligned bytes — a full-size but
                // CORRUPT file no player could open. Abort loudly instead.
                if (blobOutputStream == null) return // download already finished/aborted
                if (offset != blobNextOffset) {
                    closeBlobStream()
                    blobTempFile?.delete()
                    blobTempFile = null
                    runOnUiThread {
                        Toast.makeText(this@MainActivity, "Save failed: download interrupted", Toast.LENGTH_SHORT).show()
                    }
                    return
                }
                blobNextOffset += bytes.size
            }
            blobOutputStream?.write(bytes)
        } catch (e: Exception) {
            closeBlobStream()
            blobTempFile?.delete()
            blobTempFile = null
            runOnUiThread {
                Toast.makeText(this@MainActivity, "Save failed: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // v21: identify the real file type from magic bytes (independent of
    // whatever mime the page claimed). Returns (mime, extension).
    private fun sniffFileType(b: ByteArray): Pair<String, String> {
        fun at(i: Int, c: Char) = i < b.size && b[i] == c.toByte()
        return when {
            // v38: an HTML response means the "download" was actually a web
            // page (error / consent interstitial) — callers must reject it,
            // never save it under a media extension.
            run {
                val h = String(b, 0, minOf(b.size, 16)).trim().lowercase()
                h.startsWith("<!doctype") || h.startsWith("<html") || h.startsWith("<head")
            } -> "text/html" to ".html"
            b.size > 12 && b[0] == 0x1A.toByte() && b[1] == 0x45.toByte() &&
                b[2] == 0xDF.toByte() && b[3] == 0xA3.toByte() -> "video/webm" to ".webm"
            b.size > 12 && at(4, 'f') && at(5, 't') && at(6, 'y') && at(7, 'p') -> "video/mp4" to ".mp4"
            b.size > 4 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> "image/jpeg" to ".jpg"
            b.size > 8 && b[0] == 0x89.toByte() && at(1, 'P') && at(2, 'N') && at(3, 'G') -> "image/png" to ".png"
            b.size > 12 && at(0, 'R') && at(1, 'I') && at(2, 'F') && at(3, 'F') &&
                at(8, 'W') && at(9, 'E') && at(10, 'B') && at(11, 'P') -> "image/webp" to ".webp"
            b.size > 4 && at(0, 'G') && at(1, 'I') && at(2, 'F') -> "image/gif" to ".gif"
            b.size > 4 && at(0, '%') && at(1, 'P') && at(2, 'D') -> "application/pdf" to ".pdf"
            // v41: ZIP-based files (zip, docx, xlsx, pptx, apk, jar, epub).
            // The real extension comes from the URL / server filename.
            b.size > 3 && at(0, 'P') && at(1, 'K') -> "application/zip" to ""
            // v40: common audio formats (was media-only before)
            b.size > 3 && at(0, 'I') && at(1, 'D') && at(2, '3') -> "audio/mpeg" to ".mp3"
            b.size > 3 && at(0, 'O') && at(1, 'g') && at(2, 'g') -> "audio/ogg" to ".ogg"
            b.size > 12 && at(0, 'R') && at(1, 'I') && at(2, 'F') && at(3, 'F') &&
                at(8, 'W') && at(9, 'A') && at(10, 'V') -> "audio/wav" to ".wav"
            else -> "" to ""
        }
    }

    private fun finishBlobDownload(mimeType: String, totalSize: Long, suggestedName: String? = null) {
        try {
            closeBlobStream()
            val part = blobTempFile
            if (part == null || !part.exists() || part.length() == 0L) {
                part?.delete()
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Save failed: no data received", Toast.LENGTH_SHORT).show()
                }
                return
            }
            // v21: prefer the type sniffed from the actual bytes over the
            // page-supplied mime (often empty or plain wrong).
            // v43: also sniff the saved part-file's real bytes, and name
            // zip/gzip/text honestly instead of inventing .mp4.
            val head = ByteArray(128)
            var headRead = 0
            try {
                part.inputStream().use { ins ->
                    while (headRead < 128) {
                        val r = ins.read(head, headRead, 128 - headRead)
                        if (r <= 0) break
                        headRead += r
                    }
                }
            } catch (_: Exception) { }
            val sniffed = sniffFileType(head)
            val ext = when {
                blobDetectedExt.isNotEmpty() -> blobDetectedExt
                sniffed.second.isNotEmpty() -> sniffed.second
                sniffed.first == "application/zip" -> ".zip"
                mimeType.contains("video/webm") -> ".webm"
                mimeType.contains("video/mp4") || mimeType.contains("video/quicktime") -> ".mp4"
                mimeType.contains("image/png") -> ".png"
                mimeType.contains("image/jpeg") || mimeType.contains("image/jpg") -> ".jpg"
                mimeType.contains("image/webp") -> ".webp"
                mimeType.contains("application/pdf") -> ".pdf"
                mimeType.contains("application/zip") || mimeType.contains("x-zip") -> ".zip"
                mimeType.contains("application/gzip") -> ".gz"
                mimeType.contains("text/") -> ".txt"
                else -> ".bin"
            }
            val finalMime = blobDetectedMime.ifEmpty { sniffed.first }.ifEmpty { mimeType }.ifEmpty { "application/octet-stream" }
            val isVideo = finalMime.startsWith("video/") || ext in listOf(".mp4", ".webm", ".mkv")
            val isImage = finalMime.startsWith("image/") || ext in listOf(".jpg", ".jpeg", ".png", ".webp", ".gif")

            val cleanSuggested = suggestedName?.trim()?.replace(Regex("[/\\\\:*?\"<>|]"), "_")?.takeIf { it.isNotEmpty() && !it.endsWith(".bin") }
            val fileName = if (cleanSuggested != null) {
                if (cleanSuggested.contains(".")) cleanSuggested else "$cleanSuggested$ext"
            } else {
                val prefix = if (isVideo) "Pulse_Video_" else if (isImage) "Pulse_Image_" else "Pulse_File_"
                "$prefix${System.currentTimeMillis()}$ext"
            }
            val fileSize = part.length()
            val pub = publishToDownloads(part, fileName, finalMime)
            if (pub != null) {
                lastSavedTime = System.currentTimeMillis()
                lastSavedName = fileName
                recordDownloadHistory(
                    fileName = fileName,
                    mimeType = finalMime,
                    uri = pub.first,
                    filePath = pub.second,
                    sizeBytes = fileSize
                )
                UniversalDownloadService.notifyExternalCompleted(
                    this@MainActivity,
                    fileName = fileName,
                    mimeType = finalMime,
                    uri = pub.first,
                    filePath = pub.second,
                    sizeBytes = fileSize
                )
                // v64: offer Open straight away instead of waiting for the
                // media scanner / system notification.
                showDownloadedDialog(pub.first, finalMime, fileName, pub.second)
            } else {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Save failed: storage permission denied", Toast.LENGTH_SHORT).show()
                }
            }
        } catch (e: Exception) {
            runOnUiThread {
                Toast.makeText(this@MainActivity, "Save failed: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        } finally {
            blobTempFile = null
            blobDetectedMime = ""
            blobDetectedExt = ""
            blobNextOffset = 0L
        }
    }

    private fun closeBlobStream() {
        try { blobOutputStream?.close() } catch (_: Exception) {}
        blobOutputStream = null
    }

    // v31: publish an assembled file into public Downloads. Fast path is a
    // plain same-dir rename (works everywhere File access is allowed). If the
    // .part was assembled in the cache dir (Android 10), copy it in. If plain
    // file access fails entirely, insert through MediaStore — which needs no
    // storage permission at all. Returns true on success.
    // ---- v64: instant "Open" for downloads ---------------------------------
    // Android's own download notification only offers Open once the media
    // database has indexed the file. These helpers offer Open immediately.

    private fun mimeFromName(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext.isEmpty()) return ""
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
        return when (ext) {
            "txt", "log" -> "text/plain"
            "csv" -> "text/csv"
            "json" -> "application/json"
            "xml" -> "text/xml"
            "doc" -> "application/msword"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xls" -> "application/vnd.ms-excel"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "ppt" -> "application/vnd.ms-powerpoint"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "apk" -> "application/vnd.android.package-archive"
            "epub" -> "application/epub+zip"
            "rar" -> "application/vnd.rar"
            "7z" -> "application/x-7z-compressed"
            "mkv" -> "video/x-matroska"
            else -> ""
        }
    }

    private fun resolvedMimeType(fileName: String, mime: String, uri: Uri? = null): String {
        val clean = mime.trim().takeIf { it.isNotEmpty() && it != "*/*" && it != "application/octet-stream" }
        if (clean != null) return clean
        val fromExt = mimeFromName(fileName)
        if (fromExt.isNotEmpty()) return fromExt
        if (uri != null) {
            try {
                val crType = contentResolver.getType(uri)
                if (!crType.isNullOrBlank() && crType != "*/*") return crType
            } catch (_: Exception) {}
        }
        return mime.trim().takeIf { it.isNotEmpty() && it != "*/*" } ?: "application/octet-stream"
    }

    private fun uriForLocalFile(file: File): Uri? {
        return try {
            FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
        } catch (_: Exception) {
            null
        }
    }

    private fun openUri(uri: Uri, mime: String, fileName: String = "") {
        val type = resolvedMimeType(fileName, mime, uri)
        try {
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, type)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(viewIntent)
        } catch (_: Exception) {
            try {
                val fallbackIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "*/*")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(fallbackIntent)
            } catch (_: Exception) {
                Toast.makeText(this, "No app on this device can open this file", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun openFromMediaStore(fileName: String, mime: String): Boolean {
        val type = resolvedMimeType(fileName, mime)
        val collections = buildList {
            if (Build.VERSION.SDK_INT >= 29) {
                add(MediaStore.Downloads.EXTERNAL_CONTENT_URI)
            }
            add(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
            add(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            add(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
            add(MediaStore.Files.getContentUri("external"))
        }
        for (c in collections) {
            try {
                contentResolver.query(
                    c,
                    arrayOf(MediaStore.MediaColumns._ID),
                    "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
                    arrayOf(fileName),
                    "${MediaStore.MediaColumns.DATE_ADDED} DESC"
                )?.use { cur ->
                    if (cur.moveToFirst()) {
                        val uri = android.content.ContentUris.withAppendedId(c, cur.getLong(0))
                        runOnUiThread { openUri(uri, type, fileName) }
                        return true
                    }
                }
            } catch (_: Exception) {}
        }
        return false
    }

    private fun openSavedFile(fileName: String, mime: String, explicitPath: String? = null) {
        try {
            val candidates = ArrayList<File>()
            if (!explicitPath.isNullOrBlank()) {
                candidates.add(File(explicitPath))
            }
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            candidates.add(File(dir, fileName))
            val f = candidates.firstOrNull { it.exists() && it.isFile }
            val type = resolvedMimeType(fileName, mime)
            if (f != null) {
                val fpUri = uriForLocalFile(f)
                if (fpUri != null) {
                    openUri(fpUri, type, fileName)
                    return
                }
                MediaScannerConnection.scanFile(this, arrayOf(f.absolutePath), arrayOf(type)) { _, uri ->
                    if (uri != null) runOnUiThread { openUri(uri, type, fileName) }
                }
                return
            }
            if (openFromMediaStore(fileName, type)) return
            Toast.makeText(this, "File not found in Downloads", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(this, "Could not open file", Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadDownloadHistory(): MutableList<DownloadHistoryRecord> {
        return UniversalDownloadService.loadPersistedHistory(this).map {
            DownloadHistoryRecord(
                fileName = it.fileName,
                mimeType = it.mimeType,
                uriString = it.uriString,
                filePath = it.filePath,
                sizeBytes = it.sizeBytes,
                timestampMs = it.timestampMs,
                dmId = it.dmId
            )
        }.toMutableList()
    }

    private fun recordDownloadHistory(
        fileName: String,
        mimeType: String,
        uri: Uri? = null,
        filePath: String? = null,
        sizeBytes: Long = -1L,
        dmId: Long = -1L
    ) {
        val cleanName = fileName.trim().ifEmpty { "file" }
        UniversalDownloadService.recordCompletedHistory(
            context = this,
            fileName = cleanName,
            mimeType = resolvedMimeType(cleanName, mimeType, uri),
            uri = uri,
            filePath = filePath,
            sizeBytes = sizeBytes,
            dmId = dmId
        )
    }

    private fun ensureUniquePublicFileName(desiredName: String): String {
        val dir = try {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        } catch (_: Exception) {
            null
        }
        val knownNames = loadDownloadHistory().map { it.fileName.lowercase() }.toHashSet()
        fun isTaken(candidate: String): Boolean {
            if (knownNames.contains(candidate.lowercase())) return true
            return dir != null && File(dir, candidate).exists()
        }
        if (!isTaken(desiredName)) return desiredName
        val dot = desiredName.lastIndexOf('.')
        val stem = if (dot > 0) desiredName.substring(0, dot) else desiredName
        val ext = if (dot > 0) desiredName.substring(dot) else ""
        var index = 1
        while (index < 500) {
            val candidate = "$stem ($index)$ext"
            if (!isTaken(candidate)) return candidate
            index++
        }
        return "${stem}_${System.currentTimeMillis()}$ext"
    }

    private fun publishExportedFileToDownloads(
        partFile: File,
        desiredName: String,
        mimeType: String,
        label: String
    ) {
        try {
            if (!partFile.exists() || partFile.length() <= 0L) {
                partFile.delete()
                runOnUiThread {
                    Toast.makeText(this, "Save $label failed: empty output", Toast.LENGTH_SHORT).show()
                }
                return
            }
            val uniqueName = ensureUniquePublicFileName(desiredName)
            val sizeBytes = partFile.length()
            val pub = publishToDownloads(partFile, uniqueName, mimeType)
            if (pub != null) {
                lastSavedTime = System.currentTimeMillis()
                lastSavedName = uniqueName
                recordDownloadHistory(
                    fileName = uniqueName,
                    mimeType = mimeType,
                    uri = pub.first,
                    filePath = pub.second,
                    sizeBytes = sizeBytes
                )
                UniversalDownloadService.notifyExternalCompleted(
                    this,
                    fileName = uniqueName,
                    mimeType = mimeType,
                    uri = pub.first,
                    filePath = pub.second,
                    sizeBytes = sizeBytes
                )
                showDownloadedDialog(pub.first, mimeType, uniqueName, pub.second)
            } else {
                partFile.delete()
                runOnUiThread {
                    Toast.makeText(this, "Save $label failed", Toast.LENGTH_SHORT).show()
                }
            }
        } catch (_: Exception) {
            try { partFile.delete() } catch (_: Exception) {}
            runOnUiThread {
                Toast.makeText(this, "Save $label failed", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun saveCurrentPageAsPdf() {
        BrowserPageTools.exportPageAsPdf(this, webView) { tempPdfFile, suggestedName ->
            publishExportedFileToDownloads(
                partFile = tempPdfFile,
                desiredName = suggestedName,
                mimeType = "application/pdf",
                label = "PDF"
            )
        }
    }

    private fun saveCurrentPageAsHtml() {
        BrowserPageTools.exportPageAsHtml(
            activity = this,
            webView = webView,
            onHtmlReady = { bytes, suggestedName ->
                Thread {
                    val tmp = File(cacheDir, "export_html_${System.currentTimeMillis()}.html")
                    try {
                        tmp.writeBytes(bytes)
                        publishExportedFileToDownloads(
                            partFile = tmp,
                            desiredName = suggestedName,
                            mimeType = "text/html",
                            label = "HTML"
                        )
                    } catch (_: Exception) {
                        try { tmp.delete() } catch (_: Exception) {}
                        runOnUiThread {
                            Toast.makeText(this, "Save HTML failed", Toast.LENGTH_SHORT).show()
                        }
                    }
                }.start()
            },
            onFallbackUrl = { url ->
                startUniversalDownload(
                    url = url,
                    userAgent = if (isDesktopMode) desktopUserAgent else defaultUserAgent,
                    mimeType = "text/html",
                    allowDomFallback = false
                )
            }
        )
    }

    private fun openDownloadRecord(record: DownloadHistoryRecord) {
        val mime = resolvedMimeType(record.fileName, record.mimeType)
        if (record.dmId > 0) {
            try {
                val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
                val dmUri = dm.getUriForDownloadedFile(record.dmId)
                if (dmUri != null) {
                    openUri(dmUri, mime, record.fileName)
                    return
                }
            } catch (_: Exception) {}
        }
        if (record.uriString.isNotBlank()) {
            try {
                val parsed = Uri.parse(record.uriString)
                if (parsed.scheme == "content") {
                    openUri(parsed, mime, record.fileName)
                    return
                } else if (parsed.scheme == "file" && !parsed.path.isNullOrBlank()) {
                    openSavedFile(record.fileName, mime, parsed.path)
                    return
                }
            } catch (_: Exception) {}
        }
        openSavedFile(record.fileName, mime, record.filePath.ifBlank { null })
    }

    private fun showDownloadedDialog(uri: Uri?, mime: String, fileName: String, filePath: String? = null) {
        runOnUiThread {
            try {
                presentDownloadPill(fileName) {
                    val effectiveMime = resolvedMimeType(fileName, mime, uri)
                    if (uri != null && uri.scheme == "content") {
                        openUri(uri, effectiveMime, fileName)
                    } else {
                        openSavedFile(fileName, effectiveMime, filePath)
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun presentDownloadPill(fileName: String, onOpen: () -> Unit) {
        try {
            val dp = resources.displayMetrics.density
            val superGlass = GlassUiHelper.isSuperGlass(themeMode)
            val pal = applePalette()
            var pill = downloadPillBar
            if (pill == null) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    elevation = 24f
                    visibility = View.GONE
                    minimumHeight = (54 * dp).toInt()
                    setPadding((14 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
                    outlineProvider = object : android.view.ViewOutlineProvider() {
                        override fun getOutline(view: View, outline: android.graphics.Outline) {
                            outline.setRoundRect(0, 0, view.width, view.height, 22f * dp)
                        }
                    }
                    clipToOutline = true
                }
                val badge = TextView(this).apply {
                    text = "Saved"
                    AppleType.apply(this, AppleType.Role.CAPTION_1, bold = true)
                    setTextColor(pal.accent)
                    setPadding((4 * dp).toInt(), 0, (8 * dp).toInt(), 0)
                }
                val nameTv = TextView(this).apply {
                    AppleType.apply(this, AppleType.Role.SUBHEAD, bold = true)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val openBtn = TextView(this).apply {
                    text = "Open"
                    AppleType.apply(this, AppleType.Role.SUBHEAD, bold = true)
                    gravity = Gravity.CENTER
                    minimumWidth = (60 * dp).toInt()
                    minimumHeight = (48 * dp).toInt()
                    setPadding((14 * dp).toInt(), (6 * dp).toInt(), (14 * dp).toInt(), (6 * dp).toInt())
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        AppleMotion.hapticTick(this)
                        val act = downloadPillAction
                        hideDownloadPillBar()
                        act?.invoke()
                    }
                    AppleMotion.attachFluidPress(this, pressedScale = 0.94f, pressedAlpha = 0.85f)
                }
                val closeBtn = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    contentDescription = "Dismiss download notice"
                    val minSize = (48 * dp).toInt()
                    minimumWidth = minSize
                    minimumHeight = minSize
                    layoutParams = LinearLayout.LayoutParams(minSize, minSize)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        AppleMotion.hapticTick(this)
                        hideDownloadPillBar()
                    }
                    AppleMotion.attachFluidPress(this, pressedScale = 0.90f, pressedAlpha = 0.78f)
                }
                row.addView(badge)
                row.addView(nameTv)
                row.addView(openBtn)
                row.addView(closeBtn)
                val lp = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM
                ).apply {
                    leftMargin = (14 * dp).toInt()
                    rightMargin = (14 * dp).toInt()
                    bottomMargin = (16 * dp).toInt()
                }
                row.layoutParams = lp
                try { glowLayerRef?.addView(row) } catch (_: Exception) { rootLayout.addView(row) }
                downloadPillBar = row
                downloadPillTitleView = nameTv
                downloadPillOpenBtn = openBtn
                downloadPillCloseBtn = closeBtn
                pill = row
            }

            pill.background = if (superGlass && !pal.reducedTransparency) {
                GlassUiHelper.createCrystalPillDrawable(dp, cornerRadiusDp = 22f)
            } else {
                AppleUi.roundedDrawable(this, pal.surfaceElevated, 22f, pal.hairline, 0.85f)
            }
            downloadPillOpenBtn?.apply {
                setTextColor(pal.accent)
                background = AppleUi.rippleSurface(this@MainActivity, pal, pal.accentSoft, 16f)
            }
            downloadPillCloseBtn?.setImageDrawable(AppleUi.closeIconDrawable(this, pal.textSecondary, 16f))
            downloadPillTitleView?.apply {
                setTextColor(pal.textPrimary)
                text = fileName
            }
            downloadPillAction = onOpen

            try {
                val ins = ViewCompat.getRootWindowInsets(rootLayout)
                val navB = ins?.getInsets(WindowInsetsCompat.Type.systemBars())?.bottom ?: 0
                val imeB = ins?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
                val undoOffset = if (undoBar?.visibility == View.VISIBLE) (64 * dp).toInt() else 0
                val lp2 = pill.layoutParams as? FrameLayout.LayoutParams
                if (lp2 != null) {
                    lp2.bottomMargin = maxOf(navB, imeB) + (16 * dp).toInt() + undoOffset
                    pill.layoutParams = lp2
                }
            } catch (_: Exception) {}

            pill.translationY = 18f * dp
            pill.alpha = 0f
            pill.visibility = View.VISIBLE
            pill.bringToFront()
            AppleMotion.springTranslationY(pill, 0f, AppleMotion.SpringSpec.SNAPPY)
            AppleMotion.springAlpha(pill, 1f, AppleMotion.SpringSpec.SNAPPY)
            downloadPillHandler.removeCallbacks(hideDownloadPillRunnable)
            downloadPillHandler.postDelayed(hideDownloadPillRunnable, 12_000L)
        } catch (_: Exception) {}
    }

    private fun hideDownloadPillBar() {
        try {
            downloadPillHandler.removeCallbacks(hideDownloadPillRunnable)
            downloadPillBar?.visibility = View.GONE
            downloadPillAction = null
        } catch (_: Exception) {}
    }

    private val downloadCompleteReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
            val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (id == -1L) return
            val trackedName = activeSystemDownloads.remove(id)
            if (trackedName == null && id != lastDownloadId) return
            try {
                val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
                var status = -1
                var fileName = trackedName ?: lastDownloadedName
                var totalBytes = -1L
                var localUriStr = ""
                var queryMime = ""
                try {
                    dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                        if (c.moveToFirst()) {
                            status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                            val t = c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE))
                            if (!t.isNullOrBlank()) fileName = t
                            totalBytes = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                            localUriStr = c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI)).orEmpty()
                            queryMime = c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_MEDIA_TYPE)).orEmpty()
                        }
                    }
                } catch (_: Exception) {}
                if (status != -1 && status != DownloadManager.STATUS_SUCCESSFUL) return
                val uri = dm.getUriForDownloadedFile(id)
                val mime = resolvedMimeType(
                    fileName.ifBlank { "download" },
                    dm.getMimeTypeForDownloadedFile(id).orEmpty().ifBlank { queryMime },
                    uri
                )
                val filePath = if (localUriStr.startsWith("file://")) Uri.parse(localUriStr).path else null
                val cleanName = fileName.ifBlank { "file" }
                recordDownloadHistory(
                    fileName = cleanName,
                    mimeType = mime,
                    uri = uri,
                    filePath = filePath,
                    sizeBytes = totalBytes,
                    dmId = id
                )
                showDownloadedDialog(uri, mime, cleanName, filePath)
            } catch (_: Exception) {}
        }
    }

    private fun publishToDownloads(part: File, fileName: String, mime: String): Pair<Uri?, String?>? {
        try {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            dir.mkdirs()
            val target = File(dir, fileName)
            if (part.parentFile?.absolutePath == dir.absolutePath) {
                if (part.renameTo(target)) {
                    MediaScannerConnection.scanFile(this, arrayOf(target.absolutePath), arrayOf(mime), null)
                    return Pair(uriForLocalFile(target), target.absolutePath)
                }
            } else {
                part.copyTo(target, overwrite = true)
                part.delete()
                MediaScannerConnection.scanFile(this, arrayOf(target.absolutePath), arrayOf(mime), null)
                return Pair(uriForLocalFile(target), target.absolutePath)
            }
        } catch (_: Exception) { /* fall through to MediaStore */ }
        return if (Build.VERSION.SDK_INT >= 29) {
            try {
                val uri = contentResolver.insert(
                    if (mime.startsWith("image/")) MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    else MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                        put(MediaStore.MediaColumns.MIME_TYPE, mime.ifEmpty { "application/octet-stream" })
                        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    }
                ) ?: return null
                contentResolver.openOutputStream(uri)?.use { out ->
                    part.inputStream().use { it.copyTo(out) }
                } ?: return null
                part.delete()
                Pair(uri, null)
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
    }

    // v31: single-shot variant of the scoped-storage fallback — used when a
    // plain write into public Downloads throws (Android 10). Images go into
    // the Images collection so they show up in gallery apps like Google Photos.
    private fun saveBytesViaMediaStore(data: ByteArray, fileName: String, mime: String): Uri {
        if (Build.VERSION.SDK_INT < 29) throw RuntimeException("storage permission denied")
        val uri = contentResolver.insert(
            if (mime.startsWith("image/")) MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            else MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime.ifEmpty { "application/octet-stream" })
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
        ) ?: throw RuntimeException("cannot create download entry")
        contentResolver.openOutputStream(uri)?.use { it.write(data) }
            ?: throw RuntimeException("cannot open download stream")
        return uri
    }

    private fun saveRawBase64(dataUri: String, mimeTypeHint: String) {
        Thread {
            try {
                val commaIndex = dataUri.indexOf(",")
                if (commaIndex != -1) {
                    val header = dataUri.substring(0, commaIndex)
                    val rawBase64 = dataUri.substring(commaIndex + 1)
                    val bytes = Base64.decode(rawBase64, Base64.DEFAULT)

                    val sniffed = sniffFileType(bytes)
                    val extension = when {
                        sniffed.second.isNotEmpty() -> sniffed.second
                        header.contains("video/mp4") || mimeTypeHint.contains("video/mp4") -> ".mp4"
                        header.contains("video/webm") || mimeTypeHint.contains("video/webm") -> ".webm"
                        header.contains("image/png") -> ".png"
                        header.contains("image/jpeg") || header.contains("image/jpg") -> ".jpg"
                        header.contains("image/webp") -> ".webp"
                        header.contains("application/pdf") -> ".pdf"
                        else -> ".mp4"
                    }
                    // v21: scan with the CORRECT mime — the old code always
                    // told Android "video/mp4", so images saved from data:
                    // URLs never showed up in Google Photos.
                    val scanMime = sniffed.first.ifEmpty {
                        header.substringAfter("data:", "").substringBefore(';').ifEmpty { "application/octet-stream" }
                    }

                    val isVideo = scanMime.startsWith("video/") || extension in listOf(".mp4", ".webm", ".mkv")
                    val isImage = scanMime.startsWith("image/") || extension in listOf(".jpg", ".jpeg", ".png", ".webp", ".gif")
                    val prefix = if (isVideo) "Pulse_Video_" else if (isImage) "Pulse_Image_" else "Pulse_File_"
                    val fileName = "$prefix${System.currentTimeMillis()}$extension"
                    var savedUri: Uri? = null
                    var savedPath: String? = null
                    try {
                        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                        downloadsDir.mkdirs()
                        val targetFile = File(downloadsDir, fileName)
                        targetFile.outputStream().use { it.write(bytes) }
                        savedPath = targetFile.absolutePath
                        savedUri = uriForLocalFile(targetFile)
                        MediaScannerConnection.scanFile(
                            this@MainActivity,
                            arrayOf(targetFile.absolutePath),
                            arrayOf(scanMime),
                            null
                        )
                    } catch (_: Exception) {
                        // v31: scoped storage (Android 10) — MediaStore fallback.
                        savedUri = saveBytesViaMediaStore(bytes, fileName, scanMime)
                    }

                    recordDownloadHistory(
                        fileName = fileName,
                        mimeType = scanMime,
                        uri = savedUri,
                        filePath = savedPath,
                        sizeBytes = bytes.size.toLong()
                    )
                    UniversalDownloadService.notifyExternalCompleted(
                        this@MainActivity,
                        fileName = fileName,
                        mimeType = scanMime,
                        uri = savedUri,
                        filePath = savedPath,
                        sizeBytes = bytes.size.toLong()
                    )
                    showDownloadedDialog(savedUri, scanMime, fileName, savedPath)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Save failed: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun saveGeneratedImageToDownloads(
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
        onComplete: (Boolean, String) -> Unit
    ) {
        try {
            var savedUri: Uri? = null
            var savedPath: String? = null
            try {
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                downloadsDir.mkdirs()
                val targetFile = File(downloadsDir, fileName)
                targetFile.outputStream().use { it.write(bytes) }
                savedPath = targetFile.absolutePath
                savedUri = uriForLocalFile(targetFile)
                MediaScannerConnection.scanFile(
                    this@MainActivity,
                    arrayOf(targetFile.absolutePath),
                    arrayOf(mimeType),
                    null
                )
            } catch (_: Exception) {
                savedUri = saveBytesViaMediaStore(bytes, fileName, mimeType)
            }
            recordDownloadHistory(
                fileName = fileName,
                mimeType = mimeType,
                uri = savedUri,
                filePath = savedPath,
                sizeBytes = bytes.size.toLong()
            )
            UniversalDownloadService.notifyExternalCompleted(
                this@MainActivity,
                fileName = fileName,
                mimeType = mimeType,
                uri = savedUri,
                filePath = savedPath,
                sizeBytes = bytes.size.toLong()
            )
            showDownloadedDialog(savedUri, mimeType, fileName, savedPath)
            onComplete(true, "Saved to Downloads: $fileName")
        } catch (e: Exception) {
            onComplete(false, e.localizedMessage ?: "Could not save image")
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 102 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            pendingDownload?.let {
                executeDownload(it)
                pendingDownload = null
            }
        }
        // v72: without this permission Android 13+ hides the service
        // notification, which is why background music looked like it ran with
        // no notification at all. If it is refused, say so plainly and switch
        // the feature back off rather than leaving it in a half-working state.
        if (requestCode == 4711) {
            val granted = grantResults.isNotEmpty() &&
                    grantResults[0] == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                bgMusicEnabled = false
                prefs.edit().putBoolean("bg_music", false).commit()
                stopPlaybackService()
                Toast.makeText(
                    applicationContext,
                    "Notifications are blocked, so background music was turned off. " +
                        "Allow notifications for Pulse Horizon and try again.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        if (requestCode == 4714) {
            val granted = grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED
            if (granted) {
                WeatherAlertManager.setAlertsEnabled(prefs, true)
                WeatherAlertManager.syncBackgroundSchedule(applicationContext, prefs)
                weatherSnapshot?.let { snap ->
                    WeatherAlertManager.evaluateAndNotifyIfNeeded(
                        context = applicationContext,
                        prefs = prefs,
                        snapshot = snap,
                        useFahrenheit = weatherUseFahrenheit
                    )
                }
                Toast.makeText(applicationContext, "Extreme weather alerts enabled", Toast.LENGTH_SHORT).show()
            } else {
                WeatherAlertManager.setAlertsEnabled(prefs, false)
                WeatherAlertManager.syncBackgroundSchedule(applicationContext, prefs)
                Toast.makeText(
                    applicationContext,
                    "Allow notifications to receive real-time extreme weather alerts.",
                    Toast.LENGTH_LONG
                ).show()
            }
            weatherOverlay?.refreshAlertToggleUi()
        }
        if (requestCode == 101 || requestCode == reqEdgeGlowAudioPermission || requestCode == reqVoiceAudioPermission) {
            val granted = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                updateEdgeGlow()
            }
            if (requestCode == reqVoiceAudioPermission) {
                val voiceGranted = grantResults.isNotEmpty() &&
                    grantResults[0] == PackageManager.PERMISSION_GRANTED
                val cb = pendingVoiceAudioCallback
                pendingVoiceAudioCallback = null
                cb?.invoke(voiceGranted)
            }
        }
    }

    // ---------------- v66: TAB STRIP ----------------
    // ---- v167: ONE tab screen and ONE bookmark screen -------------------
    // The address-bar tab button and the 3-dot menu's Bookmarks entry used to
    // fall back to the app's OWN dialogs whenever the user was on a website,
    // so the browser showed two different tab lists and two different bookmark
    // lists. Both entries now open the home page's own screens, from anywhere:
    // the app loads the home page over the current tab, shows the page's
    // overlay, and puts the tab back where it was when the overlay closes.
    private var overlayReturnUrl: String? = null
    private var pendingHomeOverlay: String? = null
    private var overlayShowing = false

    private fun openHomeOverlay(which: String) {
        try {
            val onHome = webView.url?.contains("android_asset/home.html") == true
            if (onHome) {
                if (!overlayShowing) {
                    overlayReturnUrl = null
                }
                pendingHomeOverlay = null
                val openOverlayNow = {
                    if (which == "tabs") switcherModalOpen = true
                    renderTabs()
                    pushBookmarksToHome()
                    webView.evaluateJavascript(overlayOpenJs(which), null)
                }
                if (which == "tabs" && isHomeScreenCapturable(activeTab)) {
                    // Take the real picture of the home page first, then open.
                    captureCurrentTabThumbnailAsync(activeTab) {
                        if (!isFinishing) openOverlayNow()
                    }
                } else {
                    openOverlayNow()
                }
                return
            }
            // Coming from a website: capture a live PixelCopy preview FIRST,
            // remember where to come back to, then open home.html with the overlay.
            syncActiveTab()
            val targetUrl = webView.url
            overlayReturnUrl = targetUrl
            pendingHomeOverlay = which
            if (which == "tabs") switcherModalOpen = true
            captureCurrentTabThumbnailAsync(activeTab) {
                if (!isFinishing && pendingHomeOverlay == which) {
                    webView.loadUrl(homeUrl)
                }
            }
        } catch (_: Exception) {}
    }

    private fun overlayOpenJs(which: String): String =
        if (which == "bookmarks")
            "try{ if (window.openBookmarkPreview) openBookmarkPreview(); }catch(e){}"
        else
            "try{ if (window.openTabSwitcher) openTabSwitcher(); }catch(e){}"

    // Called by the page when its overlay is dismissed with the X.
    private fun returnFromHomeOverlay() {
        try {
            switcherModalOpen = false
            val back = overlayReturnUrl
            overlayReturnUrl = null
            overlayShowing = false
            if (back.isNullOrBlank() || back == webView.url) {
                val target = if (tabs.isNotEmpty()) tabs[activeTab.coerceIn(0, tabs.size - 1)].url else homeUrl
                if (!target.startsWith("file:") && target != webView.url) {
                    webView.loadUrl(target)
                }
                return
            }
            // Going back through history restores the page from cache and
            // keeps its scroll position; loadUrl would re-fetch it.
            if (webView.canGoBack()) {
                AppleMotion.hapticSelection(webView)
                webView.goBack()
            } else {
                AppleMotion.hapticSelection(webView)
                webView.loadUrl(back)
            }
        } catch (_: Exception) {}
    }

    private fun clearOverlayState() {
        overlayReturnUrl = null
        pendingHomeOverlay = null
        overlayShowing = false
        switcherModalOpen = false
    }

    // ---- v166: the single pulse:// router -------------------------------
    private fun handlePulseUrl(url: String, view: WebView?) {
        try {
            when {
                url.startsWith("pulse://newtab") -> newTab()
                url.startsWith("pulse://capturetabs") -> {
                    captureCurrentTabThumbnailAsync { renderTabs() }
                    renderTabs()
                }
                url.startsWith("pulse://tab/") ->
                    url.removePrefix("pulse://tab/").toIntOrNull()?.let { switchToTab(it) }
                url.startsWith("pulse://closetab/") ->
                    url.removePrefix("pulse://closetab/").toIntOrNull()?.let { closeTab(it) }
                url.startsWith("pulse://closeall") -> closeAllTabsNow()
                url.startsWith("pulse://retry") -> {
                    val back = lastFailedUrl
                    if (back != null) view?.loadUrl(back) else view?.reload()
                }
            }
        } catch (_: Exception) {}
    }

    private fun renderTabs() {
        tabRow.removeAllViews()
        tabs.forEachIndexed { i, t ->
            val label = (t.title.ifBlank { "New tab" }).trim().take(14)
            val cell = Button(this).apply {
                text = label
                textSize = 12f
                isAllCaps = false
                setTextColor(if (i == activeTab) Color.WHITE else Color.GRAY)
                setBackgroundColor(
                    if (i == activeTab) colLine else Color.TRANSPARENT
                )
                setPadding(24, 10, 24, 10)
                setOnClickListener {
                    AppleMotion.hapticSelection(this)
                    switchToTab(i)
                }
                // long-press a tab to close it
                setOnLongClickListener {
                    AppleMotion.hapticTick(this)
                    closeTab(i)
                    true
                }
                AppleMotion.attachFluidPress(this, pressedScale = 0.95f, pressedAlpha = 0.84f)
            }
            tabRow.addView(cell)
        }
        tabRow.addView(Button(this).apply {
            text = "+"
            textSize = 16f
            setTextColor(colText)
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(28, 0, 28, 0)
            setOnClickListener {
                AppleMotion.hapticTick(this)
                newTab()
            }
            AppleMotion.attachFluidPress(this, pressedScale = 0.92f, pressedAlpha = 0.80f)
        })
        if (::tabStrip.isInitialized) tabStrip.visibility = if (chromeHidden) View.GONE else View.VISIBLE
        if (::tabCountBtn.isInitialized) {
            try {
                tabCountBtn.text = AddressBarUi.formatTabCountLabel(tabs.size)
                if (lastRenderedTabCount in 0..99 && lastRenderedTabCount != tabs.size &&
                    !AppleMotion.isReducedMotion(this)
                ) {
                    tabCountBtn.scaleX = 1.18f
                    tabCountBtn.scaleY = 1.18f
                    AppleMotion.springScale(tabCountBtn, 1f, AppleMotion.SpringSpec.MOMENTUM_HANDOFF)
                }
                lastRenderedTabCount = tabs.size
            } catch (_: Exception) {}
        }
        // v139: keep the page's tab screen in step with the real tabs (with real thumbnail previews)
        try {
            val arr = org.json.JSONArray()
            tabs.forEachIndexed { i, t ->
                val o = org.json.JSONObject()
                o.put("title", t.title.ifBlank { "New tab" })
                o.put("url", if (t.url.startsWith("file:")) "" else t.url)
                o.put("home", t.url.startsWith("file:"))
                o.put("active", i == activeTab)
                val thumbBytes = t.thumb
                if (thumbBytes != null && thumbBytes.isNotEmpty()) {
                    o.put("thumb", "data:image/jpeg;base64," + Base64.encodeToString(thumbBytes, Base64.NO_WRAP))
                } else {
                    o.put("thumb", "")
                }
                arr.put(o)
            }
            webView.evaluateJavascript(
                "try{ if (window.phSetTabs) phSetTabs(" + arr.toString() + "); }catch(e){}", null
            )
        } catch (_: Exception) {}
    }

    // --- Group C: Bounded Thumbnail Cache for Tabs ---------------------------
    // Stored as compressed JPEG bytes (NOT raw bitmaps) to ensure zero memory bloat.
    // Hard cap of 8 thumbnails, small fixed 160x120 px. Oldest evicted on cap.
    // Dropped when tab closes and when app backgrounds.
    private val tabThumbnails = object : LinkedHashMap<String, ByteArray>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean {
            return size > 8
        }
    }

    // v73: a tab with no page yet (about:blank, empty URL, or one of the local
    // asset pages) has nothing worth photographing. The old code still ran
    // webView.draw() on it, and drawing a hardware-accelerated WebView into a
    // software bitmap comes back as pixel noise — that is the "empty tab shows
    // pixels instead of a real preview" bug. Skipping the capture leaves thumb
    // null, so the tab card falls back to its default artwork.
    private fun isBlankThumbTarget(): Boolean {
        val u = try { webView.url } catch (_: Exception) { null }
        if (u.isNullOrBlank()) return true
        val t = u.trim().lowercase()
        return t.startsWith("about:") ||
            t.contains("android_asset/home.html") ||
            t.contains("android_asset/terms")
    }

    // The empty (home) tab can be photographed - but ONLY with PixelCopy, which
    // reads what the compositor really shows. The old software webView.draw()
    // path is what produced pixel noise, so the synchronous capture below still
    // refuses home pages. We also refuse while the tab screen or the bookmark
    // screen is open, or we would photograph the overlay itself and store it as
    // the tab's preview.
    private fun isHomeScreenCapturable(targetIndex: Int): Boolean {
        if (targetIndex !in tabs.indices) return false
        if (!tabs[targetIndex].url.startsWith("file:")) return false
        val u = try { webView.url } catch (_: Exception) { null } ?: return false
        if (!u.contains("android_asset/home.html")) return false
        return !switcherModalOpen && !overlayShowing && pendingHomeOverlay == null
    }

    private fun captureCurrentTabThumbnail() {
        if (tabs.isEmpty() || activeTab !in tabs.indices) return
        if (isBlankThumbTarget()) return
        try {
            val w = webView.width
            val h = webView.height
            if (w <= 0 || h <= 0) return
            val outW = 360
            val outH = 440
            val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.parseColor("#0F172A"))
            val scale = outW.toFloat() / w.toFloat()
            canvas.scale(scale, scale)
            canvas.translate(-webView.scrollX.toFloat(), -webView.scrollY.toFloat())
            webView.draw(canvas)
            val out = java.io.ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 76, out)
            bmp.recycle()
            tabs[activeTab].thumb = out.toByteArray()
        } catch (_: Exception) {}
    }

    private fun captureCurrentTabThumbnailAsync(
        targetIndex: Int = activeTab,
        onCaptured: (() -> Unit)? = null
    ) {
        if (tabs.isEmpty() || targetIndex !in tabs.indices) {
            onCaptured?.invoke()
            return
        }
        if (isBlankThumbTarget() && !isHomeScreenCapturable(targetIndex)) {
            onCaptured?.invoke()
            return
        }
        val w = webView.width
        val h = webView.height
        if (w <= 0 || h <= 0 || !webView.isAttachedToWindow) {
            captureCurrentTabThumbnail()
            onCaptured?.invoke()
            return
        }
        try {
            val loc = IntArray(2)
            webView.getLocationInWindow(loc)
            val cropH = minOf(h, (w.toFloat() * 440f / 360f).toInt().coerceAtLeast(1))
            val srcRect = android.graphics.Rect(loc[0], loc[1], loc[0] + w, loc[1] + cropH)
            val outW = 360
            val outH = 440
            val rawBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            android.view.PixelCopy.request(
                window,
                srcRect,
                rawBmp,
                { copyResult ->
                    if (copyResult == android.view.PixelCopy.SUCCESS) {
                        Thread {
                            try {
                                val bos = java.io.ByteArrayOutputStream()
                                rawBmp.compress(Bitmap.CompressFormat.JPEG, 76, bos)
                                val bytes = bos.toByteArray()
                                runOnUiThread {
                                    if (targetIndex in tabs.indices) {
                                        tabs[targetIndex].thumb = bytes
                                    }
                                    onCaptured?.invoke()
                                }
                            } catch (_: Exception) {
                                runOnUiThread {
                                    captureCurrentTabThumbnail()
                                    onCaptured?.invoke()
                                }
                            } finally {
                                try { rawBmp.recycle() } catch (_: Exception) {}
                            }
                        }.start()
                    } else {
                        try { rawBmp.recycle() } catch (_: Exception) {}
                        captureCurrentTabThumbnail()
                        onCaptured?.invoke()
                    }
                },
                android.os.Handler(android.os.Looper.getMainLooper())
            )
        } catch (_: Exception) {
            captureCurrentTabThumbnail()
            onCaptured?.invoke()
        }
    }

    // ---------------- v84: TAB STATE ----------------
    // Chromium keeps scroll position and partially typed form data in its own
    // session records, but Android's WebView does not. So we read them out of
    // the page before a tab is discarded and put them back on return.

    private fun captureTabState(onDone: () -> Unit) {
        captureCurrentTabThumbnail()
        syncActiveTab()
        try {
            webView.evaluateJavascript(
                "(function(){try{var out={y:window.scrollY||0,f:[]};" +
                    "var els=document.querySelectorAll('input,textarea');" +
                    "for(var i=0;i<els.length;i++){var e=els[i];" +
                    "var t=(e.type||'').toLowerCase();" +
                    "if(t==='hidden'||t==='submit'||t==='button'||t==='checkbox'||t==='radio')continue;" +
                    "out.f.push(e.value||'');}" +
                    "return JSON.stringify(out);}catch(e){return '';}})()"
            ) { v ->
                if (tabs.isNotEmpty()) {
                    val i = activeTab.coerceIn(0, tabs.size - 1)
                    val raw = unescapeJson(v)
                    if (raw.isNotEmpty() && !incognitoMode) {
                        tabs[i].scrollY = extractScrollY(raw)
                        tabs[i].formJson = raw
                    }
                }
                onDone()
            }
        } catch (_: Exception) {
            onDone()
        }
    }

    private fun unescapeJson(v: String?): String {
        if (v == null || v == "null") return ""
        var t = v.trim()
        if (t.length >= 2 && t.startsWith("\"") && t.endsWith("\"")) {
            t = t.substring(1, t.length - 1)
        }
        return t.replace("\\\"", "\"").replace("\\\\", "\\")
    }

    private fun extractScrollY(json: String): Int {
        return try {
            val m = Regex("\"y\"\\s*:\\s*(\\d+)").find(json)
            m?.groupValues?.get(1)?.toIntOrNull() ?: 0
        } catch (_: Exception) {
            0
        }
    }

    private fun restoreTabState() {
        if (tabs.isEmpty()) return
        val i = activeTab.coerceIn(0, tabs.size - 1)
        val rec = tabs[i]
        try {
            val js = "(function(){try{window.scrollTo(0," + rec.scrollY + ");" +
                    "var d=" + (if (rec.formJson.isBlank()) "null" else rec.formJson) + ";" +
                    "if(d&&d.f){var els=document.querySelectorAll('input,textarea');" +
                    "for(var i=0;i<els.length&&i<d.f.length;i++){var e=els[i];" +
                    "var t=(e.type||'').toLowerCase();" +
                    "if(t==='hidden'||t==='submit'||t==='button'||t==='checkbox'||t==='radio')continue;" +
                    "if(!e.value){e.value=d.f[i];}}}" +
                    "return '1';}catch(e){return '0';}})()"
            webView.evaluateJavascript(js, null)
        } catch (_: Exception) {
        }
    }

    private fun hasUnsentInput(cb: (Boolean) -> Unit) {
        try {
            webView.evaluateJavascript(
                "(function(){try{var els=document.querySelectorAll('input,textarea');" +
                    "for(var i=0;i<els.length;i++){var e=els[i];" +
                    "var t=(e.type||'').toLowerCase();" +
                    "if(t==='hidden'||t==='submit'||t==='button'||t==='checkbox'||t==='radio')continue;" +
                    "if(e.value&&e.value.length>0)return '1';}return '0';}catch(e){return '0';}})()"
            ) { v -> cb(v != null && v.contains("1")) }
        } catch (_: Exception) {
            cb(false)
        }
    }

    private fun syncActiveTab() {
        if (tabs.isEmpty()) return
        // v167: while the home page is only showing the tab/bookmark overlay
        // over a website, the WebView's URL is the home page - do not write
        // that into the tab record, or the website would be forgotten.
        try {
            if ((overlayShowing || pendingHomeOverlay != null) &&
                webView.url?.contains("android_asset/home.html") == true) return
        } catch (_: Exception) {}
        val i = activeTab.coerceIn(0, tabs.size - 1)
        tabs[i].url = try { webView.url ?: homeUrl } catch (_: Exception) { homeUrl }
        tabs[i].title = try { webView.title ?: "" } catch (_: Exception) { "" }
    }


    // ---- v135: the offline page --------------------------------------
    // Shown when a main-frame load fails because there is no connection.
    // Replaces the black screen the WebView would otherwise leave behind.
    private fun showOfflinePage() {
        val superGlass = GlassUiHelper.isSuperGlass(themeMode)
        val classic = GlassUiHelper.isClassic(themeMode)
        val dark = isDarkNow()
        val bg = when {
            classic -> "radial-gradient(circle at 50% 0%, rgba(6,182,212,0.14) 0%, transparent 55%), #020617"
            superGlass -> "radial-gradient(circle at 20% 18%, rgba(56,189,248,0.42) 0%, transparent 45%), " +
                "radial-gradient(circle at 82% 76%, rgba(168,85,247,0.34) 0%, transparent 48%), #040914"
            dark -> "#0E0E0E"
            else -> "#FFFFFF"
        }
        val fg = if (classic) "#F1F5F9" else if (superGlass || dark) "#EEF1F6" else "#12151C"
        val dim = when {
            classic -> "#94A3B8"
            superGlass -> "#B8C7E0"
            dark -> "#8B93A7"
            else -> "#5B6478"
        }
        val accent = if (classic) "#22D3EE" else "#39D0FF"
        val cardCss = when {
            classic -> "background:#0F172A;border:1px solid rgba(6,182,212,0.42);border-radius:16px;padding:28px 22px;" +
                "box-shadow:0 0 22px rgba(6,182,212,0.18);"
            superGlass -> "background:linear-gradient(155deg,rgba(255,255,255,0.11) 0%,rgba(255,255,255,0.03) 65%,rgba(56,189,248,0.07) 100%);" +
                "-webkit-backdrop-filter:blur(10px) saturate(175%);backdrop-filter:blur(10px) saturate(175%);" +
                "border:1px solid rgba(255,255,255,0.34);border-radius:24px;padding:28px 22px;" +
                "box-shadow:0 18px 40px rgba(0,0,0,0.34),inset 0 1px 0 rgba(255,255,255,0.48);"
            else -> ""
        }
        val html = "<!DOCTYPE html><html><head><meta name=\"viewport\" " +
            "content=\"width=device-width,initial-scale=1\"><style>" +
            "html,body{margin:0;height:100%}body{background:" + bg + ";color:" + fg +
            ";font:16px/1.5 Roboto,system-ui,-apple-system,sans-serif;display:flex;" +
            "align-items:center;justify-content:center;text-align:center;padding:24px}" +
            ".w{max-width:320px;" + cardCss + "}.c{width:56px;height:56px;margin:0 auto 18px;border-radius:50%;" +
            "border:2px solid " + accent + ";display:flex;align-items:center;justify-content:center;" +
            "font-size:26px;color:" + accent + "}h1{font-size:19px;margin:0 0 8px}" +
            "p{color:" + dim + ";font-size:14px;margin:0 0 22px}" +
            "button{background:" + accent + ";color:#04121c;border:0;border-radius:12px;" +
            "padding:13px 26px;font-size:15px;font-weight:600}" +
            "</style></head><body><div class=\"w\"><div class=\"c\">!</div>" +
            "<h1>You are offline</h1><p>This page needs a connection. Check your " +
            "Wi-Fi or mobile data and try again.</p>" +
            "<button onclick=\"location.href='pulse://retry'\">Try again</button>" +
            "</div></body></html>"
        try {
            webView.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
        } catch (_: Exception) {}
    }

    // v137: the home page is a web page, so it does not know about the
    // browser's own Dark/Light setting. Tell it, on every load and on every
    // change of the setting.
    private fun tellHomePageTheme() {
        try {
            val mode = when (themeMode) {
                "glass" -> "glass"
                GlassUiHelper.THEME_SUPER_GLASS -> GlassUiHelper.THEME_SUPER_GLASS
                GlassUiHelper.THEME_CLASSIC -> GlassUiHelper.THEME_CLASSIC
                else -> if (isDarkNow()) "dark" else "light"
            }
            val light = (mode == "light")
            val isSys = (themeMode == "system")
            webView.evaluateJavascript(
                "try{ if (window.phSetTheme) phSetTheme('$mode', $light, $isSys); }catch(e){}", null
            )
            pushWeatherToHomePage()
            pushTopInsetToAssetPage()
        } catch (_: Exception) {}
    }

    private fun pushTopInsetToAssetPage() {
        try {
            if (!::webView.isInitialized || !::topChromeWrapper.isInitialized) return
            val url = webView.url ?: return
            if (!url.startsWith("file:///android_asset/")) return
            val dp = resources.displayMetrics.density.coerceAtLeast(1f)
            val insetDp = if (GlassUiHelper.isSuperGlass(themeMode) && !chromeHidden && topBar.visibility == View.VISIBLE) {
                ((topChromeWrapper.height + (8f * dp)) / dp).toInt().coerceAtLeast(0)
            } else {
                0
            }
            webView.evaluateJavascript(
                "try{ if (window.phSetTopInset) phSetTopInset($insetDp); }catch(e){}", null
            )
        } catch (_: Exception) {}
    }

    // v148: the tab-closed undo bar with a live 5-second countdown.
    private fun showTabUndo(removed: TabRecord, removedIndex: Int = -1, replacedLastWithBlank: Boolean = false) {
        pendingUndoAll = null
        pendingUndo = removed
        pendingUndoIndex = removedIndex
        undoReplacedLastTabWithBlank = replacedLastWithBlank
        val title = removed.title.ifBlank { "Tab" }.take(28)
        presentUndoBar("\"$title\" closed")
    }

    private fun showTabUndoAll(closedTabs: List<TabRecord>) {
        pendingUndo = null
        pendingUndoIndex = -1
        undoReplacedLastTabWithBlank = false
        pendingUndoAll = closedTabs
        presentUndoBar("All ${closedTabs.size} tabs closed")
    }

    private fun presentUndoBar(messageText: String) {
        presentBar(messageText, "UNDO", 5, countdown = true) { performTabUndo() }
    }

    private fun presentActionBar(
        messageText: String,
        actionLabel: String,
        seconds: Int = 5,
        countdown: Boolean = true,
        onAction: () -> Unit
    ) {
        presentBar(messageText, actionLabel, seconds, countdown, onAction)
    }

    private fun presentBar(
        messageText: String,
        actionLabel: String,
        seconds: Int,
        countdown: Boolean,
        onAction: () -> Unit
    ) {
        try {
            val dp = resources.displayMetrics.density
            val superGlass = GlassUiHelper.isSuperGlass(themeMode)
            val pal = applePalette()
            var bar = undoBar
            if (bar == null) {
                val container = FrameLayout(this).apply {
                    elevation = 24f
                    visibility = View.GONE
                    outlineProvider = object : android.view.ViewOutlineProvider() {
                        override fun getOutline(view: View, outline: android.graphics.Outline) {
                            outline.setRoundRect(0, 0, view.width, view.height, 18f * dp)
                        }
                    }
                    clipToOutline = true
                }
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = (52 * dp).toInt()
                    setPadding((16 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
                }
                val label = TextView(this).apply {
                    AppleType.apply(this, AppleType.Role.SUBHEAD)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                }
                val undoBtn = TextView(this).apply {
                    text = "UNDO (5s)"
                    AppleType.apply(this, AppleType.Role.SUBHEAD, bold = true, tabular = true)
                    gravity = Gravity.CENTER
                    minimumWidth = (64 * dp).toInt()
                    minimumHeight = (48 * dp).toInt()
                    setPadding((14 * dp).toInt(), (6 * dp).toInt(), (14 * dp).toInt(), (6 * dp).toInt())
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        AppleMotion.hapticTick(this)
                        val act = barAction
                        act?.invoke()
                        hideUndoBar()
                    }
                    AppleMotion.attachFluidPress(this, pressedScale = 0.94f, pressedAlpha = 0.85f)
                }
                row.addView(label)
                row.addView(undoBtn)
                container.addView(
                    row,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT
                    )
                )
                val lp = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM
                )
                lp.bottomMargin = (16 * dp).toInt()
                lp.leftMargin = (14 * dp).toInt()
                lp.rightMargin = (14 * dp).toInt()
                container.layoutParams = lp
                try { glowLayerRef?.addView(container) } catch (_: Exception) { rootLayout.addView(container) }
                undoBar = container
                undoBlurView = null
                undoRowView = row
                undoLabelView = label
                undoBtnView = undoBtn
                bar = container
            }

            if (superGlass && !pal.reducedTransparency) {
                bar?.background = GlassUiHelper.createCrystalGlassDrawable(dp, cornerRadiusDp = 18f)
            } else {
                bar?.background = AppleUi.roundedDrawable(this, pal.surfaceElevated, 18f, pal.hairline, 0.85f)
            }
            barAction = onAction
            barActionLabel = actionLabel
            undoLabelView?.apply {
                setTextColor(pal.textPrimary)
                text = messageText
            }
            undoBtnView?.apply {
                setTextColor(pal.accent)
                background = AppleUi.rippleSurface(this@MainActivity, pal, pal.accentSoft, 12f)
                text = if (countdown) "$actionLabel (${seconds}s)" else actionLabel
            }

            try {
                val ins = ViewCompat.getRootWindowInsets(rootLayout)
                val navB = ins?.getInsets(WindowInsetsCompat.Type.systemBars())?.bottom ?: 0
                val imeB = ins?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
                val lp2 = bar?.layoutParams as? FrameLayout.LayoutParams
                if (lp2 != null) {
                    lp2.bottomMargin = maxOf(navB, imeB) + (16 * dp).toInt()
                    bar?.layoutParams = lp2
                }
            } catch (_: Exception) {}

            undoSecondsLeft = seconds
            bar?.let { b ->
                b.translationY = 18f * dp
                b.alpha = 0f
                b.visibility = View.VISIBLE
                b.bringToFront()
                AppleMotion.springTranslationY(b, 0f, AppleMotion.SpringSpec.SNAPPY)
                AppleMotion.springAlpha(b, 1f, AppleMotion.SpringSpec.SNAPPY)
            }
            undoHandler.removeCallbacks(hideUndoRunnable)
            undoHandler.removeCallbacks(undoTickRunnable)
            if (countdown) undoHandler.postDelayed(undoTickRunnable, 1000L)
            undoHandler.postDelayed(hideUndoRunnable, seconds * 1000L + 50L)
        } catch (_: Exception) {}
    }

    private fun performTabUndo() {
        try {
            val all = pendingUndoAll
            val single = pendingUndo
            val idx = pendingUndoIndex
            val replaceBlank = undoReplacedLastTabWithBlank
            val inSwitcher = switcherModalOpen && webView.url?.contains("android_asset/home.html") == true
            if (all != null && all.isNotEmpty()) {
                tabs.clear()
                tabs.addAll(all)
                activeTab = 0
                pendingUndoAll = null
                undoReplacedLastTabWithBlank = false
                renderTabs()
                if (!inSwitcher) {
                    applyDeskMode(tabs[activeTab].isDesktop)
                    pendingRestore = true
                    GlassUiHelper.pauseSampling(1500L)
                    webView.loadUrl(tabs[activeTab].url.ifBlank { homeUrl })
                } else {
                    overlayReturnUrl = if (tabs[activeTab].url.startsWith("file:")) null else tabs[activeTab].url
                    overlayShowing = overlayReturnUrl != null
                }
            } else if (single != null) {
                val replaced = replaceBlank &&
                    tabs.size == 1 &&
                    tabs[0].url == homeUrl &&
                    tabs[0].title == "New tab"
                if (replaced) {
                    tabs[0] = single
                    activeTab = 0
                } else {
                    val insertAt = if (idx in 0..tabs.size) idx else tabs.size
                    tabs.add(insertAt, single)
                    activeTab = insertAt
                }
                pendingUndo = null
                pendingUndoIndex = -1
                undoReplacedLastTabWithBlank = false
                renderTabs()
                if (!inSwitcher) {
                    applyDeskMode(single.isDesktop)
                    applyAutoHideNow()
                    pendingRestore = true
                    GlassUiHelper.pauseSampling(1500L)
                    webView.loadUrl(single.url.ifBlank { homeUrl })
                } else {
                    overlayReturnUrl = if (single.url.startsWith("file:")) null else single.url
                    overlayShowing = overlayReturnUrl != null
                }
            }
        } catch (_: Exception) {}
        hideUndoBar()
    }

    private fun hideUndoBar() {
        try {
            undoHandler.removeCallbacks(hideUndoRunnable)
            undoHandler.removeCallbacks(undoTickRunnable)
            undoBlurView?.visibility = View.GONE
            undoBar?.visibility = View.GONE
            pendingUndo = null
            pendingUndoIndex = -1
            pendingUndoAll = null
            undoReplacedLastTabWithBlank = false
            barAction = null
            pendingBookmarkUndo = null
            pendingBookmarkUndoIndex = -1
        } catch (_: Exception) {}
    }

    private fun newTab() {
        if (isHomeScreenCapturable(activeTab)) {
            // Leaving an empty tab: keep a real picture of it for the tab screen.
            captureCurrentTabThumbnailAsync(activeTab) { if (!isFinishing) newTabNow() }
            return
        }
        newTabNow()
    }

    private fun animateWebViewTabOpen() {
        if (!::webView.isInitialized || AppleMotion.isReducedMotion(this)) return
        tabAnimGen++
        val dp = resources.displayMetrics.density
        webView.animate().cancel()
        webView.pivotX = (webView.width.takeIf { it > 0 } ?: 1080) * 0.5f
        webView.pivotY = (webView.height.takeIf { it > 0 } ?: 1920) * 0.5f
        webView.translationX = 0f
        webView.translationY = 24f * dp
        webView.scaleX = 0.93f
        webView.scaleY = 0.93f
        webView.alpha = 0.40f
        AppleMotion.springScale(webView, 1f, AppleMotion.SpringSpec.CRITICALLY_DAMPED)
        AppleMotion.springTranslationY(webView, 0f, AppleMotion.SpringSpec.CRITICALLY_DAMPED)
        AppleMotion.springAlpha(webView, 1f, AppleMotion.SpringSpec.SNAPPY)
    }

    private fun animateWebViewTabSwitch(direction: Int) {
        if (!::webView.isInitialized || AppleMotion.isReducedMotion(this)) return
        tabAnimGen++
        val dp = resources.displayMetrics.density
        webView.animate().cancel()
        webView.translationX = direction * 24f * dp
        webView.translationY = 0f
        webView.scaleX = 0.97f
        webView.scaleY = 0.97f
        webView.alpha = 0.52f
        AppleMotion.springTranslationX(webView, 0f, AppleMotion.SpringSpec.CRITICALLY_DAMPED)
        AppleMotion.springScale(webView, 1f, AppleMotion.SpringSpec.SNAPPY)
        AppleMotion.springAlpha(webView, 1f, AppleMotion.SpringSpec.SNAPPY)
    }

    private fun animateWebViewTabClose(onSwap: () -> Unit) {
        if (!::webView.isInitialized || AppleMotion.isReducedMotion(this)) {
            onSwap()
            return
        }
        tabAnimGen++
        val gen = tabAnimGen
        val dp = resources.displayMetrics.density
        webView.animate().cancel()
        webView.pivotX = (webView.width.takeIf { it > 0 } ?: 1080) * 0.5f
        webView.pivotY = (webView.height.takeIf { it > 0 } ?: 1920) * 0.5f
        webView.animate()
            .scaleX(0.92f)
            .scaleY(0.92f)
            .translationY(18f * dp)
            .alpha(0.14f)
            .setDuration(125L)
            .setInterpolator(android.view.animation.DecelerateInterpolator(1.8f))
            .withEndAction {
                if (gen != tabAnimGen || isFinishing) return@withEndAction
                onSwap()
                webView.translationX = 0f
                webView.translationY = -10f * dp
                webView.scaleX = 0.96f
                webView.scaleY = 0.96f
                webView.alpha = 0.35f
                AppleMotion.springScale(webView, 1f, AppleMotion.SpringSpec.CRITICALLY_DAMPED)
                AppleMotion.springTranslationY(webView, 0f, AppleMotion.SpringSpec.CRITICALLY_DAMPED)
                AppleMotion.springAlpha(webView, 1f, AppleMotion.SpringSpec.SNAPPY)
            }
            .start()
    }

    private fun newTabNow() {
        if (!overlayShowing && pendingHomeOverlay == null) {
            captureCurrentTabThumbnail()
            syncActiveTab()
        }
        clearOverlayState()   // v167: a new tab is not "back to the old page"
        tabs.add(TabRecord(homeUrl, "New tab", false, autoHideBar))
        activeTab = tabs.size - 1
        renderTabs()
        applyDeskMode(false)
        showChrome()
        urlBar.setText("")
        val alreadyOnHome = try { webView.url?.contains("android_asset/home.html") == true } catch (_: Exception) { false }
        if (alreadyOnHome) {
            webView.evaluateJavascript("try{ if (window.phCloseOverlaysOnly) phCloseOverlaysOnly(); }catch(e){}", null)
        } else {
            webView.loadUrl(homeUrl)
        }
        animateWebViewTabOpen()
        Toast.makeText(this, "New tab (${tabs.size})", Toast.LENGTH_SHORT).show()
    }

    private fun switchToTab(index: Int) {
        if (index !in tabs.indices) return
        if (index == activeTab) {
            if (overlayShowing) {
                webView.evaluateJavascript("try{ if (window.phCloseOverlaysOnly) phCloseOverlaysOnly(); }catch(e){}", null)
                returnFromHomeOverlay()
            } else if (switcherModalOpen) {
                switcherModalOpen = false
                webView.evaluateJavascript("try{ if (window.phCloseOverlaysOnly) phCloseOverlaysOnly(); }catch(e){}", null)
            }
            return
        }
        if (overlayShowing || webView.url?.contains("android_asset/home.html") == true) {
            doSwitch(index)
            return
        }
        // v84: save what is on screen first, then refuse to throw away text
        // the user has typed but not sent - the same rule Chrome follows.
        captureTabState {
            hasUnsentInput { unsent ->
                if (unsent) {
                    val b = AlertDialog.Builder(this, dialogTheme())
                        .setTitle("Leave this tab?")
                        .setMessage(
                            "This page has text you have not sent yet. " +
                                "Switching tabs will lose it."
                        )
                        .setPositiveButton("Leave anyway") { _, _ -> doSwitch(index) }
                        .setNegativeButton("Stay", null)
                    showStyledDialog(b)
                } else {
                    doSwitch(index)
                }
            }
        }
    }

    private fun doSwitch(index: Int) {
        if (index !in tabs.indices) return
        val prevIndex = activeTab
        syncActiveTab()
        clearOverlayState()   // v167: the user chose a tab; no bounce-back
        activeTab = index
        renderTabs()
        applyDeskMode(tabs[index].isDesktop)
        val direction = if (index >= prevIndex) 1 else -1
        val targetUrl = tabs[index].url.ifBlank { homeUrl }
        if (targetUrl.startsWith("file:") && webView.url?.contains("android_asset/home.html") == true) {
            showChrome()
            urlBar.setText("")
            webView.evaluateJavascript("try{ if (window.phCloseOverlaysOnly) phCloseOverlaysOnly(); }catch(e){}", null)
            animateWebViewTabSwitch(direction)
            return
        }
        applyAutoHideNow()
        pendingRestore = true
        webView.loadUrl(targetUrl)
        animateWebViewTabSwitch(direction)
    }

    private fun closeTab(index: Int) {
        if (index !in tabs.indices) return
        GlassUiHelper.pauseSampling(1200L)
        val inSwitcher = switcherModalOpen && webView.url?.contains("android_asset/home.html") == true
        if (!inSwitcher) {
            syncActiveTab()
        }
        val wasOnlyTab = (tabs.size == 1)
        val closingActive = (index == activeTab)
        val removed = tabs.removeAt(index)
        synchronized(tabThumbnails) {
            tabThumbnails.remove(removed.url)
        }
        if (tabs.isEmpty()) {
            tabs.add(TabRecord(homeUrl, "New tab", false, autoHideBar))
            activeTab = 0
        } else if (activeTab == index) {
            activeTab = index.coerceAtMost(tabs.size - 1)
        } else if (activeTab > index) {
            activeTab -= 1
        }
        renderTabs()
        if (inSwitcher) {
            val curTarget = tabs[activeTab].url.ifBlank { homeUrl }
            overlayReturnUrl = if (curTarget.startsWith("file:")) null else curTarget
            overlayShowing = overlayReturnUrl != null
        } else if (closingActive) {
            animateWebViewTabClose {
                clearOverlayState()
                applyDeskMode(tabs[activeTab].isDesktop)
                loadTabTargetSafely(tabs[activeTab].url.ifBlank { homeUrl })
            }
        } else {
            clearOverlayState()
            applyDeskMode(tabs[activeTab].isDesktop)
            loadTabTargetSafely(tabs[activeTab].url.ifBlank { homeUrl })
        }
        showTabUndo(removed, index, replacedLastWithBlank = wasOnlyTab)
    }

    // Closing the last tab used to reload the home page even when it was
    // already on screen, while the glass undo bar started sampling the WebView
    // in the same frame: the UI thread blocked and the screen froze until the
    // reload finished. Now: if we are already on the home page, just reset it
    // in place; otherwise pause glass sampling around the navigation.
    private fun loadTabTargetSafely(target: String) {
        val onHomeNow = try { webView.url?.contains("android_asset/home.html") == true } catch (_: Exception) { false }
        if (target.startsWith("file:") && onHomeNow) {
            showChrome()
            urlBar.setText("")
            webView.evaluateJavascript("try{ if (window.phCloseOverlaysOnly) phCloseOverlaysOnly(); }catch(e){}", null)
            return
        }
        GlassUiHelper.pauseSampling(1500L)
        webView.loadUrl(target)
    }

    private fun closeAllTabsNow() {
        if (tabs.isEmpty()) return
        GlassUiHelper.pauseSampling(1200L)
        val inSwitcher = switcherModalOpen && webView.url?.contains("android_asset/home.html") == true
        val closedAll = tabs.toList()
        tabs.clear()
        synchronized(tabThumbnails) { tabThumbnails.clear() }
        tabs.add(TabRecord(homeUrl, "New tab", false, autoHideBar))
        activeTab = 0
        overlayReturnUrl = null
        overlayShowing = false
        renderTabs()
        applyDeskMode(false)
        if (!inSwitcher) {
            showChrome()
            urlBar.setText("")
            loadTabTargetSafely(homeUrl)
        }
        showTabUndoAll(closedAll)
    }

    // ---------------- v68: AUTO-HIDE (per tab) ----------------
    private fun activeAutoHide(): Boolean {
        if (tabs.isEmpty()) return autoHideBar
        return tabs[activeTab.coerceIn(0, tabs.size - 1)].autoHide
    }

    private fun applyAutoHideNow() {
        if (activeAutoHide()) hideChrome() else showChrome()
    }

    // ---------------- v67: DESK MODE (per tab) ----------------
    private fun applyDeskMode(on: Boolean) {
        isDesktopMode = on
        try {
            if (on) {
                webView.settings.userAgentString = desktopUserAgent
                webView.settings.useWideViewPort = true
                webView.settings.loadWithOverviewMode = true
                /* v138: DESK removed */
            } else {
                webView.settings.userAgentString = defaultUserAgent
                /* v138: DESK removed */
            }
        } catch (_: Exception) {}
    }

    private fun openVisualTabSwitcher() {
        syncActiveTab()
        if (tabs.isEmpty()) tabs.add(TabRecord(homeUrl, "New tab"))
        val pal = applePalette()
        val dp = resources.displayMetrics.density
        val dialog = createStyledDialog(AlertDialog.Builder(this, dialogTheme()))
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(if (pal.isSuperGlass && !pal.reducedTransparency) Color.TRANSPARENT else pal.bgCanvas)
            setPadding((18 * dp).toInt(), (18 * dp).toInt(), (18 * dp).toInt(), (16 * dp).toInt())
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (12 * dp).toInt())
        }
        val title = TextView(this).apply {
            text = "Open Tabs (${tabs.size})"
            AppleType.apply(this, AppleType.Role.TITLE_2, bold = true, tabular = true)
            setTextColor(pal.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val newTabBtn = AppleUi.createActionButton(
            context = this,
            palette = pal,
            label = "New Tab",
            primary = true,
            cornerRadiusDp = 14f
        ) {
            dialog.dismiss()
            newTab()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (8 * dp).toInt()
            }
        }
        val closeBtn = AppleUi.createCircleIconButton(
            context = this,
            palette = pal,
            icon = AppleUi.closeIconDrawable(this, pal.textSecondary, 16f),
            contentDescription = "Close tabs switcher",
            sizeDp = 48f
        ) {
            dialog.dismiss()
        }
        header.addView(title)
        header.addView(newTabBtn)
        header.addView(closeBtn)
        root.addView(header)

        val scrollView = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (420 * dp).toInt())
        }
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val tabCardViews = ArrayList<View>()
        tabs.forEachIndexed { index, tab ->
            val isActive = index == activeTab
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = (62 * dp).toInt()
                setPadding((14 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt())
                background = AppleUi.rippleSurface(
                    context = this@MainActivity,
                    palette = pal,
                    fillColor = if (isActive) pal.accentSoft else pal.surfaceGrouped,
                    cornerRadiusDp = 16f,
                    strokeColor = if (isActive) pal.accent else pal.hairline,
                    strokeDp = if (isActive) 1.25f else 0.75f
                )
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (10 * dp).toInt() }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    AppleMotion.hapticTick(this)
                    dialog.dismiss()
                    switchToTab(index)
                }
                AppleMotion.attachFluidPress(this, pressedScale = 0.985f, pressedAlpha = 0.88f)
            }
            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (8 * dp).toInt()
                }
            }
            val tabTitle = TextView(this).apply {
                text = if (tab.url.startsWith("file:")) "Home" else tab.title.ifBlank { tab.url }
                AppleType.apply(this, AppleType.Role.BODY, bold = isActive)
                setTextColor(pal.textPrimary)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            val tabUrl = TextView(this).apply {
                text = if (tab.url.startsWith("file:")) "Pulse Horizon start page" else tab.url
                AppleType.apply(this, AppleType.Role.CAPTION_1)
                setTextColor(pal.textSecondary)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                setPadding(0, (2 * dp).toInt(), 0, 0)
            }
            textCol.addView(tabTitle)
            textCol.addView(tabUrl)
            card.addView(textCol)

            val tabClose = AppleUi.createCircleIconButton(
                context = this,
                palette = pal,
                icon = AppleUi.closeIconDrawable(this, pal.red, 15f),
                contentDescription = "Close tab",
                sizeDp = 48f,
                filled = false
            ) {
                if (!AppleMotion.isReducedMotion(this)) {
                    card.animate()
                        .translationX(48f * dp)
                        .alpha(0f)
                        .scaleX(0.92f)
                        .scaleY(0.92f)
                        .setDuration(140L)
                        .withEndAction {
                            dialog.dismiss()
                            closeTab(index)
                        }
                        .start()
                } else {
                    dialog.dismiss()
                    closeTab(index)
                }
            }
            card.addView(tabClose)
            grid.addView(card)
            tabCardViews.add(card)
        }
        scrollView.addView(grid)
        root.addView(scrollView)
        dialog.setView(root)
        dialog.show()
        if (tabCardViews.isNotEmpty()) {
            GlassUiHelper.animateStaggerViews(tabCardViews, startDelayStepMs = 22L)
        }
    }

    // ---------------- v67: THREE-DOT MENU ----------------
    // v117: the menu restored - a logo AFTER each name, the URL actions, the
    // theme and the terms link, with the icons breathing.

    @SuppressLint("ClickableViewAccessibility")
    private fun setupThreeDotSlideGesture(btn: Button) {
        val touchSlop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        val dragStartSlop = maxOf(touchSlop * 2.0f, 16f * resources.displayMetrics.density)
        var downX = 0f
        var downY = 0f
        var isSliding = false
        var lastPullPx = 0f
        var velocityTracker: VelocityTracker? = null

        btn.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    isSliding = false
                    lastPullPx = 0f
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain()?.apply { addMovement(ev) }
                    if (!AppleMotion.isReducedMotion(this)) {
                        v.animate().cancel()
                        v.animate().scaleX(0.90f).scaleY(0.90f).alpha(0.78f).setDuration(70L).start()
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(ev)
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    val pull = maxOf(-dx, dy * 0.88f).coerceAtLeast(0f)
                    if (!isSliding && (-dx > dragStartSlop || dy > dragStartSlop)) {
                        isSliding = true
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        AppleMotion.hapticTick(v)
                        if (!threeDotMenuOpen) {
                            showMenu(interactiveDrag = true)
                        }
                    }
                    if (isSliding) {
                        lastPullPx = pull
                        updateThreeDotDragProgress(pull)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    var releasePullVel = 0f
                    try {
                        velocityTracker?.addMovement(ev)
                        velocityTracker?.computeCurrentVelocity(1000)
                        val vx = velocityTracker?.xVelocity ?: 0f
                        val vy = velocityTracker?.yVelocity ?: 0f
                        releasePullVel = maxOf(-vx, vy * 0.88f)
                    } finally {
                        velocityTracker?.recycle()
                        velocityTracker = null
                    }
                    v.animate().cancel()
                    AppleMotion.springScale(v, 1f, AppleMotion.SpringSpec.SNAPPY)
                    AppleMotion.springAlpha(v, 1f, AppleMotion.SpringSpec.SNAPPY)
                    if (isSliding) {
                        finishThreeDotDrag(lastPullPx, releasePullVel, cancelled = false)
                    } else {
                        v.performClick()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    velocityTracker?.recycle()
                    velocityTracker = null
                    v.animate().cancel()
                    AppleMotion.springScale(v, 1f, AppleMotion.SpringSpec.SNAPPY)
                    AppleMotion.springAlpha(v, 1f, AppleMotion.SpringSpec.SNAPPY)
                    if (isSliding) {
                        finishThreeDotDrag(lastPullPx, 0f, cancelled = true)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun updateThreeDotDragProgress(pullPx: Float) {
        val card = threeDotMenuCard ?: return
        val overlay = threeDotMenuOverlay ?: return
        val dp = resources.displayMetrics.density
        val dragRange = (135f * dp).coerceAtLeast(1f)
        val panelW = threeDotMenuPanelWidth.takeIf { it > 0 } ?: (292f * dp).toInt()
        val rawFrac = pullPx / dragRange
        if (rawFrac <= 1f) {
            val f = rawFrac.coerceIn(0f, 1f)
            card.translationX = panelW * 0.36f * (1f - f)
            card.translationY = -10f * dp * (1f - f)
            val s = 0.90f + 0.10f * f
            card.scaleX = s
            card.scaleY = s
            card.alpha = (0.55f + 0.45f * f).coerceIn(0f, 1f)
            overlay.alpha = f.coerceIn(0.25f, 1f)
        } else {
            val extra = AppleMotion.rubberBand(pullPx - dragRange, 64f * dp, 0.55f)
            card.translationX = -extra
            card.translationY = extra * 0.20f
            card.scaleX = 1f
            card.scaleY = 1f
            card.alpha = 1f
            overlay.alpha = 1f
        }
        threeDotMenuBlur?.scheduleRefresh(16L)
    }

    private fun finishThreeDotDrag(pullPx: Float, pullVelPxPerSec: Float, cancelled: Boolean) {
        val card = threeDotMenuCard ?: return
        val overlay = threeDotMenuOverlay ?: return
        val dp = resources.displayMetrics.density
        val projectedPull = AppleMotion.projectMomentum(pullPx, pullVelPxPerSec)
        val shouldOpen = !cancelled && (pullPx >= 28f * dp || projectedPull >= 96f * dp)
        if (shouldOpen) {
            AppleMotion.hapticSnap(card)
            card.animate().cancel()
            val handoffSpec = if (kotlin.math.abs(pullVelPxPerSec) > 650f * dp) {
                AppleMotion.SpringSpec.MOMENTUM_HANDOFF
            } else {
                AppleMotion.SpringSpec.CRITICALLY_DAMPED
            }
            AppleMotion.springTranslationX(card, 0f, handoffSpec) {
                threeDotMenuBlur?.captureAndBlurNow(force = true)
            }
            AppleMotion.springTranslationY(card, 0f, handoffSpec)
            AppleMotion.springScale(card, 1f, handoffSpec)
            AppleMotion.springAlpha(card, 1f, AppleMotion.SpringSpec.SNAPPY)
            AppleMotion.springAlpha(overlay, 1f, AppleMotion.SpringSpec.SNAPPY)
        } else {
            AppleMotion.hapticSelection(card)
            dismissThreeDotMenu(immediate = false)
        }
    }

    private fun dismissThreeDotMenu(immediate: Boolean = false): Boolean {
        val overlay = threeDotMenuOverlay ?: return false
        val card = threeDotMenuCard
        val blur = threeDotMenuBlur
        threeDotMenuOpen = false
        card?.animate()?.cancel()
        overlay.animate().cancel()

        fun cleanup() {
            if (threeDotMenuOverlay === overlay) {
                threeDotMenuOverlay = null
                threeDotMenuCard = null
                threeDotMenuBlur = null
                threeDotMenuPanelWidth = 0
            }
            try { blur?.release() } catch (_: Exception) {}
            try { (overlay.parent as? ViewGroup)?.removeView(overlay) } catch (_: Exception) {}
        }

        if (immediate || card == null || AppleMotion.isReducedMotion(this)) {
            cleanup()
            return true
        }

        val dp = resources.displayMetrics.density
        val slideOutX = (threeDotMenuPanelWidth.takeIf { it > 0 } ?: (292f * dp).toInt()) * 0.28f
        overlay.isClickable = false
        AppleMotion.springAlpha(overlay, 0f, AppleMotion.SpringSpec.SNAPPY)
        AppleMotion.springTranslationX(card, slideOutX, AppleMotion.SpringSpec.SNAPPY)
        AppleMotion.springTranslationY(card, -10f * dp, AppleMotion.SpringSpec.SNAPPY)
        AppleMotion.springScale(card, 0.92f, AppleMotion.SpringSpec.SNAPPY)
        AppleMotion.springAlpha(card, 0f, AppleMotion.SpringSpec.SNAPPY) { cleanup() }
        return true
    }

    private fun showMenu(interactiveDrag: Boolean = false) {
        if (!::rootLayout.isInitialized) return
        if (threeDotMenuOverlay != null) {
            dismissThreeDotMenu(immediate = true)
        }

        val pal = applePalette()
        val pairedDevice = deviceConnectController.getPairedDevice()
        data class MenuItemSpec(
            val id: String,
            val label: String,
            val symbol: String,
            val badgeColor: Int,
            val opensDialog: Boolean = false,
            val valueText: String? = null
        )
        val sections = listOf(
            "Browsing" to listOf(
                MenuItemSpec("new_tab", "New tab", "plus", pal.accent),
                MenuItemSpec("bookmarks", "Bookmarks", "bookmark", pal.orange),
                MenuItemSpec("bookmark_add", "Bookmark this page", "bookmark", pal.orange),
                MenuItemSpec("downloads", "Downloads", "download", pal.accent, opensDialog = true),
                MenuItemSpec("find_in_page", "Find in page", "find", pal.teal),
                MenuItemSpec("reader_mode", "Reader mode", "reader", pal.indigo),
                MenuItemSpec("read_aloud", "Read page aloud", "speaker", pal.green),
                MenuItemSpec("desktop", if (isDesktopMode) "Desktop site: ON" else "Desktop site", "desktop", pal.accent)
            ),
            "Explore & Tools" to listOf(
                MenuItemSpec("weather", weatherMenuLabel(), "sun", pal.orange),
                MenuItemSpec("music", "Music & Visualizer", "music", Color.parseColor("#FF2D55"), opensDialog = true),
                MenuItemSpec(
                    "device_hub",
                    "Device Connect",
                    "device",
                    pal.teal,
                    opensDialog = true,
                    valueText = pairedDevice?.name
                )
            ),
            "Share & Save" to listOf(
                MenuItemSpec("copy_link", "Copy link", "copy", pal.teal),
                MenuItemSpec(
                    "share",
                    "Share",
                    "share",
                    pal.accent,
                    opensDialog = pairedDevice != null,
                    valueText = pairedDevice?.name
                ),
                MenuItemSpec("share_qr", "Share QR code", "qr", pal.indigo, opensDialog = true),
                MenuItemSpec("save_pdf", "Save page as PDF", "file", pal.red),
                MenuItemSpec("save_html", "Save page as HTML", "code", pal.green)
            ),
            "Privacy & App" to listOf(
                MenuItemSpec(
                    "incognito",
                    if (incognitoMode) "Incognito Mode: ON" else "Incognito Mode: OFF",
                    "incognito",
                    Color.parseColor("#AF52DE")
                ),
                MenuItemSpec("site_controls", "Site controls", "lock", pal.green, opensDialog = true),
                MenuItemSpec("safe_browsing", "Safe Browsing: Active", "shield", pal.green),
                MenuItemSpec("theme", "Theme: " + themeModeLabel(), "palette", pal.orange, opensDialog = true),
                MenuItemSpec("settings", "Settings", "settings", pal.accent, opensDialog = true),
                MenuItemSpec("about", "About", "info", Color.parseColor("#64748B"), opensDialog = true)
            )
        )

        val superGlass = pal.isSuperGlass && !pal.reducedTransparency
        val dp = resources.displayMetrics.density
        val dm = resources.displayMetrics
        val panelWidth = minOf((296f * dp).toInt(), (dm.widthPixels * 0.84f).toInt())
        threeDotMenuPanelWidth = panelWidth
        val rawTopOffset = run {
            val fromBtn = try {
                if (::menuBtn.isInitialized && menuBtn.height > 0) {
                    val btnLoc = IntArray(2)
                    val rootLoc = IntArray(2)
                    menuBtn.getLocationInWindow(btnLoc)
                    rootLayout.getLocationInWindow(rootLoc)
                    (btnLoc[1] - rootLoc[1]) + menuBtn.height + (6f * dp).toInt()
                } else 0
            } catch (_: Exception) { 0 }
            when {
                fromBtn > 0 -> fromBtn
                ::topChromeWrapper.isInitialized && !chromeHidden && topChromeWrapper.height > 0 ->
                    topChromeWrapper.bottom + (6f * dp).toInt()
                else -> (14f * dp).toInt()
            }
        }
        val topOffset = rawTopOffset.coerceIn((8f * dp).toInt(), (dm.heightPixels * 0.35f).toInt())
        val maxMenuHeight = (dm.heightPixels - topOffset - (24f * dp).toInt()).coerceAtLeast((260f * dp).toInt())

        val overlay = FrameLayout(this).apply {
            setBackgroundColor(if (superGlass) Color.argb(24, 0, 0, 0) else pal.scrimColor)
            isClickable = true
            isFocusable = true
            alpha = 1f
            setOnClickListener {
                AppleMotion.hapticSelection(this)
                dismissThreeDotMenu(immediate = false)
            }
        }

        val touchSlop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        val menuCard = object : FrameLayout(this) {
            private var swipeStartX = 0f
            private var swipeStartY = 0f
            private var swipingHoriz = false
            private var vt: VelocityTracker? = null

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val hMode = MeasureSpec.getMode(heightMeasureSpec)
                val hSize = MeasureSpec.getSize(heightMeasureSpec)
                val cappedH = if (hMode == MeasureSpec.UNSPECIFIED) maxMenuHeight else minOf(hSize, maxMenuHeight)
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cappedH, MeasureSpec.AT_MOST))
            }

            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        swipeStartX = ev.rawX
                        swipeStartY = ev.rawY
                        swipingHoriz = false
                        vt?.recycle()
                        vt = VelocityTracker.obtain()?.apply { addMovement(ev) }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        vt?.addMovement(ev)
                        val dx = ev.rawX - swipeStartX
                        val dy = ev.rawY - swipeStartY
                        if (!swipingHoriz && kotlin.math.abs(dx) > touchSlop &&
                            kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.15f
                        ) {
                            swipingHoriz = true
                            return true
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        vt?.recycle()
                        vt = null
                    }
                }
                return super.onInterceptTouchEvent(ev)
            }

            override fun onTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_MOVE -> {
                        vt?.addMovement(ev)
                        val dx = ev.rawX - swipeStartX
                        if (dx >= 0f) {
                            translationX = dx
                            alpha = (1f - dx / (width.coerceAtLeast(1) * 1.15f)).coerceIn(0.28f, 1f)
                        } else {
                            translationX = -AppleMotion.rubberBand(-dx, 64f * dp, 0.55f)
                            alpha = 1f
                        }
                        threeDotMenuBlur?.scheduleRefresh(16L)
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val dx = ev.rawX - swipeStartX
                        var vx = 0f
                        try {
                            vt?.addMovement(ev)
                            vt?.computeCurrentVelocity(1000)
                            vx = vt?.xVelocity ?: 0f
                        } finally {
                            vt?.recycle()
                            vt = null
                        }
                        val projectedDx = AppleMotion.projectMomentum(dx, vx)
                        if (ev.actionMasked == MotionEvent.ACTION_UP &&
                            (dx > width.coerceAtLeast(1) * 0.28f || projectedDx > width.coerceAtLeast(1) * 0.45f)
                        ) {
                            AppleMotion.hapticSelection(this)
                            dismissThreeDotMenu(immediate = false)
                        } else {
                            val settleSpec = if (kotlin.math.abs(vx) > 650f * dp) {
                                AppleMotion.SpringSpec.MOMENTUM_HANDOFF
                            } else {
                                AppleMotion.SpringSpec.CRITICALLY_DAMPED
                            }
                            AppleMotion.springTranslationX(this, 0f, settleSpec, vx) {
                                threeDotMenuBlur?.captureAndBlurNow(force = true)
                            }
                            AppleMotion.springAlpha(this, 1f, AppleMotion.SpringSpec.SNAPPY)
                        }
                        swipingHoriz = false
                        return true
                    }
                }
                return super.onTouchEvent(ev)
            }
        }.apply {
            isClickable = true
            elevation = 18f * dp
            val menuCornerDp = if (pal.isClassic) 16f else 22f
            val radiusPx = menuCornerDp * dp
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
                }
            }
            clipToOutline = true
            background = if (superGlass) {
                ColorDrawable(Color.TRANSPARENT)
            } else {
                AppleUi.dialogSurfaceDrawable(this@MainActivity, pal, menuCornerDp)
            }
        }

        val cardBlurView: GlassUiHelper.LiveGlassBlurView? = if (superGlass) {
            GlassUiHelper.LiveGlassBlurView(
                context = this,
                cornerRadiusDp = 22f,
                sampleScale = 0.42f,
                blurRadius = 5
            ).apply {
                setSourceProvider { if (::webView.isInitialized) webView else null }
            }.also { bv ->
                menuCard.addView(
                    bv,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
            }
        } else null

        val contentCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((18 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
        }
        val titleTv = TextView(this).apply {
            text = "Pulse Horizon"
            AppleType.apply(this, AppleType.Role.HEADLINE, bold = true)
            setTextColor(pal.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val closeBtn = AppleUi.createCircleIconButton(
            context = this,
            palette = pal,
            icon = AppleUi.closeIconDrawable(this, pal.textSecondary, 16f),
            contentDescription = "Close menu",
            sizeDp = 48f
        ) {
            dismissThreeDotMenu(immediate = false)
        }
        headerRow.addView(titleTv)
        headerRow.addView(closeBtn)
        contentCol.addView(headerRow)

        val divider = View(this).apply {
            setBackgroundColor(pal.hairline)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (0.75f * dp).toInt().coerceAtLeast(1)
            )
        }
        contentCol.addView(divider)

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_ALWAYS
        }
        val listCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((10 * dp).toInt(), (4 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt())
        }

        sections.forEach { (sectionTitle, items) ->
            listCol.addView(AppleUi.createSectionHeader(this, pal, sectionTitle))
            val groupCard = AppleUi.createGroupedCard(this, pal, 16f)
            items.forEachIndexed { idx, item ->
                if (idx > 0) {
                    groupCard.addView(AppleUi.createSeparator(this, pal, insetStartDp = 66f))
                }
                val isIncognitoRow = item.id == "incognito" && incognitoMode
                val row = AppleUi.createDisclosureRow(
                    context = this,
                    palette = pal,
                    title = item.label,
                    valueText = item.valueText,
                    icon = AppleUi.symbolDrawable(this, item.symbol, item.badgeColor, 20f),
                    iconBg = item.badgeColor,
                    showChevron = item.opensDialog
                ) {
                    dismissThreeDotMenu(immediate = item.opensDialog)
                    when (item.id) {
                        "weather" -> openWeatherStudio()
                        "find_in_page" -> {
                            showChrome()
                            findInPageController.open(topChromeWrapper, pal.surfaceSecondary, pal.textPrimary, pal.textSecondary)
                        }
                        "reader_mode" -> readerTtsController.open(rootLayout, webView, autoStartTts = false)
                        "read_aloud" -> readerTtsController.open(rootLayout, webView, autoStartTts = true)
                        "incognito" -> setIncognitoMode(!incognitoMode)
                        "settings" -> showSettings(fromMenu = true)
                        "downloads" -> showDownloads(fromMenu = true)
                        "bookmark_add" -> addBookmark()
                        "bookmarks" -> openHomeOverlay("bookmarks")
                        "music" -> showMusic(fromMenu = true)
                        "copy_link" -> copyCurrentLink()
                        "share" -> shareCurrentLink()
                        "share_qr" -> BrowserPageTools.showShareQrDialog(
                            activity = this,
                            url = webView.url,
                            title = webView.title,
                            colText = colText,
                            colDim = colDim,
                            dialogThemeRes = dialogTheme(),
                            showStyled = { b -> showStyledDialog(b) }
                        )
                        "save_pdf" -> saveCurrentPageAsPdf()
                        "save_html" -> saveCurrentPageAsHtml()
                        "new_tab" -> openInNewTab()
                        "site_controls" -> BrowserPrivacyExtras.showSiteControlsDialog(
                            activity = this,
                            url = webView.url,
                            store = sitePermissionsStore,
                            httpsOnlyEnabled = httpsOnlyEnabled,
                            httpExceptions = httpExceptionHosts,
                            colText = colText,
                            colDim = colDim,
                            colAccent = colAccent,
                            dialogThemeRes = dialogTheme(),
                            showStyled = { b -> showStyledDialog(b) },
                            onJavaScriptChanged = { jsEnabled ->
                                webView.settings.javaScriptEnabled = jsEnabled
                                webView.reload()
                            }
                        )
                        "desktop" -> toggleDesktop()
                        "device_hub" -> deviceConnectController.showDeviceHub(fromMenu = true)
                        "theme" -> pickTheme()
                        "safe_browsing" -> Toast.makeText(this, "Safe Browsing: Active & Protecting against malware/phishing", Toast.LENGTH_LONG).show()
                        "about" -> showAboutDialog()
                    }
                }
                if (isIncognitoRow) {
                    row.background = AppleUi.rippleSurface(this, pal, Color.argb(38, 175, 82, 222), 0f)
                }
                groupCard.addView(row)
            }
            listCol.addView(groupCard)
        }
        scroll.addView(listCol)
        contentCol.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        menuCard.addView(
            contentCol,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val cardLp = FrameLayout.LayoutParams(panelWidth, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.END
            topMargin = topOffset
            rightMargin = (10f * dp).toInt()
        }
        overlay.addView(menuCard, cardLp)

        menuCard.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(
                v: View, left: Int, top: Int, right: Int, bottom: Int,
                oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int
            ) {
                v.removeOnLayoutChangeListener(this)
                cardBlurView?.captureAndBlurNow(force = true)
            }
        })

        threeDotMenuOverlay = overlay
        threeDotMenuCard = menuCard
        threeDotMenuBlur = cardBlurView
        threeDotMenuOpen = true

        menuCard.pivotX = panelWidth.toFloat()
        menuCard.pivotY = 0f

        rootLayout.addView(
            overlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        overlay.bringToFront()

        if (interactiveDrag) {
            menuCard.translationX = panelWidth * 0.36f
            menuCard.translationY = -10f * dp
            menuCard.scaleX = 0.90f
            menuCard.scaleY = 0.90f
            menuCard.alpha = 0.55f
        } else if (AppleMotion.isReducedMotion(this)) {
            menuCard.translationX = 0f
            menuCard.translationY = 0f
            menuCard.scaleX = 1f
            menuCard.scaleY = 1f
            menuCard.alpha = 1f
            overlay.alpha = 1f
        } else {
            overlay.alpha = 0f
            menuCard.translationX = panelWidth * 0.14f
            menuCard.translationY = -10f * dp
            menuCard.scaleX = 0.92f
            menuCard.scaleY = 0.92f
            menuCard.alpha = 0f
            AppleMotion.springAlpha(overlay, 1f, AppleMotion.SpringSpec.SNAPPY)
            AppleMotion.springTranslationX(menuCard, 0f, AppleMotion.SpringSpec.CRITICALLY_DAMPED) {
                cardBlurView?.captureAndBlurNow(force = true)
            }
            AppleMotion.springTranslationY(menuCard, 0f, AppleMotion.SpringSpec.CRITICALLY_DAMPED)
            AppleMotion.springScale(menuCard, 1f, AppleMotion.SpringSpec.CRITICALLY_DAMPED)
            AppleMotion.springAlpha(menuCard, 1f, AppleMotion.SpringSpec.SNAPPY)
        }
    }

    private fun showAboutDialog() {
        val dp = resources.displayMetrics.density
        val pal = applePalette()
        val currentVersion = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "7.1"
        } catch (_: Exception) { "7.1" }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (16 * dp).toInt(), (20 * dp).toInt(), (16 * dp).toInt())
        }
        val appTitle = TextView(this).apply {
            text = "Pulse Horizon"
            AppleType.apply(this, AppleType.Role.TITLE_2, bold = true)
            setTextColor(pal.textPrimary)
        }
        val versionText = TextView(this).apply {
            text = "Version $currentVersion"
            AppleType.apply(this, AppleType.Role.FOOTNOTE, tabular = true)
            setTextColor(pal.textSecondary)
            setPadding(0, (2 * dp).toInt(), 0, (12 * dp).toInt())
        }
        val descText = TextView(this).apply {
            text = "Privacy browser with true session wipe, real-time audio visualization, weather studio, and on-device tools."
            AppleType.apply(this, AppleType.Role.SUBHEAD)
            setTextColor(pal.textSecondary)
            setPadding(0, 0, 0, (14 * dp).toInt())
        }
        var aboutDlg: AlertDialog? = null
        val card = AppleUi.createGroupedCard(this, pal, 16f)
        card.addView(AppleUi.createDisclosureRow(
            context = this,
            palette = pal,
            title = "Check for Updates",
            icon = AppleUi.symbolDrawable(this, "download", pal.accent, 20f),
            iconBg = pal.accent
        ) {
            checkForUpdates(manual = true)
        })
        card.addView(AppleUi.createSeparator(this, pal, 66f))
        card.addView(AppleUi.createDisclosureRow(
            context = this,
            palette = pal,
            title = "Terms & Conditions",
            icon = AppleUi.symbolDrawable(this, "file", pal.indigo, 20f),
            iconBg = pal.indigo
        ) {
            aboutDlg?.dismiss()
            openTerms()
        })
        box.addView(appTitle)
        box.addView(versionText)
        box.addView(descText)
        box.addView(card)

        aboutDlg = showStyledDialog(
            AlertDialog.Builder(this, dialogTheme())
                .setTitle("About")
                .setView(box)
                .setNegativeButton("Close", null)
        )
    }

    // Compares the first number group in each version ("v6.1" -> 6.1). If either side
    // has no number (tags like "latest"), it is NOT called newer.
    private fun isNewerVersion(remoteTag: String, currentVer: String): Boolean {
        val re = Regex("""\d+(?:\.\d+)*""")
        val r = re.find(remoteTag)?.value ?: return false
        val c = re.find(currentVer)?.value ?: return false
        val rp = r.split(".").map { it.toLongOrNull() ?: 0L }
        val cp = c.split(".").map { it.toLongOrNull() ?: 0L }
        for (i in 0 until maxOf(rp.size, cp.size)) {
            val x = rp.getOrElse(i) { 0L }
            val y = cp.getOrElse(i) { 0L }
            if (x > y) return true
            if (x < y) return false
        }
        return false
    }

    private fun checkForUpdates(manual: Boolean = true) {
        if (manual) {
            Toast.makeText(this, "Checking for latest release...", Toast.LENGTH_SHORT).show()
        }
        Thread {
            try {
                val url = URL("https://api.github.com/repos/dibyendupramanik249-cell/PULSE-HORIZON-ANDROAID-APK/releases/latest")
                val conn = url.openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.setRequestProperty("User-Agent", "PulseHorizon-Browser")
                conn.setRequestProperty("Accept", "application/vnd.github.v3+json")
                val code = conn.responseCode
                if (code == 200) {
                    val jsonStr = conn.inputStream.bufferedReader().use { it.readText() }
                    val json = org.json.JSONObject(jsonStr)
                    val tagName = json.optString("tag_name", "").trim()
                    val releaseName = json.optString("name", tagName)
                    val releaseBody = json.optString("body", "No release notes provided.")
                    val releaseUrl = json.optString("html_url", "https://github.com/dibyendupramanik249-cell/PULSE-HORIZON-ANDROAID-APK/releases")

                    var apkDownloadUrl = ""
                    val assets = json.optJSONArray("assets")
                    if (assets != null) {
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            val aName = asset.optString("name", "")
                            if (aName.endsWith(".apk", ignoreCase = true)) {
                                apkDownloadUrl = asset.optString("browser_download_url", "")
                                break
                            }
                        }
                    }
                    val targetDownloadUrl = if (apkDownloadUrl.isNotBlank()) apkDownloadUrl else releaseUrl
                    val currentVersion = try {
                        packageManager.getPackageInfo(packageName, 0).versionName ?: "6.0"
                    } catch (_: Exception) { "6.0" }

                    val isNewer = isNewerVersion(tagName, currentVersion)
                    val comparable = Regex("""\d+""").containsMatchIn(tagName)
                    runOnUiThread {
                        if (isNewer) {
                            showUpdateAvailableDialog(tagName, releaseName, releaseBody, targetDownloadUrl)
                        } else {
                            if (manual) {
                                val b = AlertDialog.Builder(this, dialogTheme())
                                    .setTitle("Up to Date")
                                    .setMessage(
                                        if (comparable) "You have the latest version ($currentVersion).\n$releaseName"
                                        else "Latest release: $releaseName ($tagName).\nIts version number can't be compared with yours ($currentVersion), so I can't tell if it is newer."
                                    )
                                    .setNegativeButton("Close", null)
                                showStyledDialog(b)
                            }
                        }
                    }
                } else {
                    runOnUiThread {
                        if (manual) {
                            val b = AlertDialog.Builder(this, dialogTheme())
                                .setTitle("Update Check")
                                .setMessage(
                                    if (code == 404) "No release has been published yet. Updates appear here once a release is published on GitHub."
                                    else "Could not fetch release info (HTTP $code)."
                                )
                                .setPositiveButton("View Releases") { _, _ ->
                                    try {
                                        webView.loadUrl("https://github.com/dibyendupramanik249-cell/PULSE-HORIZON-ANDROAID-APK/releases")
                                    } catch (_: Exception) {}
                                }
                                .setNegativeButton("Close", null)
                            showStyledDialog(b)
                        }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (manual) {
                        val b = AlertDialog.Builder(this, dialogTheme())
                            .setTitle("Update Check")
                            .setMessage("Failed to check for updates: ${e.message}\nPlease check your network connection.")
                            .setPositiveButton("View Releases") { _, _ ->
                                try {
                                    webView.loadUrl("https://github.com/dibyendupramanik249-cell/PULSE-HORIZON-ANDROAID-APK/releases")
                                } catch (_: Exception) {}
                            }
                            .setNegativeButton("Close", null)
                        showStyledDialog(b)
                    }
                }
            }
        }.start()
    }

    private fun showUpdateAvailableDialog(tagName: String, releaseName: String, releaseBody: String, downloadUrl: String) {
        val dp = resources.displayMetrics.density
        val pal = applePalette()
        val scroll = ScrollView(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((22 * dp).toInt(), (14 * dp).toInt(), (22 * dp).toInt(), (14 * dp).toInt())
        }
        val titleView = TextView(this).apply {
            text = "New Update Available: $releaseName ($tagName)"
            AppleType.apply(this, AppleType.Role.HEADLINE, bold = true)
            setTextColor(pal.accent)
            setPadding(0, 0, 0, (8 * dp).toInt())
        }
        val logHeader = TextView(this).apply {
            text = "Release Notes"
            AppleType.apply(this, AppleType.Role.FOOTNOTE, bold = true)
            setTextColor(pal.textPrimary)
            setPadding(0, 0, 0, (4 * dp).toInt())
        }
        val bodyView = TextView(this).apply {
            text = if (releaseBody.isNotBlank()) releaseBody else "New improvements and bug fixes."
            AppleType.apply(this, AppleType.Role.SUBHEAD)
            setTextColor(pal.textSecondary)
            setPadding(0, 0, 0, (14 * dp).toInt())
        }
        box.addView(titleView)
        box.addView(logHeader)
        box.addView(bodyView)
        scroll.addView(box)

        val b = AlertDialog.Builder(this, dialogTheme())
            .setTitle("Software Update")
            .setView(scroll)
            .setPositiveButton("Download Update") { _, _ ->
                try {
                    val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl))
                    startActivity(browserIntent)
                } catch (_: Exception) {
                    try { webView.loadUrl(downloadUrl) } catch (_: Exception) {}
                }
            }
            .setNegativeButton("Later", null)
        showStyledDialog(b)
    }

    private fun tabLabel(i: Int): String {
        val t = tabs[i]
        val name = t.title.ifBlank { "New tab" }.trim().take(34)
        val mark = if (i == activeTab) "\u25CF  " else "     "
        val desk = if (t.isDesktop) "  [desk]" else ""
        return mark + name + desk
    }

    private fun showTabManager() {
        syncActiveTab()
        if (tabs.isEmpty()) tabs.add(TabRecord(homeUrl, "New tab"))
        val names = Array(tabs.size) { tabLabel(it) }
        val b = AlertDialog.Builder(this, dialogTheme())
            .setTitle("Tabs (" + tabs.size + ")")
            .setItems(names) { _, which -> switchToTab(which) }
            .setPositiveButton("New tab") { _, _ -> newTab() }
            .setNeutralButton("Close a tab") { _, _ -> pickTabToClose() }
            .setNegativeButton("Done", null)
        showStyledDialog(b)
    }

    private fun pickTabToClose() {
        if (tabs.isEmpty()) return
        val names = Array(tabs.size) { tabLabel(it) }
        val b = AlertDialog.Builder(this, dialogTheme())
            .setTitle("Close which tab?")
            .setItems(names) { _, which ->
                val confirm = AlertDialog.Builder(this, dialogTheme())
                    .setTitle("Close tab")
                    .setMessage("Are you sure you want to close this tab?")
                    .setPositiveButton("Confirm") { _, _ -> closeTab(which) }
                    .setNegativeButton("Cancel", null)
                showStyledDialog(confirm)
            }
            .setNegativeButton("Cancel", null)
        showStyledDialog(b)
    }

    // ---------------- v67: SETTINGS ----------------
    // ---------------- v69: MEDIA FEATURES ----------------
    private fun confirmNotice(
        title: String,
        message: String,
        onYes: () -> Unit,
        onNo: (() -> Unit)? = null
    ) {
        // v149: explain ONCE. The Edge glow and Background music notices were
        // appearing on every single toggle, which is what the user meant by
        // "it keeps reminding me". Now the first time it explains, and after
        // that the switch simply does what it is told.
        val key = "notice_seen_" + title.lowercase().replace(" ", "_")
        val alreadyExplained = try { prefs.getBoolean(key, false) } catch (_: Exception) { false }
        if (alreadyExplained) {
            onYes()
            return
        }
        val b = AlertDialog.Builder(this, dialogTheme())
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("Turn on") { _, _ ->
                try { prefs.edit().putBoolean(key, true).commit() } catch (_: Exception) {}
                onYes()
            }
            .setNegativeButton("Cancel") { _, _ -> onNo?.invoke() }
        showStyledDialog(b)
    }

    private fun resumePageMedia() {
        try {
            webView.evaluateJavascript(
                "(function(){try{var m=document.querySelectorAll('video,audio');" +
                    "for(var i=0;i<m.length;i++){var e=m[i];" +
                    "if(e.paused&&!e.ended&&e.currentTime>0){try{e.play();}catch(x){}}}" +
                    "return '1';}catch(e){return '0';}})()",
                null
            )
        } catch (_: Exception) {
        }
    }

    private fun pausePageMedia() {
        try {
            webView.evaluateJavascript(
                "(function(){try{var m=document.querySelectorAll('video,audio');" +
                    "for(var i=0;i<m.length;i++){try{m[i].pause();}catch(e){}}return '1';}" +
                    "catch(e){return '0';}})()",
                null
            )
        } catch (_: Exception) {
        }
    }

    data class MediaProbeResult(
        val kind: Int,
        val isPaused: Boolean,
        val currentTime: Float,
        val duration: Float,
        val videoWidth: Int,
        val videoHeight: Int,
        val title: String,
        val artist: String = "",
        val album: String = "",
        val artworkUrl: String = "",
        val evalFailed: Boolean = false
    )

    // v74/v104: returns 0 = nothing, 1 = MUSIC playing, 2 = VIDEO playing.
    // Uses tracked shadow roots + detached Audio() instances (no expensive DOM '*' scan),
    // treats hidden/0px video elements as audio/music (e.g. YouTube Music song mode),
    // and checks running AudioContext & mediaSession.playbackState.
    private fun probeMediaPlaying(cb: (MediaProbeResult) -> Unit) {
        val activeUrl = currentWebUrl
        if (activeUrl == null || activeUrl.startsWith("file:///android_asset/")) {
            cb(MediaProbeResult(0, true, 0f, 0f, 0, 0, ""))
            return
        }
        try {
            webView.evaluateJavascript(
                "(function(){try{" +
                    "var m=[];var seen=new Set();" +
                    "function addEl(el){if(el&&!seen.has(el)){seen.add(el);m.push(el);}}" +
                    "function scan(root){try{var list=root.querySelectorAll('video,audio');for(var i=0;i<list.length;i++)addEl(list[i]);}catch(_){}}" +
                    "scan(document);" +
                    "var srs=window.__phShadowRoots;" +
                    "if(Array.isArray(srs)){for(var s=0;s<srs.length;s++)scan(srs[s]);}" +
                    "var tracked=window.__phMediaEls;" +
                    "if(Array.isArray(tracked)){for(var k=0;k<tracked.length;k++)addEl(tracked[k]);}" +
                    "try{" +
                    "  var frames=document.querySelectorAll('iframe');" +
                    "  for(var f=0;f<frames.length;f++){" +
                    "    try{var cdoc=frames[f].contentDocument||frames[f].contentWindow.document;if(cdoc)scan(cdoc);}catch(_){}" +
                    "  }" +
                    "}catch(_){}" +
                    "var music=false, vid=false, vidPlaying=false, musicPlaying=false;" +
                    "var vw=0, vh=0, cur=0, dur=0;" +
                    "var hostNow=(location&&location.hostname||'').toLowerCase();" +
                    "var isYtMusic=(hostNow==='music.youtube.com');" +
                    "var ytSongArt=false;" +
                    "if(isYtMusic){" +
                    "  try{" +
                    "    var ytp=document.querySelector('ytmusic-player');" +
                    "    var vm=ytp?ytp.getAttribute('video-mode'):null;" +
                    "    ytSongArt=(vm!=='true'&&vm!=='');" +
                    "  }catch(_){}" +
                    "}" +
                    "for(var i=0;i<m.length;i++){" +
                    "  var e=m[i];" +
                    "  if(e.ended)continue;" +
                    "  var isAudioTag=(e.tagName&&e.tagName.toLowerCase()==='audio');" +
                    "  var visible=false;" +
                    "  if(!isAudioTag){" +
                    "    try{" +
                    "      if(e.offsetWidth>2&&e.offsetHeight>2){" +
                    "        var cs=getComputedStyle(e);" +
                    "        visible=(cs.display!=='none'&&cs.visibility!=='hidden'&&parseFloat(cs.opacity||'1')>0.02);" +
                    "      }" +
                    "    }catch(_){visible=(e.offsetWidth>2&&e.offsetHeight>2);}" +
                    "  }" +
                    "  var squareArtVideo=(isYtMusic&&(ytSongArt||(e.videoWidth>0&&Math.abs(e.videoWidth-e.videoHeight)<=16)));" +
                    "  var hasRealVideo=(!isAudioTag&&e.videoWidth>0&&e.videoHeight>0&&visible&&!squareArtVideo);" +
                    "  var isMusicTag=!hasRealVideo;" +
                    "  var takeoverMute=(e===window.__pulseTakeoverElement&&!!window.__pulseTakeoverMuted);" +
                    "  var effectivelyMuted=(e.muted&&!takeoverMute);" +
                    "  var playing=(!e.paused&&!e.ended&&!effectivelyMuted&&(e.volume===undefined||e.volume>0));" +
                    "  if(playing){" +
                    "    if(hasRealVideo){" +
                    "      vid=true;vidPlaying=true;" +
                    "      vw=e.videoWidth||0;vh=e.videoHeight||0;cur=e.currentTime||0;dur=isFinite(e.duration)?e.duration:0;" +
                    "    }else if(isMusicTag){" +
                    "      music=true;musicPlaying=true;" +
                    "      cur=e.currentTime||0;dur=isFinite(e.duration)?e.duration:0;" +
                    "    }" +
                    "  }else if(e.currentTime>0||e.duration>0||e.readyState>=2||e.currentSrc||e.src){" +
                    "    if(hasRealVideo&&!vid){" +
                    "      vid=true;vw=e.videoWidth||0;vh=e.videoHeight||0;cur=e.currentTime||0;dur=isFinite(e.duration)?e.duration:0;" +
                    "    }else if(isMusicTag&&!music){" +
                    "      music=true;cur=e.currentTime||0;dur=isFinite(e.duration)?e.duration:0;" +
                    "    }" +
                    "  }" +
                    "}" +
                    "if(!musicPlaying&&!vidPlaying){" +
                    "  try{" +
                    "    if(navigator.mediaSession&&navigator.mediaSession.playbackState==='playing'){" +
                    "      if(vid){vidPlaying=true;}else{music=true;musicPlaying=true;}" +
                    "    }" +
                    "  }catch(_){}" +
                    "}" +
                    "if(!musicPlaying&&!vidPlaying&&Array.isArray(window.__phAudioCtxs)){" +
                    "  try{" +
                    "    for(var ac=0;ac<window.__phAudioCtxs.length;ac++){" +
                    "      if(window.__phAudioCtxs[ac]&&window.__phAudioCtxs[ac].state==='running'){" +
                    "        music=true;musicPlaying=true;break;" +
                    "      }" +
                    "    }" +
                    "  }catch(_){}" +
                    "}" +
                    "var kind=musicPlaying?1:(vidPlaying?2:(vid?2:(music?1:0)));" +
                    "var paused=(kind===2)?(!vidPlaying):(!musicPlaying);" +
                    "var t=document.title||'';" +
                    "var art='';var alb='';var img='';" +
                    "try{if(navigator.mediaSession&&navigator.mediaSession.metadata){" +
                    "  var md=navigator.mediaSession.metadata;" +
                    "  if(md.title)t=md.title;" +
                    "  if(md.artist)art=md.artist;" +
                    "  if(md.album)alb=md.album;" +
                    "  if(md.artwork&&md.artwork.length>0){img=md.artwork[md.artwork.length-1].src||md.artwork[0].src||'';}" +
                    "}}catch(_){}" +
                    "return kind+';'+(paused?1:0)+';'+cur.toFixed(2)+';'+dur.toFixed(2)+';'+vw+';'+vh+';'+encodeURIComponent(t)+';'+encodeURIComponent(art)+';'+encodeURIComponent(alb)+';'+encodeURIComponent(img);" +
                    "}catch(e){return '0;1;0;0;0;0;;;;';}})()"
            ) { raw ->
                val trimmedRaw = raw?.replace("\"", "")?.trim()
                if (trimmedRaw.isNullOrEmpty() || trimmedRaw == "null" || !trimmedRaw.contains(";")) {
                    cb(MediaProbeResult(0, true, 0f, 0f, 0, 0, "", evalFailed = true))
                    return@evaluateJavascript
                }
                val parts = trimmedRaw.split(";")
                val kind = parts.getOrNull(0)?.toIntOrNull() ?: 0
                val isPaused = (parts.getOrNull(1)?.toIntOrNull() ?: 1) == 1
                val cur = parts.getOrNull(2)?.toFloatOrNull() ?: 0f
                val dur = parts.getOrNull(3)?.toFloatOrNull() ?: 0f
                val vw = parts.getOrNull(4)?.toIntOrNull() ?: 0
                val vh = parts.getOrNull(5)?.toIntOrNull() ?: 0
                val title = try {
                    Uri.decode(parts.getOrNull(6) ?: "")
                } catch (_: Exception) { "" }
                val artist = try {
                    Uri.decode(parts.getOrNull(7) ?: "")
                } catch (_: Exception) { "" }
                val album = try {
                    Uri.decode(parts.getOrNull(8) ?: "")
                } catch (_: Exception) { "" }
                val artworkUrl = try {
                    Uri.decode(parts.getOrNull(9) ?: "")
                } catch (_: Exception) { "" }
                cb(MediaProbeResult(kind, isPaused, cur, dur, vw, vh, title, artist, album, artworkUrl))
            }
        } catch (_: Exception) {
            cb(MediaProbeResult(0, true, 0f, 0f, 0, 0, "", evalFailed = true))
        }
    }

    // ---------------- v104: PICTURE-IN-PICTURE (MINI VIDEO PLAYER) ----------------
    private fun enterPiP() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val params = buildPipParams()
                enterPictureInPictureMode(params)
            } catch (_: Exception) {}
        }
    }

    private fun updatePipParams() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val params = buildPipParams()
                setPictureInPictureParams(params)
            } catch (_: Exception) {}
        }
    }

    private fun buildPipParams(): PictureInPictureParams {
        val b = PictureInPictureParams.Builder()
        val aspect = if (videoWidth > 0 && videoHeight > 0) {
            val r = videoWidth.toFloat() / videoHeight.toFloat()
            if (r in 0.42f..2.38f) {
                Rational(videoWidth, videoHeight)
            } else {
                Rational(16, 9)
            }
        } else {
            Rational(16, 9)
        }
        b.setAspectRatio(aspect)

        val playPauseIntent = Intent(ACTION_PIP_PLAY_PAUSE).setPackage(packageName)
        val pFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        else PendingIntent.FLAG_UPDATE_CURRENT
        val pi = PendingIntent.getBroadcast(this, 201, playPauseIntent, pFlags)

        val icon = Icon.createWithResource(
            this,
            if (videoPlayingState) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        )
        val title = if (videoPlayingState) "Pause" else "Play"
        val action = RemoteAction(icon, title, title, pi)
        b.setActions(listOf(action))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            b.setAutoEnterEnabled(pipEnabled && isVideoPlaying)
            b.setSeamlessResizeEnabled(true)
        }
        return b.build()
    }

    private fun togglePageVideoPlayback() {
        if (videoPlayingState) {
            pausePageVideo()
            videoPlayingState = false
        } else {
            resumePageVideo()
            videoPlayingState = true
        }
        updatePipParams()
    }

    private fun resumePageVideo() {
        try {
            webView.evaluateJavascript(
                "(function(){try{var v=document.querySelectorAll('video');" +
                    "for(var i=0;i<v.length;i++){try{v[i].play();}catch(e){}}return '1';}" +
                    "catch(e){return '0';}})()",
                null
            )
        } catch (_: Exception) {}
    }

    private fun pausePageVideo() {
        try {
            webView.evaluateJavascript(
                "(function(){try{var v=document.querySelectorAll('video');" +
                    "for(var i=0;i<v.length;i++){try{v[i].pause();}catch(e){}}return '1';}" +
                    "catch(e){return '0';}})()",
                null
            )
        } catch (_: Exception) {}
    }

    private fun seekPageMediaRelative(seconds: Double) {
        try {
            webView.evaluateJavascript(
                "(function(){try{var m=document.querySelectorAll('audio,video');" +
                    "for(var i=0;i<m.length;i++){try{m[i].currentTime+=($seconds);}catch(e){}}return '1';}" +
                    "catch(e){return '0';}})()",
                null
            )
        } catch (_: Exception) {}
    }

    private fun seekPageMediaAbsolute(seconds: Double) {
        try {
            webView.evaluateJavascript(
                "(function(){try{var m=document.querySelectorAll('audio,video');" +
                    "for(var i=0;i<m.length;i++){try{m[i].currentTime=$seconds;}catch(e){}}return '1';}" +
                    "catch(e){return '0';}})()",
                null
            )
        } catch (_: Exception) {}
    }

    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_PIP_PLAY_PAUSE) {
                togglePageVideoPlayback()
            }
        }
    }

    private fun registerPipReceiver() {
        try {
            val filter = IntentFilter(ACTION_PIP_PLAY_PAUSE)
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(pipReceiver, filter, RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(pipReceiver, filter)
            }
        // v154: the foreground notification's controls come back here
        try {
            val mf = IntentFilter().apply {
                addAction("pulse.media.TOGGLE")
                addAction("pulse.media.PREV")
                addAction("pulse.media.NEXT")
            }
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(mediaControlReceiver, mf, RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(mediaControlReceiver, mf)
            }
        } catch (_: Exception) {}
        } catch (_: Exception) {}
    }

    private fun setupPlaybackServiceCallback() {
        PlaybackService.mediaCallback = object : PlaybackService.MediaControlCallback {
            override fun onPlay() {
                runOnUiThread {
                    if (musicDecoding) {
                        if (pausedSeekPendingMs >= 0L && isLocalMusicSessionActive()) {
                            val targetMs = pausedSeekPendingMs
                            pausedSeekPendingMs = -1L
                            musicPlay(activeDecodedUri, startMs = targetMs)
                            return@runOnUiThread
                        }
                        try { musicTrack?.play() } catch (_: Exception) {}
                        musicDecoderPaused = false
                        musicPlaying = true
                        mediaPlaying = true
                        if (autoTakeoverActive) {
                            try { webView.evaluateJavascript("try{if(window.__pulseTakeoverElement&&window.__pulseTakeoverElement.paused)window.__pulseTakeoverElement.play();}catch(_){}", null) } catch (_: Exception) {}
                        }
                        startMusicPositionReporter()
                        updateEdgeGlow()
                        pushLocalMusicStateToHomePage()
                    } else {
                        resumePageElement()
                    }
                }
            }

            override fun onPause() {
                runOnUiThread {
                    if (musicDecoding) {
                        try { musicTrack?.pause() } catch (_: Exception) {}
                        musicDecoderPaused = true
                        musicPlaying = false
                        mediaPlaying = false
                        beatLevel = 0f
                        if (autoTakeoverActive) {
                            try { webView.evaluateJavascript("try{if(window.__pulseTakeoverElement&&!window.__pulseTakeoverElement.paused)window.__pulseTakeoverElement.pause();}catch(_){}", null) } catch (_: Exception) {}
                        }
                        updateEdgeGlow()
                        pushLocalMusicStateToHomePage()
                    } else {
                        pausePageElement()
                        musicPlaying = false
                        mediaPlaying = false
                        updateEdgeGlow()
                    }
                }
            }

            override fun onSkipNext() {
                handleMediaNext()
            }

            override fun onSkipPrev() {
                handleMediaPrev()
            }

            override fun onSeekTo(posMs: Long) {
                runOnUiThread {
                    if (isLocalMusicSessionActive()) {
                        seekLocalMusicTo(posMs)
                    } else if (musicDecoding) {
                        musicPosMs = posMs
                    } else {
                        seekPageMediaAbsolute(posMs / 1000.0)
                    }
                }
            }
        }
    }

    // v146: add or remove a host from the user's own block list, or allow list.
    private fun showHostRuleEditor(isBlockList: Boolean, fromSettings: Boolean = true, originalFromMenu: Boolean = true) {
        val pal = applePalette()
        val dp = resources.displayMetrics.density
        val set = if (isBlockList) userBlockHosts else userAllowHosts
        val title = if (isBlockList) "Sites you block" else "Sites you allow"
        val input = EditText(this).apply {
            hint = "example.com"
            setSingleLine(true)
            AppleType.apply(this, AppleType.Role.MONO_URL)
            setTextColor(pal.textPrimary)
            setHintTextColor(pal.textTertiary)
            minimumHeight = (48 * dp).toInt()
            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
            background = AppleUi.roundedDrawable(this@MainActivity, pal.surfaceSecondary, 14f, pal.hairline)
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (14 * dp).toInt(), (20 * dp).toInt(), (8 * dp).toInt())
            addView(input)
        }
        val builder = AlertDialog.Builder(this, dialogTheme())
            .setTitle(title)
            .setView(wrap)
            .setPositiveButton("Add") { _, _ ->
                val h = input.text?.toString()?.trim()?.lowercase()
                    ?.replace("https://", "")?.replace("http://", "")
                    ?.substringBefore("/") ?: ""
                if (h.isNotBlank()) {
                    set.add(h)
                    // a host cannot be in both lists - the newer choice wins
                    if (isBlockList) userAllowHosts.remove(h) else userBlockHosts.remove(h)
                    saveBlockerRules()
                    Toast.makeText(this, "Saved: " + h, Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton(if (set.isEmpty()) "Nothing yet" else "Remove one") { _, _ ->
                if (set.isEmpty()) return@setNeutralButton
                val items = set.toTypedArray()
                val rem = AlertDialog.Builder(this, dialogTheme())
                    .setTitle("Remove")
                    .setItems(items) { _, which ->
                        set.remove(items[which])
                        saveBlockerRules()
                        Toast.makeText(this, "Removed: " + items[which], Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Cancel", null)
                showStyledDialog(rem)
            }
        if (fromSettings) {
            builder.setNegativeButton("Back") { _, _ -> showSettings(fromMenu = originalFromMenu) }
            builder.setOnCancelListener { showSettings(fromMenu = originalFromMenu) }
        } else {
            builder.setNegativeButton("Close", null)
        }
        showStyledDialog(builder)
    }

    private var hasPageMedia = false
    private var consecutiveBgEmptyProbeCount = 0
    private var fgNotificationPosted = false
    private var lastFgNotifPlaying: Boolean? = null
    private var lastFgNotifTitle: String = ""

    private fun isAnyMusicPlaying(): Boolean = (musicPlaying || mediaPlaying || musicDecoding)

    fun isAnyMusicPlayingForService(): Boolean = isAnyMusicPlaying()

    fun currentNotificationTitle(): String =
        if (lastMediaTitle.isNotBlank()) lastMediaTitle else musicNotifTitle.ifBlank { "Pulse Horizon" }

    fun hasActiveMedia(): Boolean = (isAnyMusicPlaying() || hasPageMedia || musicDecoding)

    fun markPlaybackServiceStopped() {
        serviceRunning = false
    }

    fun onPlaybackServiceDestroyed(wasForegroundStop: Boolean) {
        serviceRunning = false
        if (isFinishing) return
        if (isAppInForeground) {
            if (!wasForegroundStop && hasActiveMedia()) {
                postForegroundNotification(force = true)
            }
        } else if (PlaybackHandoffPolicy.shouldRestartBackgroundServiceOnDestroy(
                isFinishing = isFinishing,
                isAppInForeground = isAppInForeground,
                bgMusicEnabled = bgMusicEnabled,
                hasActiveMedia = hasActiveMedia(),
                stopRequested = PlaybackService.stopRequested
            )
        ) {
            startPlaybackService()
        }
    }

    private val deferredStopPlaybackRunnable = Runnable {
        if (isAppInForeground && !isFinishing) {
            val existing = PlaybackService.instance
            if (existing != null) {
                existing.detachAndScheduleStopForForeground(0L)
                serviceRunning = false
            } else {
                stopPlaybackService()
            }
            if (hasActiveMedia()) postForegroundNotification(force = true)
        }
    }

    fun refreshForegroundNotificationAfterServiceStop() {
        if (isAppInForeground && !isFinishing && hasActiveMedia()) {
            postForegroundNotification(force = true)
        }
    }

    private fun syncPlaybackService() {
        if (isFinishing) {
            cancelForegroundNotification()
            stopPlaybackService()
            return
        }
        webView.removeCallbacks(deferredStopPlaybackRunnable)
        when (PlaybackHandoffPolicy.resolveTarget(isFinishing, isAppInForeground, bgMusicEnabled, hasActiveMedia())) {
            PlaybackHandoffPolicy.PlaybackTarget.FOREGROUND_ACTIVITY -> {
                // When music is playing in the foreground, detach the service first, then post the activity notification
                val existing = PlaybackService.instance
                var detachedNow = false
                if (existing != null) {
                    existing.detachAndScheduleStopForForeground(250L)
                    serviceRunning = false
                    detachedNow = true
                } else if (serviceRunning) {
                    // PlaybackService was just started with startForegroundService(); let it call startForeground() before stopping
                    webView.postDelayed(deferredStopPlaybackRunnable, 250L)
                }
                postForegroundNotification(force = detachedNow || !fgNotificationPosted)
            }
            PlaybackHandoffPolicy.PlaybackTarget.BACKGROUND_SERVICE -> {
                // Hand off notification 4711 directly to PlaybackService without canceling first
                fgNotificationPosted = false
                lastFgNotifPlaying = null
                lastFgNotifTitle = ""
                startPlaybackService()
            }
            PlaybackHandoffPolicy.PlaybackTarget.NONE -> {
                cancelForegroundNotification()
                stopPlaybackService()
            }
        }
    }

    private fun handleMediaToggle() {
        runOnUiThread {
            if (musicDecoding) {
                if (musicPlaying) {
                    try { musicTrack?.pause() } catch (_: Exception) {}
                    musicDecoderPaused = true
                    musicPlaying = false
                    mediaPlaying = false
                    beatLevel = 0f
                    if (autoTakeoverActive) {
                        try { webView.evaluateJavascript("try{if(window.__pulseTakeoverElement&&!window.__pulseTakeoverElement.paused)window.__pulseTakeoverElement.pause();}catch(_){}", null) } catch (_: Exception) {}
                    }
                } else {
                    if (pausedSeekPendingMs >= 0L && isLocalMusicSessionActive()) {
                        val targetMs = pausedSeekPendingMs
                        pausedSeekPendingMs = -1L
                        musicPlay(activeDecodedUri, startMs = targetMs)
                        return@runOnUiThread
                    }
                    try { musicTrack?.play() } catch (_: Exception) {}
                    musicDecoderPaused = false
                    musicPlaying = true
                    mediaPlaying = true
                    if (autoTakeoverActive) {
                        try { webView.evaluateJavascript("try{if(window.__pulseTakeoverElement&&window.__pulseTakeoverElement.paused)window.__pulseTakeoverElement.play();}catch(_){}", null) } catch (_: Exception) {}
                    }
                    startMusicPositionReporter()
                }
            } else {
                if (mediaPlaying) {
                    pausePageMedia()
                    mediaPlaying = false
                    musicPlaying = false
                } else {
                    resumePageMedia()
                    mediaPlaying = true
                }
            }
            updateEdgeGlow()
            pushLocalMusicStateToHomePage()
            if (isAppInForeground) {
                postForegroundNotification()
            } else {
                PlaybackService.instance?.updatePlaybackState(
                    playing = isAnyMusicPlaying(),
                    posMs = lastMediaPosMs,
                    durMs = lastMediaDurMs,
                    title = if (lastMediaTitle.isNotBlank()) lastMediaTitle else "Pulse Horizon"
                )
            }
        }
    }

    private fun handleMediaPrev() {
        runOnUiThread {
            if (isLocalMusicSessionActive()) {
                seekLocalMusicTo(musicPosMs - 10_000L)
            } else if (musicDecoding) {
                musicPosMs = (musicPosMs - 10000L).coerceAtLeast(0L)
            } else {
                seekPageMediaRelative(-10.0)
            }
        }
    }

    private fun handleMediaNext() {
        runOnUiThread {
            if (isLocalMusicSessionActive()) {
                seekLocalMusicTo(musicPosMs + 10_000L)
            } else if (musicDecoding) {
                musicPosMs = (musicPosMs + 10000L).coerceAtMost(musicDurMs)
            } else {
                seekPageMediaRelative(10.0)
            }
        }
    }

    private val mediaControlReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            try {
                when (intent?.action) {
                    "pulse.media.TOGGLE" -> handleMediaToggle()
                    "pulse.media.PREV" -> handleMediaPrev()
                    "pulse.media.NEXT" -> handleMediaNext()
                }
            } catch (_: Exception) {}
        }
    }

    private fun mediaControlPi(action: String, code: Int): PendingIntent? = try {
        PendingIntent.getBroadcast(
            this, code,
            Intent(action).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    } catch (_: Exception) { null }

    private var fgMediaSession: MediaSession? = null

    private fun setupForegroundMediaSession() {
        try {
            val shared = PlaybackService.getOrCreateSharedSession(applicationContext)
            if (shared != null) {
                if (fgMediaSession !== shared) {
                    val openApp = PlaybackService.buildOpenAppPendingIntent(applicationContext, 21)
                    try { shared.setSessionActivity(openApp) } catch (_: Exception) {}
                    fgMediaSession = shared
                }
            } else {
                fgMediaSession = null
            }
        } catch (_: Exception) {}
    }

    private fun updateFgMediaSessionState() {
        val session = fgMediaSession ?: return
        try {
            val isPlayingNow = isAnyMusicPlaying()
            val state = if (isPlayingNow) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
            val speed = if (isPlayingNow) 1.0f else 0.0f
            val actions = PlaybackState.ACTION_PLAY or
                    PlaybackState.ACTION_PAUSE or
                    PlaybackState.ACTION_PLAY_PAUSE or
                    PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                    PlaybackState.ACTION_SKIP_TO_NEXT or
                    PlaybackState.ACTION_SEEK_TO

            val pbState = PlaybackState.Builder()
                .setActions(actions)
                .setState(state, lastMediaPosMs, speed, SystemClock.elapsedRealtime())
                .build()

            session.setPlaybackState(pbState)

            val meta = MediaMetadata.Builder()
                .putString(
                    MediaMetadata.METADATA_KEY_TITLE,
                    currentNotificationTitle()
                )
                .putString(MediaMetadata.METADATA_KEY_ARTIST, if (isPlayingNow) "Playing" else "Paused")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, lastMediaDurMs)
                .build()
            session.setMetadata(meta)
        } catch (_: Exception) {}
    }

    private fun postForegroundNotification(force: Boolean = false) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            val mgr = getSystemService(android.app.NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (mgr.getNotificationChannel("pulse_horizon_playback") == null) {
                    val ch = android.app.NotificationChannel(
                        "pulse_horizon_playback", "Playback",
                        android.app.NotificationManager.IMPORTANCE_LOW
                    )
                    ch.description = "Audio playback controls"
                    ch.setShowBadge(false)
                    mgr.createNotificationChannel(ch)
                }
            }
            val openApp = try {
                PlaybackService.buildOpenAppPendingIntent(applicationContext, 21)
            } catch (_: Exception) { null }

            setupForegroundMediaSession()
            if (openApp != null) {
                try { fgMediaSession?.setSessionActivity(openApp) } catch (_: Exception) {}
            }
            fgMediaSession?.isActive = true
            updateFgMediaSessionState()

            val isPlayingNow = isAnyMusicPlaying()
            val titleNow = currentNotificationTitle()
            if (PlaybackHandoffPolicy.shouldSkipForegroundNotificationPost(
                    force = force,
                    alreadyPosted = fgNotificationPosted,
                    lastPlaying = lastFgNotifPlaying,
                    lastTitle = lastFgNotifTitle,
                    currentPlaying = isPlayingNow,
                    currentTitle = titleNow
                )
            ) {
                return
            }

            val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                android.app.Notification.Builder(this, "pulse_horizon_playback")
            else
                @Suppress("DEPRECATION") android.app.Notification.Builder(this)

            b.setContentTitle(titleNow)
                .setContentText(if (isPlayingNow) "Playing" else "Paused")
                .setSmallIcon(R.drawable.ic_media_play)
                .setVisibility(android.app.Notification.VISIBILITY_PUBLIC)
                .setOnlyAlertOnce(true)
                .setAutoCancel(false)
                .setOngoing(isPlayingNow)
            if (openApp != null) b.setContentIntent(openApp)

            val session = fgMediaSession
            if (session != null) {
                val mediaStyle = android.app.Notification.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
                b.setStyle(mediaStyle)
            }

            mediaControlPi("pulse.media.PREV", 11)?.let {
                b.addAction(
                    android.app.Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.ic_media_prev),
                        "Previous",
                        it
                    ).build()
                )
            }
            mediaControlPi("pulse.media.TOGGLE", 12)?.let {
                b.addAction(
                    android.app.Notification.Action.Builder(
                        Icon.createWithResource(
                            this,
                            if (isPlayingNow) R.drawable.ic_media_pause else R.drawable.ic_media_play
                        ),
                        if (isPlayingNow) "Pause" else "Play",
                        it
                    ).build()
                )
            }
            mediaControlPi("pulse.media.NEXT", 13)?.let {
                b.addAction(
                    android.app.Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.ic_media_next),
                        "Next",
                        it
                    ).build()
                )
            }
            mgr.notify(4711, b.build())
            fgNotificationPosted = true
            lastFgNotifPlaying = isPlayingNow
            lastFgNotifTitle = titleNow
        } catch (_: Exception) {}
    }

    private fun cancelForegroundNotification() {
        fgNotificationPosted = false
        lastFgNotifPlaying = null
        lastFgNotifTitle = ""
        try {
            getSystemService(android.app.NotificationManager::class.java)?.cancel(4711)
            fgMediaSession?.isActive = false
        } catch (_: Exception) {}
    }

    private fun startPlaybackService() {
        if (isFinishing || !bgMusicEnabled) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val title = currentNotificationTitle()
        val playingNow = isAnyMusicPlaying()
        val existing = PlaybackService.instance
        if (existing != null) {
            val wasStoppingOrDetached = PlaybackService.stopRequested || existing.isDetachedForForeground()
            val reattached = existing.reattachForBackground(
                playing = playingNow,
                posMs = lastMediaPosMs,
                durMs = lastMediaDurMs,
                title = title
            )
            if (reattached) {
                serviceRunning = true
                if (wasStoppingOrDetached) {
                    try {
                        val intent = Intent(this, PlaybackService::class.java).apply {
                            putExtra(PlaybackService.EXTRA_PLAYING, playingNow)
                            putExtra(PlaybackService.EXTRA_POS_MS, lastMediaPosMs)
                            putExtra(PlaybackService.EXTRA_DUR_MS, lastMediaDurMs)
                            putExtra(PlaybackService.EXTRA_TITLE, title)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            startForegroundService(intent)
                        } else {
                            startService(intent)
                        }
                    } catch (_: Exception) {}
                }
                return
            }
        }
        PlaybackService.stopRequested = false
        try {
            val intent = Intent(this, PlaybackService::class.java).apply {
                putExtra(PlaybackService.EXTRA_PLAYING, playingNow)
                putExtra(PlaybackService.EXTRA_POS_MS, lastMediaPosMs)
                putExtra(PlaybackService.EXTRA_DUR_MS, lastMediaDurMs)
                putExtra(PlaybackService.EXTRA_TITLE, title)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
            serviceRunning = true
        } catch (_: Exception) {
            serviceRunning = false
            if (hasActiveMedia()) {
                postForegroundNotification(force = true)
            }
        }
    }

    private fun stopPlaybackService() {
        PlaybackService.stopRequested = true
        try {
            stopService(Intent(this, PlaybackService::class.java))
        } catch (_: Exception) {
        }
        serviceRunning = false
    }

    private fun startStreamVisualizer() {
        if (AudioVisualizationService.isCapturing()) return
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            if (!prefs.getBoolean("edge_glow_audio_prompted", false)) {
                prefs.edit().putBoolean("edge_glow_audio_prompted", true).apply()
                try {
                    requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), reqEdgeGlowAudioPermission)
                } catch (_: Exception) {}
            }
            return
        }
        try {
            val intent = Intent(this, AudioVisualizationService::class.java).apply {
                action = AudioVisualizationService.ACTION_START
            }
            startService(intent)
        } catch (_: Throwable) {}
    }

    private fun stopStreamVisualizer() {
        AudioVisualizationService.resetProcessor()
        try {
            stopService(Intent(this, AudioVisualizationService::class.java))
        } catch (_: Throwable) {}
    }

    private fun ensureStreamVisualizerHealthy() {
        val wantStreamTap = isAppInForeground && musicAnimEnabled && musicPlaying &&
            !musicDecoding && diskVisualizerOverlay == null
        if (!wantStreamTap) return
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        val nowMs = SystemClock.uptimeMillis()
        if (nowMs - lastVisRetryAtMs < 3000L) return
        val stalled = AudioVisualizationService.isStalled(nowMs)
        if (!AudioVisualizationService.isCapturing() || stalled) {
            lastVisRetryAtMs = nowMs
            try {
                val intent = Intent(this, AudioVisualizationService::class.java).apply {
                    action = if (stalled) AudioVisualizationService.ACTION_RESTART else AudioVisualizationService.ACTION_START
                }
                startService(intent)
            } catch (_: Throwable) {}
        }
    }

    private fun updateEdgeGlow() {
        runOnUiThread {
            if (!musicAnimEnabled && autoTakeoverActive) {
                musicStop()
                return@runOnUiThread
            }
            // MUSIC ONLY. A video playing will not light the edges.
            val show = musicAnimEnabled && musicPlaying
            edgeViews.forEach { it.visibility = if (show) View.VISIBLE else View.GONE }
            edgeWaveView?.let { wv ->
                wv.visibility = if (show) View.VISIBLE else View.GONE
                if (!show) {
                    wv.invalidate()
                }
            }
            val wantStreamTap = isAppInForeground && show && !musicDecoding && diskVisualizerOverlay == null
            if (wantStreamTap) {
                startStreamVisualizer()
            } else {
                stopStreamVisualizer()
            }
            if (::webView.isInitialized && currentWebUrl?.startsWith("http") == true) {
                val tapJs = if (wantStreamTap) "true" else "false"
                try { webView.evaluateJavascript("try{window.__phAudioTapActive=$tapJs;}catch(_){}", null) } catch (_: Exception) {}
            }
            webView.removeCallbacks(glowRunnable)
            if (show || diskVisualizerOverlay != null) {
                lastGlowTickNs = 0L
                webView.post(glowRunnable)
            } else {
                beatLevel = 0f
                PlaybackService.instance?.updateBeatLevel(0f)
            }
        }
    }

    private fun collectAllDownloadHistory(): List<DownloadHistoryRecord> {
        val merged = mutableListOf<DownloadHistoryRecord>()
        val localHistory = loadDownloadHistory()
        merged.addAll(localHistory)

        val seenDmIds = localHistory.mapNotNull { it.dmId.takeIf { id -> id > 0 } }.toHashSet()
        val seenNames = localHistory.map { it.fileName.lowercase() }.toHashSet()
        val sessionCutoffMs = BrowserApp.sessionStartMs

        try {
            val dm = getSystemService(android.app.DownloadManager::class.java)
            val q = android.app.DownloadManager.Query()
                .setFilterByStatus(android.app.DownloadManager.STATUS_SUCCESSFUL)
            dm.query(q)?.use { c ->
                val idxId = c.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_ID)
                val idxTitle = c.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_TITLE)
                val idxLocalUri = c.getColumnIndex(android.app.DownloadManager.COLUMN_LOCAL_URI)
                val idxMime = c.getColumnIndex(android.app.DownloadManager.COLUMN_MEDIA_TYPE)
                val idxSize = c.getColumnIndex(android.app.DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                val idxMod = c.getColumnIndex(android.app.DownloadManager.COLUMN_LAST_MODIFIED_TIMESTAMP)
                while (c.moveToNext()) {
                    val id = c.getLong(idxId)
                    if (seenDmIds.contains(id)) continue
                    val ts = if (idxMod >= 0) c.getLong(idxMod) else 0L
                    if (ts < sessionCutoffMs) continue
                    val title = c.getString(idxTitle)?.trim().orEmpty().ifEmpty { "file" }
                    val localUriStr = if (idxLocalUri >= 0) c.getString(idxLocalUri).orEmpty() else ""
                    val filePath = if (localUriStr.startsWith("file://")) {
                        Uri.parse(localUriStr).path.orEmpty()
                    } else ""
                    val mime = if (idxMime >= 0) c.getString(idxMime).orEmpty() else ""
                    val size = if (idxSize >= 0) c.getLong(idxSize) else -1L
                    val dmUri = try { dm.getUriForDownloadedFile(id)?.toString().orEmpty() } catch (_: Exception) { "" }
                    if (!seenNames.contains(title.lowercase()) || id > 0) {
                        merged.add(
                            DownloadHistoryRecord(
                                fileName = title,
                                mimeType = resolvedMimeType(title, mime),
                                uriString = dmUri,
                                filePath = filePath,
                                sizeBytes = size,
                                timestampMs = ts,
                                dmId = id
                            )
                        )
                        seenDmIds.add(id)
                        seenNames.add(title.lowercase())
                    }
                }
            }
        } catch (_: Exception) {}

        return merged.sortedByDescending { it.timestampMs }
    }

    private fun formatFileSizeCompact(bytes: Long): String {
        if (bytes <= 0L) return ""
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1.0 -> String.format(Locale.US, "%.1f GB", gb)
            mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
            kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
            else -> "$bytes B"
        }
    }

    private fun promptDownloadByUrl() {
        val dp = resources.displayMetrics.density
        val input = EditText(this).apply {
            hint = "https://example.com/file.pdf"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            setTextColor(colText)
            setHintTextColor(colDim)
            setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
        }
        val b = AlertDialog.Builder(this, dialogTheme())
            .setTitle("New Background Download")
            .setMessage("Enter any file, media, document, or archive URL")
            .setView(input)
            .setPositiveButton("Download") { _, _ ->
                val rawUrl = input.text?.toString()?.trim().orEmpty()
                if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) {
                    startUniversalDownload(
                        url = rawUrl,
                        userAgent = if (isDesktopMode) desktopUserAgent else defaultUserAgent,
                        allowDomFallback = false
                    )
                } else {
                    Toast.makeText(this, "Enter a valid http:// or https:// URL", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
        showStyledDialog(b)
    }

    private fun showDownloads(fromMenu: Boolean = true) {
        try {
            val dp = resources.displayMetrics.density
            val pal = applePalette()
            val superGlass = pal.isSuperGlass && !pal.reducedTransparency
            val dialog = createStyledDialog(AlertDialog.Builder(this, dialogTheme()))
            if (fromMenu) {
                dialog.setOnCancelListener { showMenu() }
            }

            val dlScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
            dialog.setOnDismissListener { dlScope.cancel() }

            val root = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(if (superGlass) Color.TRANSPARENT else pal.bgCanvas)
                setPadding((16 * dp).toInt(), (14 * dp).toInt(), (16 * dp).toInt(), (12 * dp).toInt())
            }
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, (10 * dp).toInt())
            }
            if (fromMenu) {
                val backBtn = AppleUi.createCircleIconButton(
                    context = this,
                    palette = pal,
                    icon = AppleUi.backChevronDrawable(this, pal.accent, 18f),
                    contentDescription = "Back to menu",
                    sizeDp = 48f,
                    filled = false
                ) {
                    dialog.dismiss()
                    showMenu()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams((48 * dp).toInt(), (48 * dp).toInt()).apply {
                        marginEnd = (4 * dp).toInt()
                    }
                }
                header.addView(backBtn)
            }
            val titleTv = TextView(this).apply {
                text = "Downloads"
                AppleType.apply(this, AppleType.Role.TITLE_2, bold = true, tabular = true)
                setTextColor(pal.textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val addUrlBtn = TextView(this).apply {
                text = "+ URL"
                AppleType.apply(this, AppleType.Role.SUBHEAD, bold = true)
                contentDescription = "Download from URL"
                setTextColor(pal.accent)
                gravity = Gravity.CENTER
                minimumWidth = (56 * dp).toInt()
                minimumHeight = (48 * dp).toInt()
                setPadding((10 * dp).toInt(), 0, (10 * dp).toInt(), 0)
                background = AppleUi.rippleSurface(this@MainActivity, pal, pal.accentSoft, 12f)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    AppleMotion.hapticTick(this)
                    promptDownloadByUrl()
                }
                AppleMotion.attachFluidPress(this, pressedScale = 0.94f, pressedAlpha = 0.85f)
            }
            val clearBtn = TextView(this).apply {
                text = "Clear"
                AppleType.apply(this, AppleType.Role.FOOTNOTE, bold = true)
                contentDescription = "Clear finished queue"
                setTextColor(pal.textSecondary)
                gravity = Gravity.CENTER
                minimumWidth = (48 * dp).toInt()
                minimumHeight = (48 * dp).toInt()
                setPadding((10 * dp).toInt(), 0, (10 * dp).toInt(), 0)
                visibility = View.GONE
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    AppleMotion.hapticTick(this)
                    UniversalDownloadService.clearFinished()
                }
                AppleMotion.attachFluidPress(this, pressedScale = 0.94f, pressedAlpha = 0.85f)
            }
            val closeBtn = AppleUi.createCircleIconButton(
                context = this,
                palette = pal,
                icon = AppleUi.closeIconDrawable(this, pal.textSecondary, 16f),
                contentDescription = "Close downloads",
                sizeDp = 48f
            ) {
                dialog.dismiss()
            }.apply {
                layoutParams = LinearLayout.LayoutParams((48 * dp).toInt(), (48 * dp).toInt()).apply {
                    marginStart = (6 * dp).toInt()
                }
            }
            header.addView(titleTv)
            header.addView(addUrlBtn)
            header.addView(clearBtn)
            header.addView(closeBtn)
            root.addView(header)

            val scroll = ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    (440 * dp).toInt()
                )
            }
            val scrollContent = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            val activeSectionTitle = AppleUi.createSectionHeader(this, pal, "Active & Queued").apply {
                setTextColor(pal.accent)
                visibility = View.GONE
            }
            val activeContainer = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            val historySectionTitle = AppleUi.createSectionHeader(this, pal, "Completed")
            val historyContainer = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            val emptyTv = TextView(this).apply {
                text = "No downloads yet. Tap + URL or download any file while browsing."
                AppleType.apply(this, AppleType.Role.SUBHEAD)
                setTextColor(pal.textSecondary)
                gravity = Gravity.CENTER
                setPadding((16 * dp).toInt(), (32 * dp).toInt(), (16 * dp).toInt(), (32 * dp).toInt())
                visibility = View.GONE
            }

            scrollContent.addView(activeSectionTitle)
            scrollContent.addView(activeContainer)
            scrollContent.addView(historySectionTitle)
            scrollContent.addView(historyContainer)
            scrollContent.addView(emptyTv)
            scroll.addView(scrollContent)
            root.addView(scroll)

            fun cardBackground(): android.graphics.drawable.Drawable {
                return AppleUi.rippleSurface(this, pal, pal.surfaceGrouped, 16f, pal.hairline, 0.75f)
            }

            val dateFmt = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
            val seenCompletedIds = HashSet<Long>()
            var firstSnapshot = true

            fun renderHistory(): Int {
                val allItems = collectAllDownloadHistory()
                historyContainer.removeAllViews()
                for (rec in allItems) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = (58 * dp).toInt()
                        setPadding((14 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt())
                        background = cardBackground()
                        isClickable = true
                        isFocusable = true
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = (8 * dp).toInt() }
                        setOnClickListener {
                            AppleMotion.hapticTick(this)
                            openDownloadRecord(rec)
                        }
                        AppleMotion.attachFluidPress(this, pressedScale = 0.985f, pressedAlpha = 0.88f)
                    }
                    val col = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    val nameTv = TextView(this).apply {
                        text = rec.fileName
                        AppleType.apply(this, AppleType.Role.SUBHEAD, bold = true)
                        setTextColor(pal.textPrimary)
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                    }
                    val catLabel = DownloadFileClassifier.categorize(rec.mimeType, rec.fileName).label
                    val parts = mutableListOf(catLabel)
                    val sz = formatFileSizeCompact(rec.sizeBytes)
                    if (sz.isNotEmpty()) parts.add(sz)
                    if (rec.timestampMs > 0L) parts.add(dateFmt.format(Date(rec.timestampMs)))
                    val metaTv = TextView(this).apply {
                        text = parts.joinToString(" · ")
                        AppleType.apply(this, AppleType.Role.CAPTION_1, tabular = true)
                        setTextColor(pal.textSecondary)
                        maxLines = 1
                        setPadding(0, (2 * dp).toInt(), 0, 0)
                    }
                    col.addView(nameTv)
                    col.addView(metaTv)
                    val openTv = TextView(this).apply {
                        text = "Open"
                        AppleType.apply(this, AppleType.Role.FOOTNOTE, bold = true)
                        setTextColor(pal.accent)
                        gravity = Gravity.CENTER
                        minimumWidth = (56 * dp).toInt()
                        minimumHeight = (48 * dp).toInt()
                        setPadding((10 * dp).toInt(), 0, (8 * dp).toInt(), 0)
                    }
                    row.addView(col)
                    row.addView(openTv)
                    historyContainer.addView(row)
                }
                return allItems.size
            }

            var historyCount = renderHistory()

            dlScope.launch {
                UniversalDownloadService.downloadsFlow.collect { items ->
                    val completedIds = items
                        .filter { it.status == DownloadFileClassifier.DownloadStatus.COMPLETED }
                        .map { it.id }
                    if (firstSnapshot) {
                        seenCompletedIds.addAll(completedIds)
                        firstSnapshot = false
                    } else if (completedIds.any { !seenCompletedIds.contains(it) }) {
                        seenCompletedIds.addAll(completedIds)
                        historyCount = renderHistory()
                    }

                    val liveItems = items.filter {
                        it.status != DownloadFileClassifier.DownloadStatus.COMPLETED &&
                            it.status != DownloadFileClassifier.DownloadStatus.CANCELLED
                    }
                    val hasClearable = items.any {
                        it.status == DownloadFileClassifier.DownloadStatus.COMPLETED ||
                            it.status == DownloadFileClassifier.DownloadStatus.FAILED ||
                            it.status == DownloadFileClassifier.DownloadStatus.CANCELLED
                    }
                    clearBtn.visibility = if (hasClearable) View.VISIBLE else View.GONE

                    activeContainer.removeAllViews()
                    activeSectionTitle.visibility = if (liveItems.isNotEmpty()) View.VISIBLE else View.GONE
                    historySectionTitle.visibility = if (historyCount > 0) View.VISIBLE else View.GONE
                    emptyTv.visibility = if (liveItems.isEmpty() && historyCount == 0) View.VISIBLE else View.GONE
                    titleTv.text = "Downloads (${liveItems.size + historyCount})"

                    for (item in liveItems) {
                        val card = LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
                            background = AppleUi.groupedCardDrawable(this@MainActivity, pal, 16f)
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = (8 * dp).toInt() }
                        }
                        val topRow = LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                        }
                        val badgeTv = TextView(this@MainActivity).apply {
                            text = item.category.label
                            AppleType.apply(this, AppleType.Role.CAPTION_2, bold = true)
                            setTextColor(pal.accent)
                            setPadding((7 * dp).toInt(), (3 * dp).toInt(), (7 * dp).toInt(), (3 * dp).toInt())
                            background = AppleUi.roundedDrawable(this@MainActivity, pal.accentSoft, 8f)
                        }
                        val nameTv = TextView(this@MainActivity).apply {
                            text = item.fileName
                            AppleType.apply(this, AppleType.Role.SUBHEAD, bold = true)
                            setTextColor(pal.textPrimary)
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                            setPadding((8 * dp).toInt(), 0, 0, 0)
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        }
                        topRow.addView(badgeTv)
                        topRow.addView(nameTv)
                        card.addView(topRow)

                        val bar = ProgressBar(
                            this@MainActivity,
                            null,
                            android.R.attr.progressBarStyleHorizontal
                        ).apply {
                            max = 100
                            isIndeterminate = item.progressPercent < 0 &&
                                item.status == DownloadFileClassifier.DownloadStatus.DOWNLOADING
                            progress = item.progressPercent.coerceAtLeast(0)
                            progressTintList = android.content.res.ColorStateList.valueOf(pal.accent)
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply {
                                topMargin = (8 * dp).toInt()
                                bottomMargin = (4 * dp).toInt()
                            }
                        }
                        card.addView(bar)

                        val detailText = when (item.status) {
                            DownloadFileClassifier.DownloadStatus.QUEUED -> "Queued..."
                            DownloadFileClassifier.DownloadStatus.DOWNLOADING -> {
                                val parts = mutableListOf<String>()
                                if (item.progressPercent >= 0) parts.add("${item.progressPercent}%")
                                val dlStr = DownloadFileClassifier.formatBytes(item.bytesDownloaded)
                                if (item.totalBytes > 0L) {
                                    parts.add("$dlStr / ${DownloadFileClassifier.formatBytes(item.totalBytes)}")
                                } else if (dlStr.isNotEmpty()) {
                                    parts.add(dlStr)
                                }
                                val spd = DownloadFileClassifier.formatSpeed(item.speedBytesPerSec)
                                if (spd.isNotEmpty()) parts.add(spd)
                                val eta = DownloadFileClassifier.formatEta(
                                    item.bytesDownloaded,
                                    item.totalBytes,
                                    item.speedBytesPerSec
                                )
                                if (eta.isNotEmpty()) parts.add(eta)
                                parts.joinToString(" · ").ifEmpty { "Downloading..." }
                            }
                            DownloadFileClassifier.DownloadStatus.PAUSED -> {
                                val dlStr = DownloadFileClassifier.formatBytes(item.bytesDownloaded)
                                if (dlStr.isNotEmpty()) "Paused · $dlStr" else "Paused"
                            }
                            DownloadFileClassifier.DownloadStatus.FAILED ->
                                "Failed: ${item.errorMessage.ifBlank { "Error" }}"
                            else -> ""
                        }
                        val bottomRow = LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                        }
                        val statusTv = TextView(this@MainActivity).apply {
                            text = detailText
                            AppleType.apply(this, AppleType.Role.CAPTION_1, tabular = true)
                            setTextColor(
                                if (item.status == DownloadFileClassifier.DownloadStatus.FAILED) pal.red
                                else pal.textSecondary
                            )
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        }
                        bottomRow.addView(statusTv)

                        val primaryActionLabel = when (item.status) {
                            DownloadFileClassifier.DownloadStatus.DOWNLOADING,
                            DownloadFileClassifier.DownloadStatus.QUEUED -> "Pause"
                            DownloadFileClassifier.DownloadStatus.PAUSED -> "Resume"
                            DownloadFileClassifier.DownloadStatus.FAILED -> "Retry"
                            else -> ""
                        }
                        if (primaryActionLabel.isNotEmpty()) {
                            val actBtn = TextView(this@MainActivity).apply {
                                text = primaryActionLabel
                                AppleType.apply(this, AppleType.Role.FOOTNOTE, bold = true)
                                setTextColor(pal.accent)
                                gravity = Gravity.CENTER
                                minimumWidth = (56 * dp).toInt()
                                minimumHeight = (48 * dp).toInt()
                                setPadding((10 * dp).toInt(), 0, (10 * dp).toInt(), 0)
                                isClickable = true
                                isFocusable = true
                                setOnClickListener {
                                    AppleMotion.hapticTick(this)
                                    when (item.status) {
                                        DownloadFileClassifier.DownloadStatus.DOWNLOADING,
                                        DownloadFileClassifier.DownloadStatus.QUEUED ->
                                            UniversalDownloadService.pause(this@MainActivity, item.id)
                                        DownloadFileClassifier.DownloadStatus.PAUSED ->
                                            UniversalDownloadService.resume(this@MainActivity, item.id)
                                        DownloadFileClassifier.DownloadStatus.FAILED ->
                                            UniversalDownloadService.retry(this@MainActivity, item.id)
                                        else -> {}
                                    }
                                }
                                AppleMotion.attachFluidPress(this, pressedScale = 0.94f, pressedAlpha = 0.85f)
                            }
                            bottomRow.addView(actBtn)
                        }
                        val cancelBtn = TextView(this@MainActivity).apply {
                            text = "Cancel"
                            AppleType.apply(this, AppleType.Role.FOOTNOTE)
                            setTextColor(pal.textSecondary)
                            gravity = Gravity.CENTER
                            minimumWidth = (56 * dp).toInt()
                            minimumHeight = (48 * dp).toInt()
                            setPadding((8 * dp).toInt(), 0, (4 * dp).toInt(), 0)
                            isClickable = true
                            isFocusable = true
                            setOnClickListener {
                                AppleMotion.hapticTick(this)
                                UniversalDownloadService.cancel(this@MainActivity, item.id)
                            }
                            AppleMotion.attachFluidPress(this, pressedScale = 0.94f, pressedAlpha = 0.85f)
                        }
                        bottomRow.addView(cancelBtn)
                        card.addView(bottomRow)
                        activeContainer.addView(card)
                    }
                }
            }

            dialog.setView(root)
            dialog.show()
        } catch (_: Exception) {
            Toast.makeText(applicationContext, "Could not read downloads", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------------- v86: BOOKMARKS ----------------
    private fun loadBookmarks() {
        bookmarks.clear()
        try {
            val f = bookmarkFile
            if (f.exists()) {
                f.readLines().forEach { line ->
                    val i = line.indexOf('\t')
                    if (i > 0) {
                        bookmarks.add(Bookmark(line.substring(0, i), line.substring(i + 1)))
                    } else if (line.isNotBlank()) {
                        bookmarks.add(Bookmark(line, line))
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun saveBookmarks() {
        try {
            bookmarkFile.writeText(bookmarks.joinToString("\n") { it.title + "\t" + it.url })
        } catch (_: Exception) {
        }
        // v166: whatever changed the list, the home screen is told about it.
        pushBookmarksToHome()
    }

    // ---- v166: one bookmark list, shared with the home page --------------
    // The file is the only copy. The page renders whatever is pushed to it,
    // so the 3-dot menu, the bookmark screen and the home page always agree.
    private fun addBookmarkFromHome(rawUrl: String, rawTitle: String) {
        try {
            val u = rawUrl.trim()
            if (!u.startsWith("http")) return
            val t = rawTitle.trim().ifBlank { u }.take(60)
            if (bookmarks.none { it.url == u }) {
                bookmarks.add(Bookmark(t, u))
                saveBookmarks()
            } else {
                pushBookmarksToHome()
            }
        } catch (_: Exception) {}
    }

    private fun pushBookmarksToHome() {
        try {
            if (!::webView.isInitialized) return
            if (webView.url?.contains("android_asset/home.html") != true) return
            val arr = org.json.JSONArray()
            for (b in bookmarks) {
                arr.put(org.json.JSONObject().apply {
                    put("title", b.title)
                    put("url", b.url)
                })
            }
            webView.evaluateJavascript(
                "try{ if (window.phSetBookmarks) phSetBookmarks(" + arr.toString() + "); }catch(e){}",
                null
            )
        } catch (_: Exception) {}
    }

    private fun addBookmark() {
        try {
            val url = webView.url ?: return
            if (!url.startsWith("http")) return
            val title = (webView.title ?: url).trim().take(60)
            if (bookmarks.any { it.url == url }) {
                Toast.makeText(applicationContext, "Already bookmarked", Toast.LENGTH_SHORT).show()
                return
            }
            bookmarks.add(Bookmark(title, url))
            saveBookmarks()
            Toast.makeText(applicationContext, "Bookmarked", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
        }
    }

    private fun showBookmarks(fromMenu: Boolean = true) {
        if (bookmarks.isEmpty()) {
            val b = AlertDialog.Builder(this, dialogTheme())
                .setTitle("Bookmarks")
                .setMessage("No bookmarks yet")
                .setPositiveButton("Done", null)
            if (fromMenu) {
                b.setNegativeButton("Back") { _, _ -> showMenu() }
                b.setOnCancelListener { showMenu() }
            }
            showStyledDialog(b)
            return
        }
        val pal = applePalette()
        val superGlass = pal.isSuperGlass && !pal.reducedTransparency
        val dp = resources.displayMetrics.density
        val dialog = createStyledDialog(AlertDialog.Builder(this, dialogTheme()))
        val dlgUndoHandler = android.os.Handler(android.os.Looper.getMainLooper())
        var localUndoBm: Bookmark? = null
        var localUndoIdx = -1
        var localUndoLeft = 0
        var handoffDone = false

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(if (superGlass) Color.TRANSPARENT else pal.bgCanvas)
            setPadding((18 * dp).toInt(), (16 * dp).toInt(), (18 * dp).toInt(), (14 * dp).toInt())
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (12 * dp).toInt())
        }
        val title = TextView(this).apply {
            text = "Bookmarks (${bookmarks.size})"
            AppleType.apply(this, AppleType.Role.TITLE_2, bold = true, tabular = true)
            setTextColor(pal.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val dlgUndoBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            minimumHeight = (50 * dp).toInt()
            setPadding((14 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (8 * dp).toInt()
            }
            background = AppleUi.roundedDrawable(this@MainActivity, pal.surfaceElevated, 14f, pal.hairline, 0.85f)
        }
        val dlgUndoMsg = TextView(this).apply {
            AppleType.apply(this, AppleType.Role.FOOTNOTE)
            setTextColor(pal.textPrimary)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val dlgUndoBtn = TextView(this).apply {
            text = "UNDO (5s)"
            AppleType.apply(this, AppleType.Role.FOOTNOTE, bold = true, tabular = true)
            setTextColor(pal.accent)
            gravity = Gravity.CENTER
            minimumWidth = (64 * dp).toInt()
            minimumHeight = (48 * dp).toInt()
            setPadding((12 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
            isClickable = true
            isFocusable = true
            AppleMotion.attachFluidPress(this, pressedScale = 0.94f, pressedAlpha = 0.85f)
        }
        dlgUndoBanner.addView(dlgUndoMsg)
        dlgUndoBanner.addView(dlgUndoBtn)

        val dlgUndoHideRunnable = Runnable {
            dlgUndoBanner.visibility = View.GONE
            localUndoBm = null
            localUndoIdx = -1
            localUndoLeft = 0
        }
        val dlgUndoTickRunnable = object : Runnable {
            override fun run() {
                localUndoLeft--
                if (localUndoLeft > 0) {
                    dlgUndoBtn.text = "UNDO (${localUndoLeft}s)"
                    dlgUndoHandler.postDelayed(this, 1000L)
                } else {
                    dlgUndoHideRunnable.run()
                }
            }
        }

        fun handOffUndoToMainBar() {
            if (handoffDone) return
            handoffDone = true
            dlgUndoHandler.removeCallbacks(dlgUndoTickRunnable)
            dlgUndoHandler.removeCallbacks(dlgUndoHideRunnable)
            val bm = localUndoBm
            val idx = localUndoIdx
            val sec = localUndoLeft
            if (bm != null && sec > 0) {
                pendingBookmarkUndo = bm
                pendingBookmarkUndoIndex = idx
                presentActionBar("\"${bm.title.ifBlank { "Bookmark" }}\" removed", "UNDO", sec, countdown = true) {
                    val back = pendingBookmarkUndo
                    if (back != null) {
                        val at = pendingBookmarkUndoIndex.coerceIn(0, bookmarks.size)
                        bookmarks.add(at, back)
                        saveBookmarks()
                        pendingBookmarkUndo = null
                        pendingBookmarkUndoIndex = -1
                    }
                }
            }
        }

        if (fromMenu) {
            dialog.setOnCancelListener {
                handOffUndoToMainBar()
                showMenu()
            }
        } else {
            dialog.setOnCancelListener {
                handOffUndoToMainBar()
            }
        }
        dialog.setOnDismissListener {
            handOffUndoToMainBar()
        }

        if (fromMenu) {
            val backBtn = AppleUi.createCircleIconButton(
                context = this,
                palette = pal,
                icon = AppleUi.backChevronDrawable(this, pal.accent, 18f),
                contentDescription = "Back to menu",
                sizeDp = 48f,
                filled = false
            ) {
                handOffUndoToMainBar()
                dialog.dismiss()
                showMenu()
            }.apply {
                layoutParams = LinearLayout.LayoutParams((48 * dp).toInt(), (48 * dp).toInt()).apply {
                    marginEnd = (4 * dp).toInt()
                }
            }
            header.addView(backBtn)
        }
        val closeBtn = AppleUi.createCircleIconButton(
            context = this,
            palette = pal,
            icon = AppleUi.closeIconDrawable(this, pal.textSecondary, 16f),
            contentDescription = "Close bookmarks",
            sizeDp = 48f
        ) {
            handOffUndoToMainBar()
            dialog.dismiss()
        }
        header.addView(title)
        header.addView(closeBtn)
        root.addView(header)

        val scrollView = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (400 * dp).toInt())
        }
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val bmCardViews = ArrayList<View>()

        lateinit var rebuildList: () -> Unit
        rebuildList = {
            grid.removeAllViews()
            bmCardViews.clear()
            title.text = "Bookmarks (${bookmarks.size})"
            if (bookmarks.isEmpty()) {
                val emptyTv = TextView(this).apply {
                    text = "No bookmarks yet"
                    AppleType.apply(this, AppleType.Role.SUBHEAD)
                    setTextColor(pal.textSecondary)
                    gravity = Gravity.CENTER
                    setPadding(0, (48 * dp).toInt(), 0, (48 * dp).toInt())
                }
                grid.addView(emptyTv)
            } else {
                bookmarks.forEachIndexed { index, bm ->
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = (60 * dp).toInt()
                        setPadding((14 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt())
                        background = AppleUi.rippleSurface(this@MainActivity, pal, pal.surfaceGrouped, 16f, pal.hairline, 0.75f)
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = (8 * dp).toInt()
                        }
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            AppleMotion.hapticTick(this)
                            dialog.dismiss()
                            try {
                                if (tabs.isNotEmpty()) {
                                    val i = activeTab.coerceIn(0, tabs.size - 1)
                                    tabs[i].url = bm.url
                                    tabs[i].title = bm.title
                                }
                                webView.loadUrl(bm.url)
                            } catch (_: Exception) {}
                        }
                        AppleMotion.attachFluidPress(this, pressedScale = 0.985f, pressedAlpha = 0.88f)
                    }
                    val iconBadge = TextView(this).apply {
                        val host = try { Uri.parse(bm.url).host ?: "" } catch (_: Exception) { "" }
                        val initial = if (host.isNotBlank()) {
                            host.removePrefix("www.").firstOrNull()?.uppercaseChar()?.toString() ?: "B"
                        } else if (bm.title.isNotBlank()) {
                            bm.title.first().uppercaseChar().toString()
                        } else "B"
                        text = initial
                        AppleType.apply(this, AppleType.Role.SUBHEAD, bold = true)
                        setTextColor(Color.WHITE)
                        gravity = Gravity.CENTER
                        val d = (34 * dp).toInt()
                        layoutParams = LinearLayout.LayoutParams(d, d).apply {
                            rightMargin = (12 * dp).toInt()
                        }
                        background = AppleUi.roundedDrawable(this@MainActivity, pal.teal, 10f)
                    }
                    card.addView(iconBadge)

                    val textCol = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    val bmTitle = TextView(this).apply {
                        text = bm.title
                        AppleType.apply(this, AppleType.Role.BODY, bold = true)
                        setTextColor(pal.textPrimary)
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }
                    val bmUrl = TextView(this).apply {
                        text = bm.url
                        AppleType.apply(this, AppleType.Role.CAPTION_1)
                        setTextColor(pal.textSecondary)
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                        setPadding(0, (2 * dp).toInt(), 0, 0)
                    }
                    textCol.addView(bmTitle)
                    textCol.addView(bmUrl)
                    card.addView(textCol)

                    val delBtn = AppleUi.createCircleIconButton(
                        context = this,
                        palette = pal,
                        icon = AppleUi.closeIconDrawable(this, pal.red, 15f),
                        contentDescription = "Remove bookmark ${bm.title}",
                        sizeDp = 48f,
                        filled = false
                    ) {
                        val removed = bookmarks.removeAt(index)
                        saveBookmarks()
                        localUndoBm = removed
                        localUndoIdx = index
                        localUndoLeft = 5
                        dlgUndoMsg.text = "\"${removed.title.ifBlank { "Bookmark" }}\" removed"
                        dlgUndoBtn.text = "UNDO (5s)"
                        dlgUndoBanner.visibility = View.VISIBLE
                        dlgUndoHandler.removeCallbacks(dlgUndoTickRunnable)
                        dlgUndoHandler.removeCallbacks(dlgUndoHideRunnable)
                        dlgUndoHandler.postDelayed(dlgUndoTickRunnable, 1000L)
                        dlgUndoHandler.postDelayed(dlgUndoHideRunnable, 5050L)
                        rebuildList()
                    }
                    card.addView(delBtn)
                    grid.addView(card)
                    bmCardViews.add(card)
                }
            }
        }

        dlgUndoBtn.setOnClickListener {
            AppleMotion.hapticTick(dlgUndoBtn)
            val back = localUndoBm
            if (back != null) {
                val at = localUndoIdx.coerceIn(0, bookmarks.size)
                bookmarks.add(at, back)
                saveBookmarks()
                dlgUndoHandler.removeCallbacks(dlgUndoTickRunnable)
                dlgUndoHandler.removeCallbacks(dlgUndoHideRunnable)
                dlgUndoHideRunnable.run()
                rebuildList()
            }
        }

        rebuildList()
        scrollView.addView(grid)
        root.addView(scrollView)
        root.addView(dlgUndoBanner)

        val clearAll = AppleUi.createActionButton(
            context = this,
            palette = pal,
            label = "Clear All Bookmarks",
            destructive = true,
            cornerRadiusDp = 14f
        ) {
            val b = AlertDialog.Builder(this@MainActivity, dialogTheme())
                .setTitle("Clear all bookmarks?")
                .setMessage("This removes every saved bookmark. It cannot be undone.")
                .setPositiveButton("Clear") { _, _ ->
                    bookmarks.clear()
                    saveBookmarks()
                    dialog.dismiss()
                    Toast.makeText(applicationContext, "Bookmarks cleared", Toast.LENGTH_SHORT).show()
                    showBookmarks(fromMenu = fromMenu)
                }
                .setNegativeButton("Cancel", null)
            showStyledDialog(b)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (10 * dp).toInt() }
        }
        root.addView(clearAll)
        dialog.setView(root)
        dialog.show()
        if (pal.isSuperGlass && bmCardViews.isNotEmpty()) {
            GlassUiHelper.animateStaggerViews(bmCardViews, startDelayStepMs = 22L)
        }
    }

    private fun removeBookmarkPicker() {
        if (bookmarks.isEmpty()) return
        val names = bookmarks.map { it.title }.toTypedArray()
        val b = AlertDialog.Builder(this, dialogTheme())
            .setTitle("Remove which bookmark?")
            .setItems(names) { _, which ->
                try {
                    val removed = bookmarks.removeAt(which)
                    saveBookmarks()
                    pendingBookmarkUndo = removed
                    pendingBookmarkUndoIndex = which
                    presentActionBar("\"${removed.title}\" removed", "UNDO", 5) {
                        val back = pendingBookmarkUndo
                        if (back != null) {
                            val at = pendingBookmarkUndoIndex.coerceIn(0, bookmarks.size)
                            bookmarks.add(at, back)
                            saveBookmarks()
                            pendingBookmarkUndo = null
                            pendingBookmarkUndoIndex = -1
                            Toast.makeText(applicationContext, "Bookmark restored", Toast.LENGTH_SHORT).show()
                        }
                    }
                } catch (_: Exception) {
                }
            }
            .setNegativeButton("Cancel", null)
        showStyledDialog(b)
    }

    // ---------------- v117: THEME + MENU ACTIONS ----------------
    private fun themeModeLabel(): String = when (themeMode) {
        "dark" -> "Dark"
        "light" -> "Light"
        "glass" -> "Glass"
        GlassUiHelper.THEME_SUPER_GLASS -> "Super Glass"
        GlassUiHelper.THEME_CLASSIC -> "Original (GitHub)"
        else -> "System"
    }

    private fun isDarkNow(): Boolean = when (themeMode) {
        "dark", "glass", GlassUiHelper.THEME_SUPER_GLASS, GlassUiHelper.THEME_CLASSIC -> true
        "light" -> false
        else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }

    private fun dialogTheme(): Int =
        if (isDarkNow()) android.R.style.Theme_DeviceDefault_Dialog_Alert
        else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert

    private fun trackDialog(dialog: android.app.Dialog) {
        val it = trackedDialogs.iterator()
        while (it.hasNext()) {
            if (it.next().get() == null) it.remove()
        }
        trackedDialogs.add(java.lang.ref.WeakReference(dialog))
    }

    private fun dismissAllOpenDialogs() {
        for (ref in trackedDialogs) {
            val dlg = ref.get() ?: continue
            try {
                if (dlg.isShowing) dlg.dismiss()
            } catch (_: Exception) {}
        }
        trackedDialogs.clear()
    }

    private fun showStyledDialog(builder: AlertDialog.Builder): AlertDialog {
        val dlg = GlassUiHelper.showGlassDialog(this, builder, themeMode, isDarkNow())
        trackDialog(dlg)
        return dlg
    }

    private fun createStyledDialog(builder: AlertDialog.Builder): AlertDialog {
        val dlg = builder.create()
        val styled = GlassUiHelper.attachGlassDialogBehavior(this, dlg, themeMode, isDarkNow())
        trackDialog(styled)
        return styled
    }

    private fun attachWebViewScrollBlurListener(target: WebView) {
        try {
            target.setOnScrollChangeListener { _, _, _, _, _ ->
                if (GlassUiHelper.isSuperGlass(themeMode) && !chromeHidden) {
                    topBarBlurView?.scheduleRefresh(16L)
                }
                if (GlassUiHelper.isSuperGlass(themeMode) && threeDotMenuOpen) {
                    threeDotMenuBlur?.scheduleRefresh(16L)
                }
            }
        } catch (_: Exception) {}
    }

    private fun updateChromeAppearance() {
        try {
            if (!::topChromeWrapper.isInitialized || !::topBarHost.isInitialized) return
            val dp = resources.displayMetrics.density
            val superGlass = GlassUiHelper.isSuperGlass(themeMode)

            val chromeLp = topChromeWrapper.layoutParams as? FrameLayout.LayoutParams
            if (chromeLp != null) {
                if (superGlass) {
                    val hMargin = (8f * dp).toInt()
                    val tMargin = (6f * dp).toInt()
                    if (chromeLp.leftMargin != hMargin || chromeLp.topMargin != tMargin) {
                        chromeLp.setMargins(hMargin, tMargin, hMargin, 0)
                        topChromeWrapper.layoutParams = chromeLp
                    }
                } else {
                    if (chromeLp.leftMargin != 0 || chromeLp.topMargin != 0 || chromeLp.rightMargin != 0) {
                        chromeLp.setMargins(0, 0, 0, 0)
                        topChromeWrapper.layoutParams = chromeLp
                    }
                }
            }

            if (superGlass) {
                val radiusPx = 22f * dp
                topBarHost.outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: android.graphics.Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
                    }
                }
                topBarHost.clipToOutline = true
                topBar.setBackgroundColor(Color.TRANSPARENT)
                urlBar.setBackgroundColor(Color.TRANSPARENT)
                topBarBlurView?.visibility = if (!chromeHidden && topBar.visibility == View.VISIBLE) View.VISIBLE else View.GONE
                topBarBlurView?.scheduleRefresh(20L)
            } else {
                topBarHost.clipToOutline = false
                topBarBlurView?.visibility = View.GONE
                topBar.setBackgroundColor(colBg)
                urlBar.setBackgroundColor(Color.TRANSPARENT)
            }

            if (::reloadIndicator.isInitialized) {
                reloadIndicator.setClassicMode(GlassUiHelper.isClassic(themeMode))
                reloadIndicator.setSuperGlassMode(superGlass)
                reloadIndicator.setThemeColors(isDarkNow())
            }
            updateIncognitoUi()
            syncAddressBarState()
            updateWebViewTopMargin()
        } catch (_: Exception) {}
    }

    private fun updateWebViewTopMargin() {
        try {
            if (!::webView.isInitialized || !::topChromeWrapper.isInitialized) return
            val lp = webView.layoutParams as? FrameLayout.LayoutParams ?: return
            val superGlass = GlassUiHelper.isSuperGlass(themeMode)
            val targetTop = if (chromeHidden || superGlass || topBar.visibility != View.VISIBLE) {
                0
            } else {
                topChromeWrapper.height.coerceAtLeast(0)
            }
            if (lp.topMargin != targetTop) {
                lp.topMargin = targetTop
                webView.layoutParams = lp
            }
            if (splitPreviewController.isOpen) {
                splitPreviewController.syncLayout()
            }
            pushTopInsetToAssetPage()
        } catch (_: Exception) {}
    }

    private fun pickTheme() {
        val opts = arrayOf(
            "Dark",
            "Light",
            "Glass (Frosted Effect)",
            "Super Glass (Real Blur)",
            "Original (GitHub)",
            "System (follow phone)"
        )
        val cur = when (themeMode) {
            "dark" -> 0
            "light" -> 1
            "glass" -> 2
            GlassUiHelper.THEME_SUPER_GLASS -> 3
            GlassUiHelper.THEME_CLASSIC -> 4
            else -> 5
        }
        val b = AlertDialog.Builder(this, dialogTheme())
            .setTitle("Theme")
            .setSingleChoiceItems(opts, cur) { d, which ->
                if (::webView.isInitialized) AppleMotion.hapticSelection(webView)
                themeMode = when (which) {
                    0 -> "dark"
                    1 -> "light"
                    2 -> "glass"
                    3 -> GlassUiHelper.THEME_SUPER_GLASS
                    4 -> GlassUiHelper.THEME_CLASSIC
                    else -> "system"
                }
                prefs.edit().putString("theme_mode", themeMode).commit()
                d?.dismiss()
                applyThemeInPlace(showToast = true)
            }
            .setNegativeButton("Close", null)
        showStyledDialog(b)
    }

    private fun applyThemeInPlace(showToast: Boolean = false) {
        AppleType.setSystemFontMode(themeMode == "system" || GlassUiHelper.isClassic(themeMode))
        val dark = isDarkNow()
        val pal = AppleDesignTokens.palette(this, themeMode, dark)
        colAccent = pal.accent
        colBg = pal.bgCanvas
        colSurface = pal.surfacePrimary
        colLine = pal.hairline
        colText = pal.textPrimary
        colDim = pal.textSecondary
        try { updateDocumentStartThemeHook() } catch (_: Exception) {}
        try { tellHomePageTheme() } catch (_: Exception) {}
        try { window.statusBarColor = if (GlassUiHelper.isSuperGlass(themeMode)) pal.bgCanvas else pal.surfacePrimary } catch (_: Exception) {}
        try { window.navigationBarColor = colBg } catch (_: Exception) {}
        try { rootLayout.setBackgroundColor(colBg) } catch (_: Exception) {}
        try { tabRow.setBackgroundColor(colBg) } catch (_: Exception) {}
        try {
            urlBar.setTextColor(colText)
            AppleType.apply(urlBar, AppleType.Role.CALLOUT)
        } catch (_: Exception) {}
        try { urlBar.setHintTextColor(colDim) } catch (_: Exception) {}
        try { menuBtn.setTextColor(colText) } catch (_: Exception) {}
        try {
            tabCountBtn.setTextColor(colText)
            AppleType.apply(tabCountBtn, AppleType.Role.CAPTION_1, bold = true, tabular = true)
        } catch (_: Exception) {}
        try {
            incognitoBadge?.let { AppleType.apply(it, AppleType.Role.CAPTION_2, bold = true) }
        } catch (_: Exception) {}
        try { homeBtn.setTextColor(colText) } catch (_: Exception) {}
        try { webView.setBackgroundColor(colBg) } catch (_: Exception) {}
        try { BrowserPrivacyExtras.applyWebDarkening(webView, dark, forceWebDarkEnabled) } catch (_: Exception) {}
        try {
            findInPageController.applyColors(pal.surfaceSecondary, colText, colDim)
        } catch (_: Exception) {}
        try {
            updateChromeAppearance()
            if (GlassUiHelper.isSuperGlass(themeMode) && ::topChromeWrapper.isInitialized && !AppleMotion.isReducedMotion(this)) {
                topChromeWrapper.alpha = 0.72f
                topChromeWrapper.translationY = -6f * resources.displayMetrics.density
                AppleMotion.springAlpha(topChromeWrapper, 1f, AppleMotion.SpringSpec.SNAPPY)
                AppleMotion.springTranslationY(topChromeWrapper, 0f, AppleMotion.SpringSpec.CRITICALLY_DAMPED)
            }
        } catch (_: Exception) {}
        try {
            if (undoBar?.visibility == View.VISIBLE) {
                val msg = undoLabelView?.text?.toString()
                if (!msg.isNullOrBlank()) presentUndoBar(msg)
            }
        } catch (_: Exception) {}
        try { renderTabs() } catch (_: Exception) {}
        try { splitPreviewController.applyTheme() } catch (_: Exception) {}
        try { articleTranslateController.applyTheme() } catch (_: Exception) {}
        if (showToast) {
            Toast.makeText(applicationContext, "Theme: " + themeModeLabel(), Toast.LENGTH_SHORT).show()
        }
    }

    private fun isInternalUrl(u: String?): Boolean = u == null || u.startsWith("file:")

    private fun copyCurrentLink() {
        try {
            val u = webView.url ?: return
            if (isInternalUrl(u)) {
                Toast.makeText(applicationContext, "Nothing to copy on this page", Toast.LENGTH_SHORT).show()
                return
            }
            val cm = getSystemService(android.content.ClipboardManager::class.java)
            cm?.setPrimaryClip(ClipData.newPlainText("URL", u))
            Toast.makeText(applicationContext, "Link copied", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {}
    }

    private fun shareCurrentLink() {
        try {
            val u = webView.url ?: return
            if (isInternalUrl(u)) {
                Toast.makeText(applicationContext, "Nothing to share on this page", Toast.LENGTH_SHORT).show()
                return
            }
            val paired = deviceConnectController.getPairedDevice()
            if (paired == null) {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"; putExtra(Intent.EXTRA_TEXT, u)
                }
                startActivity(Intent.createChooser(send, "Share link"))
                return
            }

            val pal = applePalette()
            val dp = resources.displayMetrics.density
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((18 * dp).toInt(), (10 * dp).toInt(), (18 * dp).toInt(), (14 * dp).toInt())
            }
            val urlPreview = TextView(this).apply {
                text = u
                AppleType.apply(this, AppleType.Role.FOOTNOTE)
                setTextColor(pal.textSecondary)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                setPadding((4 * dp).toInt(), 0, (4 * dp).toInt(), (12 * dp).toInt())
            }
            box.addView(urlPreview)

            var shareDlg: AlertDialog? = null
            val card = AppleUi.createGroupedCard(this, pal, 16f)
            card.addView(
                AppleUi.createDisclosureRow(
                    context = this,
                    palette = pal,
                    title = "Send to ${paired.name}",
                    subtitle = "Connected PC · ${paired.displayEndpoint}",
                    icon = AppleUi.symbolDrawable(this, "device", pal.teal, 20f),
                    iconBg = pal.teal
                ) {
                    shareDlg?.dismiss()
                    deviceConnectController.sendUrlToPc(u, pageTitle = webView.title)
                }
            )
            card.addView(AppleUi.createSeparator(this, pal, 66f))
            card.addView(
                AppleUi.createDisclosureRow(
                    context = this,
                    palette = pal,
                    title = "Share via Apps",
                    subtitle = "Open Android share sheet",
                    icon = AppleUi.symbolDrawable(this, "share", pal.accent, 20f),
                    iconBg = pal.accent
                ) {
                    shareDlg?.dismiss()
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"; putExtra(Intent.EXTRA_TEXT, u)
                    }
                    startActivity(Intent.createChooser(send, "Share link"))
                }
            )
            card.addView(AppleUi.createSeparator(this, pal, 66f))
            card.addView(
                AppleUi.createDisclosureRow(
                    context = this,
                    palette = pal,
                    title = "Copy Link",
                    subtitle = "Copy page URL to clipboard",
                    icon = AppleUi.symbolDrawable(this, "copy", pal.indigo, 20f),
                    iconBg = pal.indigo
                ) {
                    shareDlg?.dismiss()
                    copyCurrentLink()
                }
            )
            box.addView(card)

            shareDlg = showStyledDialog(
                AlertDialog.Builder(this, dialogTheme())
                    .setTitle("Share")
                    .setView(box)
                    .setNegativeButton("Cancel", null)
            )
        } catch (_: Exception) {}
    }

    private fun openInNewTab() {
        try { val u = webView.url ?: return; newTab(); if (!isInternalUrl(u)) loadInput(u) } catch (_: Exception) {}
    }

    private fun toggleDesktop() {
        try {
            val on = !isDesktopMode
            applyDeskMode(on)
            if (tabs.isNotEmpty()) tabs[activeTab.coerceIn(0, tabs.size - 1)].isDesktop = on
            webView.reload()
        } catch (_: Exception) {}
    }

    // v132: ONE terms page, and it lives in the app. Both the first run and
    // this menu item open the same bundled page - no internet, one source.
    private fun openTerms() {
        // loadInput() treats anything not http(s) as a search, so a file://
        // address fell through to Google and the terms page was never
        // reachable. Load the bundled page directly, as the first run does.
        try { webView.loadUrl(termsUrl) } catch (_: Exception) {}
    }

    private fun applyResolvedTrackPalette(gen: Long, key: String, palette: VisualizerColorPalette) {
        runOnUiThread {
            if (paletteLoadGen.get() != gen) return@runOnUiThread
            currentTrackPaletteKey = key
            currentTrackPalette = palette
            diskVisualizerOverlay?.setTrackPalette(palette)
        }
    }

    private fun refreshTrackPaletteFromSource(sourceUrl: String, mseActive: Boolean = false) {
        val key = "src:$sourceUrl"
        if (key == currentTrackPaletteKey && currentTrackPalette != null) return
        val gen = paletteLoadGen.incrementAndGet()
        if (mseActive) {
            val pal = TrackPaletteExtractor.paletteFromMetadata(
                title = lastMediaTitle.ifBlank { musicNotifTitle },
                artist = null,
                album = null,
                genre = null,
                fallbackKey = sourceUrl
            )
            applyResolvedTrackPalette(gen, key, pal)
            return
        }
        val headers: Map<String, String>? = if (sourceUrl.startsWith("http")) {
            HashMap<String, String>().apply {
                val cookies = runCatching { CookieManager.getInstance().getCookie(sourceUrl) }.getOrNull()
                if (!cookies.isNullOrEmpty()) put("Cookie", cookies)
                put("User-Agent", if (isDesktopMode) desktopUserAgent else defaultUserAgent)
            }
        } else null
        val fallbackName = lastMediaTitle.takeIf { it.isNotBlank() }
        Thread {
            val pal = TrackPaletteExtractor.extractFromSource(
                context = applicationContext,
                url = sourceUrl,
                headers = headers,
                fallbackTitle = fallbackName
            )
            applyResolvedTrackPalette(gen, key, pal)
        }.start()
    }

    private fun refreshTrackPaletteFromWebMetadata(
        title: String?,
        artist: String?,
        album: String?,
        artworkUrl: String?
    ) {
        val key = "web:${title.orEmpty()}|${artist.orEmpty()}|${album.orEmpty()}|${artworkUrl.orEmpty()}"
        if (key == currentTrackPaletteKey && currentTrackPalette != null) return
        if (title.isNullOrBlank() && artist.isNullOrBlank() && album.isNullOrBlank() && artworkUrl.isNullOrBlank()) return
        val gen = paletteLoadGen.incrementAndGet()
        Thread {
            val pal = TrackPaletteExtractor.extractFromWebMetadata(title, artist, album, artworkUrl)
            applyResolvedTrackPalette(gen, key, pal)
        }.start()
    }

    private fun isLocalMusicSessionActive(): Boolean =
        LocalMusicPlayerHelper.isLocalPlayerActive(musicDecoding, autoTakeoverActive, activeDecodedUri)

    private fun buildLocalMusicStateJson(): String = LocalMusicPlayerHelper.buildStateJson(
        active = isLocalMusicSessionActive(),
        playing = musicPlaying && !musicDecoderPaused,
        title = localMusicTitle.ifBlank { currentNotificationTitle() },
        posMs = musicPosMs,
        durMs = musicDurMs,
        speed = musicPlaybackSpeed
    )

    private fun pushLocalMusicStateToHomePage() {
        val emit = Runnable {
            try {
                if (!::webView.isInitialized) return@Runnable
                val url = webView.url ?: return@Runnable
                if (!url.startsWith("file:///android_asset/home.html")) return@Runnable
                webView.evaluateJavascript(
                    "try{if(window.phSetLocalMusicState)phSetLocalMusicState(${buildLocalMusicStateJson()});}catch(e){}",
                    null
                )
            } catch (_: Exception) {}
        }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            emit.run()
        } else {
            runOnUiThread(emit)
        }
    }

    private fun resolveQuickLocalFileName(uriStr: String): String? {
        return try {
            val uri = Uri.parse(uriStr)
            if (uri.scheme == "content") {
                contentResolver.query(
                    uri,
                    arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) return cursor.getString(idx)
                    }
                }
            }
            uri.lastPathSegment
        } catch (_: Exception) {
            null
        }
    }

    private data class LocalTrackMeta(val title: String, val durationMs: Long)

    private fun resolveLocalMetadata(uriStr: String, quickFileName: String?): LocalTrackMeta {
        val retriever = android.media.MediaMetadataRetriever()
        var pfd: ParcelFileDescriptor? = null
        var metaTitle: String? = null
        var metaArtist: String? = null
        var metaDurationMs = 0L
        try {
            val uri = Uri.parse(uriStr)
            if (uri.scheme == "content" || uri.scheme == "file") {
                pfd = runCatching { contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
            }
            if (pfd != null) {
                retriever.setDataSource(pfd.fileDescriptor)
            } else {
                retriever.setDataSource(this@MainActivity, uri)
            }
            metaTitle = runCatching {
                retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE)
            }.getOrNull()
            metaArtist = runCatching {
                retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?: retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
            }.getOrNull()
            metaDurationMs = runCatching {
                retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
            }.getOrDefault(0L).coerceAtLeast(0L)
        } catch (_: Exception) {
        } finally {
            try { retriever.release() } catch (_: Exception) {}
            try { pfd?.close() } catch (_: Exception) {}
        }
        return LocalTrackMeta(
            title = LocalMusicPlayerHelper.formatTrackDisplayName(metaTitle, metaArtist, quickFileName, uriStr),
            durationMs = metaDurationMs
        )
    }

    private fun seekLocalMusicTo(targetMs: Long) {
        if (!isLocalMusicSessionActive() || activeDecodedUri.isBlank()) return
        val clamped = LocalMusicPlayerHelper.clampSeekTargetMs(targetMs, musicDurMs)
        if (musicDecoderPaused || !musicPlaying) {
            musicPosMs = clamped
            lastMediaPosMs = clamped
            pausedSeekPendingMs = clamped
            if (isAppInForeground) {
                updateFgMediaSessionState()
            } else {
                PlaybackService.instance?.updatePlaybackState(
                    playing = false,
                    posMs = clamped,
                    durMs = musicDurMs,
                    title = currentNotificationTitle()
                )
            }
            pushLocalMusicStateToHomePage()
        } else {
            pausedSeekPendingMs = -1L
            musicPlay(activeDecodedUri, startMs = clamped)
        }
    }

    private fun cycleLocalMusicSpeedFromHome() {
        musicPlaybackSpeed = MusicExtrasHelper.nextSpeed(musicPlaybackSpeed)
        prefs.edit().putFloat("music_playback_speed", musicPlaybackSpeed).apply()
        MusicExtrasHelper.applySpeedToAudioTrack(musicTrack, musicPlaybackSpeed)
        MusicExtrasHelper.applySpeedToWebMedia(webView, musicPlaybackSpeed)
        pushLocalMusicStateToHomePage()
    }

    private fun openLocalMusicVisualizerFromHome() {
        val uriStr = activeDecodedUri.ifBlank { currentMusicUri }
        if (LocalMusicPlayerHelper.isLocalMusicUri(uriStr)) {
            showDiskVisualizerOverlay(Uri.parse(uriStr))
        } else {
            showVisualizationMenu(fromMenu = false)
        }
    }

    // ---------------- v101: MUSIC MODE, OUR OWN DECODER ----------------
    // Decodes audio straight to 16-bit PCM into BeatAnalyzer + AudioTrack.
    private fun musicPlay(
        url: String,
        startMs: Long = 0L,
        pausePage: Boolean = false,
        isAutoTakeover: Boolean = false,
        takeoverOriginalUrl: String = url,
        mseSource: StreamingMediaDataSource? = null
    ) {
        val isLocalFile = !isAutoTakeover && mseSource == null && LocalMusicPlayerHelper.isLocalMusicUri(url)
        val sameLocalTrack = isLocalFile && activeDecodedUri == url && localMusicTitle.isNotBlank()
        musicStop(
            unmuteTakeover = !isAutoTakeover,
            keepMseSource = mseSource,
            clearLocalSession = !sameLocalTrack
        )
        beatAnalyzer = null
        autoTakeoverActive = isAutoTakeover
        autoTakeoverSourceUrl = if (isAutoTakeover) takeoverOriginalUrl else ""
        var quickLocalName: String? = null
        if (isLocalFile) {
            activeDecodedUri = url
            pausedSeekPendingMs = -1L
            if (!sameLocalTrack) {
                quickLocalName = resolveQuickLocalFileName(url)
                val fallbackTitle = LocalMusicPlayerHelper.formatTrackDisplayName(
                    metadataTitle = null,
                    metadataArtist = null,
                    fileName = quickLocalName,
                    uriString = url
                )
                localMusicTitle = fallbackTitle
                lastMediaTitle = fallbackTitle
                musicNotifTitle = fallbackTitle
            }
        } else {
            activeDecodedUri = ""
            localMusicTitle = ""
            pausedSeekPendingMs = -1L
        }
        val initWallMs = SystemClock.uptimeMillis()
        val job = MusicJob()
        musicJob = job
        musicDecoderPaused = false
        musicDecoding = true
        musicPlaying = true
        mediaPlaying = true
        musicStartMs = startMs
        musicPosMs = startMs
        lastMediaPosMs = startMs
        updateEdgeGlow()
        syncPlaybackService()
        startMusicPositionReporter()
        refreshTrackPaletteFromSource(takeoverOriginalUrl.ifBlank { url }, mseActive = (mseSource != null))
        if (isLocalFile) {
            pushLocalMusicStateToHomePage()
        }
        val t = Thread {
            var extractor: MediaExtractor? = null
            var pfd: ParcelFileDescriptor? = null
            var codec: MediaCodec? = null
            var track: AudioTrack? = null
            var firstWrite = true
            try {
                val ex = MediaExtractor()
                if (mseSource != null) {
                    ex.setDataSource(mseSource)
                } else if (url.startsWith("http")) {
                    val headers = HashMap<String, String>()
                    val cookies = CookieManager.getInstance().getCookie(url)
                    if (!cookies.isNullOrEmpty()) {
                        headers["Cookie"] = cookies
                    }
                    headers["User-Agent"] = if (isDesktopMode) desktopUserAgent else defaultUserAgent
                    val ref = try { webView.url } catch (_: Exception) { null }
                    if (!ref.isNullOrEmpty()) {
                        headers["Referer"] = ref
                    }
                    ex.setDataSource(this@MainActivity, Uri.parse(url), headers)
                } else {
                    val uri = Uri.parse(url)
                    if (uri.scheme == "content" || uri.scheme == "file") {
                        try {
                            val openPfd = contentResolver.openFileDescriptor(uri, "r")
                            if (openPfd != null) {
                                pfd = openPfd
                                ex.setDataSource(openPfd.fileDescriptor)
                            } else {
                                ex.setDataSource(this@MainActivity, uri, null)
                            }
                        } catch (_: Exception) {
                            ex.setDataSource(this@MainActivity, uri, null)
                        }
                    } else {
                        ex.setDataSource(this@MainActivity, uri, null)
                    }
                }
                extractor = ex
                var idx = -1
                var fmt: MediaFormat? = null
                var i = 0
                while (i < ex.trackCount) {
                    val f = ex.getTrackFormat(i)
                    val m = f.getString(MediaFormat.KEY_MIME)
                    if (m != null && m.startsWith("audio/")) {
                        idx = i
                        fmt = f
                        break
                    }
                    i++
                }
                if (idx < 0 || fmt == null) throw IllegalStateException("no audio track")
                ex.selectTrack(idx)

                // Seek to sync frame at or before the requested start position
                val startUs = startMs * 1000L
                if (startUs > 0L) {
                    ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                }

                val mime = fmt.getString(MediaFormat.KEY_MIME)
                    ?: throw IllegalStateException("no mime")
                val c = MediaCodec.createDecoderByType(mime)
                codec = c
                c.configure(fmt, null, null, 0)
                c.start()
                val sr = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE))
                    fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
                musicSampleRate = sr
                try {
                    if (fmt.containsKey(MediaFormat.KEY_DURATION))
                        musicDurMs = fmt.getLong(MediaFormat.KEY_DURATION) / 1000L
                } catch (_: Exception) {}
                if (isLocalFile && !job.cancelled) {
                    val meta = if (sameLocalTrack && musicDurMs > 0L) {
                        LocalTrackMeta(localMusicTitle, musicDurMs)
                    } else {
                        resolveLocalMetadata(url, quickLocalName)
                    }
                    if (musicDurMs <= 0L && meta.durationMs > 0L) {
                        musicDurMs = meta.durationMs
                    }
                    runOnUiThread {
                        if (musicJob === job) {
                            if (!sameLocalTrack && meta.title.isNotBlank()) {
                                localMusicTitle = meta.title
                                lastMediaTitle = meta.title
                                musicNotifTitle = meta.title
                            }
                            lastMediaDurMs = musicDurMs
                            pushLocalMusicStateToHomePage()
                            if (isAppInForeground) {
                                postForegroundNotification()
                            } else {
                                PlaybackService.instance?.updatePlaybackState(
                                    isAnyMusicPlaying(), musicPosMs, musicDurMs, currentNotificationTitle()
                                )
                            }
                        }
                    }
                }
                val ch = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT))
                    fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
                val mask = if (ch >= 2) AudioFormat.CHANNEL_OUT_STEREO
                    else AudioFormat.CHANNEL_OUT_MONO
                val bytesPerFrame = ch * 2 // 16-bit PCM = 2 bytes per channel
                // WIRE A: one timeline per playback. channels matters -
                // getPlaybackHeadPosition() counts frames, so the timeline
                // must count frames too, or every beat is out by the
                // channel count.
                val ba = BeatAnalyzer().also { it.reset(sr) }
                beatAnalyzer = ba

                val minBuf = AudioTrack.getMinBufferSize(
                    sr, mask, AudioFormat.ENCODING_PCM_16BIT
                )
                val at = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sr)
                            .setChannelMask(mask)
                            .build()
                    )
                    .setBufferSizeInBytes(if (minBuf > 0) minBuf * 2 else 65536)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                track = at
                at.play()
                MusicExtrasHelper.applySpeedToAudioTrack(at, musicPlaybackSpeed)
                musicTrack = at

                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                var targetStartUs = startUs
                while (!outputDone && !job.cancelled) {
                    if (!inputDone) {
                        val inIx = c.dequeueInputBuffer(10000)
                        if (inIx >= 0) {
                            val ib = c.getInputBuffer(inIx)
                            val sz = if (ib != null) ex.readSampleData(ib, 0) else -1
                            if (sz < 0) {
                                c.queueInputBuffer(
                                    inIx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                c.queueInputBuffer(inIx, 0, sz, ex.sampleTime, 0)
                                ex.advance()
                            }
                        }
                    }
                    val outIx = c.dequeueOutputBuffer(info, 10000)
                    if (outIx >= 0) {
                        if (info.size > 0 && job.cancelled) {
                            c.releaseOutputBuffer(outIx, false)
                            outputDone = true
                            continue
                        }
                        if (info.size > 0) {
                            val ob = c.getOutputBuffer(outIx)
                            if (ob != null) {
                                ob.position(info.offset)
                                ob.limit(info.offset + info.size)
                                val bytes = ByteArray(info.size)
                                ob.get(bytes)

                                if (firstWrite && isAutoTakeover && targetStartUs == startUs) {
                                    val elapsedSetupUs = ((SystemClock.uptimeMillis() - initWallMs) * 1000L)
                                        .coerceIn(0L, 4_000_000L)
                                    targetStartUs = startUs + elapsedSetupUs
                                }

                                // Frame alignment: calculate if this buffer is before targetStartUs (pre-roll)
                                val bufferDurationUs = if (sr > 0 && bytesPerFrame > 0) {
                                    ((info.size / bytesPerFrame).toLong() * 1_000_000L) / sr
                                } else 0L

                                val writeOffset: Int
                                val writeLength: Int

                                if (targetStartUs > 0L && firstWrite && (info.presentationTimeUs + bufferDurationUs < targetStartUs)) {
                                    writeOffset = 0
                                    writeLength = 0
                                } else if (targetStartUs > 0L && firstWrite && info.presentationTimeUs < targetStartUs) {
                                    val skipUs = targetStartUs - info.presentationTimeUs
                                    val skipFrames = (skipUs * sr / 1_000_000L).toInt()
                                    val skipBytes = (skipFrames * bytesPerFrame).coerceIn(0, info.size)
                                    val alignedSkip = (skipBytes / bytesPerFrame) * bytesPerFrame
                                    writeOffset = alignedSkip
                                    writeLength = info.size - alignedSkip
                                } else {
                                    writeOffset = 0
                                    writeLength = info.size
                                }

                                if (writeLength > 0) {
                                    var wrote = 0
                                    var spin = 0
                                    while (wrote < writeLength && !job.cancelled && spin < 400) {
                                        val n = at.write(
                                            bytes, writeOffset + wrote, writeLength - wrote,
                                            AudioTrack.WRITE_NON_BLOCKING
                                        )
                                        if (n > 0) {
                                            ba.feed(bytes, writeOffset + wrote, n, ch)
                                            wrote += n
                                            spin = 0
                                        } else {
                                            spin++
                                            try { Thread.sleep(5) } catch (_: Exception) {}
                                        }
                                    }
                                    if (firstWrite) {
                                        firstWrite = false
                                        if (isAutoTakeover) {
                                            musicStartMs = targetStartUs / 1000L
                                            runOnUiThread { mutePageTakeoverElement(takeoverOriginalUrl) }
                                        } else if (pausePage) {
                                            runOnUiThread { pausePageElement() }
                                        }
                                    }
                                }
                            }
                        }
                        c.releaseOutputBuffer(outIx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0)
                            outputDone = true
                    }
                }
            } catch (_: Throwable) {
                if (isAutoTakeover) {
                    if (takeoverOriginalUrl.isNotEmpty() && failedTakeoverUrls.size < 256) {
                        failedTakeoverUrls.add(takeoverOriginalUrl)
                    }
                    runOnUiThread {
                        unmutePageTakeoverElement(markFailed = true)
                    }
                } else {
                    if (pausePage) {
                        runOnUiThread { resumePageElement() }
                    }
                    runOnUiThread {
                        Toast.makeText(
                            applicationContext,
                            "Could not play that link - the page has been left alone",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            } finally {
                if (!isAutoTakeover && pausePage && firstWrite) {
                    runOnUiThread { resumePageElement() }
                }
                val mine = (musicJob === job)
                try { codec?.stop() } catch (_: Throwable) {}
                try { codec?.release() } catch (_: Throwable) {}
                try { extractor?.release() } catch (_: Throwable) {}
                try { mseSource?.close() } catch (_: Throwable) {}
                if (activeMseDataSource === mseSource && mseSource != null) {
                    activeMseDataSource = null
                    activeMseStreamId = 0
                }
                try { pfd?.close() } catch (_: Throwable) {}
                try { track?.stop() } catch (_: Throwable) {}
                try { track?.release() } catch (_: Throwable) {}
                if (musicTrack === track) musicTrack = null
                if (mine) {
                    musicJob = null
                    musicDecoding = false
                    musicAmp = 0f
                    val wasTakeover = autoTakeoverActive
                    autoTakeoverActive = false
                    autoTakeoverSourceUrl = ""
                    activeDecodedUri = ""
                    localMusicTitle = ""
                    pausedSeekPendingMs = -1L
                    musicPosMs = 0L
                    musicDurMs = 0L
                    runOnUiThread {
                        if (wasTakeover) {
                            unmutePageTakeoverElement(markFailed = false)
                        }
                        if (musicJob == null) {
                            musicPlaying = false
                            updateEdgeGlow()
                            syncPlaybackService()
                            pushLocalMusicStateToHomePage()
                        }
                    }
                }
            }
        }
        decoderThread = t
        t.start()
    }

    private fun closeRamBlobStaging(deleteFile: Boolean = false) {
        try { ramBlobStream?.close() } catch (_: Exception) {}
        ramBlobStream = null
        if (deleteFile) {
            try { ramBlobTempFile?.delete() } catch (_: Exception) {}
            ramBlobTempFile = null
        }
    }

    private fun maybeTakeoverStreamingAudio() {
        val nowMs = SystemClock.uptimeMillis()
        if (takeoverCheckBusy || musicDecoding || (nowMs - lastTakeoverAttemptMs) < 2500L) return
        val activeUrl = currentWebUrl ?: return
        if (!activeUrl.startsWith("http://") && !activeUrl.startsWith("https://")) return
        lastTakeoverAttemptMs = nowMs
        takeoverCheckBusy = true
        probeCurrentMediaUrl { mediaUrl, currentTimeSec, isRamBlob ->
            if (!isAppInForeground || !musicAnimEnabled || musicDecoding) {
                takeoverCheckBusy = false
                return@probeCurrentMediaUrl
            }
            if (mediaUrl == null || failedTakeoverUrls.contains(mediaUrl)) {
                takeoverCheckBusy = false
                return@probeCurrentMediaUrl
            }
            if (isRamBlob) {
                // JS streams the RAM Blob into AndroidAudioTap and launches musicPlay on finish
                return@probeCurrentMediaUrl
            }
            takeoverCheckBusy = false
            val startMs = (currentTimeSec * 1000.0).toLong().coerceAtLeast(0L)
            musicPlay(
                url = mediaUrl,
                startMs = startMs,
                pausePage = false,
                isAutoTakeover = true,
                takeoverOriginalUrl = mediaUrl
            )
        }
    }

    private fun mutePageTakeoverElement(takeoverUrl: String) {
        try {
            val quotedUrl = org.json.JSONObject.quote(takeoverUrl)
            webView.evaluateJavascript(
                "(function(){try{" +
                    "var el=window.__pulseTakeoverElement;" +
                    "if(!el)return;" +
                    "if(!el.__phTakeoverMuted){el.__phOrigMuted=!!el.muted;}" +
                    "el.muted=true;" +
                    "el.__phTakeoverMuted=true;" +
                    "window.__pulseTakeoverMuted=true;" +
                    "window.__pulseTakeoverUrl=$quotedUrl;" +
                    "if(!el.__phTakeoverWired){" +
                    "  el.__phTakeoverWired=true;" +
                    "  function notify(t){try{if(window.__pulseTakeoverMuted&&el===window.__pulseTakeoverElement&&window.AndroidAudioTap&&AndroidAudioTap.onTakeoverPageEvent){AndroidAudioTap.onTakeoverPageEvent(t,el.currentSrc||el.src||'',el.currentTime||0);}}catch(_){}}" +
                    "  el.addEventListener('pause',function(){if(!el.ended)notify('pause');});" +
                    "  el.addEventListener('play',function(){notify('play');});" +
                    "  el.addEventListener('seeked',function(){notify('seek');});" +
                    "  el.addEventListener('ended',function(){notify('ended');});" +
                    "  el.addEventListener('emptied',function(){notify('changed');});" +
                    "}" +
                    "}catch(_){}})()",
                null
            )
        } catch (_: Exception) {}
    }

    private fun unmutePageTakeoverElement(markFailed: Boolean = false) {
        try {
            val failFlag = if (markFailed) "true" else "false"
            webView.evaluateJavascript(
                "(function(){try{" +
                    "var el=window.__pulseTakeoverElement;" +
                    "if(el){" +
                    "  if(el.__phTakeoverMuted){try{el.muted=!!el.__phOrigMuted;}catch(_){}}" +
                    "  el.__phTakeoverMuted=false;" +
                    "  if($failFlag){el.__phTakeoverFailed=true;}" +
                    "}" +
                    "window.__pulseTakeoverMuted=false;" +
                    "window.__pulseTakeoverUrl='';" +
                    "}catch(_){}})()",
                null
            )
        } catch (_: Exception) {}
    }

    // ---------------- v102: THE MUSIC ON THIS PAGE ----------------
    // Reads the URL and timestamp of whatever the page is playing (audio only - a video is ignored).
    // Supports progressive HTTP(S) audio streams and browser-RAM Blob URLs (skipping MSE/EME).
    private fun probeCurrentMediaUrl(cb: (String?, Double, Boolean) -> Unit) {
        try {
            webView.evaluateJavascript(
                "(function(){try{" +
                    "function checkEl(e){" +
                    "  if(e.__phTakeoverFailed||e.__phMseStream)return null;" +
                    "  var isAudioTag=(e.tagName&&e.tagName.toLowerCase()==='audio');" +
                    "  var isMusic=isAudioTag||((e.videoWidth||0)===0||(e.videoHeight||0)===0);" +
                    "  if(!isMusic)return null;" +
                    "  if(e.mediaKeys)return null;" +
                    "  if(isFinite(e.duration)&&e.duration>0&&e.duration<10.0)return null;" +
                    "  var s=e.currentSrc||e.src||'';" +
                    "  if(!s&&e.querySelector){var sc=e.querySelector('source');if(sc)s=sc.src||'';}" +
                    "  if(!s)return null;" +
                    "  var low=s.toLowerCase();" +
                    "  if(low.indexOf('.m3u8')>=0||low.indexOf('.mpd')>=0||low.indexOf('mediastream:')===0)return null;" +
                    "  if(s.indexOf('http')===0)return {el:e,url:s,time:e.currentTime||0,blob:false};" +
                    "  if(s.indexOf('blob:')===0)return {el:e,url:s,time:e.currentTime||0,blob:true};" +
                    "  return null;" +
                    "}" +
                    "var m=[];var seen=new Set();" +
                    "function addEl(el){if(el&&!seen.has(el)){seen.add(el);m.push(el);}}" +
                    "function scan(root){try{var list=root.querySelectorAll('video,audio');for(var i=0;i<list.length;i++)addEl(list[i]);}catch(_){}}" +
                    "scan(document);" +
                    "if(Array.isArray(window.__phShadowRoots)){for(var s=0;s<window.__phShadowRoots.length;s++)scan(window.__phShadowRoots[s]);}" +
                    "if(Array.isArray(window.__phMediaEls)){for(var k=0;k<window.__phMediaEls.length;k++)addEl(window.__phMediaEls[k]);}" +
                    "try{var frames=document.querySelectorAll('iframe');for(var f=0;f<frames.length;f++){try{var cdoc=frames[f].contentDocument||frames[f].contentWindow.document;if(cdoc)scan(cdoc);}catch(_){}}}catch(_){}" +
                    "var found=null;" +
                    "for(var i=0;i<m.length;i++){" +
                    "  var e=m[i];" +
                    "  if(!e.paused&&!e.ended&&!e.muted){" +
                    "    var res=checkEl(e);" +
                    "    if(res){found=res;break;}" +
                    "  }" +
                    "}" +
                    "if(!found)return 'NONE|0';" +
                    "window.__pulseTakeoverElement=found.el;" +
                    "if(!found.blob){return 'HTTP|'+found.url+'|'+found.time;}" +
                    "if(window.AndroidAudioTap&&AndroidAudioTap.beginMseTakeover&&window.__phMediaSources&&window.__phMediaSources.has(found.url)){" +
                    "  var ms=window.__phMediaSources.get(found.url);" +
                    "  var sbs=(ms&&ms.__phSourceBuffers)?ms.__phSourceBuffers:[];" +
                    "  var audioSb=null;" +
                    "  for(var bi=0;bi<sbs.length;bi++){" +
                    "    var sb=sbs[bi];" +
                    "    if(sb&&sb.__phChunks&&sb.__phChunks.length>0&&(!sb.__phMime||sb.__phMime.indexOf('video/')!==0)){" +
                    "      if(sb.__phMime&&sb.__phMime.indexOf('audio/')===0){audioSb=sb;break;}" +
                    "      if(!audioSb)audioSb=sb;" +
                    "    }" +
                    "  }" +
                    "  if(!audioSb)return 'NONE|0';" +
                    "  var mSid=AndroidAudioTap.beginMseTakeover(found.url,audioSb.__phMime||'audio/mp4');" +
                    "  if(mSid<0)return 'NONE|0';" +
                    "  audioSb.__phStreamingId=mSid;" +
                    "  for(var ci=0;ci<audioSb.__phChunks.length;ci++){" +
                    "    var chU8=audioSb.__phChunks[ci];" +
                    "    var step=24576;" +
                    "    for(var off=0;off<chU8.length;off+=step){" +
                    "      var slice=chU8.subarray(off,Math.min(chU8.length,off+step));" +
                    "      var bin='';" +
                    "      for(var j=0;j<slice.length;j++)bin+=String.fromCharCode(slice[j]);" +
                    "      AndroidAudioTap.pushMseChunk(mSid,btoa(bin));" +
                    "    }" +
                    "  }" +
                    "  AndroidAudioTap.startMseTakeover(mSid,found.url,found.time||0);" +
                    "  if(ms.readyState==='ended'&&AndroidAudioTap.finishMseStream){AndroidAudioTap.finishMseStream(mSid);}" +
                    "  return 'MSE|'+found.url+'|'+found.time;" +
                    "}" +
                    "if(window.AndroidAudioTap&&AndroidAudioTap.beginRamBlobTakeover){" +
                    "  var bUrl=found.url; var startT=found.time; var targetEl=found.el;" +
                    "  var regBlob=(window.__blobRegistry&&window.__blobRegistry.get(bUrl))||null;" +
                    "  if(!regBlob&&window.__blobRegistry){try{regBlob=window.__blobRegistry.get(new URL(bUrl).pathname)||null;}catch(_){}}" +
                    "  (regBlob?Promise.resolve(regBlob):fetch(bUrl).then(function(r){return r.blob();})).then(function(blob){" +
                    "    if(!blob||blob.size<16384||blob.size>48000000){" +
                    "      targetEl.__phMseStream=true;" +
                    "      AndroidAudioTap.markRamBlobMseOrFailed(bUrl);" +
                    "      return;" +
                    "    }" +
                    "    var sid=AndroidAudioTap.beginRamBlobTakeover(bUrl,blob.type||'audio/mpeg');" +
                    "    if(sid<0){AndroidAudioTap.markRamBlobMseOrFailed(bUrl);return;}" +
                    "    var reader=blob.stream?blob.stream().getReader():null;" +
                    "    function pushBuf(u8){" +
                    "      var step=24576;" +
                    "      for(var off=0;off<u8.length;off+=step){" +
                    "        var slice=u8.subarray(off,Math.min(u8.length,off+step));" +
                    "        var bin='';" +
                    "        for(var j=0;j<slice.length;j++)bin+=String.fromCharCode(slice[j]);" +
                    "        AndroidAudioTap.pushRamBlobChunk(sid,btoa(bin));" +
                    "      }" +
                    "    }" +
                    "    if(reader){" +
                    "      function pumpRead(){reader.read().then(function(res){" +
                    "        if(res.done){AndroidAudioTap.finishRamBlobTakeover(sid,bUrl,targetEl.currentTime||startT);return;}" +
                    "        if(res.value)pushBuf(res.value);" +
                    "        pumpRead();" +
                    "      }).catch(function(){targetEl.__phMseStream=true;AndroidAudioTap.markRamBlobMseOrFailed(bUrl);});}" +
                    "      pumpRead();" +
                    "    }else{" +
                    "      blob.arrayBuffer().then(function(ab){" +
                    "        pushBuf(new Uint8Array(ab));" +
                    "        AndroidAudioTap.finishRamBlobTakeover(sid,bUrl,targetEl.currentTime||startT);" +
                    "      }).catch(function(){targetEl.__phMseStream=true;AndroidAudioTap.markRamBlobMseOrFailed(bUrl);});" +
                    "    }" +
                    "  }).catch(function(){" +
                    "    targetEl.__phMseStream=true;" +
                    "    AndroidAudioTap.markRamBlobMseOrFailed(bUrl);" +
                    "  });" +
                    "  return 'BLOB|'+found.url+'|'+found.time;" +
                    "}" +
                    "return 'NONE|0';" +
                    "}catch(e){return 'NONE|0';}})()"
            ) { v ->
                val raw = v?.replace("\"", "")?.trim() ?: "NONE|0"
                if (raw.startsWith("HTTP|")) {
                    val rest = raw.substring(5)
                    val cut = rest.lastIndexOf('|')
                    val urlPart = if (cut > 0) rest.substring(0, cut) else ""
                    val posPart = if (cut > 0) rest.substring(cut + 1) else "0"
                    cb(urlPart.takeIf { it.startsWith("http") }, posPart.toDoubleOrNull() ?: 0.0, false)
                } else if (raw.startsWith("BLOB|") || raw.startsWith("MSE|")) {
                    val prefixLen = if (raw.startsWith("MSE|")) 4 else 5
                    val rest = raw.substring(prefixLen)
                    val cut = rest.lastIndexOf('|')
                    val urlPart = if (cut > 0) rest.substring(0, cut) else ""
                    val posPart = if (cut > 0) rest.substring(cut + 1) else "0"
                    cb(urlPart.takeIf { it.startsWith("blob:") }, posPart.toDoubleOrNull() ?: 0.0, true)
                } else {
                    cb(null, 0.0, false)
                }
            }
        } catch (_: Exception) {
            cb(null, 0.0, false)
        }
    }

    // If our copy fails or takeover stops, resume page media safely without being blocked by autoplay policy.
    private fun resumePageElement() {
        try {
            webView.settings.mediaPlaybackRequiresUserGesture = false
            webView.evaluateJavascript(
                "(function(){try{" +
                    "if(window.__pulseTakeoverElement){try{window.__pulseTakeoverElement.muted=false;window.__pulseTakeoverElement.play();}catch(_){}}" +
                    "var m=document.querySelectorAll('video,audio');" +
                    "for(var i=0;i<m.length;i++){try{m[i].play();}catch(_){}}" +
                    "}catch(_){}})()",
                null
            )
        } catch (_: Exception) {}
    }

    // Stop the page's own player so our copy is not heard twice.
    private fun pausePageElement() {
        try {
            webView.evaluateJavascript(
                "(function(){try{" +
                    "if(window.__pulseTakeoverElement){try{window.__pulseTakeoverElement.pause();}catch(_){}}" +
                    "var m=document.querySelectorAll('video,audio');" +
                    "for(var i=0;i<m.length;i++){try{m[i].pause();}catch(_){}}" +
                    "}catch(_){}})()",
                null
            )
        } catch (_: Exception) {}
    }

    // v145: report the decoder's real position to the notification, once a
    // second. Worked out from how many frames the audio track has actually
    // played, plus the point it started from.
    private fun startMusicPositionReporter() {
        try { musicPosThread?.interrupt() } catch (_: Exception) {}
        val t = Thread {
            while (musicPlaying && musicDecoding) {
                try {
                    val activeTrack = musicTrack
                    if (activeTrack != null) {
                        val head = try { activeTrack.playbackHeadPosition } catch (_: Exception) { 0 }
                        val sr = musicSampleRate.coerceAtLeast(1)
                        val computedPos = musicStartMs + (head.toLong().coerceAtLeast(0L) * 1000L / sr)
                        val dur = musicDurMs
                        musicPosMs = if (dur > 0L) computedPos.coerceAtMost(dur) else computedPos
                    }
                    runOnUiThread {
                        try {
                            lastMediaPosMs = musicPosMs
                            lastMediaDurMs = musicDurMs
                            if (isAppInForeground) {
                                updateFgMediaSessionState()
                                if (isLocalMusicSessionActive()) {
                                    pushLocalMusicStateToHomePage()
                                }
                            } else {
                                PlaybackService.instance?.updatePlaybackState(
                                    true, musicPosMs, musicDurMs, currentNotificationTitle()
                                )
                            }
                        } catch (_: Exception) {}
                    }
                } catch (_: Exception) {}
                try { Thread.sleep(1000) } catch (_: InterruptedException) { break }
            }
        }
        musicPosThread = t
        t.start()
    }

    private fun musicStop(
        unmuteTakeover: Boolean = true,
        keepMseSource: StreamingMediaDataSource? = null,
        clearLocalSession: Boolean = true
    ) {
        musicJob?.cancelled = true
        musicJob = null
        try { decoderThread?.interrupt() } catch (_: Exception) {}
        val hadTakeover = autoTakeoverActive
        autoTakeoverActive = false
        autoTakeoverSourceUrl = ""
        closeRamBlobStaging(deleteFile = unmuteTakeover)
        if (activeMseDataSource != null && activeMseDataSource !== keepMseSource) {
            try { activeMseDataSource?.close() } catch (_: Exception) {}
            activeMseDataSource = null
            activeMseStreamId = 0
        }
        if (unmuteTakeover && hadTakeover && ::webView.isInitialized) {
            unmutePageTakeoverElement(markFailed = false)
        }
        musicDecoderPaused = false
        musicDecoding = false
        musicPlaying = false
        mediaPlaying = false
        musicAmp = 0f
        beatLevel = 0f
        if (clearLocalSession) {
            activeDecodedUri = ""
            localMusicTitle = ""
            pausedSeekPendingMs = -1L
            musicPosMs = 0L
            musicDurMs = 0L
        }
        updateEdgeGlow()
        syncPlaybackService()
        if (clearLocalSession) {
            pushLocalMusicStateToHomePage()
        }
    }

    private fun showMusic(fromMenu: Boolean = true) {
        val dp = resources.displayMetrics.density
        val pal = applePalette()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * dp).toInt(), (14 * dp).toInt(), (18 * dp).toInt(), (12 * dp).toInt())
        }
        val input = EditText(this).apply {
            setSingleLine(true)
            hint = "Paste a music link (.mp3 .m4a .mp4)"
            AppleType.apply(this, AppleType.Role.MONO_URL)
            setTextColor(pal.textPrimary)
            setHintTextColor(pal.textTertiary)
            minimumHeight = (48 * dp).toInt()
            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
            background = AppleUi.roundedDrawable(this@MainActivity, pal.surfaceSecondary, 14f, pal.hairline)
            if (currentMusicUri.isNotBlank()) {
                setText(currentMusicUri)
                setSelection(currentMusicUri.length)
            }
        }
        musicInputView = input
        box.addView(input)

        var musicDialogRef: AlertDialog? = null
        val actionsCard = AppleUi.createGroupedCard(this, pal, 16f).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (12 * dp).toInt()
            }
        }
        actionsCard.addView(AppleUi.createDisclosureRow(
            context = this,
            palette = pal,
            title = "Add a song from phone",
            icon = AppleUi.symbolDrawable(this, "plus", pal.accent, 20f),
            iconBg = pal.accent
        ) {
            try {
                pickerOpen = true
                musicFileLauncher.launch("audio/*")
            } catch (_: Exception) {
                pickerOpen = false
                Toast.makeText(applicationContext, "No file picker found", Toast.LENGTH_SHORT).show()
            }
        })
        actionsCard.addView(AppleUi.createSeparator(this, pal, 66f))
        actionsCard.addView(AppleUi.createDisclosureRow(
            context = this,
            palette = pal,
            title = "Disk Visualizer",
            icon = AppleUi.symbolDrawable(this, "music", Color.parseColor("#FF2D55"), 20f),
            iconBg = Color.parseColor("#FF2D55")
        ) {
            musicDialogRef?.dismiss()
            showVisualizationMenu(fromMenu = fromMenu)
        })
        box.addView(actionsCard)

        val controlsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (12 * dp).toInt()
            }
        }
        lateinit var speedBtn: TextView
        speedBtn = AppleUi.createActionButton(
            context = this,
            palette = pal,
            label = "Speed: ${MusicExtrasHelper.formatSpeed(musicPlaybackSpeed)}",
            cornerRadiusDp = 14f
        ) {
            musicPlaybackSpeed = MusicExtrasHelper.nextSpeed(musicPlaybackSpeed)
            prefs.edit().putFloat("music_playback_speed", musicPlaybackSpeed).apply()
            speedBtn.text = "Speed: ${MusicExtrasHelper.formatSpeed(musicPlaybackSpeed)}"
            MusicExtrasHelper.applySpeedToAudioTrack(musicTrack, musicPlaybackSpeed)
            MusicExtrasHelper.applySpeedToWebMedia(webView, musicPlaybackSpeed)
        }
        lateinit var sleepBtn: TextView
        sleepBtn = AppleUi.createActionButton(
            context = this,
            palette = pal,
            label = "Sleep: ${musicSleepTimer.describe()}",
            cornerRadiusDp = 14f
        ) {
            val nextMin = MusicExtrasHelper.nextSleepMinutes(musicSleepTimer.remainingMinutes())
            musicSleepTimer.setMinutes(nextMin)
            sleepBtn.text = "Sleep: ${musicSleepTimer.describe()}"
            val msg = if (nextMin <= 0) "Sleep timer off" else "Music will stop in $nextMin min"
            Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
        }
        controlsRow.addView(speedBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = (6 * dp).toInt() })
        controlsRow.addView(sleepBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = (6 * dp).toInt() })
        box.addView(controlsRow)

        val toggleCard = AppleUi.createGroupedCard(this, pal, 16f).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (12 * dp).toInt()
            }
        }
        lateinit var edgeGlowRow: LinearLayout
        edgeGlowRow = AppleUi.createToggleRow(
            context = this,
            palette = pal,
            title = "Edge glow while playing",
            subtitle = "Animates edge light synced to audio",
            checked = musicAnimEnabled
        ) { c ->
            if (c == musicAnimEnabled) return@createToggleRow
            val sw = edgeGlowRow.getChildAt(edgeGlowRow.childCount - 1) as? AppleUi.CapsuleSwitchView
            if (c) {
                confirmNotice(
                    "Edge glow",
                    "The glow animates the whole time media is playing, so the " +
                        "screen stays busy and the battery drains a little faster " +
                        "than usual. It stops the moment the media stops.",
                    onYes = {
                        musicAnimEnabled = true
                        prefs.edit().putBoolean("music_anim", true).commit()
                        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                            try {
                                requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), reqEdgeGlowAudioPermission)
                            } catch (_: Exception) {}
                        }
                        updateEdgeGlow()
                    },
                    onNo = { sw?.setChecked(false, animate = true, notify = false) }
                )
            } else {
                musicAnimEnabled = false
                prefs.edit().putBoolean("music_anim", false).commit()
                updateEdgeGlow()
            }
        }
        lateinit var bgRow: LinearLayout
        bgRow = AppleUi.createToggleRow(
            context = this,
            palette = pal,
            title = "Background playback",
            subtitle = "Keep playing when leaving Pulse Horizon",
            checked = bgMusicEnabled
        ) { c ->
            if (c == bgMusicEnabled) return@createToggleRow
            val sw = bgRow.getChildAt(bgRow.childCount - 1) as? AppleUi.CapsuleSwitchView
            if (c) {
                confirmNotice(
                    "Background music",
                    "Music keeps playing when you leave the browser, with a media " +
                        "notification so you can control it. It is a light service, " +
                        "but it does keep running in the background, so expect a " +
                        "little extra battery use. It stops the moment the music " +
                        "ends or you close the browser.",
                    onNo = { sw?.setChecked(false, animate = true, notify = false) },
                    onYes = {
                        bgMusicEnabled = true
                        prefs.edit().putBoolean("bg_music", true).commit()
                        applyVisibilityOverride()
                        try {
                            if (android.os.Build.VERSION.SDK_INT >= 33 &&
                                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                                android.content.pm.PackageManager.PERMISSION_GRANTED
                            ) {
                                requestPermissions(
                                    arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4711
                                )
                            }
                        } catch (_: Exception) {}
                        syncPlaybackService()
                    }
                )
            } else {
                bgMusicEnabled = false
                prefs.edit().putBoolean("bg_music", false).commit()
                applyVisibilityOverride()
                stopPlaybackService()
            }
        }
        toggleCard.addView(edgeGlowRow)
        toggleCard.addView(AppleUi.createSeparator(this, pal, 16f))
        toggleCard.addView(bgRow)
        box.addView(toggleCard)

        val builder = AlertDialog.Builder(this, dialogTheme())
            .setTitle("Music")
            .setView(box)
            .setPositiveButton("Play") { _, _ ->
                val u = input.text.toString().trim()
                if (u.isEmpty() || (!u.startsWith("http://") && !u.startsWith("https://") && !u.startsWith("content://") && !u.startsWith("file://"))) {
                    AppleMotion.hapticReject(input)
                    Toast.makeText(
                        applicationContext,
                        "That is not a link. Use Add a song from phone first.",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    AppleMotion.hapticConfirm(input)
                    currentMusicUri = u
                    musicPlay(u)
                }
            }
            .setNeutralButton("Stop") { _, _ ->
                AppleMotion.hapticTick(input)
                musicStop()
            }
        if (fromMenu) {
            builder.setNegativeButton("Back") { _, _ ->
                AppleMotion.hapticSelection(input)
                showMenu()
            }
            builder.setOnCancelListener {
                if (musicInputView === input) musicInputView = null
                showMenu()
            }
        } else {
            builder.setNegativeButton("Close", null)
        }
        val dialog = createStyledDialog(builder)
        musicDialogRef = dialog
        dialog.setOnDismissListener {
            if (musicInputView === input) {
                musicInputView = null
            }
        }
        dialog.show()
    }

    private fun showVisualizationMenu(fromMenu: Boolean = true) {
        val dp = resources.displayMetrics.density
        val pal = applePalette()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * dp).toInt(), (14 * dp).toInt(), (18 * dp).toInt(), (12 * dp).toInt())
        }
        val desc = TextView(this).apply {
            text = "Pulse Horizon Disk Visualiser ripples around the rim in real time."
            AppleType.apply(this, AppleType.Role.SUBHEAD)
            setTextColor(pal.textPrimary)
            setPadding(0, 0, 0, (10 * dp).toInt())
        }
        box.addView(desc)

        if (currentMusicUri.isBlank()) {
            val hint = TextView(this).apply {
                text = "No song selected yet. Go back to Music and add a song from your phone first."
                AppleType.apply(this, AppleType.Role.FOOTNOTE)
                setTextColor(pal.textSecondary)
                setPadding(0, 0, 0, (12 * dp).toInt())
            }
            box.addView(hint)
        }

        val toggleCard = AppleUi.createGroupedCard(this, pal, 16f)
        toggleCard.addView(AppleUi.createToggleRow(
            context = this,
            palette = pal,
            title = "Fluid motion smoothing",
            subtitle = "Smooth template and color transitions",
            checked = prefs.getBoolean("visualizer_motion_smoothing", true)
        ) { checked ->
            prefs.edit().putBoolean("visualizer_motion_smoothing", checked).apply()
            diskVisualizerOverlay?.setMotionSmoothingEnabled(checked)
        })
        box.addView(toggleCard)

        var visDialog: AlertDialog? = null
        if (currentMusicUri.isNotBlank()) {
            val playCurrentBtn = AppleUi.createActionButton(
                context = this,
                palette = pal,
                label = "Start Visualiser",
                primary = true,
                cornerRadiusDp = 14f
            ) {
                visDialog?.dismiss()
                if (!musicPlaying) {
                    musicPlay(currentMusicUri)
                }
                showDiskVisualizerOverlay(Uri.parse(currentMusicUri))
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (14 * dp).toInt() }
            }
            box.addView(playCurrentBtn)
        }

        val builder = AlertDialog.Builder(this, dialogTheme())
            .setTitle("Visualization")
            .setView(box)
            .setNegativeButton("Back") { _, _ -> showMusic(fromMenu = fromMenu) }
        visDialog = showStyledDialog(builder)
    }

    private fun showDiskVisualizerOverlay(audioUri: Uri? = null) {
        if (diskVisualizerOverlay != null) {
            if (audioUri != null) {
                currentMusicUri = audioUri.toString()
                musicPlay(currentMusicUri)
            }
            return
        }
        val activeSource = audioUri?.toString() ?: currentMusicUri
        if (currentTrackPalette == null && activeSource.isNotBlank()) {
            refreshTrackPaletteFromSource(activeSource)
        }
        val overlay = DiskVisualizerOverlay(
            activity = this,
            onPickSong = {
                try {
                    pickerOpen = true; visSongLauncher.launch("audio/*")
                } catch (_: Exception) {
                    pickerOpen = false
                    Toast.makeText(applicationContext, "No file picker found", Toast.LENGTH_SHORT).show()
                }
            },
            onExportMp4 = {
                val u = audioUri ?: if (currentMusicUri.isNotBlank()) Uri.parse(currentMusicUri) else null
                if (u == null) {
                    Toast.makeText(applicationContext, "Please pick a song first", Toast.LENGTH_SHORT).show()
                } else {
                    startDiskExport(u)
                }
            },
            onClose = {
                closeDiskVisualizerOverlay()
            },
            isSuperGlass = GlassUiHelper.isSuperGlass(themeMode),
            initialTemplate = VisualizerTemplate.fromNameOrDefault(
                prefs.getString("visualizer_template", null)
            ),
            onTemplateSelected = { tpl ->
                prefs.edit().putString("visualizer_template", tpl.name).apply()
            },
            initialPalette = currentTrackPalette,
            initialMotionSmoothing = prefs.getBoolean("visualizer_motion_smoothing", true),
            onMotionSmoothingChanged = { enabled ->
                prefs.edit().putBoolean("visualizer_motion_smoothing", enabled).apply()
            }
        )
        diskVisualizerOverlay = overlay
        val targetLayer = glowLayerRef ?: findViewById<FrameLayout>(android.R.id.content)
        targetLayer?.addView(
            overlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        updateEdgeGlow()
    }

    private fun closeDiskVisualizerOverlay() {
        val overlay = diskVisualizerOverlay ?: return
        diskVisualizerOverlay = null
        (overlay.parent as? ViewGroup)?.removeView(overlay)
        updateEdgeGlow()
    }

    private fun weatherMenuLabel(): String {
        val snap = weatherSnapshot
        return if (snap != null) {
            val t = WeatherModels.formatTemperature(snap.temperatureC, weatherUseFahrenheit)
            "Weather · ${snap.city.name} $t"
        } else {
            "Weather · ${weatherCity.name}"
        }
    }

    private fun loadWeatherPreferencesAndPrefetch() {
        weatherCity = weatherRepo.getSavedCity()
        weatherUseFahrenheit = prefs.getBoolean("weather_use_fahrenheit", false)
        WeatherAlertManager.syncBackgroundSchedule(applicationContext, prefs)

        val scope = weatherScope ?: CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also {
            weatherScope = it
        }
        val target = weatherCity
        scope.launch {
            weatherRepo.fetchWeather(target).onSuccess { snap ->
                weatherSnapshot = snap
                weatherCity = snap.city
                pushWeatherToHomePage()
                WeatherAlertManager.evaluateAndNotifyIfNeeded(
                    context = applicationContext,
                    prefs = prefs,
                    snapshot = snap,
                    useFahrenheit = weatherUseFahrenheit
                )
            }
        }
    }

    private fun colorToHex(colorInt: Int): String {
        return String.format("#%06X", 0xFFFFFF and colorInt)
    }

    private fun buildWeatherSummaryJson(): String {
        val snap = weatherSnapshot
        val cond = snap?.conditionKind ?: WeatherModels.ConditionKind.PARTLY_CLOUDY_DAY
        val pal = WeatherModels.resolvePalette(cond)
        val badge = if (snap != null) {
            val t = WeatherModels.formatTemperature(snap.temperatureC, weatherUseFahrenheit)
            "${snap.city.name} · $t"
        } else {
            "${weatherCity.name} · Weather"
        }
        return org.json.JSONObject().apply {
            put("accent", colorToHex(pal.accent))
            put("badge", badge)
        }.toString()
    }

    private fun pushWeatherToHomePage() {
        try {
            if (!::webView.isInitialized) return
            val url = webView.url ?: return
            if (!url.startsWith("file:///android_asset/")) return
            val snap = weatherSnapshot
            val cond = snap?.conditionKind ?: WeatherModels.ConditionKind.PARTLY_CLOUDY_DAY
            val pal = WeatherModels.resolvePalette(cond)
            val badge = if (snap != null) {
                val t = WeatherModels.formatTemperature(snap.temperatureC, weatherUseFahrenheit)
                "${snap.city.name} · $t"
            } else {
                "${weatherCity.name} · Weather"
            }
            val safeBadge = org.json.JSONObject.quote(badge)
            webView.evaluateJavascript(
                "try{ if (window.phSetWeatherAtmosphere) phSetWeatherAtmosphere('${colorToHex(pal.accent)}', $safeBadge); }catch(e){}",
                null
            )
        } catch (_: Exception) {}
    }

    private fun openWeatherStudio() {
        if (weatherOverlay != null) return
        val overlay = WeatherExperienceOverlay(
            activity = this,
            repository = weatherRepo,
            prefs = prefs,
            initialSnapshot = weatherSnapshot,
            initialUseFahrenheit = weatherUseFahrenheit,
            onUnitChanged = { useF ->
                weatherUseFahrenheit = useF
                prefs.edit().putBoolean("weather_use_fahrenheit", useF).apply()
                pushWeatherToHomePage()
            },
            onSnapshotUpdated = { snap ->
                weatherSnapshot = snap
                weatherCity = snap.city
                pushWeatherToHomePage()
            },
            onRequestAlertPermission = {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                    checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    requestPermissions(
                        arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                        4714
                    )
                }
            },
            onClose = {
                closeWeatherOverlay()
            }
        )
        weatherOverlay = overlay
        val targetLayer = glowLayerRef ?: findViewById<FrameLayout>(android.R.id.content)
        targetLayer?.addView(
            overlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        overlay.bringToFront()
    }

    private fun closeWeatherOverlay() {
        val overlay = weatherOverlay ?: return
        weatherOverlay = null
        (overlay.parent as? ViewGroup)?.removeView(overlay)
    }

    private fun startDiskExport(audioUri: Uri) {
        val overlay = diskVisualizerOverlay ?: return
        var session: DiskVisualizerExporter.ExportSession? = null
        val progressDialog = createStyledDialog(
            AlertDialog.Builder(this, dialogTheme())
                .setTitle("Exporting MP4 Visualisation...")
                .setMessage("Rendering frames and muxing audio: 0%")
                .setCancelable(false)   // back-press / outside taps must not kill a long render
                .setNegativeButton("Cancel") { d, _ ->
                    session?.cancel()
                    d.dismiss()
                    Toast.makeText(applicationContext, "Export cancelled", Toast.LENGTH_SHORT).show()
                }
        )
        progressDialog.setCanceledOnTouchOutside(false)
        progressDialog.show()

        val exporter = DiskVisualizerExporter(this)
        session = exporter.export(
            audioUri = audioUri,
            mode = overlay.visualizerView.mode,
            customColor = overlay.visualizerView.customColor,
            vibrationScale = overlay.visualizerView.vibrationMultiplier,
            template = overlay.visualizerView.template,
            dynamicPalette = if (overlay.visualizerView.useTrackPalette) {
                overlay.visualizerView.trackPalette ?: currentTrackPalette
            } else {
                null
            },
            onProgress = { pct ->
                if (session?.isCancelled != true) {
                    progressDialog.setMessage("Rendering frames and muxing audio: $pct%")
                }
            },
            onComplete = { file ->
                if (session?.isCancelled != true) {
                    progressDialog.dismiss()
                    Toast.makeText(
                        applicationContext,
                        "Saved to Movies: ${file.name}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            },
            onError = { err ->
                if (session?.isCancelled != true) {
                    progressDialog.dismiss()
                    Toast.makeText(applicationContext, "Export failed: $err", Toast.LENGTH_LONG).show()
                }
            }
        )
    }

    // B2: Move "Edge glow" and "Background music" into a dedicated Music screen in Settings
    private fun showMusicSettings(fromSettings: Boolean = true, originalFromMenu: Boolean = true) {
        val dp = resources.displayMetrics.density
        val pal = applePalette()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * dp).toInt(), (14 * dp).toInt(), (18 * dp).toInt(), (12 * dp).toInt())
        }
        val toggleCard = AppleUi.createGroupedCard(this, pal, 16f)
        lateinit var animRow: LinearLayout
        animRow = AppleUi.createToggleRow(
            context = this,
            palette = pal,
            title = "Edge glow while playing",
            subtitle = "Animates subtle border glow during media playback",
            checked = musicAnimEnabled
        ) { c ->
            if (c == musicAnimEnabled) return@createToggleRow
            val sw = animRow.getChildAt(animRow.childCount - 1) as? AppleUi.CapsuleSwitchView
            if (c) {
                confirmNotice(
                    "Edge glow",
                    "The glow animates the whole time media is playing, so the " +
                        "screen stays busy and the battery drains a little faster " +
                        "than usual. It stops the moment the media stops.",
                    onYes = {
                        musicAnimEnabled = true
                        prefs.edit().putBoolean("music_anim", true).commit()
                        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                            try {
                                requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), reqEdgeGlowAudioPermission)
                            } catch (_: Exception) {}
                        }
                        updateEdgeGlow()
                    },
                    onNo = { sw?.setChecked(false, animate = true, notify = false) }
                )
            } else {
                musicAnimEnabled = false
                prefs.edit().putBoolean("music_anim", false).commit()
                updateEdgeGlow()
            }
        }
        lateinit var bgRow: LinearLayout
        bgRow = AppleUi.createToggleRow(
            context = this,
            palette = pal,
            title = "Background playback",
            subtitle = "Keep audio playing when leaving Pulse Horizon",
            checked = bgMusicEnabled
        ) { c ->
            if (c == bgMusicEnabled) return@createToggleRow
            val sw = bgRow.getChildAt(bgRow.childCount - 1) as? AppleUi.CapsuleSwitchView
            if (c) {
                confirmNotice(
                    "Background music",
                    "Music keeps playing when you leave the browser, with a media " +
                        "notification so you can control it. It is a light service, " +
                        "but it does keep running in the background, so expect a " +
                        "little extra battery use. It stops the moment the music " +
                        "ends or you close the browser.",
                    onNo = { sw?.setChecked(false, animate = true, notify = false) },
                    onYes = {
                        bgMusicEnabled = true
                        prefs.edit().putBoolean("bg_music", true).commit()
                        applyVisibilityOverride()
                        try {
                            if (android.os.Build.VERSION.SDK_INT >= 33 &&
                                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                                android.content.pm.PackageManager.PERMISSION_GRANTED
                            ) {
                                requestPermissions(
                                    arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4711
                                )
                            }
                        } catch (_: Exception) {}
                        syncPlaybackService()
                    }
                )
            } else {
                bgMusicEnabled = false
                prefs.edit().putBoolean("bg_music", false).commit()
                applyVisibilityOverride()
                stopPlaybackService()
            }
        }
        toggleCard.addView(animRow)
        toggleCard.addView(AppleUi.createSeparator(this, pal, 16f))
        toggleCard.addView(bgRow)
        box.addView(toggleCard)

        val builder = AlertDialog.Builder(this, dialogTheme())
            .setTitle("Music Settings")
            .setView(box)
            .setPositiveButton("Done", null)
        if (fromSettings) {
            builder.setNegativeButton("Back") { _, _ -> showSettings(fromMenu = originalFromMenu) }
            builder.setOnCancelListener { showSettings(fromMenu = originalFromMenu) }
        } else {
            builder.setNegativeButton("Close", null)
        }
        showStyledDialog(builder)
    }

    private fun showSettings(fromMenu: Boolean = true) {
        val dp = resources.displayMetrics.density
        val pal = applePalette()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * dp).toInt(), (8 * dp).toInt(), (18 * dp).toInt(), (16 * dp).toInt())
        }

        box.addView(AppleUi.createSectionHeader(this, pal, "Browsing"))
        val browsingCard = AppleUi.createGroupedCard(this, pal, 16f)
        browsingCard.addView(AppleUi.createToggleRow(
            context = this,
            palette = pal,
            title = "Auto-hide address bar",
            subtitle = "Applies to this tab while scrolling",
            checked = autoHideBar
        ) { checked ->
            autoHideBar = checked
            prefs.edit().putBoolean("auto_hide_bar", checked).commit()
            if (tabs.isNotEmpty()) {
                tabs[activeTab.coerceIn(0, tabs.size - 1)].autoHide = checked
            }
            if (checked) hideChrome() else showChrome()
        })
        browsingCard.addView(AppleUi.createSeparator(this, pal, 16f))
        browsingCard.addView(AppleUi.createToggleRow(
            context = this,
            palette = pal,
            title = "Pull down to hard reload",
            checked = pullToRefreshEnabled
        ) { c ->
            pullToRefreshEnabled = c
            prefs.edit().putBoolean("pull_hard_reload", c).commit()
        })
        browsingCard.addView(AppleUi.createSeparator(this, pal, 16f))
        browsingCard.addView(AppleUi.createToggleRow(
            context = this,
            palette = pal,
            title = "Darken web pages",
            subtitle = "Algorithmic dark mode for websites",
            checked = forceWebDarkEnabled
        ) { checked ->
            forceWebDarkEnabled = checked
            prefs.edit().putBoolean("force_web_dark", checked).commit()
            BrowserPrivacyExtras.applyWebDarkening(webView, isDarkNow(), checked)
        })
        box.addView(browsingCard)

        box.addView(AppleUi.createSectionHeader(this, pal, "Privacy & Shield"))
        val privacyCard = AppleUi.createGroupedCard(this, pal, 16f)
        privacyCard.addView(AppleUi.createToggleRow(
            context = this,
            palette = pal,
            title = "Incognito Mode",
            subtitle = "Do not save history or cookies",
            checked = incognitoMode
        ) { checked ->
            setIncognitoMode(checked)
        })
        privacyCard.addView(AppleUi.createSeparator(this, pal, 16f))
        privacyCard.addView(AppleUi.createToggleRow(
            context = this,
            palette = pal,
            title = "Block ads & trackers",
            checked = adBlockEnabled
        ) { c ->
            adBlockEnabled = c
            prefs.edit().putBoolean("ad_block", c).commit()
        })
        privacyCard.addView(AppleUi.createSeparator(this, pal, 16f))
        privacyCard.addView(AppleUi.createToggleRow(
            context = this,
            palette = pal,
            title = "Block browser fingerprinting",
            checked = fingerprintBlockEnabled
        ) { c ->
            fingerprintBlockEnabled = c
            prefs.edit().putBoolean("fingerprint_block", c).commit()
            updateDocumentStartPrivacyShieldHook()
        })
        box.addView(privacyCard)

        val shieldStats = PrivacyShieldModule.getStats()
        val statsSummary = TextView(this).apply {
            text = "Session shield: ${shieldStats.trackerCount} trackers, ${shieldStats.fingerprintCount} fingerprints blocked"
            AppleType.apply(this, AppleType.Role.CAPTION_1, tabular = true)
            setTextColor(pal.textSecondary)
            setPadding((6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt(), (4 * dp).toInt())
        }
        box.addView(statsSummary)

        var settingsDialog: AlertDialog? = null
        box.addView(AppleUi.createSectionHeader(this, pal, "Appearance & Security"))
        val navCard = AppleUi.createGroupedCard(this, pal, 16f)
        navCard.addView(AppleUi.createDisclosureRow(
            context = this,
            palette = pal,
            title = "Security & Privacy",
            valueText = appLockManager.describeLockStatus(),
            icon = AppleUi.symbolDrawable(this, "lock", pal.green, 20f),
            iconBg = pal.green
        ) {
            settingsDialog?.dismiss()
            showSecurityAndPrivacy(fromSettings = true, originalFromMenu = fromMenu)
        })
        navCard.addView(AppleUi.createSeparator(this, pal, 66f))
        navCard.addView(AppleUi.createDisclosureRow(
            context = this,
            palette = pal,
            title = "Theme",
            valueText = themeModeLabel(),
            icon = AppleUi.symbolDrawable(this, "palette", pal.orange, 20f),
            iconBg = pal.orange
        ) {
            pickTheme()
        })
        navCard.addView(AppleUi.createSeparator(this, pal, 66f))
        navCard.addView(AppleUi.createDisclosureRow(
            context = this,
            palette = pal,
            title = "Clear Cache",
            valueText = "${cacheBudgetBytes / (1024 * 1024)} MB cap",
            destructive = true,
            showChevron = false,
            icon = AppleUi.symbolDrawable(this, "trash", pal.red, 20f),
            iconBg = pal.red
        ) {
            clearCacheNow()
        })
        box.addView(navCard)

        val settingsScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(box)
        }
        val builder = AlertDialog.Builder(this, dialogTheme())
            .setTitle("Settings")
            .setView(settingsScroll)
            .setPositiveButton("Done", null)
        if (fromMenu) {
            builder.setNegativeButton("Back") { _, _ -> showMenu() }
            builder.setOnCancelListener { showMenu() }
        } else {
            builder.setNegativeButton("Close", null)
        }
        settingsDialog = showStyledDialog(builder)
    }

    private fun showSecurityAndPrivacy(fromSettings: Boolean = true, originalFromMenu: Boolean = true) {
        AppLockSettingsUi.showSecurityAndPrivacyDialog(
            activity = this,
            lockManager = appLockManager,
            colText = colText,
            colDim = colDim,
            colAccent = colAccent,
            dialogThemeRes = dialogTheme(),
            showStyled = { b -> showStyledDialog(b) },
            adBlockEnabled = adBlockEnabled,
            fingerprintBlockEnabled = fingerprintBlockEnabled,
            thirdPartyCookiesBlocked = thirdPartyCookiesBlocked,
            stripTrackingParamsEnabled = stripTrackingParamsEnabled,
            httpsOnlyEnabled = httpsOnlyEnabled,
            onAdBlockToggle = { c ->
                adBlockEnabled = c
                prefs.edit().putBoolean("ad_block", c).commit()
            },
            onFingerprintBlockToggle = { c ->
                fingerprintBlockEnabled = c
                prefs.edit().putBoolean("fingerprint_block", c).commit()
                updateDocumentStartPrivacyShieldHook()
            },
            onThirdPartyCookiesToggle = { c ->
                thirdPartyCookiesBlocked = c
                prefs.edit().putBoolean("block_third_party_cookies", c).commit()
                BrowserPrivacyExtras.applyThirdPartyCookiePolicy(webView, c)
            },
            onStripTrackingParamsToggle = { c ->
                stripTrackingParamsEnabled = c
                prefs.edit().putBoolean("strip_tracking_params", c).commit()
            },
            onHttpsOnlyToggle = { c ->
                httpsOnlyEnabled = c
                prefs.edit().putBoolean("https_only", c).commit()
            },
            onOpenAllowedHosts = {
                showHostRuleEditor(isBlockList = false, fromSettings = fromSettings, originalFromMenu = originalFromMenu)
            },
            onOpenBlockedHosts = {
                showHostRuleEditor(isBlockList = true, fromSettings = fromSettings, originalFromMenu = originalFromMenu)
            },
            onBackToSettings = if (fromSettings) {
                { showSettings(fromMenu = originalFromMenu) }
            } else {
                null
            },
            incognitoEnabled = incognitoMode,
            onIncognitoToggle = { c -> setIncognitoMode(c) }
        )
    }

    private fun clearCacheNow() {
        PrivacyShieldModule.rotateSession()
        blockedCount = 0
        updateDocumentStartPrivacyShieldHook()
        try {
            webView.clearCache(true)
            WebStorage.getInstance().deleteAllData()
        } catch (_: Exception) {}
        try {
            cleanDir(cacheDir)
            cleanDir(codeCacheDir)
            externalCacheDir?.let { cleanDir(it) }
            cleanChromiumCache(File(applicationInfo.dataDir, "app_webview"))
        } catch (_: Exception) {}
        Toast.makeText(applicationContext, "Cache cleared", Toast.LENGTH_SHORT).show()
    }

    private fun hardReload() {
        try {
            val currentUrl = webView.url
            webView.settings.cacheMode = if (incognitoMode) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
            if (currentUrl != null && currentUrl.startsWith("file:///android_asset/")) {
                reloadIndicator.stopSpinning()
                return
            }
            Toast.makeText(this, "Refreshing page...", Toast.LENGTH_SHORT).show()
            reloadIndicator.startSpinning()
            webView.stopLoading()
            if (currentUrl != null && (currentUrl.startsWith("http://") || currentUrl.startsWith("https://"))) {
                val headers = mapOf(
                    "Cache-Control" to "no-cache, no-store, must-revalidate",
                    "Pragma" to "no-cache"
                )
                webView.loadUrl(currentUrl, headers)
            } else {
                webView.reload()
            }
            webView.postDelayed({
                try {
                    reloadIndicator.stopSpinning()
                    progressBar.isIndeterminate = false
                    progressBar.visibility = View.GONE
                    progressBar.progress = 0
                } catch (_: Exception) {}
            }, 6000)
        } catch (_: Exception) {
            try { reloadIndicator.stopSpinning() } catch (_: Exception) {}
            try { webView.reload() } catch (_: Exception) {}
        }
    }

    private fun attachWebViewPullToRefresh(target: WebView) {
        val ptrState = BrowserPageTools.PullToRefreshGestureState()
        val touchSlop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        val density = resources.displayMetrics.density

        fun resetPullVisuals() {
            reloadIndicator.stopSpinning()
            progressBar.visibility = View.GONE
            progressBar.progress = 0
        }

        target.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                lastWebTouchNormX = (event.x / target.width.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                lastWebTouchNormY = (event.y / target.height.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
            }
            val activeUrl = try { target.url } catch (_: Exception) { null }
            if (!pullToRefreshEnabled || activeUrl?.startsWith("file:///android_asset/") == true) {
                if (ptrState.isDraggingDown) {
                    resetPullVisuals()
                }
                ptrState.onCancel()
                return@setOnTouchListener false
            }

            if (event.pointerCount > 1 || event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
                if (ptrState.isDraggingDown) {
                    resetPullVisuals()
                }
                ptrState.onMultiTouch()
                return@setOnTouchListener false
            }

            val viewAtTop = target.scrollY <= 0 && !target.canScrollVertically(-1)

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val gId = ptrState.onDown(event.rawX, event.rawY, canArmAtTop = viewAtTop)
                    if (ptrState.eligible && target.settings.javaScriptEnabled) {
                        val nx = (event.x / target.width.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                        val ny = (event.y / target.height.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                        val checkJs = """
                            (function(nx,ny){try{
                              var rootTop=Math.max(window.scrollY||0,window.pageYOffset||0,
                                document.scrollingElement?(document.scrollingElement.scrollTop||0):0,
                                document.documentElement?(document.documentElement.scrollTop||0):0,
                                document.body?(document.body.scrollTop||0):0);
                              if(rootTop>2)return 1;
                              var x=Math.max(0,Math.min(window.innerWidth-1,nx*window.innerWidth));
                              var y=Math.max(0,Math.min(window.innerHeight-1,ny*window.innerHeight));
                              var el=document.elementFromPoint(x,y);
                              while(el){if((el.scrollTop||0)>2)return 1;el=el.parentElement;}
                              return 0;
                            }catch(e){return 0;}})($nx,$ny)
                        """.trimIndent()
                        try {
                            target.evaluateJavascript(checkJs) { raw ->
                                if (raw == "1" || raw == "\"1\"") {
                                    val wasDragging = ptrState.isDraggingDown
                                    ptrState.disqualifyIfSameGesture(gId)
                                    if (wasDragging) resetPullVisuals()
                                }
                            }
                        } catch (_: Exception) {}
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    val wasDragging = ptrState.isDraggingDown
                    val res = ptrState.onMove(
                        rawX = event.rawX,
                        rawY = event.rawY,
                        viewAtTop = viewAtTop,
                        touchSlop = touchSlop,
                        density = density,
                        containerHeightPx = target.height
                    )
                    if (res.active) {
                        reloadIndicator.setPullFraction(res.fraction)
                        progressBar.visibility = View.VISIBLE
                        progressBar.progress = (res.fraction * 100).toInt()
                        if (res.justReachedReady) {
                            AppleMotion.hapticSelection(target)
                        }
                    } else if (wasDragging) {
                        resetPullVisuals()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val wasDragging = ptrState.isDraggingDown
                    val shouldReload = ptrState.onUp(
                        rawX = event.rawX,
                        rawY = event.rawY,
                        viewAtTop = viewAtTop,
                        touchSlop = touchSlop,
                        density = density,
                        containerHeightPx = target.height
                    )
                    if (shouldReload) {
                        AppleMotion.hapticSnap(target)
                        progressBar.visibility = View.VISIBLE
                        progressBar.isIndeterminate = true
                        hardReload()
                        target.postDelayed({
                            try {
                                progressBar.isIndeterminate = false
                                progressBar.visibility = View.GONE
                                progressBar.progress = 0
                            } catch (_: Exception) {}
                        }, 1400)
                    } else if (wasDragging) {
                        resetPullVisuals()
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    val wasDragging = ptrState.isDraggingDown
                    ptrState.onCancel()
                    if (wasDragging) {
                        resetPullVisuals()
                    }
                }
            }
            false
        }
    }

    private fun loadInput(input: String) {
        val clean = input.trim()
        var target = when {
            clean.startsWith("http://") || clean.startsWith("https://") -> clean
            clean.startsWith("file://") -> clean
            clean.contains(".") && !clean.contains(" ") -> "https://$clean"
            else -> "https://www.google.com/search?q=" + Uri.encode(clean)
        }
        if (target.startsWith("http://") || target.startsWith("https://")) {
            if (stripTrackingParamsEnabled) {
                target = BrowserPrivacyExtras.stripTrackingParams(target)
            }
            if (httpsOnlyEnabled && target.startsWith("http://", ignoreCase = true)) {
                val upgraded = BrowserPrivacyExtras.upgradeToHttpsIfNeeded(target, true, httpExceptionHosts)
                if (upgraded != target) {
                    httpsUpgradedHosts.add(BrowserPrivacyExtras.extractHostLower(upgraded))
                    target = upgraded
                }
            }
        }
        webView.loadUrl(target)
    }

    override fun onResume() {
        super.onResume()
        isAppInForeground = true
        val bgDuration = if (lastPausedAtMs > 0L) System.currentTimeMillis() - lastPausedAtMs else 0L
        val wasPickerOpen = pickerOpen
        val wasInternalBiometricPause = pausedForInternalBiometric
        pausedForInternalBiometric = false
        lastPausedAtMs = 0L

        val lockEnabled = appLockManager.isLockEnabled()
        val relockNow = lockEnabled && (
            appLockManager.stateMachine.isLocked ||
                appLockOverlay != null ||
                (
                    !wasInternalBiometricPause &&
                        appLockManager.stateMachine.shouldRelockOnResume(
                            lockEnabled = true,
                            relockOnBackground = appLockManager.isRelockOnBackgroundEnabled(),
                            pickerOpen = wasPickerOpen,
                            backgroundDurationMs = bgDuration
                        )
                    )
            )
        if (hasActiveMedia()) {
            lastMediaReportAt = System.currentTimeMillis()
        }
        if (relockNow) {
            val promptBio = shouldAutoPromptOnResume || appLockOverlay == null
            shouldAutoPromptOnResume = false
            if (promptBio) {
                appLockOverlay?.resetAutoPromptFlag()
            }
            showAppLockOverlay(autoPromptBiometric = promptBio)
            pickerOpen = false
            syncPlaybackService()
            if (hasActiveMedia()) {
                webView.removeCallbacks(mediaPoll)
                webView.post(mediaPoll)
            }
            updateEdgeGlow()
            return
        }

        shouldAutoPromptOnResume = false
        webView.onResume()
        webView.resumeTimers()
        syncPlaybackService()
        webView.removeCallbacks(mediaPoll)
        webView.post(mediaPoll)
        webView.removeCallbacks(mediaWatchdog)
        webView.postDelayed(mediaWatchdog, 1000L)
        pickerOpen = false
        updateEdgeGlow()
        pushLocalMusicStateToHomePage()
    }

    override fun onPause() {
        super.onPause()
        isAppInForeground = false
        webView.removeCallbacks(mediaWatchdog)
        val internalBiometric = AppLockBiometricHelper.isAuthenticating &&
            !appLockManager.stateMachine.isLocked &&
            appLockOverlay == null
        pausedForInternalBiometric = internalBiometric
        if (!pickerOpen && !internalBiometric) {
            lastPausedAtMs = System.currentTimeMillis()
        }
        stopStreamVisualizer()
        try { homeVoiceManager?.stop() } catch (_: Exception) {}
        // Group C: Thumbnails are dropped when the app goes to the background
        synchronized(tabThumbnails) {
            tabThumbnails.clear()
        }
        if (pickerOpen || internalBiometric) {
            // A file picker or internal verification BiometricPrompt is covering us.
            if (bgMusicEnabled && hasActiveMedia()) {
                syncPlaybackService()
            }
            return
        }
        if (!bgMusicEnabled) {
            musicStop()
            stopPlaybackService()
            pausePageMedia()
            webView.onPause()
            webView.pauseTimers()
            webView.removeCallbacks(mediaPoll)
            return
        }
        // v152: one rule decides - background only for the service, plain
        // notification in the foreground. isAppInForeground is already false.
        syncPlaybackService()
        webView.removeCallbacks(mediaPoll)
        webView.postDelayed(mediaPoll, 1000L)
    }

    override fun onStop() {
        super.onStop()
        pausedForInternalBiometric = false
        if (!isChangingConfigurations && !pickerOpen && appLockManager.isLockEnabled()) {
            if (appLockManager.isRelockOnBackgroundEnabled() || appLockManager.stateMachine.isLocked) {
                shouldAutoPromptOnResume = true
                showAppLockOverlay(autoPromptBiometric = false)
                if (!bgMusicEnabled) {
                    webView.onPause()
                    webView.pauseTimers()
                }
            }
        }
    }

    // A2 FIX: the system theme changing while the app is open.
    //
    // The manifest did not list "uiMode" in configChanges, and uiMode is what
    // changes between light and dark. Because it was missing, Android did not
    // tell the app - it DESTROYED and REBUILT the activity. And onDestroy does
    // a full cleanup and then Process.killProcess, so the rebuild killed the
    // app. That is the crash on the fraction of a second the theme changes.
    //
    // With uiMode now in configChanges, the activity is kept and this runs
    // instead - which re-applies the theme in place, the way it already does
    // when you pick a theme by hand.
    private var lastNightMode = -1

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Only when light/dark ACTUALLY changed. onConfigurationChanged also
        // fires for rotation, keyboard and screen-size changes, and re-applying
        // the theme on those would rebuild the tabs and pop a Toast every time
        // you rotate the phone.
        try {
            val mode = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK
            if (mode != lastNightMode) {
                lastNightMode = mode
                if (themeMode == "system") {
                    applyThemeInPlace(showToast = false)
                }
            }
        } catch (_: Exception) {}
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // v116: auto-PiP REMOVED. It hijacked the app the moment a video
        // played and you left, and it hid the edge glow on the way in.
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            // Mini video player active: hide browser chrome so video fills window
            topBar.visibility = View.GONE
            topBarBlurView?.visibility = View.GONE
            updateWebViewTopMargin()
            // v116: the glow is no longer hidden here.
            applyVisibilityOverride()
        } else {
            // Exited PiP: restore browser chrome
            if (!activeAutoHide()) {
                topBar.visibility = View.VISIBLE
                if (GlassUiHelper.isSuperGlass(themeMode)) {
                    topBarBlurView?.visibility = View.VISIBLE
                    topBarBlurView?.scheduleRefresh(24L)
                }
                updateWebViewTopMargin()
            }
            updateEdgeGlow()
            if (!bgMusicEnabled) {
                applyVisibilityOverride()
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Purge from RUNNING_MODERATE up. UI_HIDDEN (going to background) is
        // deliberately EXCLUDED — flushing the HTTP cache there would undo
        // the session cache that makes repeat AI Mode loads fast.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE &&
            level <= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        ) {
            webView.clearCache(true)
            System.gc()
        }
    }

    override fun onBackPressed() {
        if (appLockOverlay != null || appLockManager.stateMachine.isLocked) {
            finish()
            return
        }
        if (readerTtsController.isOpen) {
            readerTtsController.close()
            return
        }
        if (findInPageController.isOpen) {
            findInPageController.close()
            return
        }
        if (dismissThreeDotMenu(immediate = false)) {
            return
        }
        if (splitPreviewController.handleBack()) {
            return
        }
        if (weatherOverlay != null) {
            weatherOverlay?.closeWithAnim()
            return
        }
        if (diskVisualizerOverlay != null) {
            closeDiskVisualizerOverlay()
            return
        }
        if (::urlBar.isInitialized && urlBar.hasFocus()) {
            exitUrlBarSearch()
            return
        }
        if (webView.canGoBack()) {
            AppleMotion.hapticSelection(webView)
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onActionModeStarted(mode: ActionMode?) {
        super.onActionModeStarted(mode)
        if (mode == null || !::webView.isInitialized) return
        val curUrl = try { webView.url } catch (_: Exception) { null }
        if (isInternalUrl(curUrl) || !webView.settings.javaScriptEnabled) return
        try {
            webView.evaluateJavascript("(function(){try{return window.getSelection?window.getSelection().toString():'';}catch(e){return '';}})()") { raw ->
                if (isFinishing) return@evaluateJavascript
                val selected = try {
                    org.json.JSONObject("{\"v\":$raw}").getString("v")
                } catch (_: Exception) {
                    ""
                }
                val detectedUrl = ArticleAndLinkHelper.extractFirstUrl(selected) ?: return@evaluateJavascript
                val menu = mode.menu
                if (menu.findItem(99101) == null) {
                    menu.add(Menu.NONE, 99101, 0, "Preview").apply {
                        setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                        setOnMenuItemClickListener {
                            splitPreviewController.open(detectedUrl)
                            mode.finish()
                            true
                        }
                    }
                }
                if (menu.findItem(99102) == null) {
                    menu.add(Menu.NONE, 99102, 1, "Copy URL").apply {
                        setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                        setOnMenuItemClickListener {
                            copyUrlText(detectedUrl)
                            mode.finish()
                            true
                        }
                    }
                }
                try { mode.invalidate() } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
    }

    private fun currentPreviewColors() = SplitLinkPreviewController.PreviewThemeColors(
        bg = colBg,
        surface = colSurface,
        line = colLine,
        text = colText,
        dim = colDim,
        accent = colAccent
    )

    private fun copyUrlText(url: String) {
        try {
            val cm = getSystemService(ClipboardManager::class.java)
            cm?.setPrimaryClip(ClipData.newPlainText("URL", url))
            Toast.makeText(applicationContext, "URL copied", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(applicationContext, "Failed to copy URL", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showUrlLongPressDialog(url: String, imageUrl: String? = null) {
        if (isFinishing) return
        val hostLabel = try {
            val uri = Uri.parse(url)
            val host = uri.host?.removePrefix("www.").orEmpty()
            val path = uri.path?.takeIf { it.length > 1 }.orEmpty()
            if (host.isNotEmpty()) "$host$path".take(48) else url.take(48)
        } catch (_: Exception) {
            url.take(48)
        }
        val itemsList = mutableListOf(
            "Preview (Split Screen)",
            "Copy URL",
            "Open in New Tab",
            "Share Link"
        )
        if (!imageUrl.isNullOrBlank()) {
            itemsList.add("Save Image")
            itemsList.add("Copy Image URL")
        }
        val b = AlertDialog.Builder(this, dialogTheme())
            .setTitle(hostLabel)
            .setItems(itemsList.toTypedArray()) { _, which ->
                AppleMotion.hapticSelection(webView)
                when (which) {
                    0 -> splitPreviewController.open(url)
                    1 -> copyUrlText(url)
                    2 -> newTabWithUrl(url)
                    3 -> {
                        try {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, url)
                            }
                            startActivity(Intent.createChooser(send, "Share link"))
                        } catch (_: Exception) {}
                    }
                    4 -> if (!imageUrl.isNullOrBlank()) showSaveImageDialog(imageUrl)
                    5 -> if (!imageUrl.isNullOrBlank()) copyUrlText(imageUrl)
                }
            }
            .setNegativeButton("Cancel", null)
        showStyledDialog(b)
    }

    private fun handleWebViewLongPress(targetWebView: WebView): Boolean {
        val pageUrl = try { targetWebView.url } catch (_: Exception) { null }
        if (isInternalUrl(pageUrl)) return false

        val hit = try { targetWebView.hitTestResult } catch (_: Exception) { null }
        val hitType = hit?.type ?: WebView.HitTestResult.UNKNOWN_TYPE
        val hitExtra = hit?.extra

        if (hitType == WebView.HitTestResult.EDIT_TEXT_TYPE) {
            return false
        }

        if (hitType == WebView.HitTestResult.SRC_ANCHOR_TYPE) {
            val linkUrl = ArticleAndLinkHelper.normalizeUrlForPreviewAndCopy(hitExtra)
            if (linkUrl != null) {
                showUrlLongPressDialog(linkUrl)
                return true
            }
        }

        if (hitType == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
            val handler = android.os.Handler(android.os.Looper.getMainLooper()) { msg ->
                val rawHref = msg.data?.getString("url")
                val rawSrc = msg.data?.getString("src") ?: hitExtra
                val linkUrl = ArticleAndLinkHelper.normalizeUrlForPreviewAndCopy(rawHref)
                if (linkUrl != null) {
                    showUrlLongPressDialog(linkUrl, imageUrl = rawSrc)
                } else if (!rawSrc.isNullOrBlank()) {
                    showSaveImageDialog(rawSrc)
                }
                true
            }
            val msg = handler.obtainMessage()
            try {
                targetWebView.requestFocusNodeHref(msg)
                return true
            } catch (_: Exception) {}
        }

        if (hitType == WebView.HitTestResult.IMAGE_TYPE && !hitExtra.isNullOrEmpty()) {
            val imgPreviewUrl = ArticleAndLinkHelper.normalizeUrlForPreviewAndCopy(hitExtra)
            val opts = if (imgPreviewUrl != null) {
                arrayOf("Preview Image (Split Screen)", "Open Image in New Tab", "Save Image", "Copy Image URL")
            } else {
                arrayOf("Save Image", "Copy Image URL")
            }
            val b = AlertDialog.Builder(this, dialogTheme())
                .setTitle("Image options")
                .setItems(opts) { _, which ->
                    AppleMotion.hapticSelection(targetWebView)
                    if (imgPreviewUrl != null) {
                        when (which) {
                            0 -> splitPreviewController.open(imgPreviewUrl)
                            1 -> newTabWithUrl(imgPreviewUrl)
                            2 -> showSaveImageDialog(hitExtra)
                            3 -> copyUrlText(imgPreviewUrl)
                        }
                    } else {
                        when (which) {
                            0 -> showSaveImageDialog(hitExtra)
                            1 -> copyUrlText(hitExtra)
                        }
                    }
                }
            showStyledDialog(b)
            return true
        }

        // Check DOM at touch coordinates for either an anchor or plain text containing a URL
        if (targetWebView.settings.javaScriptEnabled) {
            val nx = lastWebTouchNormX
            val ny = lastWebTouchNormY
            val js = """
                (function(nx,ny){try{
                  var x=Math.max(0,Math.min(window.innerWidth-1,nx*window.innerWidth));
                  var y=Math.max(0,Math.min(window.innerHeight-1,ny*window.innerHeight));
                  var el=document.elementFromPoint(x,y);
                  if(!el)return JSON.stringify({kind:'none'});
                  var a=el.closest?el.closest('a[href]'):null;
                  if(a&&a.href)return JSON.stringify({kind:'anchor',url:a.href});
                  var snippet='';
                  if(document.caretRangeFromPoint){
                    var range=document.caretRangeFromPoint(x,y);
                    if(range&&range.startContainer&&range.startContainer.textContent){
                      var full=range.startContainer.textContent;
                      var off=range.startOffset||0;
                      snippet=full.slice(Math.max(0,off-120),Math.min(full.length,off+160));
                    }
                  }
                  if(!snippet){snippet=(el.innerText||el.textContent||'').trim().slice(0,400);}
                  return JSON.stringify({kind:'text',snippet:snippet});
                }catch(e){return JSON.stringify({kind:'none'});}})($nx,$ny)
            """.trimIndent()
            try {
                targetWebView.evaluateJavascript(js) { raw ->
                    if (isFinishing) return@evaluateJavascript
                    try {
                        val unwrapped = org.json.JSONObject("{\"v\":$raw}").getString("v")
                        val obj = org.json.JSONObject(unwrapped)
                        val kind = obj.optString("kind")
                        val detected = when (kind) {
                            "anchor" -> ArticleAndLinkHelper.normalizeUrlForPreviewAndCopy(obj.optString("url"))
                            "text" -> ArticleAndLinkHelper.extractFirstUrl(obj.optString("snippet"))
                            else -> null
                        }
                        if (detected != null) {
                            showUrlLongPressDialog(detected)
                        }
                    } catch (_: Exception) {}
                }
            } catch (_: Exception) {}
        }

        return false
    }

    private var pulseBeamHotspot: com.example.network.LocalHotspotController? = null
    private var pulseBeamServer: com.example.network.LocalTransferServer? = null
    private var pulseBeamRemote: com.example.remote.RemoteControlServer? = null
    private var pulseBeamRunning: Boolean = false
    private var pulseBeamPortalUrl: String = ""
    private var pulseBeamPin: String = ""
    private var pulseBeamSsid: String = ""
    private var pulseBeamPassphrase: String = ""
    private var pulseBeamRequirePin: Boolean = true
    private var pulseBeamVerifyChecksums: Boolean = true
    private val pulseBeamSharedFiles = mutableListOf<com.example.model.SharedFileItem>()
    private val pulseBeamReceivedFiles = mutableListOf<com.example.model.ReceivedFileItem>()
    @Volatile private var pulseBeamActiveProgress: com.example.model.ActiveTransferProgress? = null
    private var pulseBeamProgressBar: android.widget.ProgressBar? = null
    private var pulseBeamProgressLabel: TextView? = null
    private var pulseBeamReceivedContainer: LinearLayout? = null
    private var pulseBeamSharedLabel: TextView? = null
    private var pulseBeamRemoteStatusLabel: TextView? = null

    private fun stagePulseBeamFiles(uris: List<android.net.Uri>) {
        val addedCount = uris.size
        Toast.makeText(this, "Preparing $addedCount file(s) for PulseBeam...", Toast.LENGTH_SHORT).show()
        Thread {
            for (uri in uris) {
                try {
                    try {
                        contentResolver.takePersistableUriPermission(
                            uri,
                            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    } catch (_: Exception) {}
                    var fileName = "shared_file_${System.currentTimeMillis()}"
                    var fileSize = 0L
                    contentResolver.query(
                        uri,
                        arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE),
                        null, null, null
                    )?.use { c ->
                        if (c.moveToFirst()) {
                            val nameIdx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                            val sizeIdx = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                            if (nameIdx >= 0) {
                                val n = c.getString(nameIdx)
                                if (!n.isNullOrBlank()) fileName = com.example.data.IntegrityUtils.sanitizeFileName(n)
                            }
                            if (sizeIdx >= 0 && !c.isNull(sizeIdx)) fileSize = c.getLong(sizeIdx)
                        }
                    }
                    val mime = contentResolver.getType(uri) ?: "application/octet-stream"
                    val id = java.util.UUID.randomUUID().toString()
                    val hashingItem = com.example.model.SharedFileItem(
                        id = id,
                        uri = uri,
                        name = fileName,
                        sizeBytes = fileSize,
                        mimeType = mime,
                        sha256 = null,
                        status = com.example.model.FileEntryStatus.HASHING
                    )
                    synchronized(pulseBeamSharedFiles) {
                        pulseBeamSharedFiles.add(0, hashingItem)
                    }
                    runOnUiThread { refreshPulseBeamSharedLabel() }
                    val sha = if (pulseBeamVerifyChecksums) {
                        contentResolver.openInputStream(uri)?.use { ins ->
                            com.example.data.IntegrityUtils.sha256Hex(ins)
                        }
                    } else null
                    val readyItem = hashingItem.copy(
                        sha256 = sha,
                        status = com.example.model.FileEntryStatus.READY
                    )
                    synchronized(pulseBeamSharedFiles) {
                        val idx = pulseBeamSharedFiles.indexOfFirst { it.id == id }
                        if (idx >= 0) pulseBeamSharedFiles[idx] = readyItem
                    }
                    runOnUiThread { refreshPulseBeamSharedLabel() }
                } catch (e: Exception) {
                    runOnUiThread {
                        Toast.makeText(this, "Could not stage file: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            runOnUiThread {
                refreshPulseBeamSharedLabel()
                Toast.makeText(this, "Files ready in PulseBeam portal", Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    private fun refreshPulseBeamSharedLabel() {
        val lbl = pulseBeamSharedLabel ?: return
        val (readyCount, hashingCount) = synchronized(pulseBeamSharedFiles) {
            pulseBeamSharedFiles.count { it.status == com.example.model.FileEntryStatus.READY } to
                pulseBeamSharedFiles.count { it.status == com.example.model.FileEntryStatus.HASHING }
        }
        lbl.text = if (hashingCount > 0) {
            "Shared (Phone → PC): $readyCount ready, $hashingCount hashing..."
        } else {
            "Shared (Phone → PC): $readyCount file(s)"
        }
    }

    private fun refreshPulseBeamReceivedList() {
        val container = pulseBeamReceivedContainer ?: return
        container.removeAllViews()
        val dp = resources.displayMetrics.density
        val items = synchronized(pulseBeamReceivedFiles) { pulseBeamReceivedFiles.toList() }
        if (items.isEmpty()) {
            container.addView(TextView(this).apply {
                setTextColor(colDim)
                textSize = 12.5f
                text = "No files received yet."
            })
            return
        }
        for (item in items.take(8)) {
            val row = TextView(this).apply {
                setTextColor(colText)
                textSize = 12.5f
                setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
                val badge = if (item.verified) "SHA-256 ✓" else "saved"
                text = "• ${item.name}  (${com.example.data.IntegrityUtils.formatBytes(item.sizeBytes)} · $badge)"
            }
            container.addView(row)
        }
    }

    private fun refreshPulseBeamRemoteStatus() {
        val lbl = pulseBeamRemoteStatusLabel ?: return
        val st = pulseBeamRemote?.state?.value
        lbl.text = when (st?.status) {
            com.example.remote.RemoteClientStatus.CONNECTED -> {
                val rtt = st.rttLatencyMs?.let { " · ${it} ms" } ?: ""
                "PC Remote: Connected (${st.pcName ?: st.pcHostAddress ?: "Windows"}$rtt)"
            }
            com.example.remote.RemoteClientStatus.WAITING_FOR_PC -> {
                "PC Remote: Waiting for PulseBeam-Remote.cmd..."
            }
            else -> {
                "PC Remote: Idle"
            }
        }
    }

    private fun openLocalDeviceTransferDialog() {
        val dp = resources.displayMetrics.density
        val scroll = android.widget.ScrollView(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * dp).toInt(), (10 * dp).toInt(), (18 * dp).toInt(), (10 * dp).toInt())
        }
        scroll.addView(box)

        if (!pulseBeamRunning) {
            box.addView(TextView(this).apply {
                setTextColor(colText)
                textSize = 13.5f
                text = "Private Local-Only Hotspot with X25519 + ChaCha20-Poly1305 encryption. Send/receive files and download PulseBeam-Remote.cmd directly from your PC browser—no internet or cloud."
            })
            val pinCheck = android.widget.CheckBox(this).apply {
                text = "Require 6-digit PIN"
                setTextColor(colText)
                isChecked = pulseBeamRequirePin
                setPadding(0, (10 * dp).toInt(), 0, 0)
                setOnCheckedChangeListener { _, isChecked -> pulseBeamRequirePin = isChecked }
            }
            val shaCheck = android.widget.CheckBox(this).apply {
                text = "Verify SHA-256 checksums"
                setTextColor(colText)
                isChecked = pulseBeamVerifyChecksums
                setOnCheckedChangeListener { _, isChecked -> pulseBeamVerifyChecksums = isChecked }
            }
            box.addView(pinCheck)
            box.addView(shaCheck)
            val preShareBtn = android.widget.Button(this).apply {
                text = "Stage Files (Phone → PC)"
                isAllCaps = false
                setOnClickListener { pulseBeamSendFilesLauncher.launch(arrayOf("*/*")) }
            }
            box.addView(preShareBtn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (10 * dp).toInt() })
            val sharedLbl = TextView(this).apply {
                setTextColor(colDim)
                textSize = 12.5f
                setPadding(0, (4 * dp).toInt(), 0, 0)
            }
            pulseBeamSharedLabel = sharedLbl
            box.addView(sharedLbl)
            refreshPulseBeamSharedLabel()

            val builder = AlertDialog.Builder(this, dialogTheme())
                .setTitle("Direct Hotspot (PulseBeam)")
                .setView(scroll)
                .setNegativeButton("Close", null)
                .setPositiveButton("Start Hotspot") { _, _ ->
                    startPulseBeamSession()
                }
            showStyledDialog(builder)
            return
        }

        // ACTIVE SESSION HUB
        val cmdUrl = if (pulseBeamPortalUrl.isNotEmpty()) "$pulseBeamPortalUrl/remote/PulseBeam-Remote.cmd" else "/remote/PulseBeam-Remote.cmd"
        val quickUrl = if (pulseBeamPin.isNotEmpty()) "$pulseBeamPortalUrl/?pin=$pulseBeamPin" else pulseBeamPortalUrl
        box.addView(TextView(this).apply {
            setTextColor(colText)
            textSize = 13f
            text = "SSID: $pulseBeamSsid\nPassword: $pulseBeamPassphrase\nPortal: $pulseBeamPortalUrl\nPIN: $pulseBeamPin\nCompanion: $cmdUrl"
        })

        val remoteLbl = TextView(this).apply {
            setTextColor(colAccent)
            textSize = 12.5f
            setPadding(0, (6 * dp).toInt(), 0, (4 * dp).toInt())
        }
        pulseBeamRemoteStatusLabel = remoteLbl
        box.addView(remoteLbl)
        refreshPulseBeamRemoteStatus()

        // QR viewer with Wi-Fi / Portal Quick-Link toggle
        val qrView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(0, (6 * dp).toInt(), 0, (4 * dp).toInt())
        }
        var showingWifiQr = true
        fun renderQr() {
            try {
                val payload = if (showingWifiQr) {
                    com.example.qr.QrPayloadHelper.buildWifiQrString(pulseBeamSsid, pulseBeamPassphrase)
                } else {
                    quickUrl
                }
                qrView.setImageBitmap(com.example.qr.QrPayloadHelper.generateQrBitmap(payload, 512))
            } catch (_: Exception) {}
        }
        renderQr()
        box.addView(qrView, LinearLayout.LayoutParams((190 * dp).toInt(), (190 * dp).toInt()).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })
        val qrToggleBtn = android.widget.Button(this).apply {
            text = "Show Quick-Link Portal QR"
            isAllCaps = false
            setOnClickListener {
                showingWifiQr = !showingWifiQr
                text = if (showingWifiQr) "Show Quick-Link Portal QR" else "Show Wi-Fi Join QR"
                renderQr()
            }
        }
        box.addView(qrToggleBtn)

        // File Sharing (Phone -> PC)
        val shareRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (6 * dp).toInt(), 0, 0)
        }
        shareRow.addView(android.widget.Button(this).apply {
            text = "Share Files"
            isAllCaps = false
            setOnClickListener { pulseBeamSendFilesLauncher.launch(arrayOf("*/*")) }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = (6 * dp).toInt() })
        shareRow.addView(android.widget.Button(this).apply {
            text = "Clear Shared"
            isAllCaps = false
            setOnClickListener {
                synchronized(pulseBeamSharedFiles) { pulseBeamSharedFiles.clear() }
                refreshPulseBeamSharedLabel()
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(shareRow)

        val sharedLbl = TextView(this).apply {
            setTextColor(colDim)
            textSize = 12.5f
            setPadding(0, (2 * dp).toInt(), 0, (4 * dp).toInt())
        }
        pulseBeamSharedLabel = sharedLbl
        box.addView(sharedLbl)
        refreshPulseBeamSharedLabel()

        // Remote PC Trackpad & Controls launcher
        val remoteBtn = android.widget.Button(this).apply {
            text = "Open PC Trackpad & Remote Control"
            isAllCaps = false
            setOnClickListener { openPulseBeamRemoteDialog() }
        }
        box.addView(remoteBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = (6 * dp).toInt() })

        // Live Transfer Progress
        val progBar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = android.view.View.GONE
        }
        val progLbl = TextView(this).apply {
            setTextColor(colDim)
            textSize = 12f
            visibility = android.view.View.GONE
        }
        pulseBeamProgressBar = progBar
        pulseBeamProgressLabel = progLbl
        box.addView(progBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = (8 * dp).toInt() })
        box.addView(progLbl)

        // Received Files List
        box.addView(TextView(this).apply {
            setTextColor(colText)
            textSize = 13f
            setPadding(0, (8 * dp).toInt(), 0, (2 * dp).toInt())
            text = "Received Files"
        })
        val recvContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        pulseBeamReceivedContainer = recvContainer
        box.addView(recvContainer)
        refreshPulseBeamReceivedList()

        val builder = AlertDialog.Builder(this, dialogTheme())
            .setTitle("PulseBeam Hotspot Ready")
            .setView(scroll)
            .setPositiveButton("Stop Hotspot") { _, _ ->
                stopPulseBeamSession()
                Toast.makeText(this, "Local hotspot stopped", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Hide", null)
        showStyledDialog(builder)
    }

    private fun startPulseBeamSession() {
        val hotspot = pulseBeamHotspot ?: com.example.network.LocalHotspotController(this).also {
            pulseBeamHotspot = it
        }
        if (!hotspot.hasRequiredPermission()) {
            val perm = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                android.Manifest.permission.NEARBY_WIFI_DEVICES
            } else {
                android.Manifest.permission.ACCESS_FINE_LOCATION
            }
            requestPermissions(arrayOf(perm), 4109)
            Toast.makeText(this, "Grant Wi-Fi/Location permission, then tap Start again", Toast.LENGTH_LONG).show()
            return
        }
        hotspot.start(
            onResult = { result ->
                when (result) {
                    is com.example.network.HotspotStartResult.Started -> {
                        val creds = result.credentials
                        val pin = (100000..999999).random().toString()
                        val tokenBytes = ByteArray(24)
                        java.security.SecureRandom().nextBytes(tokenBytes)
                        val remoteToken = android.util.Base64.encodeToString(
                            tokenBytes,
                            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
                        )
                        val remoteCtrl = com.example.remote.RemoteControlServer(
                            authToken = remoteToken,
                            onClipboardFromPc = { pcText ->
                                runOnUiThread {
                                    val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("PulseBeam", pcText))
                                    refreshPulseBeamRemoteStatus()
                                }
                            },
                            onClientActivity = {
                                runOnUiThread { refreshPulseBeamRemoteStatus() }
                            }
                        )
                        var remoteStarted = false
                        Thread {
                            try {
                                var resolvedIp = creds.ipAddress
                                for (attempt in 0 until 12) {
                                    val detected = com.example.network.LocalHotspotController.findHotspotIpv4Address()
                                    if (detected != null) {
                                        resolvedIp = detected
                                        break
                                    }
                                    Thread.sleep(250)
                                }
                                val (remoteTcpPort, remoteUdpPort) = remoteCtrl.start(preferredTcpPort = 8766)
                                remoteStarted = true
                                val server = com.example.network.LocalTransferServer(
                                    context = this,
                                    storageHelper = com.example.data.FileStorageHelper(this),
                                    pin = pin,
                                    requirePin = pulseBeamRequirePin,
                                    verifyChecksums = pulseBeamVerifyChecksums,
                                    sharedFilesProvider = {
                                        synchronized(pulseBeamSharedFiles) {
                                            pulseBeamSharedFiles.filter { it.status == com.example.model.FileEntryStatus.READY }
                                        }
                                    },
                                    onProgress = { progress ->
                                        pulseBeamActiveProgress = progress
                                        runOnUiThread {
                                            val bar = pulseBeamProgressBar
                                            val lbl = pulseBeamProgressLabel
                                            if (progress == null) {
                                                bar?.visibility = android.view.View.GONE
                                                lbl?.visibility = android.view.View.GONE
                                            } else {
                                                bar?.visibility = android.view.View.VISIBLE
                                                lbl?.visibility = android.view.View.VISIBLE
                                                val pct = (progress.progressFraction * 100f).toInt().coerceIn(0, 100)
                                                bar?.progress = pct
                                                val spd = com.example.data.IntegrityUtils.formatSpeed(progress.speedBytesPerSec)
                                                lbl?.text = "${progress.fileName} · $pct% ($spd)"
                                            }
                                        }
                                    },
                                    onFileReceived = { file ->
                                        synchronized(pulseBeamReceivedFiles) {
                                            pulseBeamReceivedFiles.add(0, file)
                                        }
                                        runOnUiThread {
                                            refreshPulseBeamReceivedList()
                                            Toast.makeText(this, "Received: ${file.name}", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    onClientActivity = {
                                        runOnUiThread { refreshPulseBeamRemoteStatus() }
                                    },
                                    remoteScriptProvider = {
                                        com.example.remote.WindowsCompanionScript.buildCmdScript(
                                            hostIp = resolvedIp,
                                            tcpPort = remoteTcpPort,
                                            udpPort = remoteUdpPort,
                                            token = remoteToken,
                                            e2eeKeyBase64 = android.util.Base64.encodeToString(
                                                remoteCtrl.e2eeKey,
                                                android.util.Base64.NO_WRAP
                                            )
                                        )
                                    }
                                )
                                val port = server.start(preferredPort = 8765)
                                runOnUiThread {
                                    pulseBeamRemote = remoteCtrl
                                    pulseBeamServer = server
                                    pulseBeamSsid = creds.ssid
                                    pulseBeamPassphrase = creds.passphrase
                                    pulseBeamPin = pin
                                    pulseBeamPortalUrl = "http://$resolvedIp:$port"
                                    pulseBeamRunning = true
                                    openLocalDeviceTransferDialog()
                                }
                            } catch (e: Exception) {
                                if (remoteStarted) {
                                    try { remoteCtrl.destroy() } catch (_: Exception) {}
                                }
                                try { hotspot.stop() } catch (_: Exception) {}
                                if (pulseBeamHotspot === hotspot) pulseBeamHotspot = null
                                runOnUiThread {
                                    Toast.makeText(this, "Failed to start server: ${e.message}", Toast.LENGTH_LONG).show()
                                }
                            }
                        }.start()
                    }
                    is com.example.network.HotspotStartResult.Failed -> {
                        runOnUiThread {
                            Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            },
            onStoppedUnexpectedly = {
                runOnUiThread { stopPulseBeamSession() }
            }
        )
    }

    private fun openPulseBeamRemoteDialog() {
        val remoteCtrl = pulseBeamRemote
        if (remoteCtrl == null) {
            Toast.makeText(this, "Start the PulseBeam hotspot first", Toast.LENGTH_SHORT).show()
            return
        }
        val dp = resources.displayMetrics.density
        val scroll = android.widget.ScrollView(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (10 * dp).toInt())
        }
        scroll.addView(box)

        val statusTv = TextView(this).apply {
            setTextColor(colAccent)
            textSize = 12.5f
            setPadding(0, 0, 0, (6 * dp).toInt())
        }
        pulseBeamRemoteStatusLabel = statusTv
        box.addView(statusTv)
        refreshPulseBeamRemoteStatus()

        // Velocity-accelerated Touch Trackpad (1-finger move, tap=click, 2-finger scroll)
        val motionEngine = com.example.remote.PointerMotionEngine()
        var lastX = 0f
        var lastY = 0f
        var lastTs = 0L
        var downTs = 0L
        var movedDist = 0f
        var lastTwoFingerY = 0f
        var isScrolling = false

        val trackpad = TextView(this).apply {
            text = "Touchpad\n(1-finger move · tap click · 2-finger scroll)"
            gravity = Gravity.CENTER
            setTextColor(colDim)
            textSize = 12.5f
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(android.graphics.Color.argb(32, 128, 128, 128))
                cornerRadius = 14f * dp
                setStroke((1 * dp).toInt(), android.graphics.Color.argb(90, 128, 128, 128))
            }
            setOnTouchListener { v, ev ->
                v.parent?.requestDisallowInterceptTouchEvent(true)
                when (ev.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        motionEngine.reset()
                        lastX = ev.x
                        lastY = ev.y
                        lastTs = ev.eventTime
                        downTs = ev.eventTime
                        movedDist = 0f
                        isScrolling = false
                    }
                    android.view.MotionEvent.ACTION_POINTER_DOWN -> {
                        if (ev.pointerCount >= 2) {
                            isScrolling = true
                            lastTwoFingerY = (ev.getY(0) + ev.getY(1)) * 0.5f
                        }
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        if (ev.pointerCount >= 2 && isScrolling) {
                            val avgY = (ev.getY(0) + ev.getY(1)) * 0.5f
                            val dy = avgY - lastTwoFingerY
                            lastTwoFingerY = avgY
                            val wheel = (dy * 4f).toInt()
                            if (wheel != 0) remoteCtrl.sendScroll(wheel)
                        } else if (!isScrolling) {
                            val dx = ev.x - lastX
                            val dy = ev.y - lastY
                            val dt = (ev.eventTime - lastTs).coerceAtLeast(4L)
                            lastX = ev.x
                            lastY = ev.y
                            lastTs = ev.eventTime
                            movedDist += kotlin.math.hypot(dx, dy)
                            val st = remoteCtrl.state.value
                            val delta = motionEngine.processDelta(dx, dy, dt, st.sensitivity, st.rttLatencyMs)
                            if (delta.dx != 0 || delta.dy != 0) remoteCtrl.sendMouseMove(delta.dx, delta.dy)
                        }
                    }
                    android.view.MotionEvent.ACTION_UP -> {
                        if (!isScrolling && movedDist < 12f * dp && (ev.eventTime - downTs) < 250L) {
                            remoteCtrl.sendClick("left", "click")
                        }
                        isScrolling = false
                    }
                }
                true
            }
        }
        box.addView(trackpad, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            (190 * dp).toInt()
        ))

        // Left / Right click row
        val clickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (8 * dp).toInt(), 0, 0)
        }
        clickRow.addView(android.widget.Button(this).apply {
            text = "Left Click"
            isAllCaps = false
            setOnClickListener { remoteCtrl.sendClick("left", "click") }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = (6 * dp).toInt() })
        clickRow.addView(android.widget.Button(this).apply {
            text = "Right Click"
            isAllCaps = false
            setOnClickListener { remoteCtrl.sendClick("right", "click") }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(clickRow)

        // Type & Send Text row
        val typeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (6 * dp).toInt(), 0, 0)
        }
        val textInput = EditText(this).apply {
            hint = "Type text to send to PC"
            setTextColor(colText)
            setHintTextColor(colDim)
            isSingleLine = true
        }
        typeRow.addView(textInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = (6 * dp).toInt() })
        typeRow.addView(android.widget.Button(this).apply {
            text = "Send"
            isAllCaps = false
            setOnClickListener {
                val txt = textInput.text?.toString().orEmpty()
                if (txt.isNotEmpty()) {
                    remoteCtrl.sendUnicodeText(txt)
                    textInput.setText("")
                }
            }
        })
        box.addView(typeRow)

        // Key shortcuts row
        val keysRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (6 * dp).toInt(), 0, 0)
        }
        val keyDefs = listOf(
            Triple("Enter", 0x0D, emptyList<String>()),
            Triple("Bksp", 0x08, emptyList()),
            Triple("Tab", 0x09, emptyList()),
            Triple("Esc", 0x1B, emptyList()),
            Triple("Ctrl+C", 0x43, listOf("ctrl")),
            Triple("Ctrl+V", 0x56, listOf("ctrl"))
        )
        for ((label, vk, mods) in keyDefs) {
            keysRow.addView(android.widget.Button(this).apply {
                text = label
                textSize = 10.5f
                isAllCaps = false
                setPadding(2, 0, 2, 0)
                setOnClickListener { remoteCtrl.sendVirtualKey(vk, mods) }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        box.addView(keysRow)

        // System actions row
        val sysRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (6 * dp).toInt(), 0, 0)
        }
        sysRow.addView(android.widget.Button(this).apply {
            text = "Lock PC"
            isAllCaps = false
            setOnClickListener { remoteCtrl.lockPc() }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = (4 * dp).toInt() })
        sysRow.addView(android.widget.Button(this).apply {
            text = "Start"
            isAllCaps = false
            setOnClickListener { remoteCtrl.openStartMenu() }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = (4 * dp).toInt() })
        sysRow.addView(android.widget.Button(this).apply {
            text = "Send Clip"
            isAllCaps = false
            setOnClickListener {
                val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString().orEmpty()
                if (clip.isNotEmpty()) {
                    remoteCtrl.sendClipboardToPc(clip)
                    Toast.makeText(this@MainActivity, "Sent clipboard to PC", Toast.LENGTH_SHORT).show()
                }
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(sysRow)

        // Quick Launch PC Apps (matches standalone RemoteAppShortcut list)
        box.addView(TextView(this).apply {
            setTextColor(colText)
            textSize = 12.5f
            setPadding(0, (8 * dp).toInt(), 0, (4 * dp).toInt())
            text = "Launch PC Apps"
        })
        val apps = com.example.remote.defaultRemoteApps()
        var i = 0
        while (i < apps.size) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (j in 0 until 4) {
                val app = apps.getOrNull(i + j)
                if (app != null) {
                    row.addView(android.widget.Button(this).apply {
                        text = app.label
                        textSize = 10.5f
                        isAllCaps = false
                        setPadding(2, 0, 2, 0)
                        setOnClickListener {
                            remoteCtrl.launchApp(app)
                            Toast.makeText(this@MainActivity, "Launching ${app.label}", Toast.LENGTH_SHORT).show()
                        }
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                }
            }
            box.addView(row)
            i += 4
        }

        showStyledDialog(
            AlertDialog.Builder(this, dialogTheme())
                .setTitle("PulseBeam Remote Control")
                .setView(scroll)
                .setPositiveButton("Close", null)
        )
    }

    private fun stopPulseBeamSession() {
        pulseBeamRunning = false
        pulseBeamPortalUrl = ""
        pulseBeamPin = ""
        pulseBeamSsid = ""
        pulseBeamPassphrase = ""
        pulseBeamActiveProgress = null
        pulseBeamProgressBar = null
        pulseBeamProgressLabel = null
        pulseBeamReceivedContainer = null
        pulseBeamSharedLabel = null
        pulseBeamRemoteStatusLabel = null
        try { pulseBeamServer?.stop() } catch (_: Exception) {}
        pulseBeamServer = null
        try { pulseBeamRemote?.destroy() } catch (_: Exception) {}
        pulseBeamRemote = null
        try { pulseBeamHotspot?.stop() } catch (_: Exception) {}
        pulseBeamHotspot = null
    }

    override fun onDestroy() {
        try { dismissThreeDotMenu(immediate = true) } catch (_: Exception) {}
        try { deviceConnectController.shutdown() } catch (_: Exception) {}
        try { stopPulseBeamSession() } catch (_: Exception) {}
        try { musicSleepTimer.cancel() } catch (_: Exception) {}
        if (!isFinishing) {
            // The SYSTEM destroyed us (memory, config change, picker round-trip).
            // That is not an exit - wiping data and killing the process here
            // is what made the app "crash and close" after picking a file.
            if (instance === this) instance = null
            try { webView.removeCallbacks(glowRunnable) } catch (_: Throwable) {}
            musicStop()
        super.onDestroy()
            return
        }
        try { splitPreviewController.destroy() } catch (_: Exception) {}
        try { articleTranslateController.destroy() } catch (_: Exception) {}
        try { readerTtsController.destroy() } catch (_: Exception) {}
        BrowserApp.rotateSessionToken()
        UniversalDownloadService.resetForNewSession(this)
        downloadPillHandler.removeCallbacks(hideDownloadPillRunnable)
        undoHandler.removeCallbacks(hideUndoRunnable)
        undoHandler.removeCallbacks(undoTickRunnable)
        networkCallback?.let {
            try {
                getSystemService(ConnectivityManager::class.java)
                    ?.unregisterNetworkCallback(it)
            } catch (_: Exception) {
            }
        }
        networkCallback = null

        try { unregisterReceiver(downloadCompleteReceiver) } catch (_: Exception) {}
        try { unregisterReceiver(pipReceiver) } catch (_: Exception) {}
        try { unregisterReceiver(mediaControlReceiver) } catch (_: Exception) {}
        if (instance === this) instance = null
        PlaybackService.mediaCallback = null

        webView.removeCallbacks(blankCheckRunnable)
        webView.removeCallbacks(mediaPoll)
        webView.removeCallbacks(glowRunnable)
        stopStreamVisualizer()
        musicStop()
        PlaybackService.releaseSharedSession()
        fgMediaSession = null
        cancelForegroundNotification()
        stopPlaybackService()
        // v66: tabs live in memory only - drop them so nothing survives exit
        tabs.clear()
        PrivacyShieldModule.rotateSession()
        synchronized(tabThumbnails) { tabThumbnails.clear() }
        closeBlobStream()
        try { weatherScope?.cancel() } catch (_: Exception) {}
        weatherScope = null
        try { closeWeatherOverlay() } catch (_: Exception) {}
        try { homeVoiceManager?.destroy() } catch (_: Exception) {}
        homeVoiceManager = null
        try { homeVoiceScope?.cancel() } catch (_: Exception) {}
        homeVoiceScope = null
        try { popupCaptureWebView?.destroy() } catch (_: Exception) {}
        popupCaptureWebView = null

        webView.clearCache(true)
        webView.clearFormData()
        webView.clearHistory()
        try { WebStorage.getInstance().deleteAllData() } catch (_: Exception) {}
        if (incognitoMode) {
            BrowserPrivacyExtras.clearWebStorageAndCookies(null)
        }
        webView.destroy()

        cleanDir(cacheDir)
        cleanDir(codeCacheDir)
        externalCacheDir?.let { cleanDir(it) }

        // v44: restored from v39 — deep-clean the heavy Chromium folders that
        // survive the wipes above, then hard-kill the process so nothing
        // lingers in RAM after exit (zero background memory).
        try {
            val dataDir = File(applicationInfo.dataDir)
            val webviewDir = File(dataDir, "app_webview")
            cleanChromiumCache(webviewDir)
            if (incognitoMode) {
                BrowserPrivacyExtras.purgeIncognitoDiskFiles(dataDir)
            }
        } catch (_: Exception) {}
        super.onDestroy()
        if (!UniversalDownloadService.hasActiveDownloads()) {
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }


    // ---- v120: real app icons on the home page -------------------------
    // Reads the launcher icon of the Google apps already installed on this
    // device and hands them to the home page. This is what the system
    // launcher does - an app's own icon is shown to represent that app.
    // Nothing is copied into this app, nothing is fetched, nothing expires:
    // the icons come from the apps on the phone and live as long as they do.
    // Guarded end to end - if a package is absent, that tile just falls back.
    private fun injectAppIcons() {
        val targets = mapOf(
            "www.google.com"      to "com.google.android.googlequicksearchbox",
            "maps.google.com"     to "com.google.android.apps.maps",
            "meet.google.com"     to "com.google.android.apps.tachyon",
            "photos.google.com"   to "com.google.android.apps.photos",
            "mail.google.com"     to "com.google.android.gm",
            "calendar.google.com" to "com.google.android.calendar",
            "www.youtube.com"     to "com.google.android.youtube",
            "drive.google.com"    to "com.google.android.apps.docs"
        )
        Thread {
            val out = LinkedHashMap<String, String>()
            for ((host, pkg) in targets) {
                try {
                    val d = packageManager.getApplicationIcon(pkg)
                    val size = 128
                    val bmp = android.graphics.Bitmap.createBitmap(
                        size, size, android.graphics.Bitmap.Config.ARGB_8888
                    )
                    val canvas = android.graphics.Canvas(bmp)
                    d.setBounds(0, 0, size, size)
                    d.draw(canvas)
                    val bos = java.io.ByteArrayOutputStream()
                    bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bos)
                    out[host] = "data:image/png;base64," +
                        android.util.Base64.encodeToString(
                            bos.toByteArray(), android.util.Base64.NO_WRAP
                        )
                    bmp.recycle()
                } catch (_: Exception) {
                }
            }
            if (out.isEmpty()) return@Thread
            val json = org.json.JSONObject(out as Map<*, *>).toString()
            val dbg = org.json.JSONObject(out.mapValues { "app" }).toString()
            webView.post {
                try {
                    webView.evaluateJavascript(
                        "window.phSetIcons && phSetIcons(" + json + ");", null
                    )
                    webView.evaluateJavascript(
                        "window.phDebug && phDebug(" + dbg + ");", null
                    )
                } catch (_: Exception) {
                }
            }
        }.start()
    }

    private fun cleanDir(dir: File?) {
        if (dir != null && dir.isDirectory) {
            dir.listFiles()?.forEach { file ->
                val name = file.name.lowercase()
                // Never touch Chromium / WebView internal cache folders and index files
                if (name == "webview" || name == "app_webview" || name == "org.chromium.android_webview" ||
                    name == "default" || name.contains("cache")) {
                    return@forEach
                }
                if (file.isDirectory) cleanDir(file)
                file.delete()
            }
        }
    }

    // v39/v44: deep Chromium cache clean — "Cache" substring-matches GPUCache,
    // Code Cache and Cache; "Service Worker" matches SW storage.
    private fun cleanChromiumCache(dir: File) {
        val targets = listOf("Cache", "Service Worker")
        dir.listFiles()?.forEach { file ->
            if (file.isDirectory) {
                if (targets.any { file.name.contains(it, ignoreCase = true) }) {
                    file.deleteRecursively()
                } else {
                    cleanChromiumCache(file)
                }
            }
        }
    }
}
