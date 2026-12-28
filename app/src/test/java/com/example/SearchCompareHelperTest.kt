package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchCompareHelperTest {

    @Test
    fun buildComparePlan_returnsNullForBlankQuery() {
        assertNull(SearchCompareHelper.buildComparePlan("", "google", "bing"))
        assertNull(SearchCompareHelper.buildComparePlan("   \n ", "google", "duckduckgo"))
        assertNull(SearchCompareHelper.buildComparePlan(null, "google", "bing"))
    }

    @Test
    fun buildComparePlan_encodesSpecialCharactersIntoBothEngineUrls() {
        val plan = SearchCompareHelper.buildComparePlan(
            rawQuery = "  what is C++ & Rust?  ",
            primaryId = "google",
            secondaryId = "duckduckgo"
        )
        assertNotNull(plan)
        plan!!
        assertEquals("what is C++ & Rust?", plan.query)
        assertEquals("Google", plan.primaryEngine.name)
        assertEquals("DuckDuckGo", plan.secondaryEngine.name)
        assertTrue(plan.primaryUrl.startsWith("https://www.google.com/search?q="))
        assertTrue(plan.secondaryUrl.startsWith("https://duckduckgo.com/?q="))
        assertTrue(plan.primaryUrl.contains("what+is+C%2B%2B+%26+Rust%3F"))
        assertTrue(plan.secondaryUrl.contains("what+is+C%2B%2B+%26+Rust%3F"))
    }

    @Test
    fun resolveEnginePair_guaranteesDistinctEnginesWhenIdenticalOrMissing() {
        val (p1, s1) = SearchCompareHelper.resolveEnginePair("google", "google")
        assertEquals("google", p1.id)
        assertNotEquals(p1.id, s1.id)
        assertEquals("bing", s1.id)

        val (p2, s2) = SearchCompareHelper.resolveEnginePair("bing", null)
        assertEquals("bing", p2.id)
        assertEquals("google", s2.id)
    }

    @Test
    fun buildComparePlan_supportsAllConfiguredEngines() {
        val plan = SearchCompareHelper.buildComparePlan(
            rawQuery = "quantum entanglement",
            primaryId = "brave",
            secondaryId = "wikipedia"
        )
        assertNotNull(plan)
        plan!!
        assertEquals("https://search.brave.com/search?q=quantum+entanglement", plan.primaryUrl)
        assertEquals("https://en.wikipedia.org/wiki/Special:Search?search=quantum+entanglement", plan.secondaryUrl)
    }
}
