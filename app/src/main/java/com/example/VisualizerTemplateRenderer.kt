package com.example

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SweepGradient
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class VisualizerTemplate(val displayName: String, val badge: String) {
    NEON_VINYL("Neon Vinyl", "◉"),
    RADIAL_BARS("Radial Bars", "✺"),
    SOLAR_ORBIT("Solar Orbit", "✦"),
    CYBER_PRISM("Cyber Prism", "◈"),
    AURORA_RIPPLE("Aurora", "◎");

    companion object {
        fun fromNameOrDefault(name: String?): VisualizerTemplate {
            if (name.isNullOrBlank()) return NEON_VINYL
            return values().firstOrNull { it.name == name } ?: NEON_VINYL
        }
    }
}

/**
 * Shared stateless renderer + pre-allocated scratch buffers for both live DiskVisualizerView
 * and offscreen 720x720 MP4 export so every template renders identically with zero allocations.
 */
object VisualizerTemplateRenderer {

    const val WAVE_N = 220
    private const val BAR_COUNT = 64

    class RenderState {
        val xs = FloatArray(WAVE_N)
        val ys = FloatArray(WAVE_N)
        val oxs = FloatArray(WAVE_N)
        val oys = FloatArray(WAVE_N)

        val edgeXs = FloatArray(WAVE_N)
        val edgeYs = FloatArray(WAVE_N)
        val edgeIxs = FloatArray(WAVE_N)
        val edgeIys = FloatArray(WAVE_N)

        val wavePath = Path()
        val linePath = Path()
        val auxPath = Path()
        val edgeWavePath = Path()
        val edgeLinePath = Path()
        val rectF = RectF()
        val hsv = FloatArray(3)

        val diskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#0C0D14")
        }
        val diskInnerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#242838")
            strokeWidth = 2f
        }
        val accentStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        val accentFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        val barGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        val edgeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        val edgeGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        val edgeWavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }

        fun applyShader(shader: SweepGradient?) {
            strokePaint.shader = shader
            glowPaint.shader = shader
            wavePaint.shader = shader
            barPaint.shader = shader
            barGlowPaint.shader = shader
            edgeStrokePaint.shader = shader
            edgeGlowPaint.shader = shader
            edgeWavePaint.shader = shader
        }
    }

    fun buildSweepColors(customColor: Int?, palette: VisualizerColorPalette? = null): IntArray {
        if (customColor != null) {
            val r = Color.red(customColor)
            val g = Color.green(customColor)
            val b = Color.blue(customColor)
            return intArrayOf(
                Color.TRANSPARENT,
                Color.TRANSPARENT,
                Color.argb(0, r, g, b),
                Color.argb(255, r, g, b),
                Color.argb(220, (r * 0.8f).toInt(), (g * 0.8f).toInt(), (b * 0.8f).toInt()),
                Color.argb(255, (r * 1.1f).coerceAtMost(255f).toInt(), (g * 1.1f).coerceAtMost(255f).toInt(), (b * 1.1f).coerceAtMost(255f).toInt()),
                Color.argb(180, r, g, b),
                Color.argb(255, r, g, b),
                Color.argb(240, (r * 0.9f).toInt(), (g * 0.9f).toInt(), (b * 0.9f).toInt()),
                Color.argb(255, r, g, b),
                Color.argb(0, r, g, b),
                Color.TRANSPARENT
            )
        }
        if (palette != null) {
            val c1 = palette.primary
            val c2 = palette.secondary
            val c3 = palette.accent
            val m12 = TrackPaletteExtractor.lerpArgb(c1, c2, 0.5f)
            val m23 = TrackPaletteExtractor.lerpArgb(c2, c3, 0.5f)
            val m31 = TrackPaletteExtractor.lerpArgb(c3, c1, 0.5f)
            fun withA(c: Int, a: Int) = (c and 0x00FFFFFF) or ((a.coerceIn(0, 255)) shl 24)
            return intArrayOf(
                Color.TRANSPARENT,
                Color.TRANSPARENT,
                withA(c1, 0),
                withA(c1, 255),
                withA(m12, 255),
                withA(c2, 255),
                withA(m23, 255),
                withA(c3, 255),
                withA(m31, 255),
                withA(c1, 255),
                withA(c1, 0),
                Color.TRANSPARENT
            )
        }
        return intArrayOf(
            Color.TRANSPARENT,
            Color.TRANSPARENT,
            Color.argb(0, 255, 0, 80),
            Color.argb(255, 255, 0, 80),
            Color.argb(255, 255, 120, 0),
            Color.argb(255, 255, 230, 0),
            Color.argb(255, 0, 255, 120),
            Color.argb(255, 0, 220, 255),
            Color.argb(255, 60, 80, 255),
            Color.argb(255, 200, 0, 255),
            Color.argb(0, 200, 0, 255),
            Color.TRANSPARENT
        )
    }

    fun resolveDynamicColor(
        state: RenderState,
        customColor: Int?,
        travelAngle: Float,
        hueOffset: Float,
        alpha: Int,
        palette: VisualizerColorPalette? = null
    ): Int {
        val a = alpha.coerceIn(0, 255)
        if (customColor != null) {
            return Color.argb(
                a,
                Color.red(customColor),
                Color.green(customColor),
                Color.blue(customColor)
            )
        }
        if (palette != null) {
            val phase = (((travelAngle + hueOffset) % 360f + 360f) % 360f) / 360f
            val sampled = when {
                phase < (1f / 3f) -> TrackPaletteExtractor.lerpArgb(palette.primary, palette.secondary, phase * 3f)
                phase < (2f / 3f) -> TrackPaletteExtractor.lerpArgb(palette.secondary, palette.accent, (phase - 1f / 3f) * 3f)
                else -> TrackPaletteExtractor.lerpArgb(palette.accent, palette.primary, (phase - 2f / 3f) * 3f)
            }
            return (sampled and 0x00FFFFFF) or (a shl 24)
        }
        state.hsv[0] = ((travelAngle + hueOffset) % 360f + 360f) % 360f
        state.hsv[1] = 0.86f
        state.hsv[2] = 1.0f
        return Color.HSVToColor(a, state.hsv)
    }

    fun drawStageBackdrop(
        canvas: Canvas,
        width: Float,
        height: Float,
        mode: DiskVisualizerView.Mode,
        customColor: Int?,
        palette: VisualizerColorPalette? = null,
        baseThickness: Float,
        windLevel: Float,
        gust: Float,
        vibrationMultiplier: Float,
        tremorPhase: Float,
        wavePhase: Float,
        travelAngle: Float,
        edgeBlend: Float = if (mode == DiskVisualizerView.Mode.DISK_AND_EDGE) 1f else 0f,
        state: RenderState
    ) {
        if (width <= 1f || height <= 1f) return
        val cx = width / 2f
        val cy = height / 2f
        val diskRadius = minOf(width, height) * 0.27f
        if (diskRadius <= 10f) return

        // Deep obsidian stage tinted slightly when a dynamic track palette is active
        canvas.drawColor(Color.parseColor("#08090E"))

        // Subtle ambient aura synced to beat
        val auraAlpha = (14 + 34 * windLevel).toInt().coerceIn(10, 56)
        val auraBase = palette?.aura?.let {
            if (customColor == null) ((it and 0x00FFFFFF) or (auraAlpha shl 24)) else null
        }
        state.accentFillPaint.color = auraBase ?: resolveDynamicColor(state, customColor, travelAngle, 20f, auraAlpha, palette)
        canvas.drawCircle(cx, cy, diskRadius * (1.58f + 0.28f * windLevel), state.accentFillPaint)
        state.accentFillPaint.color = resolveDynamicColor(state, customColor, travelAngle, 140f, (auraAlpha * 0.65f).toInt(), palette)
        canvas.drawCircle(cx, cy, diskRadius * (1.18f + 0.18f * gust), state.accentFillPaint)

        val eBlend = edgeBlend.coerceIn(0f, 1f)
        if (eBlend > 0.005f) {
            val prevStrokeAlpha = state.edgeStrokePaint.alpha
            val prevGlowAlpha = state.edgeGlowPaint.alpha
            val prevWaveAlpha = state.edgeWavePaint.alpha
            if (eBlend < 0.995f) {
                state.edgeStrokePaint.alpha = (prevStrokeAlpha * eBlend).toInt().coerceIn(0, 255)
                state.edgeGlowPaint.alpha = (prevGlowAlpha * eBlend).toInt().coerceIn(0, 255)
                state.edgeWavePaint.alpha = (prevWaveAlpha * eBlend).toInt().coerceIn(0, 255)
            }
            drawOuterEdgeGlow(
                canvas = canvas,
                cx = cx,
                cy = cy,
                width = width,
                height = height,
                baseThickness = baseThickness,
                windLevel = windLevel,
                gust = gust,
                vibrationMultiplier = vibrationMultiplier,
                tremorPhase = tremorPhase,
                wavePhase = wavePhase,
                state = state
            )
            if (eBlend < 0.995f) {
                state.edgeStrokePaint.alpha = prevStrokeAlpha
                state.edgeGlowPaint.alpha = prevGlowAlpha
                state.edgeWavePaint.alpha = prevWaveAlpha
            }
        }
    }

    fun drawTemplateLayer(
        canvas: Canvas,
        width: Float,
        height: Float,
        template: VisualizerTemplate,
        customColor: Int?,
        palette: VisualizerColorPalette? = null,
        baseThickness: Float,
        windLevel: Float,
        gust: Float,
        pulse: Float,
        vibrationMultiplier: Float,
        tremorPhase: Float,
        wavePhase: Float,
        travelAngle: Float,
        state: RenderState
    ) {
        if (width <= 1f || height <= 1f) return
        val cx = width / 2f
        val cy = height / 2f
        val diskRadius = minOf(width, height) * 0.27f
        if (diskRadius <= 10f) return

        when (template) {
            VisualizerTemplate.NEON_VINYL -> drawNeonVinyl(
                canvas, cx, cy, diskRadius, baseThickness, windLevel, gust, pulse,
                vibrationMultiplier, tremorPhase, wavePhase, travelAngle, customColor, palette, state
            )
            VisualizerTemplate.RADIAL_BARS -> drawRadialBars(
                canvas, cx, cy, diskRadius, baseThickness, windLevel, gust, pulse,
                vibrationMultiplier, tremorPhase, wavePhase, travelAngle, customColor, palette, state
            )
            VisualizerTemplate.SOLAR_ORBIT -> drawSolarOrbit(
                canvas, cx, cy, diskRadius, baseThickness, windLevel, gust, pulse,
                vibrationMultiplier, tremorPhase, wavePhase, travelAngle, customColor, palette, state
            )
            VisualizerTemplate.CYBER_PRISM -> drawCyberPrism(
                canvas, cx, cy, diskRadius, baseThickness, windLevel, gust, pulse,
                vibrationMultiplier, tremorPhase, wavePhase, travelAngle, customColor, palette, state
            )
            VisualizerTemplate.AURORA_RIPPLE -> drawAuroraRipple(
                canvas, cx, cy, diskRadius, baseThickness, windLevel, gust, pulse,
                vibrationMultiplier, tremorPhase, wavePhase, travelAngle, customColor, palette, state
            )
        }
    }

    fun drawFrame(
        canvas: Canvas,
        width: Float,
        height: Float,
        template: VisualizerTemplate,
        mode: DiskVisualizerView.Mode,
        customColor: Int?,
        baseThickness: Float,
        windLevel: Float,
        gust: Float,
        pulse: Float,
        vibrationMultiplier: Float,
        tremorPhase: Float,
        wavePhase: Float,
        travelAngle: Float,
        state: RenderState,
        palette: VisualizerColorPalette? = null,
        edgeBlend: Float = if (mode == DiskVisualizerView.Mode.DISK_AND_EDGE) 1f else 0f
    ) {
        drawStageBackdrop(
            canvas = canvas,
            width = width,
            height = height,
            mode = mode,
            customColor = customColor,
            palette = palette,
            baseThickness = baseThickness,
            windLevel = windLevel,
            gust = gust,
            vibrationMultiplier = vibrationMultiplier,
            tremorPhase = tremorPhase,
            wavePhase = wavePhase,
            travelAngle = travelAngle,
            edgeBlend = edgeBlend,
            state = state
        )
        drawTemplateLayer(
            canvas = canvas,
            width = width,
            height = height,
            template = template,
            customColor = customColor,
            palette = palette,
            baseThickness = baseThickness,
            windLevel = windLevel,
            gust = gust,
            pulse = pulse,
            vibrationMultiplier = vibrationMultiplier,
            tremorPhase = tremorPhase,
            wavePhase = wavePhase,
            travelAngle = travelAngle,
            state = state
        )
    }

    private fun drawNeonVinyl(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        diskRadius: Float,
        baseThickness: Float,
        windLevel: Float,
        gust: Float,
        pulse: Float,
        vibrationMultiplier: Float,
        tremorPhase: Float,
        wavePhase: Float,
        travelAngle: Float,
        customColor: Int?,
        palette: VisualizerColorPalette?,
        state: RenderState
    ) {
        val amp = baseThickness * (0.35f + 2.4f * (windLevel + gust))
        val tremor = baseThickness * 0.90f * vibrationMultiplier * windLevel *
            sin(tremorPhase.toDouble()).toFloat()

        var i = 0
        while (i < WAVE_N) {
            val u = i.toFloat() / WAVE_N
            val th = u * 6.2831855f
            val c = cos(th.toDouble()).toFloat()
            val sn = sin(th.toDouble()).toFloat()
            state.xs[i] = cx + diskRadius * c
            state.ys[i] = cy + diskRadius * sn

            val s1 = sin((wavePhase + u * 12.566f).toDouble()).toFloat()
            val s2 = sin((wavePhase * 1.7f + u * 25.0f + 1.3f).toDouble()).toFloat()
            val rise = amp * (0.55f + 0.45f * (s1 * s1 * s1)) * (0.60f + 0.40f * (s2 * s2 * s2))
            val totalRise = rise + tremor
            state.oxs[i] = cx + (diskRadius + totalRise) * c
            state.oys[i] = cy + (diskRadius + totalRise) * sn
            i++
        }

        state.wavePath.reset()
        state.wavePath.moveTo(state.xs[0], state.ys[0])
        i = 1
        while (i < WAVE_N) { state.wavePath.lineTo(state.xs[i], state.ys[i]); i++ }
        i = WAVE_N - 1
        while (i >= 0) { state.wavePath.lineTo(state.oxs[i], state.oys[i]); i-- }
        state.wavePath.close()
        canvas.drawPath(state.wavePath, state.wavePaint)

        state.linePath.reset()
        state.linePath.moveTo(state.xs[0], state.ys[0])
        i = 1
        while (i < WAVE_N) { state.linePath.lineTo(state.xs[i], state.ys[i]); i++ }
        state.linePath.close()
        canvas.drawPath(state.linePath, state.glowPaint)
        canvas.drawPath(state.linePath, state.strokePaint)

        // Solid dark vinyl body
        state.diskPaint.color = Color.parseColor("#0C0D14")
        canvas.drawCircle(cx, cy, diskRadius - 1f, state.diskPaint)

        // Concentric vinyl grooves
        state.diskInnerRingPaint.color = Color.parseColor("#232738")
        state.diskInnerRingPaint.strokeWidth = (diskRadius * 0.012f).coerceAtLeast(1.5f)
        canvas.drawCircle(cx, cy, diskRadius * 0.86f, state.diskInnerRingPaint)
        canvas.drawCircle(cx, cy, diskRadius * 0.72f, state.diskInnerRingPaint)
        canvas.drawCircle(cx, cy, diskRadius * 0.58f, state.diskInnerRingPaint)

        // Rotating specular vinyl sheen arcs
        state.accentStrokePaint.strokeWidth = (diskRadius * 0.045f).coerceAtLeast(3f)
        state.accentStrokePaint.color = Color.argb((34 + 32 * pulse).toInt().coerceIn(20, 75), 255, 255, 255)
        val sheenR = diskRadius * 0.74f
        state.rectF.set(cx - sheenR, cy - sheenR, cx + sheenR, cy + sheenR)
        canvas.drawArc(state.rectF, travelAngle, 42f, false, state.accentStrokePaint)
        canvas.drawArc(state.rectF, travelAngle + 180f, 42f, false, state.accentStrokePaint)

        // Luminous inner center label & spindle hub
        val hubR = diskRadius * 0.36f
        state.accentFillPaint.color = resolveDynamicColor(state, customColor, travelAngle, 35f, 40, palette)
        canvas.drawCircle(cx, cy, hubR, state.accentFillPaint)
        state.accentStrokePaint.strokeWidth = (diskRadius * 0.028f).coerceAtLeast(2.5f)
        state.accentStrokePaint.color = resolveDynamicColor(state, customColor, travelAngle, 35f, 220, palette)
        canvas.drawCircle(cx, cy, hubR, state.accentStrokePaint)

        state.diskPaint.color = Color.parseColor("#0E1019")
        canvas.drawCircle(cx, cy, hubR * 0.56f, state.diskPaint)
        state.accentStrokePaint.strokeWidth = (diskRadius * 0.02f).coerceAtLeast(2f)
        state.accentStrokePaint.color = Color.argb(190, 255, 255, 255)
        canvas.drawCircle(cx, cy, hubR * 0.24f, state.accentStrokePaint)
    }

    private fun drawRadialBars(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        diskRadius: Float,
        baseThickness: Float,
        windLevel: Float,
        gust: Float,
        pulse: Float,
        vibrationMultiplier: Float,
        tremorPhase: Float,
        wavePhase: Float,
        travelAngle: Float,
        customColor: Int?,
        palette: VisualizerColorPalette?,
        state: RenderState
    ) {
        val innerR = diskRadius * 0.84f
        val maxBarSpan = baseThickness * (1.2f + 4.0f * (windLevel + gust))
        val barWidth = (diskRadius * 0.044f).coerceAtLeast(3.2f)
        state.barPaint.strokeWidth = barWidth
        state.barGlowPaint.strokeWidth = barWidth * 2.2f
        val alphaInt = (255 * pulse).toInt().coerceIn(85, 255)
        state.barPaint.alpha = alphaInt
        state.barGlowPaint.alpha = (alphaInt * 0.28f).toInt()

        val peakRBase = baseThickness * 0.45f
        state.accentFillPaint.color = Color.argb((180 * pulse).toInt().coerceIn(80, 230), 255, 255, 255)

        var i = 0
        while (i < BAR_COUNT) {
            val u = i.toFloat() / BAR_COUNT
            val th = u * 6.2831855f + (travelAngle * 0.008f)
            val c = cos(th.toDouble()).toFloat()
            val sn = sin(th.toDouble()).toFloat()

            val h1 = abs(sin((wavePhase * 1.3f + u * 18.849556f).toDouble()).toFloat())
            val h2 = abs(cos((wavePhase * 2.1f - u * 31.415927f + 0.9f).toDouble()).toFloat())
            val vib = 0.5f + 0.5f * sin((tremorPhase + u * 12.566f).toDouble()).toFloat()
            val energy = (0.16f + 0.54f * h1 * h1 + 0.30f * h2) *
                (0.75f + 0.25f * vib * vibrationMultiplier.coerceIn(0f, 2f))
            val len = (baseThickness * 0.40f) + maxBarSpan * energy

            val x0 = cx + innerR * c
            val y0 = cy + innerR * sn
            val x1 = cx + (innerR + len) * c
            val y1 = cy + (innerR + len) * sn

            canvas.drawLine(x0, y0, x1, y1, state.barGlowPaint)
            canvas.drawLine(x0, y0, x1, y1, state.barPaint)

            // Peak floating cap dot
            val capDist = innerR + len + peakRBase + baseThickness * (0.25f + 0.35f * gust)
            state.accentFillPaint.color = resolveDynamicColor(state, customColor, travelAngle, u * 360f, (210 * pulse).toInt(), palette)
            canvas.drawCircle(cx + capDist * c, cy + capDist * sn, barWidth * 0.42f, state.accentFillPaint)
            i++
        }

        // Inner dark core with rotating segmented phase ring
        state.diskPaint.color = Color.parseColor("#0B0C13")
        canvas.drawCircle(cx, cy, innerR * 0.92f, state.diskPaint)

        val ringR = innerR * 0.78f
        state.rectF.set(cx - ringR, cy - ringR, cx + ringR, cy + ringR)
        state.accentStrokePaint.strokeWidth = (diskRadius * 0.025f).coerceAtLeast(2.2f)
        for (seg in 0 until 6) {
            state.accentStrokePaint.color = resolveDynamicColor(state, customColor, travelAngle, seg * 60f, 210, palette)
            canvas.drawArc(state.rectF, travelAngle + seg * 60f, 38f, false, state.accentStrokePaint)
        }

        // Pulsing center core ring
        val coreR = diskRadius * (0.30f + 0.07f * windLevel + 0.04f * gust)
        state.accentFillPaint.color = resolveDynamicColor(state, customColor, travelAngle, 0f, 52, palette)
        canvas.drawCircle(cx, cy, coreR, state.accentFillPaint)
        state.accentStrokePaint.strokeWidth = (diskRadius * 0.03f).coerceAtLeast(2.5f)
        state.accentStrokePaint.color = Color.argb(230, 255, 255, 255)
        canvas.drawCircle(cx, cy, coreR, state.accentStrokePaint)
    }

    private fun drawSolarOrbit(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        diskRadius: Float,
        baseThickness: Float,
        windLevel: Float,
        gust: Float,
        pulse: Float,
        vibrationMultiplier: Float,
        tremorPhase: Float,
        wavePhase: Float,
        travelAngle: Float,
        customColor: Int?,
        palette: VisualizerColorPalette?,
        state: RenderState
    ) {
        // Soft inner liquid halo ring
        val haloR = diskRadius * (0.58f + 0.08f * windLevel)
        val amp = baseThickness * (0.25f + 1.4f * (windLevel + gust))
        val tremor = baseThickness * 0.55f * vibrationMultiplier * windLevel * sin(tremorPhase.toDouble()).toFloat()

        var i = 0
        while (i < WAVE_N) {
            val u = i.toFloat() / WAVE_N
            val th = u * 6.2831855f
            val c = cos(th.toDouble()).toFloat()
            val sn = sin(th.toDouble()).toFloat()
            val s = sin((wavePhase + u * 18.849556f).toDouble()).toFloat()
            val rOut = haloR + amp * (0.4f + 0.6f * s * s) + tremor
            state.xs[i] = cx + haloR * 0.85f * c
            state.ys[i] = cy + haloR * 0.85f * sn
            state.oxs[i] = cx + rOut * c
            state.oys[i] = cy + rOut * sn
            i++
        }

        state.wavePath.reset()
        state.wavePath.moveTo(state.xs[0], state.ys[0])
        i = 1
        while (i < WAVE_N) { state.wavePath.lineTo(state.xs[i], state.ys[i]); i++ }
        i = WAVE_N - 1
        while (i >= 0) { state.wavePath.lineTo(state.oxs[i], state.oys[i]); i-- }
        state.wavePath.close()
        canvas.drawPath(state.wavePath, state.wavePaint)

        // Circular outer ring
        val outerR = diskRadius * (0.98f + 0.14f * windLevel + 0.08f * gust)
        state.accentStrokePaint.strokeWidth = (diskRadius * 0.024f).coerceAtLeast(2f)
        state.accentStrokePaint.color = resolveDynamicColor(state, customColor, travelAngle, 0f, (175 * pulse).toInt().coerceIn(90, 220), palette)
        canvas.drawCircle(cx, cy, outerR, state.accentStrokePaint)

        // Two counter-tilted elliptical gyroscope orbits
        val rx = diskRadius * (1.28f + 0.14f * windLevel)
        val ry = diskRadius * (0.56f + 0.10f * gust)
        val tilt1 = travelAngle * 0.55f
        val tilt2 = -travelAngle * 0.45f + 68f

        drawEllipseOrbit(canvas, cx, cy, rx, ry, tilt1, 4, travelAngle * 1.4f, 0f, customColor, palette, pulse, diskRadius, state)
        drawEllipseOrbit(canvas, cx, cy, rx * 0.94f, ry * 0.92f, tilt2, 4, -travelAngle * 1.2f + 120f, 140f, customColor, palette, pulse, diskRadius, state)

        // Circular ring satellites
        for (n in 0 until 4) {
            val angleRad = Math.toRadians((travelAngle * 1.15f + n * 90f).toDouble())
            val sx = cx + (outerR * cos(angleRad)).toFloat()
            val sy = cy + (outerR * sin(angleRad)).toFloat()
            val dotColor = resolveDynamicColor(state, customColor, travelAngle, n * 90f, 240, palette)
            state.accentFillPaint.color = Color.argb(85, Color.red(dotColor), Color.green(dotColor), Color.blue(dotColor))
            canvas.drawCircle(sx, sy, diskRadius * (0.085f + 0.03f * gust), state.accentFillPaint)
            state.accentFillPaint.color = dotColor
            canvas.drawCircle(sx, sy, diskRadius * 0.042f, state.accentFillPaint)
        }

        // Luminous solar center core
        val coreR = diskRadius * (0.33f + 0.08f * windLevel)
        state.diskPaint.color = Color.parseColor("#0D101B")
        canvas.drawCircle(cx, cy, coreR, state.diskPaint)
        state.accentFillPaint.color = resolveDynamicColor(state, customColor, travelAngle, 45f, 95, palette)
        canvas.drawCircle(cx, cy, coreR, state.accentFillPaint)
        state.accentStrokePaint.strokeWidth = (diskRadius * 0.03f).coerceAtLeast(2.5f)
        state.accentStrokePaint.color = Color.argb(235, 255, 255, 255)
        canvas.drawCircle(cx, cy, coreR, state.accentStrokePaint)
        state.accentFillPaint.color = Color.WHITE
        canvas.drawCircle(cx, cy, coreR * 0.28f, state.accentFillPaint)
    }

    private fun drawEllipseOrbit(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        tiltDeg: Float,
        nodeCount: Int,
        nodePhaseDeg: Float,
        hueOffset: Float,
        customColor: Int?,
        palette: VisualizerColorPalette?,
        pulse: Float,
        diskRadius: Float,
        state: RenderState
    ) {
        val orbitColor = resolveDynamicColor(state, customColor, nodePhaseDeg, hueOffset, (150 * pulse).toInt().coerceIn(75, 200), palette)
        state.accentStrokePaint.strokeWidth = (diskRadius * 0.02f).coerceAtLeast(1.8f)
        state.accentStrokePaint.color = orbitColor
        canvas.save()
        canvas.rotate(tiltDeg, cx, cy)
        state.rectF.set(cx - rx, cy - ry, cx + rx, cy + ry)
        canvas.drawOval(state.rectF, state.accentStrokePaint)

        for (k in 0 until nodeCount) {
            val th = Math.toRadians((nodePhaseDeg + k * (360f / nodeCount)).toDouble())
            val px = cx + (rx * cos(th)).toFloat()
            val py = cy + (ry * sin(th)).toFloat()
            val nodeCol = resolveDynamicColor(state, customColor, nodePhaseDeg, hueOffset + k * 55f, 245, palette)
            state.accentFillPaint.color = Color.argb(80, Color.red(nodeCol), Color.green(nodeCol), Color.blue(nodeCol))
            canvas.drawCircle(px, py, diskRadius * 0.075f, state.accentFillPaint)
            state.accentFillPaint.color = Color.WHITE
            canvas.drawCircle(px, py, diskRadius * 0.03f, state.accentFillPaint)
        }
        canvas.restore()
    }

    private fun drawCyberPrism(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        diskRadius: Float,
        baseThickness: Float,
        windLevel: Float,
        gust: Float,
        pulse: Float,
        vibrationMultiplier: Float,
        tremorPhase: Float,
        wavePhase: Float,
        travelAngle: Float,
        customColor: Int?,
        palette: VisualizerColorPalette?,
        state: RenderState
    ) {
        val tremor = baseThickness * 0.35f * vibrationMultiplier * windLevel * sin(tremorPhase.toDouble()).toFloat()

        // Outer HUD shockwave segments
        val hudR = diskRadius * (1.24f + 0.18f * windLevel + 0.12f * gust) + abs(tremor)
        state.rectF.set(cx - hudR, cy - hudR, cx + hudR, cy + hudR)
        state.accentStrokePaint.strokeWidth = (diskRadius * 0.026f).coerceAtLeast(2.2f)
        for (s in 0 until 8) {
            state.accentStrokePaint.color = resolveDynamicColor(state, customColor, travelAngle, s * 45f, (175 * pulse).toInt().coerceIn(85, 225), palette)
            canvas.drawArc(state.rectF, -travelAngle * 0.6f + s * 45f, 24f, false, state.accentStrokePaint)
        }

        // Outer Octagon (8 sides)
        val octR = diskRadius * (1.02f + 0.18f * windLevel + 0.10f * gust)
        drawPolygonLayer(
            canvas = canvas,
            cx = cx,
            cy = cy,
            sides = 8,
            radius = octR,
            rotationDeg = travelAngle * 0.7f,
            strokeW = (diskRadius * 0.035f).coerceAtLeast(3f),
            color = resolveDynamicColor(state, customColor, travelAngle, 0f, (235 * pulse).toInt().coerceIn(130, 255), palette),
            fillAlpha = 28,
            drawVertices = true,
            vertexRadius = diskRadius * 0.038f,
            state = state
        )

        // Mid Hexagon (6 sides, counter-rotating)
        val hexR = diskRadius * (0.74f + 0.13f * gust + 0.06f * sin(wavePhase.toDouble()).toFloat())
        drawPolygonLayer(
            canvas = canvas,
            cx = cx,
            cy = cy,
            sides = 6,
            radius = hexR,
            rotationDeg = -travelAngle * 1.0f,
            strokeW = (diskRadius * 0.03f).coerceAtLeast(2.5f),
            color = resolveDynamicColor(state, customColor, travelAngle, 120f, 235, palette),
            fillAlpha = 36,
            drawVertices = true,
            vertexRadius = diskRadius * 0.032f,
            state = state
        )

        // Inner Triangle (3 sides, fast rotation)
        val triR = diskRadius * (0.44f + 0.10f * windLevel)
        drawPolygonLayer(
            canvas = canvas,
            cx = cx,
            cy = cy,
            sides = 3,
            radius = triR,
            rotationDeg = travelAngle * 1.5f,
            strokeW = (diskRadius * 0.028f).coerceAtLeast(2.2f),
            color = Color.argb(240, 255, 255, 255),
            fillAlpha = 45,
            drawVertices = true,
            vertexRadius = diskRadius * 0.034f,
            state = state
        )

        // Bright reactor core
        state.accentFillPaint.color = resolveDynamicColor(state, customColor, travelAngle, 200f, 220, palette)
        canvas.drawCircle(cx, cy, diskRadius * (0.11f + 0.04f * gust), state.accentFillPaint)
        state.accentFillPaint.color = Color.WHITE
        canvas.drawCircle(cx, cy, diskRadius * 0.055f, state.accentFillPaint)
    }

    private fun drawPolygonLayer(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        sides: Int,
        radius: Float,
        rotationDeg: Float,
        strokeW: Float,
        color: Int,
        fillAlpha: Int,
        drawVertices: Boolean,
        vertexRadius: Float,
        state: RenderState
    ) {
        state.auxPath.reset()
        val rotRad = Math.toRadians(rotationDeg.toDouble())
        val step = (2.0 * Math.PI) / sides
        for (i in 0 until sides) {
            val a = rotRad + i * step
            val px = cx + (radius * cos(a)).toFloat()
            val py = cy + (radius * sin(a)).toFloat()
            if (i == 0) state.auxPath.moveTo(px, py) else state.auxPath.lineTo(px, py)
        }
        state.auxPath.close()

        state.accentFillPaint.color = Color.argb(fillAlpha, Color.red(color), Color.green(color), Color.blue(color))
        canvas.drawPath(state.auxPath, state.accentFillPaint)

        // Soft outer glow stroke
        state.accentStrokePaint.strokeWidth = strokeW * 2.2f
        state.accentStrokePaint.color = Color.argb((Color.alpha(color) * 0.25f).toInt(), Color.red(color), Color.green(color), Color.blue(color))
        canvas.drawPath(state.auxPath, state.accentStrokePaint)

        // Crisp neon edge
        state.accentStrokePaint.strokeWidth = strokeW
        state.accentStrokePaint.color = color
        canvas.drawPath(state.auxPath, state.accentStrokePaint)

        if (drawVertices) {
            state.accentFillPaint.color = Color.WHITE
            for (i in 0 until sides) {
                val a = rotRad + i * step
                val px = cx + (radius * cos(a)).toFloat()
                val py = cy + (radius * sin(a)).toFloat()
                canvas.drawCircle(px, py, vertexRadius, state.accentFillPaint)
            }
        }
    }

    private fun drawAuroraRipple(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        diskRadius: Float,
        baseThickness: Float,
        windLevel: Float,
        gust: Float,
        pulse: Float,
        vibrationMultiplier: Float,
        tremorPhase: Float,
        wavePhase: Float,
        travelAngle: Float,
        customColor: Int?,
        palette: VisualizerColorPalette?,
        state: RenderState
    ) {
        // 4 expanding sonar ripples
        val minR = diskRadius * 0.42f
        val maxR = diskRadius * (1.48f + 0.18f * windLevel)
        val baseProgress = (wavePhase * 0.16f) % 1f
        state.accentStrokePaint.strokeWidth = (diskRadius * 0.025f).coerceAtLeast(2.2f)
        for (rIdx in 0 until 4) {
            val t = (baseProgress + rIdx * 0.25f) % 1f
            val r = minR + (maxR - minR) * t
            val fade = (1f - t) * (1f - t)
            val alpha = (fade * (180 + 75 * windLevel)).toInt().coerceIn(0, 235)
            state.accentStrokePaint.color = resolveDynamicColor(state, customColor, travelAngle, rIdx * 65f, alpha, palette)
            canvas.drawCircle(cx, cy, r, state.accentStrokePaint)
        }

        // Dual-frequency harmonic mandala wave around core
        val baseR = diskRadius * 0.78f
        val amp = baseThickness * (0.45f + 2.2f * (windLevel + gust))
        val tremor = baseThickness * 0.70f * vibrationMultiplier * windLevel * sin(tremorPhase.toDouble()).toFloat()

        var i = 0
        while (i < WAVE_N) {
            val u = i.toFloat() / WAVE_N
            val th = u * 6.2831855f
            val c = cos(th.toDouble()).toFloat()
            val sn = sin(th.toDouble()).toFloat()

            val petal = abs(sin((u * 6f * Math.PI + wavePhase * 0.7f)).toFloat())
            val ripple = 0.5f + 0.5f * cos((u * 14f * Math.PI - wavePhase * 1.4f)).toFloat()
            val rIn = baseR * 0.62f
            val rOut = baseR + amp * (0.45f + 0.55f * petal * ripple) + tremor

            state.xs[i] = cx + rIn * c
            state.ys[i] = cy + rIn * sn
            state.oxs[i] = cx + rOut * c
            state.oys[i] = cy + rOut * sn
            i++
        }

        state.wavePath.reset()
        state.wavePath.moveTo(state.xs[0], state.ys[0])
        i = 1
        while (i < WAVE_N) { state.wavePath.lineTo(state.xs[i], state.ys[i]); i++ }
        i = WAVE_N - 1
        while (i >= 0) { state.wavePath.lineTo(state.oxs[i], state.oys[i]); i-- }
        state.wavePath.close()
        canvas.drawPath(state.wavePath, state.wavePaint)

        state.linePath.reset()
        state.linePath.moveTo(state.oxs[0], state.oys[0])
        i = 1
        while (i < WAVE_N) { state.linePath.lineTo(state.oxs[i], state.oys[i]); i++ }
        state.linePath.close()
        canvas.drawPath(state.linePath, state.glowPaint)
        canvas.drawPath(state.linePath, state.strokePaint)

        // Luminous inner core orb
        val orbR = diskRadius * (0.36f + 0.07f * gust)
        state.diskPaint.color = Color.parseColor("#0B0D18")
        canvas.drawCircle(cx, cy, orbR, state.diskPaint)
        state.accentFillPaint.color = resolveDynamicColor(state, customColor, travelAngle, 90f, (70 + 65 * pulse).toInt().coerceIn(50, 150), palette)
        canvas.drawCircle(cx, cy, orbR, state.accentFillPaint)
        state.accentStrokePaint.strokeWidth = (diskRadius * 0.028f).coerceAtLeast(2.4f)
        state.accentStrokePaint.color = Color.argb(235, 255, 255, 255)
        canvas.drawCircle(cx, cy, orbR * 0.86f, state.accentStrokePaint)
    }

    private fun drawOuterEdgeGlow(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        width: Float,
        height: Float,
        baseThickness: Float,
        windLevel: Float,
        gust: Float,
        vibrationMultiplier: Float,
        tremorPhase: Float,
        wavePhase: Float,
        state: RenderState
    ) {
        val inset = state.edgeGlowPaint.strokeWidth / 2f
        val a = width / 2f - inset
        val b = height / 2f - inset
        if (a <= 1f || b <= 1f) return
        val ex = 2.0 / 6.0

        val amp = baseThickness * (0.35f + 2.4f * (windLevel + gust))
        val tremor = baseThickness * 0.90f * vibrationMultiplier * windLevel *
            sin(tremorPhase.toDouble()).toFloat()

        var i = 0
        while (i < WAVE_N) {
            val u = i.toFloat() / WAVE_N
            val th = u * 6.2831855f
            val c = cos(th.toDouble())
            val sn = sin(th.toDouble())
            val px = cx + (a * Math.signum(c) * Math.pow(abs(c), ex)).toFloat()
            val py = cy + (b * Math.signum(sn) * Math.pow(abs(sn), ex)).toFloat()

            state.edgeXs[i] = px
            state.edgeYs[i] = py

            val dx = px - cx
            val dy = py - cy
            val len = sqrt((dx * dx + dy * dy).toDouble()).toFloat()
            val nx = if (len > 0.001f) dx / len else 0f
            val ny = if (len > 0.001f) dy / len else 0f

            val s1 = sin((wavePhase + u * 12.566f).toDouble()).toFloat()
            val s2 = sin((wavePhase * 1.7f + u * 25.0f + 1.3f).toDouble()).toFloat()
            val rise = amp *
                (0.55f + 0.45f * (s1 * s1 * s1)) *
                (0.60f + 0.40f * (s2 * s2 * s2))

            state.edgeIxs[i] = px - nx * (rise + tremor)
            state.edgeIys[i] = py - ny * (rise + tremor)
            i++
        }

        state.edgeWavePath.reset()
        state.edgeWavePath.moveTo(state.edgeXs[0], state.edgeYs[0])
        i = 1
        while (i < WAVE_N) {
            state.edgeWavePath.lineTo(state.edgeXs[i], state.edgeYs[i])
            i++
        }
        i = WAVE_N - 1
        while (i >= 0) {
            state.edgeWavePath.lineTo(state.edgeIxs[i], state.edgeIys[i])
            i--
        }
        state.edgeWavePath.close()
        canvas.drawPath(state.edgeWavePath, state.edgeWavePaint)

        state.edgeLinePath.reset()
        state.edgeLinePath.moveTo(state.edgeXs[0], state.edgeYs[0])
        i = 1
        while (i < WAVE_N) {
            state.edgeLinePath.lineTo(state.edgeXs[i], state.edgeYs[i])
            i++
        }
        state.edgeLinePath.close()
        canvas.drawPath(state.edgeLinePath, state.edgeGlowPaint)
        canvas.drawPath(state.edgeLinePath, state.edgeStrokePaint)
    }
}
