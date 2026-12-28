package com.example

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

/**
 * Interactive split-screen Link Preview window displayed alongside the active browser WebView.
 * Portrait: top (main page) / bottom (preview) with horizontal draggable splitter.
 * Landscape / Tablet: left (main page) / right (preview) with vertical draggable splitter.
 */
class SplitLinkPreviewController(
    private val activity: Activity,
    private val rootLayoutProvider: () -> FrameLayout,
    private val mainWebViewProvider: () -> WebView,
    private val topMarginProvider: () -> Int,
    private val isDarkProvider: () -> Boolean,
    private val isIncognitoProvider: () -> Boolean,
    private val themeModeProvider: () -> String,
    private val colorsProvider: () -> PreviewThemeColors,
    private val dialogThemeProvider: () -> Int,
    private val showStyledDialog: (AlertDialog.Builder) -> AlertDialog,
    private val onOpenInNewTab: (String) -> Unit,
    private val onStateChanged: (isOpen: Boolean) -> Unit = {}
) {
    data class PreviewThemeColors(
        val bg: Int,
        val surface: Int,
        val line: Int,
        val text: Int,
        val dim: Int,
        val accent: Int
    )

    private var paneRoot: LinearLayout? = null
    private var contentRowOrCol: LinearLayout? = null
    private var dividerView: FrameLayout? = null
    private var dividerPill: View? = null
    private var headerBar: LinearLayout? = null
    private var backBtn: FrameLayout? = null
    private var titleTv: TextView? = null
    private var urlTv: TextView? = null
    private var copyBtn: TextView? = null
    private var expandBtn: TextView? = null
    private var closeBtn: FrameLayout? = null
    private var progressBar: ProgressBar? = null
    private var previewWebView: WebView? = null

    private var currentPreviewUrl: String = ""
    private var pinnedHeaderTitle: String? = null
    private var splitFraction: Float = 0.50f // fraction reserved for main WebView (0.28f..0.72f)
    private var splitSpring: AppleMotion.SpringDriver? = null
    private var layoutListener: View.OnLayoutChangeListener? = null
    private var lastRootW: Int = 0
    private var lastRootH: Int = 0

    val isOpen: Boolean
        get() = paneRoot != null

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    fun open(rawUrl: String, customLabel: String? = null) {
        val normalized = ArticleAndLinkHelper.normalizeUrlForPreviewAndCopy(rawUrl)
        if (normalized == null) {
            Toast.makeText(activity, "Cannot preview this link", Toast.LENGTH_SHORT).show()
            return
        }
        val rootLayout = rootLayoutProvider()
        currentPreviewUrl = normalized
        pinnedHeaderTitle = customLabel?.trim()?.takeIf { it.isNotEmpty() }

        if (paneRoot != null && previewWebView != null) {
            updateHeaderText(title = null, url = normalized)
            previewWebView?.loadUrl(normalized)
            syncLayout()
            return
        }

        val dp = activity.resources.displayMetrics.density
        val ap = AppleDesignTokens.palette(activity, themeModeProvider(), isDarkProvider())

        val pane = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            elevation = 14f * dp
            setBackgroundColor(ap.surfaceElevated)
        }

        val innerWrapper = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Draggable splitter handle with generous grab zone + rubber-band bounds
        val handle = FrameLayout(activity).apply {
            contentDescription = "Drag to resize split screen"
            tag = "split_preview_drag_handle"
        }
        val pill = View(activity).apply {
            background = GradientDrawable().apply {
                cornerRadius = 4f * dp
                setColor(ap.hairlineStrong)
            }
        }
        handle.addView(
            pill,
            FrameLayout.LayoutParams((36 * dp).roundToInt(), (4 * dp).roundToInt(), Gravity.CENTER)
        )
        dividerView = handle
        dividerPill = pill

        var dragStartRaw = 0f
        var dragStartFraction = splitFraction
        var velocityTracker: VelocityTracker? = null
        var hitBoundary = false

        handle.setOnTouchListener { v, event ->
            val root = rootLayoutProvider()
            val landscape = root.width > root.height && root.width > (540 * dp)
            val totalSpan = if (landscape) root.width.toFloat() else (root.height - topMarginProvider()).toFloat()
            if (totalSpan <= 1f) return@setOnTouchListener false

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    splitSpring?.cancel()
                    hitBoundary = false
                    AppleMotion.hapticSnap(v)
                    dragStartRaw = if (landscape) event.rawX else event.rawY
                    dragStartFraction = splitFraction
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain()?.apply { addMovement(event) }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(event)
                    val curRaw = if (landscape) event.rawX else event.rawY
                    val delta = curRaw - dragStartRaw
                    val rawFrac = dragStartFraction + delta / totalSpan
                    splitFraction = when {
                        rawFrac < 0.28f -> {
                            if (!hitBoundary) {
                                hitBoundary = true
                                AppleMotion.hapticSelection(v)
                            }
                            val over = (rawFrac - 0.28f) * totalSpan
                            0.28f + AppleMotion.rubberBand(over, totalSpan * 0.22f) / totalSpan
                        }
                        rawFrac > 0.72f -> {
                            if (!hitBoundary) {
                                hitBoundary = true
                                AppleMotion.hapticSelection(v)
                            }
                            val over = (rawFrac - 0.72f) * totalSpan
                            0.72f + AppleMotion.rubberBand(over, totalSpan * 0.22f) / totalSpan
                        }
                        else -> {
                            if (rawFrac in 0.30f..0.70f) hitBoundary = false
                            rawFrac
                        }
                    }
                    applySplitBounds(root)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    velocityTracker?.addMovement(event)
                    velocityTracker?.computeCurrentVelocity(1000)
                    val velPx = if (landscape) (velocityTracker?.xVelocity ?: 0f) else (velocityTracker?.yVelocity ?: 0f)
                    velocityTracker?.recycle()
                    velocityTracker = null

                    AppleMotion.hapticSnap(v)
                    val projected = AppleMotion.projectMomentum(splitFraction * totalSpan, velPx, 0.992f) / totalSpan
                    val target = projected.coerceIn(0.28f, 0.72f)
                    splitSpring = AppleMotion.animateSpringFloat(
                        from = splitFraction,
                        to = target,
                        spec = AppleMotion.SpringSpec.SNAPPY,
                        initialVelocity = velPx / totalSpan,
                        reducedMotion = AppleMotion.isReducedMotion(activity),
                        epsilon = 0.002f,
                        onUpdate = { f ->
                            splitFraction = f.coerceIn(0.20f, 0.80f)
                            if (paneRoot != null) applySplitBounds(root)
                        }
                    )
                    true
                }
                else -> false
            }
        }

        // Header controls bar (56dp height for comfortable 48dp touch targets)
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((6 * dp).roundToInt(), (4 * dp).roundToInt(), (6 * dp).roundToInt(), (4 * dp).roundToInt())
        }
        headerBar = header

        val back = AppleUi.createCircleIconButton(
            context = activity,
            palette = ap,
            icon = AppleUi.backChevronDrawable(activity, ap.textPrimary, 18f),
            contentDescription = "Preview back",
            sizeDp = 48f,
            filled = false
        ) {
            val wv = previewWebView
            if (wv != null && wv.canGoBack()) {
                wv.goBack()
            }
        }.apply {
            tag = "split_preview_back"
            alpha = 0.35f
        }
        backBtn = back

        val metaCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((6 * dp).roundToInt(), 0, (6 * dp).roundToInt(), 0)
        }
        val title = TextView(activity).apply {
            text = pinnedHeaderTitle ?: "Preview"
            AppleType.apply(this, AppleType.Role.SUBHEAD, bold = true)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val subtitle = TextView(activity).apply {
            text = formatHostOrUrl(normalized)
            AppleType.apply(this, AppleType.Role.CAPTION_1)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleTv = title
        urlTv = subtitle
        metaCol.addView(title)
        metaCol.addView(subtitle)

        fun pillTextAction(label: String, desc: String, tagName: String, onClick: () -> Unit): TextView {
            return TextView(activity).apply {
                text = label
                AppleType.apply(this, AppleType.Role.FOOTNOTE, bold = true)
                gravity = Gravity.CENTER
                minimumWidth = (48 * dp).roundToInt()
                minimumHeight = (48 * dp).roundToInt()
                setPadding((10 * dp).roundToInt(), 0, (10 * dp).roundToInt(), 0)
                isClickable = true
                isFocusable = true
                contentDescription = desc
                tag = tagName
                setOnClickListener {
                    AppleMotion.hapticTick(this)
                    onClick()
                }
                AppleMotion.attachFluidPress(this, pressedScale = 0.94f, pressedAlpha = 0.82f)
            }
        }

        val copy = pillTextAction("Copy", "Copy preview URL", "split_preview_copy") {
            copyUrlToClipboard(currentPreviewUrl)
        }
        copyBtn = copy

        val expand = pillTextAction("New Tab", "Open preview in new tab", "split_preview_expand") {
            val urlToOpen = currentPreviewUrl
            close()
            if (urlToOpen.isNotBlank()) {
                onOpenInNewTab(urlToOpen)
            }
        }
        expandBtn = expand

        val close = AppleUi.createCircleIconButton(
            context = activity,
            palette = ap,
            icon = AppleUi.closeIconDrawable(activity, ap.textPrimary, 17f),
            contentDescription = "Close preview",
            sizeDp = 48f,
            filled = false
        ) {
            close()
        }.apply {
            tag = "split_preview_close"
        }
        closeBtn = close

        header.addView(back)
        header.addView(metaCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(copy)
        header.addView(expand)
        header.addView(close)

        val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
        }
        progressBar = progress

        val colors = colorsProvider()
        val pwv = WebView(activity).apply {
            setBackgroundColor(colors.bg)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = !isIncognitoProvider()
                useWideViewPort = true
                loadWithOverviewMode = true
                builtInZoomControls = true
                displayZoomControls = false
                setSupportMultipleWindows(false)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    safeBrowsingEnabled = true
                }
            }
            try {
                BrowserPrivacyExtras.applyWebDarkening(this, isDarkProvider(), false)
            } catch (_: Exception) {}

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    progressBar?.let { pb ->
                        if (newProgress in 1..99) {
                            pb.visibility = View.VISIBLE
                            pb.progress = newProgress
                        } else {
                            pb.visibility = View.GONE
                        }
                    }
                }

                override fun onReceivedTitle(view: WebView?, newTitle: String?) {
                    updateHeaderText(title = newTitle, url = view?.url ?: currentPreviewUrl)
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val target = request?.url?.toString() ?: return false
                    val safe = ArticleAndLinkHelper.normalizeUrlForPreviewAndCopy(target)
                    return safe == null
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (!url.isNullOrBlank()) {
                        currentPreviewUrl = url
                    }
                    updateHeaderText(title = view?.title, url = currentPreviewUrl)
                    backBtn?.alpha = if (view?.canGoBack() == true) 1f else 0.35f
                    if (isIncognitoProvider()) {
                        try {
                            CookieManager.getInstance().setAcceptCookie(false)
                            view?.clearFormData()
                        } catch (_: Exception) {}
                    }
                }
            }

            setOnLongClickListener { view ->
                val hit = (view as? WebView)?.hitTestResult
                val targetUrl = when (hit?.type) {
                    WebView.HitTestResult.SRC_ANCHOR_TYPE,
                    WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> hit.extra
                    else -> null
                }
                val resolved = ArticleAndLinkHelper.normalizeUrlForPreviewAndCopy(targetUrl)
                if (resolved != null) {
                    val opts = arrayOf("Preview here", "Copy URL", "Open in new tab")
                    val b = AlertDialog.Builder(activity, dialogThemeProvider())
                        .setTitle(formatHostOrUrl(resolved))
                        .setItems(opts) { _, which ->
                            AppleMotion.hapticSelection(view)
                            when (which) {
                                0 -> open(resolved)
                                1 -> copyUrlToClipboard(resolved)
                                2 -> {
                                    close()
                                    onOpenInNewTab(resolved)
                                }
                            }
                        }
                    showStyledDialog(b)
                    true
                } else {
                    false
                }
            }
        }
        previewWebView = pwv

        innerWrapper.addView(
            header,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (54 * dp).roundToInt())
        )
        innerWrapper.addView(
            progress,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (2.5f * dp).roundToInt().coerceAtLeast(2))
        )
        innerWrapper.addView(
            pwv,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        contentRowOrCol = innerWrapper
        pane.addView(handle)
        pane.addView(innerWrapper, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        paneRoot = pane

        val mainWv = mainWebViewProvider()
        val mainIdx = rootLayout.indexOfChild(mainWv)
        val insertIdx = if (mainIdx >= 0) mainIdx + 1 else 0
        rootLayout.addView(
            pane,
            insertIdx,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )

        val l = View.OnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            val w = right - left
            val h = bottom - top
            if (w != lastRootW || h != lastRootH) {
                lastRootW = w
                lastRootH = h
                applySplitBounds(rootLayout)
            }
        }
        layoutListener = l
        rootLayout.addOnLayoutChangeListener(l)

        applyTheme()
        applySplitBounds(rootLayout)

        if (!AppleMotion.isReducedMotion(activity)) {
            pane.alpha = 0f
            pane.translationY = 28f * dp
            AppleMotion.springAlpha(pane, 1f, AppleMotion.SpringSpec.SNAPPY)
            AppleMotion.springTranslationY(pane, 0f, AppleMotion.SpringSpec.SHEET)
        }

        pwv.loadUrl(normalized)
        onStateChanged(true)
    }

    fun applyTheme() {
        val pane = paneRoot ?: return
        val ap = AppleDesignTokens.palette(activity, themeModeProvider(), isDarkProvider())
        val dp = activity.resources.displayMetrics.density
        val superGlass = GlassUiHelper.isSuperGlass(themeModeProvider())
        if (superGlass) {
            pane.background = GlassUiHelper.createCrystalCardDrawable(dp, cornerRadiusDp = 18f, accentBorder = true)
            headerBar?.setBackgroundColor(ap.surfacePrimary)
        } else {
            pane.setBackgroundColor(ap.surfaceElevated)
            headerBar?.setBackgroundColor(ap.surfaceGrouped)
        }
        dividerView?.setBackgroundColor(ap.surfaceSecondary)
        (dividerPill?.background as? GradientDrawable)?.setColor(ap.hairlineStrong)
        titleTv?.setTextColor(ap.textPrimary)
        urlTv?.setTextColor(ap.textSecondary)
        copyBtn?.setTextColor(ap.accent)
        expandBtn?.setTextColor(ap.accent)
        try {
            previewWebView?.let {
                it.setBackgroundColor(ap.bgCanvas)
                BrowserPrivacyExtras.applyWebDarkening(it, isDarkProvider(), false)
            }
        } catch (_: Exception) {}
    }

    fun syncLayout() {
        if (paneRoot == null) return
        applySplitBounds(rootLayoutProvider())
    }

    private fun applySplitBounds(root: FrameLayout) {
        val pane = paneRoot ?: return
        val mainWv = mainWebViewProvider()
        val dp = activity.resources.displayMetrics.density
        val rootW = root.width
        val rootH = root.height
        val topOffset = topMarginProvider().coerceAtLeast(0)

        if (rootW <= 0 || rootH <= 0) {
            root.post { if (paneRoot != null) applySplitBounds(root) }
            return
        }

        val landscape = rootW > rootH && rootW > (540 * dp)
        val mainLp = (mainWv.layoutParams as? FrameLayout.LayoutParams)
            ?: FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        val paneLp = (pane.layoutParams as? FrameLayout.LayoutParams)
            ?: FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)

        if (landscape) {
            val mainW = (rootW * splitFraction).roundToInt().coerceIn((160 * dp).roundToInt(), rootW - (160 * dp).roundToInt())
            val previewW = (rootW - mainW).coerceAtLeast(1)

            mainLp.width = mainW
            mainLp.height = FrameLayout.LayoutParams.MATCH_PARENT
            mainLp.gravity = Gravity.START or Gravity.TOP
            mainLp.topMargin = topOffset
            mainWv.layoutParams = mainLp

            pane.orientation = LinearLayout.HORIZONTAL
            dividerView?.layoutParams = LinearLayout.LayoutParams((26 * dp).roundToInt(), LinearLayout.LayoutParams.MATCH_PARENT)
            dividerPill?.layoutParams = FrameLayout.LayoutParams((4 * dp).roundToInt(), (36 * dp).roundToInt(), Gravity.CENTER)
            contentRowOrCol?.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)

            paneLp.width = previewW
            paneLp.height = FrameLayout.LayoutParams.MATCH_PARENT
            paneLp.gravity = Gravity.END or Gravity.TOP
            paneLp.topMargin = topOffset
            pane.layoutParams = paneLp
        } else {
            val availableH = (rootH - topOffset).coerceAtLeast((240 * dp).roundToInt())
            val mainH = (availableH * splitFraction).roundToInt().coerceIn((120 * dp).roundToInt(), availableH - (120 * dp).roundToInt())
            val previewH = (availableH - mainH).coerceAtLeast(1)

            mainLp.width = FrameLayout.LayoutParams.MATCH_PARENT
            mainLp.height = mainH
            mainLp.gravity = Gravity.TOP
            mainLp.topMargin = topOffset
            mainWv.layoutParams = mainLp

            pane.orientation = LinearLayout.VERTICAL
            dividerView?.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (26 * dp).roundToInt())
            dividerPill?.layoutParams = FrameLayout.LayoutParams((36 * dp).roundToInt(), (4 * dp).roundToInt(), Gravity.CENTER)
            contentRowOrCol?.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)

            paneLp.width = FrameLayout.LayoutParams.MATCH_PARENT
            paneLp.height = previewH
            paneLp.gravity = Gravity.BOTTOM
            paneLp.topMargin = 0
            pane.layoutParams = paneLp
        }
    }

    private fun updateHeaderText(title: String?, url: String) {
        val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() && !it.equals("about:blank", ignoreCase = true) }
        titleTv?.text = pinnedHeaderTitle ?: cleanTitle ?: formatHostOrUrl(url)
        urlTv?.text = formatHostOrUrl(url)
    }

    private fun formatHostOrUrl(url: String): String {
        return try {
            val uri = Uri.parse(url)
            val host = uri.host?.removePrefix("www.").orEmpty()
            val path = uri.path?.takeIf { it.length > 1 }.orEmpty()
            if (host.isNotEmpty()) "$host$path" else url
        } catch (_: Exception) {
            url
        }
    }

    private fun copyUrlToClipboard(url: String) {
        try {
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Preview URL", url))
            Toast.makeText(activity.applicationContext, "URL copied", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(activity.applicationContext, "Failed to copy URL", Toast.LENGTH_SHORT).show()
        }
    }

    fun handleBack(): Boolean {
        val pane = paneRoot ?: return false
        val wv = previewWebView
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
            return true
        }
        if (pane.parent != null) {
            close()
            return true
        }
        return false
    }

    fun close() {
        val pane = paneRoot ?: return
        splitSpring?.cancel()
        splitSpring = null
        paneRoot = null
        pinnedHeaderTitle = null
        layoutListener?.let { listener ->
            try { rootLayoutProvider().removeOnLayoutChangeListener(listener) } catch (_: Exception) {}
        }
        layoutListener = null
        lastRootW = 0
        lastRootH = 0

        try { (pane.parent as? ViewGroup)?.removeView(pane) } catch (_: Exception) {}
        try {
            previewWebView?.apply {
                stopLoading()
                destroy()
            }
        } catch (_: Exception) {}
        previewWebView = null
        dividerView = null
        dividerPill = null
        headerBar = null
        backBtn = null
        titleTv = null
        urlTv = null
        copyBtn = null
        expandBtn = null
        closeBtn = null
        progressBar = null
        contentRowOrCol = null

        val mainWv = mainWebViewProvider()
        val mainLp = (mainWv.layoutParams as? FrameLayout.LayoutParams)
            ?: FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        mainLp.width = FrameLayout.LayoutParams.MATCH_PARENT
        mainLp.height = FrameLayout.LayoutParams.MATCH_PARENT
        mainLp.gravity = Gravity.TOP
        mainLp.topMargin = topMarginProvider().coerceAtLeast(0)
        mainWv.layoutParams = mainLp

        onStateChanged(false)
    }

    fun destroy() {
        close()
    }
}
