package com.example

import android.animation.ValueAnimator
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Physically-grounded fluid motion utilities modeled after Apple's Designing Fluid Interfaces:
 * - Instant pointer-down response (<= 80ms) with drag-out cancellation hysteresis.
 * - Critically damped springs (damping = 1.0) by default; gentle underdamped bounce (~0.82)
 *   reserved for momentum handoff.
 * - Interruptible spring driver that preserves current value and velocity on mid-flight retarget.
 * - Exponential momentum projection and progressive rubber-band boundary resistance.
 * - Automatic Reduced Motion support via system animator duration scale.
 */
object AppleMotion {

    data class SpringSpec(
        val dampingRatio: Float = 1.0f,
        val response: Float = 0.34f
    ) {
        companion object {
            val CRITICALLY_DAMPED = SpringSpec(dampingRatio = 1.0f, response = 0.34f)
            val SNAPPY = SpringSpec(dampingRatio = 1.0f, response = 0.24f)
            val REPOSITION = SpringSpec(dampingRatio = 1.0f, response = 0.40f)
            val SHEET = SpringSpec(dampingRatio = 1.0f, response = 0.36f)
            val MOMENTUM_HANDOFF = SpringSpec(dampingRatio = 0.82f, response = 0.34f)
        }
    }

    private const val TAG_PRESS_ATTACHED = 0x50484D31
    private const val TAG_SPRING_X = 0x50484D32
    private const val TAG_SPRING_Y = 0x50484D33
    private const val TAG_SPRING_SCALE = 0x50484D34
    private const val TAG_SPRING_ALPHA = 0x50484D35

    fun isReducedMotion(context: Context): Boolean {
        return try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        } catch (_: Exception) {
            false
        }
    }

    fun isReducedTransparency(context: Context): Boolean {
        return try {
            Settings.Secure.getInt(context.contentResolver, "accessibility_reduce_transparency", 0) == 1
        } catch (_: Exception) {
            false
        }
    }

    fun isHighContrast(context: Context): Boolean {
        return try {
            Settings.Secure.getInt(context.contentResolver, "high_text_contrast_enabled", 0) == 1
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Exponential deceleration projection: where a gesture is going based on release velocity (px/s).
     */
    fun projectMomentum(
        currentPosition: Float,
        velocityPxPerSec: Float,
        decelerationRate: Float = 0.998f
    ): Float {
        val clampedRate = decelerationRate.coerceIn(0.90f, 0.9995f)
        val distance = (velocityPxPerSec / 1000f) * clampedRate / (1f - clampedRate)
        return currentPosition + distance
    }

    /**
     * Progressive edge resistance so boundaries slow gently instead of hitting a brick wall.
     */
    fun rubberBand(overshoot: Float, dimension: Float, constant: Float = 0.55f): Float {
        if (dimension <= 0f || overshoot == 0f) return 0f
        val d = dimension.coerceAtLeast(1f)
        return (overshoot * d * constant) / (d + constant * abs(overshoot))
    }

    /**
     * Interruptible 1D spring animator preserving live value and velocity across mid-flight retargets.
     */
    class SpringDriver(
        initialValue: Float = 0f,
        private val settleEpsilon: Float = 0.002f,
        private val onUpdate: (value: Float) -> Unit,
        private val onEnd: (() -> Unit)? = null
    ) {
        var currentValue: Float = initialValue
            private set
        var currentVelocity: Float = 0f
            private set
        var targetValue: Float = initialValue
            private set

        private var spec: SpringSpec = SpringSpec.CRITICALLY_DAMPED
        private var startDisp: Float = 0f
        private var startVel: Float = 0f
        private var startTimeNs: Long = 0L
        private var animator: ValueAnimator? = null
        val isRunning: Boolean
            get() = animator?.isRunning == true

        fun snapTo(value: Float) {
            cancelInternal()
            currentValue = value
            targetValue = value
            currentVelocity = 0f
            onUpdate(value)
        }

        fun animateTo(
            target: Float,
            spring: SpringSpec = SpringSpec.CRITICALLY_DAMPED,
            initialVelocity: Float? = null,
            reducedMotion: Boolean = false
        ) {
            if (reducedMotion || spring.response <= 0.01f) {
                snapTo(target)
                onEnd?.invoke()
                return
            }

            // Interrupt cleanly from live presentation value + live velocity (no jump / brick wall)
            if (animator?.isRunning == true) {
                sampleAtNow()
            }
            val v0 = initialVelocity ?: currentVelocity
            targetValue = target
            spec = spring
            startDisp = currentValue - target
            startVel = v0

            if (abs(startDisp) < settleEpsilon && abs(startVel) < settleEpsilon * 20f) {
                snapTo(target)
                onEnd?.invoke()
                return
            }

            startTimeNs = System.nanoTime()
            if (animator == null) {
                animator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 4000L
                    repeatCount = ValueAnimator.INFINITE
                    addUpdateListener {
                        stepFrame()
                    }
                }
            }
            if (animator?.isRunning != true) {
                animator?.start()
            }
        }

        private fun sampleAtNow() {
            val elapsedSec = ((System.nanoTime() - startTimeNs).coerceAtLeast(0L)) / 1_000_000_000.0
            evaluateAt(elapsedSec)
        }

        private fun stepFrame() {
            val elapsedSec = ((System.nanoTime() - startTimeNs).coerceAtLeast(0L)) / 1_000_000_000.0
            evaluateAt(elapsedSec)
            onUpdate(currentValue)

            val done = abs(currentValue - targetValue) < settleEpsilon &&
                abs(currentVelocity) < settleEpsilon * 24f &&
                elapsedSec > 0.04
            if (done) {
                currentValue = targetValue
                currentVelocity = 0f
                cancelInternal()
                onUpdate(targetValue)
                onEnd?.invoke()
            }
        }

        private fun evaluateAt(t: Double) {
            val omega = (2.0 * Math.PI) / spec.response.coerceAtLeast(0.05f).toDouble()
            val z = spec.dampingRatio.coerceIn(0.35f, 1.4f).toDouble()
            val x0 = startDisp.toDouble()
            val v0 = startVel.toDouble()

            val disp: Double
            val vel: Double
            if (z >= 0.999) {
                val e = exp(-omega * t)
                val c2 = v0 + omega * x0
                disp = (x0 + c2 * t) * e
                vel = (v0 - omega * c2 * t) * e
            } else {
                val omegaD = omega * sqrt(1.0 - z * z)
                val b = (v0 + z * omega * x0) / omegaD
                val cosT = cos(omegaD * t)
                val sinT = sin(omegaD * t)
                val e = exp(-z * omega * t)
                disp = e * (x0 * cosT + b * sinT)
                vel = e * ((b * omegaD - z * omega * x0) * cosT - (x0 * omegaD + z * omega * b) * sinT)
            }
            currentValue = (targetValue + disp).toFloat()
            currentVelocity = vel.toFloat()
        }

        fun cancel() {
            cancelInternal()
        }

        private fun cancelInternal() {
            animator?.cancel()
            animator = null
        }
    }

    fun animateSpringFloat(
        from: Float,
        to: Float,
        spec: SpringSpec = SpringSpec.CRITICALLY_DAMPED,
        initialVelocity: Float = 0f,
        reducedMotion: Boolean = false,
        epsilon: Float = 0.002f,
        onUpdate: (Float) -> Unit,
        onEnd: (() -> Unit)? = null
    ): SpringDriver {
        val driver = SpringDriver(
            initialValue = from,
            settleEpsilon = epsilon,
            onUpdate = onUpdate,
            onEnd = onEnd
        )
        driver.animateTo(to, spec, initialVelocity, reducedMotion)
        return driver
    }

    fun springTranslationX(
        view: View,
        to: Float,
        spec: SpringSpec = SpringSpec.CRITICALLY_DAMPED,
        initialVelocity: Float? = null,
        onEnd: (() -> Unit)? = null
    ) {
        val existing = view.getTag(TAG_SPRING_X) as? SpringDriver
        val driver = existing ?: SpringDriver(
            initialValue = view.translationX,
            settleEpsilon = 0.35f,
            onUpdate = { view.translationX = it }
        ).also { view.setTag(TAG_SPRING_X, it) }
        driver.animateTo(to, spec, initialVelocity, isReducedMotion(view.context))
        if (onEnd != null) {
            if (isReducedMotion(view.context)) onEnd() else {
                // Attach lightweight completion watcher when explicit callback needed
                SpringDriver(
                    initialValue = view.translationX,
                    settleEpsilon = 0.35f,
                    onUpdate = { view.translationX = it },
                    onEnd = onEnd
                ).also {
                    existing?.cancel()
                    view.setTag(TAG_SPRING_X, it)
                    it.animateTo(to, spec, initialVelocity ?: driver.currentVelocity, false)
                }
            }
        }
    }

    fun springTranslationY(
        view: View,
        to: Float,
        spec: SpringSpec = SpringSpec.CRITICALLY_DAMPED,
        initialVelocity: Float? = null,
        onEnd: (() -> Unit)? = null
    ) {
        val existing = view.getTag(TAG_SPRING_Y) as? SpringDriver
        val reduced = isReducedMotion(view.context)
        if (onEnd == null && existing != null) {
            existing.animateTo(to, spec, initialVelocity, reduced)
            return
        }
        existing?.cancel()
        val driver = SpringDriver(
            initialValue = view.translationY,
            settleEpsilon = 0.35f,
            onUpdate = { view.translationY = it },
            onEnd = onEnd
        )
        view.setTag(TAG_SPRING_Y, driver)
        driver.animateTo(to, spec, initialVelocity ?: existing?.currentVelocity, reduced)
    }

    fun springScale(
        view: View,
        to: Float,
        spec: SpringSpec = SpringSpec.SNAPPY,
        initialVelocity: Float? = null,
        onEnd: (() -> Unit)? = null
    ) {
        val existing = view.getTag(TAG_SPRING_SCALE) as? SpringDriver
        val reduced = isReducedMotion(view.context)
        if (onEnd == null && existing != null) {
            existing.animateTo(to, spec, initialVelocity, reduced)
            return
        }
        existing?.cancel()
        val driver = SpringDriver(
            initialValue = view.scaleX,
            settleEpsilon = 0.0015f,
            onUpdate = {
                view.scaleX = it
                view.scaleY = it
            },
            onEnd = onEnd
        )
        view.setTag(TAG_SPRING_SCALE, driver)
        driver.animateTo(to, spec, initialVelocity ?: existing?.currentVelocity, reduced)
    }

    fun springAlpha(
        view: View,
        to: Float,
        spec: SpringSpec = SpringSpec.SNAPPY,
        onEnd: (() -> Unit)? = null
    ) {
        val existing = view.getTag(TAG_SPRING_ALPHA) as? SpringDriver
        val reduced = isReducedMotion(view.context)
        if (onEnd == null && existing != null) {
            existing.animateTo(to, spec, null, reduced)
            return
        }
        existing?.cancel()
        val driver = SpringDriver(
            initialValue = view.alpha,
            settleEpsilon = 0.004f,
            onUpdate = { view.alpha = it.coerceIn(0f, 1f) },
            onEnd = onEnd
        )
        view.setTag(TAG_SPRING_ALPHA, driver)
        driver.animateTo(to, spec, existing?.currentVelocity, reduced)
    }

    enum class HapticStyle {
        NONE,
        SELECTION,
        TICK,
        SNAP,
        CONFIRM,
        REJECT
    }

    /**
     * Tactile press feedback that compresses immediately on ACTION_DOWN, supports drag-away
     * cancellation hysteresis (~10dp), and recovers via critically damped spring (zero overshoot).
     */
    fun attachFluidPress(
        view: View,
        pressedScale: Float = 0.965f,
        pressedAlpha: Float = 0.86f,
        hapticOnDown: Boolean = false,
        hapticStyle: HapticStyle = if (hapticOnDown) HapticStyle.TICK else HapticStyle.NONE
    ) {
        if (view.getTag(TAG_PRESS_ATTACHED) == true) return
        view.setTag(TAG_PRESS_ATTACHED, true)
        val density = view.resources.displayMetrics.density
        val slopPx = maxOf(ViewConfiguration.get(view.context).scaledTouchSlop.toFloat(), 10f * density)

        var isPressedVisual = false
        var downX = 0f
        var downY = 0f

        fun setPressedVisual(pressed: Boolean, fromDown: Boolean = false) {
            if (isPressedVisual == pressed) return
            isPressedVisual = pressed
            val reduced = isReducedMotion(view.context)
            if (pressed) {
                if (fromDown && hapticStyle != HapticStyle.NONE) {
                    performHaptic(view, hapticStyle)
                }
                if (reduced) {
                    view.alpha = pressedAlpha
                } else {
                    view.animate().cancel()
                    view.animate()
                        .scaleX(pressedScale)
                        .scaleY(pressedScale)
                        .alpha(pressedAlpha)
                        .setDuration(75L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                }
            } else {
                view.animate().cancel()
                if (reduced) {
                    view.scaleX = 1f
                    view.scaleY = 1f
                    view.alpha = 1f
                } else {
                    springScale(view, 1f, SpringSpec.SNAPPY)
                    springAlpha(view, 1f, SpringSpec.SNAPPY)
                }
            }
        }

        view.setOnTouchListener { v, event ->
            if (!v.isEnabled || !v.isClickable) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    setPressedVisual(pressed = true, fromDown = true)
                }
                MotionEvent.ACTION_MOVE -> {
                    val outside = event.x < -slopPx || event.x > v.width + slopPx ||
                        event.y < -slopPx || event.y > v.height + slopPx
                    val movedFar = abs(event.x - downX) > slopPx * 2.2f || abs(event.y - downY) > slopPx * 2.2f
                    setPressedVisual(pressed = !(outside || movedFar), fromDown = false)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    setPressedVisual(pressed = false, fromDown = false)
                }
            }
            false
        }
    }

    /**
     * Harmonic damped error shake paired with reject haptic feedback.
     */
    fun shakeError(view: View) {
        hapticReject(view)
        if (isReducedMotion(view.context)) {
            springAlpha(view, 0.72f, SpringSpec(1.0f, 0.14f)) {
                springAlpha(view, 1f, SpringSpec(1.0f, 0.18f))
            }
            return
        }
        val amp = 11f * view.resources.displayMetrics.density
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 360L
            addUpdateListener { va ->
                val t = va.animatedFraction
                val decay = exp((-4.8 * t).toDouble()).toFloat()
                val wave = sin((t * Math.PI * 5.0)).toFloat()
                view.translationX = amp * decay * wave
            }
        }
        anim.start()
    }

    fun performHaptic(view: View, style: HapticStyle) {
        if (style == HapticStyle.NONE) return
        try {
            if (!view.isHapticFeedbackEnabled) {
                view.isHapticFeedbackEnabled = true
            }
            val constant = when (style) {
                HapticStyle.NONE -> return
                HapticStyle.SELECTION -> {
                    if (Build.VERSION.SDK_INT >= 34) {
                        HapticFeedbackConstants.SEGMENT_TICK
                    } else {
                        HapticFeedbackConstants.CLOCK_TICK
                    }
                }
                HapticStyle.TICK -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        HapticFeedbackConstants.KEYBOARD_TAP
                    } else {
                        HapticFeedbackConstants.VIRTUAL_KEY
                    }
                }
                HapticStyle.SNAP -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        HapticFeedbackConstants.GESTURE_END
                    } else {
                        HapticFeedbackConstants.CLOCK_TICK
                    }
                }
                HapticStyle.CONFIRM -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        HapticFeedbackConstants.CONFIRM
                    } else {
                        HapticFeedbackConstants.VIRTUAL_KEY
                    }
                }
                HapticStyle.REJECT -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        HapticFeedbackConstants.REJECT
                    } else {
                        HapticFeedbackConstants.LONG_PRESS
                    }
                }
            }
            view.performHapticFeedback(constant)
        } catch (_: Exception) {}
    }

    fun hapticSelection(view: View) = performHaptic(view, HapticStyle.SELECTION)

    fun hapticTick(view: View) = performHaptic(view, HapticStyle.TICK)

    fun hapticSnap(view: View) = performHaptic(view, HapticStyle.SNAP)

    fun hapticConfirm(view: View) = performHaptic(view, HapticStyle.CONFIRM)

    fun hapticReject(view: View) = performHaptic(view, HapticStyle.REJECT)

    fun hapticByKind(view: View, kind: String?) {
        val style = when (kind?.trim()?.lowercase()) {
            null, "", "none" -> HapticStyle.NONE
            "selection", "select", "nav", "tab", "step" -> HapticStyle.SELECTION
            "snap", "medium", "impact", "detent", "gesture" -> HapticStyle.SNAP
            "confirm", "success" -> HapticStyle.CONFIRM
            "reject", "error", "warning", "boundary" -> HapticStyle.REJECT
            else -> HapticStyle.TICK
        }
        performHaptic(view, style)
    }
}
