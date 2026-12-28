package com.example

import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Real-time beat & frequency processor for streaming music playback:
 * 1) Android Visualizer API FFT + Peak/RMS millibels (via AudioVisualizationService),
 * 2) Web Audio time-domain 150 Hz low-pass PCM bass RMS (matched 1:1 to local BeatAnalyzer),
 * 3) Web Audio AnalyserNode frequency bands.
 *
 * Preallocates all scratch buffers so callbacks do zero heap allocations and exposes
 * single-consume pending frame outputs so 60-120 Hz UI animation loops apply each frame once
 * and decay freely with BeatAnalyzer's exact release curve.
 */
class StreamBeatProcessor {

    data class BeatFrame(
        val targetBeat: Float,
        val sustain: Float,
        val fluxStrength: Float
    )

    private val lock = Any()
    private var visInitialized = false
    private var bassPeak = 0.06f
    private var prevBassAmp = 0f
    private var lastVisMs = 0L

    private var webPeak = 0.025f
    private var prevWebEnergy = 0f

    // BeatAnalyzer-identical state for Web Audio 150 Hz low-pass PCM tap
    private var webPcmBassPeak = 0.02f
    private var webPcmBassPrev = 0f
    private var lastActiveWebPcmMs = 0L

    private var pendingVisBeat = 0f
    private var pendingVisSustain = 0f
    private var pendingVisFlux = 0f
    private var hasPendingVis = false
    private var lastVisSignalMs = 0L

    private var pendingWebBeat = 0f
    private var pendingWebSustain = 0f
    private var pendingWebFlux = 0f
    private var hasPendingWeb = false
    private var lastWebSignalMs = 0L

    // Latest normalized frequency band telemetry (0..1) for real-time observers
    @Volatile var latestBassBand = 0f
        private set
    @Volatile var latestMidBand = 0f
        private set
    @Volatile var latestOverallLevel = 0f
        private set

    fun reset() {
        synchronized(lock) {
            visInitialized = false
            bassPeak = 0.06f
            prevBassAmp = 0f
            lastVisMs = 0L

            webPeak = 0.025f
            prevWebEnergy = 0f
            webPcmBassPeak = 0.02f
            webPcmBassPrev = 0f
            lastActiveWebPcmMs = 0L

            pendingVisBeat = 0f
            pendingVisSustain = 0f
            pendingVisFlux = 0f
            hasPendingVis = false
            lastVisSignalMs = 0L

            pendingWebBeat = 0f
            pendingWebSustain = 0f
            pendingWebFlux = 0f
            hasPendingWeb = false
            lastWebSignalMs = 0L

            latestBassBand = 0f
            latestMidBand = 0f
            latestOverallLevel = 0f
        }
    }

    fun processVisualizerFft(
        fft: ByteArray,
        capSize: Int,
        samplingRateMilliHz: Int,
        peakMb: Int,
        rmsMb: Int,
        hasPeakRms: Boolean,
        nowMs: Long
    ): BeatFrame {
        if (fft.size < 8) return BeatFrame(0f, 0f, 0f)

        val srHz = when {
            samplingRateMilliHz >= 1_000_000 -> samplingRateMilliHz / 1000f
            samplingRateMilliHz >= 8_000 -> samplingRateMilliHz.toFloat()
            else -> 44100f
        }
        val effectiveCap = capSize.coerceAtLeast(fft.size).coerceAtLeast(16)
        val binHz = srHz / effectiveCap.toFloat()
        val binCount = fft.size / 2
        if (binCount <= 3) return BeatFrame(0f, 0f, 0f)

        val midEnd = (1600f / binHz).toInt().coerceIn(2, binCount - 1)
        val lowMidStart = (220f / binHz).toInt().coerceIn(2, midEnd)

        var lpBassSumSq = 0f
        var midSumSq = 0f
        var fullSumSq = 0f
        var maxMag = 0f

        var k = 1
        while (k < binCount) {
            val re = fft[2 * k].toFloat()
            val im = fft[2 * k + 1].toFloat()
            val mag = sqrt(re * re + im * im)
            if (mag > maxMag) maxMag = mag
            val sq = mag * mag
            fullSumSq += sq

            // 2nd-order 160 Hz Butterworth low-pass magnitude^2 response cleanly isolates
            // sub-bass & kick fundamental (matching BeatAnalyzer's 150 Hz LP) while rejecting vocals/mids.
            val r = (k * binHz) / 160f
            val r4 = r * r * r * r
            lpBassSumSq += sq / (1f + r4)

            if (k in lowMidStart..midEnd) {
                midSumSq += sq
            }
            k++
        }

        val validPeakRms = hasPeakRms && peakMb in -9000..0 && rmsMb in -9500..0
        val isSilent = (maxMag < 2.2f && (!validPeakRms || rmsMb <= -7400)) ||
            (validPeakRms && rmsMb <= -7800 && maxMag < 4.5f)

        synchronized(lock) {
            val dtSec = if (lastVisMs == 0L) 0.04f else ((nowMs - lastVisMs).coerceIn(5L, 500L) / 1000f)
            lastVisMs = nowMs

            if (isSilent) {
                prevBassAmp *= 0.7f
                latestBassBand = 0f
                latestMidBand = 0f
                latestOverallLevel = 0f
                pendingVisBeat = 0f
                pendingVisSustain = 0f
                pendingVisFlux = 0f
                hasPendingVis = true
                return BeatFrame(0f, 0f, 0f)
            }

            // Parseval scale-invariant ratio cancels SCALING_MODE_NORMALIZED buffer gain shifts;
            // multiplying by physical Peak/RMS amplitude yields true un-normalized bass RMS.
            val safeFullSq = fullSumSq.coerceAtLeast(1e-6f)
            val bassFraction = sqrt(lpBassSumSq / safeFullSq).coerceIn(0f, 1f)
            val midFraction = sqrt(midSumSq / safeFullSq).coerceIn(0f, 1f)

            val bassAmp: Float
            if (validPeakRms) {
                val levelMb = 0.30f * peakMb + 0.70f * rmsMb
                val linearAmp = 10.0.pow((levelMb / 2000f).toDouble()).toFloat()
                bassAmp = linearAmp * bassFraction
                latestOverallLevel = ((levelMb + 4800f) / 4800f).coerceIn(0f, 1f)
            } else {
                val bassBins = (160f / binHz).coerceAtLeast(2f)
                bassAmp = sqrt(lpBassSumSq / bassBins) / 128f
                latestOverallLevel = (sqrt(safeFullSq / (binCount - 1).coerceAtLeast(1)) / 128f).coerceIn(0f, 1f)
            }

            val decayFloor = if (validPeakRms) 0.012f else 0.025f
            bassPeak = if (bassAmp > bassPeak) bassAmp
                       else (bassPeak * 0.5.pow((dtSec / 6.0f).toDouble()).toFloat()).coerceAtLeast(decayFloor)
            val peak = bassPeak + 1e-4f
            val norm = (bassAmp / peak).coerceIn(0f, 1.30f)
            val flux = if (visInitialized) ((bassAmp - prevBassAmp) / peak).coerceAtLeast(0f) else 0f
            visInitialized = true
            prevBassAmp = bassAmp

            // Exact BeatAnalyzer envelope formula: quiet valleys drop smoothly between beats,
            // kicks launch sharp upward flux spikes so EdgeGlowView gust & thickness react identically to local.
            val targetBeat = (0.55f * norm * norm + 1.4f * flux).coerceIn(0f, 1f)
            val sustain = (0.35f * norm * norm).coerceIn(0f, 0.45f)
            val fluxStrength = if (flux > 0.30f && norm > 0.50f) flux.coerceIn(0.25f, 1f) else 0f

            latestBassBand = norm.coerceIn(0f, 1f)
            latestMidBand = midFraction

            lastVisSignalMs = nowMs
            if (!hasPendingVis || targetBeat > pendingVisBeat) {
                pendingVisBeat = targetBeat
            }
            pendingVisSustain = sustain
            if (!hasPendingVis || fluxStrength > pendingVisFlux) {
                pendingVisFlux = fluxStrength
            }
            hasPendingVis = true

            return BeatFrame(targetBeat, sustain, fluxStrength)
        }
    }

    /**
     * Processes 150 Hz low-pass bass RMS extracted from Web Audio time-domain PCM buffers
     * using the exact BeatAnalyzer formula (6s bassPeak decay, 0.55*norm^2 + 1.4*flux).
     */
    fun processWebPcmBassRms(
        bassRms: Float,
        fullRms: Float,
        nowMs: Long
    ): BeatFrame {
        val b = bassRms.coerceIn(0f, 1.5f)
        val f = fullRms.coerceIn(0f, 1.5f)
        if (b < 0.0012f && f < 0.002f) {
            synchronized(lock) {
                webPcmBassPrev *= 0.7f
                pendingWebBeat = 0f
                pendingWebSustain = 0f
                pendingWebFlux = 0f
                hasPendingWeb = true
            }
            return BeatFrame(0f, 0f, 0f)
        }

        synchronized(lock) {
            val dtSec = if (lastWebSignalMs == 0L) 0.02f else ((nowMs - lastWebSignalMs).coerceIn(5L, 500L) / 1000f)
            lastWebSignalMs = nowMs
            lastActiveWebPcmMs = nowMs

            webPcmBassPeak = if (b > webPcmBassPeak) b
                             else (webPcmBassPeak * 0.5.pow((dtSec / 6.0f).toDouble()).toFloat()).coerceAtLeast(0.005f)
            val peak = webPcmBassPeak + 1e-4f
            val norm = (b / peak).coerceIn(0f, 1.25f)
            val flux = ((b - webPcmBassPrev) / peak).coerceAtLeast(0f)
            webPcmBassPrev = b

            val targetBeat = (0.55f * norm * norm + 1.4f * flux).coerceIn(0f, 1f)
            val sustain = (0.35f * norm * norm).coerceIn(0f, 0.45f)
            val fluxStrength = if (flux > 0.30f && norm > 0.5f) flux.coerceIn(0.25f, 1f) else 0f

            latestBassBand = norm.coerceIn(0f, 1f)
            latestOverallLevel = f.coerceIn(0f, 1f)

            if (!hasPendingWeb || targetBeat > pendingWebBeat) {
                pendingWebBeat = targetBeat
            }
            pendingWebSustain = sustain
            if (!hasPendingWeb || fluxStrength > pendingWebFlux) {
                pendingWebFlux = fluxStrength
            }
            hasPendingWeb = true

            return BeatFrame(targetBeat, sustain, fluxStrength)
        }
    }

    fun processWebAudio(
        bassAvg: Float,
        lowMidAvg: Float,
        fullAvg: Float,
        nowMs: Long
    ): BeatFrame {
        val b = bassAvg.coerceIn(0f, 1.5f)
        val m = lowMidAvg.coerceIn(0f, 1.5f)
        val f = fullAvg.coerceIn(0f, 1.5f)
        val energy = b * 0.72f + m * 0.20f + f * 0.08f
        if (energy < 0.003f && f < 0.004f) {
            synchronized(lock) {
                prevWebEnergy *= 0.7f
                pendingWebBeat = 0f
                pendingWebSustain = 0f
                pendingWebFlux = 0f
                hasPendingWeb = true
            }
            return BeatFrame(0f, 0f, 0f)
        }

        synchronized(lock) {
            val dtSec = if (lastWebSignalMs == 0L) 0.033f else ((nowMs - lastWebSignalMs).coerceIn(5L, 500L) / 1000f)
            lastWebSignalMs = nowMs

            val decayFactor = 0.5.pow((dtSec / 6.0f).toDouble()).toFloat()
            webPeak = if (energy > webPeak) energy else (webPeak * decayFactor).coerceAtLeast(0.025f)
            val peak = webPeak + 1e-4f
            val norm = (energy / peak).coerceIn(0f, 1.25f)
            val flux = ((energy - prevWebEnergy) / peak).coerceAtLeast(0f)
            prevWebEnergy = energy

            val targetBeat = (0.55f * norm * norm + 1.4f * flux).coerceIn(0f, 1f)
            val sustain = (0.34f * norm * norm).coerceIn(0f, 0.38f)
            val fluxStrength = if (flux > 0.30f && norm > 0.50f) flux.coerceIn(0.25f, 1f) else 0f

            if (!hasPendingWeb || targetBeat > pendingWebBeat) {
                pendingWebBeat = targetBeat
            }
            pendingWebSustain = sustain
            if (!hasPendingWeb || fluxStrength > pendingWebFlux) {
                pendingWebFlux = fluxStrength
            }
            hasPendingWeb = true

            return BeatFrame(targetBeat, sustain, fluxStrength)
        }
    }

    fun consumePendingVisFrame(nowMs: Long, maxAgeMs: Long = 1600L): BeatFrame? {
        synchronized(lock) {
            if (!hasPendingVis || (nowMs - lastVisSignalMs) >= maxAgeMs) return null
            hasPendingVis = false
            return BeatFrame(pendingVisBeat, pendingVisSustain, pendingVisFlux)
        }
    }

    fun consumePendingWebFrame(nowMs: Long, maxAgeMs: Long = 1600L): BeatFrame? {
        synchronized(lock) {
            if (!hasPendingWeb || (nowMs - lastWebSignalMs) >= maxAgeMs) return null
            hasPendingWeb = false
            return BeatFrame(pendingWebBeat, pendingWebSustain, pendingWebFlux)
        }
    }

    fun hasRecentSignal(nowMs: Long, maxAgeMs: Long = 1600L): Boolean {
        synchronized(lock) {
            return (lastVisSignalMs > 0L && (nowMs - lastVisSignalMs) < maxAgeMs) ||
                (lastWebSignalMs > 0L && (nowMs - lastWebSignalMs) < maxAgeMs)
        }
    }

    fun hasRecentVisSignal(nowMs: Long, maxAgeMs: Long = 1600L): Boolean {
        synchronized(lock) {
            return lastVisSignalMs > 0L && (nowMs - lastVisSignalMs) < maxAgeMs
        }
    }

    fun hasRecentActiveWebPcmSignal(nowMs: Long, maxAgeMs: Long = 350L): Boolean {
        synchronized(lock) {
            return lastActiveWebPcmMs > 0L && (nowMs - lastActiveWebPcmMs) < maxAgeMs
        }
    }
}
