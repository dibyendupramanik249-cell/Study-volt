package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BrowserExtrasTest {

    @Test
    fun stripTrackingParamsRemovesTrackersAndPreservesFunctionalParamsAndFragment() {
        val input = "https://example.com/article?id=42&utm_source=x&fbclid=abc123&sort=top#section2"
        val cleaned = BrowserPrivacyExtras.stripTrackingParams(input)
        assertEquals("https://example.com/article?id=42&sort=top#section2", cleaned)
    }

    @Test
    fun stripTrackingParamsDropsQuestionMarkWhenAllParamsAreTrackers() {
        val input = "https://shop.example.org/item?gclid=G-99&mc_eid=e1#top"
        assertEquals("https://shop.example.org/item#top", BrowserPrivacyExtras.stripTrackingParams(input))
    }

    @Test
    fun stripTrackingParamsStripsSiOnlyOnShareHosts() {
        val yt = "https://youtu.be/dQw4w9WgXcQ?si=sharetoken&t=12"
        assertEquals("https://youtu.be/dQw4w9WgXcQ?t=12", BrowserPrivacyExtras.stripTrackingParams(yt))

        val normal = "https://docs.example.com/search?si=queryterm&page=2"
        assertEquals(normal, BrowserPrivacyExtras.stripTrackingParams(normal))
    }

    @Test
    fun httpsOnlyUpgradesPublicHttpAndSkipsLocalPrivateAndExceptions() {
        val exceptions = setOf("legacy.example.org")
        assertEquals(
            "https://news.example.com/path?a=1",
            BrowserPrivacyExtras.upgradeToHttpsIfNeeded("http://news.example.com/path?a=1", true, exceptions)
        )
        assertEquals(
            "http://legacy.example.org/home",
            BrowserPrivacyExtras.upgradeToHttpsIfNeeded("http://legacy.example.org/home", true, exceptions)
        )
        assertEquals(
            "http://192.168.1.10:8080/status",
            BrowserPrivacyExtras.upgradeToHttpsIfNeeded("http://192.168.1.10:8080/status", true, exceptions)
        )
        assertEquals(
            "http://localhost:3000/",
            BrowserPrivacyExtras.upgradeToHttpsIfNeeded("http://localhost:3000/", true, exceptions)
        )
        assertEquals(
            "http://172.16.0.5/admin",
            BrowserPrivacyExtras.upgradeToHttpsIfNeeded("http://172.16.0.5/admin", true, exceptions)
        )
        assertFalse(BrowserPrivacyExtras.isLocalOrPrivateHost("example.com"))
        assertTrue(BrowserPrivacyExtras.isLocalOrPrivateHost("myprinter.local"))
        assertTrue(BrowserPrivacyExtras.isLocalOrPrivateHost("10.0.0.1"))
    }

    @Test
    fun musicExtrasCyclesSpeedsAndSleepTimersCleanly() {
        assertEquals(1.25f, MusicExtrasHelper.nextSpeed(1.0f), 0.001f)
        assertEquals(1.5f, MusicExtrasHelper.nextSpeed(1.25f), 0.001f)
        assertEquals(2.0f, MusicExtrasHelper.nextSpeed(1.5f), 0.001f)
        assertEquals(0.75f, MusicExtrasHelper.nextSpeed(2.0f), 0.001f)
        assertEquals(1.0f, MusicExtrasHelper.nextSpeed(0.75f), 0.001f)

        assertEquals("1.0x", MusicExtrasHelper.formatSpeed(1.0f))
        assertEquals("1.25x", MusicExtrasHelper.formatSpeed(1.25f))
        assertEquals("2.0x", MusicExtrasHelper.formatSpeed(2.0f))

        assertEquals(15, MusicExtrasHelper.nextSleepMinutes(0))
        assertEquals(30, MusicExtrasHelper.nextSleepMinutes(15))
        assertEquals(45, MusicExtrasHelper.nextSleepMinutes(30))
        assertEquals(60, MusicExtrasHelper.nextSleepMinutes(45))
        assertEquals(0, MusicExtrasHelper.nextSleepMinutes(60))
    }

    @Test
    fun pullToRefreshIgnoresNormalScrollAndRequiresHardPullFromTop() {
        val ptr = BrowserPageTools.PullToRefreshGestureState()
        val density = 2f
        val touchSlop = 16
        val h = 1600 // 800dp tall container -> arm = 72px (36dp), trigger = 384px (192dp)

        // 1. Touch started mid-page (not at top) and reaches top mid-swipe -> MUST NOT trigger
        ptr.onDown(200f, 300f, canArmAtTop = false)
        val midMove = ptr.onMove(200f, 900f, viewAtTop = true, touchSlop = touchSlop, density = density, containerHeightPx = h)
        assertFalse(midMove.active)
        assertFalse(ptr.onUp(200f, 900f, viewAtTop = true, touchSlop = touchSlop, density = density, containerHeightPx = h))

        // 2. Started at top, normal short scroll down (140dp = 280px) -> MUST NOT trigger
        ptr.onDown(200f, 300f, canArmAtTop = true)
        val shortMove = ptr.onMove(200f, 580f, viewAtTop = true, touchSlop = touchSlop, density = density, containerHeightPx = h)
        assertTrue(shortMove.active)
        assertTrue(shortMove.fraction < 1f)
        assertFalse(ptr.onUp(200f, 580f, viewAtTop = true, touchSlop = touchSlop, density = density, containerHeightPx = h))

        // 3. Started at top, inner DOM container scrolled -> disqualified -> MUST NOT trigger
        val gid = ptr.onDown(200f, 300f, canArmAtTop = true)
        ptr.disqualifyIfSameGesture(gid)
        val domMove = ptr.onMove(200f, 900f, viewAtTop = true, touchSlop = touchSlop, density = density, containerHeightPx = h)
        assertFalse(domMove.active)
        assertFalse(ptr.onUp(200f, 900f, viewAtTop = true, touchSlop = touchSlop, density = density, containerHeightPx = h))

        // 4. Started at top, diagonal swipe -> MUST NOT trigger
        ptr.onDown(200f, 300f, canArmAtTop = true)
        val diagMove = ptr.onMove(550f, 850f, viewAtTop = true, touchSlop = touchSlop, density = density, containerHeightPx = h)
        assertFalse(diagMove.active)
        assertFalse(ptr.onUp(550f, 850f, viewAtTop = true, touchSlop = touchSlop, density = density, containerHeightPx = h))

        // 5. Started at top, hard vertical pull, but ACTION_CANCEL -> MUST NOT trigger
        ptr.onDown(200f, 300f, canArmAtTop = true)
        val hardMove = ptr.onMove(210f, 900f, viewAtTop = true, touchSlop = touchSlop, density = density, containerHeightPx = h)
        assertTrue(hardMove.active)
        assertEquals(1f, hardMove.fraction, 0.001f)
        ptr.onCancel()
        assertFalse(ptr.onUp(210f, 900f, viewAtTop = true, touchSlop = touchSlop, density = density, containerHeightPx = h))

        // 6. Started at top, deliberate hard vertical pull -> triggers on release
        ptr.onDown(200f, 300f, canArmAtTop = true)
        val readyMove = ptr.onMove(205f, 820f, viewAtTop = true, touchSlop = touchSlop, density = density, containerHeightPx = h)
        assertTrue(readyMove.active)
        assertTrue(readyMove.justReachedReady)
        assertEquals(1f, readyMove.fraction, 0.001f)
        assertTrue(ptr.onUp(205f, 820f, viewAtTop = true, touchSlop = touchSlop, density = density, containerHeightPx = h))
    }

    @Test
    fun downloadClassifierSniffsMagicBytesAcrossFileTypes() {
        val pdf = byteArrayOf('%'.code.toByte(), 'P'.code.toByte(), 'D'.code.toByte(), 'F'.code.toByte(), '-'.code.toByte())
        assertEquals("application/pdf" to ".pdf", DownloadFileClassifier.sniffMagicBytes(pdf))

        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A, 0x00)
        assertEquals("image/png" to ".png", DownloadFileClassifier.sniffMagicBytes(png))

        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00)
        assertEquals("image/jpeg" to ".jpg", DownloadFileClassifier.sniffMagicBytes(jpeg))

        val mp4 = ByteArray(16).apply {
            this[4] = 'f'.code.toByte()
            this[5] = 't'.code.toByte()
            this[6] = 'y'.code.toByte()
            this[7] = 'p'.code.toByte()
        }
        assertEquals("video/mp4" to ".mp4", DownloadFileClassifier.sniffMagicBytes(mp4))

        val webm = byteArrayOf(0x1A.toByte(), 0x45.toByte(), 0xDF.toByte(), 0xA3.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0)
        assertEquals("video/webm" to ".webm", DownloadFileClassifier.sniffMagicBytes(webm))

        val zip = byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 0x03, 0x04)
        assertEquals("application/zip" to "", DownloadFileClassifier.sniffMagicBytes(zip))

        val mp3 = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 0x04)
        assertEquals("audio/mpeg" to ".mp3", DownloadFileClassifier.sniffMagicBytes(mp3))

        val html = "<!DOCTYPE html><html></html>".toByteArray()
        assertEquals("text/html" to ".html", DownloadFileClassifier.sniffMagicBytes(html))
    }

    @Test
    fun downloadClassifierParsesHeadersResolvesNamesAndFormatsStats() {
        assertEquals(
            "Quarterly Report (2026).pdf",
            DownloadFileClassifier.parseContentDispositionFilename(
                "attachment; filename=\"fallback.bin\"; filename*=UTF-8''Quarterly%20Report%20(2026).pdf"
            )
        )
        assertEquals(
            "archive.zip",
            DownloadFileClassifier.parseContentDispositionFilename("attachment; filename=\"archive.zip\"")
        )

        // Recovers real extension when endpoint serves .php/.bin
        val (resolvedName, resolvedMime) = DownloadFileClassifier.resolveFileNameAndMime(
            url = "https://cdn.example.org/download.php?id=99",
            contentDisposition = null,
            serverMime = "application/octet-stream",
            sniffedMime = "application/pdf",
            sniffedExt = ".pdf",
            nowMs = 12345L
        )
        assertEquals("Pulse_File_12345.pdf", resolvedName)
        assertEquals("application/pdf", resolvedMime)

        // Preserves Office extension inside ZIP container
        val (docxName, docxMime) = DownloadFileClassifier.resolveFileNameAndMime(
            url = "https://files.example.org/syllabus.docx",
            contentDisposition = null,
            serverMime = "application/zip",
            sniffedMime = "application/zip",
            sniffedExt = ""
        )
        assertEquals("syllabus.docx", docxName)
        assertEquals(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            docxMime
        )

        assertEquals(DownloadFileClassifier.FileCategory.VIDEO, DownloadFileClassifier.categorize("video/mp4", "clip.mp4"))
        assertEquals(DownloadFileClassifier.FileCategory.AUDIO, DownloadFileClassifier.categorize("audio/flac", "song.flac"))
        assertEquals(DownloadFileClassifier.FileCategory.IMAGE, DownloadFileClassifier.categorize("image/webp", "pic.webp"))
        assertEquals(DownloadFileClassifier.FileCategory.DOCUMENT, DownloadFileClassifier.categorize("application/pdf", "doc.pdf"))
        assertEquals(DownloadFileClassifier.FileCategory.ARCHIVE, DownloadFileClassifier.categorize("application/zip", "src.zip"))
        assertEquals(DownloadFileClassifier.FileCategory.APP, DownloadFileClassifier.categorize("application/vnd.android.package-archive", "app.apk"))

        assertEquals("512 B", DownloadFileClassifier.formatBytes(512))
        assertEquals("256 KB", DownloadFileClassifier.formatBytes(256L * 1024L))
        assertEquals("1.5 MB/s", DownloadFileClassifier.formatSpeed(1572864L))
        assertEquals("2m 0s left", DownloadFileClassifier.formatEta(100L, 1300L, 10L))
    }

    @Test
    fun pageExportBuildsSafeFilenamesForPdfAndHtml() {
        assertEquals(
            "My_Article_Part_1_2.pdf",
            BrowserPageTools.buildSafeExportFileName(
                title = "My Article: Part 1 / 2",
                url = "https://example.com/article",
                ext = "pdf"
            )
        )
        assertEquals(
            "guide.html",
            BrowserPageTools.buildSafeExportFileName(
                title = null,
                url = "https://www.example.com/docs/guide.html",
                ext = ".html"
            )
        )
        assertEquals(
            "news.ycombinator.com.pdf",
            BrowserPageTools.buildSafeExportFileName(
                title = "   ",
                url = "https://news.ycombinator.com/",
                ext = "pdf"
            )
        )
        assertEquals(
            "PulseHorizon_Page_999.html",
            BrowserPageTools.buildSafeExportFileName(
                title = "",
                url = "about:blank",
                ext = "html",
                nowMs = 999L
            )
        )
        assertEquals(
            "Report.pdf",
            BrowserPageTools.buildSafeExportFileName(
                title = "Report.pdf",
                url = "https://example.com/report",
                ext = "pdf"
            )
        )
    }

    @Test
    fun injectBaseHrefAddsDoctypeAndEscapedBaseTagWithoutDuplicating() {
        val rawHtml = "<html><head><title>Test</title></head><body>Hi</body></html>"
        val out = BrowserPageTools.injectBaseHrefIntoHtml(
            rawHtml,
            "https://example.com/path?a=1&b=\"2\""
        )
        assertTrue(out.startsWith("<!DOCTYPE html>\n"))
        assertTrue(out.contains("<base href=\"https://example.com/path?a=1&amp;b=&quot;2&quot;\">"))

        val withExistingBase = "<!DOCTYPE html><html><head><base href=\"https://cdn.example.com/\"></head><body></body></html>"
        assertEquals(
            withExistingBase,
            BrowserPageTools.injectBaseHrefIntoHtml(withExistingBase, "https://other.example.com/")
        )
    }

    @Test
    fun incognitoPolicyDisablesCookiesStorageHistoryAndCacheWhenEnabled() {
        val incog = BrowserPrivacyExtras.resolveIncognitoPolicy(
            incognitoMode = true,
            blockThirdPartyCookies = false
        )
        assertFalse(incog.acceptCookies)
        assertFalse(incog.acceptThirdPartyCookies)
        assertFalse(incog.databaseEnabled)
        assertFalse(incog.saveFormData)
        assertTrue(incog.useNoCache)
        assertFalse(incog.persistHistoryAndFavicons)

        val normalStrict = BrowserPrivacyExtras.resolveIncognitoPolicy(
            incognitoMode = false,
            blockThirdPartyCookies = true
        )
        assertTrue(normalStrict.acceptCookies)
        assertFalse(normalStrict.acceptThirdPartyCookies)
        assertTrue(normalStrict.databaseEnabled)
        assertTrue(normalStrict.saveFormData)
        assertFalse(normalStrict.useNoCache)
        assertTrue(normalStrict.persistHistoryAndFavicons)

        val normalOpen = BrowserPrivacyExtras.resolveIncognitoPolicy(
            incognitoMode = false,
            blockThirdPartyCookies = false
        )
        assertTrue(normalOpen.acceptThirdPartyCookies)
    }

    @Test
    fun incognitoIsolationScriptScopesToHttpHttpsAndIsolatesStorageAndCookies() {
        val script = BrowserPrivacyExtras.buildIncognitoIsolationScript()
        assertTrue(script.contains("location.protocol !== 'http:' && location.protocol !== 'https:'"))
        assertTrue(script.contains("'localStorage'"))
        assertTrue(script.contains("'sessionStorage'"))
        assertTrue(script.contains("'cookie'"))
        assertTrue(script.contains("serviceWorker"))
        assertTrue(script.contains("caches.open"))
    }

    @Test
    fun purgeIncognitoDiskFilesRemovesWebViewHistoryCookiesAndStorageLeavingOtherFilesIntact() {
        val tempAppDir = Files.createTempDirectory("pulse_incognito_test").toFile()
        try {
            val defaultProfile = File(tempAppDir, "app_webview/Default").apply { mkdirs() }
            val historyFile = File(defaultProfile, "History").apply { writeText("visited") }
            val cookiesFile = File(defaultProfile, "Cookies").apply { writeText("sid=123") }
            val visitedLinks = File(defaultProfile, "Visited Links").apply { writeText("links") }
            val localStorageDir = File(defaultProfile, "Local Storage/leveldb").apply { mkdirs() }
            val localStorageData = File(localStorageDir, "000003.log").apply { writeText("kv") }
            val serviceWorkerDir = File(defaultProfile, "Service Worker").apply { mkdirs() }
            File(serviceWorkerDir, "sw.db").writeText("sw")

            val prefsFile = File(tempAppDir, "shared_prefs/pulse.xml").apply {
                parentFile?.mkdirs()
                writeText("<map/>")
            }

            BrowserPrivacyExtras.purgeIncognitoDiskFiles(tempAppDir)

            assertFalse(historyFile.exists())
            assertFalse(cookiesFile.exists())
            assertFalse(visitedLinks.exists())
            assertFalse(localStorageData.exists())
            assertFalse(serviceWorkerDir.exists())
            assertTrue(prefsFile.exists())
        } finally {
            tempAppDir.deleteRecursively()
        }
    }

    @Test
    fun addressBarUiResolvesLeadingModeFormatsUrlsAndCapsTabCountLabel() {
        assertEquals(
            AddressBarUi.LeadingMode.BACK,
            AddressBarUi.resolveLeadingMode("https://example.com", hasFocus = true, incognitoMode = false)
        )
        assertEquals(
            AddressBarUi.LeadingMode.BACK,
            AddressBarUi.resolveLeadingMode("https://example.com", hasFocus = true, incognitoMode = true)
        )
        assertEquals(
            AddressBarUi.LeadingMode.INCOGNITO,
            AddressBarUi.resolveLeadingMode("https://example.com", hasFocus = false, incognitoMode = true)
        )
        assertEquals(
            AddressBarUi.LeadingMode.HTTPS_LOCK,
            AddressBarUi.resolveLeadingMode("https://example.com", hasFocus = false, incognitoMode = false)
        )
        assertEquals(
            AddressBarUi.LeadingMode.HTTP_GLOBE,
            AddressBarUi.resolveLeadingMode("http://localhost:8080", hasFocus = false, incognitoMode = false)
        )
        assertEquals(
            AddressBarUi.LeadingMode.SEARCH,
            AddressBarUi.resolveLeadingMode("file:///android_asset/home.html", hasFocus = false, incognitoMode = false)
        )

        assertEquals("", AddressBarUi.formatAddressText("file:///android_asset/home.html"))
        assertEquals("", AddressBarUi.formatAddressText(null))
        assertEquals("https://pulse.example/news", AddressBarUi.formatAddressText("  https://pulse.example/news  "))

        assertEquals("1", AddressBarUi.formatTabCountLabel(0))
        assertEquals("4", AddressBarUi.formatTabCountLabel(4))
        assertEquals("99", AddressBarUi.formatTabCountLabel(99))
        assertEquals("99+", AddressBarUi.formatTabCountLabel(120))
    }

    @Test
    fun weatherModelsDefaultToHaldiaAndResolveConditionsAndHelpers() {
        assertEquals("Haldia", WeatherModels.DEFAULT_CITY.name)
        assertEquals("India", WeatherModels.DEFAULT_CITY.country)

        assertEquals(
            WeatherModels.ConditionKind.CLEAR_DAY,
            WeatherModels.classifyWmoCode(0, isDay = true)
        )
        assertEquals(
            WeatherModels.ConditionKind.CLEAR_NIGHT,
            WeatherModels.classifyWmoCode(0, isDay = false)
        )
        assertEquals(
            WeatherModels.ConditionKind.THUNDERSTORM,
            WeatherModels.classifyWmoCode(95, isDay = true)
        )
        assertEquals(
            WeatherModels.ConditionKind.RAIN,
            WeatherModels.classifyWmoCode(63, isDay = true)
        )
        assertEquals(
            WeatherModels.ConditionKind.FOG_MIST,
            WeatherModels.classifyWmoCode(45, isDay = false)
        )

        assertEquals("28°C", WeatherModels.formatTemperature(28.2, useFahrenheit = false))
        assertEquals("82°F", WeatherModels.formatTemperature(28.0, useFahrenheit = true))
        assertEquals("28°", WeatherModels.formatTempShort(28.2, useFahrenheit = false))
        assertEquals("SE", WeatherModels.windDirectionLabel(135))
        assertEquals("Good", WeatherModels.aqiCategory(42).first)
        assertEquals("High", WeatherModels.uvCategory(6.5))
        assertEquals("15:00", WeatherModels.extractClockTime("2026-11-28T15:00"))
        assertEquals(
            0.5f,
            WeatherModels.computeDaylightProgress(
                "2026-11-28T12:00",
                "2026-11-28T06:00",
                "2026-11-28T18:00"
            ),
            0.01f
        )
    }

    @Test
    fun weatherModelsParseForecastAqiAndGeocodingJson() {
        val forecastJson = """
            {
              "timezone": "Asia/Kolkata",
              "current": {
                "time": "2026-11-28T14:00",
                "temperature_2m": 27.4,
                "relative_humidity_2m": 64,
                "apparent_temperature": 29.1,
                "is_day": 1,
                "precipitation": 0.0,
                "weather_code": 2,
                "cloud_cover": 35,
                "surface_pressure": 1013.2,
                "wind_speed_10m": 11.5,
                "wind_direction_10m": 180,
                "wind_gusts_10m": 18.0,
                "dew_point_2m": 19.8,
                "visibility": 10000.0
              },
              "hourly": {
                "time": ["2026-11-28T14:00", "2026-11-28T15:00"],
                "temperature_2m": [27.4, 26.8],
                "weather_code": [2, 3],
                "precipitation_probability": [10, 20],
                "is_day": [1, 1]
              },
              "daily": {
                "time": ["2026-11-28", "2026-11-29"],
                "weather_code": [2, 61],
                "temperature_2m_max": [29.0, 26.5],
                "temperature_2m_min": [18.5, 19.0],
                "sunrise": ["2026-11-28T05:56", "2026-11-29T05:57"],
                "sunset": ["2026-11-28T16:54", "2026-11-29T16:54"],
                "uv_index_max": [6.1, 4.5],
                "precipitation_probability_max": [20, 75],
                "wind_speed_10m_max": [16.0, 22.0]
              }
            }
        """.trimIndent()
        val aqiJson = """
            {
              "current": {
                "us_aqi": 48,
                "pm2_5": 11.2,
                "pm10": 23.4
              }
            }
        """.trimIndent()
        val geoJson = """
            {
              "results": [
                {
                  "name": "Haldia",
                  "admin1": "West Bengal",
                  "country": "India",
                  "latitude": 22.0257,
                  "longitude": 88.0583,
                  "timezone": "Asia/Kolkata"
                }
              ]
            }
        """.trimIndent()

        val snap = WeatherModels.parseForecastResponse(WeatherModels.DEFAULT_CITY, forecastJson, aqiJson)
        assertEquals("Haldia", snap.city.name)
        assertEquals(27.4, snap.temperatureC, 0.01)
        assertEquals("Partly Cloudy", snap.conditionTitle)
        assertEquals("S", WeatherModels.windDirectionLabel(snap.windDirectionDeg))
        assertEquals(2, snap.hourly.size)
        assertEquals("Now", snap.hourly[0].hourLabel)
        assertEquals("15:00", snap.hourly[1].hourLabel)
        assertEquals(2, snap.daily.size)
        assertEquals("Today", snap.daily[0].dayLabel)
        assertEquals("Tomorrow", snap.daily[1].dayLabel)
        assertEquals(48, snap.usAqi)

        val cities = WeatherModels.parseGeocodingResponse(geoJson)
        assertEquals(1, cities.size)
        assertEquals("Haldia", cities[0].name)
        assertEquals("West Bengal, India", cities[0].displaySubtitle())
    }

    @Test
    fun weatherLottieAnimationsMapAllConditionsAndContainValidBodymovinAssets() {
        val assetPaths = WeatherModels.ConditionKind.values().map { kind ->
            val path = WeatherModels.lottieAssetPath(kind)
            assertTrue("Expected lottie_weather prefix for $kind", path.startsWith("lottie_weather/"))
            assertTrue("Expected .json extension for $kind", path.endsWith(".json"))
            val speed = WeatherModels.lottieSpeed(kind)
            assertTrue("Expected positive Lottie speed for $kind", speed in 0.5f..2.0f)
            kind to path
        }

        assertEquals(WeatherModels.ConditionKind.values().size, assetPaths.map { it.second }.toSet().size)

        val assetsRoot = listOf(File("src/main/assets"), File("app/src/main/assets")).firstOrNull { it.isDirectory }
        assertTrue("Expected Android assets directory to exist", assetsRoot != null)

        for ((kind, relPath) in assetPaths) {
            val file = File(assetsRoot, relPath)
            assertTrue("Missing Lottie asset for $kind at ${file.path}", file.isFile)
            val rawJson = file.readText()
            val parsed = WeatherModels.parseLottieJsonTree(rawJson)
            assertTrue("Invalid JSON object in ${file.name}", parsed != null)
            val root = parsed!!
            assertEquals("5.7.4", root["v"])
            assertEquals(200.0, (root["w"] as Number).toDouble(), 0.01)
            assertEquals(200.0, (root["h"] as Number).toDouble(), 0.01)
            assertTrue("Expected positive out-point in ${file.name}", (root["op"] as Number).toDouble() > 0.0)
            val layers = root["layers"] as? List<*>
            assertTrue("Expected non-empty multi-layer animation in ${file.name}", (layers?.size ?: 0) >= 3)
            assertTrue("Expected realistic gradient fills in ${file.name}", rawJson.contains("\"ty\": \"gf\""))
        }
    }

    @Test
    fun weatherModelsParseExpandedHourlyDailyAqiAndDateHelpers() {
        val forecastJson = """
            {
              "timezone": "Asia/Kolkata",
              "current": {
                "time": "2026-11-28T14:00",
                "temperature_2m": 27.4,
                "relative_humidity_2m": 64,
                "apparent_temperature": 29.1,
                "is_day": 1,
                "precipitation": 0.0,
                "weather_code": 2,
                "cloud_cover": 35,
                "surface_pressure": 1013.2,
                "wind_speed_10m": 11.5,
                "wind_direction_10m": 180,
                "wind_gusts_10m": 18.0,
                "dew_point_2m": 19.8,
                "visibility": 10000.0
              },
              "hourly": {
                "time": ["2026-11-28T14:00", "2026-11-28T20:00", "2026-11-29T09:00"],
                "temperature_2m": [27.4, 21.8, 24.5],
                "apparent_temperature": [29.1, 22.0, 25.0],
                "relative_humidity_2m": [64, 78, 70],
                "dew_point_2m": [19.8, 17.5, 18.1],
                "precipitation_probability": [10, 45, 75],
                "precipitation": [0.0, 0.4, 3.2],
                "weather_code": [2, 0, 63],
                "pressure_msl": [1013.2, 1014.5, 1011.0],
                "cloud_cover": [35, 10, 88],
                "visibility": [10000.0, 12000.0, 5500.0],
                "wind_speed_10m": [11.5, 9.0, 19.5],
                "wind_direction_10m": [180, 90, 225],
                "wind_gusts_10m": [18.0, 14.0, 31.0],
                "uv_index": [4.2, 0.0, 3.5],
                "is_day": [1, 0, 1]
              },
              "daily": {
                "time": ["2026-11-28", "2026-11-29"],
                "weather_code": [2, 63],
                "temperature_2m_max": [29.0, 26.5],
                "temperature_2m_min": [18.5, 19.0],
                "apparent_temperature_max": [31.2, 27.8],
                "apparent_temperature_min": [18.0, 19.2],
                "sunrise": ["2026-11-28T05:56", "2026-11-29T05:57"],
                "sunset": ["2026-11-28T16:54", "2026-11-29T16:54"],
                "uv_index_max": [6.1, 4.5],
                "precipitation_sum": [0.4, 8.6],
                "precipitation_probability_max": [45, 80],
                "wind_speed_10m_max": [16.0, 22.0],
                "wind_gusts_10m_max": [24.0, 36.0],
                "wind_direction_10m_dominant": [225, 135]
              }
            }
        """.trimIndent()
        val aqiJson = """
            {
              "current": { "us_aqi": 48, "pm2_5": 11.2, "pm10": 23.4 },
              "hourly": {
                "time": ["2026-11-28T14:00", "2026-11-28T20:00", "2026-11-29T09:00"],
                "us_aqi": [48, 56, 32],
                "pm2_5": [11.2, 14.1, 7.5],
                "pm10": [23.4, 28.0, 15.2]
              }
            }
        """.trimIndent()

        val snap = WeatherModels.parseForecastResponse(WeatherModels.DEFAULT_CITY, forecastJson, aqiJson)
        assertEquals(3, snap.hourly.size)
        assertEquals(WeatherModels.ConditionKind.CLEAR_NIGHT, snap.hourly[1].conditionKind)
        assertEquals(78, snap.hourly[1].humidityPct)
        assertEquals(56, snap.hourly[1].usAqi)
        assertEquals(14.1, snap.hourly[1].pm25 ?: 0.0, 0.01)

        assertEquals(WeatherModels.ConditionKind.RAIN, snap.hourly[2].conditionKind)
        assertEquals(3.2, snap.hourly[2].precipitationMm, 0.01)
        assertEquals(5.5, snap.hourly[2].visibilityKm, 0.01)
        assertEquals(31.0, snap.hourly[2].windGustsKmh, 0.01)
        assertEquals(32, snap.hourly[2].usAqi)

        val today = snap.daily[0]
        assertEquals(31.2, today.apparentMaxC, 0.01)
        assertEquals(24.0, today.windGustsMaxKmh, 0.01)
        assertEquals(225, today.windDirectionDomDeg)
        assertEquals(2, today.hourlyBreakdown.size)

        val tomorrow = snap.daily[1]
        assertEquals(8.6, tomorrow.precipitationSumMm, 0.01)
        assertEquals(36.0, tomorrow.windGustsMaxKmh, 0.01)
        assertEquals(1, tomorrow.hourlyBreakdown.size)
        assertEquals("09:00", tomorrow.hourlyBreakdown[0].hourLabel)

        assertEquals("10h 58m", WeatherModels.daylightDurationLabel("2026-11-28T05:56", "2026-11-28T16:54"))
        assertEquals("Sat, Nov 28", WeatherModels.formatIsoDateLabel("2026-11-28"))
    }

    @Test
    fun weatherAlertManagerDetectsExtremeConditionsAndStaysQuietInCalmWeather() {
        val calm = WeatherModels.WeatherSnapshot(
            city = WeatherModels.DEFAULT_CITY,
            temperatureC = 25.0,
            apparentTempC = 26.0,
            humidityPct = 55,
            dewPointC = 15.0,
            pressureHpa = 1014.0,
            windSpeedKmh = 12.0,
            windDirectionDeg = 180,
            windGustsKmh = 18.0,
            visibilityKm = 10.0,
            cloudCoverPct = 20,
            precipitationMm = 0.0,
            wmoCode = 0,
            isDay = true,
            usAqi = 42,
            pm25 = 9.0,
            pm10 = 18.0,
            hourly = listOf(
                WeatherModels.WeatherHourlyPoint(
                    isoTime = "2026-11-28T14:00",
                    hourLabel = "Now",
                    temperatureC = 25.0,
                    precipProbPct = 5,
                    wmoCode = 0,
                    isDay = true,
                    uvIndex = 5.0
                )
            ),
            daily = emptyList(),
            fetchedAtMs = 1000L,
            uvIndex = 5.0
        )
        assertTrue(WeatherAlertManager.evaluateExtremeAlerts(calm).isEmpty())

        val stormAndHeat = calm.copy(
            temperatureC = 41.2,
            apparentTempC = 44.0,
            wmoCode = 99,
            windGustsKmh = 88.0,
            usAqi = 215,
            hourly = listOf(
                calm.hourly.first().copy(
                    wmoCode = 99,
                    precipitationMm = 24.5,
                    windGustsKmh = 88.0,
                    uvIndex = 10.5,
                    visibilityKm = 0.6
                )
            )
        )
        val alerts = WeatherAlertManager.evaluateExtremeAlerts(stormAndHeat, useFahrenheit = true)
        val kinds = alerts.map { it.kind }.toSet()
        assertTrue(WeatherAlertManager.AlertKind.THUNDERSTORM in kinds)
        assertTrue(WeatherAlertManager.AlertKind.HEAVY_RAIN in kinds)
        assertTrue(WeatherAlertManager.AlertKind.EXTREME_HEAT in kinds)
        assertTrue(WeatherAlertManager.AlertKind.HIGH_WIND in kinds)
        assertTrue(WeatherAlertManager.AlertKind.AIR_QUALITY in kinds)
        assertTrue(WeatherAlertManager.AlertKind.EXTREME_UV in kinds)
        assertTrue(WeatherAlertManager.AlertKind.DENSE_FOG in kinds)
        assertEquals(WeatherAlertManager.AlertSeverity.SEVERE, alerts.first().severity)
        val heatAlert = alerts.first { it.kind == WeatherAlertManager.AlertKind.EXTREME_HEAT }
        assertTrue(heatAlert.message.contains("°F"))

        val freeze = calm.copy(
            temperatureC = -3.0,
            apparentTempC = -9.0,
            wmoCode = 66,
            hourly = emptyList()
        )
        val freezeAlerts = WeatherAlertManager.evaluateExtremeAlerts(freeze, useFahrenheit = false)
        assertEquals(1, freezeAlerts.size)
        assertEquals(WeatherAlertManager.AlertKind.FREEZE_ICE, freezeAlerts.first().kind)
        assertEquals(WeatherAlertManager.AlertSeverity.SEVERE, freezeAlerts.first().severity)
    }

    @Test
    fun deviceTransferProgressAndEtaHelpersWorkAccurately() {
        assertEquals(-1, DeviceConnectController.computeProgressPercent(0L, 0L))
        assertEquals(0, DeviceConnectController.computeProgressPercent(0L, 1000L))
        assertEquals(50, DeviceConnectController.computeProgressPercent(500L, 1000L))
        assertEquals(100, DeviceConnectController.computeProgressPercent(1500L, 1000L))

        assertEquals(1000L, DeviceConnectController.smoothSpeedBps(0L, 1000L))
        assertEquals(0L, DeviceConnectController.smoothSpeedBps(0L, 0L))
        val smoothed = DeviceConnectController.smoothSpeedBps(1000L, 2000L)
        assertTrue(smoothed in 1200L..1500L)

        assertEquals(
            "Calculating ETA...",
            DeviceConnectController.formatEstimatedRemaining(100L, 1000L, 0L)
        )
        assertEquals(
            "Finishing...",
            DeviceConnectController.formatEstimatedRemaining(1000L, 1000L, 5000L)
        )
        assertEquals(
            "< 1s remaining",
            DeviceConnectController.formatEstimatedRemaining(950L, 1000L, 5000L)
        )
        assertEquals(
            "10s remaining",
            DeviceConnectController.formatEstimatedRemaining(0L, 10_000L, 1_000L)
        )
        assertEquals(
            "2m 5s remaining",
            DeviceConnectController.formatEstimatedRemaining(0L, 125_000L, 1_000L)
        )
        assertEquals(
            "1h 5m remaining",
            DeviceConnectController.formatEstimatedRemaining(0L, 3_900_000L, 1_000L)
        )
    }
}
