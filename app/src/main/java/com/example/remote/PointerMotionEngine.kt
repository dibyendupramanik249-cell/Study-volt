package com.example.remote

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt

data class PointerDelta(
    val dx: Int,
    val dy: Int
)

/**
 * Laptop-grade relative delta trackpad motion engine.
 * - Uses pure relative dx/dy deltas from previous touch points.
 * - Applies a continuous, kink-free power acceleration curve tuned by accelerationStrength.
 * - Accumulates sub-pixel remainders and keeps a separate smooth scroll accumulator.
 */
class PointerMotionEngine {
    private var remX = 0f
    private var remY = 0f
    private var smoothVx = 0f
    private var smoothVy = 0f
    private var scrollRemY = 0f
    private var scrollRemX = 0f

    fun reset() {
        remX = 0f
        remY = 0f
        smoothVx = 0f
        smoothVy = 0f
        scrollRemY = 0f
        scrollRemX = 0f
    }

    fun resetScroll() {
        scrollRemY = 0f
        scrollRemX = 0f
    }

    fun processDelta(
        rawDxPx: Float,
        rawDyPx: Float,
        dtMs: Long,
        sensitivity: Float,
        rttLatencyMs: Long?,
        accelerationStrength: Float = 1.0f
    ): PointerDelta {
        val safeDt = dtMs.coerceIn(4L, 80L).toFloat()
        val distance = hypot(rawDxPx, rawDyPx)
        if (distance < 0.02f) return PointerDelta(0, 0)

        val instVx = rawDxPx / safeDt
        val instVy = rawDyPx / safeDt
        val velAlpha = if (distance < 1.5f) 0.45f else 0.70f
        smoothVx = smoothVx * (1f - velAlpha) + instVx * velAlpha
        smoothVy = smoothVy * (1f - velAlpha) + instVy * velAlpha

        val speed = hypot(smoothVx, smoothVy)
        val accelScale = accelerationStrength.coerceIn(0.4f, 1.8f)

        // Continuous precision-to-flick curve:
        // - Micro movement (< 0.15 px/ms): damped for pixel-accurate targeting
        // - Normal dragging (0.15–1.0 px/ms): smooth progressive ramp
        // - Fast flick (> 1.0 px/ms): boosted proportionally to accelScale
        val baseGain = when {
            speed < 0.15f -> 0.42f + (speed / 0.15f) * 0.23f
            speed < 1.0f -> {
                val t = (speed - 0.15f) / 0.85f
                0.65f + t.pow(1.25f) * 0.80f
            }
            else -> 1.45f + (speed - 1.0f).pow(0.82f) * 0.95f
        }
        val accelGain = (1f + (baseGain - 1f) * accelScale).coerceIn(0.35f, 4.2f)

        val rttScale = when {
            rttLatencyMs == null || rttLatencyMs <= 20L -> 1.0f
            rttLatencyMs <= 50L -> 0.96f
            else -> 0.90f
        }

        val scaledX = rawDxPx * sensitivity * accelGain * rttScale
        val scaledY = rawDyPx * sensitivity * accelGain * rttScale

        val totalX = scaledX + remX
        val totalY = scaledY + remY

        val outX = totalX.roundToInt()
        val outY = totalY.roundToInt()

        remX = (totalX - outX).coerceIn(-1.5f, 1.5f)
        remY = (totalY - outY).coerceIn(-1.5f, 1.5f)

        return PointerDelta(outX, outY)
    }

    /**
     * Converts two-finger drag pixel deltas into smooth Windows wheel ticks
     * (WHEEL_DELTA = 120 per notch, emitting smaller sub-notch deltas for smooth scrolling).
     */
    fun processScroll(
        rawDxPx: Float,
        rawDyPx: Float,
        scrollSpeed: Float
    ): Pair<Int, Int> {
        val factor = 3.4f * scrollSpeed.coerceIn(0.4f, 3.0f)
        scrollRemY += (-rawDyPx * factor)
        scrollRemX += (rawDxPx * factor)

        val outY = if (abs(scrollRemY) >= 8f) {
            val v = scrollRemY.roundToInt()
            scrollRemY -= v
            v
        } else 0

        val outX = if (abs(scrollRemX) >= 10f) {
            val h = scrollRemX.roundToInt()
            scrollRemX -= h
            h
        } else 0

        return outX to outY
    }
}
