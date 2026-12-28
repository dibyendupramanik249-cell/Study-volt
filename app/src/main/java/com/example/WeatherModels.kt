package com.example

import java.util.Locale
import kotlin.math.roundToInt

/**
 * Data models, WMO condition classification, dynamic atmospheric palettes,
 * and Open-Meteo JSON parsers for Pulse Horizon's live Weather UI.
 */
object WeatherModels {

    enum class ConditionKind {
        CLEAR_DAY,
        CLEAR_NIGHT,
        PARTLY_CLOUDY_DAY,
        PARTLY_CLOUDY_NIGHT,
        CLOUDY,
        FOG_MIST,
        DRIZZLE,
        RAIN,
        HEAVY_RAIN,
        THUNDERSTORM,
        SNOW
    }

    data class WeatherCityLocation(
        val name: String,
        val admin1: String,
        val country: String,
        val latitude: Double,
        val longitude: Double,
        val timezone: String = "auto"
    ) {
        fun cacheKey(): String = String.format(Locale.US, "%.3f_%.3f", latitude, longitude)

        fun displaySubtitle(): String {
            return listOf(admin1, country)
                .filter { it.isNotBlank() && !it.equals(name, ignoreCase = true) }
                .joinToString(", ")
                .ifBlank { country.ifBlank { "Live Forecast" } }
        }
    }

    data class WeatherHourlyPoint(
        val isoTime: String,
        val hourLabel: String,
        val temperatureC: Double,
        val precipProbPct: Int,
        val wmoCode: Int,
        val isDay: Boolean,
        val apparentTempC: Double = temperatureC,
        val humidityPct: Int = 0,
        val dewPointC: Double = 0.0,
        val precipitationMm: Double = 0.0,
        val pressureHpa: Double = 1013.0,
        val cloudCoverPct: Int = 0,
        val visibilityKm: Double = 10.0,
        val windSpeedKmh: Double = 0.0,
        val windDirectionDeg: Int = 0,
        val windGustsKmh: Double = 0.0,
        val uvIndex: Double = 0.0,
        val usAqi: Int? = null,
        val pm25: Double? = null,
        val pm10: Double? = null,
        val ozoneUgM3: Double? = null
    ) {
        val conditionKind: ConditionKind
            get() = classifyWmoCode(wmoCode, isDay)

        val conditionTitle: String
            get() = conditionLabel(wmoCode)
    }

    data class WeatherDailyPoint(
        val isoDate: String,
        val dayLabel: String,
        val minTempC: Double,
        val maxTempC: Double,
        val precipProbMaxPct: Int,
        val uvIndexMax: Double,
        val windSpeedMaxKmh: Double,
        val sunriseIso: String,
        val sunsetIso: String,
        val wmoCode: Int,
        val apparentMinC: Double = minTempC,
        val apparentMaxC: Double = maxTempC,
        val precipitationSumMm: Double = 0.0,
        val windGustsMaxKmh: Double = windSpeedMaxKmh,
        val windDirectionDomDeg: Int = 0,
        val hourlyBreakdown: List<WeatherHourlyPoint> = emptyList()
    ) {
        val conditionKind: ConditionKind
            get() = classifyWmoCode(wmoCode, isDay = true)

        val conditionTitle: String
            get() = conditionLabel(wmoCode)
    }

    data class WeatherSnapshot(
        val city: WeatherCityLocation,
        val temperatureC: Double,
        val apparentTempC: Double,
        val humidityPct: Int,
        val dewPointC: Double,
        val pressureHpa: Double,
        val windSpeedKmh: Double,
        val windDirectionDeg: Int,
        val windGustsKmh: Double,
        val visibilityKm: Double,
        val cloudCoverPct: Int,
        val precipitationMm: Double,
        val wmoCode: Int,
        val isDay: Boolean,
        val usAqi: Int?,
        val pm25: Double?,
        val pm10: Double?,
        val hourly: List<WeatherHourlyPoint>,
        val daily: List<WeatherDailyPoint>,
        val fetchedAtMs: Long,
        val currentTimeIso: String = "",
        val uvIndex: Double = 0.0,
        val ozoneUgM3: Double? = null
    ) {
        val conditionKind: ConditionKind
            get() = classifyWmoCode(wmoCode, isDay)

        val conditionTitle: String
            get() = conditionLabel(wmoCode)

        val todayHighC: Double
            get() = daily.firstOrNull()?.maxTempC ?: temperatureC

        val todayLowC: Double
            get() = daily.firstOrNull()?.minTempC ?: temperatureC

        val todayUvMax: Double
            get() = daily.firstOrNull()?.uvIndexMax ?: 0.0

        val todaySunrise: String
            get() = extractClockTime(daily.firstOrNull()?.sunriseIso)

        val todaySunset: String
            get() = extractClockTime(daily.firstOrNull()?.sunsetIso)

        val daylightProgress: Float
            get() = computeDaylightProgress(
                currentTimeIso,
                daily.firstOrNull()?.sunriseIso,
                daily.firstOrNull()?.sunsetIso
            )
    }

    data class WeatherPalette(
        val skyTop: Int,
        val skyMid: Int,
        val skyBottom: Int,
        val accent: Int,
        val cardBg: Int,
        val cardBorder: Int,
        val textPrimary: Int,
        val textSecondary: Int,
        val particlePrimary: Int,
        val particleSecondary: Int,
        val browserChromeBg: Int
    )

    private fun rgb(hexRgb: Int): Int = (0xFF shl 24) or (hexRgb and 0xFFFFFF)

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    val DEFAULT_CITY = WeatherCityLocation(
        name = "Haldia",
        admin1 = "West Bengal",
        country = "India",
        latitude = 22.0257,
        longitude = 88.0583,
        timezone = "Asia/Kolkata"
    )

    val PRESET_CITIES = listOf(
        DEFAULT_CITY,
        WeatherCityLocation("Kolkata", "West Bengal", "India", 22.5726, 88.3639, "Asia/Kolkata"),
        WeatherCityLocation("New Delhi", "Delhi", "India", 28.6139, 77.2090, "Asia/Kolkata"),
        WeatherCityLocation("Mumbai", "Maharashtra", "India", 19.0760, 72.8777, "Asia/Kolkata"),
        WeatherCityLocation("Bengaluru", "Karnataka", "India", 12.9716, 77.5946, "Asia/Kolkata"),
        WeatherCityLocation("London", "England", "United Kingdom", 51.5072, -0.1276, "Europe/London"),
        WeatherCityLocation("Tokyo", "Tokyo", "Japan", 35.6762, 139.6503, "Asia/Tokyo")
    )

    fun classifyWmoCode(wmoCode: Int, isDay: Boolean): ConditionKind {
        return when (wmoCode) {
            0, 1 -> if (isDay) ConditionKind.CLEAR_DAY else ConditionKind.CLEAR_NIGHT
            2 -> if (isDay) ConditionKind.PARTLY_CLOUDY_DAY else ConditionKind.PARTLY_CLOUDY_NIGHT
            3 -> ConditionKind.CLOUDY
            45, 48 -> ConditionKind.FOG_MIST
            51, 53, 55, 56, 57 -> ConditionKind.DRIZZLE
            61, 63, 80, 81 -> ConditionKind.RAIN
            65, 66, 67, 82 -> ConditionKind.HEAVY_RAIN
            71, 73, 75, 77, 85, 86 -> ConditionKind.SNOW
            95, 96, 99 -> ConditionKind.THUNDERSTORM
            else -> if (isDay) ConditionKind.PARTLY_CLOUDY_DAY else ConditionKind.PARTLY_CLOUDY_NIGHT
        }
    }

    fun conditionLabel(wmoCode: Int): String = when (wmoCode) {
        0 -> "Clear Sky"
        1 -> "Mainly Clear"
        2 -> "Partly Cloudy"
        3 -> "Overcast"
        45 -> "Foggy"
        48 -> "Rime Fog"
        51 -> "Light Drizzle"
        53 -> "Moderate Drizzle"
        55 -> "Dense Drizzle"
        56, 57 -> "Freezing Drizzle"
        61 -> "Light Rain"
        63 -> "Moderate Rain"
        65 -> "Heavy Rain"
        66, 67 -> "Freezing Rain"
        71 -> "Light Snow"
        73 -> "Moderate Snow"
        75 -> "Heavy Snow"
        77 -> "Snow Grains"
        80 -> "Light Showers"
        81 -> "Rain Showers"
        82 -> "Violent Showers"
        85, 86 -> "Snow Showers"
        95 -> "Thunderstorm"
        96, 99 -> "Severe Storm"
        else -> "Fair Weather"
    }

    fun lottieAssetPath(kind: ConditionKind): String = when (kind) {
        ConditionKind.CLEAR_DAY -> "lottie_weather/weather_clear_day.json"
        ConditionKind.CLEAR_NIGHT -> "lottie_weather/weather_clear_night.json"
        ConditionKind.PARTLY_CLOUDY_DAY -> "lottie_weather/weather_partly_cloudy_day.json"
        ConditionKind.PARTLY_CLOUDY_NIGHT -> "lottie_weather/weather_partly_cloudy_night.json"
        ConditionKind.CLOUDY -> "lottie_weather/weather_cloudy.json"
        ConditionKind.FOG_MIST -> "lottie_weather/weather_fog.json"
        ConditionKind.DRIZZLE -> "lottie_weather/weather_drizzle.json"
        ConditionKind.RAIN -> "lottie_weather/weather_rain.json"
        ConditionKind.HEAVY_RAIN -> "lottie_weather/weather_heavy_rain.json"
        ConditionKind.THUNDERSTORM -> "lottie_weather/weather_thunderstorm.json"
        ConditionKind.SNOW -> "lottie_weather/weather_snow.json"
    }

    fun lottieSpeed(kind: ConditionKind): Float = when (kind) {
        ConditionKind.HEAVY_RAIN -> 1.25f
        ConditionKind.THUNDERSTORM -> 1.15f
        ConditionKind.RAIN -> 1.1f
        ConditionKind.SNOW, ConditionKind.FOG_MIST -> 0.92f
        else -> 1.0f
    }

    fun resolvePalette(kind: ConditionKind): WeatherPalette {
        return when (kind) {
            ConditionKind.CLEAR_DAY -> WeatherPalette(
                skyTop = rgb(0x0B4F9C),
                skyMid = rgb(0x1D84D8),
                skyBottom = rgb(0x4FC3F7),
                accent = rgb(0xFDE047),
                cardBg = argb(114, 8, 24, 58),
                cardBorder = argb(122, 255, 255, 255),
                textPrimary = rgb(0xFFFFFF),
                textSecondary = rgb(0xE8F5FF),
                particlePrimary = rgb(0xFDE047),
                particleSecondary = rgb(0xFFFBEB),
                browserChromeBg = rgb(0x0B3F7A)
            )
            ConditionKind.CLEAR_NIGHT -> WeatherPalette(
                skyTop = rgb(0x04081A),
                skyMid = rgb(0x0C1638),
                skyBottom = rgb(0x1B2A5B),
                accent = rgb(0x7DD3FC),
                cardBg = argb(126, 10, 18, 46),
                cardBorder = argb(104, 148, 197, 255),
                textPrimary = rgb(0xF8FAFC),
                textSecondary = rgb(0xCBE4FF),
                particlePrimary = rgb(0xE0F2FE),
                particleSecondary = rgb(0x93C5FD),
                browserChromeBg = rgb(0x070F29)
            )
            ConditionKind.PARTLY_CLOUDY_DAY -> WeatherPalette(
                skyTop = rgb(0x144985),
                skyMid = rgb(0x2B74B5),
                skyBottom = rgb(0x65A3D4),
                accent = rgb(0xFCD34D),
                cardBg = argb(118, 10, 26, 58),
                cardBorder = argb(118, 255, 255, 255),
                textPrimary = rgb(0xFFFFFF),
                textSecondary = rgb(0xE8EFF8),
                particlePrimary = rgb(0xFCD34D),
                particleSecondary = argb(190, 255, 255, 255),
                browserChromeBg = rgb(0x123D70)
            )
            ConditionKind.PARTLY_CLOUDY_NIGHT -> WeatherPalette(
                skyTop = rgb(0x070D21),
                skyMid = rgb(0x142144),
                skyBottom = rgb(0x233663),
                accent = rgb(0x67E8F9),
                cardBg = argb(126, 12, 20, 46),
                cardBorder = argb(102, 165, 243, 252),
                textPrimary = rgb(0xF8FAFC),
                textSecondary = rgb(0xD5E0EE),
                particlePrimary = rgb(0xBAE6FD),
                particleSecondary = argb(135, 191, 219, 254),
                browserChromeBg = rgb(0x0C1530)
            )
            ConditionKind.CLOUDY -> WeatherPalette(
                skyTop = rgb(0x1E293B),
                skyMid = rgb(0x334155),
                skyBottom = rgb(0x475569),
                accent = rgb(0x38BDF8),
                cardBg = argb(132, 14, 21, 38),
                cardBorder = argb(102, 226, 232, 240),
                textPrimary = rgb(0xF8FAFC),
                textSecondary = rgb(0xD5E0EE),
                particlePrimary = argb(175, 226, 232, 240),
                particleSecondary = argb(120, 148, 163, 184),
                browserChromeBg = rgb(0x1A2436)
            )
            ConditionKind.FOG_MIST -> WeatherPalette(
                skyTop = rgb(0x1F2F3D),
                skyMid = rgb(0x3B4E5E),
                skyBottom = rgb(0x5B7083),
                accent = rgb(0x5EEAD4),
                cardBg = argb(134, 15, 26, 38),
                cardBorder = argb(106, 203, 213, 225),
                textPrimary = rgb(0xF8FAFC),
                textSecondary = rgb(0xD8E3EE),
                particlePrimary = argb(150, 226, 232, 240),
                particleSecondary = argb(95, 153, 246, 228),
                browserChromeBg = rgb(0x1D2C3A)
            )
            ConditionKind.DRIZZLE, ConditionKind.RAIN -> WeatherPalette(
                skyTop = rgb(0x0A1A33),
                skyMid = rgb(0x123159),
                skyBottom = rgb(0x1E4976),
                accent = rgb(0x38BDF8),
                cardBg = argb(132, 8, 20, 44),
                cardBorder = argb(106, 125, 211, 252),
                textPrimary = rgb(0xF8FAFC),
                textSecondary = rgb(0xCBEAFF),
                particlePrimary = rgb(0x7DD3FC),
                particleSecondary = rgb(0x38BDF8),
                browserChromeBg = rgb(0x0B203D)
            )
            ConditionKind.HEAVY_RAIN -> WeatherPalette(
                skyTop = rgb(0x061021),
                skyMid = rgb(0x0F2342),
                skyBottom = rgb(0x1B385C),
                accent = rgb(0x22D3EE),
                cardBg = argb(140, 6, 15, 34),
                cardBorder = argb(112, 56, 189, 248),
                textPrimary = rgb(0xF8FAFC),
                textSecondary = rgb(0xCBEAFF),
                particlePrimary = rgb(0xA5F3FC),
                particleSecondary = rgb(0x0EA5E9),
                browserChromeBg = rgb(0x08162C)
            )
            ConditionKind.THUNDERSTORM -> WeatherPalette(
                skyTop = rgb(0x090617),
                skyMid = rgb(0x171336),
                skyBottom = rgb(0x251F4E),
                accent = rgb(0xC084FC),
                cardBg = argb(142, 14, 11, 36),
                cardBorder = argb(116, 192, 132, 252),
                textPrimary = rgb(0xF8FAFC),
                textSecondary = rgb(0xE4DFFF),
                particlePrimary = rgb(0xE9D5FF),
                particleSecondary = rgb(0xFDE047),
                browserChromeBg = rgb(0x110D2B)
            )
            ConditionKind.SNOW -> WeatherPalette(
                skyTop = rgb(0x1A3554),
                skyMid = rgb(0x2D567D),
                skyBottom = rgb(0x6A97BD),
                accent = rgb(0xE0F2FE),
                cardBg = argb(122, 14, 30, 56),
                cardBorder = argb(132, 240, 249, 255),
                textPrimary = rgb(0xFFFFFF),
                textSecondary = rgb(0xE8F6FF),
                particlePrimary = rgb(0xFFFFFF),
                particleSecondary = rgb(0xBAE6FD),
                browserChromeBg = rgb(0x17304D)
            )
        }
    }

    fun formatTemperature(tempC: Double, useFahrenheit: Boolean): String {
        val v = if (useFahrenheit) (tempC * 9.0 / 5.0) + 32.0 else tempC
        val unit = if (useFahrenheit) "°F" else "°C"
        return "${v.roundToInt()}$unit"
    }

    fun formatTempShort(tempC: Double, useFahrenheit: Boolean): String {
        val v = if (useFahrenheit) (tempC * 9.0 / 5.0) + 32.0 else tempC
        return "${v.roundToInt()}°"
    }

    fun windDirectionLabel(degrees: Int): String {
        val dirs = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        val normalized = ((degrees % 360) + 360) % 360
        val idx = ((normalized + 22.5) / 45.0).toInt() % 8
        return dirs[idx]
    }

    fun uvCategory(uv: Double): String = when {
        uv < 3.0 -> "Low"
        uv < 6.0 -> "Moderate"
        uv < 8.0 -> "High"
        uv < 11.0 -> "Very High"
        else -> "Extreme"
    }

    fun aqiCategory(usAqi: Int?): Pair<String, Int> = when {
        usAqi == null -> "Unavailable" to rgb(0x94A3B8)
        usAqi <= 50 -> "Good" to rgb(0x34D399)
        usAqi <= 100 -> "Moderate" to rgb(0xFBBF24)
        usAqi <= 150 -> "Sensitive" to rgb(0xFB923C)
        usAqi <= 200 -> "Unhealthy" to rgb(0xF87171)
        else -> "Very Unhealthy" to rgb(0xC084FC)
    }

    fun extractClockTime(iso: String?): String {
        if (iso.isNullOrBlank()) return "--:--"
        val tIdx = iso.indexOf('T')
        return if (tIdx >= 0 && iso.length >= tIdx + 6) {
            iso.substring(tIdx + 1, tIdx + 6)
        } else {
            iso.takeLast(5)
        }
    }

    fun formatDayName(isoDate: String, index: Int): String {
        if (index == 0) return "Today"
        if (index == 1) return "Tomorrow"
        return try {
            val date = java.time.LocalDate.parse(isoDate)
            date.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Locale.US)
        } catch (_: Exception) {
            isoDate.takeLast(5)
        }
    }

    fun computeDaylightProgress(
        currentIso: String?,
        sunriseIso: String?,
        sunsetIso: String?
    ): Float {
        fun toMinutes(iso: String?): Int? {
            val hhmm = extractClockTime(iso)
            val parts = hhmm.split(":")
            if (parts.size != 2) return null
            val h = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            return h * 60 + m
        }
        val cur = toMinutes(currentIso) ?: return 0.5f
        val rise = toMinutes(sunriseIso) ?: return 0.5f
        val set = toMinutes(sunsetIso) ?: return 0.5f
        if (set <= rise) return 0.5f
        return ((cur - rise).toFloat() / (set - rise).toFloat()).coerceIn(0f, 1f)
    }

    fun daylightDurationLabel(sunriseIso: String?, sunsetIso: String?): String {
        fun toMinutes(iso: String?): Int? {
            val hhmm = extractClockTime(iso)
            val parts = hhmm.split(":")
            if (parts.size != 2) return null
            val h = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            return h * 60 + m
        }
        val rise = toMinutes(sunriseIso) ?: return "—"
        val set = toMinutes(sunsetIso) ?: return "—"
        val diff = (set - rise).coerceAtLeast(0)
        return "${diff / 60}h ${diff % 60}m"
    }

    fun formatIsoDateLabel(isoDate: String): String {
        return try {
            val date = java.time.LocalDate.parse(isoDate)
            val dow = date.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Locale.US)
            val mon = date.month.getDisplayName(java.time.format.TextStyle.SHORT, Locale.US)
            "$dow, $mon ${date.dayOfMonth}"
        } catch (_: Exception) {
            isoDate
        }
    }

    fun parseGeocodingResponse(json: String): List<WeatherCityLocation> {
        val root = asMap(MiniJson.parse(json)) ?: return emptyList()
        val results = asList(root["results"]) ?: return emptyList()
        val out = ArrayList<WeatherCityLocation>(results.size)
        for (raw in results) {
            val item = asMap(raw) ?: continue
            val name = asStr(item["name"]).trim()
            if (name.isEmpty()) continue
            out.add(
                WeatherCityLocation(
                    name = name,
                    admin1 = asStr(item["admin1"]).trim(),
                    country = asStr(item["country"]).trim(),
                    latitude = asDouble(item["latitude"], 0.0),
                    longitude = asDouble(item["longitude"], 0.0),
                    timezone = asStr(item["timezone"]).ifBlank { "auto" }
                )
            )
        }
        return out
    }

    fun parseForecastResponse(
        city: WeatherCityLocation,
        forecastJson: String,
        airQualityJson: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): WeatherSnapshot {
        val root = asMap(MiniJson.parse(forecastJson))
            ?: throw IllegalArgumentException("Invalid forecast JSON")
        val current = asMap(root["current"])
            ?: throw IllegalArgumentException("Missing current weather block")
        val currentIso = asStr(current["time"])

        data class HourlyAq(val usAqi: Int?, val pm25: Double?, val pm10: Double?, val ozone: Double?)
        var usAqi: Int? = null
        var pm25: Double? = null
        var pm10: Double? = null
        var ozoneUgM3: Double? = null
        val hourlyAqiMap = HashMap<String, HourlyAq>()
        if (!airQualityJson.isNullOrBlank()) {
            try {
                val aqRoot = asMap(MiniJson.parse(airQualityJson))
                val aqCurr = asMap(aqRoot?.get("current"))
                if (aqCurr != null) {
                    if (aqCurr["us_aqi"] != null) usAqi = asInt(aqCurr["us_aqi"], 0)
                    if (aqCurr["pm2_5"] != null) pm25 = asDouble(aqCurr["pm2_5"], 0.0)
                    if (aqCurr["pm10"] != null) pm10 = asDouble(aqCurr["pm10"], 0.0)
                    if (aqCurr["ozone"] != null) ozoneUgM3 = asDouble(aqCurr["ozone"], 0.0)
                }
                val aqHourly = asMap(aqRoot?.get("hourly"))
                val aqTimes = asList(aqHourly?.get("time"))
                val aqUsList = asList(aqHourly?.get("us_aqi"))
                val aqPm25List = asList(aqHourly?.get("pm2_5"))
                val aqPm10List = asList(aqHourly?.get("pm10"))
                val aqOzoneList = asList(aqHourly?.get("ozone"))
                if (aqTimes != null) {
                    for (i in aqTimes.indices) {
                        val tStr = asStr(aqTimes[i])
                        if (tStr.isNotEmpty()) {
                            val hAqi = aqUsList?.getOrNull(i)?.let { asInt(it, -1) }?.takeIf { it >= 0 }
                            val h25 = aqPm25List?.getOrNull(i)?.let { asDouble(it, -1.0) }?.takeIf { it >= 0.0 }
                            val h10 = aqPm10List?.getOrNull(i)?.let { asDouble(it, -1.0) }?.takeIf { it >= 0.0 }
                            val hO3 = aqOzoneList?.getOrNull(i)?.let { asDouble(it, -1.0) }?.takeIf { it >= 0.0 }
                            hourlyAqiMap[tStr] = HourlyAq(hAqi, h25, h10, hO3)
                        }
                    }
                }
            } catch (_: Exception) {}
        }

        val currHumidity = asInt(current["relative_humidity_2m"], 0)
        val currDew = asDouble(current["dew_point_2m"], 0.0)
        val currPressure = if (current["pressure_msl"] != null) {
            asDouble(current["pressure_msl"], 1013.0)
        } else {
            asDouble(current["surface_pressure"], 1013.0)
        }
        val currCloud = asInt(current["cloud_cover"], 0)
        val currVisKm = (asDouble(current["visibility"], 10000.0) / 1000.0).coerceAtLeast(0.1)
        val currWind = asDouble(current["wind_speed_10m"], 0.0)
        val currWindDir = asInt(current["wind_direction_10m"], 0)
        val currGusts = asDouble(current["wind_gusts_10m"], 0.0)

        val hourlyObj = asMap(root["hourly"])
        val allParsedHours = ArrayList<WeatherHourlyPoint>()
        val hourlyList = ArrayList<WeatherHourlyPoint>()
        if (hourlyObj != null) {
            val times = asList(hourlyObj["time"])
            val temps = asList(hourlyObj["temperature_2m"])
            val probs = asList(hourlyObj["precipitation_probability"])
            val codes = asList(hourlyObj["weather_code"])
            val isDays = asList(hourlyObj["is_day"])
            val appTemps = asList(hourlyObj["apparent_temperature"])
            val hums = asList(hourlyObj["relative_humidity_2m"])
            val dews = asList(hourlyObj["dew_point_2m"])
            val precips = asList(hourlyObj["precipitation"])
            val pressures = asList(hourlyObj["pressure_msl"])
            val clouds = asList(hourlyObj["cloud_cover"])
            val visList = asList(hourlyObj["visibility"])
            val winds = asList(hourlyObj["wind_speed_10m"])
            val windDirs = asList(hourlyObj["wind_direction_10m"])
            val gusts = asList(hourlyObj["wind_gusts_10m"])
            val uvs = asList(hourlyObj["uv_index"])
            if (times != null && temps != null) {
                var startIndex = 0
                val currentHourPrefix = currentIso.take(13)
                if (currentHourPrefix.isNotEmpty()) {
                    for (i in times.indices) {
                        if (asStr(times[i]).startsWith(currentHourPrefix)) {
                            startIndex = i
                            break
                        }
                    }
                }
                for (i in times.indices) {
                    val iso = asStr(times[i])
                    val tempVal = asDouble(temps.getOrNull(i), 0.0)
                    val label = if (i == startIndex) "Now" else extractClockTime(iso)
                    val aq = hourlyAqiMap[iso]
                    val visRaw = visList?.getOrNull(i)
                    val pt = WeatherHourlyPoint(
                        isoTime = iso,
                        hourLabel = label,
                        temperatureC = tempVal,
                        precipProbPct = asInt(probs?.getOrNull(i), 0),
                        wmoCode = asInt(codes?.getOrNull(i), 0),
                        isDay = asInt(isDays?.getOrNull(i), 1) == 1,
                        apparentTempC = asDouble(appTemps?.getOrNull(i), tempVal),
                        humidityPct = asInt(hums?.getOrNull(i), currHumidity),
                        dewPointC = asDouble(dews?.getOrNull(i), currDew),
                        precipitationMm = asDouble(precips?.getOrNull(i), 0.0),
                        pressureHpa = asDouble(pressures?.getOrNull(i), currPressure),
                        cloudCoverPct = asInt(clouds?.getOrNull(i), currCloud),
                        visibilityKm = if (visRaw != null) (asDouble(visRaw, 10000.0) / 1000.0).coerceAtLeast(0.1) else currVisKm,
                        windSpeedKmh = asDouble(winds?.getOrNull(i), currWind),
                        windDirectionDeg = asInt(windDirs?.getOrNull(i), currWindDir),
                        windGustsKmh = asDouble(gusts?.getOrNull(i), currGusts),
                        uvIndex = asDouble(uvs?.getOrNull(i), 0.0),
                        usAqi = aq?.usAqi ?: if (i == startIndex) usAqi else null,
                        pm25 = aq?.pm25 ?: if (i == startIndex) pm25 else null,
                        pm10 = aq?.pm10 ?: if (i == startIndex) pm10 else null,
                        ozoneUgM3 = aq?.ozone ?: if (i == startIndex) ozoneUgM3 else null
                    )
                    allParsedHours.add(pt)
                }
                val endIndex = minOf(allParsedHours.size, startIndex + 24)
                for (i in startIndex until endIndex) {
                    hourlyList.add(allParsedHours[i])
                }
            }
        }

        val hoursByDate = allParsedHours.groupBy { it.isoTime.take(10) }

        val dailyObj = asMap(root["daily"])
        val dailyList = ArrayList<WeatherDailyPoint>()
        if (dailyObj != null) {
            val dates = asList(dailyObj["time"])
            val codes = asList(dailyObj["weather_code"])
            val maxTemps = asList(dailyObj["temperature_2m_max"])
            val minTemps = asList(dailyObj["temperature_2m_min"])
            val appMax = asList(dailyObj["apparent_temperature_max"])
            val appMin = asList(dailyObj["apparent_temperature_min"])
            val sunrises = asList(dailyObj["sunrise"])
            val sunsets = asList(dailyObj["sunset"])
            val uvs = asList(dailyObj["uv_index_max"])
            val precipSums = asList(dailyObj["precipitation_sum"])
            val precipMax = asList(dailyObj["precipitation_probability_max"])
            val windMax = asList(dailyObj["wind_speed_10m_max"])
            val gustsMax = asList(dailyObj["wind_gusts_10m_max"])
            val windDom = asList(dailyObj["wind_direction_10m_dominant"])
            if (dates != null && maxTemps != null && minTemps != null) {
                val count = minOf(dates.size, 7)
                for (i in 0 until count) {
                    val isoDate = asStr(dates[i])
                    val minT = asDouble(minTemps.getOrNull(i), 0.0)
                    val maxT = asDouble(maxTemps.getOrNull(i), 0.0)
                    val wMax = asDouble(windMax?.getOrNull(i), 0.0)
                    dailyList.add(
                        WeatherDailyPoint(
                            isoDate = isoDate,
                            dayLabel = formatDayName(isoDate, i),
                            minTempC = minT,
                            maxTempC = maxT,
                            precipProbMaxPct = asInt(precipMax?.getOrNull(i), 0),
                            uvIndexMax = asDouble(uvs?.getOrNull(i), 0.0),
                            windSpeedMaxKmh = wMax,
                            sunriseIso = asStr(sunrises?.getOrNull(i)),
                            sunsetIso = asStr(sunsets?.getOrNull(i)),
                            wmoCode = asInt(codes?.getOrNull(i), 0),
                            apparentMinC = asDouble(appMin?.getOrNull(i), minT),
                            apparentMaxC = asDouble(appMax?.getOrNull(i), maxT),
                            precipitationSumMm = asDouble(precipSums?.getOrNull(i), 0.0),
                            windGustsMaxKmh = asDouble(gustsMax?.getOrNull(i), wMax),
                            windDirectionDomDeg = asInt(windDom?.getOrNull(i), 0),
                            hourlyBreakdown = hoursByDate[isoDate].orEmpty()
                        )
                    )
                }
            }
        }

        val tempC = asDouble(current["temperature_2m"], 0.0)
        val currIsDay = asInt(current["is_day"], 1) == 1
        val rawUv = if (current["uv_index"] != null) {
            asDouble(current["uv_index"], 0.0)
        } else {
            hourlyList.firstOrNull()?.uvIndex ?: 0.0
        }
        val currUv = if (currIsDay) rawUv.coerceAtLeast(0.0) else 0.0
        return WeatherSnapshot(
            city = city,
            temperatureC = tempC,
            apparentTempC = asDouble(current["apparent_temperature"], tempC),
            humidityPct = currHumidity,
            dewPointC = currDew,
            pressureHpa = currPressure,
            windSpeedKmh = currWind,
            windDirectionDeg = currWindDir,
            windGustsKmh = currGusts,
            visibilityKm = currVisKm,
            cloudCoverPct = currCloud,
            precipitationMm = asDouble(current["precipitation"], 0.0),
            wmoCode = asInt(current["weather_code"], 0),
            isDay = currIsDay,
            usAqi = usAqi,
            pm25 = pm25,
            pm10 = pm10,
            hourly = hourlyList,
            daily = dailyList,
            fetchedAtMs = nowMs,
            currentTimeIso = currentIso,
            uvIndex = currUv,
            ozoneUgM3 = ozoneUgM3
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun asMap(v: Any?): Map<String, Any?>? = v as? Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun asList(v: Any?): List<Any?>? = v as? List<Any?>

    private fun asStr(v: Any?): String = when (v) {
        null -> ""
        is String -> v
        else -> v.toString()
    }

    private fun asDouble(v: Any?, fallback: Double): Double = when (v) {
        is Number -> v.toDouble()
        is String -> v.toDoubleOrNull() ?: fallback
        else -> fallback
    }

    private fun asInt(v: Any?, fallback: Int): Int = when (v) {
        is Number -> v.toDouble().roundToInt()
        is String -> v.toIntOrNull() ?: v.toDoubleOrNull()?.roundToInt() ?: fallback
        else -> fallback
    }

    @Suppress("UNCHECKED_CAST")
    internal fun parseLottieJsonTree(json: String): Map<String, Any?>? =
        MiniJson.parse(json) as? Map<String, Any?>

    /**
     * Compact pure-Kotlin JSON parser so forecast/AQI/geocoding parsing works identically
     * on Android and in plain JVM unit tests without stub dependency issues.
     */
    private class MiniJson(private val src: String) {
        private var pos = 0

        companion object {
            fun parse(input: String): Any? = MiniJson(input).readValue()
        }

        private fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        private fun readValue(): Any? {
            skipWs()
            if (pos >= src.length) return null
            return when (val ch = src[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't', 'f' -> readBoolean()
                'n' -> readNull()
                '-', in '0'..'9' -> readNumber()
                else -> throw IllegalArgumentException("Unexpected char '$ch' at $pos")
            }
        }

        private fun readObject(): Map<String, Any?> {
            pos++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return map
            }
            while (pos < src.length) {
                skipWs()
                val key = readString()
                skipWs()
                if (pos < src.length && src[pos] == ':') pos++
                val value = readValue()
                map[key] = value
                skipWs()
                if (pos < src.length && src[pos] == ',') {
                    pos++
                } else if (pos < src.length && src[pos] == '}') {
                    pos++
                    break
                } else {
                    break
                }
            }
            return map
        }

        private fun readArray(): List<Any?> {
            pos++ // '['
            val list = ArrayList<Any?>()
            skipWs()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return list
            }
            while (pos < src.length) {
                list.add(readValue())
                skipWs()
                if (pos < src.length && src[pos] == ',') {
                    pos++
                } else if (pos < src.length && src[pos] == ']') {
                    pos++
                    break
                } else {
                    break
                }
            }
            return list
        }

        private fun readString(): String {
            if (pos < src.length && src[pos] == '"') pos++
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> if (pos < src.length) {
                        when (val esc = src[pos++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> if (pos + 4 <= src.length) {
                                val code = src.substring(pos, pos + 4).toIntOrNull(16) ?: 0
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            return sb.toString()
        }

        private fun readBoolean(): Boolean {
            return if (src.startsWith("true", pos)) {
                pos += 4
                true
            } else {
                pos += 5
                false
            }
        }

        private fun readNull(): Any? {
            pos += 4
            return null
        }

        private fun readNumber(): Double {
            val start = pos
            while (pos < src.length && src[pos] in "0123456789+-.eE") pos++
            return src.substring(start, pos).toDouble()
        }
    }
}
