package com.example

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Full-screen living Weather Studio overlay for Pulse Horizon.
 * Pairs WeatherSceneCanvasView dynamic animations with live Open-Meteo
 * hourly/7-day forecasts, AQI, solar horizon arc, and city search.
 */
class WeatherExperienceOverlay(
    private val activity: Activity,
    private val repository: WeatherRepository,
    private val prefs: SharedPreferences,
    initialSnapshot: WeatherModels.WeatherSnapshot?,
    initialUseFahrenheit: Boolean,
    private val onUnitChanged: (Boolean) -> Unit,
    private val onSnapshotUpdated: (WeatherModels.WeatherSnapshot) -> Unit,
    private val onRequestAlertPermission: (() -> Unit)? = null,
    private val onClose: () -> Unit
) : FrameLayout(activity) {

    private val dp = resources.displayMetrics.density
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var fetchJob: Job? = null
    private var searchJob: Job? = null

    private var activeCity: WeatherModels.WeatherCityLocation =
        initialSnapshot?.city ?: repository.getSavedCity()
    private var currentSnapshot: WeatherModels.WeatherSnapshot? = initialSnapshot
    private var useFahrenheit = initialUseFahrenheit
    private var currentPalette: WeatherModels.WeatherPalette = WeatherModels.resolvePalette(
        initialSnapshot?.conditionKind ?: WeatherModels.ConditionKind.PARTLY_CLOUDY_DAY
    )
    private var isClosing = false
    private var activeCitySheet: View? = null
    private var activeDetailSheet: View? = null
    private var heroSectionView: View? = null

    private sealed class DetailTarget {
        data class CurrentTarget(
            val snapshot: WeatherModels.WeatherSnapshot,
            val focusLabel: String? = null
        ) : DetailTarget()

        data class HourlyTarget(
            val snapshot: WeatherModels.WeatherSnapshot,
            val hours: List<WeatherModels.WeatherHourlyPoint>,
            val index: Int,
            val parentDayIndex: Int? = null
        ) : DetailTarget()

        data class DailyTarget(
            val snapshot: WeatherModels.WeatherSnapshot,
            val dayIndex: Int
        ) : DetailTarget()
    }

    private val sceneView = WeatherSceneCanvasView(activity)
    private val contentContainer = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
    }
    private val mainScroll = ScrollView(activity).apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_ALWAYS
    }
    private val bodyColumn = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
    }

    private lateinit var cityPillBtn: LinearLayout
    private lateinit var cityTitleTv: TextView
    private lateinit var citySubTv: TextView
    private lateinit var unitToggleBtn: TextView
    private lateinit var refreshBtn: TextView
    private lateinit var alertToggleBtn: TextView
    private lateinit var statusSubTv: TextView
    private lateinit var loadingSpinner: ProgressBar

    init {
        isClickable = true
        isFocusable = true
        setBackgroundColor(currentPalette.skyTop)

        addView(
            sceneView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )

        val centeredWrapper = FrameLayout(activity)
        val innerParams = LayoutParams(
            LayoutParams.MATCH_PARENT,
            LayoutParams.MATCH_PARENT,
            Gravity.CENTER_HORIZONTAL
        )
        contentContainer.setPadding(
            (16f * dp).toInt(),
            (12f * dp).toInt(),
            (16f * dp).toInt(),
            (16f * dp).toInt()
        )

        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            contentContainer.setPadding(
                (16f * dp).toInt() + sys.left,
                (12f * dp).toInt() + sys.top,
                (16f * dp).toInt() + sys.right,
                (16f * dp).toInt() + sys.bottom
            )
            insets
        }

        buildTopChrome()
        contentContainer.addView(
            mainScroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )
        mainScroll.addView(
            bodyColumn,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
        mainScroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            sceneView.setScrollOffset(scrollY)
            heroSectionView?.let { hero ->
                val y = scrollY.coerceAtLeast(0).toFloat()
                hero.translationY = y * 0.14f
                hero.alpha = (1f - (y / (290f * dp))).coerceIn(0.32f, 1f)
            }
        }

        val maxContentWidthPx = (620f * dp).toInt()
        if (resources.displayMetrics.widthPixels > maxContentWidthPx) {
            innerParams.width = maxContentWidthPx
        }
        centeredWrapper.addView(contentContainer, innerParams)
        addView(
            centeredWrapper,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )

        val existing = currentSnapshot
        if (existing != null) {
            applySnapshot(existing, notifyHost = false)
            loadWeatherForCity(activeCity, forceRefresh = false, showOverlaySpinner = false)
        } else {
            renderLoadingState()
            loadWeatherForCity(activeCity, forceRefresh = false, showOverlaySpinner = true)
        }

        if (!AppleMotion.isReducedMotion(activity)) {
            alpha = 0f
            translationY = 26f * dp
            AppleMotion.springAlpha(this, 1f, AppleMotion.SpringSpec.SNAPPY)
            AppleMotion.springTranslationY(this, 0f, AppleMotion.SpringSpec.SHEET)
        }
    }

    private fun buildTopChrome() {
        val topRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (10f * dp).toInt())
        }

        val closeBtn = FrameLayout(activity).apply {
            val size = (48f * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = (8f * dp).toInt()
            }
            minimumWidth = size
            minimumHeight = size
            isClickable = true
            isFocusable = true
            background = interactivePillDrawable(Color.argb(122, 12, 22, 46), Color.argb(102, 255, 255, 255), 24f)
            contentDescription = "Close weather"
            addView(ImageView(activity).apply {
                setImageDrawable(AppleUi.closeIconDrawable(activity, currentPalette.textPrimary, 17f))
                scaleType = ImageView.ScaleType.CENTER
                layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            })
            setOnClickListener {
                AppleMotion.hapticTick(this)
                closeWithAnim()
            }
            AppleMotion.attachFluidPress(this, pressedScale = 0.92f, pressedAlpha = 0.85f)
        }
        topRow.addView(closeBtn)

        cityPillBtn = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = (48f * dp).toInt()
            setPadding((14f * dp).toInt(), (7f * dp).toInt(), (14f * dp).toInt(), (7f * dp).toInt())
            background = interactivePillDrawable(Color.argb(122, 12, 22, 46), Color.argb(102, 255, 255, 255), 24f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (8f * dp).toInt()
            }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                AppleMotion.hapticTick(this)
                openCityPickerSheet()
            }
            AppleMotion.attachFluidPress(this, pressedScale = 0.97f, pressedAlpha = 0.88f)
        }

        cityTitleTv = TextView(activity).apply {
            text = "${activeCity.name} ▾"
            AppleType.apply(this, AppleType.Role.SUBHEAD, bold = true)
            setTextColor(currentPalette.textPrimary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        citySubTv = TextView(activity).apply {
            text = activeCity.displaySubtitle()
            AppleType.apply(this, AppleType.Role.CAPTION_2)
            setTextColor(currentPalette.textSecondary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        cityPillBtn.addView(cityTitleTv)
        cityPillBtn.addView(citySubTv)
        topRow.addView(cityPillBtn)

        unitToggleBtn = TextView(activity).apply {
            text = if (useFahrenheit) "°F" else "°C"
            AppleType.apply(this, AppleType.Role.SUBHEAD, bold = true)
            setTextColor(currentPalette.textPrimary)
            gravity = Gravity.CENTER
            val size = (48f * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = (8f * dp).toInt()
            }
            isClickable = true
            isFocusable = true
            background = interactivePillDrawable(Color.argb(122, 12, 22, 46), Color.argb(102, 255, 255, 255), 24f)
            contentDescription = "Toggle temperature unit"
            setOnClickListener {
                AppleMotion.hapticTick(this)
                useFahrenheit = !useFahrenheit
                text = if (useFahrenheit) "°F" else "°C"
                onUnitChanged(useFahrenheit)
                currentSnapshot?.let { applySnapshot(it, notifyHost = false) }
            }
            AppleMotion.attachFluidPress(this, pressedScale = 0.92f, pressedAlpha = 0.85f)
        }
        topRow.addView(unitToggleBtn)

        refreshBtn = TextView(activity).apply {
            text = "↻"
            textSize = 19f
            typeface = AppleType.body(activity, bold = true)
            setTextColor(currentPalette.textPrimary)
            gravity = Gravity.CENTER
            val size = (48f * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(size, size)
            isClickable = true
            isFocusable = true
            background = interactivePillDrawable(Color.argb(122, 12, 22, 46), Color.argb(102, 255, 255, 255), 24f)
            contentDescription = "Refresh weather"
            setOnClickListener {
                AppleMotion.hapticTick(this)
                if (!AppleMotion.isReducedMotion(activity)) {
                    it.animate().rotationBy(360f).setDuration(380L).start()
                }
                loadWeatherForCity(activeCity, forceRefresh = true, showOverlaySpinner = false)
            }
            AppleMotion.attachFluidPress(this, pressedScale = 0.92f, pressedAlpha = 0.85f)
        }
        topRow.addView(refreshBtn)
        contentContainer.addView(topRow)

        val controlStrip = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (10f * dp).toInt())
        }

        alertToggleBtn = TextView(activity).apply {
            AppleType.apply(this, AppleType.Role.CAPTION_1, bold = true)
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = (48f * dp).toInt()
            setPadding((14f * dp).toInt(), (8f * dp).toInt(), (14f * dp).toInt(), (8f * dp).toInt())
            isClickable = true
            isFocusable = true
            contentDescription = "Toggle extreme weather push alerts"
            setOnClickListener {
                AppleMotion.hapticTick(this)
                val currentlyOn = WeatherAlertManager.isAlertsEnabled(prefs)
                if (!currentlyOn) {
                    WeatherAlertManager.setAlertsEnabled(prefs, true)
                    WeatherAlertManager.syncBackgroundSchedule(activity.applicationContext, prefs)
                    if (!WeatherAlertManager.hasNotificationPermission(activity)) {
                        onRequestAlertPermission?.invoke()
                    } else {
                        currentSnapshot?.let { snap ->
                            WeatherAlertManager.evaluateAndNotifyIfNeeded(
                                context = activity.applicationContext,
                                prefs = prefs,
                                snapshot = snap,
                                useFahrenheit = useFahrenheit
                            )
                        }
                        Toast.makeText(activity, "Extreme weather alerts enabled", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    WeatherAlertManager.setAlertsEnabled(prefs, false)
                    WeatherAlertManager.syncBackgroundSchedule(activity.applicationContext, prefs)
                    Toast.makeText(activity, "Extreme weather alerts paused", Toast.LENGTH_SHORT).show()
                }
                refreshAlertToggleUi()
            }
            AppleMotion.attachFluidPress(this, pressedScale = 0.95f, pressedAlpha = 0.85f)
        }
        refreshAlertToggleUi()
        controlStrip.addView(alertToggleBtn)

        statusSubTv = TextView(activity).apply {
            text = "Weather Studio"
            AppleType.apply(this, AppleType.Role.CAPTION_1, tabular = true)
            setTextColor(currentPalette.textSecondary)
            setShadowLayer(3f * dp, 0f, 1f * dp, Color.argb(140, 4, 10, 24))
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        controlStrip.addView(statusSubTv)

        loadingSpinner = ProgressBar(activity).apply {
            visibility = View.GONE
            val sz = (18f * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                marginStart = (8f * dp).toInt()
            }
        }
        controlStrip.addView(loadingSpinner)

        contentContainer.addView(controlStrip)
    }

    fun refreshAlertToggleUi() {
        if (!::alertToggleBtn.isInitialized) return
        val enabled = WeatherAlertManager.isAlertsEnabled(prefs)
        val granted = WeatherAlertManager.hasNotificationPermission(activity)
        val active = enabled && granted
        alertToggleBtn.text = when {
            active -> "Alerts On"
            enabled && !granted -> "Allow Alerts"
            else -> "Alerts Off"
        }
        alertToggleBtn.setTextColor(
            if (active) Color.parseColor("#E0F2FE") else currentPalette.textSecondary
        )
        alertToggleBtn.background = interactivePillDrawable(
            if (active) Color.argb(132, 14, 52, 92) else Color.argb(104, 12, 22, 46),
            if (active) currentPalette.accent else currentPalette.cardBorder,
            16f
        )
    }

    private fun loadWeatherForCity(
        city: WeatherModels.WeatherCityLocation,
        forceRefresh: Boolean,
        showOverlaySpinner: Boolean
    ) {
        fetchJob?.cancel()
        loadingSpinner.visibility = View.VISIBLE
        if (showOverlaySpinner && currentSnapshot == null) {
            renderLoadingState()
        }
        fetchJob = scope.launch {
            val res = repository.fetchWeather(city, forceRefresh = forceRefresh)
            loadingSpinner.visibility = View.GONE
            res.onSuccess { snap ->
                applySnapshot(snap, notifyHost = true)
            }.onFailure { err ->
                if (currentSnapshot == null) {
                    renderErrorState(err.message ?: "Unable to reach weather service")
                } else {
                    Toast.makeText(
                        activity,
                        "Could not refresh live forecast right now",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun applySnapshot(snapshot: WeatherModels.WeatherSnapshot, notifyHost: Boolean) {
        currentSnapshot = snapshot
        activeCity = snapshot.city
        currentPalette = WeatherModels.resolvePalette(snapshot.conditionKind)

        sceneView.setWeatherCondition(
            kind = snapshot.conditionKind,
            windKmh = snapshot.windSpeedKmh.toFloat(),
            daylightProgress = snapshot.daylightProgress,
            cloudCoverPct = snapshot.cloudCoverPct,
            visibilityKm = snapshot.visibilityKm
        )
        setBackgroundColor(currentPalette.skyTop)

        cityTitleTv.text = "${snapshot.city.name} ▾"
        cityTitleTv.setTextColor(currentPalette.textPrimary)
        citySubTv.text = snapshot.city.displaySubtitle()
        citySubTv.setTextColor(currentPalette.textSecondary)
        statusSubTv.text = if (snapshot.currentTimeIso.isNotBlank()) {
            "Updated ${WeatherModels.extractClockTime(snapshot.currentTimeIso)}"
        } else {
            snapshot.city.timezone
        }
        statusSubTv.setTextColor(currentPalette.textSecondary)

        val activeAlerts = if (notifyHost) {
            WeatherAlertManager.evaluateAndNotifyIfNeeded(
                context = activity.applicationContext,
                prefs = prefs,
                snapshot = snapshot,
                useFahrenheit = useFahrenheit
            )
        } else {
            WeatherAlertManager.evaluateExtremeAlerts(snapshot, useFahrenheit)
        }
        refreshAlertToggleUi()

        bodyColumn.removeAllViews()
        val heroView = buildHeroSection(snapshot)
        heroSectionView = heroView
        bodyColumn.addView(heroView)
        if (activeAlerts.isNotEmpty()) {
            bodyColumn.addView(buildExtremeAlertCard(activeAlerts, snapshot))
        }
        mainScroll.scrollTo(0, 0)
        sceneView.setScrollOffset(0)
        if (snapshot.hourly.isNotEmpty()) {
            bodyColumn.addView(buildHourlyForecastCard(snapshot))
        }
        if (snapshot.daily.isNotEmpty()) {
            bodyColumn.addView(buildSevenDayForecastCard(snapshot))
        }
        bodyColumn.addView(buildTelemetryGrid(snapshot))

        val footerPad = View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (18f * dp).toInt()
            )
        }
        bodyColumn.addView(footerPad)

        if (notifyHost) {
            onSnapshotUpdated(snapshot)
        }
    }

    private fun renderLoadingState() {
        bodyColumn.removeAllViews()
        val card = makeGlassCard().apply {
            gravity = Gravity.CENTER
            setPadding((24f * dp).toInt(), (42f * dp).toInt(), (24f * dp).toInt(), (42f * dp).toInt())
        }
        val spinner = ProgressBar(activity)
        val title = TextView(activity).apply {
            text = "Loading ${activeCity.name} Atmosphere…"
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(currentPalette.textPrimary)
            gravity = Gravity.CENTER
            setPadding(0, (14f * dp).toInt(), 0, (4f * dp).toInt())
        }
        val sub = TextView(activity).apply {
            text = "Fetching live temperature, 7-day forecast, solar arc & AQI"
            textSize = 12.5f
            setTextColor(currentPalette.textSecondary)
            gravity = Gravity.CENTER
        }
        card.addView(spinner)
        card.addView(title)
        card.addView(sub)
        bodyColumn.addView(card)
    }

    private fun renderErrorState(message: String) {
        bodyColumn.removeAllViews()
        val card = makeGlassCard().apply {
            gravity = Gravity.CENTER
            setPadding((24f * dp).toInt(), (36f * dp).toInt(), (24f * dp).toInt(), (36f * dp).toInt())
        }
        val title = TextView(activity).apply {
            text = "Weather Unavailable"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(currentPalette.textPrimary)
            gravity = Gravity.CENTER
        }
        val msgTv = TextView(activity).apply {
            text = "$message\nCheck your connection and retry."
            textSize = 13f
            setTextColor(currentPalette.textSecondary)
            gravity = Gravity.CENTER
            setPadding(0, (8f * dp).toInt(), 0, (16f * dp).toInt())
        }
        val retryBtn = TextView(activity).apply {
            text = "Retry Live Forecast"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#0F172A"))
            gravity = Gravity.CENTER
            minimumHeight = (48f * dp).toInt()
            setPadding((22f * dp).toInt(), (10f * dp).toInt(), (22f * dp).toInt(), (10f * dp).toInt())
            background = pillDrawable(currentPalette.accent, currentPalette.accent, 24f)
            setOnClickListener {
                AppleMotion.hapticTick(this)
                loadWeatherForCity(activeCity, forceRefresh = true, showOverlaySpinner = true)
            }
            AppleMotion.attachFluidPress(this, pressedScale = 0.95f, pressedAlpha = 0.86f)
        }
        card.addView(title)
        card.addView(msgTv)
        card.addView(retryBtn)
        bodyColumn.addView(card)
    }

    private fun buildHeroSection(snapshot: WeatherModels.WeatherSnapshot): View {
        val hero = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            minimumHeight = (48f * dp).toInt()
            isClickable = true
            isFocusable = true
            contentDescription = "Current weather ${snapshot.conditionTitle}, ${WeatherModels.formatTemperature(snapshot.temperatureC, useFahrenheit)}. Tap for full live details."
            setPadding((8f * dp).toInt(), (32f * dp).toInt(), (8f * dp).toInt(), (24f * dp).toInt())
            setOnClickListener {
                AppleMotion.hapticSelection(this)
                openDetailSheet(DetailTarget.CurrentTarget(snapshot))
            }
        }

        val textShadowColor = Color.argb(155, 4, 10, 26)
        val condTitleTv = TextView(activity).apply {
            text = snapshot.conditionTitle
            AppleType.apply(this, AppleType.Role.TITLE_2)
            setTextColor(currentPalette.textPrimary)
            setShadowLayer(4.5f * dp, 0f, 1.5f * dp, textShadowColor)
            gravity = Gravity.CENTER
        }
        hero.addView(condTitleTv)

        val tempHeroTv = TextView(activity).apply {
            text = WeatherModels.formatTempShort(snapshot.temperatureC, useFahrenheit)
            textSize = 76f
            typeface = AppleType.display(activity, bold = false)
            fontFeatureSettings = "tnum"
            letterSpacing = -0.03f
            setTextColor(currentPalette.textPrimary)
            setShadowLayer(6f * dp, 0f, 2f * dp, textShadowColor)
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(0, (4f * dp).toInt(), 0, (6f * dp).toInt())
        }
        hero.addView(tempHeroTv)

        val hiLoText = "Feels like ${WeatherModels.formatTemperature(snapshot.apparentTempC, useFahrenheit)}  ·  " +
            "H: ${WeatherModels.formatTempShort(snapshot.todayHighC, useFahrenheit)}  " +
            "L: ${WeatherModels.formatTempShort(snapshot.todayLowC, useFahrenheit)}"
        val feelsTv = TextView(activity).apply {
            text = hiLoText
            AppleType.apply(this, AppleType.Role.SUBHEAD, tabular = true)
            setTextColor(currentPalette.textSecondary)
            setShadowLayer(3.5f * dp, 0f, 1f * dp, textShadowColor)
            gravity = Gravity.CENTER
        }
        hero.addView(feelsTv)

        val advisoryPill = TextView(activity).apply {
            text = "${buildAdvisorySummary(snapshot)}  ›"
            AppleType.apply(this, AppleType.Role.FOOTNOTE, tabular = true)
            setTextColor(currentPalette.textPrimary)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            minimumHeight = (48f * dp).toInt()
            setPadding((16f * dp).toInt(), (10f * dp).toInt(), (16f * dp).toInt(), (10f * dp).toInt())
            background = interactivePillDrawable(Color.argb(136, 10, 20, 46), currentPalette.cardBorder, 20f)
            elevation = 3f * dp
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (14f * dp).toInt()
            }
        }
        AppleMotion.attachFluidPress(hero, pressedScale = 0.985f, pressedAlpha = 0.90f)
        hero.addView(advisoryPill)

        return hero
    }

    private fun buildExtremeAlertCard(
        alerts: List<WeatherAlertManager.WeatherAlert>,
        snapshot: WeatherModels.WeatherSnapshot
    ): View {
        val top = alerts.first()
        val (borderTint, pillColor) = when (top.severity) {
            WeatherAlertManager.AlertSeverity.SEVERE ->
                Color.argb(190, 248, 113, 113) to Color.parseColor("#EF4444")
            WeatherAlertManager.AlertSeverity.HIGH ->
                Color.argb(180, 251, 191, 36) to Color.parseColor("#F59E0B")
            WeatherAlertManager.AlertSeverity.MODERATE ->
                Color.argb(175, 56, 189, 248) to Color.parseColor("#38BDF8")
        }

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            setPadding((16f * dp).toInt(), (13f * dp).toInt(), (16f * dp).toInt(), (13f * dp).toInt())
            background = interactiveGlassDrawable(Color.argb(164, 34, 14, 24), borderTint, 20f)
            outlineProvider = ViewOutlineProvider.BACKGROUND
            elevation = 5f * dp
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (12f * dp).toInt()
            }
            contentDescription = "${top.severity.label}: ${top.title}. ${top.message}"
            setOnClickListener {
                AppleMotion.hapticTick(this)
                openDetailSheet(DetailTarget.CurrentTarget(snapshot, "Weather Alert"))
            }
            AppleMotion.attachFluidPress(this, pressedScale = 0.975f, pressedAlpha = 0.88f)
        }

        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val sevPill = TextView(activity).apply {
            text = top.severity.label
            AppleType.apply(this, AppleType.Role.CAPTION_2, bold = true)
            setTextColor(Color.parseColor("#0F172A"))
            setPadding((8f * dp).toInt(), (3f * dp).toInt(), (8f * dp).toInt(), (3f * dp).toInt())
            background = pillDrawable(pillColor, pillColor, 10f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = (8f * dp).toInt() }
        }
        val titleTv = TextView(activity).apply {
            text = top.title
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val metricTv = TextView(activity).apply {
            text = top.metricTag
            textSize = 11f
            fontFeatureSettings = "tnum"
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FED7AA"))
            setPadding((6f * dp).toInt(), 0, 0, 0)
        }
        headerRow.addView(sevPill)
        headerRow.addView(titleTv)
        headerRow.addView(metricTv)
        card.addView(headerRow)

        val msgTv = TextView(activity).apply {
            text = if (alerts.size > 1) {
                "${top.message}  ·  +${alerts.size - 1} more active advisory"
            } else {
                top.message
            }
            textSize = 12.5f
            fontFeatureSettings = "tnum"
            setLineSpacing(2f * dp, 1f)
            setTextColor(Color.parseColor("#F1F5F9"))
            setPadding(0, (7f * dp).toInt(), 0, 0)
        }
        card.addView(msgTv)
        return card
    }

    private fun buildAdvisorySummary(snapshot: WeatherModels.WeatherSnapshot): String {
        val nextRain = snapshot.hourly.take(8).maxOfOrNull { it.precipProbPct } ?: 0
        val aqi = snapshot.usAqi
        val windDir = WeatherModels.windDirectionLabel(snapshot.windDirectionDeg)
        return when {
            snapshot.conditionKind == WeatherModels.ConditionKind.THUNDERSTORM ->
                "⚡ Storm activity nearby · Gusts up to ${snapshot.windGustsKmh.roundToInt()} km/h"
            nextRain >= 50 ->
                "☔ $nextRain% rain probability ahead · Carry an umbrella"
            snapshot.todayUvMax >= 7.0 ->
                "☀ Peak UV ${String.format(Locale.US, "%.1f", snapshot.todayUvMax)} · Sun protection advised"
            snapshot.visibilityKm < 3.5 ->
                "🌫 Reduced visibility (${String.format(Locale.US, "%.1f", snapshot.visibilityKm)} km)"
            aqi != null ->
                "Air Quality ${WeatherModels.aqiCategory(aqi).first} (AQI $aqi) · Humidity ${snapshot.humidityPct}%"
            else ->
                "Wind ${snapshot.windSpeedKmh.roundToInt()} km/h $windDir · Humidity ${snapshot.humidityPct}%"
        }
    }

    private fun buildHourlyForecastCard(snapshot: WeatherModels.WeatherSnapshot): View {
        val card = makeGlassCard()
        card.addView(makeSectionHeader("HOURLY FORECAST", "Tap any hour ›"))

        val hScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (8f * dp).toInt(), 0, (2f * dp).toInt())
        }

        snapshot.hourly.forEachIndexed { idx, pt ->
            val tile = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                isClickable = true
                isFocusable = true
                minimumHeight = (48f * dp).toInt()
                val w = (72f * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = (8f * dp).toInt()
                }
                setPadding((8f * dp).toInt(), (10f * dp).toInt(), (8f * dp).toInt(), (10f * dp).toInt())
                contentDescription = "${pt.hourLabel}, ${pt.conditionTitle}, ${WeatherModels.formatTemperature(pt.temperatureC, useFahrenheit)}. Tap for full details."
                if (idx == 0) {
                    val accent = currentPalette.accent
                    background = interactivePillDrawable(
                        Color.argb(66, Color.red(accent), Color.green(accent), Color.blue(accent)),
                        accent,
                        16f
                    )
                } else {
                    background = interactivePillDrawable(Color.argb(72, 10, 18, 40), Color.argb(78, 255, 255, 255), 16f)
                }
                setOnClickListener {
                    AppleMotion.hapticSelection(this)
                    openDetailSheet(DetailTarget.HourlyTarget(snapshot, snapshot.hourly, idx))
                }
                AppleMotion.attachFluidPress(this, pressedScale = 0.94f, pressedAlpha = 0.84f)
            }

            val timeTv = TextView(activity).apply {
                text = pt.hourLabel
                textSize = 11.5f
                fontFeatureSettings = "tnum"
                maxLines = 1
                if (idx == 0) setTypeface(null, Typeface.BOLD)
                setTextColor(if (idx == 0) currentPalette.accent else currentPalette.textSecondary)
                gravity = Gravity.CENTER
            }
            val hKind = pt.conditionKind
            val iconIv = ImageView(activity).apply {
                val sz = (26f * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                    topMargin = (6f * dp).toInt()
                    bottomMargin = (4f * dp).toInt()
                }
                setImageDrawable(WeatherSceneCanvasView.createWeatherIconDrawable(dp, hKind, 26f))
                contentDescription = pt.conditionTitle
            }
            val tempTv = TextView(activity).apply {
                text = WeatherModels.formatTempShort(pt.temperatureC, useFahrenheit)
                textSize = 15.5f
                fontFeatureSettings = "tnum"
                maxLines = 1
                setTypeface(null, Typeface.BOLD)
                setTextColor(currentPalette.textPrimary)
                gravity = Gravity.CENTER
            }
            val rainTv = TextView(activity).apply {
                text = if (pt.precipProbPct > 0) "${pt.precipProbPct}%" else "${pt.windSpeedKmh.roundToInt()} km/h"
                AppleType.apply(this, AppleType.Role.CAPTION_2, tabular = true)
                setTextColor(
                    if (pt.precipProbPct >= 30) Color.parseColor("#7DD3FC") else currentPalette.textSecondary
                )
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, (3f * dp).toInt(), 0, 0)
            }

            tile.addView(timeTv)
            tile.addView(iconIv)
            tile.addView(tempTv)
            tile.addView(rainTv)
            row.addView(tile)
        }

        hScroll.addView(row)
        card.addView(hScroll)
        return card
    }

    private fun buildSevenDayForecastCard(snapshot: WeatherModels.WeatherSnapshot): View {
        val card = makeGlassCard()
        card.addView(makeSectionHeader("7-DAY OUTLOOK", "Tap any day ›"))

        val weekMin = snapshot.daily.minOfOrNull { it.minTempC } ?: 0.0
        val weekMax = snapshot.daily.maxOfOrNull { it.maxTempC } ?: 40.0

        snapshot.daily.forEachIndexed { index, day ->
            if (index > 0) {
                val divider = View(activity).apply {
                    setBackgroundColor(Color.argb(38, 255, 255, 255))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        (1f * dp).toInt().coerceAtLeast(1)
                    )
                }
                card.addView(divider)
            }

            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = (52f * dp).toInt()
                isClickable = true
                isFocusable = true
                background = interactiveRowRippleDrawable(12f)
                contentDescription = "${day.dayLabel}, ${day.conditionTitle}, low ${WeatherModels.formatTemperature(day.minTempC, useFahrenheit)}, high ${WeatherModels.formatTemperature(day.maxTempC, useFahrenheit)}. Tap for full details."
                setPadding((6f * dp).toInt(), (10f * dp).toInt(), (6f * dp).toInt(), (10f * dp).toInt())
                setOnClickListener {
                    AppleMotion.hapticSelection(this)
                    openDetailSheet(DetailTarget.DailyTarget(snapshot, index))
                }
                AppleMotion.attachFluidPress(this, pressedScale = 0.985f, pressedAlpha = 0.88f)
            }

            val dayTv = TextView(activity).apply {
                text = day.dayLabel
                textSize = 14f
                if (index == 0) setTypeface(null, Typeface.BOLD)
                setTextColor(currentPalette.textPrimary)
                layoutParams = LinearLayout.LayoutParams((82f * dp).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }

            val rainTv = TextView(activity).apply {
                text = if (day.precipProbMaxPct >= 10) "${day.precipProbMaxPct}%" else ""
                textSize = 11.5f
                fontFeatureSettings = "tnum"
                setTextColor(Color.parseColor("#7DD3FC"))
                gravity = Gravity.END
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams((36f * dp).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = (6f * dp).toInt()
                }
            }

            val dKind = day.conditionKind
            val iconIv = ImageView(activity).apply {
                val sz = (24f * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                    marginEnd = (10f * dp).toInt()
                }
                setImageDrawable(WeatherSceneCanvasView.createWeatherIconDrawable(dp, dKind, 24f))
                contentDescription = day.conditionTitle
            }

            val minTv = TextView(activity).apply {
                text = WeatherModels.formatTempShort(day.minTempC, useFahrenheit)
                textSize = 13.5f
                fontFeatureSettings = "tnum"
                setTextColor(currentPalette.textSecondary)
                gravity = Gravity.END
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams((38f * dp).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = (8f * dp).toInt()
                }
            }

            val bar = ThermalRangeBarView(activity).apply {
                configure(
                    weekMin = weekMin,
                    weekMax = weekMax,
                    dayMin = day.minTempC,
                    dayMax = day.maxTempC,
                    accentColor = currentPalette.accent
                )
                layoutParams = LinearLayout.LayoutParams(0, (8f * dp).toInt(), 1f).apply {
                    marginEnd = (8f * dp).toInt()
                }
            }

            val maxTv = TextView(activity).apply {
                text = WeatherModels.formatTempShort(day.maxTempC, useFahrenheit)
                textSize = 14f
                fontFeatureSettings = "tnum"
                setTypeface(null, Typeface.BOLD)
                setTextColor(currentPalette.textPrimary)
                gravity = Gravity.END
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams((38f * dp).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            }

            val chevronTv = TextView(activity).apply {
                text = "›"
                textSize = 16f
                setTextColor(currentPalette.textSecondary)
                gravity = Gravity.END
                setPadding((6f * dp).toInt(), 0, 0, 0)
            }

            row.addView(dayTv)
            row.addView(rainTv)
            row.addView(iconIv)
            row.addView(minTv)
            row.addView(bar)
            row.addView(maxTv)
            row.addView(chevronTv)
            card.addView(row)
        }

        return card
    }

    private fun buildTelemetryGrid(snapshot: WeatherModels.WeatherSnapshot): View {
        val grid = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        val row1 = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        row1.addView(buildAqiCard(snapshot), gridHalfParams(endMargin = true))
        row1.addView(buildSolarArcCard(snapshot), gridHalfParams(endMargin = false))
        grid.addView(row1)

        val windDir = WeatherModels.windDirectionLabel(snapshot.windDirectionDeg)
        val row2 = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        row2.addView(
            makeMetricCard(
                label = "WIND & GUSTS",
                bigValue = "${snapshot.windSpeedKmh.roundToInt()} km/h",
                badge = windDir,
                badgeColor = currentPalette.accent,
                detail = "Gusts ${snapshot.windGustsKmh.roundToInt()} km/h · Bearing ${snapshot.windDirectionDeg}°",
                onClick = { openDetailSheet(DetailTarget.CurrentTarget(snapshot, "Wind & Gusts")) }
            ),
            gridHalfParams(endMargin = true)
        )
        row2.addView(
            makeMetricCard(
                label = "HUMIDITY",
                bigValue = "${snapshot.humidityPct}%",
                badge = if (snapshot.humidityPct >= 75) "Humid" else if (snapshot.humidityPct <= 35) "Dry" else "Balanced",
                badgeColor = Color.parseColor("#38BDF8"),
                detail = "Dew point ${WeatherModels.formatTemperature(snapshot.dewPointC, useFahrenheit)} · Rain ${String.format(Locale.US, "%.1f", snapshot.precipitationMm)} mm",
                onClick = { openDetailSheet(DetailTarget.CurrentTarget(snapshot, "Humidity & Dew Point")) }
            ),
            gridHalfParams(endMargin = false)
        )
        grid.addView(row2)

        val liveUv = snapshot.uvIndex
        val todayUvMax = snapshot.todayUvMax
        val row3 = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        row3.addView(
            makeMetricCard(
                label = "VISIBILITY",
                bigValue = "${String.format(Locale.US, "%.1f", snapshot.visibilityKm)} km",
                badge = if (snapshot.visibilityKm >= 8.0) "Clear" else "Hazy",
                badgeColor = currentPalette.accent,
                detail = "Pressure ${snapshot.pressureHpa.roundToInt()} hPa · Clouds ${snapshot.cloudCoverPct}%",
                onClick = { openDetailSheet(DetailTarget.CurrentTarget(snapshot, "Visibility & Pressure")) }
            ),
            gridHalfParams(endMargin = true)
        )
        row3.addView(
            makeMetricCard(
                label = "UV INDEX",
                bigValue = "${String.format(Locale.US, "%.1f", liveUv)} · ${WeatherModels.uvCategory(liveUv)}",
                badge = if (liveUv >= 6.0) "Protect" else if (liveUv >= 3.0) "Moderate" else "Low",
                badgeColor = if (liveUv >= 6.0) Color.parseColor("#FB923C") else if (liveUv >= 3.0) Color.parseColor("#FBBF24") else Color.parseColor("#34D399"),
                detail = "Daily peak ${String.format(Locale.US, "%.1f", todayUvMax)} (${WeatherModels.uvCategory(todayUvMax)})",
                onClick = { openDetailSheet(DetailTarget.CurrentTarget(snapshot, "UV Index")) }
            ),
            gridHalfParams(endMargin = false)
        )
        grid.addView(row3)

        return grid
    }

    private fun buildAqiCard(snapshot: WeatherModels.WeatherSnapshot): View {
        val card = makeGlassCard(interactive = true).apply {
            isClickable = true
            isFocusable = true
            contentDescription = "Air quality details. Tap to inspect full live weather."
            setOnClickListener {
                AppleMotion.hapticSelection(this)
                openDetailSheet(DetailTarget.CurrentTarget(snapshot, "Air Quality"))
            }
            AppleMotion.attachFluidPress(this, pressedScale = 0.97f, pressedAlpha = 0.88f)
        }
        val labelTv = TextView(activity).apply {
            text = "AIR QUALITY  ›"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(currentPalette.textSecondary)
        }
        card.addView(labelTv)

        val aqi = snapshot.usAqi
        if (aqi != null) {
            val (cat, catColor) = WeatherModels.aqiCategory(aqi)

            val topLine = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (6f * dp).toInt(), 0, (8f * dp).toInt())
            }
            val scoreTv = TextView(activity).apply {
                text = "$aqi"
                textSize = 26f
                fontFeatureSettings = "tnum"
                setTypeface(null, Typeface.BOLD)
                setTextColor(currentPalette.textPrimary)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = (8f * dp).toInt()
                }
            }
            val catPill = TextView(activity).apply {
                text = cat
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#0F172A"))
                setPadding((8f * dp).toInt(), (3f * dp).toInt(), (8f * dp).toInt(), (3f * dp).toInt())
                background = pillDrawable(catColor, catColor, 12f)
            }
            topLine.addView(scoreTv)
            topLine.addView(catPill)
            card.addView(topLine)

            val meter = AqiProgressBarView(activity).apply {
                configure((aqi / 300f).coerceIn(0.04f, 1f), catColor)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (6f * dp).toInt()
                ).apply {
                    bottomMargin = (8f * dp).toInt()
                }
            }
            card.addView(meter)

            val pm25Str = snapshot.pm25?.let { String.format(Locale.US, "%.1f", it) } ?: "—"
            val pm10Str = snapshot.pm10?.let { String.format(Locale.US, "%.1f", it) } ?: "—"
            val o3Part = snapshot.ozoneUgM3?.let { " · O₃: ${String.format(Locale.US, "%.0f", it)}" } ?: ""
            val detailTv = TextView(activity).apply {
                text = "PM2.5: $pm25Str · PM10: $pm10Str$o3Part"
                textSize = 11.5f
                fontFeatureSettings = "tnum"
                setLineSpacing(2f * dp, 1f)
                setTextColor(currentPalette.textSecondary)
            }
            card.addView(detailTv)
        } else {
            val naTv = TextView(activity).apply {
                text = "Live AQI unavailable"
                textSize = 13f
                setTextColor(currentPalette.textSecondary)
                setPadding(0, (12f * dp).toInt(), 0, 0)
            }
            card.addView(naTv)
        }
        return card
    }

    private fun buildSolarArcCard(snapshot: WeatherModels.WeatherSnapshot): View {
        val card = makeGlassCard(interactive = true).apply {
            isClickable = true
            isFocusable = true
            contentDescription = "Solar horizon, sunrise ${snapshot.todaySunrise}, sunset ${snapshot.todaySunset}. Tap to inspect full live weather."
            setOnClickListener {
                AppleMotion.hapticSelection(this)
                openDetailSheet(DetailTarget.CurrentTarget(snapshot, "Solar Horizon"))
            }
            AppleMotion.attachFluidPress(this, pressedScale = 0.97f, pressedAlpha = 0.88f)
        }
        val labelTv = TextView(activity).apply {
            text = "SOLAR HORIZON  ›"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(currentPalette.textSecondary)
        }
        card.addView(labelTv)

        val arcView = WeatherSceneCanvasView.SolarArcView(activity).apply {
            configure(snapshot.daylightProgress, currentPalette.accent, currentPalette.cardBorder)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (54f * dp).toInt()
            ).apply {
                topMargin = (4f * dp).toInt()
                bottomMargin = (4f * dp).toInt()
            }
        }
        card.addView(arcView)

        val timesRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val riseTv = TextView(activity).apply {
            text = "☀ ${snapshot.todaySunrise}"
            textSize = 11.5f
            fontFeatureSettings = "tnum"
            setTextColor(currentPalette.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val setTv = TextView(activity).apply {
            text = "☾ ${snapshot.todaySunset}"
            textSize = 11.5f
            fontFeatureSettings = "tnum"
            setTextColor(currentPalette.textSecondary)
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        timesRow.addView(riseTv)
        timesRow.addView(setTv)
        card.addView(timesRow)
        return card
    }

    private fun makeMetricCard(
        label: String,
        bigValue: String,
        badge: String,
        badgeColor: Int,
        detail: String,
        onClick: (() -> Unit)? = null
    ): View {
        val card = makeGlassCard(interactive = onClick != null).apply {
            if (onClick != null) {
                isClickable = true
                isFocusable = true
                contentDescription = "$label $bigValue, $detail. Tap for full details."
                setOnClickListener {
                    AppleMotion.hapticSelection(this)
                    onClick()
                }
                AppleMotion.attachFluidPress(this, pressedScale = 0.97f, pressedAlpha = 0.88f)
            }
        }
        val labelTv = TextView(activity).apply {
            text = if (onClick != null) "$label  ›" else label
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(currentPalette.textSecondary)
        }
        val valRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (6f * dp).toInt(), 0, (6f * dp).toInt())
        }
        val bigTv = TextView(activity).apply {
            text = bigValue
            textSize = 19.5f
            fontFeatureSettings = "tnum"
            setTypeface(null, Typeface.BOLD)
            setTextColor(currentPalette.textPrimary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (6f * dp).toInt()
            }
        }
        val badgeTv = TextView(activity).apply {
            text = badge
            AppleType.apply(this, AppleType.Role.CAPTION_2, bold = true)
            setTextColor(Color.parseColor("#0F172A"))
            setPadding((7f * dp).toInt(), (3f * dp).toInt(), (7f * dp).toInt(), (3f * dp).toInt())
            background = pillDrawable(badgeColor, badgeColor, 10f)
        }
        val detailTv = TextView(activity).apply {
            text = detail
            textSize = 11.5f
            fontFeatureSettings = "tnum"
            setLineSpacing(2f * dp, 1f)
            setTextColor(currentPalette.textSecondary)
        }
        valRow.addView(bigTv)
        valRow.addView(badgeTv)
        card.addView(labelTv)
        card.addView(valRow)
        card.addView(detailTv)
        return card
    }

    private fun openDetailSheet(initialTarget: DetailTarget) {
        activeDetailSheet?.let { existing ->
            (existing.parent as? ViewGroup)?.removeView(existing)
            activeDetailSheet = null
        }

        val backdrop = FrameLayout(activity).apply {
            setBackgroundColor(Color.argb(165, 2, 6, 23))
            isClickable = true
            isFocusable = true
            alpha = 0f
        }

        var insetTop = (24f * dp).toInt()
        var insetBottom = (24f * dp).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(backdrop) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            insetTop = sys.top + (12f * dp).toInt()
            insetBottom = sys.bottom + (12f * dp).toInt()
            v.setPadding(sys.left + (11f * dp).toInt(), insetTop, sys.right + (11f * dp).toInt(), insetBottom)
            insets
        }
        val maxSheetWidth = minOf((resources.displayMetrics.widthPixels - (22f * dp).toInt()), (580f * dp).toInt())
        val usableH = (resources.displayMetrics.heightPixels - insetTop - insetBottom).coerceAtLeast((380f * dp).toInt())
        val maxSheetHeight = (usableH * 0.92f).toInt().coerceAtLeast((360f * dp).toInt())
        val sheet = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            elevation = 20f * dp
            translationY = 44f * dp
        }
        backdrop.addView(
            sheet,
            LayoutParams(
                maxSheetWidth,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        fun closeDetailSheet() {
            val cur = activeDetailSheet ?: return
            activeDetailSheet = null
            if (AppleMotion.isReducedMotion(activity)) {
                (cur.parent as? ViewGroup)?.removeView(cur)
                return
            }
            AppleMotion.springAlpha(cur, 0f, AppleMotion.SpringSpec.SNAPPY) {
                (cur.parent as? ViewGroup)?.removeView(cur)
            }
        }

        backdrop.setOnClickListener {
            AppleMotion.hapticSelection(it)
            closeDetailSheet()
        }

        fun renderTarget(target: DetailTarget) {
            sheet.removeAllViews()

            val targetKind: WeatherModels.ConditionKind
            val slotBadge: String
            val slotHeadline: String
            val slotSubtitle: String
            val heroTempText: String
            val feelsText: String
            val advisoryText: String

            when (target) {
                is DetailTarget.CurrentTarget -> {
                    val s = target.snapshot
                    targetKind = s.conditionKind
                    slotBadge = if (target.focusLabel != null) "LIVE · ${target.focusLabel.uppercase(Locale.US)}" else "CURRENT CONDITIONS"
                    slotHeadline = s.conditionTitle
                    val updated = WeatherModels.extractClockTime(s.currentTimeIso)
                    slotSubtitle = "${s.city.name} · Live at $updated"
                    heroTempText = WeatherModels.formatTempShort(s.temperatureC, useFahrenheit)
                    feelsText = "Feels like ${WeatherModels.formatTemperature(s.apparentTempC, useFahrenheit)}  ·  " +
                        "H: ${WeatherModels.formatTempShort(s.todayHighC, useFahrenheit)}  " +
                        "L: ${WeatherModels.formatTempShort(s.todayLowC, useFahrenheit)}"
                    advisoryText = buildAdvisorySummary(s)
                }
                is DetailTarget.HourlyTarget -> {
                    val pt = target.hours[target.index]
                    targetKind = pt.conditionKind
                    val dateLabel = WeatherModels.formatIsoDateLabel(pt.isoTime.take(10))
                    val timeLabel = if (pt.hourLabel == "Now") {
                        "Now (${WeatherModels.extractClockTime(pt.isoTime)})"
                    } else {
                        pt.hourLabel
                    }
                    slotBadge = "HOURLY FORECAST · ${if (pt.isDay) "DAY" else "NIGHT"}"
                    slotHeadline = pt.conditionTitle
                    slotSubtitle = "${target.snapshot.city.name} · $dateLabel · $timeLabel"
                    heroTempText = WeatherModels.formatTempShort(pt.temperatureC, useFahrenheit)
                    feelsText = "Feels like ${WeatherModels.formatTemperature(pt.apparentTempC, useFahrenheit)}  ·  Rain chance ${pt.precipProbPct}%"
                    advisoryText = buildHourlyAdvisory(pt)
                }
                is DetailTarget.DailyTarget -> {
                    val day = target.snapshot.daily[target.dayIndex]
                    targetKind = day.conditionKind
                    val dateLabel = WeatherModels.formatIsoDateLabel(day.isoDate)
                    slotBadge = if (target.dayIndex == 0) "TODAY'S OUTLOOK" else "FUTURE OUTLOOK"
                    slotHeadline = day.conditionTitle
                    slotSubtitle = "${target.snapshot.city.name} · ${day.dayLabel} ($dateLabel)"
                    heroTempText = "${WeatherModels.formatTempShort(day.maxTempC, useFahrenheit)} / ${WeatherModels.formatTempShort(day.minTempC, useFahrenheit)}"
                    feelsText = "Feels like ${WeatherModels.formatTempShort(day.apparentMaxC, useFahrenheit)} / ${WeatherModels.formatTempShort(day.apparentMinC, useFahrenheit)}  ·  Rain chance ${day.precipProbMaxPct}%"
                    advisoryText = buildDailyAdvisory(day)
                }
            }

            val tp = WeatherModels.resolvePalette(targetKind)
            sheet.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(tp.skyTop, tp.skyMid, Color.argb(246, 10, 18, 38))
            ).apply {
                cornerRadius = 24f * dp
                setStroke((1.5f * dp).toInt().coerceAtLeast(1), tp.cardBorder)
            }

            // Fixed header bar with slot badge + close button
            val topHeader = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((18f * dp).toInt(), (14f * dp).toInt(), (14f * dp).toInt(), (8f * dp).toInt())
            }
            val titleCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val badgeTv = TextView(activity).apply {
                text = slotBadge
                AppleType.apply(this, AppleType.Role.CAPTION_2, bold = true)
                letterSpacing = 0.06f
                setTextColor(tp.accent)
            }
            val subTv = TextView(activity).apply {
                text = slotSubtitle
                AppleType.apply(this, AppleType.Role.FOOTNOTE, bold = true)
                setTextColor(tp.textPrimary)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, (2f * dp).toInt(), 0, 0)
            }
            titleCol.addView(badgeTv)
            titleCol.addView(subTv)
            topHeader.addView(titleCol)

            val closeBtn = FrameLayout(activity).apply {
                val sz = (48f * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(sz, sz)
                minimumWidth = sz
                minimumHeight = sz
                isClickable = true
                isFocusable = true
                background = pillDrawable(Color.argb(72, 15, 23, 42), tp.cardBorder, 24f)
                contentDescription = "Close weather details"
                addView(ImageView(activity).apply {
                    setImageDrawable(AppleUi.closeIconDrawable(activity, tp.textPrimary, 17f))
                    scaleType = ImageView.ScaleType.CENTER
                    layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
                })
                setOnClickListener {
                    AppleMotion.hapticTick(this)
                    closeDetailSheet()
                }
                AppleMotion.attachFluidPress(this, pressedScale = 0.92f, pressedAlpha = 0.85f)
            }
            topHeader.addView(closeBtn)
            sheet.addView(topHeader)

            val scroll = ScrollView(activity).apply {
                isVerticalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            val body = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((18f * dp).toInt(), (2f * dp).toInt(), (18f * dp).toInt(), (18f * dp).toInt())
            }
            scroll.addView(body)
            sheet.addView(scroll)
            scroll.post {
                val maxScrollH = (maxSheetHeight - topHeader.height.coerceAtLeast((64f * dp).toInt()))
                if (scroll.height > maxScrollH && maxScrollH > 0) {
                    scroll.layoutParams = (scroll.layoutParams as LinearLayout.LayoutParams).apply {
                        height = maxScrollH
                    }
                }
            }

            // Hero stage inside Detail Sheet
            val heroCard = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding((14f * dp).toInt(), (12f * dp).toInt(), (14f * dp).toInt(), (14f * dp).toInt())
                background = pillDrawable(Color.argb(72, 8, 16, 36), tp.cardBorder, 20f)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (12f * dp).toInt() }
            }

            val stageSize = (56f * dp).toInt()
            val stageBox = FrameLayout(activity).apply {
                layoutParams = LinearLayout.LayoutParams(stageSize, stageSize).apply {
                    bottomMargin = (6f * dp).toInt()
                }
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.argb(65, Color.red(tp.accent), Color.green(tp.accent), Color.blue(tp.accent)),
                        Color.TRANSPARENT
                    )
                ).apply {
                    gradientType = GradientDrawable.RADIAL_GRADIENT
                    gradientRadius = 28f * dp
                }
            }
            val iconBadge = ImageView(activity).apply {
                val iconPad = (7f * dp).toInt()
                setPadding(iconPad, iconPad, iconPad, iconPad)
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                contentDescription = "$slotHeadline weather icon"
                setImageDrawable(WeatherSceneCanvasView.createWeatherIconDrawable(dp, targetKind, 42f))
            }
            stageBox.addView(iconBadge)
            heroCard.addView(stageBox)

            val condTv = TextView(activity).apply {
                text = slotHeadline
                textSize = 18f
                setTypeface(null, Typeface.BOLD)
                setTextColor(tp.textPrimary)
                gravity = Gravity.CENTER
            }
            heroCard.addView(condTv)

            val bigTempTv = TextView(activity).apply {
                text = heroTempText
                textSize = if (target is DetailTarget.DailyTarget) 40f else 54f
                fontFeatureSettings = "tnum"
                setTypeface(null, Typeface.BOLD)
                setTextColor(tp.textPrimary)
                gravity = Gravity.CENTER
                includeFontPadding = false
                setPadding(0, (4f * dp).toInt(), 0, (4f * dp).toInt())
            }
            heroCard.addView(bigTempTv)

            val feelsTv = TextView(activity).apply {
                text = feelsText
                textSize = 13f
                fontFeatureSettings = "tnum"
                setTextColor(tp.textSecondary)
                gravity = Gravity.CENTER
            }
            heroCard.addView(feelsTv)

            val advTv = TextView(activity).apply {
                text = advisoryText
                textSize = 12f
                setTextColor(tp.textPrimary)
                gravity = Gravity.CENTER
                setPadding((12f * dp).toInt(), (7f * dp).toInt(), (12f * dp).toInt(), (7f * dp).toInt())
                background = pillDrawable(tp.cardBg, tp.cardBorder, 14f)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (10f * dp).toInt() }
            }
            heroCard.addView(advTv)
            body.addView(heroCard)

            // Navigation steppers for Hourly / Daily targets
            when (target) {
                is DetailTarget.HourlyTarget -> {
                    val hasPrev = target.index > 0
                    val hasNext = target.index < target.hours.lastIndex
                    val navRow = buildStepperBar(
                        prevLabel = if (hasPrev) "‹  ${target.hours[target.index - 1].hourLabel}" else "‹  Start",
                        centerLabel = if (target.parentDayIndex != null) "Back to Day" else "${target.index + 1} / ${target.hours.size}",
                        nextLabel = if (hasNext) "${target.hours[target.index + 1].hourLabel}  ›" else "End  ›",
                        hasPrev = hasPrev,
                        hasCenterAction = target.parentDayIndex != null,
                        hasNext = hasNext,
                        accent = tp.accent,
                        border = tp.cardBorder,
                        textPrimary = tp.textPrimary,
                        textSecondary = tp.textSecondary,
                        onPrev = { renderTarget(target.copy(index = target.index - 1)) },
                        onCenter = {
                            target.parentDayIndex?.let { dIdx ->
                                renderTarget(DetailTarget.DailyTarget(target.snapshot, dIdx))
                            }
                        },
                        onNext = { renderTarget(target.copy(index = target.index + 1)) }
                    )
                    body.addView(navRow)
                }
                is DetailTarget.DailyTarget -> {
                    val days = target.snapshot.daily
                    val hasPrev = target.dayIndex > 0
                    val hasNext = target.dayIndex < days.lastIndex
                    val navRow = buildStepperBar(
                        prevLabel = if (hasPrev) "‹  ${days[target.dayIndex - 1].dayLabel}" else "‹  First",
                        centerLabel = "${target.dayIndex + 1} / ${days.size} Days",
                        nextLabel = if (hasNext) "${days[target.dayIndex + 1].dayLabel}  ›" else "End  ›",
                        hasPrev = hasPrev,
                        hasCenterAction = false,
                        hasNext = hasNext,
                        accent = tp.accent,
                        border = tp.cardBorder,
                        textPrimary = tp.textPrimary,
                        textSecondary = tp.textSecondary,
                        onPrev = { renderTarget(DetailTarget.DailyTarget(target.snapshot, target.dayIndex - 1)) },
                        onCenter = {},
                        onNext = { renderTarget(DetailTarget.DailyTarget(target.snapshot, target.dayIndex + 1)) }
                    )
                    body.addView(navRow)
                }
                is DetailTarget.CurrentTarget -> Unit
            }

            // Full telemetry metrics cards tailored to target
            when (target) {
                is DetailTarget.CurrentTarget -> {
                    val s = target.snapshot
                    val windDir = WeatherModels.windDirectionLabel(s.windDirectionDeg)
                    body.addView(
                        makeDetailPairRow(
                            makeDetailStatBox("WIND & GUSTS", "${s.windSpeedKmh.roundToInt()} km/h $windDir", "Gusts ${s.windGustsKmh.roundToInt()} km/h · ${s.windDirectionDeg}°", tp),
                            makeDetailStatBox("HUMIDITY & DEW", "${s.humidityPct}%", "Dew point ${WeatherModels.formatTemperature(s.dewPointC, useFahrenheit)}", tp)
                        )
                    )
                    body.addView(
                        makeDetailPairRow(
                            makeDetailStatBox("PRECIPITATION", "${String.format(Locale.US, "%.1f", s.precipitationMm)} mm", "Next 24h peak ${s.hourly.maxOfOrNull { it.precipProbPct } ?: 0}% chance", tp),
                            makeDetailStatBox("UV INDEX", "${String.format(Locale.US, "%.1f", s.uvIndex)} · ${WeatherModels.uvCategory(s.uvIndex)}", "Daily peak ${String.format(Locale.US, "%.1f", s.todayUvMax)} · ${WeatherModels.uvCategory(s.todayUvMax)}", tp)
                        )
                    )
                    body.addView(
                        makeDetailPairRow(
                            makeDetailStatBox("PRESSURE & CLOUDS", "${s.pressureHpa.roundToInt()} hPa", "Cloud cover ${s.cloudCoverPct}%", tp),
                            makeDetailStatBox("VISIBILITY", "${String.format(Locale.US, "%.1f", s.visibilityKm)} km", if (s.visibilityKm >= 8.0) "Clear sightline" else "Reduced visibility", tp)
                        )
                    )
                    s.usAqi?.let { aqi ->
                        val (cat, _) = WeatherModels.aqiCategory(aqi)
                        val pm25 = s.pm25?.let { String.format(Locale.US, "%.1f µg/m³", it) } ?: "—"
                        val pm10 = s.pm10?.let { String.format(Locale.US, "%.1f µg/m³", it) } ?: "—"
                        val o3 = s.ozoneUgM3?.let { "  ·  O₃: ${String.format(Locale.US, "%.0f µg/m³", it)}" } ?: ""
                        body.addView(
                            makeDetailWideCard(
                                title = "AIR QUALITY INDEX (NOWCAST)",
                                value = "US AQI $aqi · $cat",
                                subtitle = "PM2.5: $pm25  ·  PM10: $pm10$o3",
                                palette = tp
                            )
                        )
                    }
                    body.addView(
                        buildDetailSolarCard(
                            sunriseIso = s.daily.firstOrNull()?.sunriseIso ?: s.todaySunrise,
                            sunsetIso = s.daily.firstOrNull()?.sunsetIso ?: s.todaySunset,
                            progress = s.daylightProgress,
                            palette = tp
                        )
                    )
                }
                is DetailTarget.HourlyTarget -> {
                    val pt = target.hours[target.index]
                    val windDir = WeatherModels.windDirectionLabel(pt.windDirectionDeg)
                    body.addView(
                        makeDetailPairRow(
                            makeDetailStatBox("WIND & GUSTS", "${pt.windSpeedKmh.roundToInt()} km/h $windDir", "Gusts ${pt.windGustsKmh.roundToInt()} km/h · ${pt.windDirectionDeg}°", tp),
                            makeDetailStatBox("HUMIDITY & DEW", "${pt.humidityPct}%", "Dew point ${WeatherModels.formatTemperature(pt.dewPointC, useFahrenheit)}", tp)
                        )
                    )
                    body.addView(
                        makeDetailPairRow(
                            makeDetailStatBox("PRECIPITATION", "${pt.precipProbPct}%", "Volume ${String.format(Locale.US, "%.1f", pt.precipitationMm)} mm this hour", tp),
                            makeDetailStatBox("UV INDEX", "${String.format(Locale.US, "%.1f", pt.uvIndex)} · ${WeatherModels.uvCategory(pt.uvIndex)}", if (pt.isDay) "Daylight UV estimate" else "Nighttime (minimal UV)", tp)
                        )
                    )
                    body.addView(
                        makeDetailPairRow(
                            makeDetailStatBox("PRESSURE & CLOUDS", "${pt.pressureHpa.roundToInt()} hPa", "Cloud cover ${pt.cloudCoverPct}%", tp),
                            makeDetailStatBox("VISIBILITY", "${String.format(Locale.US, "%.1f", pt.visibilityKm)} km", if (pt.visibilityKm >= 8.0) "Clear sightline" else "Reduced visibility", tp)
                        )
                    )
                    pt.usAqi?.let { aqi ->
                        val (cat, _) = WeatherModels.aqiCategory(aqi)
                        val pm25 = pt.pm25?.let { String.format(Locale.US, "%.1f µg/m³", it) } ?: "—"
                        val pm10 = pt.pm10?.let { String.format(Locale.US, "%.1f µg/m³", it) } ?: "—"
                        body.addView(
                            makeDetailWideCard(
                                title = "HOURLY AIR QUALITY FORECAST",
                                value = "US AQI $aqi · $cat",
                                subtitle = "PM2.5: $pm25  ·  PM10: $pm10",
                                palette = tp
                            )
                        )
                    }
                }
                is DetailTarget.DailyTarget -> {
                    val day = target.snapshot.daily[target.dayIndex]
                    val windDir = WeatherModels.windDirectionLabel(day.windDirectionDomDeg)
                    body.addView(
                        makeDetailPairRow(
                            makeDetailStatBox("THERMAL RANGE", "${WeatherModels.formatTempShort(day.maxTempC, useFahrenheit)} / ${WeatherModels.formatTempShort(day.minTempC, useFahrenheit)}", "Feels ${WeatherModels.formatTempShort(day.apparentMaxC, useFahrenheit)} / ${WeatherModels.formatTempShort(day.apparentMinC, useFahrenheit)}", tp),
                            makeDetailStatBox("PRECIPITATION", "${day.precipProbMaxPct}%", "Total expected ${String.format(Locale.US, "%.1f", day.precipitationSumMm)} mm", tp)
                        )
                    )
                    body.addView(
                        makeDetailPairRow(
                            makeDetailStatBox("MAX WIND & GUSTS", "${day.windSpeedMaxKmh.roundToInt()} km/h $windDir", "Peak gusts ${day.windGustsMaxKmh.roundToInt()} km/h", tp),
                            makeDetailStatBox("PEAK UV INDEX", "${String.format(Locale.US, "%.1f", day.uvIndexMax)} · ${WeatherModels.uvCategory(day.uvIndexMax)}", if (day.uvIndexMax >= 6.0) "Sun protection advised" else "Moderate/low peak", tp)
                        )
                    )
                    val progress = if (target.dayIndex == 0) target.snapshot.daylightProgress else 0.5f
                    body.addView(
                        buildDetailSolarCard(
                            sunriseIso = day.sunriseIso,
                            sunsetIso = day.sunsetIso,
                            progress = progress,
                            palette = tp
                        )
                    )
                    if (day.hourlyBreakdown.isNotEmpty()) {
                        val breakdownCard = LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding((14f * dp).toInt(), (12f * dp).toInt(), (14f * dp).toInt(), (12f * dp).toInt())
                            background = pillDrawable(tp.cardBg, tp.cardBorder, 18f)
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { topMargin = (8f * dp).toInt() }
                        }
                        val bTitle = TextView(activity).apply {
                            text = "HOUR-BY-HOUR BREAKDOWN · TAP ANY HOUR ›"
                            AppleType.apply(this, AppleType.Role.CAPTION_2, bold = true)
                            letterSpacing = 0.06f
                            setTextColor(tp.textSecondary)
                            setPadding(0, 0, 0, (8f * dp).toInt())
                        }
                        breakdownCard.addView(bTitle)

                        val hScroll = HorizontalScrollView(activity).apply {
                            isHorizontalScrollBarEnabled = false
                        }
                        val hRow = LinearLayout(activity).apply {
                            orientation = LinearLayout.HORIZONTAL
                        }
                        day.hourlyBreakdown.forEachIndexed { hIdx, hPt ->
                            val pill = LinearLayout(activity).apply {
                                orientation = LinearLayout.VERTICAL
                                gravity = Gravity.CENTER_HORIZONTAL
                                minimumHeight = (48f * dp).toInt()
                                isClickable = true
                                isFocusable = true
                                val w = (64f * dp).toInt()
                                layoutParams = LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                    marginEnd = (7f * dp).toInt()
                                }
                                setPadding((6f * dp).toInt(), (8f * dp).toInt(), (6f * dp).toInt(), (8f * dp).toInt())
                                background = pillDrawable(Color.argb(50, 15, 23, 42), tp.cardBorder, 14f)
                                setOnClickListener {
                                    AppleMotion.hapticTick(this)
                                    renderTarget(
                                        DetailTarget.HourlyTarget(
                                            snapshot = target.snapshot,
                                            hours = day.hourlyBreakdown,
                                            index = hIdx,
                                            parentDayIndex = target.dayIndex
                                        )
                                    )
                                }
                                AppleMotion.attachFluidPress(this, pressedScale = 0.95f, pressedAlpha = 0.86f)
                            }
                            pill.addView(
                                TextView(activity).apply {
                                    text = WeatherModels.extractClockTime(hPt.isoTime)
                                    AppleType.apply(this, AppleType.Role.CAPTION_2, tabular = true)
                                    setTextColor(tp.textSecondary)
                                }
                            )
                            pill.addView(
                                ImageView(activity).apply {
                                    val sz = (22f * dp).toInt()
                                    layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                                        topMargin = (4f * dp).toInt()
                                        bottomMargin = (4f * dp).toInt()
                                    }
                                    setImageDrawable(WeatherSceneCanvasView.createWeatherIconDrawable(dp, hPt.conditionKind, 22f))
                                    contentDescription = hPt.conditionTitle
                                }
                            )
                            pill.addView(
                                TextView(activity).apply {
                                    text = WeatherModels.formatTempShort(hPt.temperatureC, useFahrenheit)
                                    AppleType.apply(this, AppleType.Role.SUBHEAD, bold = true, tabular = true)
                                    setTextColor(tp.textPrimary)
                                }
                            )
                            pill.addView(
                                TextView(activity).apply {
                                    text = if (hPt.precipProbPct > 0) "${hPt.precipProbPct}%" else "—"
                                    AppleType.apply(this, AppleType.Role.CAPTION_2, tabular = true)
                                    setTextColor(if (hPt.precipProbPct >= 30) Color.parseColor("#38BDF8") else tp.textSecondary)
                                }
                            )
                            hRow.addView(pill)
                        }
                        hScroll.addView(hRow)
                        breakdownCard.addView(hScroll)
                        body.addView(breakdownCard)
                    }
                }
            }
        }

        renderTarget(initialTarget)
        activeDetailSheet = backdrop
        addView(backdrop, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        if (AppleMotion.isReducedMotion(activity)) {
            backdrop.alpha = 1f
            sheet.translationY = 0f
        } else {
            AppleMotion.springAlpha(backdrop, 1f, AppleMotion.SpringSpec.SNAPPY)
            AppleMotion.springTranslationY(sheet, 0f, AppleMotion.SpringSpec.SHEET)
        }
    }

    private fun buildHourlyAdvisory(pt: WeatherModels.WeatherHourlyPoint): String {
        val dir = WeatherModels.windDirectionLabel(pt.windDirectionDeg)
        return when {
            pt.conditionKind == WeatherModels.ConditionKind.THUNDERSTORM ->
                "⚡ Storm risk this hour · Gusts ${pt.windGustsKmh.roundToInt()} km/h $dir"
            pt.precipProbPct >= 50 ->
                "☔ ${pt.precipProbPct}% rain probability · Expected ${String.format(Locale.US, "%.1f", pt.precipitationMm)} mm"
            pt.uvIndex >= 6.0 ->
                "☀ Elevated UV (${String.format(Locale.US, "%.1f", pt.uvIndex)}) · Shade & sunscreen advised"
            pt.visibilityKm < 3.5 ->
                "🌫 Reduced visibility (${String.format(Locale.US, "%.1f", pt.visibilityKm)} km) · Cloud cover ${pt.cloudCoverPct}%"
            else ->
                "Wind ${pt.windSpeedKmh.roundToInt()} km/h $dir · Humidity ${pt.humidityPct}% · Clouds ${pt.cloudCoverPct}%"
        }
    }

    private fun buildDailyAdvisory(day: WeatherModels.WeatherDailyPoint): String {
        val dir = WeatherModels.windDirectionLabel(day.windDirectionDomDeg)
        return when {
            day.conditionKind == WeatherModels.ConditionKind.THUNDERSTORM ->
                "⚡ Stormy outlook · Peak gusts ${day.windGustsMaxKmh.roundToInt()} km/h $dir"
            day.precipProbMaxPct >= 50 ->
                "☔ Wet conditions likely (${day.precipProbMaxPct}%) · Total ~${String.format(Locale.US, "%.1f", day.precipitationSumMm)} mm"
            day.uvIndexMax >= 7.0 ->
                "☀ Peak UV ${String.format(Locale.US, "%.1f", day.uvIndexMax)} · Daylight ${WeatherModels.daylightDurationLabel(day.sunriseIso, day.sunsetIso)}"
            else ->
                "Max wind ${day.windSpeedMaxKmh.roundToInt()} km/h $dir · Daylight ${WeatherModels.daylightDurationLabel(day.sunriseIso, day.sunsetIso)}"
        }
    }

    private fun buildStepperBar(
        prevLabel: String,
        centerLabel: String,
        nextLabel: String,
        hasPrev: Boolean,
        hasCenterAction: Boolean,
        hasNext: Boolean,
        accent: Int,
        border: Int,
        textPrimary: Int,
        textSecondary: Int,
        onPrev: () -> Unit,
        onCenter: () -> Unit,
        onNext: () -> Unit
    ): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10f * dp).toInt() }
        }
        val prevBtn = TextView(activity).apply {
            text = prevLabel
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            minimumHeight = (48f * dp).toInt()
            setPadding((10f * dp).toInt(), (8f * dp).toInt(), (10f * dp).toInt(), (8f * dp).toInt())
            setTextColor(if (hasPrev) textPrimary else textSecondary)
            alpha = if (hasPrev) 1f else 0.42f
            isEnabled = hasPrev
            background = pillDrawable(Color.argb(58, 15, 23, 42), border, 14f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            if (hasPrev) {
                isClickable = true
                setOnClickListener {
                    AppleMotion.hapticSelection(this)
                    onPrev()
                }
                AppleMotion.attachFluidPress(this, pressedScale = 0.95f, pressedAlpha = 0.84f)
            }
        }
        val midBtn = TextView(activity).apply {
            text = centerLabel
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            minimumHeight = (48f * dp).toInt()
            setPadding((8f * dp).toInt(), (8f * dp).toInt(), (8f * dp).toInt(), (8f * dp).toInt())
            setTextColor(if (hasCenterAction) accent else textSecondary)
            if (hasCenterAction) {
                isClickable = true
                background = pillDrawable(Color.argb(46, Color.red(accent), Color.green(accent), Color.blue(accent)), accent, 14f)
                setOnClickListener {
                    AppleMotion.hapticSelection(this)
                    onCenter()
                }
                AppleMotion.attachFluidPress(this, pressedScale = 0.95f, pressedAlpha = 0.84f)
            }
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f).apply {
                marginStart = (6f * dp).toInt()
                marginEnd = (6f * dp).toInt()
            }
        }
        val nextBtn = TextView(activity).apply {
            text = nextLabel
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            minimumHeight = (48f * dp).toInt()
            setPadding((10f * dp).toInt(), (8f * dp).toInt(), (10f * dp).toInt(), (8f * dp).toInt())
            setTextColor(if (hasNext) textPrimary else textSecondary)
            alpha = if (hasNext) 1f else 0.42f
            isEnabled = hasNext
            background = pillDrawable(Color.argb(58, 15, 23, 42), border, 14f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            if (hasNext) {
                isClickable = true
                setOnClickListener {
                    AppleMotion.hapticSelection(this)
                    onNext()
                }
                AppleMotion.attachFluidPress(this, pressedScale = 0.95f, pressedAlpha = 0.84f)
            }
        }
        row.addView(prevBtn)
        row.addView(midBtn)
        row.addView(nextBtn)
        return row
    }

    private fun makeDetailPairRow(left: View, right: View): View {
        return LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8f * dp).toInt() }
            addView(
                left,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    marginEnd = (8f * dp).toInt()
                }
            )
            addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
    }

    private fun makeDetailStatBox(
        label: String,
        value: String,
        sub: String,
        palette: WeatherModels.WeatherPalette
    ): View {
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((12f * dp).toInt(), (11f * dp).toInt(), (12f * dp).toInt(), (11f * dp).toInt())
            background = pillDrawable(palette.cardBg, palette.cardBorder, 16f)
            addView(
                TextView(activity).apply {
                    text = label
                    AppleType.apply(this, AppleType.Role.CAPTION_2, bold = true)
                    letterSpacing = 0.06f
                    setTextColor(palette.textSecondary)
                }
            )
            addView(
                TextView(activity).apply {
                    text = value
                    AppleType.apply(this, AppleType.Role.HEADLINE, bold = true, tabular = true)
                    setTextColor(palette.textPrimary)
                    setPadding(0, (4f * dp).toInt(), 0, (3f * dp).toInt())
                }
            )
            addView(
                TextView(activity).apply {
                    text = sub
                    AppleType.apply(this, AppleType.Role.CAPTION_2, tabular = true)
                    setTextColor(palette.textSecondary)
                }
            )
        }
    }

    private fun makeDetailWideCard(
        title: String,
        value: String,
        subtitle: String,
        palette: WeatherModels.WeatherPalette
    ): View {
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((14f * dp).toInt(), (12f * dp).toInt(), (14f * dp).toInt(), (12f * dp).toInt())
            background = pillDrawable(palette.cardBg, palette.cardBorder, 16f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8f * dp).toInt() }
            addView(
                TextView(activity).apply {
                    text = title
                    AppleType.apply(this, AppleType.Role.CAPTION_2, bold = true)
                    letterSpacing = 0.06f
                    setTextColor(palette.textSecondary)
                }
            )
            addView(
                TextView(activity).apply {
                    text = value
                    AppleType.apply(this, AppleType.Role.HEADLINE, bold = true, tabular = true)
                    setTextColor(palette.textPrimary)
                    setPadding(0, (4f * dp).toInt(), 0, (2f * dp).toInt())
                }
            )
            addView(
                TextView(activity).apply {
                    text = subtitle
                    AppleType.apply(this, AppleType.Role.CAPTION_1, tabular = true)
                    setTextColor(palette.textSecondary)
                }
            )
        }
    }

    private fun buildDetailSolarCard(
        sunriseIso: String,
        sunsetIso: String,
        progress: Float,
        palette: WeatherModels.WeatherPalette
    ): View {
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((14f * dp).toInt(), (12f * dp).toInt(), (14f * dp).toInt(), (12f * dp).toInt())
            background = pillDrawable(palette.cardBg, palette.cardBorder, 16f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            addView(
                TextView(activity).apply {
                    text = "SOLAR CYCLE · DAYLIGHT ${WeatherModels.daylightDurationLabel(sunriseIso, sunsetIso)}"
                    AppleType.apply(this, AppleType.Role.CAPTION_2, bold = true, tabular = true)
                    letterSpacing = 0.06f
                    setTextColor(palette.textSecondary)
                }
            )
            addView(
                WeatherSceneCanvasView.SolarArcView(activity).apply {
                    configure(progress, palette.accent, palette.cardBorder)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        (56f * dp).toInt()
                    ).apply {
                        topMargin = (4f * dp).toInt()
                        bottomMargin = (4f * dp).toInt()
                    }
                }
            )
            addView(
                LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(
                        TextView(activity).apply {
                            text = "☀ Sunrise ${WeatherModels.extractClockTime(sunriseIso)}"
                            textSize = 12f
                            setTextColor(palette.textPrimary)
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        }
                    )
                    addView(
                        TextView(activity).apply {
                            text = "☾ Sunset ${WeatherModels.extractClockTime(sunsetIso)}"
                            textSize = 12f
                            setTextColor(palette.textSecondary)
                            gravity = Gravity.END
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        }
                    )
                }
            )
        }
    }

    private fun openCityPickerSheet() {
        if (activeCitySheet != null) return

        val backdrop = FrameLayout(activity).apply {
            setBackgroundColor(Color.argb(145, 2, 6, 23))
            isClickable = true
            isFocusable = true
            alpha = 0f
        }

        val sheet = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            setPadding((18f * dp).toInt(), (16f * dp).toInt(), (18f * dp).toInt(), (18f * dp).toInt())
            background = pillDrawable(Color.argb(242, 11, 20, 42), currentPalette.cardBorder, 24f)
            elevation = 18f * dp
            translationY = 48f * dp
        }

        val sheetParams = LayoutParams(
            minOf((resources.displayMetrics.widthPixels - (28f * dp).toInt()), (560f * dp).toInt()),
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        )
        backdrop.addView(sheet, sheetParams)

        fun closeSheet() {
            searchJob?.cancel()
            val current = activeCitySheet ?: return
            activeCitySheet = null
            if (AppleMotion.isReducedMotion(activity)) {
                (current.parent as? ViewGroup)?.removeView(current)
                return
            }
            AppleMotion.springAlpha(current, 0f, AppleMotion.SpringSpec.SNAPPY) {
                (current.parent as? ViewGroup)?.removeView(current)
            }
        }

        backdrop.setOnClickListener {
            AppleMotion.hapticSelection(it)
            closeSheet()
        }

        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (12f * dp).toInt())
        }
        val titleTv = TextView(activity).apply {
            text = "Choose City"
            AppleType.apply(this, AppleType.Role.TITLE_3)
            setTextColor(Color.parseColor("#F8FAFC"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val resetHaldiaBtn = TextView(activity).apply {
            text = "Haldia"
            AppleType.apply(this, AppleType.Role.CAPTION_1, bold = true)
            setTextColor(Color.parseColor("#0F172A"))
            gravity = Gravity.CENTER
            minimumHeight = (48f * dp).toInt()
            setPadding((14f * dp).toInt(), (8f * dp).toInt(), (14f * dp).toInt(), (8f * dp).toInt())
            background = pillDrawable(currentPalette.accent, currentPalette.accent, 22f)
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = (8f * dp).toInt() }
            setOnClickListener {
                AppleMotion.hapticTick(this)
                closeSheet()
                selectCity(WeatherModels.DEFAULT_CITY)
            }
            AppleMotion.attachFluidPress(this, pressedScale = 0.95f, pressedAlpha = 0.85f)
        }
        val sheetCloseBtn = FrameLayout(activity).apply {
            val sz = (48f * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            minimumWidth = sz
            minimumHeight = sz
            isClickable = true
            isFocusable = true
            background = pillDrawable(Color.argb(60, 30, 41, 59), Color.argb(75, 255, 255, 255), 24f)
            contentDescription = "Close city picker"
            addView(ImageView(activity).apply {
                setImageDrawable(AppleUi.closeIconDrawable(activity, Color.parseColor("#CBD5E1"), 17f))
                scaleType = ImageView.ScaleType.CENTER
                layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            })
            setOnClickListener {
                AppleMotion.hapticTick(this)
                closeSheet()
            }
            AppleMotion.attachFluidPress(this, pressedScale = 0.92f, pressedAlpha = 0.85f)
        }
        headerRow.addView(titleTv)
        headerRow.addView(resetHaldiaBtn)
        headerRow.addView(sheetCloseBtn)
        sheet.addView(headerRow)

        val searchInput = EditText(activity).apply {
            hint = "Search any city worldwide (e.g. Haldia, Tokyo)…"
            setSingleLine(true)
            setTextColor(Color.parseColor("#F8FAFC"))
            setHintTextColor(Color.parseColor("#94A3B8"))
            setPadding((14f * dp).toInt(), (12f * dp).toInt(), (14f * dp).toInt(), (12f * dp).toInt())
            background = pillDrawable(Color.parseColor("#0F172A"), Color.parseColor("#334155"), 14f)
        }
        sheet.addView(searchInput)

        val statusTv = TextView(activity).apply {
            text = "Quick Cities · Haldia is default"
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding((2f * dp).toInt(), (10f * dp).toInt(), 0, (6f * dp).toInt())
        }
        sheet.addView(statusTv)

        val listScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (310f * dp).toInt()
            )
        }
        val resultsCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        listScroll.addView(resultsCol)
        sheet.addView(listScroll)

        fun renderCitySuggestions(cities: List<WeatherModels.WeatherCityLocation>) {
            resultsCol.removeAllViews()
            if (cities.isEmpty()) {
                val emptyTv = TextView(activity).apply {
                    text = "No matching cities found."
                    textSize = 13f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding((8f * dp).toInt(), (16f * dp).toInt(), (8f * dp).toInt(), (16f * dp).toInt())
                }
                resultsCol.addView(emptyTv)
                return
            }
            cities.forEach { city ->
                val isSelected = city.name.equals(activeCity.name, ignoreCase = true) &&
                    kotlin.math.abs(city.latitude - activeCity.latitude) < 0.05
                val itemRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    minimumHeight = (48f * dp).toInt()
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((12f * dp).toInt(), (10f * dp).toInt(), (12f * dp).toInt(), (10f * dp).toInt())
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        bottomMargin = (6f * dp).toInt()
                    }
                    background = pillDrawable(
                        if (isSelected) Color.parseColor("#1E3A8A") else Color.parseColor("#16233B"),
                        if (isSelected) currentPalette.accent else Color.argb(65, 148, 163, 184),
                        14f
                    )
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        AppleMotion.hapticSelection(this)
                        closeSheet()
                        selectCity(city)
                    }
                    AppleMotion.attachFluidPress(this, pressedScale = 0.975f, pressedAlpha = 0.88f)
                }
                val nameTv = TextView(activity).apply {
                    val isDefault = city.name == WeatherModels.DEFAULT_CITY.name &&
                        city.country == WeatherModels.DEFAULT_CITY.country
                    text = if (isDefault) "${city.name}  · Default" else city.name
                    textSize = 14.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#F8FAFC"))
                }
                val subTv = TextView(activity).apply {
                    text = city.displaySubtitle()
                    textSize = 12f
                    setTextColor(Color.parseColor("#94A3B8"))
                }
                itemRow.addView(nameTv)
                itemRow.addView(subTv)
                resultsCol.addView(itemRow)
            }
        }

        renderCitySuggestions(WeatherModels.PRESET_CITIES)

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString()?.trim().orEmpty()
                searchJob?.cancel()
                if (q.length < 2) {
                    statusTv.text = "Quick Cities · Haldia is default"
                    renderCitySuggestions(WeatherModels.PRESET_CITIES)
                    return
                }
                statusTv.text = "Searching \"$q\"…"
                searchJob = scope.launch {
                    delay(280L)
                    repository.searchCities(q).onSuccess { found ->
                        statusTv.text = if (found.isEmpty()) "No matches for \"$q\"" else "Search results for \"$q\""
                        renderCitySuggestions(found)
                    }.onFailure {
                        statusTv.text = "Search unavailable offline"
                    }
                }
            }
        })

        activeCitySheet = backdrop
        addView(backdrop, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        if (AppleMotion.isReducedMotion(activity)) {
            backdrop.alpha = 1f
            sheet.translationY = 0f
        } else {
            AppleMotion.springAlpha(backdrop, 1f, AppleMotion.SpringSpec.SNAPPY)
            AppleMotion.springTranslationY(sheet, 0f, AppleMotion.SpringSpec.SHEET)
        }
    }

    private fun selectCity(city: WeatherModels.WeatherCityLocation) {
        activeCity = city
        currentSnapshot = null
        repository.saveCity(city)
        cityTitleTv.text = "${city.name} ▾"
        citySubTv.text = city.displaySubtitle()
        renderLoadingState()
        loadWeatherForCity(city, forceRefresh = true, showOverlaySpinner = true)
    }

    fun closeWithAnim() {
        val detailSheet = activeDetailSheet
        if (detailSheet != null) {
            activeDetailSheet = null
            if (AppleMotion.isReducedMotion(activity)) {
                (detailSheet.parent as? ViewGroup)?.removeView(detailSheet)
            } else {
                AppleMotion.springAlpha(detailSheet, 0f, AppleMotion.SpringSpec.SNAPPY) {
                    (detailSheet.parent as? ViewGroup)?.removeView(detailSheet)
                }
            }
            return
        }
        val sheet = activeCitySheet
        if (sheet != null) {
            searchJob?.cancel()
            activeCitySheet = null
            if (AppleMotion.isReducedMotion(activity)) {
                (sheet.parent as? ViewGroup)?.removeView(sheet)
            } else {
                AppleMotion.springAlpha(sheet, 0f, AppleMotion.SpringSpec.SNAPPY) {
                    (sheet.parent as? ViewGroup)?.removeView(sheet)
                }
            }
            return
        }
        if (isClosing) return
        isClosing = true
        fetchJob?.cancel()
        searchJob?.cancel()
        if (AppleMotion.isReducedMotion(activity)) {
            scope.cancel()
            onClose()
            return
        }
        AppleMotion.springAlpha(this, 0f, AppleMotion.SpringSpec.SNAPPY) {
            scope.cancel()
            onClose()
        }
        AppleMotion.springTranslationY(this, 24f * dp, AppleMotion.SpringSpec.SNAPPY)
    }

    override fun onDetachedFromWindow() {
        fetchJob?.cancel()
        searchJob?.cancel()
        scope.cancel()
        super.onDetachedFromWindow()
    }

    private fun makeGlassCard(interactive: Boolean = false): LinearLayout {
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16f * dp).toInt(), (14f * dp).toInt(), (16f * dp).toInt(), (14f * dp).toInt())
            background = if (interactive) {
                interactiveGlassDrawable(currentPalette.cardBg, currentPalette.cardBorder, 20f)
            } else {
                layeredGlassDrawable(currentPalette.cardBg, currentPalette.cardBorder, 20f)
            }
            outlineProvider = ViewOutlineProvider.BACKGROUND
            elevation = 4f * dp
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (12f * dp).toInt()
            }
        }
    }

    private fun makeSectionHeader(title: String, trailing: String): View {
        return LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (6f * dp).toInt())
            addView(
                TextView(activity).apply {
                    text = title
                    textSize = 11.5f
                    setTypeface(null, Typeface.BOLD)
                    letterSpacing = 0.08f
                    setTextColor(currentPalette.textSecondary)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
            )
            addView(
                TextView(activity).apply {
                    text = trailing
                    textSize = 11.5f
                    setTextColor(currentPalette.textSecondary)
                }
            )
        }
    }

    private fun gridHalfParams(endMargin: Boolean): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
            bottomMargin = (12f * dp).toInt()
            if (endMargin) {
                marginEnd = (10f * dp).toInt()
            }
        }
    }

    private fun layeredGlassDrawable(fillColor: Int, strokeColor: Int, radiusDp: Float): Drawable {
        val topHighlight = Color.argb(
            (Color.alpha(fillColor) + 18).coerceAtMost(220),
            (Color.red(fillColor) + 14).coerceAtMost(255),
            (Color.green(fillColor) + 18).coerceAtMost(255),
            (Color.blue(fillColor) + 24).coerceAtMost(255)
        )
        val body = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(topHighlight, fillColor)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * dp
            setStroke((1f * dp).toInt().coerceAtLeast(1), strokeColor)
        }
        val innerSpecular = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = (radiusDp - 1f).coerceAtLeast(4f) * dp
            setColor(Color.TRANSPARENT)
            setStroke((1f * dp).toInt().coerceAtLeast(1), Color.argb(38, 255, 255, 255))
        }
        return LayerDrawable(arrayOf(body, innerSpecular)).apply {
            val inset = (1f * dp).toInt().coerceAtLeast(1)
            setLayerInset(1, inset, inset, inset, inset)
        }
    }

    private fun interactiveGlassDrawable(fillColor: Int, strokeColor: Int, radiusDp: Float): Drawable {
        val base = layeredGlassDrawable(fillColor, strokeColor, radiusDp)
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * dp
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(Color.argb(48, 255, 255, 255)), base, mask)
    }

    private fun interactivePillDrawable(fillColor: Int, strokeColor: Int, radiusDp: Float): Drawable {
        val base = pillDrawable(fillColor, strokeColor, radiusDp)
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * dp
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(Color.argb(52, 255, 255, 255)), base, mask)
    }

    private fun interactiveRowRippleDrawable(radiusDp: Float): Drawable {
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * dp
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(Color.argb(44, 255, 255, 255)), null, mask)
    }

    private fun pillDrawable(fillColor: Int, strokeColor: Int, radiusDp: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * dp
            setColor(fillColor)
            setStroke((1f * dp).toInt().coerceAtLeast(1), strokeColor)
        }
    }

    private class ThermalRangeBarView(context: Context) : View(context) {
        private var startFrac = 0.2f
        private var endFrac = 0.8f
        private var highlightColor = Color.parseColor("#FACC15")

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(60, 255, 255, 255)
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()

        fun configure(weekMin: Double, weekMax: Double, dayMin: Double, dayMax: Double, accentColor: Int) {
            val span = (weekMax - weekMin).coerceAtLeast(1.0)
            startFrac = ((dayMin - weekMin) / span).toFloat().coerceIn(0f, 0.92f)
            endFrac = ((dayMax - weekMin) / span).toFloat().coerceIn(startFrac + 0.08f, 1f)
            highlightColor = accentColor
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 2f || h <= 2f) return
            val r = h / 2f
            rect.set(0f, 0f, w, h)
            canvas.drawRoundRect(rect, r, r, trackPaint)

            val left = w * startFrac
            val right = (w * endFrac).coerceAtLeast(left + h)
            fillPaint.shader = LinearGradient(
                left, 0f, right, 0f,
                Color.parseColor("#38BDF8"),
                highlightColor,
                Shader.TileMode.CLAMP
            )
            rect.set(left, 0f, right, h)
            canvas.drawRoundRect(rect, r, r, fillPaint)
            fillPaint.shader = null
        }
    }

    private class AqiProgressBarView(context: Context) : View(context) {
        private var fraction = 0.2f
        private var barColor = Color.parseColor("#34D399")
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(55, 255, 255, 255)
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()

        fun configure(frac: Float, color: Int) {
            fraction = frac.coerceIn(0.04f, 1f)
            barColor = color
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 2f || h <= 2f) return
            val r = h / 2f
            rect.set(0f, 0f, w, h)
            canvas.drawRoundRect(rect, r, r, trackPaint)

            fillPaint.color = barColor
            rect.set(0f, 0f, (w * fraction).coerceAtLeast(h), h)
            canvas.drawRoundRect(rect, r, r, fillPaint)
        }
    }
}
