package com.example

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RoundRectShape
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Unified Apple HIG-aligned color tokens across Light, Dark, Glass, and Super Glass,
 * including Increased Contrast and Reduced Transparency adaptations.
 */
data class ApplePalette(
    val themeMode: String,
    val isDark: Boolean,
    val isGlass: Boolean,
    val isSuperGlass: Boolean,
    val highContrast: Boolean,
    val reducedTransparency: Boolean,
    val bgCanvas: Int,
    val surfacePrimary: Int,
    val surfaceSecondary: Int,
    val surfaceElevated: Int,
    val surfaceGrouped: Int,
    val surfaceMuted: Int,
    val hairline: Int,
    val hairlineStrong: Int,
    val specularRim: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val textTertiary: Int,
    val accent: Int,
    val accentSoft: Int,
    val accentOnFill: Int,
    val green: Int,
    val orange: Int,
    val red: Int,
    val indigo: Int,
    val teal: Int,
    val scrimColor: Int,
    val pillFill: Int,
    val pillStroke: Int,
    val switchTrackOff: Int,
    val switchTrackOn: Int,
    val switchThumb: Int,
    val isClassic: Boolean = false
)

object AppleDesignTokens {

    fun palette(context: Context, themeMode: String, isDarkNow: Boolean): ApplePalette {
        val superGlass = GlassUiHelper.isSuperGlass(themeMode)
        val classic = GlassUiHelper.isClassic(themeMode)
        val glass = themeMode == "glass"
        val highContrast = AppleMotion.isHighContrast(context)
        val reducedTransparency = AppleMotion.isReducedTransparency(context)

        return when {
            classic -> ApplePalette(
                themeMode = themeMode,
                isDark = true,
                isGlass = false,
                isSuperGlass = false,
                highContrast = highContrast,
                reducedTransparency = reducedTransparency,
                bgCanvas = Color.parseColor("#020617"),
                surfacePrimary = Color.parseColor("#0F172A"),
                surfaceSecondary = Color.parseColor("#1E293B"),
                surfaceElevated = Color.parseColor("#0F172A"),
                surfaceGrouped = Color.parseColor("#131E33"),
                surfaceMuted = Color.parseColor("#1E293B"),
                hairline = if (highContrast) Color.argb(165, 34, 211, 238) else Color.argb(105, 6, 182, 212),
                hairlineStrong = if (highContrast) Color.parseColor("#67E8F9") else Color.parseColor("#22D3EE"),
                specularRim = Color.argb(96, 34, 211, 238),
                textPrimary = Color.parseColor("#F1F5F9"),
                textSecondary = if (highContrast) Color.parseColor("#CBD5E1") else Color.parseColor("#94A3B8"),
                textTertiary = Color.parseColor("#64748B"),
                accent = Color.parseColor("#22D3EE"),
                accentSoft = Color.argb(46, 34, 211, 238),
                accentOnFill = Color.parseColor("#020617"),
                green = Color.parseColor("#34D399"),
                orange = Color.parseColor("#F59E0B"),
                red = Color.parseColor("#F87171"),
                indigo = Color.parseColor("#60A5FA"),
                teal = Color.parseColor("#22D3EE"),
                scrimColor = Color.argb(184, 2, 6, 23),
                pillFill = Color.parseColor("#1E293B"),
                pillStroke = if (highContrast) Color.parseColor("#22D3EE") else Color.argb(120, 6, 182, 212),
                switchTrackOff = Color.parseColor("#334155"),
                switchTrackOn = Color.parseColor("#06B6D4"),
                switchThumb = Color.WHITE,
                isClassic = true
            )

            superGlass -> ApplePalette(
                themeMode = themeMode,
                isDark = true,
                isGlass = true,
                isSuperGlass = true,
                highContrast = highContrast,
                reducedTransparency = reducedTransparency,
                bgCanvas = Color.parseColor("#040914"),
                surfacePrimary = if (reducedTransparency) Color.parseColor("#0E172B") else Color.parseColor("#320C1832"),
                surfaceSecondary = if (reducedTransparency) Color.parseColor("#16233E") else Color.parseColor("#42132242"),
                surfaceElevated = if (reducedTransparency) Color.parseColor("#13203A") else Color.parseColor("#D90D182F"),
                surfaceGrouped = if (reducedTransparency) Color.parseColor("#111D35") else Color.parseColor("#7012203B"),
                surfaceMuted = if (reducedTransparency) Color.parseColor("#1C2D4D") else Color.parseColor("#541D2F52"),
                hairline = if (highContrast) Color.argb(145, 255, 255, 255) else Color.argb(72, 255, 255, 255),
                hairlineStrong = if (highContrast) Color.argb(190, 255, 255, 255) else Color.argb(110, 255, 255, 255),
                specularRim = Color.argb(128, 255, 255, 255),
                textPrimary = Color.parseColor("#F8FAFC"),
                textSecondary = if (highContrast) Color.parseColor("#D6E0EE") else Color.parseColor("#B2C2DA"),
                textTertiary = Color.parseColor("#8FA3C4"),
                accent = Color.parseColor("#38BDF8"),
                accentSoft = Color.argb(46, 56, 189, 248),
                accentOnFill = Color.parseColor("#041224"),
                green = Color.parseColor("#30D158"),
                orange = Color.parseColor("#FF9F0A"),
                red = Color.parseColor("#FF453A"),
                indigo = Color.parseColor("#5E5CE6"),
                teal = Color.parseColor("#40C8E0"),
                scrimColor = Color.argb(176, 3, 7, 16),
                pillFill = if (reducedTransparency) Color.parseColor("#1A2947") else Color.argb(102, 255, 255, 255).let { Color.parseColor("#38152445") },
                pillStroke = if (highContrast) Color.argb(150, 255, 255, 255) else Color.argb(82, 255, 255, 255),
                switchTrackOff = Color.argb(86, 148, 163, 184),
                switchTrackOn = Color.parseColor("#30D158"),
                switchThumb = Color.WHITE
            )

            glass -> ApplePalette(
                themeMode = themeMode,
                isDark = true,
                isGlass = true,
                isSuperGlass = false,
                highContrast = highContrast,
                reducedTransparency = reducedTransparency,
                bgCanvas = Color.parseColor("#070B16"),
                surfacePrimary = Color.parseColor("#0F172A"),
                surfaceSecondary = Color.parseColor("#16223C"),
                surfaceElevated = Color.parseColor("#131E36"),
                surfaceGrouped = Color.parseColor("#111B31"),
                surfaceMuted = Color.parseColor("#1D2C4D"),
                hairline = if (highContrast) Color.parseColor("#476294") else Color.parseColor("#243456"),
                hairlineStrong = if (highContrast) Color.parseColor("#6785BD") else Color.parseColor("#334A78"),
                specularRim = Color.argb(72, 255, 255, 255),
                textPrimary = Color.parseColor("#F4F7FB"),
                textSecondary = if (highContrast) Color.parseColor("#CED9EC") else Color.parseColor("#9DB1CF"),
                textTertiary = Color.parseColor("#7D93B5"),
                accent = Color.parseColor("#0A84FF"),
                accentSoft = Color.argb(44, 10, 132, 255),
                accentOnFill = Color.WHITE,
                green = Color.parseColor("#30D158"),
                orange = Color.parseColor("#FF9F0A"),
                red = Color.parseColor("#FF453A"),
                indigo = Color.parseColor("#5E5CE6"),
                teal = Color.parseColor("#40C8E0"),
                scrimColor = Color.argb(182, 4, 8, 18),
                pillFill = Color.parseColor("#16223B"),
                pillStroke = if (highContrast) Color.parseColor("#5472A8") else Color.parseColor("#2C406B"),
                switchTrackOff = Color.parseColor("#283757"),
                switchTrackOn = Color.parseColor("#30D158"),
                switchThumb = Color.WHITE
            )

            isDarkNow -> ApplePalette(
                themeMode = themeMode,
                isDark = true,
                isGlass = false,
                isSuperGlass = false,
                highContrast = highContrast,
                reducedTransparency = reducedTransparency,
                bgCanvas = Color.parseColor("#090A0D"),
                surfacePrimary = Color.parseColor("#121318"),
                surfaceSecondary = Color.parseColor("#1C1D24"),
                surfaceElevated = Color.parseColor("#1C1C1E"),
                surfaceGrouped = Color.parseColor("#18191F"),
                surfaceMuted = Color.parseColor("#262830"),
                hairline = if (highContrast) Color.parseColor("#545661") else Color.parseColor("#2C2D35"),
                hairlineStrong = if (highContrast) Color.parseColor("#737582") else Color.parseColor("#3C3E4A"),
                specularRim = Color.argb(38, 255, 255, 255),
                textPrimary = Color.parseColor("#F5F5F7"),
                textSecondary = if (highContrast) Color.parseColor("#D4D4DC") else Color.parseColor("#A1A1AA"),
                textTertiary = Color.parseColor("#787882"),
                accent = Color.parseColor("#0A84FF"),
                accentSoft = Color.argb(42, 10, 132, 255),
                accentOnFill = Color.WHITE,
                green = Color.parseColor("#30D158"),
                orange = Color.parseColor("#FF9F0A"),
                red = Color.parseColor("#FF453A"),
                indigo = Color.parseColor("#5E5CE6"),
                teal = Color.parseColor("#40C8E0"),
                scrimColor = Color.argb(176, 0, 0, 0),
                pillFill = Color.parseColor("#1F2028"),
                pillStroke = if (highContrast) Color.parseColor("#5A5C68") else Color.parseColor("#32343E"),
                switchTrackOff = Color.parseColor("#39393D"),
                switchTrackOn = Color.parseColor("#30D158"),
                switchThumb = Color.WHITE
            )

            else -> ApplePalette(
                themeMode = themeMode,
                isDark = false,
                isGlass = false,
                isSuperGlass = false,
                highContrast = highContrast,
                reducedTransparency = reducedTransparency,
                bgCanvas = Color.parseColor("#F2F2F7"),
                surfacePrimary = Color.parseColor("#F7F7FA"),
                surfaceSecondary = Color.parseColor("#E5E5EA"),
                surfaceElevated = Color.parseColor("#FFFFFF"),
                surfaceGrouped = Color.parseColor("#FFFFFF"),
                surfaceMuted = Color.parseColor("#EFEFF4"),
                hairline = if (highContrast) Color.parseColor("#9C9CA6") else Color.parseColor("#D1D1D6"),
                hairlineStrong = if (highContrast) Color.parseColor("#6C6C76") else Color.parseColor("#B8B8C0"),
                specularRim = Color.argb(180, 255, 255, 255),
                textPrimary = Color.parseColor("#1C1C1E"),
                textSecondary = if (highContrast) Color.parseColor("#3A3A40") else Color.parseColor("#525258"),
                textTertiary = Color.parseColor("#6E6E75"),
                accent = if (highContrast) Color.parseColor("#0055D4") else Color.parseColor("#007AFF"),
                accentSoft = Color.argb(30, 0, 122, 255),
                accentOnFill = Color.WHITE,
                green = if (highContrast) Color.parseColor("#1E8E3E") else Color.parseColor("#248A3D"),
                orange = Color.parseColor("#C96B00"),
                red = if (highContrast) Color.parseColor("#C2180C") else Color.parseColor("#D70015"),
                indigo = Color.parseColor("#4B49C9"),
                teal = Color.parseColor("#0071A4"),
                scrimColor = Color.argb(115, 18, 22, 32),
                pillFill = Color.parseColor("#E8E8ED"),
                pillStroke = if (highContrast) Color.parseColor("#90909A") else Color.parseColor("#D1D1D8"),
                switchTrackOff = Color.parseColor("#C7C7CC"),
                switchTrackOn = Color.parseColor("#34C759"),
                switchThumb = Color.WHITE
            )
        }
    }
}

/**
 * Crisp typography layer:
 * - Uses native hinted multi-weight Roboto ("sans-serif", "sans-serif-medium", "sans-serif" Bold)
 *   in System Default and Original (GitHub) Classic themes so glyphs stay razor-sharp.
 * - Uses bundled regular TTFs (Plus Jakarta Sans / Inter / JetBrains Mono) in Apple themes
 *   and avoids Skia synthetic fake-bolding by delegating bold/medium weights to native multi-weight typefaces.
 */
object AppleType {

    enum class Role(
        val sizeSp: Float,
        val letterSpacingEm: Float,
        val displayFamily: Boolean = false,
        val monoFamily: Boolean = false,
        val bold: Boolean = false,
        val tabular: Boolean = false
    ) {
        LARGE_TITLE(30f, -0.012f, displayFamily = true, bold = true),
        TITLE_1(24f, -0.010f, displayFamily = true, bold = true),
        TITLE_2(20f, -0.008f, displayFamily = true, bold = true),
        TITLE_3(18f, -0.004f, displayFamily = true, bold = true),
        HEADLINE(16.5f, 0.0f, displayFamily = true, bold = true),
        BODY(15.5f, 0.0f),
        CALLOUT(15f, 0.0f),
        SUBHEAD(14f, 0.0f),
        FOOTNOTE(13f, 0.004f),
        CAPTION_1(12f, 0.006f),
        CAPTION_2(11f, 0.008f),
        MONO_URL(14f, 0.0f, monoFamily = true),
        MONO_STAT(13f, 0.0f, monoFamily = true, tabular = true)
    }

    @Volatile private var systemFontMode: Boolean = true
    @Volatile private var sysRegular: Typeface? = null
    @Volatile private var sysMedium: Typeface? = null
    @Volatile private var sysBold: Typeface? = null
    @Volatile private var sysMonoRegular: Typeface? = null
    @Volatile private var sysMonoBold: Typeface? = null

    @Volatile private var displayRegular: Typeface? = null
    @Volatile private var bodyRegular: Typeface? = null
    @Volatile private var monoRegular: Typeface? = null

    fun setSystemFontMode(enabled: Boolean) {
        systemFontMode = enabled
    }

    fun isSystemFontMode(): Boolean = systemFontMode

    private fun systemRegular(): Typeface =
        sysRegular ?: Typeface.create("sans-serif", Typeface.NORMAL).also { sysRegular = it }

    private fun systemMedium(): Typeface =
        sysMedium ?: Typeface.create("sans-serif-medium", Typeface.NORMAL).also { sysMedium = it }

    private fun systemBold(): Typeface =
        sysBold ?: Typeface.create("sans-serif", Typeface.BOLD).also { sysBold = it }

    private fun systemMono(bold: Boolean): Typeface = if (bold) {
        sysMonoBold ?: Typeface.create(Typeface.MONOSPACE, Typeface.BOLD).also { sysMonoBold = it }
    } else {
        sysMonoRegular ?: Typeface.MONOSPACE.also { sysMonoRegular = it }
    }

    fun display(context: Context, bold: Boolean = false): Typeface {
        if (systemFontMode) {
            return if (bold) systemBold() else systemMedium()
        }
        // Bundled TTF is 400-weight only; use native hinted multi-weight Roboto bold for bold titles
        // so Skia never applies blurry synthetic fake-bolding.
        if (bold) return systemBold()
        val cached = displayRegular
        if (cached != null) return cached
        val base = try {
            ResourcesCompat.getFont(context, R.font.plus_jakarta_sans) ?: systemRegular()
        } catch (_: Exception) {
            systemRegular()
        }
        displayRegular = base
        return base
    }

    fun body(context: Context, bold: Boolean = false): Typeface {
        if (systemFontMode) {
            return if (bold) systemMedium() else systemRegular()
        }
        if (bold) return systemMedium()
        val cached = bodyRegular
        if (cached != null) return cached
        val base = try {
            ResourcesCompat.getFont(context, R.font.inter) ?: systemRegular()
        } catch (_: Exception) {
            systemRegular()
        }
        bodyRegular = base
        return base
    }

    fun mono(context: Context, bold: Boolean = false): Typeface {
        if (systemFontMode) {
            return systemMono(bold)
        }
        if (bold) return systemMono(true)
        val cached = monoRegular
        if (cached != null) return cached
        val base = try {
            ResourcesCompat.getFont(context, R.font.jetbrains_mono) ?: Typeface.MONOSPACE
        } catch (_: Exception) {
            Typeface.MONOSPACE
        }
        monoRegular = base
        return base
    }

    fun apply(
        tv: TextView,
        role: Role,
        bold: Boolean = role.bold,
        tabular: Boolean = role.tabular
    ) {
        val ctx = tv.context
        tv.typeface = when {
            role.monoFamily -> mono(ctx, bold)
            role.displayFamily -> display(ctx, bold)
            else -> body(ctx, bold)
        }
        tv.paintFlags = tv.paintFlags or Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, role.sizeSp)
        tv.letterSpacing = if (systemFontMode) {
            if (role == Role.LARGE_TITLE || role == Role.TITLE_1) -0.005f else 0.0f
        } else {
            role.letterSpacingEm
        }
        if (tabular) {
            tv.fontFeatureSettings = "tnum"
        } else if (systemFontMode) {
            tv.fontFeatureSettings = null
        }
    }
}

/**
 * Reusable Apple HIG Views, Drawables, and geometric vector symbols (consistent 1.85dp stroke).
 */
object AppleUi {

    fun dp(context: Context, v: Float): Float = v * context.resources.displayMetrics.density
    fun dpx(context: Context, v: Float): Int = (v * context.resources.displayMetrics.density + 0.5f).toInt()

    fun roundedDrawable(
        context: Context,
        fillColor: Int,
        cornerRadiusDp: Float = 18f,
        strokeColor: Int = Color.TRANSPARENT,
        strokeDp: Float = 0.75f
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, cornerRadiusDp)
            setColor(fillColor)
            if (strokeColor != Color.TRANSPARENT && strokeDp > 0f) {
                setStroke(dpx(context, strokeDp).coerceAtLeast(1), strokeColor)
            }
        }
    }

    fun rippleSurface(
        context: Context,
        palette: ApplePalette,
        fillColor: Int,
        cornerRadiusDp: Float = 16f,
        strokeColor: Int = Color.TRANSPARENT,
        strokeDp: Float = 0.75f
    ): Drawable {
        val base = roundedDrawable(context, fillColor, cornerRadiusDp, strokeColor, strokeDp)
        val r = dp(context, cornerRadiusDp)
        val radii = floatArrayOf(r, r, r, r, r, r, r, r)
        val mask = ShapeDrawable(RoundRectShape(radii, null, null)).apply {
            paint.color = Color.WHITE
        }
        val rippleColor = if (palette.isDark) Color.argb(38, 255, 255, 255) else Color.argb(26, 0, 0, 0)
        return RippleDrawable(ColorStateList.valueOf(rippleColor), base, mask)
    }

    fun dialogSurfaceDrawable(context: Context, palette: ApplePalette, cornerRadiusDp: Float = 24f): GradientDrawable {
        val effRadius = if (palette.isClassic && cornerRadiusDp >= 22f) 16f else cornerRadiusDp
        val stroke = if (palette.isSuperGlass || palette.isClassic) palette.hairlineStrong else palette.hairline
        val strokeW = when {
            palette.highContrast -> 1.25f
            palette.isClassic -> 1.05f
            else -> 0.85f
        }
        return roundedDrawable(context, palette.surfaceElevated, effRadius, stroke, strokeW)
    }

    fun groupedCardDrawable(context: Context, palette: ApplePalette, cornerRadiusDp: Float = 18f): GradientDrawable {
        val effRadius = if (palette.isClassic && cornerRadiusDp >= 18f) 14f else cornerRadiusDp
        val strokeW = when {
            palette.highContrast -> 1.15f
            palette.isClassic -> 1.0f
            else -> 0.75f
        }
        return roundedDrawable(context, palette.surfaceGrouped, effRadius, palette.hairline, strokeW)
    }

    fun createSectionHeader(context: Context, palette: ApplePalette, text: String): TextView {
        return TextView(context).apply {
            this.text = text
            setTextColor(palette.textSecondary)
            AppleType.apply(this, AppleType.Role.FOOTNOTE, bold = true)
            setPadding(dpx(context, 6f), dpx(context, 14f), dpx(context, 6f), dpx(context, 6f))
        }
    }

    fun createGroupedCard(context: Context, palette: ApplePalette, cornerRadiusDp: Float = 18f): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = groupedCardDrawable(context, palette, cornerRadiusDp)
            clipToOutline = true
        }
    }

    fun createSeparator(context: Context, palette: ApplePalette, insetStartDp: Float = 16f): View {
        return View(context).apply {
            setBackgroundColor(palette.hairline)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dpx(context, 0.75f).coerceAtLeast(1)
            ).apply {
                marginStart = dpx(context, insetStartDp)
            }
        }
    }

    private fun tonalForegroundColor(baseColor: Int, isDarkSurface: Boolean): Int {
        val r = Color.red(baseColor)
        val g = Color.green(baseColor)
        val b = Color.blue(baseColor)
        val luminance = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
        return if (isDarkSurface) {
            if (luminance < 0.42f) {
                val lift = 0.28f
                Color.rgb(
                    (r + (255 - r) * lift).toInt().coerceIn(0, 255),
                    (g + (255 - g) * lift).toInt().coerceIn(0, 255),
                    (b + (255 - b) * lift).toInt().coerceIn(0, 255)
                )
            } else {
                baseColor
            }
        } else {
            if (luminance > 0.58f) {
                val shade = 0.22f
                Color.rgb(
                    (r * (1f - shade)).toInt().coerceIn(0, 255),
                    (g * (1f - shade)).toInt().coerceIn(0, 255),
                    (b * (1f - shade)).toInt().coerceIn(0, 255)
                )
            } else {
                baseColor
            }
        }
    }

    fun createBadgeIcon(
        context: Context,
        glyph: Drawable,
        bgColor: Int,
        sizeDp: Float = 36f,
        cornerRadiusDp: Float = 18f,
        palette: ApplePalette? = null
    ): FrameLayout {
        val sizePx = dpx(context, sizeDp)
        val isDarkSurface = palette?.isDark
            ?: ((context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES)
        val r = Color.red(bgColor)
        val g = Color.green(bgColor)
        val b = Color.blue(bgColor)
        val tonalFill = Color.argb(if (isDarkSurface) 44 else 28, r, g, b)
        val tonalStroke = Color.argb(if (isDarkSurface) 68 else 42, r, g, b)
        val fgColor = tonalForegroundColor(bgColor, isDarkSurface)
        return FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
            background = roundedDrawable(context, tonalFill, cornerRadiusDp, tonalStroke, 0.75f)
            addView(ImageView(context).apply {
                setImageDrawable(glyph)
                colorFilter = PorterDuffColorFilter(fgColor, PorterDuff.Mode.SRC_IN)
                scaleType = ImageView.ScaleType.CENTER
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            })
        }
    }

    /**
     * Smooth iOS-style Capsule Toggle Switch drawn on Canvas with critically-damped spring thumb glide.
     */
    class CapsuleSwitchView(
        context: Context,
        private var palette: ApplePalette,
        initialChecked: Boolean = false
    ) : View(context) {

        var isChecked: Boolean = initialChecked
            private set
        var onCheckedChange: ((Boolean) -> Unit)? = null

        private var progress: Float = if (initialChecked) 1f else 0f
        private var pressStretch: Float = 0f
        private val progressSpring = AppleMotion.SpringDriver(
            initialValue = progress,
            settleEpsilon = 0.002f,
            onUpdate = {
                progress = it.coerceIn(0f, 1f)
                invalidate()
            }
        )
        private val stretchSpring = AppleMotion.SpringDriver(
            initialValue = 0f,
            settleEpsilon = 0.004f,
            onUpdate = {
                pressStretch = it.coerceIn(0f, 1f)
                invalidate()
            }
        )

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        private val rect = RectF()
        private val thumbRect = RectF()

        init {
            isClickable = true
            isFocusable = true
            val minW = dpx(context, 52f)
            val minH = dpx(context, 48f)
            minimumWidth = minW
            minimumHeight = minH
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            updateStateDescription()
        }

        fun updatePalette(newPalette: ApplePalette) {
            palette = newPalette
            invalidate()
        }

        fun setChecked(checked: Boolean, animate: Boolean = true, notify: Boolean = false) {
            if (isChecked == checked && !notify) return
            isChecked = checked
            updateStateDescription()
            val target = if (checked) 1f else 0f
            if (animate) {
                progressSpring.animateTo(
                    target,
                    AppleMotion.SpringSpec.SNAPPY,
                    reducedMotion = AppleMotion.isReducedMotion(context)
                )
            } else {
                progressSpring.snapTo(target)
            }
            if (notify) {
                onCheckedChange?.invoke(checked)
            }
        }

        fun toggle(fromUser: Boolean = true) {
            if (fromUser) AppleMotion.hapticTick(this)
            setChecked(!isChecked, animate = true, notify = true)
        }

        private fun updateStateDescription() {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                stateDescription = if (isChecked) "On" else "Off"
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = resolveSize(dpx(context, 54f), widthMeasureSpec)
            val h = resolveSize(dpx(context, 48f), heightMeasureSpec)
            setMeasuredDimension(w, h)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!isEnabled) return false
            val slop = ViewConfiguration.get(context).scaledTouchSlop
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    stretchSpring.animateTo(1f, AppleMotion.SpringSpec(1f, 0.14f), reducedMotion = AppleMotion.isReducedMotion(context))
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val inside = event.x >= -slop && event.x <= width + slop && event.y >= -slop && event.y <= height + slop
                    stretchSpring.animateTo(if (inside) 1f else 0f, AppleMotion.SpringSpec(1f, 0.16f), reducedMotion = AppleMotion.isReducedMotion(context))
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    stretchSpring.animateTo(0f, AppleMotion.SpringSpec.SNAPPY, reducedMotion = AppleMotion.isReducedMotion(context))
                    val inside = event.x >= -slop && event.x <= width + slop && event.y >= -slop && event.y <= height + slop
                    if (inside) {
                        toggle(fromUser = true)
                        performClick()
                    }
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    stretchSpring.animateTo(0f, AppleMotion.SpringSpec.SNAPPY, reducedMotion = AppleMotion.isReducedMotion(context))
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val trackW = dp(context, 50f)
            val trackH = dp(context, 30f)
            val left = (width - trackW) * 0.5f
            val top = (height - trackH) * 0.5f
            rect.set(left, top, left + trackW, top + trackH)

            val trackColor = blendColor(palette.switchTrackOff, palette.switchTrackOn, progress)
            trackPaint.color = if (isEnabled) trackColor else Color.argb(110, Color.red(trackColor), Color.green(trackColor), Color.blue(trackColor))
            val radius = trackH * 0.5f
            canvas.drawRoundRect(rect, radius, radius, trackPaint)

            if (palette.highContrast) {
                strokePaint.color = palette.hairlineStrong
                strokePaint.strokeWidth = dp(context, 1f)
                canvas.drawRoundRect(rect, radius, radius, strokePaint)
            }

            val margin = dp(context, 2.5f)
            val thumbDia = trackH - margin * 2f
            val extraW = dp(context, 5.5f) * pressStretch
            val travel = trackW - margin * 2f - thumbDia - extraW
            val thumbLeft = left + margin + travel * progress
            thumbRect.set(thumbLeft, top + margin, thumbLeft + thumbDia + extraW, top + margin + thumbDia)

            thumbPaint.color = palette.switchThumb
            thumbPaint.setShadowLayer(dp(context, 2.2f), 0f, dp(context, 1f), Color.argb(46, 0, 0, 0))
            canvas.drawRoundRect(thumbRect, thumbDia * 0.5f, thumbDia * 0.5f, thumbPaint)
            thumbPaint.clearShadowLayer()
        }

        private fun blendColor(from: Int, to: Int, t: Float): Int {
            val inv = 1f - t
            val a = (Color.alpha(from) * inv + Color.alpha(to) * t).toInt().coerceIn(0, 255)
            val r = (Color.red(from) * inv + Color.red(to) * t).toInt().coerceIn(0, 255)
            val g = (Color.green(from) * inv + Color.green(to) * t).toInt().coerceIn(0, 255)
            val b = (Color.blue(from) * inv + Color.blue(to) * t).toInt().coerceIn(0, 255)
            return Color.argb(a, r, g, b)
        }
    }

    fun createToggleRow(
        context: Context,
        palette: ApplePalette,
        title: String,
        subtitle: String? = null,
        checked: Boolean,
        icon: Drawable? = null,
        iconBg: Int = palette.accent,
        onToggle: (Boolean) -> Unit
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dpx(context, 54f)
            setPadding(dpx(context, 16f), dpx(context, 10f), dpx(context, 12f), dpx(context, 10f))
            isClickable = true
            isFocusable = true
            background = rippleSurface(context, palette, Color.TRANSPARENT, 0f)
        }
        if (icon != null) {
            row.addView(
                createBadgeIcon(
                    context = context,
                    glyph = icon,
                    bgColor = iconBg,
                    sizeDp = 36f,
                    cornerRadiusDp = 18f,
                    palette = palette
                ),
                LinearLayout.LayoutParams(
                    dpx(context, 36f), dpx(context, 36f)
                ).apply { marginEnd = dpx(context, 14f) }
            )
        }
        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dpx(context, 12f)
            }
        }
        textCol.addView(TextView(context).apply {
            text = title
            setTextColor(palette.textPrimary)
            AppleType.apply(this, AppleType.Role.BODY)
        })
        if (!subtitle.isNullOrBlank()) {
            textCol.addView(TextView(context).apply {
                text = subtitle
                setTextColor(palette.textSecondary)
                AppleType.apply(this, AppleType.Role.FOOTNOTE)
                setPadding(0, dpx(context, 2f), 0, 0)
            })
        }
        row.addView(textCol)

        val switch = CapsuleSwitchView(context, palette, checked).apply {
            contentDescription = title
            onCheckedChange = onToggle
        }
        row.addView(switch)
        row.setOnClickListener { switch.toggle(fromUser = true) }
        AppleMotion.attachFluidPress(row, pressedScale = 0.99f, pressedAlpha = 0.88f)
        return row
    }

    fun createDisclosureRow(
        context: Context,
        palette: ApplePalette,
        title: String,
        valueText: String? = null,
        subtitle: String? = null,
        icon: Drawable? = null,
        iconBg: Int = palette.accent,
        destructive: Boolean = false,
        showChevron: Boolean = true,
        onClick: () -> Unit
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dpx(context, 52f)
            setPadding(dpx(context, 16f), dpx(context, 11f), dpx(context, 14f), dpx(context, 11f))
            isClickable = true
            isFocusable = true
            background = rippleSurface(context, palette, Color.TRANSPARENT, 0f)
            setOnClickListener {
                AppleMotion.hapticSelection(this)
                onClick()
            }
        }
        if (icon != null) {
            row.addView(
                createBadgeIcon(
                    context = context,
                    glyph = icon,
                    bgColor = iconBg,
                    sizeDp = 36f,
                    cornerRadiusDp = 18f,
                    palette = palette
                ),
                LinearLayout.LayoutParams(
                    dpx(context, 36f), dpx(context, 36f)
                ).apply { marginEnd = dpx(context, 14f) }
            )
        }
        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dpx(context, 8f)
            }
        }
        textCol.addView(TextView(context).apply {
            text = title
            setTextColor(if (destructive) palette.red else palette.textPrimary)
            AppleType.apply(this, AppleType.Role.BODY)
        })
        if (!subtitle.isNullOrBlank()) {
            textCol.addView(TextView(context).apply {
                text = subtitle
                setTextColor(palette.textSecondary)
                AppleType.apply(this, AppleType.Role.FOOTNOTE)
                setPadding(0, dpx(context, 2f), 0, 0)
            })
        }
        row.addView(textCol)
        if (!valueText.isNullOrBlank()) {
            row.addView(TextView(context).apply {
                text = valueText
                setTextColor(palette.textSecondary)
                AppleType.apply(this, AppleType.Role.SUBHEAD)
                setPadding(0, 0, dpx(context, 6f), 0)
            })
        }
        if (showChevron) {
            row.addView(ImageView(context).apply {
                setImageDrawable(chevronRightDrawable(context, palette.textTertiary, 14f))
                contentDescription = null
            })
        }
        AppleMotion.attachFluidPress(row, pressedScale = 0.985f, pressedAlpha = 0.88f)
        return row
    }

    fun createActionButton(
        context: Context,
        palette: ApplePalette,
        label: String,
        primary: Boolean = false,
        destructive: Boolean = false,
        cornerRadiusDp: Float = 14f,
        onClick: () -> Unit
    ): TextView {
        val fill = when {
            destructive && primary -> palette.red
            destructive -> Color.argb(28, Color.red(palette.red), Color.green(palette.red), Color.blue(palette.red))
            primary -> palette.accent
            else -> palette.surfaceSecondary
        }
        val textColor = when {
            destructive && primary -> Color.WHITE
            destructive -> palette.red
            primary -> palette.accentOnFill
            else -> palette.textPrimary
        }
        val stroke = if (!primary && !destructive) palette.hairline else Color.TRANSPARENT
        return TextView(context).apply {
            text = label
            setTextColor(textColor)
            gravity = Gravity.CENTER
            minimumHeight = dpx(context, 48f)
            setPadding(dpx(context, 18f), dpx(context, 12f), dpx(context, 18f), dpx(context, 12f))
            AppleType.apply(this, AppleType.Role.SUBHEAD, bold = true)
            background = rippleSurface(context, palette, fill, cornerRadiusDp, stroke)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                AppleMotion.hapticTick(this)
                onClick()
            }
            AppleMotion.attachFluidPress(this, pressedScale = 0.965f, pressedAlpha = 0.88f)
        }
    }

    fun createCircleIconButton(
        context: Context,
        palette: ApplePalette,
        icon: Drawable,
        contentDescription: String,
        sizeDp: Float = 48f,
        filled: Boolean = true,
        onClick: () -> Unit
    ): FrameLayout {
        val sizePx = dpx(context, sizeDp.coerceAtLeast(48f))
        val fill = if (filled) palette.surfaceSecondary else Color.TRANSPARENT
        val stroke = if (filled) palette.hairline else Color.TRANSPARENT
        return FrameLayout(context).apply {
            layoutParams = ViewGroup.LayoutParams(sizePx, sizePx)
            minimumWidth = sizePx
            minimumHeight = sizePx
            this.contentDescription = contentDescription
            isClickable = true
            isFocusable = true
            background = rippleSurface(context, palette, fill, sizeDp * 0.5f, stroke)
            addView(ImageView(context).apply {
                setImageDrawable(icon)
                scaleType = ImageView.ScaleType.CENTER
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            })
            setOnClickListener {
                AppleMotion.hapticTick(this)
                onClick()
            }
            AppleMotion.attachFluidPress(this, pressedScale = 0.92f, pressedAlpha = 0.84f)
        }
    }

    // ── Geometric SF-style Vector Drawables (consistent 1.85dp rounded-cap stroke) ───────────────

    fun closeIconDrawable(context: Context, color: Int, sizeDp: Float = 18f): Drawable {
        val px = dpx(context, sizeDp)
        val stroke = dp(context, 1.9f)
        return object : Drawable() {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = Paint.Style.STROKE
                strokeWidth = stroke
                strokeCap = Paint.Cap.ROUND
            }
            override fun getIntrinsicWidth(): Int = px
            override fun getIntrinsicHeight(): Int = px
            override fun draw(canvas: Canvas) {
                val b = bounds
                val m = b.width() * 0.28f
                canvas.drawLine(b.left + m, b.top + m, b.right - m, b.bottom - m, p)
                canvas.drawLine(b.right - m, b.top + m, b.left + m, b.bottom - m, p)
            }
            override fun setAlpha(alpha: Int) { p.alpha = alpha }
            override fun setColorFilter(cf: android.graphics.ColorFilter?) { p.colorFilter = cf }
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
        }.apply { setBounds(0, 0, px, px) }
    }

    fun backChevronDrawable(context: Context, color: Int, sizeDp: Float = 20f): Drawable {
        val px = dpx(context, sizeDp)
        val stroke = dp(context, 2.0f)
        return object : Drawable() {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = Paint.Style.STROKE
                strokeWidth = stroke
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            private val path = Path()
            override fun getIntrinsicWidth(): Int = px
            override fun getIntrinsicHeight(): Int = px
            override fun draw(canvas: Canvas) {
                val b = bounds
                val cx = b.exactCenterX()
                val cy = b.exactCenterY()
                val dx = b.width() * 0.16f
                val dy = b.height() * 0.27f
                path.reset()
                path.moveTo(cx + dx, cy - dy)
                path.lineTo(cx - dx, cy)
                path.lineTo(cx + dx, cy + dy)
                canvas.drawPath(path, p)
            }
            override fun setAlpha(alpha: Int) { p.alpha = alpha }
            override fun setColorFilter(cf: android.graphics.ColorFilter?) { p.colorFilter = cf }
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
        }.apply { setBounds(0, 0, px, px) }
    }

    fun chevronRightDrawable(context: Context, color: Int, sizeDp: Float = 14f): Drawable {
        val px = dpx(context, sizeDp)
        val stroke = dp(context, 1.85f)
        return object : Drawable() {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = Paint.Style.STROKE
                strokeWidth = stroke
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            private val path = Path()
            override fun getIntrinsicWidth(): Int = px
            override fun getIntrinsicHeight(): Int = px
            override fun draw(canvas: Canvas) {
                val b = bounds
                val cx = b.exactCenterX()
                val cy = b.exactCenterY()
                val dx = b.width() * 0.15f
                val dy = b.height() * 0.28f
                path.reset()
                path.moveTo(cx - dx, cy - dy)
                path.lineTo(cx + dx, cy)
                path.lineTo(cx - dx, cy + dy)
                canvas.drawPath(path, p)
            }
            override fun setAlpha(alpha: Int) { p.alpha = alpha }
            override fun setColorFilter(cf: android.graphics.ColorFilter?) { p.colorFilter = cf }
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
        }.apply { setBounds(0, 0, px, px) }
    }

    fun checkIconDrawable(context: Context, color: Int, sizeDp: Float = 18f): Drawable {
        val px = dpx(context, sizeDp)
        val stroke = dp(context, 2.0f)
        return object : Drawable() {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = Paint.Style.STROKE
                strokeWidth = stroke
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            private val path = Path()
            override fun getIntrinsicWidth(): Int = px
            override fun getIntrinsicHeight(): Int = px
            override fun draw(canvas: Canvas) {
                val b = bounds
                val w = b.width().toFloat()
                val h = b.height().toFloat()
                path.reset()
                path.moveTo(b.left + w * 0.22f, b.top + h * 0.54f)
                path.lineTo(b.left + w * 0.42f, b.top + h * 0.72f)
                path.lineTo(b.left + w * 0.78f, b.top + h * 0.30f)
                canvas.drawPath(path, p)
            }
            override fun setAlpha(alpha: Int) { p.alpha = alpha }
            override fun setColorFilter(cf: android.graphics.ColorFilter?) { p.colorFilter = cf }
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
        }.apply { setBounds(0, 0, px, px) }
    }

    fun symbolDrawable(context: Context, kind: String, color: Int, sizeDp: Float = 20f): Drawable {
        val px = dpx(context, sizeDp)
        val stroke = dp(context, 1.85f)
        return object : Drawable() {
            private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = Paint.Style.STROKE
                strokeWidth = stroke
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = Paint.Style.FILL
            }
            private val path = Path()
            override fun getIntrinsicWidth(): Int = px
            override fun getIntrinsicHeight(): Int = px
            override fun draw(canvas: Canvas) {
                val b = bounds
                val l = b.left.toFloat()
                val t = b.top.toFloat()
                val w = b.width().toFloat()
                val h = b.height().toFloat()
                val cx = b.exactCenterX()
                val cy = b.exactCenterY()
                path.reset()
                when (kind) {
                    "lock" -> {
                        canvas.drawRoundRect(
                            l + w * 0.22f, t + h * 0.43f,
                            l + w * 0.78f, t + h * 0.86f,
                            w * 0.11f, w * 0.11f, strokePaint
                        )
                        path.addArc(l + w * 0.33f, t + h * 0.16f, l + w * 0.67f, t + h * 0.56f, 180f, 180f)
                        canvas.drawPath(path, strokePaint)
                        canvas.drawCircle(cx, t + h * 0.64f, w * 0.055f, fillPaint)
                    }
                    "shield" -> {
                        path.moveTo(cx, t + h * 0.13f)
                        path.lineTo(l + w * 0.80f, t + h * 0.25f)
                        path.lineTo(l + w * 0.76f, t + h * 0.55f)
                        path.quadTo(l + w * 0.68f, t + h * 0.76f, cx, t + h * 0.87f)
                        path.quadTo(l + w * 0.32f, t + h * 0.76f, l + w * 0.24f, t + h * 0.55f)
                        path.lineTo(l + w * 0.20f, t + h * 0.25f)
                        path.close()
                        canvas.drawPath(path, strokePaint)
                        path.reset()
                        path.moveTo(l + w * 0.38f, t + h * 0.50f)
                        path.lineTo(l + w * 0.47f, t + h * 0.59f)
                        path.lineTo(l + w * 0.64f, t + h * 0.41f)
                        canvas.drawPath(path, strokePaint)
                    }
                    "trash" -> {
                        canvas.drawLine(l + w * 0.22f, t + h * 0.28f, l + w * 0.78f, t + h * 0.28f, strokePaint)
                        path.moveTo(l + w * 0.37f, t + h * 0.28f)
                        path.lineTo(l + w * 0.40f, t + h * 0.17f)
                        path.lineTo(l + w * 0.60f, t + h * 0.17f)
                        path.lineTo(l + w * 0.63f, t + h * 0.28f)
                        canvas.drawPath(path, strokePaint)
                        path.reset()
                        path.moveTo(l + w * 0.28f, t + h * 0.28f)
                        path.lineTo(l + w * 0.32f, t + h * 0.78f)
                        path.quadTo(l + w * 0.33f, t + h * 0.84f, l + w * 0.39f, t + h * 0.84f)
                        path.lineTo(l + w * 0.61f, t + h * 0.84f)
                        path.quadTo(l + w * 0.67f, t + h * 0.84f, l + w * 0.68f, t + h * 0.78f)
                        path.lineTo(l + w * 0.72f, t + h * 0.28f)
                        canvas.drawPath(path, strokePaint)
                        canvas.drawLine(l + w * 0.43f, t + h * 0.42f, l + w * 0.44f, t + h * 0.70f, strokePaint)
                        canvas.drawLine(l + w * 0.57f, t + h * 0.42f, l + w * 0.56f, t + h * 0.70f, strokePaint)
                    }
                    "bookmark" -> {
                        path.moveTo(l + w * 0.27f, t + h * 0.16f)
                        path.lineTo(l + w * 0.73f, t + h * 0.16f)
                        path.lineTo(l + w * 0.73f, t + h * 0.84f)
                        path.lineTo(cx, t + h * 0.66f)
                        path.lineTo(l + w * 0.27f, t + h * 0.84f)
                        path.close()
                        canvas.drawPath(path, strokePaint)
                    }
                    "download" -> {
                        canvas.drawLine(cx, t + h * 0.17f, cx, t + h * 0.62f, strokePaint)
                        path.moveTo(cx - w * 0.19f, t + h * 0.45f)
                        path.lineTo(cx, t + h * 0.64f)
                        path.lineTo(cx + w * 0.19f, t + h * 0.45f)
                        canvas.drawPath(path, strokePaint)
                        path.reset()
                        path.moveTo(l + w * 0.20f, t + h * 0.66f)
                        path.lineTo(l + w * 0.20f, t + h * 0.81f)
                        path.lineTo(l + w * 0.80f, t + h * 0.81f)
                        path.lineTo(l + w * 0.80f, t + h * 0.66f)
                        canvas.drawPath(path, strokePaint)
                    }
                    "music" -> {
                        canvas.drawCircle(l + w * 0.30f, t + h * 0.74f, w * 0.105f, fillPaint)
                        canvas.drawCircle(l + w * 0.70f, t + h * 0.66f, w * 0.105f, fillPaint)
                        path.moveTo(l + w * 0.385f, t + h * 0.73f)
                        path.lineTo(l + w * 0.385f, t + h * 0.23f)
                        path.lineTo(l + w * 0.785f, t + h * 0.16f)
                        path.lineTo(l + w * 0.785f, t + h * 0.65f)
                        canvas.drawPath(path, strokePaint)
                        canvas.drawLine(l + w * 0.385f, t + h * 0.33f, l + w * 0.785f, t + h * 0.26f, strokePaint)
                    }
                    "settings", "sliders" -> {
                        // Android Material Settings Cogwheel (6 precision teeth + inner axle ring)
                        val rOuter = w * 0.39f
                        val rInner = w * 0.28f
                        val teeth = 6
                        val toothHalfDeg = 12.0
                        val valleyStartDeg = 20.0
                        val valleyEndDeg = 40.0
                        for (i in 0 until teeth) {
                            val baseDeg = i * (360.0 / teeth) - 90.0
                            val a1 = Math.toRadians(baseDeg - toothHalfDeg)
                            val a2 = Math.toRadians(baseDeg + toothHalfDeg)
                            val a3 = Math.toRadians(baseDeg + valleyStartDeg)
                            val a4 = Math.toRadians(baseDeg + valleyEndDeg)
                            val x1 = (cx + rOuter * cos(a1)).toFloat()
                            val y1 = (cy + rOuter * sin(a1)).toFloat()
                            val x2 = (cx + rOuter * cos(a2)).toFloat()
                            val y2 = (cy + rOuter * sin(a2)).toFloat()
                            val x3 = (cx + rInner * cos(a3)).toFloat()
                            val y3 = (cy + rInner * sin(a3)).toFloat()
                            val x4 = (cx + rInner * cos(a4)).toFloat()
                            val y4 = (cy + rInner * sin(a4)).toFloat()
                            if (i == 0) path.moveTo(x1, y1) else path.lineTo(x1, y1)
                            path.lineTo(x2, y2)
                            path.lineTo(x3, y3)
                            path.lineTo(x4, y4)
                        }
                        path.close()
                        canvas.drawPath(path, strokePaint)
                        canvas.drawCircle(cx, cy, w * 0.125f, strokePaint)
                    }
                    "find" -> {
                        canvas.drawCircle(l + w * 0.43f, t + h * 0.43f, w * 0.23f, strokePaint)
                        canvas.drawLine(l + w * 0.60f, t + h * 0.60f, l + w * 0.82f, t + h * 0.82f, strokePaint)
                    }
                    "reader" -> {
                        canvas.drawRoundRect(
                            l + w * 0.20f, t + h * 0.16f,
                            l + w * 0.80f, t + h * 0.84f,
                            w * 0.10f, w * 0.10f, strokePaint
                        )
                        canvas.drawLine(l + w * 0.34f, t + h * 0.36f, l + w * 0.66f, t + h * 0.36f, strokePaint)
                        canvas.drawLine(l + w * 0.34f, t + h * 0.51f, l + w * 0.66f, t + h * 0.51f, strokePaint)
                        canvas.drawLine(l + w * 0.34f, t + h * 0.66f, l + w * 0.53f, t + h * 0.66f, strokePaint)
                    }
                    "desktop" -> {
                        canvas.drawRoundRect(
                            l + w * 0.14f, t + h * 0.20f,
                            l + w * 0.86f, t + h * 0.67f,
                            w * 0.08f, w * 0.08f, strokePaint
                        )
                        canvas.drawLine(cx, t + h * 0.67f, cx, t + h * 0.81f, strokePaint)
                        canvas.drawLine(l + w * 0.32f, t + h * 0.81f, l + w * 0.68f, t + h * 0.81f, strokePaint)
                    }
                    "translate" -> {
                        // Android Material Translate glyph ("文" + "A")
                        canvas.drawLine(l + w * 0.16f, t + h * 0.28f, l + w * 0.50f, t + h * 0.28f, strokePaint)
                        canvas.drawLine(l + w * 0.33f, t + h * 0.18f, l + w * 0.33f, t + h * 0.28f, strokePaint)
                        path.moveTo(l + w * 0.43f, t + h * 0.28f)
                        path.quadTo(l + w * 0.39f, t + h * 0.52f, l + w * 0.18f, t + h * 0.64f)
                        canvas.drawPath(path, strokePaint)
                        path.reset()
                        path.moveTo(l + w * 0.24f, t + h * 0.39f)
                        path.quadTo(l + w * 0.35f, t + h * 0.54f, l + w * 0.46f, t + h * 0.61f)
                        canvas.drawPath(path, strokePaint)
                        path.reset()
                        path.moveTo(l + w * 0.53f, t + h * 0.82f)
                        path.lineTo(l + w * 0.68f, t + h * 0.42f)
                        path.lineTo(l + w * 0.83f, t + h * 0.82f)
                        canvas.drawPath(path, strokePaint)
                        canvas.drawLine(l + w * 0.58f, t + h * 0.69f, l + w * 0.78f, t + h * 0.69f, strokePaint)
                    }
                    "qr" -> {
                        canvas.drawRoundRect(l + w * 0.18f, t + h * 0.18f, l + w * 0.43f, t + h * 0.43f, w * 0.04f, w * 0.04f, strokePaint)
                        canvas.drawRoundRect(l + w * 0.57f, t + h * 0.18f, l + w * 0.82f, t + h * 0.43f, w * 0.04f, w * 0.04f, strokePaint)
                        canvas.drawRoundRect(l + w * 0.18f, t + h * 0.57f, l + w * 0.43f, t + h * 0.82f, w * 0.04f, w * 0.04f, strokePaint)
                        canvas.drawRect(l + w * 0.27f, t + h * 0.27f, l + w * 0.34f, t + h * 0.34f, fillPaint)
                        canvas.drawRect(l + w * 0.66f, t + h * 0.27f, l + w * 0.73f, t + h * 0.34f, fillPaint)
                        canvas.drawRect(l + w * 0.27f, t + h * 0.66f, l + w * 0.34f, t + h * 0.73f, fillPaint)
                        canvas.drawRect(l + w * 0.56f, t + h * 0.56f, l + w * 0.66f, t + h * 0.66f, fillPaint)
                        canvas.drawRect(l + w * 0.72f, t + h * 0.68f, l + w * 0.82f, t + h * 0.82f, fillPaint)
                        canvas.drawRect(l + w * 0.56f, t + h * 0.73f, l + w * 0.65f, t + h * 0.82f, fillPaint)
                    }
                    "palette" -> {
                        // Android Material ColorLens / Artist Palette with paint wells & thumb cutout
                        path.addArc(l + w * 0.16f, t + h * 0.16f, l + w * 0.84f, t + h * 0.84f, 110f, 250f)
                        path.quadTo(l + w * 0.82f, t + h * 0.56f, l + w * 0.67f, t + h * 0.56f)
                        path.quadTo(l + w * 0.58f, t + h * 0.56f, l + w * 0.60f, t + h * 0.69f)
                        path.quadTo(l + w * 0.62f, t + h * 0.83f, l + w * 0.42f, t + h * 0.83f)
                        canvas.drawPath(path, strokePaint)
                        canvas.drawCircle(l + w * 0.32f, t + h * 0.48f, w * 0.055f, fillPaint)
                        canvas.drawCircle(l + w * 0.42f, t + h * 0.31f, w * 0.055f, fillPaint)
                        canvas.drawCircle(l + w * 0.60f, t + h * 0.31f, w * 0.055f, fillPaint)
                        canvas.drawCircle(l + w * 0.69f, t + h * 0.45f, w * 0.055f, fillPaint)
                    }
                    "sparkles" -> {
                        // Smooth 4-point Gemini/Material AI star + smaller companion star
                        val scx = l + w * 0.43f
                        val scy = t + h * 0.54f
                        val rMain = w * 0.31f
                        path.moveTo(scx, scy - rMain)
                        path.quadTo(scx, scy, scx + rMain, scy)
                        path.quadTo(scx, scy, scx, scy + rMain)
                        path.quadTo(scx, scy, scx - rMain, scy)
                        path.quadTo(scx, scy, scx, scy - rMain)
                        path.close()
                        canvas.drawPath(path, fillPaint)
                        path.reset()
                        val sx = l + w * 0.76f
                        val sy = t + h * 0.25f
                        val rMini = w * 0.13f
                        path.moveTo(sx, sy - rMini)
                        path.quadTo(sx, sy, sx + rMini, sy)
                        path.quadTo(sx, sy, sx, sy + rMini)
                        path.quadTo(sx, sy, sx - rMini, sy)
                        path.quadTo(sx, sy, sx, sy - rMini)
                        path.close()
                        canvas.drawPath(path, fillPaint)
                    }
                    "incognito" -> {
                        canvas.drawLine(l + w * 0.15f, t + h * 0.49f, l + w * 0.85f, t + h * 0.49f, strokePaint)
                        path.moveTo(l + w * 0.27f, t + h * 0.49f)
                        path.lineTo(l + w * 0.35f, t + h * 0.23f)
                        path.lineTo(l + w * 0.48f, t + h * 0.26f)
                        path.lineTo(l + w * 0.52f, t + h * 0.26f)
                        path.lineTo(l + w * 0.65f, t + h * 0.23f)
                        path.lineTo(l + w * 0.73f, t + h * 0.49f)
                        canvas.drawPath(path, strokePaint)
                        canvas.drawCircle(l + w * 0.34f, t + h * 0.69f, w * 0.11f, strokePaint)
                        canvas.drawCircle(l + w * 0.66f, t + h * 0.69f, w * 0.11f, strokePaint)
                        path.reset()
                        path.addArc(l + w * 0.44f, t + h * 0.64f, l + w * 0.56f, t + h * 0.74f, 180f, 180f)
                        canvas.drawPath(path, strokePaint)
                    }
                    "sun" -> {
                        canvas.drawCircle(cx, cy, w * 0.18f, strokePaint)
                        for (i in 0 until 8) {
                            val angle = Math.toRadians(i * 45.0)
                            val r1 = w * 0.28f
                            val r2 = w * 0.37f
                            canvas.drawLine(
                                (cx + r1 * cos(angle)).toFloat(),
                                (cy + r1 * sin(angle)).toFloat(),
                                (cx + r2 * cos(angle)).toFloat(),
                                (cy + r2 * sin(angle)).toFloat(),
                                strokePaint
                            )
                        }
                    }
                    "info" -> {
                        canvas.drawCircle(cx, cy, w * 0.35f, strokePaint)
                        canvas.drawCircle(cx, t + h * 0.34f, w * 0.048f, fillPaint)
                        canvas.drawLine(cx, t + h * 0.47f, cx, t + h * 0.69f, strokePaint)
                    }
                    "copy" -> {
                        canvas.drawRoundRect(
                            l + w * 0.20f, t + h * 0.32f,
                            l + w * 0.64f, t + h * 0.81f,
                            w * 0.08f, w * 0.08f, strokePaint
                        )
                        path.moveTo(l + w * 0.36f, t + h * 0.32f)
                        path.lineTo(l + w * 0.36f, t + h * 0.19f)
                        path.lineTo(l + w * 0.78f, t + h * 0.19f)
                        path.lineTo(l + w * 0.78f, t + h * 0.68f)
                        path.lineTo(l + w * 0.64f, t + h * 0.68f)
                        canvas.drawPath(path, strokePaint)
                    }
                    "share" -> {
                        // Android Material 3-node connected Share graph
                        val nodeR = w * 0.095f
                        val lx = l + w * 0.25f
                        val ly = cy
                        val rx = l + w * 0.73f
                        val ty = t + h * 0.25f
                        val by = t + h * 0.75f
                        canvas.drawCircle(lx, ly, nodeR, strokePaint)
                        canvas.drawCircle(rx, ty, nodeR, strokePaint)
                        canvas.drawCircle(rx, by, nodeR, strokePaint)
                        val dx = rx - lx
                        val dyTop = ty - ly
                        val lenTop = sqrt((dx * dx + dyTop * dyTop).toDouble()).toFloat().coerceAtLeast(1f)
                        val ux = dx / lenTop
                        val uyTop = dyTop / lenTop
                        canvas.drawLine(
                            lx + ux * nodeR, ly + uyTop * nodeR,
                            rx - ux * nodeR, ty - uyTop * nodeR,
                            strokePaint
                        )
                        val dyBot = by - ly
                        val lenBot = sqrt((dx * dx + dyBot * dyBot).toDouble()).toFloat().coerceAtLeast(1f)
                        val bxU = dx / lenBot
                        val uyBot = dyBot / lenBot
                        canvas.drawLine(
                            lx + bxU * nodeR, ly + uyBot * nodeR,
                            rx - bxU * nodeR, by - uyBot * nodeR,
                            strokePaint
                        )
                    }
                    "plus" -> {
                        canvas.drawLine(cx, t + h * 0.22f, cx, t + h * 0.78f, strokePaint)
                        canvas.drawLine(l + w * 0.22f, cy, l + w * 0.78f, cy, strokePaint)
                    }
                    "speaker" -> {
                        path.moveTo(l + w * 0.17f, t + h * 0.40f)
                        path.lineTo(l + w * 0.33f, t + h * 0.40f)
                        path.lineTo(l + w * 0.53f, t + h * 0.22f)
                        path.lineTo(l + w * 0.53f, t + h * 0.78f)
                        path.lineTo(l + w * 0.33f, t + h * 0.60f)
                        path.lineTo(l + w * 0.17f, t + h * 0.60f)
                        path.close()
                        canvas.drawPath(path, strokePaint)
                        path.reset()
                        path.addArc(l + w * 0.48f, t + h * 0.34f, l + w * 0.70f, t + h * 0.66f, -48f, 96f)
                        canvas.drawPath(path, strokePaint)
                        path.reset()
                        path.addArc(l + w * 0.52f, t + h * 0.23f, l + w * 0.84f, t + h * 0.77f, -45f, 90f)
                        canvas.drawPath(path, strokePaint)
                    }
                    "file" -> {
                        path.moveTo(l + w * 0.25f, t + h * 0.16f)
                        path.lineTo(l + w * 0.58f, t + h * 0.16f)
                        path.lineTo(l + w * 0.76f, t + h * 0.34f)
                        path.lineTo(l + w * 0.76f, t + h * 0.84f)
                        path.lineTo(l + w * 0.25f, t + h * 0.84f)
                        path.close()
                        canvas.drawPath(path, strokePaint)
                        path.reset()
                        path.moveTo(l + w * 0.58f, t + h * 0.16f)
                        path.lineTo(l + w * 0.58f, t + h * 0.34f)
                        path.lineTo(l + w * 0.76f, t + h * 0.34f)
                        canvas.drawPath(path, strokePaint)
                        canvas.drawLine(l + w * 0.37f, t + h * 0.52f, l + w * 0.64f, t + h * 0.52f, strokePaint)
                        canvas.drawLine(l + w * 0.37f, t + h * 0.68f, l + w * 0.64f, t + h * 0.68f, strokePaint)
                    }
                    "code" -> {
                        path.moveTo(l + w * 0.34f, t + h * 0.32f)
                        path.lineTo(l + w * 0.15f, cy)
                        path.lineTo(l + w * 0.34f, t + h * 0.68f)
                        path.moveTo(l + w * 0.66f, t + h * 0.32f)
                        path.lineTo(l + w * 0.85f, cy)
                        path.lineTo(l + w * 0.66f, t + h * 0.68f)
                        canvas.drawPath(path, strokePaint)
                        canvas.drawLine(l + w * 0.55f, t + h * 0.27f, l + w * 0.45f, t + h * 0.73f, strokePaint)
                    }
                    "device" -> {
                        // Laptop/monitor + paired phone silhouette (Android Devices)
                        path.moveTo(l + w * 0.16f, t + h * 0.62f)
                        path.lineTo(l + w * 0.16f, t + h * 0.26f)
                        path.quadTo(l + w * 0.16f, t + h * 0.21f, l + w * 0.22f, t + h * 0.21f)
                        path.lineTo(l + w * 0.74f, t + h * 0.21f)
                        canvas.drawPath(path, strokePaint)
                        canvas.drawLine(l + w * 0.12f, t + h * 0.70f, l + w * 0.48f, t + h * 0.70f, strokePaint)
                        canvas.drawRoundRect(
                            l + w * 0.56f, t + h * 0.36f,
                            l + w * 0.84f, t + h * 0.82f,
                            w * 0.06f, w * 0.06f, strokePaint
                        )
                        canvas.drawLine(l + w * 0.66f, t + h * 0.73f, l + w * 0.74f, t + h * 0.73f, strokePaint)
                    }
                    "history" -> {
                        path.addArc(l + w * 0.20f, t + h * 0.18f, l + w * 0.84f, t + h * 0.82f, -150f, 300f)
                        canvas.drawPath(path, strokePaint)
                        path.reset()
                        path.moveTo(l + w * 0.15f, t + h * 0.36f)
                        path.lineTo(l + w * 0.22f, t + h * 0.49f)
                        path.lineTo(l + w * 0.35f, t + h * 0.42f)
                        canvas.drawPath(path, strokePaint)
                        canvas.drawLine(l + w * 0.52f, t + h * 0.34f, l + w * 0.52f, cy, strokePaint)
                        canvas.drawLine(l + w * 0.52f, cy, l + w * 0.66f, t + h * 0.59f, strokePaint)
                    }
                    "send" -> {
                        path.moveTo(l + w * 0.16f, t + h * 0.22f)
                        path.lineTo(l + w * 0.84f, cy)
                        path.lineTo(l + w * 0.16f, t + h * 0.78f)
                        path.lineTo(l + w * 0.30f, cy)
                        path.close()
                        canvas.drawPath(path, strokePaint)
                        canvas.drawLine(l + w * 0.30f, cy, l + w * 0.56f, cy, strokePaint)
                    }
                    "remote" -> {
                        canvas.drawRoundRect(
                            l + w * 0.16f, t + h * 0.24f,
                            l + w * 0.84f, t + h * 0.76f,
                            w * 0.14f, w * 0.14f, strokePaint
                        )
                        canvas.drawLine(l + w * 0.34f, t + h * 0.40f, l + w * 0.34f, t + h * 0.60f, strokePaint)
                        canvas.drawLine(l + w * 0.24f, cy, l + w * 0.44f, cy, strokePaint)
                        canvas.drawCircle(l + w * 0.62f, t + h * 0.54f, w * 0.055f, fillPaint)
                        canvas.drawCircle(l + w * 0.72f, t + h * 0.44f, w * 0.055f, fillPaint)
                    }
                    "status_sent" -> {
                        // Crisp upward-right send arrow
                        canvas.drawLine(l + w * 0.25f, t + h * 0.75f, l + w * 0.75f, t + h * 0.25f, strokePaint)
                        path.moveTo(l + w * 0.38f, t + h * 0.25f)
                        path.lineTo(l + w * 0.75f, t + h * 0.25f)
                        path.lineTo(l + w * 0.75f, t + h * 0.62f)
                        canvas.drawPath(path, strokePaint)
                    }
                    "status_received" -> {
                        // Crisp downward-left receive arrow + base tray line
                        canvas.drawLine(l + w * 0.75f, t + h * 0.24f, l + w * 0.28f, t + h * 0.68f, strokePaint)
                        path.moveTo(l + w * 0.28f, t + h * 0.34f)
                        path.lineTo(l + w * 0.28f, t + h * 0.68f)
                        path.lineTo(l + w * 0.62f, t + h * 0.68f)
                        canvas.drawPath(path, strokePaint)
                        canvas.drawLine(l + w * 0.22f, t + h * 0.83f, l + w * 0.78f, t + h * 0.83f, strokePaint)
                    }
                    "status_failed" -> {
                        // Crisp error circle with exclamation mark
                        canvas.drawCircle(cx, cy, w * 0.34f, strokePaint)
                        canvas.drawLine(cx, t + h * 0.31f, cx, t + h * 0.54f, strokePaint)
                        canvas.drawCircle(cx, t + h * 0.67f, w * 0.048f, fillPaint)
                    }
                    else -> {
                        canvas.drawCircle(cx, cy, w * 0.28f, strokePaint)
                    }
                }
            }
            override fun setAlpha(alpha: Int) {
                strokePaint.alpha = alpha
                fillPaint.alpha = alpha
            }
            override fun setColorFilter(cf: android.graphics.ColorFilter?) {
                strokePaint.colorFilter = cf
                fillPaint.colorFilter = cf
            }
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
        }.apply { setBounds(0, 0, px, px) }
    }

    /**
     * Ensures consistent transparent / styled dialog window framing across all themes.
     */
    fun styleDialogRoot(view: View) {
        (view.parent as? ViewGroup)?.setBackgroundColor(Color.TRANSPARENT)
    }

    fun makeRippleButtonBg(context: Context, fillColor: Int, radiusDp: Float, strokeColor: Int = Color.TRANSPARENT): Drawable {
        val base = roundedDrawable(context, fillColor, radiusDp, strokeColor)
        val r = dp(context, radiusDp)
        val mask = ShapeDrawable(RoundRectShape(floatArrayOf(r, r, r, r, r, r, r, r), null, null)).apply {
            paint.color = Color.WHITE
        }
        return RippleDrawable(ColorStateList.valueOf(Color.argb(32, 128, 128, 128)), base, mask)
    }
}
