package com.example

import kotlin.math.abs

/**
 * Pure-Kotlin helpers for identifying local file audio sessions, formatting track
 * display names, clamping seek targets, and serializing mini-player state for home.html.
 */
object LocalMusicPlayerHelper {

    fun isLocalMusicUri(uri: String?): Boolean {
        if (uri.isNullOrBlank()) return false
        val trimmed = uri.trim().lowercase()
        return trimmed.startsWith("content://") || trimmed.startsWith("file://")
    }

    fun isLocalPlayerActive(
        musicDecoding: Boolean,
        autoTakeoverActive: Boolean,
        activeLocalUri: String?
    ): Boolean {
        return musicDecoding && !autoTakeoverActive && isLocalMusicUri(activeLocalUri)
    }

    fun clampSeekTargetMs(targetMs: Long, durationMs: Long): Long {
        val nonNegative = targetMs.coerceAtLeast(0L)
        return if (durationMs > 0L) nonNegative.coerceAtMost(durationMs) else nonNegative
    }

    fun formatTrackDisplayName(
        metadataTitle: String?,
        metadataArtist: String?,
        fileName: String?,
        uriString: String?
    ): String {
        val cleanTitle = metadataTitle?.trim().orEmpty()
        val cleanArtist = metadataArtist?.trim().orEmpty()
        if (cleanTitle.isNotEmpty()) {
            return if (cleanArtist.isNotEmpty() && !cleanTitle.contains(cleanArtist, ignoreCase = true)) {
                "$cleanTitle — $cleanArtist"
            } else {
                cleanTitle
            }
        }

        val cleanFile = stripAudioExtension(fileName?.trim().orEmpty())
        if (cleanFile.isNotEmpty()) {
            return cleanFile
        }

        val rawUri = uriString?.trim().orEmpty()
        if (rawUri.isNotEmpty()) {
            val withoutQuery = rawUri.substringBefore('?').substringBefore('#')
            val tail = withoutQuery.substringAfterLast('/')
            val decoded = percentDecode(tail)
                .substringAfterLast(':') // DocumentProvider primary:Music/song.mp3 -> Music/song.mp3
                .substringAfterLast('/')
            val cleaned = stripAudioExtension(decoded).trim()
            if (cleaned.isNotEmpty() && !cleaned.equals("audio", ignoreCase = true)) {
                return cleaned
            }
        }

        return "Local Audio"
    }

    private fun stripAudioExtension(name: String): String {
        if (name.isEmpty()) return ""
        val dot = name.lastIndexOf('.')
        if (dot <= 0) return name
        val ext = name.substring(dot + 1).lowercase()
        return if (ext in AUDIO_EXTENSIONS) name.substring(0, dot).trim() else name
    }

    private fun percentDecode(input: String): String {
        if (!input.contains('%')) return input
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch == '%' && i + 2 < input.length) {
                val hi = input[i + 1].digitToIntOrNull(16)
                val lo = input[i + 2].digitToIntOrNull(16)
                if (hi != null && lo != null) {
                    sb.append(((hi shl 4) or lo).toChar())
                    i += 3
                    continue
                }
            }
            sb.append(ch)
            i++
        }
        return sb.toString()
    }

    fun buildStateJson(
        active: Boolean,
        playing: Boolean,
        title: String,
        posMs: Long,
        durMs: Long,
        speed: Float
    ): String {
        val safeDur = durMs.coerceAtLeast(0L)
        val safePos = clampSeekTargetMs(posMs, safeDur)
        val safeSpeed = if (speed.isFinite()) speed.coerceIn(0.5f, 2.5f) else 1.0f
        val speedLabel = if (abs(safeSpeed - 1.0f) < 0.02f) {
            "1.0x"
        } else if (abs(safeSpeed - 2.0f) < 0.02f) {
            "2.0x"
        } else {
            "${safeSpeed}x"
        }
        return buildString(160) {
            append('{')
            append("\"active\":").append(active).append(',')
            append("\"playing\":").append(playing).append(',')
            append("\"title\":\"").append(escapeJson(title.ifBlank { "Local Audio" })).append("\",")
            append("\"posMs\":").append(safePos).append(',')
            append("\"durMs\":").append(safeDur).append(',')
            append("\"speed\":\"").append(escapeJson(speedLabel)).append('"')
            append('}')
        }
    }

    private fun escapeJson(value: String): String {
        val sb = StringBuilder(value.length + 8)
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '<' -> sb.append("\\u003C")
                '>' -> sb.append("\\u003E")
                else -> if (ch < ' ') {
                    sb.append(String.format("\\u%04x", ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        return sb.toString()
    }

    private val AUDIO_EXTENSIONS = setOf(
        "mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "wma", "amr", "3gp", "mp4", "webm", "mkv"
    )
}
