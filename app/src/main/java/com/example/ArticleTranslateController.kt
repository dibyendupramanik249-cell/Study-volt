package com.example

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * Detects article pages in the browser WebView, surfaces a sleek floating "Translate" option,
 * lets the user pick or type ANY language, and translates article blocks in-place (with instant
 * restore to Original). Also shares the language picker dialog with Reader Mode.
 */
class ArticleTranslateController(
    private val activity: Activity,
    private val rootLayoutProvider: () -> FrameLayout,
    private val webViewProvider: () -> WebView,
    private val themeModeProvider: () -> String,
    private val colorsProvider: () -> SplitLinkPreviewController.PreviewThemeColors,
    private val dialogThemeProvider: () -> Int,
    private val showStyledDialog: (AlertDialog.Builder) -> AlertDialog,
    private val onLoadUrl: (String) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var translateJob: Job? = null

    private var pillContainer: LinearLayout? = null
    private var translateIconIv: ImageView? = null
    private var translateActionBtn: TextView? = null
    private var dismissPillBtn: FrameLayout? = null

    private var currentArticleUrl: String? = null
    private var activeTranslatedLang: LanguageSpec? = null
    private var isTranslating: Boolean = false
    private val dismissedUrls = HashSet<String>()
    private var lastDetectedUrl: String? = null

    fun onPageStartedOrNavigated(url: String?) {
        if (url != currentArticleUrl) {
            translateJob?.cancel()
            isTranslating = false
            activeTranslatedLang = null
            currentArticleUrl = url
            hidePill()
        }
    }

    fun checkAndOfferIfArticle(webView: WebView, url: String?) {
        if (!ArticleAndLinkHelper.isEligibleArticlePageUrl(url)) {
            hidePill()
            return
        }
        val cleanUrl = url ?: return
        if (dismissedUrls.contains(cleanUrl)) return
        lastDetectedUrl = cleanUrl

        val detectJs = """
            (function(){try{
                var u = location.href || '';
                if (!/^https?:/i.test(u)) return JSON.stringify({ok:false});
                var ogType = (document.querySelector('meta[property="og:type"]')?.content || '').toLowerCase();
                var hasArticleEl = !!document.querySelector('article');
                var root = document.querySelector('article, [role="main"], main') || document.body;
                if (!root) return JSON.stringify({ok:false});
                var nodes = root.querySelectorAll('p, li, blockquote, h1, h2, h3');
                var blockCount = 0;
                var wordCount = 0;
                for (var i = 0; i < nodes.length; i++) {
                    var el = nodes[i];
                    if (el.closest && el.closest('nav,header,footer,aside,[role="navigation"],script,style')) continue;
                    var txt = (el.innerText || '').replace(/\s+/g, ' ').trim();
                    if (txt.length >= 45 || (/^H[1-3]$/i.test(el.tagName) && txt.length >= 16)) {
                        blockCount++;
                        wordCount += txt.split(/\s+/).length;
                    }
                    if (blockCount >= 40) break;
                }
                var isArt = (hasArticleEl && wordCount >= 55 && blockCount >= 2)
                    || (ogType === 'article' && wordCount >= 50)
                    || (blockCount >= 3 && wordCount >= 110);
                return JSON.stringify({ok: isArt, words: wordCount, blocks: blockCount});
            }catch(e){return JSON.stringify({ok:false});}})()
        """.trimIndent()

        try {
            webView.evaluateJavascript(detectJs) { raw ->
                if (activity.isFinishing || webView.url != cleanUrl) return@evaluateJavascript
                val isArt = try {
                    val unwrapped = JSONObject("{\"v\":$raw}").getString("v")
                    JSONObject(unwrapped).optBoolean("ok", false)
                } catch (_: Exception) {
                    false
                }
                if (isArt && !dismissedUrls.contains(cleanUrl)) {
                    currentArticleUrl = cleanUrl
                    showPill()
                } else {
                    hidePill()
                }
            }
        } catch (_: Exception) {
            hidePill()
        }
    }

    private fun currentApplePalette(): ApplePalette {
        val mode = themeModeProvider()
        val c = colorsProvider()
        val isDark = Color.luminance(c.bg) < 0.42f || GlassUiHelper.isSuperGlass(mode) || mode == "glass"
        return AppleDesignTokens.palette(activity, mode, isDark)
    }

    private fun showPill() {
        val root = rootLayoutProvider()
        val dp = activity.resources.displayMetrics.density
        val ap = currentApplePalette()

        if (pillContainer == null) {
            val container = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                elevation = 10f * dp
                minimumHeight = (48 * dp).roundToInt()
                tag = "article_translate_pill"
            }

            val actionRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = (48 * dp).roundToInt()
                setPadding((14 * dp).roundToInt(), 0, (8 * dp).roundToInt(), 0)
                isClickable = true
                isFocusable = true
                contentDescription = "Translate article to any language"
                tag = "article_translate_button"
                setOnClickListener {
                    AppleMotion.hapticTick(this)
                    openPageLanguagePicker()
                }
                AppleMotion.attachFluidPress(this, pressedScale = 0.96f, pressedAlpha = 0.86f)
            }

            val iconIv = ImageView(activity).apply {
                layoutParams = LinearLayout.LayoutParams((17 * dp).roundToInt(), (17 * dp).roundToInt()).apply {
                    marginEnd = (7 * dp).roundToInt()
                }
                contentDescription = null
            }
            val actionBtn = TextView(activity).apply {
                text = "Translate"
                AppleType.apply(this, AppleType.Role.FOOTNOTE, bold = true)
                gravity = Gravity.CENTER_VERTICAL
            }
            actionRow.addView(iconIv)
            actionRow.addView(actionBtn)

            val closeBtn = AppleUi.createCircleIconButton(
                context = activity,
                palette = ap,
                icon = AppleUi.closeIconDrawable(activity, ap.textSecondary, 14f),
                contentDescription = "Dismiss translate option",
                sizeDp = 48f,
                filled = false
            ) {
                currentArticleUrl?.let { dismissedUrls.add(it) }
                hidePill()
            }.apply {
                tag = "article_translate_dismiss"
            }

            container.addView(actionRow)
            container.addView(closeBtn)

            val lp = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            ).apply {
                rightMargin = (14 * dp).roundToInt()
                bottomMargin = (20 * dp).roundToInt()
            }
            root.addView(container, lp)

            pillContainer = container
            translateIconIv = iconIv
            translateActionBtn = actionBtn
            dismissPillBtn = closeBtn
        }

        val container = pillContainer ?: return
        val wasHidden = container.visibility != View.VISIBLE
        container.visibility = View.VISIBLE
        updatePillUi()

        if (wasHidden && !AppleMotion.isReducedMotion(activity)) {
            container.alpha = 0f
            container.translationY = 18f * dp
            AppleMotion.springAlpha(container, 1f, AppleMotion.SpringSpec.SNAPPY)
            AppleMotion.springTranslationY(container, 0f, AppleMotion.SpringSpec.CRITICALLY_DAMPED)
        }
    }

    fun hidePill() {
        pillContainer?.visibility = View.GONE
    }

    fun applyTheme() {
        updatePillUi()
    }

    private fun updatePillUi() {
        val container = pillContainer ?: return
        val dp = activity.resources.displayMetrics.density
        val ap = currentApplePalette()
        val superGlass = GlassUiHelper.isSuperGlass(themeModeProvider())
        val isActive = activeTranslatedLang != null

        container.background = if (superGlass) {
            GlassUiHelper.createCrystalPillDrawable(
                density = dp,
                cornerRadiusDp = 24f,
                selected = isActive
            )
        } else {
            AppleUi.roundedDrawable(
                context = activity,
                fillColor = ap.surfaceElevated,
                cornerRadiusDp = 24f,
                strokeColor = if (isActive) ap.accent else ap.hairline,
                strokeDp = if (isActive) 1.2f else 0.85f
            )
        }

        val tint = if (isActive) ap.accent else ap.textPrimary
        translateIconIv?.setImageDrawable(
            AppleUi.symbolDrawable(
                activity,
                if (isActive) "translate" else "translate",
                tint,
                17f
            )
        )
        translateActionBtn?.apply {
            setTextColor(tint)
            text = when {
                isTranslating -> "Translating..."
                activeTranslatedLang != null -> activeTranslatedLang!!.name
                else -> "Translate"
            }
        }
        (dismissPillBtn?.getChildAt(0) as? ImageView)?.setImageDrawable(
            AppleUi.closeIconDrawable(activity, ap.textSecondary, 14f)
        )
    }

    fun openPageLanguagePicker() {
        val wv = webViewProvider()
        val pageUrl = wv.url
        if (!ArticleAndLinkHelper.isEligibleArticlePageUrl(pageUrl)) {
            Toast.makeText(activity, "Open an article webpage first", Toast.LENGTH_SHORT).show()
            return
        }
        showLanguagePickerDialog(
            activity = activity,
            activeLanguage = activeTranslatedLang,
            dialogThemeRes = dialogThemeProvider(),
            colors = colorsProvider(),
            showStyledDialog = showStyledDialog,
            onRestoreOriginal = { restoreOriginalPage(wv) },
            onOpenGoogleTranslatePage = pageUrl?.let { u ->
                { lang ->
                    onLoadUrl(ArticleAndLinkHelper.buildGoogleTranslatePageUrl(u, lang.code))
                }
            },
            onLanguageSelected = { lang ->
                translateCurrentPage(wv, lang)
            }
        )
    }

    private fun restoreOriginalPage(webView: WebView) {
        translateJob?.cancel()
        isTranslating = false
        activeTranslatedLang = null
        updatePillUi()

        val restoreJs = """
            (function(){try{
                if (!window.__phOrigHtml) return;
                var nodes = document.querySelectorAll('[data-ph-tr-id]');
                for (var i = 0; i < nodes.length; i++) {
                    var id = nodes[i].getAttribute('data-ph-tr-id');
                    if (id && Object.prototype.hasOwnProperty.call(window.__phOrigHtml, id)) {
                        nodes[i].innerHTML = window.__phOrigHtml[id];
                    }
                }
            }catch(e){}})()
        """.trimIndent()
        try { webView.evaluateJavascript(restoreJs, null) } catch (_: Exception) {}
        Toast.makeText(activity, "Restored original article", Toast.LENGTH_SHORT).show()
    }

    private fun translateCurrentPage(webView: WebView, targetLang: LanguageSpec) {
        val pageUrl = webView.url ?: return
        translateJob?.cancel()
        isTranslating = true
        updatePillUi()

        val extractDomJs = """
            (function(){try{
                window.__phOrigHtml = window.__phOrigHtml || {};
                window.__phOrigText = window.__phOrigText || {};
                var existing = document.querySelectorAll('[data-ph-tr-id]');
                var texts = [];
                if (existing.length > 0) {
                    for (var k = 0; k < existing.length; k++) {
                        var eid = existing[k].getAttribute('data-ph-tr-id');
                        var orig = window.__phOrigText[eid];
                        if (typeof orig === 'string' && orig.length > 0) {
                            texts.push({id: eid, text: orig});
                        }
                    }
                    if (texts.length > 0) return JSON.stringify(texts);
                }
                var root = document.querySelector('article, [role="main"], main') || document.body;
                if (!root) return "[]";
                var nodes = root.querySelectorAll('h1,h2,h3,h4,p,li,blockquote,figcaption');
                var counter = 0;
                for (var i = 0; i < nodes.length; i++) {
                    var el = nodes[i];
                    if (el.closest && el.closest('nav,header,footer,aside,[role="navigation"],script,style,pre,code')) continue;
                    if (el.querySelector && el.querySelector('p,li,blockquote,h1,h2,h3,h4')) continue;
                    var txt = (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
                    if (txt.length < 10) continue;
                    if (txt.length < 24 && !/^H[1-4]$/i.test(el.tagName)) continue;
                    var id = 'ph_' + (++counter);
                    el.setAttribute('data-ph-tr-id', id);
                    window.__phOrigHtml[id] = el.innerHTML;
                    window.__phOrigText[id] = txt;
                    texts.push({id: id, text: txt});
                    if (texts.length >= 100) break;
                }
                return JSON.stringify(texts);
            }catch(e){return "[]";}})()
        """.trimIndent()

        webView.evaluateJavascript(extractDomJs) { raw ->
            val items = ArrayList<Pair<String, String>>()
            try {
                val jsonStr = JSONObject("{\"v\":$raw}").getString("v")
                val arr = JSONArray(jsonStr)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    val txt = obj.optString("text")
                    if (id.isNotBlank() && txt.isNotBlank()) {
                        items.add(id to txt)
                    }
                }
            } catch (_: Exception) {}

            if (items.isEmpty()) {
                isTranslating = false
                updatePillUi()
                Toast.makeText(activity, "No translatable article text found", Toast.LENGTH_SHORT).show()
                return@evaluateJavascript
            }

            translateJob = scope.launch {
                val res = ArticleTranslator.translateParagraphs(
                    paragraphs = items.map { it.second },
                    targetLangCode = targetLang.code
                )
                isTranslating = false
                if (activity.isFinishing || webView.url != pageUrl) {
                    updatePillUi()
                    return@launch
                }
                res.onSuccess { outcome ->
                    activeTranslatedLang = targetLang
                    updatePillUi()

                    val payload = JSONArray()
                    items.forEachIndexed { idx, (id, orig) ->
                        val translated = outcome.translatedTexts.getOrElse(idx) { orig }
                        payload.put(JSONObject().apply {
                            put("id", id)
                            put("text", translated)
                        })
                    }
                    val applyJs = """
                        (function(arr){try{
                            for (var i = 0; i < arr.length; i++) {
                                var item = arr[i];
                                var el = document.querySelector('[data-ph-tr-id="' + item.id + '"]');
                                if (el) el.innerText = item.text;
                            }
                        }catch(e){}})(${payload})
                    """.trimIndent()
                    try { webView.evaluateJavascript(applyJs, null) } catch (_: Exception) {}
                    Toast.makeText(activity, "Translated to ${targetLang.name}", Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    updatePillUi()
                    Toast.makeText(
                        activity,
                        err.message ?: "Translation failed. Check your connection.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    fun destroy() {
        try { translateJob?.cancel() } catch (_: Exception) {}
        try { scope.cancel() } catch (_: Exception) {}
        pillContainer?.let { (it.parent as? ViewGroup)?.removeView(it) }
        pillContainer = null
        translateIconIv = null
        translateActionBtn = null
        dismissPillBtn = null
    }

    companion object {
        /**
         * Shared "Translate to Any Language" picker dialog used by both WebView page translation
         * and Reader Mode. Supports searching 60+ curated languages OR typing any language name / ISO code.
         */
        fun showLanguagePickerDialog(
            activity: Activity,
            activeLanguage: LanguageSpec?,
            dialogThemeRes: Int,
            colors: SplitLinkPreviewController.PreviewThemeColors,
            showStyledDialog: (AlertDialog.Builder) -> AlertDialog,
            onRestoreOriginal: () -> Unit,
            onOpenGoogleTranslatePage: ((LanguageSpec) -> Unit)? = null,
            onLanguageSelected: (LanguageSpec) -> Unit
        ) {
            val dp = activity.resources.displayMetrics.density
            val isDark = Color.luminance(colors.bg) < 0.42f
            val ap = AppleDesignTokens.palette(activity, if (isDark) "dark" else "light", isDark)

            val root = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((18 * dp).roundToInt(), (12 * dp).roundToInt(), (18 * dp).roundToInt(), (6 * dp).roundToInt())
            }

            val inputRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = (48 * dp).roundToInt()
                setPadding((12 * dp).roundToInt(), 0, (12 * dp).roundToInt(), 0)
                background = AppleUi.roundedDrawable(activity, ap.surfaceMuted, 14f, ap.hairline, 0.85f)
            }
            inputRow.addView(
                ImageView(activity).apply {
                    setImageDrawable(AppleUi.symbolDrawable(activity, "find", ap.textSecondary, 16f))
                    contentDescription = null
                },
                LinearLayout.LayoutParams((18 * dp).roundToInt(), (18 * dp).roundToInt()).apply {
                    marginEnd = (8 * dp).roundToInt()
                }
            )
            val input = EditText(activity).apply {
                hint = "Search or type any language (e.g. Hindi, fr)"
                setSingleLine(true)
                setTextColor(ap.textPrimary)
                setHintTextColor(ap.textTertiary)
                AppleType.apply(this, AppleType.Role.BODY)
                setBackgroundColor(Color.TRANSPARENT)
                minimumHeight = (48 * dp).roundToInt()
                contentDescription = "Search or type any language"
                tag = "translate_language_input"
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            inputRow.addView(input)
            root.addView(
                inputRow,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            )

            val displayed = ArticleAndLinkHelper.POPULAR_LANGUAGES.toMutableList()
            val listView = ListView(activity).apply {
                divider = android.graphics.drawable.ColorDrawable(ap.hairline)
                dividerHeight = (0.75f * dp).roundToInt().coerceAtLeast(1)
                tag = "translate_language_list"
            }

            val adapter = object : ArrayAdapter<LanguageSpec>(activity, android.R.layout.simple_list_item_1, displayed) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val row = (convertView as? LinearLayout) ?: LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = (50 * dp).roundToInt()
                        setPadding((10 * dp).roundToInt(), (10 * dp).roundToInt(), (10 * dp).roundToInt(), (10 * dp).roundToInt())
                        addView(TextView(activity).apply {
                            tag = "lang_label"
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        })
                        addView(TextView(activity).apply {
                            tag = "lang_code"
                            setPadding((8 * dp).roundToInt(), 0, (6 * dp).roundToInt(), 0)
                        })
                        addView(ImageView(activity).apply {
                            tag = "lang_check"
                            layoutParams = LinearLayout.LayoutParams((18 * dp).roundToInt(), (18 * dp).roundToInt())
                        })
                    }
                    val labelTv = row.findViewWithTag<TextView>("lang_label")
                    val codeTv = row.findViewWithTag<TextView>("lang_code")
                    val checkIv = row.findViewWithTag<ImageView>("lang_check")

                    val item = getItem(position)
                    if (item != null) {
                        val isCurrent = activeLanguage?.code.equals(item.code, ignoreCase = true)
                        labelTv.text = buildString {
                            append(item.name)
                            if (item.nativeName != item.name) append(" · ${item.nativeName}")
                        }
                        AppleType.apply(labelTv, AppleType.Role.BODY, bold = isCurrent)
                        labelTv.setTextColor(if (isCurrent) ap.accent else ap.textPrimary)

                        codeTv.text = item.code.uppercase()
                        AppleType.apply(codeTv, AppleType.Role.MONO_STAT)
                        codeTv.setTextColor(ap.textSecondary)

                        if (isCurrent) {
                            checkIv.visibility = View.VISIBLE
                            checkIv.setImageDrawable(AppleUi.checkIconDrawable(activity, ap.accent, 17f))
                        } else {
                            checkIv.visibility = View.GONE
                        }
                    }
                    return row
                }
            }
            listView.adapter = adapter
            root.addView(
                listView,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (290 * dp).roundToInt()).apply {
                    topMargin = (10 * dp).roundToInt()
                }
            )

            input.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    val q = s?.toString().orEmpty()
                    val filtered = ArticleAndLinkHelper.filterLanguages(q).toMutableList()
                    val resolved = ArticleAndLinkHelper.resolveLanguage(q)
                    if (resolved != null && filtered.none { it.code.equals(resolved.code, ignoreCase = true) }) {
                        filtered.add(0, resolved)
                    }
                    displayed.clear()
                    displayed.addAll(filtered)
                    adapter.notifyDataSetChanged()
                }
                override fun afterTextChanged(s: Editable?) {}
            })

            val builder = AlertDialog.Builder(activity, dialogThemeRes)
                .setTitle("Translate Article")
                .setView(root)
                .setPositiveButton("Translate") { _, _ ->
                    val q = input.text?.toString().orEmpty().trim()
                    val target = ArticleAndLinkHelper.resolveLanguage(q)
                        ?: displayed.firstOrNull()
                    if (target != null) {
                        onLanguageSelected(target)
                    } else {
                        Toast.makeText(activity, "Enter a valid language name or code (e.g. Spanish or es)", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("Cancel", null)

            if (activeLanguage != null) {
                builder.setNeutralButton("Show Original") { _, _ ->
                    onRestoreOriginal()
                }
            } else if (onOpenGoogleTranslatePage != null) {
                builder.setNeutralButton("Web Translate") { _, _ ->
                    val q = input.text?.toString().orEmpty().trim()
                    val target = ArticleAndLinkHelper.resolveLanguage(q)
                        ?: displayed.firstOrNull()
                        ?: LanguageSpec("en", "English")
                    onOpenGoogleTranslatePage(target)
                }
            }

            val dlg = showStyledDialog(builder)
            listView.setOnItemClickListener { _, _, position, _ ->
                val chosen = displayed.getOrNull(position) ?: return@setOnItemClickListener
                AppleMotion.hapticSelection(listView)
                dlg.dismiss()
                onLanguageSelected(chosen)
            }
        }
    }
}
