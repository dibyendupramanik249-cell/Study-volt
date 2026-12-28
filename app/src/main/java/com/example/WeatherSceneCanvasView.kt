package com.example

import android.animation.ArgbEvaluator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.Choreographer
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Hardware-accelerated animated atmospheric backdrop view that transforms
 * dynamically with the active city's weather condition, day/night cycle,
 * and scroll-linked multi-plane parallax depth.
 */
class WeatherSceneCanvasView(context: Context) : View(context) {

    private data class Particle(
        var xNorm: Float,
        var yNorm: Float,
        var speed: Float,
        var size: Float,
        var alpha: Float,
        var phase: Float,
        val depthLayer: Int // 0 = far, 1 = mid, 2 = near
    )

    private data class CloudBlob(
        var xNorm: Float,
        var yNorm: Float,
        var scale: Float,
        var speed: Float,
        var alpha: Float,
        val depthLayer: Int // 0 = high/far veil, 1 = closer cumulus
    )

    private var condition = WeatherModels.ConditionKind.PARTLY_CLOUDY_DAY
    private var targetPalette = WeatherModels.resolvePalette(condition)
    private var curSkyTop = targetPalette.skyTop
    private var curSkyMid = targetPalette.skyMid
    private var curSkyBottom = targetPalette.skyBottom
    private var fromSkyTop = curSkyTop
    private var fromSkyMid = curSkyMid
    private var fromSkyBottom = curSkyBottom
    private var transitionFrac = 1f

    private var windSpeedKmh = 10f
    private var daylightProgress = 0.5f
    private var cloudCoverPct = 25
    private var visibilityKm = 10.0
    private var scrollOffsetPx = 0f

    private val evaluator = ArgbEvaluator()
    private val particles = ArrayList<Particle>(114)
    private val stars = ArrayList<Particle>(72)
    private val clouds = ArrayList<CloudBlob>(10)
    private val rng = Random(42)

    private var lightningAlpha = 0f
    private var lightningCooldown = 2.6f
    private var lightningXNorm = 0.55f
    private val lightningMainPath = Path()
    private val lightningBranchPath = Path()
    private val lightningBranch2Path = Path()

    // Reusable paths & geometry to keep 60/120fps onDraw allocation-free
    private val moonDiscPath = Path()
    private val moonCutoutPath = Path()
    private val moonCrescentPath = Path()
    private val farRidgePath = Path()
    private val midRidgePath = Path()
    private var cachedRidgeW = -1f
    private var cachedRidgeH = -1f

    private val skyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cloudPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ridgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val flashPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var lastFrameNanos = 0L
    private var animTimeSec = 0f
    private var choreographerRunning = false

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!choreographerRunning) return
            val dt = if (lastFrameNanos == 0L) 0.016f
            else ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
            lastFrameNanos = frameTimeNanos
            stepSimulation(dt)
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    init {
        initParticles()
    }

    private fun initParticles() {
        stars.clear()
        for (i in 0 until 72) {
            val depth = if (i < 48) 0 else 1
            stars.add(
                Particle(
                    xNorm = rng.nextFloat(),
                    yNorm = rng.nextFloat() * 0.66f,
                    speed = 0.65f + rng.nextFloat() * 2.1f,
                    size = if (depth == 0) 0.7f + rng.nextFloat() * 1.1f else 1.4f + rng.nextFloat() * 1.3f,
                    alpha = if (depth == 0) 0.25f + rng.nextFloat() * 0.50f else 0.55f + rng.nextFloat() * 0.45f,
                    phase = rng.nextFloat() * (2f * PI.toFloat()),
                    depthLayer = depth
                )
            )
        }
        clouds.clear()
        for (i in 0 until 10) {
            val depth = if (i < 4) 0 else 1
            clouds.add(
                CloudBlob(
                    xNorm = (i / 10f) + rng.nextFloat() * 0.10f,
                    yNorm = if (depth == 0) {
                        0.07f + (i % 3) * 0.065f + rng.nextFloat() * 0.025f
                    } else {
                        0.13f + ((i - 4) % 4) * 0.075f + rng.nextFloat() * 0.03f
                    },
                    scale = if (depth == 0) 0.95f + rng.nextFloat() * 0.55f else 0.78f + rng.nextFloat() * 0.68f,
                    speed = if (depth == 0) 0.0035f + rng.nextFloat() * 0.0045f else 0.0075f + rng.nextFloat() * 0.009f,
                    alpha = if (depth == 0) 0.18f + rng.nextFloat() * 0.16f else 0.28f + rng.nextFloat() * 0.26f,
                    depthLayer = depth
                )
            )
        }
        particles.clear()
        for (i in 0 until 114) {
            val depth = when {
                i < 38 -> 0 // far
                i < 82 -> 1 // mid
                else -> 2   // near foreground
            }
            val depthSpeedMult = when (depth) {
                0 -> 0.58f
                1 -> 0.92f
                else -> 1.28f
            }
            particles.add(
                Particle(
                    xNorm = rng.nextFloat(),
                    yNorm = rng.nextFloat(),
                    speed = depthSpeedMult * (0.78f + rng.nextFloat() * 0.44f),
                    size = when (depth) {
                        0 -> 0.45f + rng.nextFloat() * 0.35f
                        1 -> 0.85f + rng.nextFloat() * 0.45f
                        else -> 1.35f + rng.nextFloat() * 0.65f
                    },
                    alpha = when (depth) {
                        0 -> 0.22f + rng.nextFloat() * 0.22f
                        1 -> 0.44f + rng.nextFloat() * 0.32f
                        else -> 0.32f + rng.nextFloat() * 0.34f
                    },
                    phase = rng.nextFloat() * (2f * PI.toFloat()),
                    depthLayer = depth
                )
            )
        }
    }

    fun setScrollOffset(scrollY: Int) {
        val clamped = scrollY.coerceAtLeast(0).toFloat()
        if (kotlin.math.abs(clamped - scrollOffsetPx) >= 0.5f) {
            scrollOffsetPx = clamped
            invalidate()
        }
    }

    fun setWeatherCondition(
        kind: WeatherModels.ConditionKind,
        windKmh: Float,
        daylightProgress: Float = 0.5f,
        cloudCoverPct: Int = 25,
        visibilityKm: Double = 10.0
    ) {
        windSpeedKmh = windKmh.coerceIn(0f, 90f)
        val clampedProg = daylightProgress.coerceIn(0f, 1f)
        val clampedClouds = cloudCoverPct.coerceIn(0, 100)
        val clampedVis = visibilityKm.coerceIn(0.2, 30.0)
        val changed = kind != condition ||
            kotlin.math.abs(clampedProg - this.daylightProgress) > 0.01f ||
            clampedClouds != this.cloudCoverPct ||
            kotlin.math.abs(clampedVis - this.visibilityKm) > 0.3
        this.daylightProgress = clampedProg
        this.cloudCoverPct = clampedClouds
        this.visibilityKm = clampedVis
        if (!changed && transitionFrac >= 1f) return
        condition = kind
        fromSkyTop = curSkyTop
        fromSkyMid = curSkyMid
        fromSkyBottom = curSkyBottom
        targetPalette = resolveDynamicPalette(kind, clampedProg)
        transitionFrac = 0f
        invalidate()
    }

    private fun resolveDynamicPalette(
        kind: WeatherModels.ConditionKind,
        progress: Float
    ): WeatherModels.WeatherPalette {
        val base = WeatherModels.resolvePalette(kind)
        val isGoldenCapable = kind == WeatherModels.ConditionKind.CLEAR_DAY ||
            kind == WeatherModels.ConditionKind.PARTLY_CLOUDY_DAY
        if (!isGoldenCapable) return base

        val goldenStrength = when {
            progress < 0.14f -> ((0.14f - progress) / 0.14f).coerceIn(0f, 1f)
            progress > 0.84f -> ((progress - 0.84f) / 0.16f).coerceIn(0f, 1f)
            else -> 0f
        } * 0.72f
        if (goldenStrength <= 0.01f) return base

        val duskTop = Color.rgb(0x1E, 0x2B, 0x58)
        val duskMid = Color.rgb(0x9A, 0x4E, 0x66)
        val duskBottom = Color.rgb(0xEA, 0x8C, 0x55)
        return base.copy(
            skyTop = evaluator.evaluate(goldenStrength, base.skyTop, duskTop) as Int,
            skyMid = evaluator.evaluate(goldenStrength, base.skyMid, duskMid) as Int,
            skyBottom = evaluator.evaluate(goldenStrength, base.skyBottom, duskBottom) as Int
        )
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startAnim()
    }

    override fun onDetachedFromWindow() {
        stopAnim()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttachedToWindow) startAnim() else stopAnim()
    }

    private fun startAnim() {
        if (choreographerRunning) return
        choreographerRunning = true
        lastFrameNanos = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopAnim() {
        choreographerRunning = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    private fun stepSimulation(dt: Float) {
        animTimeSec += dt
        if (transitionFrac < 1f) {
            transitionFrac = (transitionFrac + dt * 1.6f).coerceAtMost(1f)
            curSkyTop = evaluator.evaluate(transitionFrac, fromSkyTop, targetPalette.skyTop) as Int
            curSkyMid = evaluator.evaluate(transitionFrac, fromSkyMid, targetPalette.skyMid) as Int
            curSkyBottom = evaluator.evaluate(transitionFrac, fromSkyBottom, targetPalette.skyBottom) as Int
        } else {
            curSkyTop = targetPalette.skyTop
            curSkyMid = targetPalette.skyMid
            curSkyBottom = targetPalette.skyBottom
        }

        val windFactor = 0.55f + (windSpeedKmh / 30f).coerceIn(0f, 2.4f)
        for (c in clouds) {
            c.xNorm += c.speed * windFactor * dt
            if (c.xNorm > 1.34f) c.xNorm = -0.34f
        }

        when (condition) {
            WeatherModels.ConditionKind.DRIZZLE,
            WeatherModels.ConditionKind.RAIN,
            WeatherModels.ConditionKind.HEAVY_RAIN,
            WeatherModels.ConditionKind.THUNDERSTORM -> {
                val rainSpeed = when (condition) {
                    WeatherModels.ConditionKind.DRIZZLE -> 0.52f
                    WeatherModels.ConditionKind.RAIN -> 0.94f
                    else -> 1.42f
                }
                val slant = (0.06f + (windSpeedKmh / 135f)) * rainSpeed
                for (p in particles) {
                    p.yNorm += rainSpeed * p.speed * dt
                    p.xNorm += slant * (0.7f + 0.3f * p.depthLayer) * dt
                    if (p.yNorm > 1.06f) {
                        p.yNorm = -0.08f
                        p.xNorm = rng.nextFloat()
                    }
                    if (p.xNorm > 1.06f) p.xNorm -= 1.08f
                }
            }
            WeatherModels.ConditionKind.SNOW -> {
                for (p in particles) {
                    p.yNorm += 0.135f * p.speed * dt
                    val swayAmp = 0.022f + p.depthLayer * 0.012f
                    p.xNorm += (sin(animTimeSec * (1.3f + p.depthLayer * 0.35f) + p.phase) * swayAmp + 0.012f) * dt
                    if (p.yNorm > 1.05f) {
                        p.yNorm = -0.05f
                        p.xNorm = rng.nextFloat()
                    }
                    if (p.xNorm > 1.05f) p.xNorm -= 1.05f
                    if (p.xNorm < -0.05f) p.xNorm += 1.05f
                }
            }
            WeatherModels.ConditionKind.FOG_MIST -> {
                for (p in particles) {
                    p.xNorm += (0.018f + p.depthLayer * 0.012f) * p.speed * dt
                    if (p.xNorm > 1.32f) p.xNorm = -0.32f
                }
            }
            else -> {
                for (p in particles) {
                    p.yNorm -= 0.020f * p.speed * dt
                    p.xNorm += cos(animTimeSec * 0.55f + p.phase) * 0.008f * dt
                    if (p.yNorm < -0.05f) {
                        p.yNorm = 1.05f
                        p.xNorm = rng.nextFloat()
                    }
                }
            }
        }

        if (condition == WeatherModels.ConditionKind.THUNDERSTORM) {
            if (lightningAlpha > 0f) {
                lightningAlpha = (lightningAlpha - dt * 2.8f).coerceAtLeast(0f)
            }
            lightningCooldown -= dt
            if (lightningCooldown <= 0f) {
                lightningAlpha = 0.92f
                lightningCooldown = 2.3f + rng.nextFloat() * 4.0f
                lightningXNorm = 0.22f + rng.nextFloat() * 0.56f
            }
        } else {
            lightningAlpha = 0f
        }
    }

    private fun ensureRidgePaths(w: Float, h: Float) {
        if (cachedRidgeW == w && cachedRidgeH == h) return
        cachedRidgeW = w
        cachedRidgeH = h

        farRidgePath.reset()
        farRidgePath.moveTo(0f, h * 1.15f)
        farRidgePath.lineTo(0f, h * 0.69f)
        farRidgePath.cubicTo(w * 0.16f, h * 0.62f, w * 0.28f, h * 0.71f, w * 0.44f, h * 0.65f)
        farRidgePath.cubicTo(w * 0.60f, h * 0.59f, w * 0.78f, h * 0.69f, w, h * 0.63f)
        farRidgePath.lineTo(w, h * 1.15f)
        farRidgePath.close()

        midRidgePath.reset()
        midRidgePath.moveTo(0f, h * 1.20f)
        midRidgePath.lineTo(0f, h * 0.78f)
        midRidgePath.cubicTo(w * 0.18f, h * 0.82f, w * 0.34f, h * 0.72f, w * 0.54f, h * 0.77f)
        midRidgePath.cubicTo(w * 0.74f, h * 0.82f, w * 0.86f, h * 0.73f, w, h * 0.76f)
        midRidgePath.lineTo(w, h * 1.20f)
        midRidgePath.close()
    }

    private fun blendColors(c1: Int, c2: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        val a = (Color.alpha(c1) + (Color.alpha(c2) - Color.alpha(c1)) * f).toInt()
        val r = (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * f).toInt()
        val g = (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * f).toInt()
        val b = (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * f).toInt()
        return Color.argb(a.coerceIn(0, 255), r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))
    }

    private fun drawSoftCloudPuff(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        centerColor: Int,
        edgeColor: Int
    ) {
        val r = rx.coerceAtLeast(1f)
        cloudPaint.shader = RadialGradient(
            cx, cy, r,
            intArrayOf(centerColor, edgeColor, Color.argb(0, Color.red(edgeColor), Color.green(edgeColor), Color.blue(edgeColor))),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.save()
        canvas.scale(1f, (ry / r).coerceIn(0.18f, 1.2f), cx, cy)
        canvas.drawCircle(cx, cy, r, cloudPaint)
        canvas.restore()
    }

    private fun drawCloudLayer(
        canvas: Canvas,
        w: Float,
        h: Float,
        dp: Float,
        targetDepth: Int,
        parallaxY: Float,
        cloudStrength: Float,
        isStormy: Boolean,
        isNightCloud: Boolean,
        maxDraw: Int
    ) {
        val topLitColor = when {
            isStormy -> Color.rgb(168, 184, 204)
            isNightCloud -> Color.rgb(192, 212, 238)
            else -> Color.rgb(255, 255, 255)
        }
        val bellyShadeColor = when {
            isStormy -> Color.rgb(54, 68, 92)
            isNightCloud -> Color.rgb(78, 100, 134)
            else -> Color.rgb(176, 198, 224)
        }
        val flashBoost = if (isStormy && lightningAlpha > 0.05f) (lightningAlpha * 0.58f).coerceIn(0f, 0.58f) else 0f
        val effectiveTop = if (flashBoost > 0f) blendColors(topLitColor, Color.rgb(236, 233, 254), flashBoost) else topLitColor
        val effectiveBelly = if (flashBoost > 0f) blendColors(bellyShadeColor, Color.rgb(165, 180, 252), flashBoost * 0.7f) else bellyShadeColor

        var drawn = 0
        for (c in clouds) {
            if (drawn >= maxDraw) break
            if (c.depthLayer != targetDepth) continue
            drawn++
            val cx = c.xNorm * w
            val cy = c.yNorm * h - parallaxY
            val cw = 168f * dp * c.scale
            val baseAlpha = (255 * c.alpha * cloudStrength).toInt().coerceIn(0, 148)
            val bellyAlpha = (baseAlpha * 0.84f).toInt().coerceIn(0, 130)
            val rimAlpha = (baseAlpha * 0.92f).toInt().coerceIn(0, 140)

            val bellyCenter = Color.argb(bellyAlpha, Color.red(effectiveBelly), Color.green(effectiveBelly), Color.blue(effectiveBelly))
            val bellyMid = Color.argb((bellyAlpha * 0.45f).toInt(), Color.red(effectiveBelly), Color.green(effectiveBelly), Color.blue(effectiveBelly))
            val topCenter = Color.argb(rimAlpha, Color.red(effectiveTop), Color.green(effectiveTop), Color.blue(effectiveTop))
            val topMid = Color.argb((rimAlpha * 0.42f).toInt(), Color.red(effectiveTop), Color.green(effectiveTop), Color.blue(effectiveTop))

            // Shaded atmospheric base stratus bank
            drawSoftCloudPuff(canvas, cx, cy + cw * 0.11f, cw * 0.62f, cw * 0.22f, bellyCenter, bellyMid)
            // Soft lit vapor lobes
            drawSoftCloudPuff(canvas, cx - cw * 0.24f, cy + cw * 0.03f, cw * 0.36f, cw * 0.19f, topCenter, topMid)
            drawSoftCloudPuff(canvas, cx + cw * 0.23f, cy + cw * 0.04f, cw * 0.34f, cw * 0.18f, topCenter, topMid)
            drawSoftCloudPuff(canvas, cx, cy - cw * 0.04f, cw * 0.42f, cw * 0.24f, topCenter, topMid)
        }
        cloudPaint.shader = null
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val dp = resources.displayMetrics.density
        val scrollShift = (scrollOffsetPx / (h.coerceAtLeast(1f))).coerceIn(0f, 1.5f) * (160f * dp)

        // 1. Dynamic atmospheric sky gradient
        skyPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(curSkyTop, curSkyMid, curSkyBottom),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, skyPaint)
        skyPaint.shader = null

        // 2. Multi-plane celestial stars (night, dimmed proportionally by cloud cover)
        val showStars = condition == WeatherModels.ConditionKind.CLEAR_NIGHT ||
            condition == WeatherModels.ConditionKind.PARTLY_CLOUDY_NIGHT
        if (showStars) {
            val cloudDim = (1f - (cloudCoverPct / 135f)).coerceIn(0.25f, 1f)
            val baseMult = (if (condition == WeatherModels.ConditionKind.CLEAR_NIGHT) 1f else 0.6f) * cloudDim
            val starParallax = scrollShift * 0.04f
            for (s in stars) {
                val twinkle = 0.42f + 0.58f * sin(animTimeSec * s.speed + s.phase)
                val sx = s.xNorm * w
                val sy = s.yNorm * h - starParallax * (0.7f + s.depthLayer * 0.5f)
                val a = (255 * s.alpha * twinkle * baseMult).toInt().coerceIn(0, 255)
                if (s.depthLayer == 1 && twinkle > 0.72f) {
                    particlePaint.color = Color.argb((a * 0.30f).toInt(), 186, 230, 253)
                    particlePaint.style = Paint.Style.FILL
                    canvas.drawCircle(sx, sy, s.size * 2.1f * dp, particlePaint)
                }
                particlePaint.color = Color.argb(a, 240, 248, 255)
                particlePaint.style = Paint.Style.FILL
                canvas.drawCircle(sx, sy, s.size * dp, particlePaint)
            }
        }

        // 3. Sun (with soft volumetric crepuscular rays) or Moon (true crescent Path + halo)
        val orbParallax = scrollShift * 0.08f
        when (condition) {
            WeatherModels.ConditionKind.CLEAR_DAY,
            WeatherModels.ConditionKind.PARTLY_CLOUDY_DAY -> {
                val sunX = w * (0.16f + 0.68f * daylightProgress)
                val arcLift = sin(PI * daylightProgress).toFloat()
                val sunY = h * (0.28f - 0.14f * arcLift) - orbParallax
                val isClear = condition == WeatherModels.ConditionKind.CLEAR_DAY
                val scatterScale = if (isClear) 1.0f else 0.78f

                // Wide realistic Rayleigh/Mie atmospheric forward-scattering bloom
                val wideScatterR = w * 0.62f * scatterScale
                orbPaint.shader = RadialGradient(
                    sunX, sunY, wideScatterR,
                    intArrayOf(
                        Color.argb((125 * scatterScale).toInt(), 255, 248, 214),
                        Color.argb((54 * scatterScale).toInt(), 253, 230, 138),
                        Color.argb((18 * scatterScale).toInt(), 251, 191, 36),
                        Color.argb(0, 251, 191, 36)
                    ),
                    floatArrayOf(0f, 0.24f, 0.56f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(sunX, sunY, wideScatterR, orbPaint)

                // Soft photosphere limb transition (realistic solar disc without cartoon hard ring)
                val discGlowR = 44f * dp
                orbPaint.shader = RadialGradient(
                    sunX, sunY, discGlowR,
                    intArrayOf(
                        Color.argb(252, 255, 253, 240),
                        Color.argb(235, 254, 249, 195),
                        Color.argb(95, 253, 224, 71),
                        Color.argb(0, 253, 224, 71)
                    ),
                    floatArrayOf(0f, 0.42f, 0.68f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(sunX, sunY, discGlowR, orbPaint)
                orbPaint.shader = null
            }
            WeatherModels.ConditionKind.CLEAR_NIGHT,
            WeatherModels.ConditionKind.PARTLY_CLOUDY_NIGHT -> {
                val moonX = w * 0.78f
                val moonY = h * 0.17f - orbParallax
                val haloR = w * 0.32f
                orbPaint.shader = RadialGradient(
                    moonX, moonY, haloR,
                    intArrayOf(
                        Color.argb(115, 224, 242, 254),
                        Color.argb(34, 147, 197, 253),
                        Color.argb(0, 147, 197, 253)
                    ),
                    floatArrayOf(0f, 0.38f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(moonX, moonY, haloR, orbPaint)
                orbPaint.shader = null

                // Faint earthshine disc on shadowed limb
                val moonR = 23f * dp
                orbPaint.color = Color.argb(24, 191, 219, 254)
                canvas.drawCircle(moonX, moonY, moonR, orbPaint)

                // True geometric crescent Path (never stamps sky color over stars/clouds)
                moonDiscPath.reset()
                moonDiscPath.addCircle(moonX, moonY, moonR, Path.Direction.CW)
                moonCutoutPath.reset()
                moonCutoutPath.addCircle(moonX - 9.5f * dp, moonY - 5.5f * dp, moonR * 0.90f, Path.Direction.CW)
                moonCrescentPath.op(moonDiscPath, moonCutoutPath, Path.Op.DIFFERENCE)
                orbPaint.color = Color.rgb(244, 248, 255)
                canvas.drawPath(moonCrescentPath, orbPaint)
            }
            else -> {}
        }

        // 4. Far high-altitude clouds (behind terrain horizon haze)
        val isNightCloud = condition == WeatherModels.ConditionKind.CLEAR_NIGHT ||
            condition == WeatherModels.ConditionKind.PARTLY_CLOUDY_NIGHT
        val showClouds = cloudCoverPct >= 8 ||
            (condition != WeatherModels.ConditionKind.CLEAR_DAY &&
                condition != WeatherModels.ConditionKind.CLEAR_NIGHT)
        val isStormy = condition == WeatherModels.ConditionKind.THUNDERSTORM ||
            condition == WeatherModels.ConditionKind.HEAVY_RAIN ||
            condition == WeatherModels.ConditionKind.RAIN
        val coverFactor = (cloudCoverPct / 100f).coerceIn(0.14f, 1.0f)
        val baseStrength = when (condition) {
            WeatherModels.ConditionKind.CLOUDY,
            WeatherModels.ConditionKind.HEAVY_RAIN,
            WeatherModels.ConditionKind.THUNDERSTORM -> 1.0f
            WeatherModels.ConditionKind.FOG_MIST -> 0.50f
            WeatherModels.ConditionKind.CLEAR_DAY,
            WeatherModels.ConditionKind.CLEAR_NIGHT -> 0.36f
            else -> 0.80f
        }
        val cloudStrength = (baseStrength * (0.45f + 0.55f * coverFactor)).coerceIn(0.16f, 1.0f)
        val farMax = if (cloudCoverPct < 25) 1 else if (cloudCoverPct < 55) 2 else 4
        val nearMax = if (cloudCoverPct < 20) 1 else if (cloudCoverPct < 50) 3 else 6

        if (showClouds) {
            drawCloudLayer(
                canvas = canvas, w = w, h = h, dp = dp,
                targetDepth = 0,
                parallaxY = scrollShift * 0.14f,
                cloudStrength = cloudStrength * 0.82f,
                isStormy = isStormy,
                isNightCloud = isNightCloud,
                maxDraw = farMax
            )
        }

        // 5. Distant weather particles (depthLayer == 0) behind terrain ridges
        drawParticleLayer(canvas, w, h, dp, depthFilter = 0, parallaxY = scrollShift * 0.16f)

        // 6. Layered atmospheric horizon ridges for spatial depth
        ensureRidgePaths(w, h)
        val farRidgeTint = blendColors(curSkyBottom, curSkyTop, 0.38f)
        val nearRidgeTint = blendColors(curSkyBottom, Color.rgb(6, 12, 28), 0.58f)

        canvas.save()
        canvas.translate(0f, -scrollShift * 0.12f)
        ridgePaint.shader = LinearGradient(
            0f, h * 0.58f, 0f, h * 1.05f,
            Color.argb(115, Color.red(farRidgeTint), Color.green(farRidgeTint), Color.blue(farRidgeTint)),
            Color.argb(185, Color.red(curSkyBottom), Color.green(curSkyBottom), Color.blue(curSkyBottom)),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(farRidgePath, ridgePaint)
        canvas.restore()

        // Atmospheric valley mist cushion between far and near ridges
        skyPaint.shader = LinearGradient(
            0f, h * 0.56f, 0f, h * 0.86f,
            intArrayOf(
                Color.argb(0, Color.red(curSkyBottom), Color.green(curSkyBottom), Color.blue(curSkyBottom)),
                Color.argb(56, Color.red(curSkyBottom), Color.green(curSkyBottom), Color.blue(curSkyBottom)),
                Color.argb(0, Color.red(curSkyBottom), Color.green(curSkyBottom), Color.blue(curSkyBottom))
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, h * 0.56f, w, h * 0.86f, skyPaint)
        skyPaint.shader = null

        canvas.save()
        canvas.translate(0f, -scrollShift * 0.22f)
        ridgePaint.shader = LinearGradient(
            0f, h * 0.70f, 0f, h * 1.15f,
            Color.argb(150, Color.red(nearRidgeTint), Color.green(nearRidgeTint), Color.blue(nearRidgeTint)),
            Color.argb(215, Color.red(nearRidgeTint), Color.green(nearRidgeTint), Color.blue(nearRidgeTint)),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(midRidgePath, ridgePaint)
        ridgePaint.shader = null
        canvas.restore()

        // 7. Closer sculpted cumulus cloud layer (depthLayer == 1)
        if (showClouds) {
            drawCloudLayer(
                canvas = canvas, w = w, h = h, dp = dp,
                targetDepth = 1,
                parallaxY = scrollShift * 0.28f,
                cloudStrength = cloudStrength,
                isStormy = isStormy,
                isNightCloud = isNightCloud,
                maxDraw = nearMax
            )
        }

        // 8. Atmospheric haze veil when visibility is reduced
        if (visibilityKm < 7.5) {
            val hazeFrac = ((7.5 - visibilityKm) / 7.5).toFloat().coerceIn(0f, 1f)
            val hazeAlpha = (72f * hazeFrac).toInt().coerceIn(0, 88)
            skyPaint.shader = LinearGradient(
                0f, h * 0.34f, 0f, h,
                intArrayOf(Color.argb(0, 203, 213, 225), Color.argb(hazeAlpha, 203, 213, 225)),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, h * 0.34f, w, h, skyPaint)
            skyPaint.shader = null
        }

        // 9. Mid & near foreground dynamic weather particles
        drawParticleLayer(canvas, w, h, dp, depthFilter = 1, parallaxY = scrollShift * 0.28f)
        drawParticleLayer(canvas, w, h, dp, depthFilter = 2, parallaxY = scrollShift * 0.40f)

        // 10. Thunderstorm multi-branch lightning flash & glowing bolt
        if (condition == WeatherModels.ConditionKind.THUNDERSTORM && lightningAlpha > 0.01f) {
            flashPaint.color = Color.argb((105 * lightningAlpha).toInt().coerceIn(0, 125), 226, 232, 255)
            canvas.drawRect(0f, 0f, w, h, flashPaint)

            if (lightningAlpha > 0.22f) {
                val bx = lightningXNorm * w
                val p1x = bx - 18f * dp
                val p1y = h * 0.16f
                val p2x = bx + 13f * dp
                val p2y = h * 0.24f
                val p3x = bx - 22f * dp
                val p3y = h * 0.37f
                val p4x = bx + 7f * dp
                val p4y = h * 0.48f

                lightningMainPath.reset()
                lightningMainPath.moveTo(bx, h * 0.04f)
                lightningMainPath.lineTo(p1x, p1y)
                lightningMainPath.lineTo(p2x, p2y)
                lightningMainPath.lineTo(p3x, p3y)
                lightningMainPath.lineTo(p4x, p4y)

                lightningBranchPath.reset()
                lightningBranchPath.moveTo(p1x, p1y)
                lightningBranchPath.lineTo(p1x - 26f * dp, p1y + h * 0.09f)
                lightningBranchPath.lineTo(p1x - 16f * dp, p1y + h * 0.16f)

                lightningBranch2Path.reset()
                lightningBranch2Path.moveTo(p2x, p2y)
                lightningBranch2Path.lineTo(p2x + 28f * dp, p2y + h * 0.08f)

                // Outer violet-blue ionized glow
                boltPaint.strokeWidth = 6.2f * dp
                boltPaint.color = Color.argb((105 * lightningAlpha).toInt().coerceIn(0, 130), 192, 132, 252)
                canvas.drawPath(lightningMainPath, boltPaint)

                // Crisp white-violet core + fork branches
                boltPaint.strokeWidth = 2.4f * dp
                boltPaint.color = Color.argb((245 * lightningAlpha).toInt().coerceIn(0, 255), 248, 245, 255)
                canvas.drawPath(lightningMainPath, boltPaint)

                boltPaint.strokeWidth = 1.4f * dp
                boltPaint.color = Color.argb((185 * lightningAlpha).toInt().coerceIn(0, 210), 233, 213, 255)
                canvas.drawPath(lightningBranchPath, boltPaint)
                canvas.drawPath(lightningBranch2Path, boltPaint)
            }
        }

        // 11. Subtle readability scrim for top chrome & hero typography across bright conditions
        val topScrimAlpha = when (condition) {
            WeatherModels.ConditionKind.CLEAR_DAY,
            WeatherModels.ConditionKind.PARTLY_CLOUDY_DAY,
            WeatherModels.ConditionKind.SNOW -> 72
            WeatherModels.ConditionKind.FOG_MIST,
            WeatherModels.ConditionKind.CLOUDY -> 54
            else -> 38
        }
        scrimPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(
                Color.argb(topScrimAlpha, 6, 14, 32),
                Color.argb((topScrimAlpha * 0.35f).toInt(), 6, 14, 32),
                Color.argb(0, 6, 14, 32),
                Color.argb(58, 4, 10, 24)
            ),
            floatArrayOf(0f, 0.36f, 0.62f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, scrimPaint)
        scrimPaint.shader = null
    }

    private fun drawParticleLayer(
        canvas: Canvas,
        w: Float,
        h: Float,
        dp: Float,
        depthFilter: Int,
        parallaxY: Float
    ) {
        when (condition) {
            WeatherModels.ConditionKind.DRIZZLE,
            WeatherModels.ConditionKind.RAIN,
            WeatherModels.ConditionKind.HEAVY_RAIN,
            WeatherModels.ConditionKind.THUNDERSTORM -> {
                val maxRatio = when (condition) {
                    WeatherModels.ConditionKind.DRIZZLE -> 0.45f
                    WeatherModels.ConditionKind.RAIN -> 0.72f
                    else -> 1.0f
                }
                val baseStreak = when (condition) {
                    WeatherModels.ConditionKind.DRIZZLE -> 10f * dp
                    WeatherModels.ConditionKind.RAIN -> 16f * dp
                    else -> 22f * dp
                }
                val depthLenMult = when (depthFilter) {
                    0 -> 0.68f
                    1 -> 1.0f
                    else -> 1.38f
                }
                val streakLen = baseStreak * depthLenMult
                val dxStreak = streakLen * (0.14f + (windSpeedKmh / 155f))
                val baseColor = targetPalette.particlePrimary
                particlePaint.style = Paint.Style.STROKE
                particlePaint.strokeCap = Paint.Cap.ROUND
                val limit = (particles.size * maxRatio).toInt()
                for (i in 0 until limit) {
                    val p = particles[i]
                    if (p.depthLayer != depthFilter) continue
                    val x = p.xNorm * w
                    val y = p.yNorm * h - (parallaxY * 0.25f)
                    particlePaint.strokeWidth = (0.85f + p.size * 0.62f) * dp
                    particlePaint.color = Color.argb(
                        (185 * p.alpha).toInt().coerceIn(18, 195),
                        Color.red(baseColor),
                        Color.green(baseColor),
                        Color.blue(baseColor)
                    )
                    canvas.drawLine(x, y, x + dxStreak, y + streakLen, particlePaint)
                }
            }
            WeatherModels.ConditionKind.SNOW -> {
                particlePaint.style = Paint.Style.FILL
                for (p in particles) {
                    if (p.depthLayer != depthFilter) continue
                    val sx = p.xNorm * w
                    val sy = p.yNorm * h - (parallaxY * 0.22f)
                    val radius = (1.7f + p.size * 2.1f) * dp
                    val centerAlpha = (210 * p.alpha).toInt().coerceIn(28, 228)
                    particlePaint.shader = RadialGradient(
                        sx, sy, radius * 1.4f,
                        Color.argb(centerAlpha, 255, 255, 255),
                        Color.argb(0, 224, 242, 254),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(sx, sy, radius * 1.4f, particlePaint)
                }
                particlePaint.shader = null
            }
            WeatherModels.ConditionKind.FOG_MIST -> {
                particlePaint.style = Paint.Style.FILL
                val fogLimit = minOf(24, particles.size)
                for (i in 0 until fogLimit) {
                    val p = particles[i]
                    if (p.depthLayer != depthFilter) continue
                    val rx = p.xNorm * w
                    val ry = (0.22f + (i / fogLimit.toFloat()) * 0.68f) * h - parallaxY * 0.35f
                    val bw = (150f + depthFilter * 55f) * dp * (0.8f + p.size * 0.35f)
                    val a = ((32 + depthFilter * 10) * p.alpha).toInt().coerceIn(8, 52)
                    particlePaint.shader = RadialGradient(
                        rx, ry, bw,
                        Color.argb(a, 226, 232, 240),
                        Color.argb(0, 226, 232, 240),
                        Shader.TileMode.CLAMP
                    )
                    canvas.save()
                    canvas.scale(1.8f, 0.32f, rx, ry)
                    canvas.drawCircle(rx, ry, bw * 0.55f, particlePaint)
                    canvas.restore()
                }
                particlePaint.shader = null
            }
            else -> {}
        }
    }

    /**
     * Curved sunrise-to-sunset horizon arc showing live solar progression.
     */
    class SolarArcView(context: Context) : View(context) {
        private val d = resources.displayMetrics.density
        private var progress = 0.5f
        private var arcColor = Color.argb(90, 255, 255, 255)
        private var sunColor = Color.parseColor("#FDE047")

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f * d
            pathEffect = DashPathEffect(floatArrayOf(5f * d, 5f * d), 0f)
        }
        private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.6f * d
            strokeCap = Paint.Cap.ROUND
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()

        fun configure(daylightProgress: Float, accent: Int, borderTint: Int) {
            progress = daylightProgress.coerceIn(0f, 1f)
            sunColor = accent
            arcColor = borderTint
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 8f || h <= 8f) return

            val padX = 16f * d
            val arcW = (w - padX * 2f).coerceAtLeast(20f)
            val arcH = (h - 14f * d) * 1.85f
            rect.set(padX, 10f * d, padX + arcW, 10f * d + arcH)

            trackPaint.color = arcColor
            canvas.drawArc(rect, 180f, 180f, false, trackPaint)

            activePaint.color = sunColor
            canvas.drawArc(rect, 180f, 180f * progress, false, activePaint)

            val angleRad = PI + PI * progress
            val cx = rect.centerX() + (rect.width() / 2f) * cos(angleRad).toFloat()
            val cy = rect.centerY() + (rect.height() / 2f) * sin(angleRad).toFloat()

            dotPaint.color = Color.argb(80, Color.red(sunColor), Color.green(sunColor), Color.blue(sunColor))
            canvas.drawCircle(cx, cy, 9.5f * d, dotPaint)
            dotPaint.color = sunColor
            canvas.drawCircle(cx, cy, 4.8f * d, dotPaint)
        }
    }

    companion object {
        fun createWeatherIconDrawable(
            density: Float,
            kind: WeatherModels.ConditionKind,
            sizeDp: Float = 26f
        ): Drawable {
            val px = (sizeDp * density).toInt().coerceAtLeast(16)
            val d = density * (sizeDp / 26f)
            return object : Drawable() {
                private val sunPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = Color.parseColor("#FDE047")
                }
                private val moonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = Color.parseColor("#BFDBFE")
                }
                private val cloudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = Color.parseColor("#F1F5F9")
                }
                private val rainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 1.6f * d
                    strokeCap = Paint.Cap.ROUND
                    color = Color.parseColor("#38BDF8")
                }
                private val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = Color.parseColor("#FACC15")
                }
                private val path = Path()

                override fun getIntrinsicWidth(): Int = px
                override fun getIntrinsicHeight(): Int = px

                private fun drawCloud(canvas: Canvas, cx: Float, cy: Float, scale: Float, tint: Int) {
                    cloudPaint.color = tint
                    val r1 = 4.6f * d * scale
                    val r2 = 3.5f * d * scale
                    val r3 = 3.2f * d * scale
                    canvas.drawCircle(cx - 0.5f * d * scale, cy - 1.5f * d * scale, r1, cloudPaint)
                    canvas.drawCircle(cx - 4.4f * d * scale, cy + 0.8f * d * scale, r2, cloudPaint)
                    canvas.drawCircle(cx + 4.2f * d * scale, cy + 1.0f * d * scale, r3, cloudPaint)
                    canvas.drawRoundRect(
                        cx - 7.8f * d * scale, cy - 0.4f * d * scale,
                        cx + 7.4f * d * scale, cy + 4.2f * d * scale,
                        2.5f * d * scale, 2.5f * d * scale, cloudPaint
                    )
                }

                override fun draw(canvas: Canvas) {
                    val b = bounds
                    val cx = b.exactCenterX()
                    val cy = b.exactCenterY()

                    when (kind) {
                        WeatherModels.ConditionKind.CLEAR_DAY -> {
                            canvas.drawCircle(cx, cy, 5.4f * d, sunPaint)
                            sunPaint.strokeWidth = 1.5f * d
                            sunPaint.style = Paint.Style.STROKE
                            for (a in 0 until 8) {
                                val rad = (a * 45.0) * PI / 180.0
                                val rIn = 7.4f * d
                                val rOut = 9.4f * d
                                canvas.drawLine(
                                    cx + (cos(rad) * rIn).toFloat(),
                                    cy + (sin(rad) * rIn).toFloat(),
                                    cx + (cos(rad) * rOut).toFloat(),
                                    cy + (sin(rad) * rOut).toFloat(),
                                    sunPaint
                                )
                            }
                            sunPaint.style = Paint.Style.FILL
                        }
                        WeatherModels.ConditionKind.CLEAR_NIGHT -> {
                            canvas.drawCircle(cx, cy, 6.2f * d, moonPaint)
                            moonPaint.color = Color.parseColor("#1E3A8A")
                            canvas.drawCircle(cx + 2.8f * d, cy - 2.0f * d, 5.1f * d, moonPaint)
                            moonPaint.color = Color.parseColor("#BFDBFE")
                        }
                        WeatherModels.ConditionKind.PARTLY_CLOUDY_DAY -> {
                            canvas.drawCircle(cx - 3.6f * d, cy - 3.6f * d, 4.2f * d, sunPaint)
                            drawCloud(canvas, cx + 1.2f * d, cy + 1.8f * d, 0.92f, Color.parseColor("#F8FAFC"))
                        }
                        WeatherModels.ConditionKind.PARTLY_CLOUDY_NIGHT -> {
                            canvas.drawCircle(cx - 3.5f * d, cy - 3.6f * d, 4.0f * d, moonPaint)
                            drawCloud(canvas, cx + 1.2f * d, cy + 1.8f * d, 0.92f, Color.parseColor("#E2E8F0"))
                        }
                        WeatherModels.ConditionKind.CLOUDY -> {
                            drawCloud(canvas, cx, cy, 1.05f, Color.parseColor("#CBD5E1"))
                        }
                        WeatherModels.ConditionKind.FOG_MIST -> {
                            drawCloud(canvas, cx, cy - 2.2f * d, 0.85f, Color.parseColor("#CBD5E1"))
                            rainPaint.color = Color.parseColor("#94A3B8")
                            canvas.drawLine(cx - 7f * d, cy + 4.5f * d, cx + 7f * d, cy + 4.5f * d, rainPaint)
                            canvas.drawLine(cx - 5f * d, cy + 7.4f * d, cx + 5f * d, cy + 7.4f * d, rainPaint)
                        }
                        WeatherModels.ConditionKind.DRIZZLE,
                        WeatherModels.ConditionKind.RAIN,
                        WeatherModels.ConditionKind.HEAVY_RAIN -> {
                            drawCloud(canvas, cx, cy - 2.4f * d, 0.92f, Color.parseColor("#E2E8F0"))
                            rainPaint.color = Color.parseColor("#38BDF8")
                            val drops = if (kind == WeatherModels.ConditionKind.DRIZZLE) 2 else 3
                            for (i in 0 until drops) {
                                val ox = (i - (drops - 1) / 2f) * 4.2f * d
                                canvas.drawLine(
                                    cx + ox, cy + 3.2f * d,
                                    cx + ox - 1.4f * d, cy + 7.8f * d,
                                    rainPaint
                                )
                            }
                        }
                        WeatherModels.ConditionKind.THUNDERSTORM -> {
                            drawCloud(canvas, cx, cy - 2.8f * d, 0.92f, Color.parseColor("#94A3B8"))
                            path.reset()
                            path.moveTo(cx + 0.5f * d, cy + 2.0f * d)
                            path.lineTo(cx - 2.6f * d, cy + 6.0f * d)
                            path.lineTo(cx + 0.2f * d, cy + 6.0f * d)
                            path.lineTo(cx - 1.5f * d, cy + 10.2f * d)
                            path.lineTo(cx + 3.0f * d, cy + 4.8f * d)
                            path.lineTo(cx + 0.2f * d, cy + 4.8f * d)
                            path.close()
                            canvas.drawPath(path, boltPaint)
                        }
                        WeatherModels.ConditionKind.SNOW -> {
                            drawCloud(canvas, cx, cy - 2.4f * d, 0.92f, Color.parseColor("#F1F5F9"))
                            sunPaint.color = Color.parseColor("#E0F2FE")
                            canvas.drawCircle(cx - 4.0f * d, cy + 5.6f * d, 1.5f * d, sunPaint)
                            canvas.drawCircle(cx, cy + 6.8f * d, 1.5f * d, sunPaint)
                            canvas.drawCircle(cx + 4.0f * d, cy + 5.6f * d, 1.5f * d, sunPaint)
                            sunPaint.color = Color.parseColor("#FDE047")
                        }
                    }
                }

                override fun setAlpha(alpha: Int) {}
                override fun setColorFilter(colorFilter: ColorFilter?) {}
                @Deprecated("Deprecated in Java")
                override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
            }
        }
    }
}
