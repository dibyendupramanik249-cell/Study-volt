package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleAndLinkHelperTest {

    @Test
    fun extractFirstUrl_handlesHttpsHttpAndWwwInText() {
        assertEquals(
            "https://example.com/news/story-1?ref=top",
            ArticleAndLinkHelper.extractFirstUrl("Check out https://example.com/news/story-1?ref=top right now!")
        )
        assertEquals(
            "http://blog.example.org/post",
            ArticleAndLinkHelper.extractFirstUrl("Source: (http://blog.example.org/post).")
        )
        assertEquals(
            "https://www.wikipedia.org/wiki/Kotlin",
            ArticleAndLinkHelper.extractFirstUrl("Read www.wikipedia.org/wiki/Kotlin, very helpful.")
        )
    }

    @Test
    fun extractFirstUrl_preservesBalancedWikipediaParentheses() {
        assertEquals(
            "https://en.wikipedia.org/wiki/Kotlin_(programming_language)",
            ArticleAndLinkHelper.extractFirstUrl("See https://en.wikipedia.org/wiki/Kotlin_(programming_language)!")
        )
    }

    @Test
    fun extractFirstUrl_handlesBareDomainAndRejectsEmailsOrVersions() {
        assertEquals(
            "https://github.com/user/repo",
            ArticleAndLinkHelper.extractFirstUrl("Repo is at github.com/user/repo for details")
        )
        assertNull(ArticleAndLinkHelper.extractFirstUrl("Contact user@example.com for support"))
        assertNull(ArticleAndLinkHelper.extractFirstUrl("App version v7.1 running at 1.5x speed"))
    }

    @Test
    fun normalizeUrlForPreviewAndCopy_filtersUnsafeSchemes() {
        assertNull(ArticleAndLinkHelper.normalizeUrlForPreviewAndCopy("javascript:alert(1)"))
        assertNull(ArticleAndLinkHelper.normalizeUrlForPreviewAndCopy("data:text/plain,hello"))
        assertNull(ArticleAndLinkHelper.normalizeUrlForPreviewAndCopy("mailto:test@example.com"))
        assertEquals(
            "https://news.ycombinator.com/item?id=42",
            ArticleAndLinkHelper.normalizeUrlForPreviewAndCopy("https://news.ycombinator.com/item?id=42")
        )
    }

    @Test
    fun resolveLanguage_supportsAnyNameAliasNativeAndIsoCode() {
        assertEquals("bn", ArticleAndLinkHelper.resolveLanguage("Bangla")?.code)
        assertEquals("bn", ArticleAndLinkHelper.resolveLanguage("Bengali")?.code)
        assertEquals("ja", ArticleAndLinkHelper.resolveLanguage("Japanese")?.code)
        assertEquals("es", ArticleAndLinkHelper.resolveLanguage("Español")?.code)
        assertEquals("hi", ArticleAndLinkHelper.resolveLanguage("hi")?.code)
        assertEquals("zh-CN", ArticleAndLinkHelper.resolveLanguage("Chinese")?.code)
        assertNotNull(ArticleAndLinkHelper.resolveLanguage("Swahili"))
        assertNotNull(ArticleAndLinkHelper.resolveLanguage("eo"))
    }

    @Test
    fun isEligibleArticlePageUrl_filtersSearchAndInternalPages() {
        assertTrue(ArticleAndLinkHelper.isEligibleArticlePageUrl("https://en.wikipedia.org/wiki/Physics"))
        assertFalse(ArticleAndLinkHelper.isEligibleArticlePageUrl("file:///android_asset/home.html"))
        assertFalse(ArticleAndLinkHelper.isEligibleArticlePageUrl("https://www.google.com/search?q=weather"))
    }

    @Test
    fun batchAndMarkerSplit_roundTripsCleanly() {
        val inputs = listOf("First paragraph.", "Second paragraph.", "Third paragraph.")
        val batches = ArticleAndLinkHelper.batchParagraphsForTranslation(inputs, maxCharsPerBatch = 1000)
        assertEquals(1, batches.size)
        val marked = ArticleAndLinkHelper.buildMarkedBatchText(inputs)
        val split = ArticleAndLinkHelper.splitMarkedBatchResponse(marked, inputs.size)
        assertEquals(inputs, split)
    }

    @Test
    fun parseGoogleTranslateJson_extractsTranslatedSegments() {
        val sampleJson = """[[["Hola mundo. ","Hello world. ",null,null,1],["Buenos días.","Good morning.",null,null,1]],null,"en"]"""
        val (text, src) = ArticleAndLinkHelper.parseGoogleTranslateJson(sampleJson)
        assertEquals("Hola mundo. Buenos días.", text)
        assertEquals("en", src)
    }
}
