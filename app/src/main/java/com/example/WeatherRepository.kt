package com.example

import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Fetches live current, hourly, 7-day forecast, air quality, and city geocoding
 * from Open-Meteo (HTTPS, zero API key) with Haldia as the default city.
 */
class WeatherRepository(private val prefs: SharedPreferences) {

    private companion object {
        const val KEY_NAME = "weather_city_name"
        const val KEY_ADMIN1 = "weather_city_admin1"
        const val KEY_COUNTRY = "weather_city_country"
        const val KEY_LAT = "weather_city_lat"
        const val KEY_LON = "weather_city_lon"
        const val KEY_TZ = "weather_city_tz"
        const val CACHE_TTL_MS = 10 * 60 * 1000L
    }

    private val snapshotCache = ConcurrentHashMap<String, WeatherModels.WeatherSnapshot>()

    fun getSavedCity(): WeatherModels.WeatherCityLocation {
        val name = prefs.getString(KEY_NAME, null)?.trim().orEmpty()
        if (name.isEmpty()) return WeatherModels.DEFAULT_CITY
        val lat = prefs.getString(KEY_LAT, null)?.toDoubleOrNull()
            ?: runCatching { prefs.getFloat(KEY_LAT, Float.NaN).toDouble() }.getOrNull()?.takeIf { !it.isNaN() }
        val lon = prefs.getString(KEY_LON, null)?.toDoubleOrNull()
            ?: runCatching { prefs.getFloat(KEY_LON, Float.NaN).toDouble() }.getOrNull()?.takeIf { !it.isNaN() }
        if (lat == null || lon == null) return WeatherModels.DEFAULT_CITY
        return WeatherModels.WeatherCityLocation(
            name = name,
            admin1 = prefs.getString(KEY_ADMIN1, "") ?: "",
            country = prefs.getString(KEY_COUNTRY, "") ?: "",
            latitude = lat,
            longitude = lon,
            timezone = prefs.getString(KEY_TZ, "auto")?.ifBlank { "auto" } ?: "auto"
        )
    }

    fun saveCity(city: WeatherModels.WeatherCityLocation) {
        prefs.edit()
            .putString(KEY_NAME, city.name)
            .putString(KEY_ADMIN1, city.admin1)
            .putString(KEY_COUNTRY, city.country)
            .putString(KEY_LAT, city.latitude.toString())
            .putString(KEY_LON, city.longitude.toString())
            .putString(KEY_TZ, city.timezone)
            .apply()
    }

    fun getCachedSnapshot(city: WeatherModels.WeatherCityLocation): WeatherModels.WeatherSnapshot? {
        return snapshotCache[cacheKey(city)]
    }

    suspend fun fetchWeather(
        city: WeatherModels.WeatherCityLocation,
        forceRefresh: Boolean = false
    ): Result<WeatherModels.WeatherSnapshot> = withContext(Dispatchers.IO) {
        val key = cacheKey(city)
        val cached = snapshotCache[key]
        if (!forceRefresh && cached != null && (System.currentTimeMillis() - cached.fetchedAtMs) < CACHE_TTL_MS) {
            return@withContext Result.success(cached)
        }

        runCatching {
            val latStr = String.format(Locale.US, "%.4f", city.latitude)
            val lonStr = String.format(Locale.US, "%.4f", city.longitude)

            val forecastUrl = "https://api.open-meteo.com/v1/forecast" +
                "?latitude=$latStr&longitude=$lonStr" +
                "&current=temperature_2m,relative_humidity_2m,apparent_temperature,is_day," +
                "precipitation,rain,weather_code,cloud_cover,pressure_msl,surface_pressure," +
                "wind_speed_10m,wind_direction_10m,wind_gusts_10m,dew_point_2m,visibility,uv_index" +
                "&hourly=temperature_2m,relative_humidity_2m,dew_point_2m,apparent_temperature," +
                "precipitation_probability,precipitation,weather_code,pressure_msl,cloud_cover," +
                "visibility,wind_speed_10m,wind_direction_10m,wind_gusts_10m,uv_index,is_day" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min," +
                "apparent_temperature_max,apparent_temperature_min,sunrise,sunset," +
                "uv_index_max,precipitation_sum,precipitation_probability_max," +
                "wind_speed_10m_max,wind_gusts_10m_max,wind_direction_10m_dominant" +
                "&timezone=auto&forecast_days=7"

            val aqiUrl = "https://air-quality-api.open-meteo.com/v1/air-quality" +
                "?latitude=$latStr&longitude=$lonStr" +
                "&current=us_aqi,pm2_5,pm10,ozone" +
                "&hourly=us_aqi,pm2_5,pm10,ozone&timezone=auto&forecast_days=4"

            val forecastDeferred = async { httpGet(forecastUrl) }
            val aqiDeferred = async { runCatching { httpGet(aqiUrl) }.getOrNull() }

            val forecastBody = forecastDeferred.await()
            val aqiBody = aqiDeferred.await()
            val snapshot = WeatherModels.parseForecastResponse(city, forecastBody, aqiBody)
            snapshotCache[key] = snapshot
            snapshot
        }
    }

    suspend fun searchCities(query: String): Result<List<WeatherModels.WeatherCityLocation>> =
        withContext(Dispatchers.IO) {
            val clean = query.trim()
            if (clean.isEmpty()) return@withContext Result.success(WeatherModels.PRESET_CITIES)
            runCatching {
                val encoded = URLEncoder.encode(clean, "UTF-8")
                val url = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=6&language=en&format=json"
                val json = httpGet(url)
                WeatherModels.parseGeocodingResponse(json)
            }
        }

    private fun cacheKey(city: WeatherModels.WeatherCityLocation): String {
        return String.format(Locale.US, "%.3f_%.3f", city.latitude, city.longitude)
    }

    private fun httpGet(urlString: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 9000
            readTimeout = 9000
            setRequestProperty("User-Agent", "PulseHorizonBrowser/7.1 (Android)")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("Weather HTTP $code")
            }
            return body
        } finally {
            conn.disconnect()
        }
    }
}
