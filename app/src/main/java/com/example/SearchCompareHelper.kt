package com.example

import java.net.URLEncoder
import java.util.Locale

data class CompareEngineSpec(
    val id: String,
    val name: String,
    val baseSearchUrl: String
)

data class ComparePlan(
    val query: String,
    val primaryEngine: CompareEngineSpec,
    val secondaryEngine: CompareEngineSpec,
    val primaryUrl: String,
    val secondaryUrl: String
)

/**
 * Pure-Kotlin helper to build paired search URLs for comparing the same question
 * across two different search engines simultaneously in a split window.
 */
object SearchCompareHelper {

    val SUPPORTED_ENGINES: List<CompareEngineSpec> = listOf(
        CompareEngineSpec("google", "Google", "https://www.google.com/search?q="),
        CompareEngineSpec("bing", "Bing", "https://www.bing.com/search?q="),
        CompareEngineSpec("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q="),
        CompareEngineSpec("brave", "Brave", "https://search.brave.com/search?q="),
        CompareEngineSpec("wikipedia", "Wikipedia", "https://en.wikipedia.org/wiki/Special:Search?search="),
        CompareEngineSpec("yahoo", "Yahoo", "https://search.yahoo.com/search?p="),
        CompareEngineSpec("startpage", "Startpage", "https://www.startpage.com/do/search?query=")
    )

    fun findEngine(id: String?): CompareEngineSpec? {
        val clean = id?.trim()?.lowercase(Locale.US).orEmpty()
        if (clean.isEmpty()) return null
        return SUPPORTED_ENGINES.firstOrNull { it.id == clean }
    }

    fun resolveEnginePair(
        primaryId: String?,
        secondaryId: String?
    ): Pair<CompareEngineSpec, CompareEngineSpec> {
        val primary = findEngine(primaryId) ?: SUPPORTED_ENGINES.first()
        val candidateSecondary = findEngine(secondaryId)
        val secondary = if (candidateSecondary != null && candidateSecondary.id != primary.id) {
            candidateSecondary
        } else {
            SUPPORTED_ENGINES.first { it.id != primary.id }
        }
        return primary to secondary
    }

    fun buildSearchUrl(engine: CompareEngineSpec, query: String): String {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        return engine.baseSearchUrl + encoded
    }

    fun buildComparePlan(
        rawQuery: String?,
        primaryId: String?,
        secondaryId: String?
    ): ComparePlan? {
        val cleanQuery = rawQuery?.trim().orEmpty()
        if (cleanQuery.isEmpty()) return null
        val (primary, secondary) = resolveEnginePair(primaryId, secondaryId)
        return ComparePlan(
            query = cleanQuery,
            primaryEngine = primary,
            secondaryEngine = secondary,
            primaryUrl = buildSearchUrl(primary, cleanQuery),
            secondaryUrl = buildSearchUrl(secondary, cleanQuery)
        )
    }
}
