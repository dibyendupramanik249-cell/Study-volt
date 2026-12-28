package com.example

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences
import android.graphics.Color
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import java.io.File
import java.util.Locale

/**
 * Zero-dependency privacy & per-site browser controls built on Android OS / WebView APIs.
 */
object BrowserPrivacyExtras {

    private val EXACT_TRACKING_PARAMS = setOf(
        "fbclid", "gclid", "dclid", "gbraid", "wbraid",
        "msclkid", "yclid", "mc_cid", "mc_eid",
        "igshid", "igsh", "_hsenc", "_hsmi", "mkt_tok",
        "vero_conv", "vero_id", "oly_enc_id", "oly_anon_id",
        "rb_clickid", "s_cid"
    )

    private val SI_SHARE_HOSTS = setOf(
        "youtu.be", "youtube.com", "m.youtube.com", "www.youtube.com",
        "music.youtube.com", "open.spotify.com"
    )

    fun extractHostLower(url: String?): String {
        if (url.isNullOrBlank()) return ""
        val afterScheme = url.substringAfter("://", url)
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val withoutUserInfo = authority.substringAfterLast('@')
        val host = if (withoutUserInfo.startsWith("[")) {
            withoutUserInfo.substringBefore(']') + "]"
        } else {
            withoutUserInfo.substringBefore(':')
        }
        return host.trim().lowercase(Locale.US)
    }

    /**
     * Removes cross-site tracking query parameters while keeping functional parameters and fragments intact.
     */
    fun stripTrackingParams(url: String): String {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return url
        val qIdx = url.indexOf('?')
        if (qIdx < 0) return url

        val hashIdx = url.indexOf('#', qIdx)
        val base = url.substring(0, qIdx)
        val query = if (hashIdx >= 0) url.substring(qIdx + 1, hashIdx) else url.substring(qIdx + 1)
        val fragment = if (hashIdx >= 0) url.substring(hashIdx) else ""
        if (query.isEmpty()) return url

        val host = extractHostLower(url)
        val stripSi = host in SI_SHARE_HOSTS

        val kept = ArrayList<String>()
        var changed = false
        for (part in query.split('&')) {
            if (part.isEmpty()) continue
            val eqIdx = part.indexOf('=')
            val rawKey = if (eqIdx >= 0) part.substring(0, eqIdx) else part
            val key = rawKey.lowercase(Locale.US)
            val isTracker = key.startsWith("utm_") ||
                key in EXACT_TRACKING_PARAMS ||
                (stripSi && key == "si")
            if (isTracker) {
                changed = true
            } else {
                kept.add(part)
            }
        }
        if (!changed) return url
        return if (kept.isEmpty()) {
            base + fragment
        } else {
            base + "?" + kept.joinToString("&") + fragment
        }
    }

    fun isLocalOrPrivateHost(host: String): Boolean {
        val h = host.lowercase(Locale.US).removePrefix("[").removeSuffix("]")
        if (h.isEmpty()) return true
        if (h == "localhost" || h == "127.0.0.1" || h == "::1" || h.endsWith(".local") || h.endsWith(".localhost")) {
            return true
        }
        if (h.startsWith("10.") || h.startsWith("192.168.")) return true
        if (h.startsWith("172.")) {
            val second = h.removePrefix("172.").substringBefore('.').toIntOrNull()
            if (second != null && second in 16..31) return true
        }
        return false
    }

    fun upgradeToHttpsIfNeeded(
        url: String,
        httpsOnlyEnabled: Boolean,
        httpExceptions: Set<String>
    ): String {
        if (!httpsOnlyEnabled || !url.startsWith("http://", ignoreCase = true)) return url
        val host = extractHostLower(url)
        if (isLocalOrPrivateHost(host) || host in httpExceptions) return url
        return "https://" + url.substring(7)
    }

    fun applyThirdPartyCookiePolicy(webView: WebView, blockThirdParty: Boolean) {
        try {
            CookieManager.getInstance().setAcceptThirdPartyCookies(webView, !blockThirdParty)
        } catch (_: Exception) {}
    }

    fun applyWebDarkening(webView: WebView, isDarkTheme: Boolean, forceWebDark: Boolean) {
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(webView.settings, isDarkTheme && forceWebDark)
            }
        } catch (_: Exception) {}
    }

    data class IncognitoPolicy(
        val acceptCookies: Boolean,
        val acceptThirdPartyCookies: Boolean,
        val databaseEnabled: Boolean,
        val saveFormData: Boolean,
        val useNoCache: Boolean,
        val persistHistoryAndFavicons: Boolean
    )

    fun resolveIncognitoPolicy(
        incognitoMode: Boolean,
        blockThirdPartyCookies: Boolean
    ): IncognitoPolicy {
        return if (incognitoMode) {
            IncognitoPolicy(
                acceptCookies = false,
                acceptThirdPartyCookies = false,
                databaseEnabled = false,
                saveFormData = false,
                useNoCache = true,
                persistHistoryAndFavicons = false
            )
        } else {
            IncognitoPolicy(
                acceptCookies = true,
                acceptThirdPartyCookies = !blockThirdPartyCookies,
                databaseEnabled = true,
                saveFormData = true,
                useNoCache = false,
                persistHistoryAndFavicons = true
            )
        }
    }

    fun applyIncognitoWebSettings(
        webView: WebView,
        incognitoMode: Boolean,
        blockThirdPartyCookies: Boolean
    ) {
        val policy = resolveIncognitoPolicy(incognitoMode, blockThirdPartyCookies)
        try {
            val s = webView.settings
            s.databaseEnabled = policy.databaseEnabled
            @Suppress("DEPRECATION")
            s.saveFormData = policy.saveFormData
            s.cacheMode = if (policy.useNoCache) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
        } catch (_: Exception) {}
        try {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(policy.acceptCookies)
            cm.setAcceptThirdPartyCookies(webView, policy.acceptThirdPartyCookies)
        } catch (_: Exception) {}
    }

    fun clearWebStorageAndCookies(webView: WebView?) {
        try {
            webView?.clearHistory()
            webView?.clearFormData()
            webView?.clearCache(true)
        } catch (_: Exception) {}
        try {
            WebStorage.getInstance().deleteAllData()
        } catch (_: Exception) {}
        try {
            val cm = CookieManager.getInstance()
            cm.removeSessionCookies(null)
            cm.removeAllCookies(null)
            cm.flush()
        } catch (_: Exception) {}
    }

    fun purgeIncognitoDiskFiles(appDataDir: File) {
        val webviewDir = File(appDataDir, "app_webview")
        if (!webviewDir.exists()) return
        val exactTargets = setOf(
            "history",
            "history-journal",
            "visited links",
            "cookies",
            "cookies-journal",
            "web data",
            "web data-journal",
            "local storage",
            "session storage",
            "indexeddb",
            "databases",
            "service worker",
            "cache",
            "code cache",
            "gpucache"
        )
        fun walk(dir: File) {
            dir.listFiles()?.forEach { f ->
                val lower = f.name.lowercase(Locale.US)
                if (lower in exactTargets) {
                    runCatching { f.deleteRecursively() }
                } else if (f.isDirectory) {
                    walk(f)
                }
            }
        }
        walk(webviewDir)
    }

    fun buildIncognitoIsolationScript(): String {
        return """
            (function() {
              try {
                if (!window.location || (location.protocol !== 'http:' && location.protocol !== 'https:')) return;
                if (window.__pulseIncognitoActive) return;
                window.__pulseIncognitoActive = true;

                function makeEphemeralStorage() {
                  var store = new Map();
                  return {
                    get length() { return store.size; },
                    key: function(i) {
                      var keys = Array.from(store.keys());
                      return (i >= 0 && i < keys.length) ? keys[i] : null;
                    },
                    getItem: function(k) {
                      var key = String(k);
                      return store.has(key) ? store.get(key) : null;
                    },
                    setItem: function(k, v) { store.set(String(k), String(v)); },
                    removeItem: function(k) { store.delete(String(k)); },
                    clear: function() { store.clear(); }
                  };
                }

                var memLocal = makeEphemeralStorage();
                var memSession = makeEphemeralStorage();
                try {
                  Object.defineProperty(window, 'localStorage', { configurable: true, get: function() { return memLocal; } });
                } catch (_) {}
                try {
                  Object.defineProperty(window, 'sessionStorage', { configurable: true, get: function() { return memSession; } });
                } catch (_) {}

                var memCookies = Object.create(null);
                try {
                  Object.defineProperty(document, 'cookie', {
                    configurable: true,
                    get: function() {
                      var out = [];
                      for (var k in memCookies) {
                        if (Object.prototype.hasOwnProperty.call(memCookies, k)) {
                          out.push(k + '=' + memCookies[k]);
                        }
                      }
                      return out.join('; ');
                    },
                    set: function(raw) {
                      var part = String(raw || '').split(';')[0];
                      var eq = part.indexOf('=');
                      if (eq > 0) {
                        var name = part.slice(0, eq).trim();
                        var val = part.slice(eq + 1).trim();
                        if (/max-age\s*=\s*0/i.test(String(raw))) {
                          delete memCookies[name];
                        } else if (name) {
                          memCookies[name] = val;
                        }
                      }
                    }
                  });
                } catch (_) {}

                try {
                  if (navigator.serviceWorker && navigator.serviceWorker.register) {
                    navigator.serviceWorker.register = function() {
                      return Promise.reject(new DOMException('Service Workers disabled in Incognito Mode', 'SecurityError'));
                    };
                  }
                } catch (_) {}

                try {
                  if (window.caches && window.caches.open) {
                    window.caches.open = function() {
                      return Promise.reject(new DOMException('CacheStorage disabled in Incognito Mode', 'SecurityError'));
                    };
                  }
                } catch (_) {}
              } catch (_) {}
            })();
        """.trimIndent()
    }

    class SitePermissionsStore(private val prefs: SharedPreferences) {
        private companion object {
            const val PREFIX_JS = "site_js_"
            const val PREFIX_POPUPS = "site_pop_"
            const val PREFIX_MEDIA = "site_media_"
        }

        fun isJavaScriptEnabled(host: String): Boolean {
            val h = host.trim().lowercase(Locale.US)
            if (h.isEmpty()) return true
            return prefs.getBoolean(PREFIX_JS + h, true)
        }

        fun setJavaScriptEnabled(host: String, enabled: Boolean) {
            val h = host.trim().lowercase(Locale.US)
            if (h.isEmpty()) return
            prefs.edit().putBoolean(PREFIX_JS + h, enabled).apply()
        }

        fun isPopupsAllowed(host: String): Boolean {
            val h = host.trim().lowercase(Locale.US)
            if (h.isEmpty()) return true
            return prefs.getBoolean(PREFIX_POPUPS + h, true)
        }

        fun setPopupsAllowed(host: String, allowed: Boolean) {
            val h = host.trim().lowercase(Locale.US)
            if (h.isEmpty()) return
            prefs.edit().putBoolean(PREFIX_POPUPS + h, allowed).apply()
        }

        fun isMediaDevicesAllowed(host: String): Boolean {
            val h = host.trim().lowercase(Locale.US)
            if (h.isEmpty()) return true
            return prefs.getBoolean(PREFIX_MEDIA + h, true)
        }

        fun setMediaDevicesAllowed(host: String, allowed: Boolean) {
            val h = host.trim().lowercase(Locale.US)
            if (h.isEmpty()) return
            prefs.edit().putBoolean(PREFIX_MEDIA + h, allowed).apply()
        }

        fun resetHost(host: String) {
            val h = host.trim().lowercase(Locale.US)
            if (h.isEmpty()) return
            prefs.edit()
                .remove(PREFIX_JS + h)
                .remove(PREFIX_POPUPS + h)
                .remove(PREFIX_MEDIA + h)
                .apply()
        }
    }

    fun showSiteControlsDialog(
        activity: Activity,
        url: String?,
        store: SitePermissionsStore,
        httpsOnlyEnabled: Boolean,
        httpExceptions: MutableSet<String>,
        colText: Int,
        colDim: Int,
        colAccent: Int,
        dialogThemeRes: Int,
        showStyled: (AlertDialog.Builder) -> AlertDialog,
        onJavaScriptChanged: (Boolean) -> Unit
    ) {
        val host = extractHostLower(url)
        if (host.isEmpty() || url.isNullOrBlank() || url.startsWith("file://")) {
            android.widget.Toast.makeText(
                activity,
                "Open a website to manage per-site permissions",
                android.widget.Toast.LENGTH_SHORT
            ).show()
            return
        }

        val isDarkUi = androidx.core.graphics.ColorUtils.calculateLuminance(colText) > 0.45
        val palette = AppleDesignTokens.palette(activity, if (isDarkUi) "dark" else "light", isDarkUi)

        val dp = activity.resources.displayMetrics.density
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (12 * dp).toInt(), (20 * dp).toInt(), (8 * dp).toInt())
        }

        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((4 * dp).toInt(), 0, (4 * dp).toInt(), (12 * dp).toInt())
        }
        val hostTv = TextView(activity).apply {
            text = host
            setTextColor(palette.textPrimary)
            AppleType.apply(this, AppleType.Role.HEADLINE, bold = true)
        }
        val isHttps = url.startsWith("https://", ignoreCase = true)
        val badgeColor = if (isHttps) palette.green else palette.orange
        val schemeTv = TextView(activity).apply {
            text = if (isHttps) "Secure HTTPS connection" else "Unencrypted HTTP connection"
            setTextColor(badgeColor)
            AppleType.apply(this, AppleType.Role.CAPTION_1, bold = true)
            setPadding((10 * dp).toInt(), (4 * dp).toInt(), (10 * dp).toInt(), (4 * dp).toInt())
            background = AppleUi.roundedDrawable(
                activity,
                Color.argb(28, Color.red(badgeColor), Color.green(badgeColor), Color.blue(badgeColor)),
                10f
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (6 * dp).toInt()
            }
        }
        headerRow.addView(hostTv)
        headerRow.addView(schemeTv)
        box.addView(headerRow)

        val card = AppleUi.createGroupedCard(activity, palette, 18f)
        var jsChanged = false
        card.addView(
            AppleUi.createToggleRow(
                context = activity,
                palette = palette,
                title = "JavaScript",
                subtitle = "Run scripts and interactive features on this site",
                checked = store.isJavaScriptEnabled(host)
            ) { checked ->
                store.setJavaScriptEnabled(host, checked)
                jsChanged = true
                onJavaScriptChanged(checked)
            }
        )
        card.addView(AppleUi.createSeparator(activity, palette, 16f))
        card.addView(
            AppleUi.createToggleRow(
                context = activity,
                palette = palette,
                title = "Popups & New Tabs",
                subtitle = "Allow links that open new windows",
                checked = store.isPopupsAllowed(host)
            ) { checked ->
                store.setPopupsAllowed(host, checked)
            }
        )
        card.addView(AppleUi.createSeparator(activity, palette, 16f))
        card.addView(
            AppleUi.createToggleRow(
                context = activity,
                palette = palette,
                title = "Camera & Microphone",
                subtitle = "Allow site permission prompts for media devices",
                checked = store.isMediaDevicesAllowed(host)
            ) { checked ->
                store.setMediaDevicesAllowed(host, checked)
            }
        )

        if (httpsOnlyEnabled) {
            card.addView(AppleUi.createSeparator(activity, palette, 16f))
            card.addView(
                AppleUi.createToggleRow(
                    context = activity,
                    palette = palette,
                    title = "Allow HTTP Fallback",
                    subtitle = "Permit unencrypted connections for this domain",
                    checked = host in httpExceptions
                ) { checked ->
                    if (checked) httpExceptions.add(host) else httpExceptions.remove(host)
                }
            )
        }
        box.addView(card)

        val builder = AlertDialog.Builder(activity, dialogThemeRes)
            .setTitle("Site Controls")
            .setView(box)
            .setPositiveButton("Done") { _, _ ->
                if (jsChanged) {
                    android.widget.Toast.makeText(activity, "Reloading with updated site settings", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("Reset Site") { _, _ ->
                store.resetHost(host)
                httpExceptions.remove(host)
                onJavaScriptChanged(true)
            }
        showStyled(builder)
    }
}
