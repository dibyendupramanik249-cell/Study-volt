package com.example

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Zero-dependency page utilities built on Android framework & already-bundled ZXing core:
 * - Find in Page bar
 * - Reader Mode overlay + Read Page Aloud (built-in TextToSpeech)
 * - Share Current Page as QR Code
 * - Direct Save Page as PDF (PdfDocument) & Save Page as HTML
 */
object BrowserPageTools {

    @Volatile
    private var pdfExportInProgress = false

    fun buildSafeExportFileName(
        title: String?,
        url: String?,
        ext: String,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val cleanExt = ext.trim().trimStart('.').lowercase().ifEmpty { "bin" }
        val rawCandidate = title?.trim()
            ?.takeIf { it.isNotEmpty() && !it.equals("about:blank", ignoreCase = true) }
            ?: runCatching {
                val uri = java.net.URI(url.orEmpty())
                val seg = uri.path?.trimEnd('/')?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                seg ?: uri.host?.removePrefix("www.")?.takeIf { it.isNotBlank() }
            }.getOrNull()
            ?: "PulseHorizon_Page_$nowMs"
        val sanitized = rawCandidate
            .replace(Regex("[/\\\\:*?\"<>|\\r\\n\\t]+"), "_")
            .replace(Regex("\\s+"), "_")
            .replace(Regex("_+"), "_")
            .trim('_', '.')
            .take(54)
            .ifEmpty { "PulseHorizon_Page_$nowMs" }
        return if (sanitized.lowercase().endsWith(".$cleanExt")) sanitized else "$sanitized.$cleanExt"
    }

    fun injectBaseHrefIntoHtml(html: String, pageUrl: String): String {
        val trimmed = html.trimStart()
        val withDoctype = if (trimmed.startsWith("<!doctype", ignoreCase = true)) {
            html
        } else {
            "<!DOCTYPE html>\n$html"
        }
        val cleanUrl = pageUrl.trim()
        if (!(cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://"))) {
            return withDoctype
        }
        if (Regex("<base\\b", RegexOption.IGNORE_CASE).containsMatchIn(withDoctype)) {
            return withDoctype
        }
        val escapedUrl = cleanUrl
            .replace("&", "&amp;")
            .replace("\"", "&quot;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
        val baseTag = "<base href=\"$escapedUrl\">"
        val headRegex = Regex("<head(\\s[^>]*)?>", RegexOption.IGNORE_CASE)
        headRegex.find(withDoctype)?.let { m ->
            return buildString {
                append(withDoctype, 0, m.range.last + 1)
                append('\n')
                append(baseTag)
                append(withDoctype, m.range.last + 1, withDoctype.length)
            }
        }
        val htmlRegex = Regex("<html(\\s[^>]*)?>", RegexOption.IGNORE_CASE)
        htmlRegex.find(withDoctype)?.let { m ->
            return buildString {
                append(withDoctype, 0, m.range.last + 1)
                append("\n<head>")
                append(baseTag)
                append("</head>")
                append(withDoctype, m.range.last + 1, withDoctype.length)
            }
        }
        return "<head>$baseTag</head>\n$withDoctype"
    }

    fun exportPageAsHtml(
        activity: Activity,
        webView: WebView,
        onHtmlReady: (bytes: ByteArray, fileName: String) -> Unit,
        onFallbackUrl: (url: String) -> Unit
    ) {
        val currentUrl = webView.url
        if (currentUrl.isNullOrBlank() ||
            currentUrl.startsWith("about:", ignoreCase = true) ||
            currentUrl.startsWith("file:///android_asset/")
        ) {
            Toast.makeText(activity, "Open a webpage to save as HTML", Toast.LENGTH_SHORT).show()
            return
        }
        val fileName = buildSafeExportFileName(webView.title, currentUrl, "html")
        Toast.makeText(activity, "Saving HTML...", Toast.LENGTH_SHORT).show()
        try {
            webView.evaluateJavascript(
                "(function(){try{return document.documentElement?document.documentElement.outerHTML:'';}catch(e){return '';}})()"
            ) { rawResult ->
                if (activity.isFinishing || activity.isDestroyed) return@evaluateJavascript
                val decoded = runCatching {
                    val trimmed = rawResult?.trim().orEmpty()
                    if (trimmed.isEmpty() || trimmed == "null") ""
                    else JSONObject("{\"v\":$trimmed}").optString("v", "")
                }.getOrDefault("")
                if (decoded.trim().length >= 20 && decoded.contains("<html", ignoreCase = true)) {
                    val finalHtml = injectBaseHrefIntoHtml(decoded, currentUrl)
                    onHtmlReady(finalHtml.toByteArray(Charsets.UTF_8), fileName)
                } else if (currentUrl.startsWith("http://") || currentUrl.startsWith("https://")) {
                    onFallbackUrl(currentUrl)
                } else {
                    Toast.makeText(activity, "Could not capture webpage HTML", Toast.LENGTH_SHORT).show()
                }
            }
        } catch (_: Exception) {
            if (currentUrl.startsWith("http://") || currentUrl.startsWith("https://")) {
                onFallbackUrl(currentUrl)
            } else {
                Toast.makeText(activity, "Could not save HTML", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun exportPageAsPdf(
        activity: Activity,
        webView: WebView,
        onPdfReady: (file: File, fileName: String) -> Unit
    ) {
        val currentUrl = webView.url
        if (currentUrl.isNullOrBlank() ||
            currentUrl.startsWith("about:", ignoreCase = true) ||
            currentUrl.startsWith("file:///android_asset/")
        ) {
            Toast.makeText(activity, "Open a webpage to save as PDF", Toast.LENGTH_SHORT).show()
            return
        }
        val vw = webView.width
        val vh = webView.height
        if (vw <= 0 || vh <= 0) {
            Toast.makeText(activity, "Page not ready for PDF export", Toast.LENGTH_SHORT).show()
            return
        }
        if (pdfExportInProgress) {
            Toast.makeText(activity, "PDF export already in progress", Toast.LENGTH_SHORT).show()
            return
        }
        pdfExportInProgress = true
        val safeName = buildSafeExportFileName(webView.title, currentUrl, "pdf")
        Toast.makeText(activity, "Saving PDF...", Toast.LENGTH_SHORT).show()

        val origScrollX = webView.scrollX
        val origScrollY = webView.scrollY
        val handler = Handler(Looper.getMainLooper())

        fun restoreFixedAndScroll() {
            try {
                webView.scrollTo(origScrollX, origScrollY)
                webView.evaluateJavascript(
                    "(function(){try{var els=document.querySelectorAll('[data-ph-pdf-pos]');for(var i=0;i<els.length;i++){var el=els[i];var prev=el.dataset.phPdfPos||'';var prio=el.dataset.phPdfPosPrio||'';if(prev)el.style.setProperty('position',prev,prio);else el.style.removeProperty('position');delete el.dataset.phPdfPos;delete el.dataset.phPdfPosPrio;}}catch(e){}})()",
                    null
                )
            } catch (_: Exception) {}
        }

        val prepareJs = """
            (function(){
              try {
                var all = document.querySelectorAll('*');
                for (var i = 0; i < all.length; i++) {
                  var el = all[i];
                  var cs = window.getComputedStyle(el);
                  if (cs && (cs.position === 'fixed' || cs.position === 'sticky')) {
                    el.dataset.phPdfPos = el.style.getPropertyValue('position') || '';
                    el.dataset.phPdfPosPrio = el.style.getPropertyPriority('position') || '';
                    el.style.setProperty('position', 'static', 'important');
                  }
                }
                return Math.max(
                  document.documentElement ? document.documentElement.scrollHeight : 0,
                  document.body ? document.body.scrollHeight : 0
                );
              } catch (e) {
                return 0;
              }
            })()
        """.trimIndent()

        try {
            webView.evaluateJavascript(prepareJs) { rawHeight ->
                if (activity.isFinishing || activity.isDestroyed) {
                    pdfExportInProgress = false
                    return@evaluateJavascript
                }
                val a4WidthPt = 595
                val a4HeightPt = 842
                val scale = a4WidthPt.toFloat() / vw.toFloat()
                val pageContentHeightViewPx = (a4HeightPt.toFloat() / scale).roundToInt().coerceAtLeast(1)
                val maxDocHeightViewPx = pageContentHeightViewPx * 35

                val docCssHeight = rawHeight?.trim()?.toDoubleOrNull()?.roundToInt() ?: 0
                @Suppress("DEPRECATION")
                val webScale = webView.scale.takeIf { it > 0f } ?: activity.resources.displayMetrics.density
                val cssViewPx = (docCssHeight * webScale).roundToInt()
                @Suppress("DEPRECATION")
                val contentViewPx = (webView.contentHeight * webScale).roundToInt()
                val totalHeightViewPx = maxOf(cssViewPx, contentViewPx, vh).coerceIn(vh, maxDocHeightViewPx)

                val pdfDoc = PdfDocument()
                var currentPage: PdfDocument.Page? = null
                var pageNum = 0
                var pageFilledPx = 0
                var docY = 0
                var vsReqCounter = 9100L

                fun finishAndWrite() {
                    try {
                        currentPage?.let { pdfDoc.finishPage(it) }
                        currentPage = null
                    } catch (_: Exception) {}
                    restoreFixedAndScroll()
                    Thread {
                        try {
                            val outFile = File(activity.cacheDir, "export_pdf_${System.currentTimeMillis()}.pdf")
                            FileOutputStream(outFile).use { fos ->
                                pdfDoc.writeTo(fos)
                                fos.flush()
                            }
                            runCatching { pdfDoc.close() }
                            pdfExportInProgress = false
                            onPdfReady(outFile, safeName)
                        } catch (_: Exception) {
                            runCatching { pdfDoc.close() }
                            pdfExportInProgress = false
                            activity.runOnUiThread {
                                Toast.makeText(activity, "PDF export failed", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }.start()
                }

                fun renderNextStrip() {
                    if (activity.isFinishing || activity.isDestroyed) {
                        try { currentPage?.let { pdfDoc.finishPage(it) } } catch (_: Exception) {}
                        currentPage = null
                        runCatching { pdfDoc.close() }
                        restoreFixedAndScroll()
                        pdfExportInProgress = false
                        return
                    }
                    if (docY >= totalHeightViewPx) {
                        finishAndWrite()
                        return
                    }
                    if (currentPage == null) {
                        pageNum++
                        pageFilledPx = 0
                        currentPage = pdfDoc.startPage(
                            PdfDocument.PageInfo.Builder(a4WidthPt, a4HeightPt, pageNum).create()
                        )
                        currentPage!!.canvas.drawColor(Color.WHITE)
                    }
                    val remainingOnPage = pageContentHeightViewPx - pageFilledPx
                    val remainingInDoc = totalHeightViewPx - docY
                    val stripH = minOf(vh, remainingOnPage, remainingInDoc).coerceAtLeast(1)

                    val prevScrollY = webView.scrollY
                    webView.scrollTo(origScrollX, docY)
                    val needVisualSync = (docY == 0) || (webView.scrollY != prevScrollY)

                    var stripDrawn = false
                    val drawStripAndAdvance = Runnable {
                        if (stripDrawn) return@Runnable
                        stripDrawn = true
                        val page = currentPage
                        if (page == null || activity.isFinishing || activity.isDestroyed) {
                            runCatching { pdfDoc.close() }
                            restoreFixedAndScroll()
                            pdfExportInProgress = false
                            return@Runnable
                        }
                        try {
                            val canvas = page.canvas
                            val saved = canvas.save()
                            canvas.scale(scale, scale)
                            canvas.translate(0f, pageFilledPx.toFloat())
                            canvas.clipRect(0f, 0f, vw.toFloat(), stripH.toFloat())
                            canvas.translate(-webView.scrollX.toFloat(), -docY.toFloat())
                            webView.draw(canvas)
                            canvas.restoreToCount(saved)

                            docY += stripH
                            pageFilledPx += stripH
                            if (pageFilledPx >= pageContentHeightViewPx || docY >= totalHeightViewPx) {
                                pdfDoc.finishPage(page)
                                currentPage = null
                                pageFilledPx = 0
                            }
                            handler.post { renderNextStrip() }
                        } catch (_: Exception) {
                            try { currentPage?.let { pdfDoc.finishPage(it) } } catch (_: Exception) {}
                            currentPage = null
                            runCatching { pdfDoc.close() }
                            restoreFixedAndScroll()
                            pdfExportInProgress = false
                            Toast.makeText(activity, "Could not render PDF page", Toast.LENGTH_SHORT).show()
                        }
                    }

                    if (needVisualSync) {
                        val reqId = ++vsReqCounter
                        handler.postDelayed(drawStripAndAdvance, 240L)
                        try {
                            webView.postVisualStateCallback(
                                reqId,
                                object : WebView.VisualStateCallback() {
                                    override fun onComplete(requestId: Long) {
                                        handler.removeCallbacks(drawStripAndAdvance)
                                        drawStripAndAdvance.run()
                                    }
                                }
                            )
                        } catch (_: Exception) {
                            handler.removeCallbacks(drawStripAndAdvance)
                            handler.postDelayed(drawStripAndAdvance, 48L)
                        }
                    } else {
                        handler.post(drawStripAndAdvance)
                    }
                }

                renderNextStrip()
            }
        } catch (_: Exception) {
            restoreFixedAndScroll()
            pdfExportInProgress = false
            Toast.makeText(activity, "Could not start PDF export", Toast.LENGTH_SHORT).show()
        }
    }

    fun generateQrBitmap(content: String, sizePx: Int = 520): Bitmap? {
        if (content.isBlank() || sizePx <= 0) return null
        return try {
            val hints = mapOf(EncodeHintType.MARGIN to 1)
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val w = matrix.width
            val h = matrix.height
            val pixels = IntArray(w * h)
            for (y in 0 until h) {
                val offset = y * w
                for (x in 0 until w) {
                    pixels[offset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
                }
            }
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                setPixels(pixels, 0, w, 0, 0, w, h)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun showShareQrDialog(
        activity: Activity,
        url: String?,
        title: String?,
        colText: Int,
        colDim: Int,
        dialogThemeRes: Int,
        showStyled: (AlertDialog.Builder) -> AlertDialog
    ) {
        if (url.isNullOrBlank() || url.startsWith("file://")) {
            Toast.makeText(activity, "Open a webpage to generate a QR code", Toast.LENGTH_SHORT).show()
            return
        }
        val dp = activity.resources.displayMetrics.density
        val isDark = Color.luminance(colText) > 0.5f
        val ap = AppleDesignTokens.palette(activity, if (isDark) "dark" else "light", isDark)
        val sizePx = (232 * dp).roundToInt().coerceIn(320, 640)
        val qrBitmap = generateQrBitmap(url, sizePx)
        if (qrBitmap == null) {
            Toast.makeText(activity, "Failed to generate QR code", Toast.LENGTH_SHORT).show()
            return
        }

        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((22 * dp).toInt(), (18 * dp).toInt(), (22 * dp).toInt(), (12 * dp).toInt())
        }

        val frame = FrameLayout(activity).apply {
            setPadding((16 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt())
            background = AppleUi.roundedDrawable(activity, Color.WHITE, 20f, ap.hairline, 1f)
        }
        val iv = ImageView(activity).apply {
            setImageBitmap(qrBitmap)
            contentDescription = "QR code for $url"
            layoutParams = FrameLayout.LayoutParams(sizePx, sizePx)
        }
        frame.addView(iv)
        box.addView(frame)

        val titleTv = TextView(activity).apply {
            text = title?.takeIf { it.isNotBlank() } ?: BrowserPrivacyExtras.extractHostLower(url)
            AppleType.apply(this, AppleType.Role.HEADLINE)
            setTextColor(colText)
            gravity = Gravity.CENTER
            maxLines = 2
            setPadding(0, (14 * dp).toInt(), 0, (4 * dp).toInt())
        }
        val urlTv = TextView(activity).apply {
            text = url
            AppleType.apply(this, AppleType.Role.MONO_URL)
            textSize = 12f
            setTextColor(colDim)
            gravity = Gravity.CENTER
            maxLines = 2
        }
        box.addView(titleTv)
        box.addView(urlTv)

        val builder = AlertDialog.Builder(activity, dialogThemeRes)
            .setTitle("Page QR Code")
            .setView(box)
            .setPositiveButton("Share Link") { _, _ ->
                try {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, url)
                    }
                    activity.startActivity(Intent.createChooser(send, "Share link"))
                } catch (_: Exception) {}
            }
            .setNeutralButton("Copy") { _, _ ->
                try {
                    val cm = activity.getSystemService(ClipboardManager::class.java)
                    cm?.setPrimaryClip(ClipData.newPlainText("URL", url))
                    Toast.makeText(activity, "Link copied", Toast.LENGTH_SHORT).show()
                } catch (_: Exception) {}
            }
            .setNegativeButton("Close", null)
        val dialog = showStyled(builder)
        dialog.setOnDismissListener {
            try { qrBitmap.recycle() } catch (_: Exception) {}
        }
    }

    private fun verticalChevronDrawable(context: Context, up: Boolean, color: Int, sizeDp: Float = 18f): Drawable {
        val px = AppleUi.dpx(context, sizeDp)
        val stroke = AppleUi.dp(context, 1.95f)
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
                val dx = b.width() * 0.25f
                val dy = b.height() * 0.16f
                path.reset()
                if (up) {
                    path.moveTo(cx - dx, cy + dy)
                    path.lineTo(cx, cy - dy)
                    path.lineTo(cx + dx, cy + dy)
                } else {
                    path.moveTo(cx - dx, cy - dy)
                    path.lineTo(cx, cy + dy)
                    path.lineTo(cx + dx, cy - dy)
                }
                canvas.drawPath(path, p)
            }
            override fun setAlpha(alpha: Int) { p.alpha = alpha }
            override fun setColorFilter(cf: android.graphics.ColorFilter?) { p.colorFilter = cf }
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
        }.apply { setBounds(0, 0, px, px) }
    }

    class FindInPageController(
        private val activity: Activity,
        private val webViewProvider: () -> WebView
    ) {
        private var barView: LinearLayout? = null
        private var queryInput: EditText? = null
        private var countTv: TextView? = null
        private var prevBtn: FrameLayout? = null
        private var nextBtn: FrameLayout? = null
        private var closeBtn: FrameLayout? = null
        private var lastQuery = ""

        val isOpen: Boolean
            get() = barView?.visibility == View.VISIBLE

        fun ensureAttached(parent: ViewGroup): LinearLayout {
            barView?.let { return it }
            val dp = activity.resources.displayMetrics.density
            val minTouch = (48 * dp).roundToInt()
            val ap = AppleDesignTokens.palette(activity, "dark", true)

            val bar = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                visibility = View.GONE
                minimumHeight = (56 * dp).roundToInt()
                setPadding((12 * dp).toInt(), (4 * dp).toInt(), (6 * dp).toInt(), (4 * dp).toInt())
                setBackgroundColor(ap.surfaceElevated)
            }

            val input = EditText(activity).apply {
                hint = "Find in page"
                setSingleLine(true)
                AppleType.apply(this, AppleType.Role.BODY)
                imeOptions = EditorInfo.IME_ACTION_SEARCH
                setTextColor(ap.textPrimary)
                setHintTextColor(ap.textTertiary)
                setBackgroundColor(Color.TRANSPARENT)
                minimumHeight = minTouch
                setPadding((8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        val q = s?.toString() ?: ""
                        lastQuery = q
                        val wv = webViewProvider()
                        if (q.isEmpty()) {
                            wv.clearMatches()
                            countTv?.text = ""
                        } else {
                            wv.findAllAsync(q)
                        }
                    }
                })
                setOnEditorActionListener { v, actionId, event ->
                    if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                        (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
                    ) {
                        if (lastQuery.isNotEmpty()) {
                            AppleMotion.hapticSelection(v)
                            webViewProvider().findNext(true)
                        } else {
                            AppleMotion.hapticReject(v)
                        }
                        true
                    } else false
                }
            }
            queryInput = input
            bar.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val counter = TextView(activity).apply {
                text = ""
                AppleType.apply(this, AppleType.Role.MONO_STAT)
                textSize = 12f
                setTextColor(ap.textSecondary)
                setPadding((6 * dp).toInt(), 0, (6 * dp).toInt(), 0)
            }
            countTv = counter
            bar.addView(counter)

            val prev = AppleUi.createCircleIconButton(
                context = activity,
                palette = ap,
                icon = verticalChevronDrawable(activity, up = true, Color.WHITE, 18f),
                contentDescription = "Previous match",
                sizeDp = 48f,
                filled = false
            ) {
                if (lastQuery.isNotEmpty()) webViewProvider().findNext(false)
            }
            prevBtn = prev

            val next = AppleUi.createCircleIconButton(
                context = activity,
                palette = ap,
                icon = verticalChevronDrawable(activity, up = false, Color.WHITE, 18f),
                contentDescription = "Next match",
                sizeDp = 48f,
                filled = false
            ) {
                if (lastQuery.isNotEmpty()) webViewProvider().findNext(true)
            }
            nextBtn = next

            val close = AppleUi.createCircleIconButton(
                context = activity,
                palette = ap,
                icon = AppleUi.closeIconDrawable(activity, Color.WHITE, 17f),
                contentDescription = "Close find bar",
                sizeDp = 48f,
                filled = false
            ) { close() }
            closeBtn = close

            bar.addView(prev)
            bar.addView(next)
            bar.addView(close)

            parent.addView(
                bar,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            barView = bar
            attachFindListener(webViewProvider())
            return bar
        }

        fun attachFindListener(webView: WebView) {
            webView.setFindListener { activeMatchOrdinal, numberOfMatches, _ ->
                countTv?.text = if (lastQuery.isEmpty()) {
                    ""
                } else if (numberOfMatches <= 0) {
                    "0/0"
                } else {
                    "${activeMatchOrdinal + 1}/$numberOfMatches"
                }
            }
        }

        fun applyColors(bg: Int, textCol: Int, dimCol: Int) {
            barView?.setBackgroundColor(bg)
            queryInput?.setTextColor(textCol)
            queryInput?.setHintTextColor(dimCol)
            countTv?.setTextColor(dimCol)
            (prevBtn?.getChildAt(0) as? ImageView)?.setImageDrawable(verticalChevronDrawable(activity, true, textCol, 18f))
            (nextBtn?.getChildAt(0) as? ImageView)?.setImageDrawable(verticalChevronDrawable(activity, false, textCol, 18f))
            (closeBtn?.getChildAt(0) as? ImageView)?.setImageDrawable(AppleUi.closeIconDrawable(activity, textCol, 17f))
        }

        fun open(parent: ViewGroup, bg: Int, textCol: Int, dimCol: Int) {
            val bar = ensureAttached(parent)
            applyColors(bg, textCol, dimCol)
            bar.visibility = View.VISIBLE
            if (!AppleMotion.isReducedMotion(activity)) {
                bar.alpha = 0f
                AppleMotion.springAlpha(bar, 1f, AppleMotion.SpringSpec.SNAPPY)
            }
            queryInput?.requestFocus()
            val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            queryInput?.post { imm?.showSoftInput(queryInput, InputMethodManager.SHOW_IMPLICIT) }
            if (lastQuery.isNotEmpty()) {
                webViewProvider().findAllAsync(lastQuery)
            }
        }

        fun close() {
            val bar = barView ?: return
            bar.visibility = View.GONE
            lastQuery = ""
            queryInput?.setText("")
            countTv?.text = ""
            try { webViewProvider().clearMatches() } catch (_: Exception) {}
            val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(bar.windowToken, 0)
        }
    }

    class ReaderAndTtsController(
        private val activity: Activity,
        private val prefs: SharedPreferences
    ) {
        private enum class PaperTheme(val label: String, val bg: Int, val text: Int, val sub: Int, val accent: Int) {
            DARK("Dark", Color.parseColor("#0D0E12"), Color.parseColor("#F5F5F7"), Color.parseColor("#A1A1AA"), Color.parseColor("#0A84FF")),
            SEPIA("Sepia", Color.parseColor("#F6EFE2"), Color.parseColor("#35281A"), Color.parseColor("#735E45"), Color.parseColor("#007AFF")),
            LIGHT("Light", Color.parseColor("#FAFAFC"), Color.parseColor("#1C1C1E"), Color.parseColor("#6E6E75"), Color.parseColor("#007AFF"))
        }

        private var overlayRef: FrameLayout? = null
        private var scrollRef: ScrollView? = null
        private var contentColRef: LinearLayout? = null
        private var titleTvRef: TextView? = null
        private var metaTvRef: TextView? = null
        private var closeBtnRef: FrameLayout? = null
        private var barDividerRef: View? = null
        private var listenBtnRef: TextView? = null
        private var ttsSpeedBtnRef: TextView? = null
        private var translateBtnRef: TextView? = null
        private var paragraphViews = mutableListOf<TextView>()
        private var paragraphs = emptyList<String>()
        private var originalTitle: String = ""
        private var originalParagraphs = emptyList<String>()
        private var translatedLang: LanguageSpec? = null
        private var readerTranslateJob: Job? = null
        private val readerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

        private var paperTheme = PaperTheme.values().getOrElse(prefs.getInt("reader_paper", 0)) { PaperTheme.DARK }
        private var fontSizeSp = prefs.getFloat("reader_font_sp", 17.5f).coerceIn(13f, 26f)

        private var tts: TextToSpeech? = null
        private var ttsReady = false
        private var ttsPlaying = false
        private var pendingStartSpeak = false
        private var activeParagraphIdx = 0
        private var ttsSpeed = 1.0f
        private val speedCycle = floatArrayOf(1.0f, 1.25f, 1.5f, 0.85f)

        val isOpen: Boolean
            get() = overlayRef != null

        fun open(
            rootLayout: FrameLayout,
            webView: WebView,
            autoStartTts: Boolean = false
        ) {
            val url = webView.url
            if (url.isNullOrBlank() || url.startsWith("file:///android_asset/")) {
                Toast.makeText(activity, "Open an article or webpage first", Toast.LENGTH_SHORT).show()
                return
            }

            val extractJs = """
                (function(){try{
                    var title = (document.querySelector('meta[property="og:title"]')?.content || document.title || '').trim();
                    var site = (document.querySelector('meta[property="og:site_name"]')?.content || location.hostname || '').trim();
                    var root = document.querySelector('article, [role="main"], main') || document.body;
                    var nodes = root ? root.querySelectorAll('h1,h2,h3,p,li,blockquote') : [];
                    var paras = [];
                    var seen = new Set();
                    for(var i=0;i<nodes.length;i++){
                        var el = nodes[i];
                        if(el.closest && el.closest('nav,header,footer,aside,[role="navigation"],script,style')) continue;
                        var txt = (el.innerText || el.textContent || '').replace(/\s+/g,' ').trim();
                        if(txt.length < 28 && !/^H[1-3]$/i.test(el.tagName)) continue;
                        if(txt.length < 8 || seen.has(txt)) continue;
                        seen.add(txt);
                        paras.push(txt);
                        if(paras.length >= 160) break;
                    }
                    if(paras.length === 0 && document.body){
                        var raw = (document.body.innerText || '').split(/\n+/);
                        for(var j=0;j<raw.length;j++){
                            var line = raw[j].replace(/\s+/g,' ').trim();
                            if(line.length >= 30){ paras.push(line); if(paras.length>=120) break; }
                        }
                    }
                    return JSON.stringify({title:title, site:site, paragraphs:paras});
                }catch(e){return JSON.stringify({title:document.title||'',site:'',paragraphs:[]});}})()
            """.trimIndent()

            webView.evaluateJavascript(extractJs) { raw ->
                try {
                    val jsonStr = JSONObject("{\"v\":$raw}").getString("v")
                    val obj = JSONObject(jsonStr)
                    val title = obj.optString("title").ifBlank { webView.title ?: "Reader View" }
                    val site = obj.optString("site").ifBlank { BrowserPrivacyExtras.extractHostLower(url) }
                    val arr = obj.optJSONArray("paragraphs")
                    val list = ArrayList<String>()
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val p = arr.optString(i).trim()
                            if (p.isNotEmpty()) list.add(p)
                        }
                    }
                    if (list.isEmpty()) {
                        Toast.makeText(activity, "No readable article text found on this page", Toast.LENGTH_SHORT).show()
                        return@evaluateJavascript
                    }
                    showReaderOverlay(rootLayout, title, site, list, autoStartTts)
                } catch (_: Exception) {
                    Toast.makeText(activity, "Could not extract article text", Toast.LENGTH_SHORT).show()
                }
            }
        }

        private fun showReaderOverlay(
            rootLayout: FrameLayout,
            title: String,
            site: String,
            extractedParagraphs: List<String>,
            autoStartTts: Boolean
        ) {
            close()
            originalTitle = title
            originalParagraphs = extractedParagraphs.toList()
            paragraphs = extractedParagraphs
            translatedLang = null
            activeParagraphIdx = 0

            val dp = activity.resources.displayMetrics.density
            val isDark = paperTheme == PaperTheme.DARK
            val ap = AppleDesignTokens.palette(activity, if (isDark) "dark" else "light", isDark)

            val overlay = FrameLayout(activity).apply {
                isClickable = true
                isFocusable = true
                setBackgroundColor(paperTheme.bg)
            }

            val container = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
            }

            // Top reader & TTS bar (56dp height)
            val topBar = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((8 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
            }

            fun barButton(label: String, desc: String, onClick: (TextView) -> Unit): TextView {
                return TextView(activity).apply {
                    text = label
                    AppleType.apply(this, AppleType.Role.FOOTNOTE, bold = true, tabular = true)
                    gravity = Gravity.CENTER
                    contentDescription = desc
                    isClickable = true
                    isFocusable = true
                    minimumWidth = (48 * dp).roundToInt()
                    minimumHeight = (48 * dp).roundToInt()
                    setPadding((8 * dp).toInt(), 0, (8 * dp).toInt(), 0)
                    setOnClickListener {
                        AppleMotion.hapticTick(this)
                        onClick(this)
                    }
                    AppleMotion.attachFluidPress(this, pressedScale = 0.94f, pressedAlpha = 0.82f)
                }
            }

            val closeBtn = AppleUi.createCircleIconButton(
                context = activity,
                palette = ap,
                icon = AppleUi.closeIconDrawable(activity, paperTheme.text, 17f),
                contentDescription = "Close reader mode",
                sizeDp = 48f,
                filled = false
            ) { close() }
            closeBtnRef = closeBtn

            val fontMinus = barButton("A-", "Decrease text size") {
                fontSizeSp = (fontSizeSp - 1.5f).coerceAtLeast(13f)
                prefs.edit().putFloat("reader_font_sp", fontSizeSp).apply()
                applyReaderStyling()
            }
            val fontPlus = barButton("A+", "Increase text size") {
                fontSizeSp = (fontSizeSp + 1.5f).coerceAtMost(26f)
                prefs.edit().putFloat("reader_font_sp", fontSizeSp).apply()
                applyReaderStyling()
            }
            val themeBtn = barButton(paperTheme.label, "Switch reader paper theme") { btn ->
                val next = (paperTheme.ordinal + 1) % PaperTheme.values().size
                paperTheme = PaperTheme.values()[next]
                prefs.edit().putInt("reader_paper", next).apply()
                btn.text = paperTheme.label
                applyReaderStyling()
            }
            val listenBtn = barButton("Listen", "Read page aloud") {
                if (ttsPlaying) stopSpeaking() else startSpeaking(activeParagraphIdx)
            }
            listenBtnRef = listenBtn

            val speedBtn = barButton("1.0x", "Reading speed") { btn ->
                val idx = speedCycle.indexOfFirst { it == ttsSpeed }.let { if (it < 0) 0 else (it + 1) % speedCycle.size }
                ttsSpeed = speedCycle[idx]
                btn.text = "${ttsSpeed}x"
                try { tts?.setSpeechRate(ttsSpeed) } catch (_: Exception) {}
                if (ttsPlaying) startSpeaking(activeParagraphIdx)
            }
            ttsSpeedBtnRef = speedBtn

            val translateBtn = barButton("Translate", "Translate reader article") {
                openReaderTranslateDialog()
            }
            translateBtnRef = translateBtn

            topBar.addView(closeBtn)
            topBar.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
            topBar.addView(fontMinus)
            topBar.addView(fontPlus)
            topBar.addView(themeBtn)
            topBar.addView(translateBtn)
            topBar.addView(speedBtn)
            topBar.addView(listenBtn)
            container.addView(topBar)

            val barDivider = View(activity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    (0.75f * dp).roundToInt().coerceAtLeast(1)
                )
                setBackgroundColor(Color.argb(42, 128, 128, 128))
            }
            barDividerRef = barDivider
            container.addView(barDivider)

            val scroll = ScrollView(activity).apply {
                isVerticalScrollBarEnabled = true
            }
            scrollRef = scroll
            val colWrapper = FrameLayout(activity)
            val col = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((22 * dp).toInt(), (18 * dp).toInt(), (22 * dp).toInt(), (42 * dp).toInt())
            }
            contentColRef = col

            val metaTv = TextView(activity).apply {
                text = site.uppercase(Locale.US)
                AppleType.apply(this, AppleType.Role.CAPTION_1, bold = true)
                letterSpacing = 0.08f
            }
            metaTvRef = metaTv
            col.addView(metaTv)

            val titleTv = TextView(activity).apply {
                text = title
                typeface = AppleType.display(activity, bold = true)
                textSize = fontSizeSp + 6f
                letterSpacing = -0.018f
                setLineSpacing(0f, 1.22f)
                setPadding(0, (8 * dp).toInt(), 0, (18 * dp).toInt())
            }
            titleTvRef = titleTv
            col.addView(titleTv)

            paragraphViews.clear()
            paragraphs.forEachIndexed { idx, para ->
                val pTv = TextView(activity).apply {
                    text = para
                    typeface = AppleType.body(activity)
                    textSize = fontSizeSp
                    setLineSpacing(0f, 1.50f)
                    setPadding(0, (6 * dp).toInt(), 0, (14 * dp).toInt())
                    setOnClickListener {
                        AppleMotion.hapticSelection(this)
                        activeParagraphIdx = idx
                        if (ttsPlaying) startSpeaking(idx)
                    }
                }
                paragraphViews.add(pTv)
                col.addView(pTv)
            }

            val maxMeasurePx = (640f * dp).roundToInt()
            val colW = minOf(activity.resources.displayMetrics.widthPixels, maxMeasurePx)
            colWrapper.addView(col, FrameLayout.LayoutParams(colW, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
            scroll.addView(colWrapper)
            container.addView(
                scroll,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            )
            overlay.addView(
                container,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            overlayRef = overlay
            rootLayout.addView(
                overlay,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            applyReaderStyling()

            if (!AppleMotion.isReducedMotion(activity)) {
                overlay.alpha = 0f
                AppleMotion.springAlpha(overlay, 1f, AppleMotion.SpringSpec.SNAPPY)
            }

            if (autoStartTts) {
                startSpeaking(0)
            }
        }

        private fun applyReaderStyling() {
            val ov = overlayRef ?: return
            ov.setBackgroundColor(paperTheme.bg)
            titleTvRef?.apply {
                setTextColor(paperTheme.text)
                textSize = fontSizeSp + 6f
            }
            metaTvRef?.setTextColor(paperTheme.sub)
            (closeBtnRef?.getChildAt(0) as? ImageView)?.setImageDrawable(
                AppleUi.closeIconDrawable(activity, paperTheme.text, 17f)
            )

            val parentContainer = ov.getChildAt(0) as? LinearLayout
            val topBar = parentContainer?.getChildAt(0) as? LinearLayout
            if (topBar != null) {
                for (i in 0 until topBar.childCount) {
                    val v = topBar.getChildAt(i)
                    if (v is TextView) {
                        v.setTextColor(if (v === listenBtnRef) paperTheme.accent else paperTheme.text)
                    }
                }
            }

            paragraphViews.forEachIndexed { idx, tv ->
                tv.textSize = fontSizeSp
                if (ttsPlaying && idx == activeParagraphIdx) {
                    tv.setTextColor(paperTheme.accent)
                } else {
                    tv.setTextColor(paperTheme.text)
                }
            }
        }

        private fun startSpeaking(startIndex: Int) {
            if (paragraphs.isEmpty()) return
            activeParagraphIdx = startIndex.coerceIn(0, paragraphs.lastIndex)
            pendingStartSpeak = true
            ttsPlaying = true
            listenBtnRef?.text = "Stop"
            applyReaderStyling()

            val engine = tts
            if (engine != null && ttsReady) {
                pendingStartSpeak = false
                speakIndex(engine, activeParagraphIdx)
                return
            }

            if (engine == null) {
                tts = TextToSpeech(activity.applicationContext) { status ->
                    activity.runOnUiThread {
                        if (status == TextToSpeech.SUCCESS) {
                            ttsReady = true
                            try {
                                tts?.language = Locale.getDefault()
                                tts?.setSpeechRate(ttsSpeed)
                            } catch (_: Exception) {}
                            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                                override fun onStart(utteranceId: String?) {
                                    val idx = utteranceId?.removePrefix("p_")?.toIntOrNull() ?: return
                                    activity.runOnUiThread {
                                        activeParagraphIdx = idx
                                        applyReaderStyling()
                                        scrollToParagraph(idx)
                                    }
                                }

                                override fun onDone(utteranceId: String?) {
                                    val idx = utteranceId?.removePrefix("p_")?.toIntOrNull() ?: return
                                    activity.runOnUiThread {
                                        if (!ttsPlaying) return@runOnUiThread
                                        val next = idx + 1
                                        if (next < paragraphs.size) {
                                            tts?.let { speakIndex(it, next) }
                                        } else {
                                            stopSpeaking()
                                        }
                                    }
                                }

                                @Deprecated("Deprecated in Java")
                                override fun onError(utteranceId: String?) {
                                    activity.runOnUiThread { stopSpeaking() }
                                }
                            })
                            if (pendingStartSpeak && ttsPlaying) {
                                pendingStartSpeak = false
                                tts?.let { speakIndex(it, activeParagraphIdx) }
                            }
                        } else {
                            ttsReady = false
                            stopSpeaking()
                            Toast.makeText(activity, "Text-to-Speech unavailable on this device", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }

        private fun speakIndex(engine: TextToSpeech, idx: Int) {
            if (idx !in paragraphs.indices) {
                stopSpeaking()
                return
            }
            activeParagraphIdx = idx
            applyReaderStyling()
            try {
                engine.setSpeechRate(ttsSpeed)
                val params = Bundle()
                engine.speak(paragraphs[idx], TextToSpeech.QUEUE_FLUSH, params, "p_$idx")
            } catch (_: Exception) {
                stopSpeaking()
            }
        }

        private fun scrollToParagraph(idx: Int) {
            val tv = paragraphViews.getOrNull(idx) ?: return
            val sv = scrollRef ?: return
            sv.post {
                try {
                    sv.smoothScrollTo(0, (tv.top - 40).coerceAtLeast(0))
                } catch (_: Exception) {}
            }
        }

        fun stopSpeaking() {
            pendingStartSpeak = false
            ttsPlaying = false
            listenBtnRef?.text = "Listen"
            try { tts?.stop() } catch (_: Exception) {}
            applyReaderStyling()
        }

        private fun openReaderTranslateDialog() {
            val colors = SplitLinkPreviewController.PreviewThemeColors(
                bg = paperTheme.bg,
                surface = if (paperTheme == PaperTheme.DARK) Color.parseColor("#161B22") else paperTheme.bg,
                line = Color.argb(60, 128, 128, 128),
                text = paperTheme.text,
                dim = paperTheme.sub,
                accent = paperTheme.accent
            )
            val dlgTheme = if (paperTheme == PaperTheme.DARK) {
                android.R.style.Theme_DeviceDefault_Dialog_Alert
            } else {
                android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
            }
            ArticleTranslateController.showLanguagePickerDialog(
                activity = activity,
                activeLanguage = translatedLang,
                dialogThemeRes = dlgTheme,
                colors = colors,
                showStyledDialog = { b -> b.show() },
                onRestoreOriginal = {
                    readerTranslateJob?.cancel()
                    translatedLang = null
                    translateBtnRef?.text = "Translate"
                    paragraphs = originalParagraphs
                    titleTvRef?.text = originalTitle
                    paragraphViews.forEachIndexed { idx, tv ->
                        tv.text = originalParagraphs.getOrElse(idx) { "" }
                    }
                    try { tts?.language = Locale.getDefault() } catch (_: Exception) {}
                },
                onLanguageSelected = { targetLang ->
                    translateReaderContent(targetLang)
                }
            )
        }

        private fun translateReaderContent(targetLang: LanguageSpec) {
            if (originalParagraphs.isEmpty()) return
            readerTranslateJob?.cancel()
            translateBtnRef?.text = "..."
            val allInputs = listOf(originalTitle) + originalParagraphs
            readerTranslateJob = readerScope.launch {
                val res = ArticleTranslator.translateParagraphs(allInputs, targetLang.code)
                if (overlayRef == null || activity.isFinishing) return@launch
                res.onSuccess { outcome ->
                    translatedLang = targetLang
                    translateBtnRef?.text = targetLang.code.uppercase(Locale.US)
                    val newTitle = outcome.translatedTexts.firstOrNull()?.takeIf { it.isNotBlank() } ?: originalTitle
                    val newParas = outcome.translatedTexts.drop(1)
                    titleTvRef?.text = newTitle
                    paragraphs = originalParagraphs.mapIndexed { idx, orig ->
                        newParas.getOrElse(idx) { orig }
                    }
                    paragraphViews.forEachIndexed { idx, tv ->
                        tv.text = paragraphs.getOrElse(idx) { "" }
                    }
                    try {
                        tts?.language = Locale.forLanguageTag(targetLang.code)
                    } catch (_: Exception) {}
                    Toast.makeText(activity, "Reader translated to ${targetLang.name}", Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    translateBtnRef?.text = translatedLang?.code?.uppercase(Locale.US) ?: "Translate"
                    Toast.makeText(
                        activity,
                        err.message ?: "Translation failed",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        fun close() {
            readerTranslateJob?.cancel()
            stopSpeaking()
            val ov = overlayRef ?: return
            overlayRef = null
            (ov.parent as? ViewGroup)?.removeView(ov)
            paragraphViews.clear()
        }

        fun destroy() {
            close()
            try { readerScope.cancel() } catch (_: Exception) {}
            try { tts?.shutdown() } catch (_: Exception) {}
            tts = null
            ttsReady = false
        }
    }

    data class PullMoveResult(
        val active: Boolean,
        val fraction: Float,
        val justReachedReady: Boolean
    )

    /**
     * Guards pull-to-refresh against triggering during normal scrolling:
     * - Touch MUST start at the very top (never arms mid-scroll when reaching top).
     * - Multi-touch, diagonal/horizontal swipes, scrolled DOM containers, and ACTION_CANCEL abort.
     * - Requires passing an activation deadzone (~36dp) plus a firm hard-pull distance (~180-240dp).
     */
    class PullToRefreshGestureState {
        var gestureId: Long = 0L
            private set
        var eligible: Boolean = false
            private set
        var isDraggingDown: Boolean = false
            private set

        private var startX = 0f
        private var startY = 0f
        private var crossedTrigger = false

        fun onDown(rawX: Float, rawY: Float, canArmAtTop: Boolean): Long {
            gestureId++
            startX = rawX
            startY = rawY
            eligible = canArmAtTop
            isDraggingDown = false
            crossedTrigger = false
            return gestureId
        }

        fun disqualifyIfSameGesture(id: Long) {
            if (id == gestureId) {
                eligible = false
                isDraggingDown = false
                crossedTrigger = false
            }
        }

        fun onMultiTouch() {
            eligible = false
            isDraggingDown = false
            crossedTrigger = false
        }

        fun computeArmDistance(touchSlop: Int, density: Float): Float {
            return maxOf(touchSlop * 2.5f, 36f * density)
        }

        fun computeTriggerDistance(density: Float, containerHeightPx: Int): Float {
            val base = 180f * density
            val proportional = if (containerHeightPx > 0) containerHeightPx * 0.24f else base
            return maxOf(base, proportional).coerceAtMost(240f * density)
        }

        fun onMove(
            rawX: Float,
            rawY: Float,
            viewAtTop: Boolean,
            touchSlop: Int,
            density: Float,
            containerHeightPx: Int
        ): PullMoveResult {
            if (!eligible) {
                return PullMoveResult(active = false, fraction = 0f, justReachedReady = false)
            }
            if (!viewAtTop) {
                eligible = false
                isDraggingDown = false
                crossedTrigger = false
                return PullMoveResult(active = false, fraction = 0f, justReachedReady = false)
            }

            val dy = rawY - startY
            val dx = kotlin.math.abs(rawX - startX)
            val armDistance = computeArmDistance(touchSlop, density)

            if (dx > maxOf(touchSlop.toFloat(), 16f * density) && (dy <= 0f || dx > dy * 0.6f)) {
                eligible = false
                isDraggingDown = false
                crossedTrigger = false
                return PullMoveResult(active = false, fraction = 0f, justReachedReady = false)
            }

            if (dy <= armDistance) {
                isDraggingDown = false
                crossedTrigger = false
                return PullMoveResult(active = false, fraction = 0f, justReachedReady = false)
            }

            if (dy <= dx * 1.8f) {
                isDraggingDown = false
                crossedTrigger = false
                return PullMoveResult(active = false, fraction = 0f, justReachedReady = false)
            }

            isDraggingDown = true
            val triggerDistance = computeTriggerDistance(density, containerHeightPx)
            val fraction = ((dy - armDistance) / triggerDistance).coerceIn(0f, 1f)
            val justReady = fraction >= 1f && !crossedTrigger
            crossedTrigger = fraction >= 1f
            return PullMoveResult(active = true, fraction = fraction, justReachedReady = justReady)
        }

        fun onUp(
            rawX: Float,
            rawY: Float,
            viewAtTop: Boolean,
            touchSlop: Int,
            density: Float,
            containerHeightPx: Int
        ): Boolean {
            val dy = rawY - startY
            val dx = kotlin.math.abs(rawX - startX)
            val armDistance = computeArmDistance(touchSlop, density)
            val triggerDistance = computeTriggerDistance(density, containerHeightPx)
            val shouldTrigger = eligible &&
                isDraggingDown &&
                viewAtTop &&
                (dy - armDistance) >= triggerDistance &&
                dy > dx * 1.8f

            eligible = false
            isDraggingDown = false
            crossedTrigger = false
            return shouldTrigger
        }

        fun onCancel() {
            eligible = false
            isDraggingDown = false
            crossedTrigger = false
        }
    }
}
