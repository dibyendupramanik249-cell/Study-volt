package com.example

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class LanguageSpec(
    val code: String,
    val name: String,
    val nativeName: String = name
)

data class TranslationOutcome(
    val translatedTexts: List<String>,
    val detectedSourceLang: String? = null
)

/**
 * Pure-Kotlin helpers for:
 * 1. Extracting & normalizing URLs from long-pressed links or plain text containing URLs.
 * 2. Resolving any language name or ISO code to a translation target code.
 * 3. Translating article paragraphs in batches (without Firebase dependency).
 */
object ArticleAndLinkHelper {

    private val EXPLICIT_URL_REGEX = Regex(
        pattern = """(?i)\b((?:https?://|www\.)[^\s<>"{}|\\^`\[\]]+)"""
    )

    private val BARE_DOMAIN_URL_REGEX = Regex(
        pattern = """(?i)(?<![@\w.-])\b((?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+(?:com|org|net|edu|gov|io|co|ai|dev|app|in|uk|us|de|fr|jp|me|info|tv|news|blog|wiki|tech|xyz)(?:/[^\s<>"{}|\\^`\[\]]*)?)"""
    )

    private const val SEGMENT_MARKER_PREFIX = "[[PHSEG_"
    private const val SEGMENT_MARKER_SUFFIX = "]]"

    val POPULAR_LANGUAGES: List<LanguageSpec> = listOf(
        LanguageSpec("en", "English", "English"),
        LanguageSpec("hi", "Hindi", "हिन्दी"),
        LanguageSpec("bn", "Bengali", "বাংলা"),
        LanguageSpec("es", "Spanish", "Español"),
        LanguageSpec("fr", "French", "Français"),
        LanguageSpec("de", "German", "Deutsch"),
        LanguageSpec("ar", "Arabic", "العربية"),
        LanguageSpec("ja", "Japanese", "日本語"),
        LanguageSpec("ko", "Korean", "한국어"),
        LanguageSpec("zh-CN", "Chinese (Simplified)", "简体中文"),
        LanguageSpec("zh-TW", "Chinese (Traditional)", "繁體中文"),
        LanguageSpec("pt", "Portuguese", "Português"),
        LanguageSpec("ru", "Russian", "Русский"),
        LanguageSpec("it", "Italian", "Italiano"),
        LanguageSpec("tr", "Turkish", "Türkçe"),
        LanguageSpec("id", "Indonesian", "Bahasa Indonesia"),
        LanguageSpec("vi", "Vietnamese", "Tiếng Việt"),
        LanguageSpec("th", "Thai", "ไทย"),
        LanguageSpec("ur", "Urdu", "اردو"),
        LanguageSpec("ta", "Tamil", "தமிழ்"),
        LanguageSpec("te", "Telugu", "తెలుగు"),
        LanguageSpec("mr", "Marathi", "मराठी"),
        LanguageSpec("gu", "Gujarati", "ગુજરાતી"),
        LanguageSpec("kn", "Kannada", "ಕನ್ನಡ"),
        LanguageSpec("ml", "Malayalam", "മലയാളം"),
        LanguageSpec("pa", "Punjabi", "ਪੰਜਾਬੀ"),
        LanguageSpec("nl", "Dutch", "Nederlands"),
        LanguageSpec("pl", "Polish", "Polski"),
        LanguageSpec("uk", "Ukrainian", "Українська"),
        LanguageSpec("el", "Greek", "Ελληνικά"),
        LanguageSpec("he", "Hebrew", "עברית"),
        LanguageSpec("sv", "Swedish", "Svenska"),
        LanguageSpec("no", "Norwegian", "Norsk"),
        LanguageSpec("da", "Danish", "Dansk"),
        LanguageSpec("fi", "Finnish", "Suomi"),
        LanguageSpec("cs", "Czech", "Čeština"),
        LanguageSpec("ro", "Romanian", "Română"),
        LanguageSpec("hu", "Hungarian", "Magyar"),
        LanguageSpec("ms", "Malay", "Bahasa Melayu"),
        LanguageSpec("tl", "Filipino (Tagalog)", "Tagalog"),
        LanguageSpec("sw", "Swahili", "Kiswahili"),
        LanguageSpec("fa", "Persian", "فارسی"),
        LanguageSpec("ne", "Nepali", "नेपाली"),
        LanguageSpec("si", "Sinhala", "සිංහල"),
        LanguageSpec("my", "Burmese", "မြန်မာ"),
        LanguageSpec("km", "Khmer", "ខ្មែរ"),
        LanguageSpec("am", "Amharic", "አማርኛ"),
        LanguageSpec("af", "Afrikaans", "Afrikaans"),
        LanguageSpec("ca", "Catalan", "Català"),
        LanguageSpec("hr", "Croatian", "Hrvatski"),
        LanguageSpec("sr", "Serbian", "Српски"),
        LanguageSpec("sk", "Slovak", "Slovenčina"),
        LanguageSpec("bg", "Bulgarian", "Български"),
        LanguageSpec("lt", "Lithuanian", "Lietuvių"),
        LanguageSpec("lv", "Latvian", "Latviešu"),
        LanguageSpec("et", "Estonian", "Eesti"),
        LanguageSpec("sl", "Slovenian", "Slovenščina"),
        LanguageSpec("is", "Icelandic", "Íslenska"),
        LanguageSpec("ga", "Irish", "Gaeilge"),
        LanguageSpec("cy", "Welsh", "Cymraeg"),
        LanguageSpec("la", "Latin", "Latina")
    )

    private val LANGUAGE_ALIASES: Map<String, LanguageSpec> = buildMap {
        for (spec in POPULAR_LANGUAGES) {
            put(spec.code.lowercase(Locale.US), spec)
            put(spec.name.lowercase(Locale.US), spec)
            put(spec.nativeName.lowercase(Locale.US), spec)
        }
        put("bangla", LanguageSpec("bn", "Bengali", "বাংলা"))
        put("chinese", LanguageSpec("zh-CN", "Chinese (Simplified)", "简体中文"))
        put("mandarin", LanguageSpec("zh-CN", "Chinese (Simplified)", "简体中文"))
        put("cantonese", LanguageSpec("zh-TW", "Chinese (Traditional)", "繁體中文"))
        put("zh", LanguageSpec("zh-CN", "Chinese (Simplified)", "简体中文"))
        put("filipino", LanguageSpec("tl", "Filipino (Tagalog)", "Tagalog"))
        put("tagalog", LanguageSpec("tl", "Filipino (Tagalog)", "Tagalog"))
        put("farsi", LanguageSpec("fa", "Persian", "فارسی"))
        put("iw", LanguageSpec("he", "Hebrew", "עברית"))
        put("in", LanguageSpec("id", "Indonesian", "Bahasa Indonesia"))
        put("brazilian portuguese", LanguageSpec("pt", "Portuguese", "Português"))
        put("pt-br", LanguageSpec("pt", "Portuguese", "Português"))
    }

    /**
     * Extracts the first HTTP/HTTPS or domain URL from arbitrary text (or null if none found).
     */
    fun extractFirstUrl(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null
        val explicit = EXPLICIT_URL_REGEX.find(rawText)?.groupValues?.getOrNull(1)
        if (explicit != null) {
            return normalizeUrlForPreviewAndCopy(trimTrailingUrlPunctuation(explicit))
        }
        val bare = BARE_DOMAIN_URL_REGEX.find(rawText)?.groupValues?.getOrNull(1)
        if (bare != null) {
            return normalizeUrlForPreviewAndCopy(trimTrailingUrlPunctuation(bare))
        }
        return null
    }

    /**
     * Trims sentence punctuation attached to a URL while keeping balanced parentheses
     * (common in Wikipedia links like .../Kotlin_(programming_language)).
     */
    internal fun trimTrailingUrlPunctuation(candidate: String): String {
        var s = candidate.trim()
        while (s.isNotEmpty()) {
            val last = s.last()
            val shouldDrop = when (last) {
                '.', ',', ';', ':', '!', '?', '\'', '"', '>', ']', '}' -> true
                ')' -> s.count { it == '(' } < s.count { it == ')' }
                else -> false
            }
            if (shouldDrop) {
                s = s.dropLast(1)
            } else {
                break
            }
        }
        return s
    }

    fun normalizeUrlForPreviewAndCopy(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase(Locale.US)
        if (lower.startsWith("javascript:") ||
            lower.startsWith("data:") ||
            lower.startsWith("blob:") ||
            lower.startsWith("about:") ||
            lower.startsWith("mailto:") ||
            lower.startsWith("tel:")
        ) {
            return null
        }
        val withScheme = when {
            lower.startsWith("http://") || lower.startsWith("https://") -> trimmed
            lower.startsWith("//") -> "https:$trimmed"
            lower.startsWith("www.") -> "https://$trimmed"
            trimmed.contains('.') && !trimmed.contains(' ') && !trimmed.contains('@') -> "https://$trimmed"
            else -> return null
        }
        return try {
            val uri = java.net.URI(withScheme)
            val host = uri.host?.trim().orEmpty()
            if (host.isEmpty() || !host.contains('.')) null else withScheme
        } catch (_: Exception) {
            null
        }
    }

    fun isEligibleArticlePageUrl(url: String?): Boolean {
        val u = url?.trim()?.lowercase(Locale.US).orEmpty()
        if (!u.startsWith("http://") && !u.startsWith("https://")) return false
        // Avoid showing the article translate pill on pure search result pages
        if ((u.contains("google.") && u.contains("/search?")) ||
            (u.contains("bing.com") && u.contains("/search?")) ||
            (u.contains("duckduckgo.com") && u.contains("?q="))
        ) {
            return false
        }
        return true
    }

    /**
     * Resolves any user-entered language name (e.g. "Japanese", "Bangla", "Swahili", "Sanskrit")
     * or ISO-639 / BCP-47 code (e.g. "ja", "hi", "zh-TW") to a LanguageSpec.
     */
    fun resolveLanguage(input: String?): LanguageSpec? {
        val clean = input?.trim().orEmpty()
        if (clean.isEmpty()) return null
        val lower = clean.lowercase(Locale.US)

        LANGUAGE_ALIASES[lower]?.let { return it }

        // Prefix or partial match in curated list
        POPULAR_LANGUAGES.firstOrNull {
            it.name.lowercase(Locale.US).startsWith(lower) ||
                it.nativeName.lowercase(Locale.US).startsWith(lower)
        }?.let { return it }

        // Direct ISO code / BCP-47 tag (e.g. "eo", "sa", "pt-PT")
        if (Regex("^[a-zA-Z]{2,3}(?:-[a-zA-Z0-9]{2,4})?$").matches(clean)) {
            val locale = Locale.forLanguageTag(clean)
            val display = locale.getDisplayLanguage(Locale.ENGLISH)
                .takeIf { it.isNotBlank() && !it.equals(clean, ignoreCase = true) }
                ?: clean.uppercase(Locale.US)
            val normalizedCode = if (clean.contains('-')) {
                val parts = clean.split('-')
                "${parts[0].lowercase(Locale.US)}-${parts[1].uppercase(Locale.US)}"
            } else {
                lower
            }
            return LanguageSpec(normalizedCode, display, locale.getDisplayLanguage(locale).ifBlank { display })
        }

        // Dynamic lookup across all JVM/Android Locale languages (covers 200+ languages by name)
        for (locale in Locale.getAvailableLocales()) {
            val code = locale.language.orEmpty().lowercase(Locale.US)
            if (code.length !in 2..3) continue
            val enName = locale.getDisplayLanguage(Locale.ENGLISH).trim()
            val nativeName = locale.getDisplayLanguage(locale).trim()
            if (enName.equals(clean, ignoreCase = true) || nativeName.equals(clean, ignoreCase = true)) {
                return LanguageSpec(code, enName.ifBlank { clean }, nativeName.ifBlank { enName })
            }
        }
        for (locale in Locale.getAvailableLocales()) {
            val code = locale.language.orEmpty().lowercase(Locale.US)
            if (code.length !in 2..3) continue
            val enName = locale.getDisplayLanguage(Locale.ENGLISH).trim()
            if (enName.lowercase(Locale.US).startsWith(lower)) {
                return LanguageSpec(code, enName, locale.getDisplayLanguage(locale).ifBlank { enName })
            }
        }

        return null
    }

    fun filterLanguages(query: String?): List<LanguageSpec> {
        val q = query?.trim()?.lowercase(Locale.US).orEmpty()
        if (q.isEmpty()) return POPULAR_LANGUAGES
        return POPULAR_LANGUAGES.filter {
            it.name.lowercase(Locale.US).contains(q) ||
                it.nativeName.lowercase(Locale.US).contains(q) ||
                it.code.lowercase(Locale.US).contains(q)
        }
    }

    fun batchParagraphsForTranslation(
        paragraphs: List<String>,
        maxCharsPerBatch: Int = 2200,
        maxItemsPerBatch: Int = 12
    ): List<List<Int>> {
        if (paragraphs.isEmpty()) return emptyList()
        val batches = mutableListOf<List<Int>>()
        var current = mutableListOf<Int>()
        var currentChars = 0

        for (i in paragraphs.indices) {
            val len = paragraphs[i].length + 24
            if (current.isNotEmpty() && (currentChars + len > maxCharsPerBatch || current.size >= maxItemsPerBatch)) {
                batches.add(current)
                current = mutableListOf()
                currentChars = 0
            }
            current.add(i)
            currentChars += len
        }
        if (current.isNotEmpty()) {
            batches.add(current)
        }
        return batches
    }

    internal fun buildMarkedBatchText(items: List<String>): String {
        return buildString {
            items.forEachIndexed { idx, text ->
                if (idx > 0) append('\n')
                append(SEGMENT_MARKER_PREFIX).append(idx).append(SEGMENT_MARKER_SUFFIX).append('\n')
                append(text)
            }
        }
    }

    internal fun splitMarkedBatchResponse(translated: String, expectedCount: Int): List<String>? {
        if (expectedCount <= 0) return emptyList()
        if (expectedCount == 1) {
            val stripped = Regex("""^\s*\[\[\s*PHSEG\s*_\s*0\s*\]\]\s*""").replace(translated, "").trim()
            return listOf(stripped.ifBlank { translated.trim() })
        }
        val markerRegex = Regex("""\[\[\s*PHSEG\s*_\s*(\d+)\s*\]\]""")
        val matches = markerRegex.findAll(translated).toList()
        if (matches.size < expectedCount) return null

        val out = MutableList<String?>(expectedCount) { null }
        for (mIdx in matches.indices) {
            val match = matches[mIdx]
            val segId = match.groupValues.getOrNull(1)?.toIntOrNull() ?: continue
            if (segId !in 0 until expectedCount) continue
            val contentStart = match.range.last + 1
            val contentEnd = if (mIdx + 1 < matches.size) matches[mIdx + 1].range.first else translated.length
            if (contentEnd >= contentStart) {
                out[segId] = translated.substring(contentStart, contentEnd).trim()
            }
        }
        return if (out.all { it != null }) out.map { it!! } else null
    }

    internal fun parseGoogleTranslateJson(rawJson: String): Pair<String, String?> {
        val root = try {
            org.json.JSONArray(rawJson)
        } catch (_: Exception) {
            throw IllegalStateException("Empty translation response")
        }
        val segments = root.optJSONArray(0)
            ?: throw IllegalStateException("Empty translation response")
        val sb = StringBuilder()
        for (i in 0 until segments.length()) {
            val seg = segments.optJSONArray(i) ?: continue
            val part = seg.optString(0, "")
            if (part.isNotEmpty()) sb.append(part)
        }
        val detectedSrc = root.optString(2, "").takeIf { it.isNotBlank() && it != "null" }
        val result = sb.toString().trim()
        if (result.isEmpty()) throw IllegalStateException("Translation returned empty text")
        return result to detectedSrc
    }

    fun buildGoogleTranslatePageUrl(pageUrl: String, targetLangCode: String): String {
        val encodedUrl = URLEncoder.encode(pageUrl, "UTF-8")
        val encodedLang = URLEncoder.encode(targetLangCode, "UTF-8")
        return "https://translate.google.com/translate?sl=auto&tl=$encodedLang&u=$encodedUrl"
    }
}

/**
 * Lightweight HTTP article translator supporting any language via Google Translate public endpoint.
 * Zero Firebase / API key dependency.
 */
object ArticleTranslator {

    private const val TRANSLATE_ENDPOINT = "https://translate.googleapis.com/translate_a/single"
    private const val CONNECT_TIMEOUT_MS = 12_000
    private const val READ_TIMEOUT_MS = 20_000

    suspend fun translateParagraphs(
        paragraphs: List<String>,
        targetLangCode: String
    ): Result<TranslationOutcome> = withContext(Dispatchers.IO) {
        if (paragraphs.isEmpty()) {
            return@withContext Result.success(TranslationOutcome(emptyList(), null))
        }
        try {
            val results = MutableList(paragraphs.size) { "" }
            var detectedSource: String? = null
            val batches = ArticleAndLinkHelper.batchParagraphsForTranslation(paragraphs)

            for (batchIndices in batches) {
                val batchTexts = batchIndices.map { paragraphs[it] }
                val (translatedList, srcLang) = translateBatchWithFallback(batchTexts, targetLangCode)
                if (detectedSource == null && srcLang != null) {
                    detectedSource = srcLang
                }
                batchIndices.forEachIndexed { pos, originalIdx ->
                    results[originalIdx] = translatedList.getOrElse(pos) { paragraphs[originalIdx] }
                }
            }
            Result.success(TranslationOutcome(results, detectedSource))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun translateBatchWithFallback(
        batchTexts: List<String>,
        targetLangCode: String
    ): Pair<List<String>, String?> {
        if (batchTexts.size == 1) {
            val (single, src) = translateSingleText(batchTexts[0], targetLangCode)
            return listOf(single) to src
        }
        val markedInput = ArticleAndLinkHelper.buildMarkedBatchText(batchTexts)
        val (rawTranslated, src) = translateSingleText(markedInput, targetLangCode)
        val split = ArticleAndLinkHelper.splitMarkedBatchResponse(rawTranslated, batchTexts.size)
        if (split != null) {
            return split to src
        }
        // Fallback if markers were modified by translator: translate each segment in parallel chunks
        val fallbackList = coroutineScope {
            batchTexts.map { text ->
                async {
                    translateSingleText(text, targetLangCode).first
                }
            }.awaitAll()
        }
        return fallbackList to src
    }

    private suspend fun translateSingleText(
        text: String,
        targetLangCode: String
    ): Pair<String, String?> = withTimeout(25_000L) {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return@withTimeout "" to null
        val tl = URLEncoder.encode(targetLangCode, "UTF-8")
        val endpoint = "$TRANSLATE_ENDPOINT?client=gtx&sl=auto&tl=$tl&dt=t"
        val body = "q=${URLEncoder.encode(cleanText, "UTF-8")}"

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Mozilla/5.0")
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val responseText = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            if (code !in 200..299) {
                throw IllegalStateException("Translation service returned HTTP $code")
            }
            ArticleAndLinkHelper.parseGoogleTranslateJson(responseText)
        } finally {
            conn.disconnect()
        }
    }
}
