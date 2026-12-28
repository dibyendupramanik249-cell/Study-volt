package com.example

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.roundToInt

/**
 * Full-screen overlay container for Disk Visualiser with live controls and templates.
 */
class DiskVisualizerOverlay(
    private val activity: Activity,
    private val onPickSong: () -> Unit,
    private val onExportMp4: () -> Unit,
    private val onClose: () -> Unit,
    private val isSuperGlass: Boolean = false,
    initialTemplate: VisualizerTemplate = VisualizerTemplate.NEON_VINYL,
    private val onTemplateSelected: (VisualizerTemplate) -> Unit = {},
    initialPalette: VisualizerColorPalette? = null,
    initialMotionSmoothing: Boolean = true,
    private val onMotionSmoothingChanged: (Boolean) -> Unit = {}
) : FrameLayout(activity) {

    val visualizerView = DiskVisualizerView(activity)

    private var topBarRef: LinearLayout? = null
    private var bottomRef: LinearLayout? = null

    private val vibrator = activity.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    private var hapticStrength = 0.0f

    private data class ColorPreset(val label: String, val color: Int?, val dynamicAlbum: Boolean = false)

    private val colorPresets = listOf(
        ColorPreset("Album", null, dynamicAlbum = true),
        ColorPreset("Rainbow", null, dynamicAlbum = false),
        ColorPreset("Red", Color.parseColor("#FF453A")),
        ColorPreset("Orange", Color.parseColor("#FF9F0A")),
        ColorPreset("Yellow", Color.parseColor("#FFD60A")),
        ColorPreset("Green", Color.parseColor("#30D158")),
        ColorPreset("Blue", Color.parseColor("#0A84FF")),
        ColorPreset("Cyan", Color.parseColor("#38BDF8")),
        ColorPreset("Purple", Color.parseColor("#BF5AF2")),
        ColorPreset("White", Color.parseColor("#FFFFFF"))
    )
    private var currentColorIndex = 0
    private var selectedTemplate: VisualizerTemplate = initialTemplate
    private val templateChipViews = mutableListOf<Pair<VisualizerTemplate, TextView>>()

    private var colorBtnRef: TextView? = null
    private var smoothBtnRef: TextView? = null
    private var paletteDots = listOf<View>()
    private var paletteLabelRef: TextView? = null
    private var motionSmoothing = initialMotionSmoothing

    private val ap: ApplePalette = AppleDesignTokens.palette(
        activity,
        if (isSuperGlass) GlassUiHelper.THEME_SUPER_GLASS else "dark",
        true
    )

    init {
        setBackgroundColor(Color.parseColor("#07080D"))
        isClickable = true
        isFocusable = true

        visualizerView.motionSmoothingEnabled = motionSmoothing
        visualizerView.useTrackPalette = true
        visualizerView.setTrackPalette(initialPalette, animate = false)
        visualizerView.template = selectedTemplate

        addView(
            visualizerView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )

        visualizerView.onBeatHitListener = { beat ->
            if (hapticStrength > 0f && vibrator != null && vibrator.hasVibrator()) {
                val durMs = 30L
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val amp = (beat * 255f * hapticStrength).toInt().coerceIn(1, 255)
                    try {
                        if (vibrator.hasAmplitudeControl()) {
                            vibrator.vibrate(VibrationEffect.createOneShot(durMs, amp))
                        } else {
                            vibrator.vibrate(
                                VibrationEffect.createOneShot(durMs, VibrationEffect.DEFAULT_AMPLITUDE)
                            )
                        }
                    } catch (_: Exception) {}
                } else {
                    @Suppress("DEPRECATION")
                    try { vibrator.vibrate(durMs) } catch (_: Exception) {}
                }
            }
        }

        setupTopBar()
        setupBottomControls()

        if (!AppleMotion.isReducedMotion(activity)) {
            alpha = 0f
            AppleMotion.springAlpha(this, 1f, AppleMotion.SpringSpec.SNAPPY)
        }
    }

    private fun px(v: Float): Int = AppleUi.dpx(activity, v)

    private fun pillBg(fillColor: Int, strokeColor: Int = ap.hairline) = if (isSuperGlass) {
        GlassUiHelper.createCrystalPillDrawable(activity.resources.displayMetrics.density, 20f)
    } else {
        AppleUi.rippleSurface(activity, ap, fillColor, 20f, strokeColor, 0.85f)
    }

    private fun setupTopBar() {
        val topBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(14f), px(14f), px(14f), px(12f))
            setBackgroundColor(if (isSuperGlass) Color.argb(145, 7, 13, 27) else Color.argb(175, 10, 12, 18))
        }
        topBarRef = topBar

        val closeBtn = AppleUi.createCircleIconButton(
            context = activity,
            palette = ap,
            icon = AppleUi.closeIconDrawable(activity, Color.WHITE, 18f),
            contentDescription = "Close visualizer",
            sizeDp = 48f,
            filled = true
        ) {
            onClose()
        }.apply {
            background = pillBg(Color.argb(165, 28, 30, 42))
        }
        topBar.addView(closeBtn)

        val spacer = View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        topBar.addView(spacer)

        fun topActionPill(
            label: String,
            textColor: Int = Color.WHITE,
            fillColor: Int = Color.argb(180, 28, 30, 42),
            strokeColor: Int = ap.hairline,
            desc: String,
            onClick: (TextView) -> Unit
        ): TextView {
            return TextView(activity).apply {
                text = label
                AppleType.apply(this, AppleType.Role.FOOTNOTE, bold = true)
                setTextColor(textColor)
                gravity = Gravity.CENTER
                minimumHeight = px(48f)
                setPadding(px(14f), 0, px(14f), 0)
                isClickable = true
                isFocusable = true
                contentDescription = desc
                background = pillBg(fillColor, strokeColor)
                setOnClickListener {
                    AppleMotion.hapticTick(this)
                    onClick(this)
                }
                AppleMotion.attachFluidPress(this, pressedScale = 0.94f, pressedAlpha = 0.85f)
            }
        }

        val songBtn = topActionPill(
            label = "Song",
            desc = "Choose audio track"
        ) { onPickSong() }
        topBar.addView(songBtn)

        val modeBtn = topActionPill(
            label = "Focus",
            desc = "Switch visualizer edge mode"
        ) { btn ->
            if (visualizerView.mode == DiskVisualizerView.Mode.DISK) {
                visualizerView.mode = DiskVisualizerView.Mode.DISK_AND_EDGE
                btn.text = "Focus + Edge"
            } else {
                visualizerView.mode = DiskVisualizerView.Mode.DISK
                btn.text = "Focus"
            }
        }
        topBar.addView(
            modeBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = px(8f)
            }
        )

        val exportBtn = topActionPill(
            label = "Export MP4",
            textColor = Color.WHITE,
            fillColor = ap.accent,
            strokeColor = ap.accent,
            desc = "Export visualizer video"
        ) { onExportMp4() }
        topBar.addView(
            exportBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = px(8f)
            }
        )

        val topLp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP
        }
        addView(topBar, topLp)
    }

    private fun setupBottomControls() {
        val density = activity.resources.displayMetrics.density
        val bottomContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(14f), px(14f), px(14f), px(16f))
            background = if (isSuperGlass) {
                createRoundedTopDrawable(Color.argb(214, 7, 13, 27), 24f)
            } else {
                createRoundedTopDrawable(Color.argb(232, 16, 17, 23), 24f)
            }
        }
        bottomRef = bottomContainer

        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(4f), 0, px(2f), px(8f))
        }

        val templateHeader = TextView(activity).apply {
            text = "TEMPLATE"
            AppleType.apply(this, AppleType.Role.CAPTION_2, bold = true)
            letterSpacing = 0.10f
            setTextColor(ap.textSecondary)
        }
        headerRow.addView(templateHeader)

        val dotSize = px(8f)
        val dotGap = px(4f)
        val dots = List(3) { idx ->
            View(activity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ap.textTertiary)
                }
            }.also { v ->
                headerRow.addView(v, LinearLayout.LayoutParams(dotSize, dotSize).apply {
                    leftMargin = if (idx == 0) px(10f) else dotGap
                })
            }
        }
        paletteDots = dots

        val pLabel = TextView(activity).apply {
            AppleType.apply(this, AppleType.Role.CAPTION_1)
            setTextColor(ap.textSecondary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(px(6f), 0, px(8f), 0)
        }
        paletteLabelRef = pLabel
        headerRow.addView(pLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val smoothToggle = TextView(activity).apply {
            AppleType.apply(this, AppleType.Role.CAPTION_1, bold = true)
            gravity = Gravity.CENTER
            minimumHeight = px(48f)
            setPadding(px(14f), px(8f), px(14f), px(8f))
            isClickable = true
            isFocusable = true
            contentDescription = "Toggle hardware-accelerated motion smoothing"
            setOnClickListener {
                AppleMotion.hapticTick(this)
                setMotionSmoothingEnabled(!motionSmoothing)
                onMotionSmoothingChanged(motionSmoothing)
            }
            AppleMotion.attachFluidPress(this, pressedScale = 0.95f, pressedAlpha = 0.85f)
        }
        smoothBtnRef = smoothToggle
        headerRow.addView(smoothToggle)
        bottomContainer.addView(headerRow)

        val templateScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val templateRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        templateChipViews.clear()
        val chipMinH = px(48f)
        val chipPadH = px(15f)
        val chipPadV = px(8f)
        val chipGap = px(8f)

        VisualizerTemplate.values().forEach { tpl ->
            val chip = TextView(activity).apply {
                text = tpl.displayName
                AppleType.apply(this, AppleType.Role.FOOTNOTE, bold = true)
                gravity = Gravity.CENTER
                minHeight = chipMinH
                setPadding(chipPadH, chipPadV, chipPadH, chipPadV)
                isClickable = true
                isFocusable = true
                contentDescription = "Visualizer template ${tpl.displayName}"
                setOnClickListener {
                    AppleMotion.hapticTick(this)
                    selectTemplate(tpl)
                }
                AppleMotion.attachFluidPress(this, pressedScale = 0.95f, pressedAlpha = 0.85f)
            }
            templateChipViews.add(tpl to chip)
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                rightMargin = chipGap
            }
            templateRow.addView(chip, lp)
        }
        templateScroll.addView(templateRow)
        bottomContainer.addView(
            templateScroll,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = px(12f)
            }
        )
        refreshTemplateChips()
        refreshSmoothToggle()

        // Live controls row: [ Colour ] [ Vibration ] [ Haptics ]
        val controlsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val colorBtn = TextView(activity).apply {
            AppleType.apply(this, AppleType.Role.CAPTION_1, bold = true)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            minimumHeight = px(48f)
            setPadding(px(14f), px(8f), px(14f), px(8f))
            isClickable = true
            isFocusable = true
            background = if (isSuperGlass) {
                GlassUiHelper.createCrystalPillDrawable(density, 20f)
            } else {
                AppleUi.rippleSurface(activity, ap, Color.parseColor("#242632"), 20f, ap.hairline)
            }
            setOnClickListener {
                AppleMotion.hapticTick(this)
                currentColorIndex = (currentColorIndex + 1) % colorPresets.size
                val preset = colorPresets[currentColorIndex]
                visualizerView.useTrackPalette = preset.dynamicAlbum
                visualizerView.customColor = preset.color
                refreshColorControls()
            }
            AppleMotion.attachFluidPress(this, pressedScale = 0.95f, pressedAlpha = 0.85f)
        }
        colorBtnRef = colorBtn
        controlsRow.addView(colorBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        refreshColorControls()

        val vibLayout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = px(10f)
                rightMargin = px(6f)
            }
        }
        val vibLabel = TextView(activity).apply {
            text = "Vibration 100%"
            AppleType.apply(this, AppleType.Role.MONO_STAT)
            textSize = 11.5f
            setTextColor(ap.textSecondary)
            gravity = Gravity.CENTER
        }
        val vibBar = SeekBar(activity).apply {
            max = 200
            progress = 100
            var lastStep = progress / 25
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar?, p: Int, fromUser: Boolean) {
                    visualizerView.vibrationMultiplier = p / 100f
                    vibLabel.text = "Vibration $p%"
                    val step = p / 25
                    if (fromUser && step != lastStep) {
                        lastStep = step
                        if (b != null) AppleMotion.hapticSelection(b)
                    }
                }
                override fun onStartTrackingTouch(b: SeekBar?) {
                    if (b != null) AppleMotion.hapticSelection(b)
                }
                override fun onStopTrackingTouch(b: SeekBar?) {
                    if (b != null) AppleMotion.hapticSnap(b)
                }
            })
        }
        vibLayout.addView(vibLabel)
        vibLayout.addView(vibBar)
        controlsRow.addView(vibLayout)

        val hapLayout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = px(6f)
            }
        }
        val hapLabel = TextView(activity).apply {
            text = "Haptics Off"
            AppleType.apply(this, AppleType.Role.MONO_STAT)
            textSize = 11.5f
            setTextColor(ap.textSecondary)
            gravity = Gravity.CENTER
        }
        val hapBar = SeekBar(activity).apply {
            max = 100
            progress = 0
            var lastStep = progress / 25
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar?, p: Int, fromUser: Boolean) {
                    hapticStrength = p / 100f
                    hapLabel.text = if (p == 0) "Haptics Off" else "Haptics $p%"
                    val step = p / 25
                    if (fromUser && step != lastStep) {
                        lastStep = step
                        if (b != null) AppleMotion.hapticSelection(b)
                    }
                }
                override fun onStartTrackingTouch(b: SeekBar?) {
                    if (b != null) AppleMotion.hapticSelection(b)
                }
                override fun onStopTrackingTouch(b: SeekBar?) {
                    if (b != null && b.progress > 0) AppleMotion.hapticSnap(b)
                }
            })
        }
        hapLayout.addView(hapLabel)
        hapLayout.addView(hapBar)
        controlsRow.addView(hapLayout)

        bottomContainer.addView(controlsRow)

        val bottomLp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM
        }
        addView(bottomContainer, bottomLp)
    }

    fun setTrackPalette(palette: VisualizerColorPalette?) {
        visualizerView.setTrackPalette(palette)
        refreshColorControls()
    }

    fun setMotionSmoothingEnabled(enabled: Boolean) {
        motionSmoothing = enabled
        visualizerView.motionSmoothingEnabled = enabled
        refreshSmoothToggle()
    }

    private fun refreshSmoothToggle() {
        val btn = smoothBtnRef ?: return
        val density = activity.resources.displayMetrics.density
        btn.text = if (motionSmoothing) "Smooth On" else "Smooth Off"
        btn.background = if (isSuperGlass) {
            GlassUiHelper.createCrystalPillDrawable(density, 18f, selected = motionSmoothing)
        } else {
            AppleUi.roundedDrawable(
                context = activity,
                fillColor = if (motionSmoothing) ap.accentSoft else Color.parseColor("#1E202B"),
                cornerRadiusDp = 18f,
                strokeColor = if (motionSmoothing) ap.accent else ap.hairline,
                strokeDp = 1.0f
            )
        }
        btn.setTextColor(if (motionSmoothing) ap.accent else ap.textSecondary)
    }

    private fun refreshColorControls() {
        val preset = colorPresets[currentColorIndex]
        val pal = visualizerView.trackPalette
        val btn = colorBtnRef
        if (btn != null) {
            btn.text = "${preset.label} ·"
            val textCol = when {
                preset.color != null -> preset.color
                preset.dynamicAlbum && pal != null -> pal.primary
                else -> Color.WHITE
            }
            btn.setTextColor(textCol)
        }

        val showDots = preset.dynamicAlbum && pal != null
        val dotColors = if (pal != null) intArrayOf(pal.primary, pal.secondary, pal.accent) else intArrayOf()
        paletteDots.forEachIndexed { idx, view ->
            if (showDots && idx < dotColors.size) {
                view.visibility = View.VISIBLE
                (view.background as? GradientDrawable)?.setColor(dotColors[idx])
            } else {
                view.visibility = View.GONE
            }
        }
        paletteLabelRef?.apply {
            text = when {
                preset.dynamicAlbum && pal != null -> pal.sourceLabel
                preset.dynamicAlbum -> "Auto Palette"
                else -> ""
            }
            visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun selectTemplate(template: VisualizerTemplate) {
        selectedTemplate = template
        visualizerView.template = template
        refreshTemplateChips()
        onTemplateSelected(template)
    }

    private fun refreshTemplateChips() {
        val density = activity.resources.displayMetrics.density
        for ((tpl, chip) in templateChipViews) {
            val active = (tpl == selectedTemplate)
            chip.background = if (isSuperGlass) {
                GlassUiHelper.createCrystalPillDrawable(density, 20f, selected = active)
            } else {
                AppleUi.roundedDrawable(
                    context = activity,
                    fillColor = if (active) ap.accent else Color.parseColor("#1D1F2A"),
                    cornerRadiusDp = 20f,
                    strokeColor = if (active) ap.accent else ap.hairline,
                    strokeDp = 1.0f
                )
            }
            chip.setTextColor(if (active) Color.WHITE else ap.textSecondary)
        }
    }

    private fun applyInsets() {
        var top = 0
        var bottom = 0
        var known = false
        try {
            val wi = ViewCompat.getRootWindowInsets(this)
            val bars = wi?.getInsets(WindowInsetsCompat.Type.systemBars())
            if (bars != null) {
                top = bars.top
                bottom = bars.bottom
                known = true
            }
        } catch (_: Exception) {}
        if (!known) {
            top = sysDimen("status_bar_height")
            bottom = sysDimen("navigation_bar_height")
        }
        topBarRef?.setPadding(px(14f), top + px(10f), px(14f), px(12f))
        bottomRef?.setPadding(px(14f), px(14f), px(14f), bottom + px(14f))
    }

    private fun sysDimen(name: String): Int {
        val id = resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else 0
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        applyInsets()
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            applyInsets()
            insets
        }
        ViewCompat.requestApplyInsets(this)
    }

    private fun createRoundedTopDrawable(color: Int, radiusDp: Float): GradientDrawable {
        val r = radiusDp * activity.resources.displayMetrics.density
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(color)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            setStroke(px(0.85f).coerceAtLeast(1), ap.hairline)
        }
    }
}
