package com.example

import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.SweepGradient
import android.os.SystemClock
import android.view.View

/**
 * DISK VISUALISER
 * ===============
 * Mode 1: Center visualizer only.
 * Mode 2: Center visualizer + outer screen edge glow.
 *
 * Supports multiple visual templates via [VisualizerTemplateRenderer],
 * dynamic track album-art/metadata color palettes, and optional
 * hardware-accelerated motion smoothing for fluid state transitions.
 *
 * Beat detection and beat reaction curves remain strictly unaltered.
 */
class DiskVisualizerView(context: Context) : View(context) {

    enum class Mode {
        DISK,           // Mode 1: Centre visualizer only
        DISK_AND_EDGE   // Mode 2: Centre visualizer + outer screen edge
    }

    private companion object {
        const val TEMPLATE_TRANSITION_MS = 320L
        const val MODE_TRANSITION_MS = 260L
        const val COLOR_TRANSITION_MS = 420L
    }

    var mode: Mode = Mode.DISK
        set(value) {
            if (field == value) return
            field = value
            val targetEdge = if (value == Mode.DISK_AND_EDGE) 1f else 0f
            if (motionSmoothingEnabled) {
                edgeStartBlend = currentEdgeBlend
                edgeTargetBlend = targetEdge
                edgeTransitionStartMs = SystemClock.uptimeMillis()
            } else {
                edgeStartBlend = targetEdge
                edgeTargetBlend = targetEdge
                currentEdgeBlend = targetEdge
                edgeTransitionStartMs = 0L
            }
            invalidate()
        }

    var template: VisualizerTemplate = VisualizerTemplate.NEON_VINYL
        set(value) {
            if (field == value) return
            val prev = field
            field = value
            if (motionSmoothingEnabled && width > 0 && height > 0) {
                outgoingTemplate = prev
                templateTransitionStartMs = SystemClock.uptimeMillis()
                templateTransitionProgress = 0f
            } else {
                outgoingTemplate = null
                templateTransitionProgress = 1f
            }
            invalidate()
        }

    /**
     * Enables GPU hardware layer compositing and smooth ease-out interpolation
     * across template switches, mode changes, and album palette transitions.
     * Does not alter beat detection or beat amplitude reactivity.
     */
    var motionSmoothingEnabled: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            applyHardwareLayerMode()
            if (!value) {
                outgoingTemplate = null
                templateTransitionProgress = 1f
                val targetEdge = if (mode == Mode.DISK_AND_EDGE) 1f else 0f
                currentEdgeBlend = targetEdge
                edgeStartBlend = targetEdge
                edgeTargetBlend = targetEdge
                edgeTransitionStartMs = 0L

                fromPalette = targetPalette
                displayedPalette = targetPalette
                fromSweepColors = targetSweepColors
                currentSweepColors = targetSweepColors
                colorTransitionStartMs = 0L
                applySweepColors(currentSweepColors)
            }
            invalidate()
        }

    // Colour control: null = use dynamic track palette (if enabled) or rainbow; Int = manual preset
    var customColor: Int? = null
        set(value) {
            field = value
            triggerColorTransition(animate = motionSmoothingEnabled)
            invalidate()
        }

    // Dynamic album art / track metadata palette toggle (active when customColor == null)
    var useTrackPalette: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            triggerColorTransition(animate = motionSmoothingEnabled)
            invalidate()
        }

    var trackPalette: VisualizerColorPalette? = null
        private set

    fun setTrackPalette(palette: VisualizerColorPalette?, animate: Boolean = motionSmoothingEnabled) {
        trackPalette = palette
        triggerColorTransition(animate = animate && motionSmoothingEnabled)
        invalidate()
    }

    // Vibration slider multiplier: default 1.0f (0.0f to 2.5f)
    var vibrationMultiplier: Float = 1.0f

    var timeScale: Float = 1.0f

    private val positions = floatArrayOf(
        0.00f, 0.04f, 0.08f, 0.12f, 0.16f, 0.20f, 0.24f, 0.28f, 0.32f, 0.36f, 0.40f, 1.00f
    )

    private val renderState = VisualizerTemplateRenderer.RenderState()
    private val matrix = Matrix()
    private var diskSweepShader: SweepGradient? = null

    // Hardware-accelerated transition state (purely visual state transitions)
    private var outgoingTemplate: VisualizerTemplate? = null
    private var templateTransitionStartMs = 0L
    private var templateTransitionProgress = 1f

    private var currentEdgeBlend = 0f
    private var edgeStartBlend = 0f
    private var edgeTargetBlend = 0f
    private var edgeTransitionStartMs = 0L

    private var fromPalette: VisualizerColorPalette? = null
    private var targetPalette: VisualizerColorPalette? = null
    private var displayedPalette: VisualizerColorPalette? = null
    private var fromSweepColors: IntArray = VisualizerTemplateRenderer.buildSweepColors(null, null)
    private var targetSweepColors: IntArray = fromSweepColors
    private var currentSweepColors: IntArray = fromSweepColors.copyOf()
    private var colorTransitionStartMs = 0L

    // Wave state variables (exact original beat reactivity)
    private var travelAngle = 0f
    private var wavePhase = 0f
    private var tremorPhase = 0f
    private var windLevel = 0f
    private var lastBeat = 0f
    private var gust = 0f
    private var pulseLevel = 0.22f
    private var baseThickness = 0f

    // Callback on beat hit for haptics
    var onBeatHitListener: ((strength: Float) -> Unit)? = null

    init {
        baseThickness = 12f * resources.displayMetrics.density
        applyHardwareLayerMode()
    }

    private fun applyHardwareLayerMode() {
        setLayerType(if (motionSmoothingEnabled) LAYER_TYPE_HARDWARE else LAYER_TYPE_NONE, null)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applySweepColors(currentSweepColors)
    }

    private fun activeTargetPalette(): VisualizerColorPalette? {
        return if (customColor == null && useTrackPalette) trackPalette else null
    }

    private fun triggerColorTransition(animate: Boolean) {
        val nextPalette = activeTargetPalette()
        val nextSweep = VisualizerTemplateRenderer.buildSweepColors(customColor, nextPalette)
        if (!animate || width <= 0 || height <= 0) {
            fromPalette = nextPalette
            targetPalette = nextPalette
            displayedPalette = nextPalette
            fromSweepColors = nextSweep
            targetSweepColors = nextSweep
            currentSweepColors = nextSweep.copyOf()
            colorTransitionStartMs = 0L
            applySweepColors(currentSweepColors)
        } else {
            fromPalette = displayedPalette ?: fallbackSpectrumPalette()
            targetPalette = nextPalette
            fromSweepColors = currentSweepColors.copyOf()
            targetSweepColors = nextSweep
            colorTransitionStartMs = SystemClock.uptimeMillis()
        }
    }

    private fun fallbackSpectrumPalette(): VisualizerColorPalette {
        return VisualizerColorPalette(
            primary = android.graphics.Color.rgb(255, 0, 128),
            secondary = android.graphics.Color.rgb(0, 220, 255),
            accent = android.graphics.Color.rgb(160, 80, 255),
            aura = android.graphics.Color.rgb(120, 40, 220),
            isFromArtwork = false,
            sourceLabel = "Spectrum"
        )
    }

    private fun applySweepColors(colors: IntArray) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        val cx = w / 2f
        val cy = h / 2f
        val dShader = SweepGradient(cx, cy, colors, positions)
        dShader.setLocalMatrix(matrix)
        diskSweepShader = dShader
        renderState.applyShader(dShader)
    }

    /**
     * Advance animation frame with beat and pulse.
     * Beat catching, onset detection, and reactivity remain strictly untouched.
     */
    fun updateWave(beat: Float, pulse: Float) {
        travelAngle = (travelAngle + 3.2f * timeScale) % 360f

        val cx = width / 2f
        val cy = height / 2f
        matrix.setRotate(travelAngle, cx, cy)
        diskSweepShader?.setLocalMatrix(matrix)

        wavePhase += (0.045f + 0.11f * beat) * timeScale
        tremorPhase = (tremorPhase + 1.0365f * timeScale) % 6.2831855f

        val rise = (beat - lastBeat) / (if (timeScale < 0.05f) 0.05f else timeScale)
        if (rise > 0.06f) {
            gust = (gust + rise * 2.4f).coerceAtMost(1.3f)
            if (tremorPhase > 1.0f) tremorPhase = 0f
            onBeatHitListener?.invoke(beat)
        }
        lastBeat = beat
        gust *= Math.pow(0.90, timeScale.toDouble()).toFloat()
        windLevel = beat
        pulseLevel = pulse

        val thickness = baseThickness * (0.48f + 1.15f * beat)
        renderState.strokePaint.strokeWidth = thickness
        renderState.glowPaint.strokeWidth = thickness * 1.8f
        renderState.edgeStrokePaint.strokeWidth = thickness
        renderState.edgeGlowPaint.strokeWidth = thickness * 1.8f

        val alphaInt = (255 * pulse).toInt().coerceIn(0, 255)
        renderState.strokePaint.alpha = alphaInt
        renderState.glowPaint.alpha = (alphaInt * 0.45f).toInt()
        renderState.wavePaint.alpha = (alphaInt * 0.85f).toInt()

        renderState.edgeStrokePaint.alpha = alphaInt
        renderState.edgeGlowPaint.alpha = (alphaInt * 0.45f).toInt()
        renderState.edgeWavePaint.alpha = (alphaInt * 0.85f).toInt()

        invalidate()
    }

    private fun advanceVisualTransitions(nowMs: Long): Boolean {
        var needsMoreFrames = false

        // 1. Template switch crossfade
        if (outgoingTemplate != null && templateTransitionStartMs > 0L) {
            val raw = ((nowMs - templateTransitionStartMs).toFloat() / TEMPLATE_TRANSITION_MS).coerceIn(0f, 1f)
            templateTransitionProgress = raw
            if (raw >= 1f) {
                outgoingTemplate = null
                templateTransitionStartMs = 0L
            } else {
                needsMoreFrames = true
            }
        }

        // 2. Mode (edge glow) blend
        if (edgeTransitionStartMs > 0L) {
            val raw = ((nowMs - edgeTransitionStartMs).toFloat() / MODE_TRANSITION_MS).coerceIn(0f, 1f)
            val eased = easeOutCubic(raw)
            currentEdgeBlend = edgeStartBlend + (edgeTargetBlend - edgeStartBlend) * eased
            if (raw >= 1f) {
                currentEdgeBlend = edgeTargetBlend
                edgeTransitionStartMs = 0L
            } else {
                needsMoreFrames = true
            }
        }

        // 3. Dynamic album palette / color transition
        if (colorTransitionStartMs > 0L) {
            val raw = ((nowMs - colorTransitionStartMs).toFloat() / COLOR_TRANSITION_MS).coerceIn(0f, 1f)
            val eased = easeOutCubic(raw)
            for (i in currentSweepColors.indices) {
                currentSweepColors[i] = TrackPaletteExtractor.lerpArgb(
                    fromSweepColors[i],
                    targetSweepColors[i],
                    eased
                )
            }
            applySweepColors(currentSweepColors)

            val dstPal = targetPalette
            displayedPalette = when {
                raw >= 1f -> dstPal
                dstPal != null -> TrackPaletteExtractor.lerpPalette(
                    fromPalette ?: fallbackSpectrumPalette(),
                    dstPal,
                    eased
                )
                else -> TrackPaletteExtractor.lerpPalette(
                    fromPalette ?: fallbackSpectrumPalette(),
                    fallbackSpectrumPalette(),
                    eased
                )
            }

            if (raw >= 1f) {
                displayedPalette = targetPalette
                fromPalette = targetPalette
                colorTransitionStartMs = 0L
            } else {
                needsMoreFrames = true
            }
        }

        return needsMoreFrames
    }

    private fun easeOutCubic(t: Float): Float {
        val inv = 1f - t.coerceIn(0f, 1f)
        return 1f - inv * inv * inv
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return

        val nowMs = SystemClock.uptimeMillis()
        val animatingTransition = if (motionSmoothingEnabled) advanceVisualTransitions(nowMs) else false

        val w = width.toFloat()
        val h = height.toFloat()
        val paletteForFrame = if (customColor == null && useTrackPalette) displayedPalette else null

        val prevTemplate = outgoingTemplate
        if (motionSmoothingEnabled && prevTemplate != null && templateTransitionProgress < 1f) {
            val eased = easeOutCubic(templateTransitionProgress)
            VisualizerTemplateRenderer.drawStageBackdrop(
                canvas = canvas,
                width = w,
                height = h,
                mode = mode,
                customColor = customColor,
                palette = paletteForFrame,
                baseThickness = baseThickness,
                windLevel = windLevel,
                gust = gust,
                vibrationMultiplier = vibrationMultiplier,
                tremorPhase = tremorPhase,
                wavePhase = wavePhase,
                travelAngle = travelAngle,
                edgeBlend = currentEdgeBlend,
                state = renderState
            )

            val cx = w / 2f
            val cy = h / 2f

            // Outgoing template gently fades and expands away
            val outAlpha = ((1f - eased) * 255f).toInt().coerceIn(0, 255)
            if (outAlpha > 2) {
                val outScale = 1f + 0.08f * eased
                val savedLayer = canvas.saveLayerAlpha(0f, 0f, w, h, outAlpha)
                canvas.scale(outScale, outScale, cx, cy)
                VisualizerTemplateRenderer.drawTemplateLayer(
                    canvas = canvas,
                    width = w,
                    height = h,
                    template = prevTemplate,
                    customColor = customColor,
                    palette = paletteForFrame,
                    baseThickness = baseThickness,
                    windLevel = windLevel,
                    gust = gust,
                    pulse = pulseLevel,
                    vibrationMultiplier = vibrationMultiplier,
                    tremorPhase = tremorPhase,
                    wavePhase = wavePhase,
                    travelAngle = travelAngle,
                    state = renderState
                )
                canvas.restoreToCount(savedLayer)
            }

            // Incoming template settles cleanly onto the center stage
            val inAlpha = (eased * 255f).toInt().coerceIn(0, 255)
            if (inAlpha > 2) {
                val inScale = 0.92f + 0.08f * eased
                val savedLayer = canvas.saveLayerAlpha(0f, 0f, w, h, inAlpha)
                canvas.scale(inScale, inScale, cx, cy)
                VisualizerTemplateRenderer.drawTemplateLayer(
                    canvas = canvas,
                    width = w,
                    height = h,
                    template = template,
                    customColor = customColor,
                    palette = paletteForFrame,
                    baseThickness = baseThickness,
                    windLevel = windLevel,
                    gust = gust,
                    pulse = pulseLevel,
                    vibrationMultiplier = vibrationMultiplier,
                    tremorPhase = tremorPhase,
                    wavePhase = wavePhase,
                    travelAngle = travelAngle,
                    state = renderState
                )
                canvas.restoreToCount(savedLayer)
            }
        } else {
            VisualizerTemplateRenderer.drawFrame(
                canvas = canvas,
                width = w,
                height = h,
                template = template,
                mode = mode,
                customColor = customColor,
                baseThickness = baseThickness,
                windLevel = windLevel,
                gust = gust,
                pulse = pulseLevel,
                vibrationMultiplier = vibrationMultiplier,
                tremorPhase = tremorPhase,
                wavePhase = wavePhase,
                travelAngle = travelAngle,
                state = renderState,
                palette = paletteForFrame,
                edgeBlend = currentEdgeBlend
            )
        }

        if (animatingTransition) {
            postInvalidateOnAnimation()
        }
    }
}
