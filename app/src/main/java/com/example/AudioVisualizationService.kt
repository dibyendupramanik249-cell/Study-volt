package com.example

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.media.audiofx.Visualizer
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Process
import android.os.SystemClock

/**
 * Real-time audio visualization service powered by the Android Visualizer API.
 * Captures global audio output FFT + Peak/RMS measurements on an audio-priority
 * worker thread and publishes single-consume BeatFrame intensity & frequency levels
 * for the browser's Edge Glow and Disk Visualizer UI.
 */
class AudioVisualizationService : Service() {

    companion object {
        const val ACTION_START = "com.pulsehorizon.browser.ACTION_START_VIS"
        const val ACTION_STOP = "com.pulsehorizon.browser.ACTION_STOP_VIS"
        const val ACTION_RESTART = "com.pulsehorizon.browser.ACTION_RESTART_VIS"

        @Volatile
        var instance: AudioVisualizationService? = null
            private set

        private val sharedProcessor = StreamBeatProcessor()

        @Volatile
        private var capturingActive = false

        @Volatile
        private var startedAtMs = 0L

        @Volatile
        private var lastCallbackAtMs = 0L

        fun consumePendingVisFrame(nowMs: Long, maxAgeMs: Long = 1600L): StreamBeatProcessor.BeatFrame? {
            return sharedProcessor.consumePendingVisFrame(nowMs, maxAgeMs)
        }

        fun consumePendingWebFrame(nowMs: Long, maxAgeMs: Long = 1600L): StreamBeatProcessor.BeatFrame? {
            return sharedProcessor.consumePendingWebFrame(nowMs, maxAgeMs)
        }

        fun hasRecentSignal(nowMs: Long, maxAgeMs: Long = 1600L): Boolean {
            return sharedProcessor.hasRecentSignal(nowMs, maxAgeMs)
        }

        fun hasRecentVisSignal(nowMs: Long, maxAgeMs: Long = 1600L): Boolean {
            return sharedProcessor.hasRecentVisSignal(nowMs, maxAgeMs)
        }

        fun hasRecentActiveWebPcmSignal(nowMs: Long, maxAgeMs: Long = 350L): Boolean {
            return sharedProcessor.hasRecentActiveWebPcmSignal(nowMs, maxAgeMs)
        }

        fun feedWebPcmBassRms(bassRms: Float, fullRms: Float, nowMs: Long) {
            sharedProcessor.processWebPcmBassRms(bassRms, fullRms, nowMs)
        }

        fun feedWebAudioBands(bass: Float, lowMid: Float, full: Float, nowMs: Long) {
            sharedProcessor.processWebAudio(bass, lowMid, full, nowMs)
        }

        fun isCapturing(): Boolean = capturingActive

        fun isStalled(nowMs: Long): Boolean {
            if (!capturingActive) return false
            val started = startedAtMs
            val lastCb = lastCallbackAtMs
            return started > 0L && (nowMs - started > 3000L) && (nowMs - lastCb > 2500L)
        }

        fun resetProcessor() {
            sharedProcessor.reset()
        }
    }

    private val visualizerLock = Any()
    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null
    private var visualizer: Visualizer? = null
    private val peakRms = Visualizer.MeasurementPeakRms()
    @Volatile private var measurementSupported = true

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        val thread = HandlerThread("PulseAudioVisualizer", Process.THREAD_PRIORITY_AUDIO).apply {
            start()
        }
        workerThread = thread
        workerHandler = Handler(thread.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopCapture()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RESTART -> {
                workerHandler?.post {
                    stopCaptureInternal()
                    startCaptureInternal()
                }
            }
            else -> {
                workerHandler?.post {
                    startCaptureInternal()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        workerHandler?.removeCallbacksAndMessages(null)
        stopCaptureInternal()
        try { workerThread?.quitSafely() } catch (_: Throwable) {}
        workerThread = null
        workerHandler = null
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    private fun stopCapture() {
        val handler = workerHandler
        if (handler != null) {
            handler.post { stopCaptureInternal() }
        } else {
            stopCaptureInternal()
        }
    }

    private fun startCaptureInternal() {
        if (capturingActive && visualizer != null) return
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        try {
            val v = Visualizer(0)
            val range = Visualizer.getCaptureSizeRange()
            // 1024 samples (~21.3 ms @ 48 kHz = 46.9 Hz/bin) gives clean sub-150 Hz
            // resolution matching BeatAnalyzer's 150 Hz low-pass while covering more
            // of each 25-50 ms Visualizer callback interval so short kicks aren't missed.
            val capSize = 1024.coerceIn(range[0], range[1])
            v.captureSize = capSize
            try { v.scalingMode = Visualizer.SCALING_MODE_NORMALIZED } catch (_: Throwable) {}
            measurementSupported = try {
                v.measurementMode = Visualizer.MEASUREMENT_MODE_PEAK_RMS
                true
            } catch (_: Throwable) {
                false
            }
            val rate = Visualizer.getMaxCaptureRate().coerceIn(15000, 40000)
            v.setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                override fun onWaveFormDataCapture(
                    visualizer: Visualizer?,
                    waveform: ByteArray?,
                    samplingRate: Int
                ) {
                    // Frequency-domain FFT + PeakRms handles beat tracking cleanly.
                }

                override fun onFftDataCapture(
                    visualizer: Visualizer?,
                    fft: ByteArray?,
                    samplingRate: Int
                ) {
                    if (fft == null || fft.size < 8) return
                    val nowMs = SystemClock.uptimeMillis()
                    lastCallbackAtMs = nowMs

                    var peakMb = -9600
                    var rmsMb = -9600
                    var hasPeakRms = false
                    if (visualizer != null && measurementSupported) {
                        try {
                            if (visualizer.getMeasurementPeakRms(peakRms) == Visualizer.SUCCESS) {
                                peakMb = peakRms.mPeak.coerceIn(-9600, 0)
                                rmsMb = peakRms.mRms.coerceIn(-9600, 0)
                                hasPeakRms = peakRms.mPeak in -9000..100 && peakRms.mRms in -9500..100
                            }
                        } catch (_: Throwable) {
                            measurementSupported = false
                        }
                    }

                    sharedProcessor.processVisualizerFft(
                        fft = fft,
                        capSize = capSize,
                        samplingRateMilliHz = samplingRate,
                        peakMb = peakMb,
                        rmsMb = rmsMb,
                        hasPeakRms = hasPeakRms,
                        nowMs = nowMs
                    )
                }
            }, rate, false, true)
            v.enabled = true
            visualizer = v
            val nowMs = SystemClock.uptimeMillis()
            startedAtMs = nowMs
            lastCallbackAtMs = nowMs
            capturingActive = true
        } catch (_: Throwable) {
            stopCaptureInternal()
        }
    }

    private fun stopCaptureInternal() {
        synchronized(visualizerLock) {
            capturingActive = false
            startedAtMs = 0L
            lastCallbackAtMs = 0L
            try {
                visualizer?.enabled = false
                visualizer?.release()
            } catch (_: Throwable) {}
            visualizer = null
        }
    }
}
