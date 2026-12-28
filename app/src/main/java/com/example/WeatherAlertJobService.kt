package com.example

import android.app.job.JobParameters
import android.app.job.JobService
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Lightweight background JobService that periodically polls live Open-Meteo
 * weather for the saved city and triggers immediate push alerts when extreme
 * weather thresholds are met.
 */
class WeatherAlertJobService : JobService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        val prefs = getSharedPreferences("pulse_horizon", Context.MODE_PRIVATE)
        if (!WeatherAlertManager.isAlertsEnabled(prefs) || !WeatherAlertManager.hasNotificationPermission(this)) {
            return false
        }

        val repo = WeatherRepository(prefs)
        val city = repo.getSavedCity()
        val useFahrenheit = prefs.getBoolean("weather_use_fahrenheit", false)

        activeJob?.cancel()
        activeJob = scope.launch {
            var reschedule = false
            try {
                val res = repo.fetchWeather(city, forceRefresh = true)
                res.onSuccess { snap ->
                    WeatherAlertManager.evaluateAndNotifyIfNeeded(
                        context = applicationContext,
                        prefs = prefs,
                        snapshot = snap,
                        useFahrenheit = useFahrenheit
                    )
                }.onFailure {
                    reschedule = true
                }
            } catch (_: Exception) {
                reschedule = true
            } finally {
                jobFinished(params, reschedule)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        activeJob?.cancel()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
