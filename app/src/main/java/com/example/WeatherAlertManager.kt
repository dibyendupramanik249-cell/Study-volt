package com.example

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import androidx.core.app.NotificationCompat
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Real-time extreme weather evaluator, notification dispatcher, and background
 * JobScheduler coordinator for Pulse Horizon.
 */
object WeatherAlertManager {

    const val CHANNEL_ID = "pulse_horizon_weather_alerts"
    const val ACTION_OPEN_WEATHER = "com.example.ACTION_OPEN_WEATHER"
    const val EXTRA_ALERT_CITY = "weather_alert_city"
    const val PREF_ALERTS_ENABLED = "weather_alerts_enabled"
    private const val PREF_LAST_FINGERPRINT = "weather_alert_last_fp"
    private const val PREF_LAST_SENT_MS = "weather_alert_last_sent_ms"
    private const val ALERT_COOLDOWN_MS = 2 * 60 * 60 * 1000L
    private const val JOB_ID = 4720
    private const val NOTIFICATION_ID_BASE = 4820

    enum class AlertSeverity(val rank: Int, val label: String) {
        MODERATE(1, "ADVISORY"),
        HIGH(2, "WARNING"),
        SEVERE(3, "SEVERE")
    }

    enum class AlertKind {
        THUNDERSTORM,
        HEAVY_RAIN,
        EXTREME_HEAT,
        FREEZE_ICE,
        HIGH_WIND,
        AIR_QUALITY,
        EXTREME_UV,
        DENSE_FOG
    }

    data class WeatherAlert(
        val kind: AlertKind,
        val severity: AlertSeverity,
        val title: String,
        val message: String,
        val metricTag: String
    )

    fun isAlertsEnabled(prefs: SharedPreferences): Boolean {
        return prefs.getBoolean(PREF_ALERTS_ENABLED, false)
    }

    fun setAlertsEnabled(prefs: SharedPreferences, enabled: Boolean) {
        prefs.edit().putBoolean(PREF_ALERTS_ENABLED, enabled).apply()
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    /**
     * Pure-Kotlin meteorological threshold evaluation over current conditions
     * and the next 6 hours of forecast telemetry.
     */
    fun evaluateExtremeAlerts(
        snapshot: WeatherModels.WeatherSnapshot,
        useFahrenheit: Boolean = false
    ): List<WeatherAlert> {
        val alerts = ArrayList<WeatherAlert>(4)
        val next6Hours = snapshot.hourly.take(6)

        // 1. Severe Thunderstorm / Lightning
        val imminentStorm = next6Hours.firstOrNull { it.wmoCode in intArrayOf(95, 96, 99) }
        val currentSevereStorm = snapshot.wmoCode == 96 || snapshot.wmoCode == 99
        val imminentSevereStorm = imminentStorm != null && (imminentStorm.wmoCode == 96 || imminentStorm.wmoCode == 99)
        if (snapshot.wmoCode in intArrayOf(95, 96, 99) || imminentStorm != null) {
            val isSevere = currentSevereStorm || imminentSevereStorm
            val timing = if (snapshot.wmoCode in intArrayOf(95, 96, 99)) {
                "Active now"
            } else {
                "Expected around ${imminentStorm!!.hourLabel}"
            }
            val peakGust = maxOf(snapshot.windGustsKmh, next6Hours.maxOfOrNull { it.windGustsKmh } ?: 0.0).roundToInt()
            alerts += WeatherAlert(
                kind = AlertKind.THUNDERSTORM,
                severity = if (isSevere) AlertSeverity.SEVERE else AlertSeverity.HIGH,
                title = if (isSevere) "Severe Thunderstorm Warning" else "Thunderstorm Alert",
                message = "$timing in ${snapshot.city.name}. Lightning & gusts up to $peakGust km/h.",
                metricTag = "Storm · ${peakGust} km/h gusts"
            )
        }

        // 2. Heavy Rain / Downpour Risk
        val peakHourRainMm = next6Hours.maxOfOrNull { it.precipitationMm } ?: 0.0
        val heavyRainCode = snapshot.wmoCode in intArrayOf(65, 67, 82) ||
            next6Hours.any { it.wmoCode in intArrayOf(65, 67, 82) }
        if (heavyRainCode || snapshot.precipitationMm >= 10.0 || peakHourRainMm >= 10.0) {
            val peakMm = maxOf(snapshot.precipitationMm, peakHourRainMm)
            alerts += WeatherAlert(
                kind = AlertKind.HEAVY_RAIN,
                severity = if (peakMm >= 20.0 || snapshot.wmoCode == 82) AlertSeverity.SEVERE else AlertSeverity.HIGH,
                title = "Heavy Rain & Downpour Alert",
                message = "Intense rainfall (${String.format(Locale.US, "%.1f", peakMm)} mm/h) in ${snapshot.city.name}. Watch for localized flooding.",
                metricTag = "${String.format(Locale.US, "%.1f", peakMm)} mm/h"
            )
        }

        // 3. Extreme Heat
        val peakTempC = maxOf(snapshot.temperatureC, next6Hours.maxOfOrNull { it.temperatureC } ?: snapshot.temperatureC)
        val peakApparentC = maxOf(snapshot.apparentTempC, next6Hours.maxOfOrNull { it.apparentTempC } ?: snapshot.apparentTempC)
        if (peakTempC >= 40.0 || peakApparentC >= 42.0) {
            val tempStr = WeatherModels.formatTemperature(peakTempC, useFahrenheit)
            val feelsStr = WeatherModels.formatTemperature(peakApparentC, useFahrenheit)
            alerts += WeatherAlert(
                kind = AlertKind.EXTREME_HEAT,
                severity = if (peakTempC >= 44.0 || peakApparentC >= 46.0) AlertSeverity.SEVERE else AlertSeverity.HIGH,
                title = "Extreme Heat Advisory",
                message = "Dangerous heat in ${snapshot.city.name}: $tempStr (feels like $feelsStr). Stay hydrated and limit midday sun.",
                metricTag = "Feels $feelsStr"
            )
        }

        // 4. Freeze / Ice / Snow Storm
        val minTempC = minOf(snapshot.temperatureC, next6Hours.minOfOrNull { it.temperatureC } ?: snapshot.temperatureC)
        val freezingCode = snapshot.wmoCode in intArrayOf(56, 57, 66, 67, 75, 86) ||
            next6Hours.any { it.wmoCode in intArrayOf(56, 57, 66, 67, 75, 86) }
        if (freezingCode || minTempC <= 0.0 || snapshot.apparentTempC <= -4.0) {
            val lowStr = WeatherModels.formatTemperature(minTempC, useFahrenheit)
            alerts += WeatherAlert(
                kind = AlertKind.FREEZE_ICE,
                severity = if (snapshot.wmoCode in intArrayOf(66, 67, 75) || minTempC <= -8.0) AlertSeverity.SEVERE else AlertSeverity.HIGH,
                title = if (freezingCode) "Ice & Winter Storm Warning" else "Freeze Warning",
                message = "Sub-freezing conditions ($lowStr) in ${snapshot.city.name}. Slippery surfaces and icy travel possible.",
                metricTag = "Low $lowStr"
            )
        }

        // 5. Severe Wind / Gale Gusts
        val maxGust = maxOf(snapshot.windGustsKmh, next6Hours.maxOfOrNull { it.windGustsKmh } ?: 0.0)
        val maxWind = maxOf(snapshot.windSpeedKmh, next6Hours.maxOfOrNull { it.windSpeedKmh } ?: 0.0)
        if (maxGust >= 60.0 || maxWind >= 45.0) {
            alerts += WeatherAlert(
                kind = AlertKind.HIGH_WIND,
                severity = if (maxGust >= 85.0 || maxWind >= 65.0) AlertSeverity.SEVERE else AlertSeverity.HIGH,
                title = "High Wind & Gale Alert",
                message = "Strong winds in ${snapshot.city.name} with gusts reaching ${maxGust.roundToInt()} km/h (${WeatherModels.windDirectionLabel(snapshot.windDirectionDeg)}).",
                metricTag = "${maxGust.roundToInt()} km/h gusts"
            )
        }

        // 6. Unhealthy / Hazardous Air Quality
        val aqi = snapshot.usAqi
        if (aqi != null && aqi >= 151) {
            val (cat, _) = WeatherModels.aqiCategory(aqi)
            alerts += WeatherAlert(
                kind = AlertKind.AIR_QUALITY,
                severity = if (aqi >= 201) AlertSeverity.SEVERE else AlertSeverity.HIGH,
                title = "Poor Air Quality Alert (AQI $aqi)",
                message = "$cat air quality in ${snapshot.city.name}. Reduce prolonged outdoor exertion.",
                metricTag = "AQI $aqi · $cat"
            )
        }

        // 7. Extreme UV
        val peakUv = maxOf(snapshot.uvIndex, next6Hours.maxOfOrNull { it.uvIndex } ?: 0.0)
        if (peakUv >= 9.0) {
            alerts += WeatherAlert(
                kind = AlertKind.EXTREME_UV,
                severity = AlertSeverity.MODERATE,
                title = "Extreme UV Exposure Alert",
                message = "UV Index reaching ${String.format(Locale.US, "%.1f", peakUv)} in ${snapshot.city.name}. Seek shade and wear SPF.",
                metricTag = "UV ${String.format(Locale.US, "%.1f", peakUv)}"
            )
        }

        // 8. Dense Low-Visibility Fog
        val minVisKm = minOf(snapshot.visibilityKm, next6Hours.minOfOrNull { it.visibilityKm } ?: snapshot.visibilityKm)
        val isFogCode = snapshot.wmoCode in intArrayOf(45, 48)
        if (minVisKm <= 0.8 || (isFogCode && minVisKm <= 1.5)) {
            alerts += WeatherAlert(
                kind = AlertKind.DENSE_FOG,
                severity = AlertSeverity.MODERATE,
                title = "Dense Fog & Low Visibility",
                message = "Visibility dropping to ${String.format(Locale.US, "%.1f", minVisKm)} km in ${snapshot.city.name}. Drive with caution.",
                metricTag = "${String.format(Locale.US, "%.1f", minVisKm)} km vis"
            )
        }

        return alerts.sortedByDescending { it.severity.rank }
    }

    fun ensureChannel(context: Context) {
        val mgr = context.getSystemService(NotificationManager::class.java) ?: return
        if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Extreme Weather Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Real-time warnings for storms, extreme heat, freezing temperatures, high winds, and hazardous air quality."
                enableLights(true)
                lightColor = Color.parseColor("#38BDF8")
                enableVibration(true)
            }
            mgr.createNotificationChannel(channel)
        }
    }

    fun evaluateAndNotifyIfNeeded(
        context: Context,
        prefs: SharedPreferences,
        snapshot: WeatherModels.WeatherSnapshot,
        useFahrenheit: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): List<WeatherAlert> {
        val alerts = evaluateExtremeAlerts(snapshot, useFahrenheit)
        if (alerts.isEmpty()) return alerts
        if (!isAlertsEnabled(prefs) || !hasNotificationPermission(context)) return alerts

        val top = alerts.first()
        val fingerprint = "${snapshot.city.cacheKey()}|${top.kind.name}|${top.severity.name}"
        val prevFp = prefs.getString(PREF_LAST_FINGERPRINT, null)
        val prevMs = prefs.getLong(PREF_LAST_SENT_MS, 0L)
        if (fingerprint == prevFp && (nowMs - prevMs) < ALERT_COOLDOWN_MS) {
            return alerts
        }

        ensureChannel(context)
        val mgr = context.getSystemService(NotificationManager::class.java) ?: return alerts

        val tapIntent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_WEATHER
            putExtra(EXTRA_ALERT_CITY, snapshot.city.name)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            4721,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val extraCount = alerts.size - 1
        val bodyText = if (extraCount > 0) {
            "${top.message} (+$extraCount more advisory)"
        } else {
            top.message
        }
        val bigText = alerts.joinToString("\n") { "• ${it.title}: ${it.message}" }

        val accentColor = when (top.severity) {
            AlertSeverity.SEVERE -> Color.parseColor("#EF4444")
            AlertSeverity.HIGH -> Color.parseColor("#F59E0B")
            AlertSeverity.MODERATE -> Color.parseColor("#38BDF8")
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("${top.severity.label}: ${top.title}")
            .setContentText(bodyText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setSubText("${snapshot.city.name} · ${WeatherModels.formatTemperature(snapshot.temperatureC, useFahrenheit)}")
            .setColor(accentColor)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        mgr.notify(NOTIFICATION_ID_BASE + top.kind.ordinal, notification)
        prefs.edit()
            .putString(PREF_LAST_FINGERPRINT, fingerprint)
            .putLong(PREF_LAST_SENT_MS, nowMs)
            .apply()
        return alerts
    }

    fun syncBackgroundSchedule(context: Context, prefs: SharedPreferences) {
        try {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (!isAlertsEnabled(prefs)) {
                scheduler.cancel(JOB_ID)
                return
            }
            val existing = scheduler.allPendingJobs.any { it.id == JOB_ID }
            if (existing) return

            val component = ComponentName(context, WeatherAlertJobService::class.java)
            val job = JobInfo.Builder(JOB_ID, component)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(15 * 60 * 1000L)
                .build()
            scheduler.schedule(job)
        } catch (_: Exception) {
        }
    }
}
