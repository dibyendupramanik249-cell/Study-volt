package com.example

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.min

/**
 * Interactive 3x3 pattern lock grid supporting touch drag, automatic midpoint
 * dot connection, visual error feedback, and theme-adaptive colors.
 */
class PatternLockView(context: Context) : View(context) {

    var onPatternStarted: (() -> Unit)? = null
    var onPatternCompleted: ((List<Int>) -> Unit)? = null

    private val selectedDots = mutableListOf<Int>()
    private var isDragging = false
    private var touchX = 0f
    private var touchY = 0f
    private var isErrorState = false

    private var idleDotColor = Color.argb(140, 148, 163, 184)
    private var activeColor = Color.parseColor("#0A84FF")
    private var errorColor = Color.parseColor("#FF453A")

    private val dp = context.resources.displayMetrics.density

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * dp
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 4.0f * dp
    }
    private val linePath = Path()

    private val clearErrorRunnable = Runnable {
        isErrorState = false
        selectedDots.clear()
        invalidate()
    }

    fun setThemeColors(idleColor: Int, accentColor: Int, errorCol: Int = Color.parseColor("#FF453A")) {
        idleDotColor = idleColor
        activeColor = accentColor
        errorColor = errorCol
        invalidate()
    }

    fun clearPattern() {
        removeCallbacks(clearErrorRunnable)
        isErrorState = false
        isDragging = false
        selectedDots.clear()
        invalidate()
    }

    fun showErrorAndClear(delayMs: Long = 650L) {
        removeCallbacks(clearErrorRunnable)
        isErrorState = true
        isDragging = false
        invalidate()
        postDelayed(clearErrorRunnable, delayMs)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val defaultSize = (260f * dp).toInt()
        val w = resolveSize(defaultSize, widthMeasureSpec)
        val h = resolveSize(defaultSize, heightMeasureSpec)
        val side = min(w, h)
        setMeasuredDimension(side, side)
    }

    private fun dotCenter(index: Int): Pair<Float, Float> {
        val pad = width * 0.16f
        val step = (width - pad * 2f) / 2f
        val row = index / 3
        val col = index % 3
        return (pad + col * step) to (pad + row * step)
    }

    private fun findHitDot(x: Float, y: Float): Int? {
        val hitRadius = (width / 6f) * 0.72f
        for (i in 0..8) {
            val (cx, cy) = dotCenter(i)
            if (hypot((x - cx).toDouble(), (y - cy).toDouble()) <= hitRadius) {
                return i
            }
        }
        return null
    }

    private fun addDotWithMidpoint(dot: Int) {
        if (selectedDots.contains(dot)) return
        val last = selectedDots.lastOrNull()
        if (last != null) {
            val r1 = last / 3
            val c1 = last % 3
            val r2 = dot / 3
            val c2 = dot % 3
            if ((r1 + r2) % 2 == 0 && (c1 + c2) % 2 == 0) {
                val mid = ((r1 + r2) / 2) * 3 + ((c1 + c2) / 2)
                if (mid != last && mid != dot && !selectedDots.contains(mid)) {
                    selectedDots.add(mid)
                }
            }
        }
        selectedDots.add(dot)
        AppleMotion.hapticSelection(this)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(clearErrorRunnable)
                isErrorState = false
                selectedDots.clear()
                touchX = event.x
                touchY = event.y
                val hit = findHitDot(event.x, event.y)
                if (hit != null) {
                    isDragging = true
                    selectedDots.add(hit)
                    AppleMotion.hapticSelection(this)
                    onPatternStarted?.invoke()
                    invalidate()
                    return true
                }
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!isDragging) return false
                touchX = event.x
                touchY = event.y
                val hit = findHitDot(event.x, event.y)
                if (hit != null) {
                    addDotWithMidpoint(hit)
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!isDragging) return false
                isDragging = false
                invalidate()
                if (selectedDots.isNotEmpty()) {
                    onPatternCompleted?.invoke(selectedDots.toList())
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val strokeColor = if (isErrorState) errorColor else activeColor

        // Draw connecting lines
        if (selectedDots.isNotEmpty()) {
            linePath.reset()
            val (firstX, firstY) = dotCenter(selectedDots.first())
            linePath.moveTo(firstX, firstY)
            for (i in 1 until selectedDots.size) {
                val (nx, ny) = dotCenter(selectedDots[i])
                linePath.lineTo(nx, ny)
            }
            if (isDragging) {
                linePath.lineTo(touchX, touchY)
            }
            linePaint.color = Color.argb(
                185,
                Color.red(strokeColor),
                Color.green(strokeColor),
                Color.blue(strokeColor)
            )
            canvas.drawPath(linePath, linePaint)
        }

        val dotRadius = 7f * dp
        val ringRadius = 18f * dp
        for (i in 0..8) {
            val (cx, cy) = dotCenter(i)
            val active = selectedDots.contains(i)
            if (active) {
                ringPaint.color = Color.argb(
                    130,
                    Color.red(strokeColor),
                    Color.green(strokeColor),
                    Color.blue(strokeColor)
                )
                dotPaint.color = strokeColor
                canvas.drawCircle(cx, cy, ringRadius, ringPaint)
                canvas.drawCircle(cx, cy, dotRadius * 1.25f, dotPaint)
            } else {
                dotPaint.color = idleDotColor
                canvas.drawCircle(cx, cy, dotRadius, dotPaint)
            }
        }
    }
}
