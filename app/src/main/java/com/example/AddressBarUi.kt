package com.example

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.OvalShape
import android.graphics.drawable.shapes.RoundRectShape

/**
 * Custom vector drawables, pill surfaces, and state helpers for the redesigned address bar.
 */
object AddressBarUi {

    enum class LeadingMode {
        BACK,
        INCOGNITO,
        SEARCH,
        HTTPS_LOCK,
        HTTP_GLOBE
    }

    fun resolveLeadingMode(
        url: String?,
        hasFocus: Boolean,
        incognitoMode: Boolean
    ): LeadingMode {
        if (hasFocus) return LeadingMode.BACK
        val u = url?.trim().orEmpty()
        if (u.isEmpty() || u.startsWith("file:///android_asset/")) {
            return if (incognitoMode) LeadingMode.INCOGNITO else LeadingMode.SEARCH
        }
        if (u.startsWith("https://", ignoreCase = true)) {
            return if (incognitoMode) LeadingMode.INCOGNITO else LeadingMode.HTTPS_LOCK
        }
        if (u.startsWith("http://", ignoreCase = true)) {
            return if (incognitoMode) LeadingMode.INCOGNITO else LeadingMode.HTTP_GLOBE
        }
        return if (incognitoMode) LeadingMode.INCOGNITO else LeadingMode.SEARCH
    }

    fun formatAddressText(url: String?): String {
        val u = url?.trim().orEmpty()
        if (u.isEmpty() || u.startsWith("file:///android_asset/")) return ""
        return u
    }

    fun formatTabCountLabel(tabCount: Int): String {
        val safe = tabCount.coerceAtLeast(1)
        return if (safe > 99) "99+" else safe.toString()
    }

    fun createSearchPillDrawable(
        density: Float,
        isSuperGlass: Boolean,
        isGlass: Boolean,
        isDark: Boolean,
        isFocused: Boolean,
        isIncognito: Boolean,
        colSurface: Int,
        colLine: Int,
        colAccent: Int,
        isClassic: Boolean = false
    ): GradientDrawable {
        val radiusPx = (if (isClassic) 12f else 24f) * density
        val strokeWidthDp = when {
            isFocused && isClassic -> 1.75f
            isFocused -> 1.6f
            isClassic -> 1.05f
            else -> 0.85f
        }
        val strokePx = (strokeWidthDp * density).toInt().coerceAtLeast(1)

        val fillColor = when {
            isClassic -> if (isFocused) Color.parseColor("#1E293B") else Color.parseColor("#0F172A")
            isSuperGlass -> if (isFocused) Color.argb(74, 255, 255, 255) else Color.argb(40, 255, 255, 255)
            isGlass -> if (isFocused) Color.argb(240, 20, 32, 60) else Color.argb(220, 15, 24, 46)
            isDark -> if (isFocused) Color.parseColor("#23252D") else Color.parseColor("#1C1D24")
            else -> if (isFocused) Color.WHITE else Color.parseColor("#E9E9EF")
        }

        val strokeColor = when {
            isFocused && isIncognito -> Color.parseColor("#BF5AF2")
            isFocused -> colAccent
            isIncognito -> if (isDark || isSuperGlass || isGlass || isClassic) Color.argb(165, 191, 90, 242) else Color.argb(160, 137, 68, 171)
            isClassic -> Color.argb(115, 6, 182, 212)
            isSuperGlass -> Color.argb(110, 255, 255, 255)
            isGlass -> Color.parseColor("#2B3F6B")
            else -> colLine
        }

        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fillColor)
            setStroke(strokePx, strokeColor)
        }
    }

    fun createToolbarButtonBackground(
        density: Float,
        rippleColor: Int,
        contentDrawable: Drawable? = null,
        cornerRadiusDp: Float = 14f
    ): Drawable {
        val r = cornerRadiusDp * density
        val mask = ShapeDrawable(
            RoundRectShape(floatArrayOf(r, r, r, r, r, r, r, r), null, null)
        ).apply {
            paint.color = Color.WHITE
        }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), contentDrawable, mask)
    }

    fun createCircleRippleBackground(
        rippleColor: Int,
        contentDrawable: Drawable? = null
    ): Drawable {
        val mask = ShapeDrawable(OvalShape()).apply {
            paint.color = Color.WHITE
        }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), contentDrawable, mask)
    }

    fun createTabBoxDrawable(
        density: Float,
        borderColor: Int
    ): Drawable {
        return object : Drawable() {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.8f * density
                color = borderColor
            }
            private val boxRect = RectF()

            override fun draw(canvas: Canvas) {
                val b = bounds
                if (b.isEmpty) return
                val side = 20.5f * density
                val cx = b.exactCenterX()
                val cy = b.exactCenterY()
                boxRect.set(cx - side / 2f, cy - side / 2f, cx + side / 2f, cy + side / 2f)
                val rad = 5.5f * density
                canvas.drawRoundRect(boxRect, rad, rad, paint)
            }

            override fun setAlpha(alpha: Int) { paint.alpha = alpha }
            override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }

    fun createThreeDotsDrawable(
        density: Float,
        dotColor: Int
    ): Drawable {
        return object : Drawable() {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = dotColor
            }

            override fun draw(canvas: Canvas) {
                val b = bounds
                if (b.isEmpty) return
                val cx = b.exactCenterX()
                val cy = b.exactCenterY()
                val r = 1.95f * density
                val step = 5.6f * density
                canvas.drawCircle(cx, cy - step, r, paint)
                canvas.drawCircle(cx, cy, r, paint)
                canvas.drawCircle(cx, cy + step, r, paint)
            }

            override fun setAlpha(alpha: Int) { paint.alpha = alpha }
            override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }

    fun createHomeDrawable(
        density: Float,
        strokeColor: Int
    ): Drawable {
        return object : Drawable() {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.85f * density
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                color = strokeColor
            }
            private val path = Path()

            override fun draw(canvas: Canvas) {
                val b = bounds
                if (b.isEmpty) return
                val cx = b.exactCenterX()
                val cy = b.exactCenterY()
                val s = 9.2f * density
                path.reset()
                // Roof
                path.moveTo(cx - s, cy - 0.5f * density)
                path.lineTo(cx, cy - s)
                path.lineTo(cx + s, cy - 0.5f * density)
                // Walls & floor
                val wallX = s * 0.72f
                val bottomY = cy + s * 0.85f
                path.moveTo(cx - wallX, cy + 1.2f * density)
                path.lineTo(cx - wallX, bottomY)
                path.lineTo(cx - 2.3f * density, bottomY)
                path.lineTo(cx - 2.3f * density, cy + 3.2f * density)
                path.lineTo(cx + 2.3f * density, cy + 3.2f * density)
                path.lineTo(cx + 2.3f * density, bottomY)
                path.lineTo(cx + wallX, bottomY)
                path.lineTo(cx + wallX, cy + 1.2f * density)
                canvas.drawPath(path, paint)
            }

            override fun setAlpha(alpha: Int) { paint.alpha = alpha }
            override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }

    fun createSparkleDrawable(
        density: Float,
        tintColor: Int
    ): Drawable {
        return object : Drawable() {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = tintColor
            }
            private val path = Path()

            override fun draw(canvas: Canvas) {
                val b = bounds
                if (b.isEmpty) return
                val cx = b.exactCenterX()
                val cy = b.exactCenterY()
                val outer = 7.8f * density
                val inner = 2.4f * density
                path.reset()
                path.moveTo(cx, cy - outer)
                path.quadTo(cx + inner * 0.35f, cy - inner * 0.35f, cx + outer, cy)
                path.quadTo(cx + inner * 0.35f, cy + inner * 0.35f, cx, cy + outer)
                path.quadTo(cx - inner * 0.35f, cy + inner * 0.35f, cx - outer, cy)
                path.quadTo(cx - inner * 0.35f, cy - inner * 0.35f, cx, cy - outer)
                path.close()
                canvas.drawPath(path, paint)
                // Tiny companion sparkle at top-right
                val sx = cx + 6.4f * density
                val sy = cy - 5.8f * density
                val sr = 1.6f * density
                canvas.drawCircle(sx, sy, sr, paint)
            }

            override fun setAlpha(alpha: Int) { paint.alpha = alpha }
            override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }

    fun createSearchDrawable(
        density: Float,
        tintColor: Int
    ): Drawable {
        return object : Drawable() {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.75f * density
                strokeCap = Paint.Cap.ROUND
                color = tintColor
            }

            override fun draw(canvas: Canvas) {
                val b = bounds
                if (b.isEmpty) return
                val cx = b.exactCenterX() - 1.2f * density
                val cy = b.exactCenterY() - 1.2f * density
                val r = 5.2f * density
                canvas.drawCircle(cx, cy, r, paint)
                val startOffset = r * 0.72f
                canvas.drawLine(
                    cx + startOffset,
                    cy + startOffset,
                    cx + r + 3.6f * density,
                    cy + r + 3.6f * density,
                    paint
                )
            }

            override fun setAlpha(alpha: Int) { paint.alpha = alpha }
            override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }

    fun createLockDrawable(
        density: Float,
        tintColor: Int
    ): Drawable {
        return object : Drawable() {
            private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.6f * density
                strokeCap = Paint.Cap.ROUND
                color = tintColor
            }
            private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = tintColor
            }
            private val bodyRect = RectF()
            private val arcRect = RectF()

            override fun draw(canvas: Canvas) {
                val b = bounds
                if (b.isEmpty) return
                val cx = b.exactCenterX()
                val cy = b.exactCenterY()
                val bw = 10.4f * density
                val bh = 7.6f * density
                val topBody = cy - 0.6f * density
                bodyRect.set(cx - bw / 2f, topBody, cx + bw / 2f, topBody + bh)
                canvas.drawRoundRect(bodyRect, 2.2f * density, 2.2f * density, fillPaint)

                val shackleR = 3.2f * density
                arcRect.set(cx - shackleR, topBody - shackleR * 1.45f, cx + shackleR, topBody + shackleR * 0.55f)
                canvas.drawArc(arcRect, 180f, 180f, false, strokePaint)
            }

            override fun setAlpha(alpha: Int) {
                strokePaint.alpha = alpha
                fillPaint.alpha = alpha
            }
            override fun setColorFilter(colorFilter: ColorFilter?) {
                strokePaint.colorFilter = colorFilter
                fillPaint.colorFilter = colorFilter
            }
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }

    fun createGlobeDrawable(
        density: Float,
        tintColor: Int
    ): Drawable {
        return object : Drawable() {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.45f * density
                color = tintColor
            }
            private val oval = RectF()

            override fun draw(canvas: Canvas) {
                val b = bounds
                if (b.isEmpty) return
                val cx = b.exactCenterX()
                val cy = b.exactCenterY()
                val r = 6.8f * density
                canvas.drawCircle(cx, cy, r, paint)
                oval.set(cx - 3.1f * density, cy - r, cx + 3.1f * density, cy + r)
                canvas.drawOval(oval, paint)
                canvas.drawLine(cx - r, cy, cx + r, cy, paint)
            }

            override fun setAlpha(alpha: Int) { paint.alpha = alpha }
            override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }

    fun createBackArrowDrawable(
        density: Float,
        tintColor: Int
    ): Drawable {
        return object : Drawable() {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.9f * density
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                color = tintColor
            }
            private val path = Path()

            override fun draw(canvas: Canvas) {
                val b = bounds
                if (b.isEmpty) return
                val cx = b.exactCenterX()
                val cy = b.exactCenterY()
                val halfW = 6.5f * density
                val tipX = cx - halfW
                path.reset()
                path.moveTo(cx + halfW, cy)
                path.lineTo(tipX, cy)
                path.moveTo(tipX + 4.8f * density, cy - 4.8f * density)
                path.lineTo(tipX, cy)
                path.lineTo(tipX + 4.8f * density, cy + 4.8f * density)
                canvas.drawPath(path, paint)
            }

            override fun setAlpha(alpha: Int) { paint.alpha = alpha }
            override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }

    fun createClearDrawable(
        density: Float,
        circleColor: Int,
        crossColor: Int
    ): Drawable {
        return object : Drawable() {
            private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = circleColor
            }
            private val xPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.75f * density
                strokeCap = Paint.Cap.ROUND
                color = crossColor
            }

            override fun draw(canvas: Canvas) {
                val b = bounds
                if (b.isEmpty) return
                val cx = b.exactCenterX()
                val cy = b.exactCenterY()
                canvas.drawCircle(cx, cy, 9.5f * density, bgPaint)
                val d = 3.6f * density
                canvas.drawLine(cx - d, cy - d, cx + d, cy + d, xPaint)
                canvas.drawLine(cx + d, cy - d, cx - d, cy + d, xPaint)
            }

            override fun setAlpha(alpha: Int) {
                bgPaint.alpha = alpha
                xPaint.alpha = alpha
            }
            override fun setColorFilter(colorFilter: ColorFilter?) {
                bgPaint.colorFilter = colorFilter
                xPaint.colorFilter = colorFilter
            }
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }

    fun createGoDrawable(
        density: Float,
        pillColor: Int,
        arrowColor: Int
    ): Drawable {
        return object : Drawable() {
            private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = pillColor
            }
            private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.9f * density
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                color = arrowColor
            }
            private val path = Path()

            override fun draw(canvas: Canvas) {
                val b = bounds
                if (b.isEmpty) return
                val cx = b.exactCenterX()
                val cy = b.exactCenterY()
                canvas.drawCircle(cx, cy, 12f * density, bgPaint)
                val half = 4.6f * density
                path.reset()
                path.moveTo(cx - half, cy)
                path.lineTo(cx + half, cy)
                path.moveTo(cx + half - 3.8f * density, cy - 3.8f * density)
                path.lineTo(cx + half, cy)
                path.lineTo(cx + half - 3.8f * density, cy + 3.8f * density)
                canvas.drawPath(path, arrowPaint)
            }

            override fun setAlpha(alpha: Int) {
                bgPaint.alpha = alpha
                arrowPaint.alpha = alpha
            }
            override fun setColorFilter(colorFilter: ColorFilter?) {
                bgPaint.colorFilter = colorFilter
                arrowPaint.colorFilter = colorFilter
            }
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }
}
