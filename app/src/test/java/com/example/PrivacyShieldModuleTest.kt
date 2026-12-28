package com.example

import com.example.PrivacyShieldModule.BlockCategory
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class PrivacyShieldModuleTest {

    @Before
    fun resetStats() {
        PrivacyShieldModule.resetSessionStats()
    }

    @Test
    fun blocksKnownTrackerAndFingerprintingDomainsIncludingSubdomains() {
        val trackerEval = PrivacyShieldModule.evaluateRequest(
            requestUrl = "https://stats.g.doubleclick.net/r/collect?v=1",
            requestHost = "stats.g.doubleclick.net",
            pageUrl = "https://news.example.com/article",
            isMainFrame = false,
            blockerEnabled = true,
            userBlockHosts = emptySet(),
            userAllowHosts = emptySet()
        )
        assertTrue(trackerEval.shouldBlock)
        assertEquals(BlockCategory.TRACKER_DOMAIN, trackerEval.category)
        assertEquals("doubleclick.net", trackerEval.matchedRule)

        val fpSdkEval = PrivacyShieldModule.evaluateRequest(
            requestUrl = "https://openfpcdn.io/fingerprintjs/v4",
            requestHost = "openfpcdn.io",
            pageUrl = "https://shop.example.com/checkout",
            isMainFrame = false,
            blockerEnabled = true,
            userBlockHosts = emptySet(),
            userAllowHosts = emptySet()
        )
        assertTrue(fpSdkEval.shouldBlock)
        assertEquals(BlockCategory.FINGERPRINTING_SCRIPT, fpSdkEval.category)
        assertEquals("openfpcdn.io", fpSdkEval.matchedRule)
    }

    @Test
    fun distinguishesFirstPartyFromThirdPartyRequestsIncludingCcTlds() {
        assertFalse(PrivacyShieldModule.isThirdPartyRequest("cdn.example.com", "www.example.com"))
        assertFalse(PrivacyShieldModule.isThirdPartyRequest("assets.bbc.co.uk", "www.bbc.co.uk"))
        assertTrue(PrivacyShieldModule.isThirdPartyRequest("metrics.other.co.uk", "www.bbc.co.uk"))
        assertTrue(PrivacyShieldModule.isThirdPartyRequest("telemetry.thirdparty.io", "app.example.com"))
    }

    @Test
    fun blocksThirdPartyTrackingAndFingerprintingScriptsByPath() {
        val gtmThirdParty = PrivacyShieldModule.evaluateRequest(
            requestUrl = "https://cdn.example-metrics.org/gtm.js?id=GTM-1234",
            requestHost = "cdn.example-metrics.org",
            pageUrl = "https://example.com/home",
            isMainFrame = false,
            blockerEnabled = true,
            userBlockHosts = emptySet(),
            userAllowHosts = emptySet()
        )
        assertTrue(gtmThirdParty.shouldBlock)
        assertEquals(BlockCategory.THIRD_PARTY_TRACKING_SCRIPT, gtmThirdParty.category)
        assertTrue(gtmThirdParty.isScriptMime)

        val fpScriptThirdParty = PrivacyShieldModule.evaluateRequest(
            requestUrl = "https://edge.thirdparty-cdn.net/assets/fp.min.js",
            requestHost = "edge.thirdparty-cdn.net",
            pageUrl = "https://example.com/login",
            isMainFrame = false,
            blockerEnabled = true,
            userBlockHosts = emptySet(),
            userAllowHosts = emptySet()
        )
        assertTrue(fpScriptThirdParty.shouldBlock)
        assertEquals(BlockCategory.FINGERPRINTING_SCRIPT, fpScriptThirdParty.category)
        assertTrue(fpScriptThirdParty.isScriptMime)

        val collectPixelThirdParty = PrivacyShieldModule.evaluateRequest(
            requestUrl = "https://collector.otherdomain.net/collect?tid=G-XYZ&cid=123",
            requestHost = "collector.otherdomain.net",
            pageUrl = "https://example.com/page",
            isMainFrame = false,
            blockerEnabled = true,
            userBlockHosts = emptySet(),
            userAllowHosts = emptySet()
        )
        assertTrue(collectPixelThirdParty.shouldBlock)
        assertEquals(BlockCategory.THIRD_PARTY_TRACKING_SCRIPT, collectPixelThirdParty.category)

        // Same path on first-party host is NOT flagged as third-party tracking script
        val firstPartyScript = PrivacyShieldModule.evaluateRequest(
            requestUrl = "https://static.example.com/gtm.js",
            requestHost = "static.example.com",
            pageUrl = "https://www.example.com/home",
            isMainFrame = false,
            blockerEnabled = true,
            userBlockHosts = emptySet(),
            userAllowHosts = emptySet()
        )
        assertFalse(firstPartyScript.shouldBlock)
    }

    @Test
    fun honorsUserAllowlistOverBuiltInAndCustomBlockRules() {
        val allowed = PrivacyShieldModule.evaluateRequest(
            requestUrl = "https://www.google-analytics.com/analytics.js",
            requestHost = "www.google-analytics.com",
            pageUrl = "https://trusted-site.com/dashboard",
            isMainFrame = false,
            blockerEnabled = true,
            userBlockHosts = setOf("google-analytics.com"),
            userAllowHosts = setOf("trusted-site.com")
        )
        assertFalse(allowed.shouldBlock)
        assertEquals(BlockCategory.USER_ALLOWED, allowed.category)

        val customBlocked = PrivacyShieldModule.evaluateRequest(
            requestUrl = "https://metrics.custom-host.net/app.js",
            requestHost = "metrics.custom-host.net",
            pageUrl = "https://example.com/",
            isMainFrame = false,
            blockerEnabled = true,
            userBlockHosts = setOf("custom-host.net"),
            userAllowHosts = emptySet()
        )
        assertTrue(customBlocked.shouldBlock)
        assertEquals(BlockCategory.USER_BLOCKED, customBlocked.category)
        assertTrue(customBlocked.isScriptMime)
    }

    @Test
    fun neverBlocksInternalSchemesDisabledStateOrNormalMainFrame() {
        val fileScheme = PrivacyShieldModule.evaluateRequest(
            requestUrl = "file:///android_asset/home.html",
            requestHost = "",
            pageUrl = null,
            isMainFrame = true,
            blockerEnabled = true,
            userBlockHosts = emptySet(),
            userAllowHosts = emptySet()
        )
        assertFalse(fileScheme.shouldBlock)

        val disabled = PrivacyShieldModule.evaluateRequest(
            requestUrl = "https://doubleclick.net/ad.js",
            requestHost = "doubleclick.net",
            pageUrl = "https://example.com",
            isMainFrame = false,
            blockerEnabled = false,
            userBlockHosts = emptySet(),
            userAllowHosts = emptySet()
        )
        assertFalse(disabled.shouldBlock)

        val normalMainFrame = PrivacyShieldModule.evaluateRequest(
            requestUrl = "https://example.com/fp.min.js",
            requestHost = "example.com",
            pageUrl = "https://other.com",
            isMainFrame = true,
            blockerEnabled = true,
            userBlockHosts = emptySet(),
            userAllowHosts = emptySet()
        )
        assertFalse(normalMainFrame.shouldBlock)
    }

    @Test
    fun antiFingerprintScriptCoversCoreSurfacesAndSkipsInternalPages() {
        val script = PrivacyShieldModule.buildAntiFingerprintScript(
            salt = 424242,
            userAllowHosts = setOf("trusted.example.com")
        )
        assertTrue(script.contains("proto === 'file:'"))
        assertTrue(script.contains("'trusted.example.com'"))
        assertTrue(script.contains("HTMLCanvasElement.prototype.toDataURL"))
        assertTrue(script.contains("WebGLRenderingContext"))
        assertTrue(script.contains("AudioBuffer.prototype.getChannelData"))
        assertTrue(script.contains("hardwareConcurrency"))
        assertTrue(script.contains("globalPrivacyControl"))
        assertTrue(script.contains("AndroidPrivacyShield.reportFingerprint"))
    }

    @Test
    fun recordsAndRotatesSessionStatisticsCleanly() {
        val eval = PrivacyShieldModule.evaluateRequest(
            requestUrl = "https://connect.facebook.net/en_US/fbevents.js",
            requestHost = "connect.facebook.net",
            pageUrl = "https://example.com",
            isMainFrame = false,
            blockerEnabled = true,
            userBlockHosts = emptySet(),
            userAllowHosts = emptySet()
        )
        PrivacyShieldModule.recordBlockedRequest("connect.facebook.net", eval)
        PrivacyShieldModule.recordFingerprintAttempt("canvas", "example.com")
        PrivacyShieldModule.recordFingerprintAttempt("webgl", "example.com")

        val stats = PrivacyShieldModule.getStats()
        assertEquals(1, stats.trackerCount)
        assertEquals(2, stats.fingerprintCount)
        assertEquals(1, stats.fingerprintBySurface["canvas"])
        assertEquals(1, stats.fingerprintBySurface["webgl"])
        assertEquals(3, stats.recentEvents.size)

        PrivacyShieldModule.rotateSession()
        val afterRotate = PrivacyShieldModule.getStats()
        assertEquals(0, afterRotate.trackerCount)
        assertEquals(0, afterRotate.fingerprintCount)
        assertTrue(afterRotate.recentEvents.isEmpty())
    }
}
