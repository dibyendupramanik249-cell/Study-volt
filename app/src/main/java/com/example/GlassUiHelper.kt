package com.example

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView

/**
 * Real-blur & optically clear liquid-glass UI utilities for Pulse Horizon's "Super Glass" theme,
 * plus unified Apple HIG dialog surfaces & fluid critically-damped motion across all themes.
 */
object GlassUiHelper {

    const val THEME_SUPER_GLASS = "super_glass"
    const val THEME_CLASSIC = "classic"

    fun isSuperGlass(themeMode: String?): Boolean = themeMode == THEME_SUPER_GLASS

    fun isClassic(themeMode: String?): Boolean = themeMode == THEME_CLASSIC

    /**
     * Optically clear crystal glass surface: subtle refractive highlight at top,
     * ultra-low translucent dark-sapphire tint (never milky), and crisp specular rim.
     */
    fun createCrystalGlassDrawable(
        density: Float,
        cornerRadiusDp: Float = 20f,
        tintTopArgb: Int = Color.argb(38, 255, 255, 255),
        tintMidArgb: Int = Color.argb(12, 16, 32, 64),
        tintBottomArgb: Int = Color.argb(26, 56, 189, 248),
        borderArgb: Int = Color.argb(132, 255, 255, 255),
        borderWidthDp: Float = 1.15f
    ): LayerDrawable {
        val radiusPx = cornerRadiusDp * density
        val strokePx = (borderWidthDp * density).toInt().coerceAtLeast(1)

        val baseFill = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(tintTopArgb, tintMidArgb, tintBottomArgb)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
        }

        val specularRim = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                Color.argb(60, 255, 255, 255),
                Color.argb(6, 255, 255, 255),
                Color.argb(30, 125, 211, 252)
            )
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setStroke(strokePx, borderArgb)
        }

        return LayerDrawable(arrayOf(baseFill, specularRim))
    }

    fun createCrystalCardDrawable(
        density: Float,
        cornerRadiusDp: Float = 16f,
        accentBorder: Boolean = false
    ): LayerDrawable {
        val border = if (accentBorder) Color.argb(185, 56, 189, 248) else Color.argb(105, 255, 255, 255)
        return createCrystalGlassDrawable(
            density = density,
            cornerRadiusDp = cornerRadiusDp,
            tintTopArgb = Color.argb(34, 255, 255, 255),
            tintMidArgb = Color.argb(18, 12, 24, 52),
            tintBottomArgb = Color.argb(26, 56, 189, 248),
            borderArgb = border,
            borderWidthDp = if (accentBorder) 1.35f else 1.05f
        )
    }

    fun createCrystalPillDrawable(
        density: Float,
        cornerRadiusDp: Float = 22f,
        selected: Boolean = false
    ): LayerDrawable {
        return if (selected) {
            createCrystalGlassDrawable(
                density = density,
                cornerRadiusDp = cornerRadiusDp,
                tintTopArgb = Color.argb(105, 56, 189, 248),
                tintMidArgb = Color.argb(72, 2, 132, 199),
                tintBottomArgb = Color.argb(95, 37, 99, 235),
                borderArgb = Color.argb(195, 186, 230, 253),
                borderWidthDp = 1.25f
            )
        } else {
            createCrystalGlassDrawable(
                density = density,
                cornerRadiusDp = cornerRadiusDp,
                tintTopArgb = Color.argb(34, 255, 255, 255),
                tintMidArgb = Color.argb(16, 14, 28, 56),
                tintBottomArgb = Color.argb(24, 56, 189, 248),
                borderArgb = Color.argb(110, 255, 255, 255),
                borderWidthDp = 1.05f
            )
        }
    }

    /**
     * Smoothly animates staggered child views with critically damped Apple motion (zero overshoot),
     * falling back to immediate/crossfade when Reduced Motion is enabled.
     */
    fun animateStaggerViews(views: List<View>, startDelayStepMs: Long = 18L) {
        if (views.isEmpty()) return
        val reduced = AppleMotion.isReducedMotion(views.first().context)
        views.forEachIndexed { idx, v ->
            if (reduced) {
                v.alpha = 1f
                v.translationY = 0f
                v.scaleX = 1f
                v.scaleY = 1f
            } else {
                v.alpha = 0f
                v.translationY = 8f * v.resources.displayMetrics.density
                v.scaleX = 0.985f
                v.scaleY = 0.985f
                v.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setStartDelay((idx.coerceAtMost(8)) * startDelayStepMs)
                    .setDuration(220L)
                    .setInterpolator(DecelerateInterpolator(2.2f))
                    .start()
            }
        }
    }

    /**
     * Adds instant pointer-down compression & critically-damped recovery while preserving click listeners.
     */
    fun attachGlassPressEffect(view: View) {
        AppleMotion.attachFluidPress(view, pressedScale = 0.965f, pressedAlpha = 0.88f)
    }

    /**
     * Applies unified Apple HIG dialog surfaces, fonts, and critically-damped motion across all themes
     * (Super Glass uses real blurred backdrop snapshot + hairline rim; Light/Dark/Glass use elevated Apple surfaces).
     */
    fun attachGlassDialogBehavior(
        activity: Activity,
        dialog: AlertDialog,
        themeMode: String,
        isDark: Boolean
    ): AlertDialog {
        val superGlass = isSuperGlass(themeMode)
        val reducedTransparency = AppleMotion.isReducedTransparency(activity)
        val capturedBackdrop: Bitmap? = if (superGlass && !reducedTransparency) {
            try {
                captureBlurredDecorSnapshot(activity, scale = 0.20f, blurRadius = 5)
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }

        try {
            configureDialogWindow(dialog, superGlass)
            applyDialogWindowAndViews(
                activity = activity,
                dialog = dialog,
                themeMode = themeMode,
                isDark = isDark,
                fullBlurredBackdrop = capturedBackdrop,
                animateNow = false
            )
        } catch (_: Exception) {}

        var preDrawHooked = false
        var entrancePlayed = false

        fun hookPreDrawOnce() {
            if (preDrawHooked) return
            val decor = dialog.window?.decorView ?: return
            preDrawHooked = true
            val vto = decor.viewTreeObserver
            if (vto.isAlive) {
                vto.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        try {
                            if (decor.viewTreeObserver.isAlive) {
                                decor.viewTreeObserver.removeOnPreDrawListener(this)
                            }
                            applyDialogWindowAndViews(
                                activity = activity,
                                dialog = dialog,
                                themeMode = themeMode,
                                isDark = isDark,
                                fullBlurredBackdrop = capturedBackdrop,
                                animateNow = !entrancePlayed
                            )
                            entrancePlayed = true
                        } catch (_: Exception) {}
                        return true
                    }
                })
            }
        }

        hookPreDrawOnce()

        dialog.setOnShowListener {
            try {
                configureDialogWindow(dialog, superGlass)
                applyDialogWindowAndViews(
                    activity = activity,
                    dialog = dialog,
                    themeMode = themeMode,
                    isDark = isDark,
                    fullBlurredBackdrop = capturedBackdrop,
                    animateNow = !entrancePlayed
                )
                entrancePlayed = true
                hookPreDrawOnce()
                dialog.window?.decorView?.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {}
                    override fun onViewDetachedFromWindow(v: View) {
                        v.removeOnAttachStateChangeListener(this)
                        try {
                            if (capturedBackdrop != null && !capturedBackdrop.isRecycled) {
                                capturedBackdrop.recycle()
                            }
                        } catch (_: Exception) {}
                    }
                })
            } catch (_: Exception) {}
        }
        return dialog
    }

    fun showGlassDialog(
        activity: Activity,
        builder: AlertDialog.Builder,
        themeMode: String,
        isDark: Boolean
    ): AlertDialog {
        val dlg = builder.create()
        attachGlassDialogBehavior(activity, dlg, themeMode, isDark)
        dlg.show()
        return dlg
    }

    private fun configureDialogWindow(dialog: AlertDialog, isSuperGlass: Boolean) {
        val win = dialog.window ?: return
        win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        win.setDimAmount(if (isSuperGlass) 0.16f else 0.42f)
        win.setWindowAnimations(0)
        win.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                win.setBackgroundBlurRadius(0)
            } catch (_: Exception) {}
        }
    }

    private fun applyDialogWindowAndViews(
        activity: Activity,
        dialog: AlertDialog,
        themeMode: String,
        isDark: Boolean,
        fullBlurredBackdrop: Bitmap?,
        animateNow: Boolean = true
    ) {
        val win = dialog.window ?: return
        val density = activity.resources.displayMetrics.density
        val palette = AppleDesignTokens.palette(activity, themeMode, isDark)
        val cornerDp = if (palette.isClassic) 16f else 24f
        val cornerPx = cornerDp * density

        val parentPanelId = activity.resources.getIdentifier("parentPanel", "id", "android")
        val parentPanel = (if (parentPanelId != 0) dialog.findViewById<View>(parentPanelId) else null)
            ?: (win.decorView as? ViewGroup)?.getChildAt(0)

        if (parentPanel != null) {
            parentPanel.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, cornerPx)
                }
            }
            parentPanel.clipToOutline = true

            if (palette.isSuperGlass && !palette.reducedTransparency) {
                val glassOverlay = createCrystalGlassDrawable(
                    density = density,
                    cornerRadiusDp = cornerDp,
                    tintTopArgb = Color.argb(44, 255, 255, 255),
                    tintMidArgb = Color.argb(66, 8, 16, 38),
                    tintBottomArgb = Color.argb(56, 14, 52, 102),
                    borderArgb = if (palette.highContrast) palette.hairlineStrong else Color.argb(145, 255, 255, 255),
                    borderWidthDp = if (palette.highContrast) 1.3f else 1.05f
                )
                var croppedApplied = false
                if (fullBlurredBackdrop != null && !fullBlurredBackdrop.isRecycled &&
                    parentPanel.width > 4 && parentPanel.height > 4
                ) {
                    try {
                        val panelLoc = IntArray(2)
                        val decorLoc = IntArray(2)
                        parentPanel.getLocationOnScreen(panelLoc)
                        activity.window.decorView.getLocationOnScreen(decorLoc)
                        val relX = (panelLoc[0] - decorLoc[0]).coerceAtLeast(0)
                        val relY = (panelLoc[1] - decorLoc[1]).coerceAtLeast(0)
                        val sx = fullBlurredBackdrop.width.toFloat() / activity.window.decorView.width.coerceAtLeast(1)
                        val sy = fullBlurredBackdrop.height.toFloat() / activity.window.decorView.height.coerceAtLeast(1)
                        val cx = (relX * sx).toInt().coerceIn(0, (fullBlurredBackdrop.width - 2).coerceAtLeast(0))
                        val cy = (relY * sy).toInt().coerceIn(0, (fullBlurredBackdrop.height - 2).coerceAtLeast(0))
                        val cw = (parentPanel.width * sx).toInt().coerceIn(1, (fullBlurredBackdrop.width - cx).coerceAtLeast(1))
                        val ch = (parentPanel.height * sy).toInt().coerceIn(1, (fullBlurredBackdrop.height - cy).coerceAtLeast(1))
                        val cropped = Bitmap.createBitmap(fullBlurredBackdrop, cx, cy, cw, ch)
                        val bd = BitmapDrawable(activity.resources, cropped).apply { alpha = 155 }
                        parentPanel.background = LayerDrawable(arrayOf(bd, glassOverlay))
                        croppedApplied = true
                    } catch (_: Exception) {}
                }
                if (!croppedApplied) {
                    parentPanel.background = glassOverlay
                }
            } else {
                parentPanel.background = AppleUi.dialogSurfaceDrawable(activity, palette, cornerDp)
            }

            if (animateNow) {
                val reduced = AppleMotion.isReducedMotion(activity)
                if (reduced) {
                    parentPanel.scaleX = 1f
                    parentPanel.scaleY = 1f
                    parentPanel.translationY = 0f
                    parentPanel.alpha = 0f
                    AppleMotion.springAlpha(parentPanel, 1f, AppleMotion.SpringSpec.SNAPPY)
                } else {
                    parentPanel.alpha = 0f
                    parentPanel.scaleX = 0.96f
                    parentPanel.scaleY = 0.96f
                    parentPanel.translationY = 8f * density
                    AppleMotion.springAlpha(parentPanel, 1f, AppleMotion.SpringSpec.SNAPPY)
                    AppleMotion.springScale(parentPanel, 1f, AppleMotion.SpringSpec.CRITICALLY_DAMPED)
                    AppleMotion.springTranslationY(parentPanel, 0f, AppleMotion.SpringSpec.CRITICALLY_DAMPED)
                }
            }
        }

        val clearIds = listOf("topPanel", "contentPanel", "customPanel", "buttonPanel", "title_template")
        for (name in clearIds) {
            val id = activity.resources.getIdentifier(name, "id", "android")
            if (id != 0) {
                dialog.findViewById<View>(id)?.setBackgroundColor(Color.TRANSPARENT)
            }
        }
        val titleId = activity.resources.getIdentifier("alertTitle", "id", "android")
        if (titleId != 0) {
            dialog.findViewById<TextView>(titleId)?.apply {
                setTextColor(palette.textPrimary)
                AppleType.apply(this, AppleType.Role.TITLE_3, bold = true)
            }
        }
        dialog.findViewById<TextView>(android.R.id.message)?.apply {
            setTextColor(palette.textSecondary)
            AppleType.apply(this, AppleType.Role.SUBHEAD)
            setLineSpacing(2f * density, 1.1f)
        }

        val listId = activity.resources.getIdentifier("select_dialog_listview", "id", "android")
        val listView = if (listId != 0) dialog.findViewById<ListView>(listId) else null
        listView?.apply {
            setBackgroundColor(Color.TRANSPARENT)
            divider = ColorDrawable(palette.hairline)
            dividerHeight = (0.75f * density).toInt().coerceAtLeast(1)
            cacheColorHint = Color.TRANSPARENT
        }

        val minBtnPx = (48f * density).toInt()
        listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL).forEach { which ->
            try {
                dialog.getButton(which)?.apply {
                    isAllCaps = false
                    minimumHeight = minBtnPx
                    AppleType.apply(this, AppleType.Role.SUBHEAD, bold = true)
                    val color = when (which) {
                        AlertDialog.BUTTON_POSITIVE -> palette.accent
                        AlertDialog.BUTTON_NEGATIVE -> palette.textSecondary
                        else -> palette.accent
                    }
                    setTextColor(color)
                    setBackgroundColor(Color.TRANSPARENT)
                    AppleMotion.attachFluidPress(this, pressedScale = 0.96f, pressedAlpha = 0.78f)
                }
            } catch (_: Exception) {}
        }
    }

    /**
     * Captures a fast downscaled snapshot of the activity decorView and blurs it.
     */
    fun captureBlurredDecorSnapshot(
        activity: Activity,
        scale: Float = 0.25f,
        blurRadius: Int = 14
    ): Bitmap? {
        val decor = activity.window?.decorView ?: return null
        val w = decor.width
        val h = decor.height
        if (w <= 0 || h <= 0) return null

        val sw = (w * scale).toInt().coerceAtLeast(16)
        val sh = (h * scale).toInt().coerceAtLeast(16)
        val bmp = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(scale, scale)
        decor.draw(canvas)
        stackBlurInPlace(bmp, blurRadius)
        return bmp
    }

    /**
     * Live hardware/bitmap backdrop blur view. Place this as the bottom-most child inside a
     * rounded FrameLayout (such as topBar, undoBar, or overlay control bars) and point
     * [targetSourceView] at the underlying scrolling/animated view (e.g. WebView or VisualizerView).
     */
    // Sampling a WebView means drawing it into a bitmap on the UI thread. Doing
    // that while the WebView is swapping pages (closing the last tab loads the
    // home page in the same frame the undo bar appears) blocks the UI thread
    // and the screen freezes. Callers that are about to navigate can pause
    // sampling for a short window; blur views simply keep their last image.
    @Volatile private var samplingPausedUntilMs = 0L

    fun pauseSampling(forMs: Long) {
        val safeMs = forMs.coerceIn(0L, 2500L)
        val until = android.os.SystemClock.uptimeMillis() + safeMs
        if (until > samplingPausedUntilMs) samplingPausedUntilMs = until
    }

    fun samplingPauseRemainingMs(): Long =
        (samplingPausedUntilMs - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L)

    class LiveGlassBlurView(
        context: Context,
        private val cornerRadiusDp: Float = 22f,
        private val sampleScale: Float = 0.42f,
        private val blurRadius: Int = 5
    ) : FrameLayout(context) {

        private val imageView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            alpha = 0.86f
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        private val sheenOverlay = View(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }

        private var sourceProvider: (() -> View?)? = null
        private var sampleBitmap: Bitmap? = null
        private val sampleCanvas = Canvas()
        private val mainHandler = Handler(Looper.getMainLooper())
        private var refreshScheduled = false
        private var isDrawingSample = false
        private var lastCaptureAtMs = 0L
        private val locSelf = IntArray(2)
        private val locSrc = IntArray(2)

        private val refreshRunnable = Runnable {
            refreshScheduled = false
            captureAndBlurNow()
        }

        init {
            isClickable = false
            isFocusable = false
            val density = resources.displayMetrics.density
            val radiusPx = cornerRadiusDp * density
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
                }
            }
            clipToOutline = true
            clipChildren = true
            clipToPadding = true

            sheenOverlay.background = createCrystalGlassDrawable(
                density = density,
                cornerRadiusDp = cornerRadiusDp,
                tintTopArgb = Color.argb(42, 255, 255, 255),
                tintMidArgb = Color.argb(10, 14, 28, 58),
                tintBottomArgb = Color.argb(24, 56, 189, 248),
                borderArgb = Color.argb(140, 255, 255, 255),
                borderWidthDp = 1.15f
            )

            addView(imageView)
            addView(sheenOverlay)

            addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
                if (visibility == VISIBLE && (right - left) > 4 && (bottom - top) > 4 && sampleBitmap == null) {
                    // v74: never sample the page inside the layout pass. Drawing a
                    // WebView that is still loading blocks the UI thread, which is
                    // the freeze when the last tab closes in glass mode — the undo
                    // bar is created in the same frame as loadUrl(homeUrl).
                    postDelayed({ captureAndBlurNow(force = true) }, 90L)
                }
            }
        }

        fun setSourceProvider(provider: () -> View?) {
            sourceProvider = provider
            scheduleRefresh(delayMs = 16L)
        }

        fun scheduleRefresh(delayMs: Long = 36L) {
            if (visibility != VISIBLE || isDrawingSample) return
            if (refreshScheduled) return
            refreshScheduled = true
            mainHandler.postDelayed(refreshRunnable, delayMs)
        }

        fun captureAndBlurNow(force: Boolean = false) {
            if (visibility != VISIBLE || isDrawingSample || !isAttachedToWindow) return
            val pausedFor = samplingPauseRemainingMs()
            if (pausedFor > 0L) {
                // Navigation in progress: try again once the pause is over.
                if (!refreshScheduled) {
                    refreshScheduled = true
                    mainHandler.postDelayed(refreshRunnable, pausedFor + 40L)
                }
                return
            }
            val now = android.os.SystemClock.uptimeMillis()
            if (!force && now - lastCaptureAtMs < 64L && sampleBitmap != null) return
            val src = sourceProvider?.invoke() ?: return
            if (!src.isAttachedToWindow || !src.isLaidOut) return
            val w = width
            val h = height
            if (w <= 4 || h <= 4 || src.width <= 4 || src.height <= 4) return

            val sw = (w * sampleScale).toInt().coerceIn(16, 320)
            val sh = (h * sampleScale).toInt().coerceIn(16, 320)

            isDrawingSample = true
            lastCaptureAtMs = now
            try {
                var bmp = sampleBitmap
                if (bmp == null || bmp.isRecycled || bmp.width != sw || bmp.height != sh) {
                    try { bmp?.recycle() } catch (_: Exception) {}
                    bmp = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
                    sampleBitmap = bmp
                }

                getLocationInWindow(locSelf)
                src.getLocationInWindow(locSrc)
                val dx = (locSelf[0] - locSrc[0]).toFloat()
                val dy = (locSelf[1] - locSrc[1]).toFloat()

                bmp.eraseColor(Color.TRANSPARENT)
                sampleCanvas.setBitmap(bmp)
                sampleCanvas.save()
                sampleCanvas.scale(sampleScale, sampleScale)
                sampleCanvas.translate(-dx, -dy)
                src.draw(sampleCanvas)
                sampleCanvas.restore()

                // Always blur strictly inside the downscaled bitmap (never RenderEffect)
                // so hardware layers or visibility toggles cannot bleed blur onto the page.
                stackBlurInPlace(bmp, blurRadius)

                imageView.setImageBitmap(bmp)
                imageView.invalidate()
            } catch (_: Exception) {
            } finally {
                isDrawingSample = false
            }
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w > 0 && h > 0 && visibility == VISIBLE) {
                if (sampleBitmap == null) {
                    post { captureAndBlurNow(force = true) }
                } else {
                    scheduleRefresh(delayMs = 16L)
                }
            }
        }

        override fun onDetachedFromWindow() {
            mainHandler.removeCallbacks(refreshRunnable)
            refreshScheduled = false
            super.onDetachedFromWindow()
        }

        fun release() {
            mainHandler.removeCallbacks(refreshRunnable)
            refreshScheduled = false
            imageView.setImageDrawable(null)
            try {
                sampleBitmap?.let { if (!it.isRecycled) it.recycle() }
            } catch (_: Exception) {}
            sampleBitmap = null
        }
    }

    /**
     * Fast in-place O(W*H) StackBlur (Mario Klingemann algorithm) for ARGB_8888 bitmaps.
     * Safe for unit testing and pre-Android 12 / software blur surfaces.
     */
    fun stackBlurInPlace(bitmap: Bitmap, radiusInput: Int) {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 1 || h <= 1) return

        val pix = IntArray(w * h)
        bitmap.getPixels(pix, 0, w, 0, 0, w, h)
        stackBlurPixelsInPlace(pix, w, h, radiusInput)
        bitmap.setPixels(pix, 0, w, 0, 0, w, h)
    }

    fun stackBlurPixelsInPlace(pix: IntArray, w: Int, h: Int, radiusInput: Int) {
        if (w <= 1 || h <= 1 || pix.size < w * h) return
        val radius = radiusInput.coerceIn(1, 40)

        val wm = w - 1
        val hm = h - 1
        val wh = w * h
        val div = radius + radius + 1

        val r = IntArray(wh)
        val g = IntArray(wh)
        val b = IntArray(wh)
        var rsum: Int
        var gsum: Int
        var bsum: Int
        var x: Int
        var y: Int
        var i: Int
        var p: Int
        var yp: Int
        var yi: Int
        var yw: Int
        val vmin = IntArray(maxOf(w, h))

        var divsum = (div + 1) shr 1
        divsum *= divsum
        val dv = IntArray(256 * divsum)
        i = 0
        while (i < 256 * divsum) {
            dv[i] = i / divsum
            i++
        }

        yi = 0
        yw = 0

        val stack = Array(div) { IntArray(3) }
        var stackpointer: Int
        var stackstart: Int
        var sir: IntArray
        var rbs: Int
        val r1 = radius + 1
        var routsum: Int
        var goutsum: Int
        var boutsum: Int
        var rinsum: Int
        var ginsum: Int
        var binsum: Int

        y = 0
        while (y < h) {
            bsum = 0
            gsum = 0
            rsum = 0
            boutsum = 0
            goutsum = 0
            routsum = 0
            binsum = 0
            ginsum = 0
            rinsum = 0
            i = -radius
            while (i <= radius) {
                p = pix[yi + minOf(wm, maxOf(i, 0))]
                sir = stack[i + radius]
                sir[0] = (p and 0xff0000) shr 16
                sir[1] = (p and 0x00ff00) shr 8
                sir[2] = p and 0x0000ff
                rbs = r1 - kotlin.math.abs(i)
                rsum += sir[0] * rbs
                gsum += sir[1] * rbs
                bsum += sir[2] * rbs
                if (i > 0) {
                    rinsum += sir[0]
                    ginsum += sir[1]
                    binsum += sir[2]
                } else {
                    routsum += sir[0]
                    goutsum += sir[1]
                    boutsum += sir[2]
                }
                i++
            }
            stackpointer = radius

            x = 0
            while (x < w) {
                r[yi] = dv[rsum]
                g[yi] = dv[gsum]
                b[yi] = dv[bsum]

                rsum -= routsum
                gsum -= goutsum
                bsum -= boutsum

                stackstart = stackpointer - radius + div
                sir = stack[stackstart % div]

                routsum -= sir[0]
                goutsum -= sir[1]
                boutsum -= sir[2]

                if (y == 0) {
                    vmin[x] = minOf(x + radius + 1, wm)
                }
                p = pix[yw + vmin[x]]

                sir[0] = (p and 0xff0000) shr 16
                sir[1] = (p and 0x00ff00) shr 8
                sir[2] = p and 0x0000ff

                rinsum += sir[0]
                ginsum += sir[1]
                binsum += sir[2]

                rsum += rinsum
                gsum += ginsum
                bsum += binsum

                stackpointer = (stackpointer + 1) % div
                sir = stack[stackpointer % div]

                routsum += sir[0]
                goutsum += sir[1]
                boutsum += sir[2]

                rinsum -= sir[0]
                ginsum -= sir[1]
                binsum -= sir[2]

                yi++
                x++
            }
            yw += w
            y++
        }

        x = 0
        while (x < w) {
            bsum = 0
            gsum = 0
            rsum = 0
            boutsum = 0
            goutsum = 0
            routsum = 0
            binsum = 0
            ginsum = 0
            rinsum = 0
            yp = -radius * w
            i = -radius
            while (i <= radius) {
                yi = maxOf(0, yp) + x
                sir = stack[i + radius]
                sir[0] = r[yi]
                sir[1] = g[yi]
                sir[2] = b[yi]
                rbs = r1 - kotlin.math.abs(i)
                rsum += r[yi] * rbs
                gsum += g[yi] * rbs
                bsum += b[yi] * rbs
                if (i > 0) {
                    rinsum += sir[0]
                    ginsum += sir[1]
                    binsum += sir[2]
                } else {
                    routsum += sir[0]
                    goutsum += sir[1]
                    boutsum += sir[2]
                }
                if (i < hm) {
                    yp += w
                }
                i++
            }
            yi = x
            stackpointer = radius
            y = 0
            while (y < h) {
                pix[yi] = (-0x1000000 and pix[yi]) or (dv[rsum] shl 16) or (dv[gsum] shl 8) or dv[bsum]

                rsum -= routsum
                gsum -= goutsum
                bsum -= boutsum

                stackstart = stackpointer - radius + div
                sir = stack[stackstart % div]

                routsum -= sir[0]
                goutsum -= sir[1]
                boutsum -= sir[2]

                if (x == 0) {
                    vmin[y] = minOf(y + r1, hm) * w
                }
                p = x + vmin[y]

                sir[0] = r[p]
                sir[1] = g[p]
                sir[2] = b[p]

                rinsum += sir[0]
                ginsum += sir[1]
                binsum += sir[2]

                rsum += rinsum
                gsum += ginsum
                bsum += binsum

                stackpointer = (stackpointer + 1) % div
                sir = stack[stackpointer]

                routsum += sir[0]
                goutsum += sir[1]
                boutsum += sir[2]

                rinsum -= sir[0]
                ginsum -= sir[1]
                binsum -= sir[2]

                yi += w
                y++
            }
            x++
        }
    }
}
