package com.example

import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.WebView
import kotlin.math.ceil

/**
 * Zero-dependency audio playback speed & sleep timer helpers for local AudioTrack and WebView media.
 */
object MusicExtrasHelper {

    val SPEED_PRESETS = floatArrayOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
    val SLEEP_PRESET_MINUTES = intArrayOf(0, 15, 30, 45, 60)

    fun nextSpeed(current: Float): Float {
        val idx = SPEED_PRESETS.indexOfFirst { kotlin.math.abs(it - current) < 0.02f }
        return SPEED_PRESETS[if (idx < 0) 1 else (idx + 1) % SPEED_PRESETS.size]
    }

    fun formatSpeed(speed: Float): String {
        return if (speed == 1.0f || speed == 2.0f) "${speed.toInt()}.0x" else "${speed}x"
    }

    fun nextSleepMinutes(currentRemainingMin: Int): Int {
        if (currentRemainingMin <= 0) return SLEEP_PRESET_MINUTES[1]
        for (preset in SLEEP_PRESET_MINUTES) {
            if (preset > currentRemainingMin) return preset
        }
        return 0
    }

    fun applySpeedToAudioTrack(track: AudioTrack?, speed: Float) {
        if (track == null) return
        try {
            val params: PlaybackParams = try {
                track.playbackParams
            } catch (_: Exception) {
                PlaybackParams()
            }
            params.speed = speed.coerceIn(0.5f, 2.5f)
            track.playbackParams = params
        } catch (_: Exception) {}
    }

    fun applySpeedToWebMedia(webView: WebView?, speed: Float) {
        if (webView == null) return
        val clamped = speed.coerceIn(0.5f, 2.5f)
        try {
            webView.evaluateJavascript(
                "(function(){try{var m=document.querySelectorAll('audio,video');for(var i=0;i<m.length;i++){try{m[i].playbackRate=$clamped;}catch(_){}}}catch(_){}})()",
                null
            )
        } catch (_: Exception) {}
    }

    class SleepTimer(private val onExpired: () -> Unit) {
        private val handler = Handler(Looper.getMainLooper())
        private var endElapsedMs = 0L

        private val fireRunnable = Runnable {
            endElapsedMs = 0L
            onExpired()
        }

        fun setMinutes(minutes: Int) {
            handler.removeCallbacks(fireRunnable)
            if (minutes <= 0) {
                endElapsedMs = 0L
                return
            }
            val delayMs = minutes * 60_000L
            endElapsedMs = SystemClock.elapsedRealtime() + delayMs
            handler.postDelayed(fireRunnable, delayMs)
        }

        fun cancel() {
            handler.removeCallbacks(fireRunnable)
            endElapsedMs = 0L
        }

        fun remainingMinutes(): Int {
            if (endElapsedMs <= 0L) return 0
            val remMs = endElapsedMs - SystemClock.elapsedRealtime()
            if (remMs <= 0L) return 0
            return ceil(remMs / 60_000.0).toInt().coerceAtLeast(1)
        }

        fun describe(): String {
            val rem = remainingMinutes()
            return if (rem <= 0) "Off" else "${rem}m"
        }
    }
}
