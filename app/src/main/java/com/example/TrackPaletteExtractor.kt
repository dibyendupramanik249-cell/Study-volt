package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class VisualizerColorPalette(
    val primary: Int,
    val secondary: Int,
    val accent: Int,
    val aura: Int = primary,
    val isFromArtwork: Boolean = false,
    val sourceLabel: String = "Track Palette"
)

/**
 * Extracts vivid, dark-stage-ready visualization color palettes from embedded album art,
 * web artwork URLs, or track metadata (title / artist / album / genre).
 */
object TrackPaletteExtractor {

    private const val HUE_BINS = 24
    private const val MAX_ART_DIM = 96

    fun extractFromUri(context: Context, uri: Uri, fallbackTitle: String? = null): VisualizerColorPalette {
        val retriever = MediaMetadataRetriever()
        var pfd: ParcelFileDescriptor? = null
        return try {
            if (uri.scheme == "content" || uri.scheme == "file") {
                try {
                    pfd = context.contentResolver.openFileDescriptor(uri, "r")
                } catch (_: Exception) {}
            }
            if (pfd != null) {
                retriever.setDataSource(pfd.fileDescriptor)
            } else {
                retriever.setDataSource(context, uri)
            }
            extractFromRetriever(retriever, fallbackTitle ?: uri.lastPathSegment)
        } catch (_: Exception) {
            paletteFromMetadata(
                title = fallbackTitle ?: uri.lastPathSegment,
                artist = null,
                album = null,
                genre = null,
                fallbackKey = uri.toString()
            )
        } finally {
            try { retriever.release() } catch (_: Exception) {}
            try { pfd?.close() } catch (_: Exception) {}
        }
    }

    fun extractFromSource(
        context: Context,
        url: String,
        headers: Map<String, String>? = null,
        fallbackTitle: String? = null
    ): VisualizerColorPalette {
        val parsed = runCatching { Uri.parse(url) }.getOrNull()
        if (parsed != null && !url.startsWith("http://") && !url.startsWith("https://")) {
            return extractFromUri(context, parsed, fallbackTitle)
        }
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(url, headers ?: emptyMap())
            extractFromRetriever(retriever, fallbackTitle ?: parsed?.lastPathSegment)
        } catch (_: Exception) {
            paletteFromMetadata(
                title = fallbackTitle ?: parsed?.lastPathSegment,
                artist = null,
                album = null,
                genre = null,
                fallbackKey = url
            )
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    fun extractFromWebMetadata(
        title: String?,
        artist: String?,
        album: String?,
        artworkUrl: String?
    ): VisualizerColorPalette {
        val label = buildDisplayLabel(title, artist, album, null)
        val artBytes = artworkUrl?.takeIf { it.isNotBlank() }?.let { fetchArtworkBytes(it) }
        if (artBytes != null && artBytes.isNotEmpty()) {
            decodeSampledBitmap(artBytes)?.let { bmp ->
                try {
                    return extractFromBitmap(bmp, label)
                } finally {
                    bmp.recycle()
                }
            }
        }
        return paletteFromMetadata(title, artist, album, null, artworkUrl)
    }

    private fun extractFromRetriever(
        retriever: MediaMetadataRetriever,
        fallbackTitle: String?
    ): VisualizerColorPalette {
        val title = runCatching {
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
        }.getOrNull()
        val artist = runCatching {
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
        }.getOrNull()
        val album = runCatching {
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
        }.getOrNull()
        val genre = runCatching {
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)
        }.getOrNull()

        val label = buildDisplayLabel(title, artist, album, fallbackTitle)
        val embedded = runCatching { retriever.embeddedPicture }.getOrNull()
        if (embedded != null && embedded.isNotEmpty()) {
            decodeSampledBitmap(embedded)?.let { bmp ->
                try {
                    return extractFromBitmap(bmp, label)
                } finally {
                    bmp.recycle()
                }
            }
        }
        return paletteFromMetadata(title ?: fallbackTitle, artist, album, genre, label)
    }

    fun extractFromBitmap(bitmap: Bitmap, sourceLabel: String = "Album Art"): VisualizerColorPalette {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) {
            return paletteFromMetadata(sourceLabel, null, null, null, sourceLabel)
        }
        val targetW = min(w, MAX_ART_DIM)
        val targetH = min(h, MAX_ART_DIM)
        val sampled = if (w > MAX_ART_DIM || h > MAX_ART_DIM) {
            Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        } else {
            bitmap
        }
        return try {
            val pixels = IntArray(sampled.width * sampled.height)
            sampled.getPixels(pixels, 0, sampled.width, 0, 0, sampled.width, sampled.height)
            extractFromPixels(pixels, sourceLabel)
        } finally {
            if (sampled !== bitmap) {
                sampled.recycle()
            }
        }
    }

    /**
     * Pure-Kotlin pixel palette extractor suitable for both Android Bitmaps and JVM tests.
     */
    fun extractFromPixels(pixels: IntArray, sourceLabel: String = "Album Art"): VisualizerColorPalette {
        if (pixels.isEmpty()) {
            return paletteFromMetadata(sourceLabel, null, null, null, sourceLabel)
        }

        val binScores = FloatArray(HUE_BINS)
        val binR = FloatArray(HUE_BINS)
        val binG = FloatArray(HUE_BINS)
        val binB = FloatArray(HUE_BINS)
        val binCounts = FloatArray(HUE_BINS)

        var totalR = 0f
        var totalG = 0f
        var totalB = 0f
        var totalWeight = 0f

        val hsv = FloatArray(3)
        val step = max(1, pixels.size / 2500)
        var idx = 0
        while (idx < pixels.size) {
            val argb = pixels[idx]
            idx += step
            val a = (argb ushr 24) and 0xFF
            if (a < 64) continue

            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF

            rgbToHsv(r, g, b, hsv)
            val sat = hsv[1]
            val value = hsv[2]

            totalR += r
            totalG += g
            totalB += b
            totalWeight += 1f

            // Skip near-black and near-white washed pixels when scoring vibrant hues
            if (value < 0.14f || (sat < 0.10f && value > 0.90f)) continue

            val bin = ((hsv[0] / 360f) * HUE_BINS).toInt().coerceIn(0, HUE_BINS - 1)
            val satWeight = 0.20f + sat * sat * 2.4f
            val valWeight = 1f - abs(value - 0.62f) * 0.7f
            val weight = max(0.05f, satWeight * valWeight)

            binScores[bin] += weight
            binR[bin] += r * weight
            binG[bin] += g * weight
            binB[bin] += b * weight
            binCounts[bin] += weight
        }

        var bestBin = -1
        var bestScore = 0f
        for (i in 0 until HUE_BINS) {
            if (binScores[i] > bestScore) {
                bestScore = binScores[i]
                bestBin = i
            }
        }

        if (bestBin < 0 || totalWeight <= 0f) {
            return paletteFromMetadata(sourceLabel, null, null, null, sourceLabel)
        }

        val primaryRaw = averageBinColor(bestBin, binR, binG, binB, binCounts)
        val primary = ensureStageVibrancy(primaryRaw, minSat = 0.56f, minVal = 0.76f)

        // Pick a secondary color at least ~45 degrees away on the hue wheel
        val primaryHsv = FloatArray(3)
        argbToHsv(primary, primaryHsv)

        var secondBin = -1
        var secondScore = 0f
        for (i in 0 until HUE_BINS) {
            if (binCounts[i] <= 0f) continue
            val binHue = (i + 0.5f) * (360f / HUE_BINS)
            val diff = hueDistance(primaryHsv[0], binHue)
            if (diff >= 42f && binScores[i] > secondScore) {
                secondScore = binScores[i]
                secondBin = i
            }
        }

        val secondary = if (secondBin >= 0 && secondScore >= bestScore * 0.14f) {
            ensureStageVibrancy(
                averageBinColor(secondBin, binR, binG, binB, binCounts),
                minSat = 0.55f,
                minVal = 0.78f
            )
        } else {
            hsvToArgb((primaryHsv[0] + 58f) % 360f, max(0.72f, primaryHsv[1]), 0.94f)
        }

        val secHsv = FloatArray(3)
        argbToHsv(secondary, secHsv)

        // Third color: either a third distinct bin or luminous complementary highlight
        var thirdBin = -1
        var thirdScore = 0f
        for (i in 0 until HUE_BINS) {
            if (binCounts[i] <= 0f) continue
            val binHue = (i + 0.5f) * (360f / HUE_BINS)
            if (hueDistance(primaryHsv[0], binHue) >= 42f &&
                hueDistance(secHsv[0], binHue) >= 42f &&
                binScores[i] > thirdScore
            ) {
                thirdScore = binScores[i]
                thirdBin = i
            }
        }

        val accent = if (thirdBin >= 0 && thirdScore >= bestScore * 0.10f) {
            ensureStageVibrancy(
                averageBinColor(thirdBin, binR, binG, binB, binCounts),
                minSat = 0.60f,
                minVal = 0.92f
            )
        } else {
            val midHue = ((primaryHsv[0] + 150f) % 360f)
            hsvToArgb(midHue, max(0.68f, primaryHsv[1] * 0.92f), 0.98f)
        }

        val aura = hsvToArgb(primaryHsv[0], min(0.95f, primaryHsv[1] * 1.05f), 0.52f)
        return VisualizerColorPalette(
            primary = primary,
            secondary = secondary,
            accent = accent,
            aura = aura,
            isFromArtwork = true,
            sourceLabel = sourceLabel
        )
    }

    /**
     * Synthesizes a harmonious palette purely from track metadata when artwork is absent.
     */
    fun paletteFromMetadata(
        title: String?,
        artist: String?,
        album: String?,
        genre: String?,
        fallbackKey: String? = null
    ): VisualizerColorPalette {
        val label = buildDisplayLabel(title, artist, album, fallbackKey)
        val combined = listOfNotNull(
            title?.trim()?.takeIf { it.isNotEmpty() },
            artist?.trim()?.takeIf { it.isNotEmpty() },
            album?.trim()?.takeIf { it.isNotEmpty() },
            genre?.trim()?.takeIf { it.isNotEmpty() },
            fallbackKey?.trim()?.takeIf { it.isNotEmpty() }
        ).joinToString("|")

        val hash = fnv1a32(combined.ifEmpty { "PulseHorizon" })
        val genreLower = (genre ?: "").lowercase()
        val genreBaseHue = when {
            "synth" in genreLower || "electro" in genreLower || "edm" in genreLower || "techno" in genreLower -> 196f
            "rock" in genreLower || "metal" in genreLower || "punk" in genreLower -> 8f
            "jazz" in genreLower || "soul" in genreLower || "blues" in genreLower -> 34f
            "hip" in genreLower || "rap" in genreLower || "trap" in genreLower -> 276f
            "chill" in genreLower || "lofi" in genreLower || "ambient" in genreLower -> 162f
            "pop" in genreLower || "dance" in genreLower -> 318f
            "class" in genreLower || "piano" in genreLower -> 218f
            else -> null
        }

        val hashOffset = (hash and 0xFFFF) / 65535f
        val baseHue = if (genreBaseHue != null) {
            (genreBaseHue + (hashOffset - 0.5f) * 34f + 360f) % 360f
        } else {
            hashOffset * 360f
        }

        val spread1 = 44f + (((hash ushr 16) and 0xFF) / 255f) * 42f
        val spread2 = 118f + (((hash ushr 24) and 0xFF) / 255f) * 48f

        val primary = hsvToArgb(baseHue, 0.84f, 0.96f)
        val secondary = hsvToArgb((baseHue + spread1) % 360f, 0.80f, 0.94f)
        val accent = hsvToArgb((baseHue + spread2) % 360f, 0.72f, 1.0f)
        val aura = hsvToArgb(baseHue, 0.88f, 0.50f)

        return VisualizerColorPalette(
            primary = primary,
            secondary = secondary,
            accent = accent,
            aura = aura,
            isFromArtwork = false,
            sourceLabel = label
        )
    }

    fun lerpPalette(from: VisualizerColorPalette, to: VisualizerColorPalette, fraction: Float): VisualizerColorPalette {
        val t = fraction.coerceIn(0f, 1f)
        if (t <= 0f) return from
        if (t >= 1f) return to
        return VisualizerColorPalette(
            primary = lerpArgb(from.primary, to.primary, t),
            secondary = lerpArgb(from.secondary, to.secondary, t),
            accent = lerpArgb(from.accent, to.accent, t),
            aura = lerpArgb(from.aura, to.aura, t),
            isFromArtwork = to.isFromArtwork,
            sourceLabel = to.sourceLabel
        )
    }

    fun lerpArgb(c1: Int, c2: Int, fraction: Float): Int {
        val t = fraction.coerceIn(0f, 1f)
        val a1 = (c1 ushr 24) and 0xFF
        val r1 = (c1 ushr 16) and 0xFF
        val g1 = (c1 ushr 8) and 0xFF
        val b1 = c1 and 0xFF

        val a2 = (c2 ushr 24) and 0xFF
        val r2 = (c2 ushr 16) and 0xFF
        val g2 = (c2 ushr 8) and 0xFF
        val b2 = c2 and 0xFF

        val a = (a1 + (a2 - a1) * t).roundToInt().coerceIn(0, 255)
        val r = (r1 + (r2 - r1) * t).roundToInt().coerceIn(0, 255)
        val g = (g1 + (g2 - g1) * t).roundToInt().coerceIn(0, 255)
        val b = (b1 + (b2 - b1) * t).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun buildDisplayLabel(
        title: String?,
        artist: String?,
        album: String?,
        fallback: String?
    ): String {
        val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() }
        val cleanArtist = artist?.trim()?.takeIf { it.isNotEmpty() }
        val cleanAlbum = album?.trim()?.takeIf { it.isNotEmpty() }
        return when {
            cleanArtist != null && cleanTitle != null -> "$cleanArtist • $cleanTitle"
            cleanTitle != null -> cleanTitle
            cleanAlbum != null -> cleanAlbum
            !fallback.isNullOrBlank() -> fallback.substringAfterLast('/').substringBefore('?').ifBlank { "Track Palette" }
            else -> "Track Palette"
        }
    }

    private fun averageBinColor(
        bin: Int,
        binR: FloatArray,
        binG: FloatArray,
        binB: FloatArray,
        binCounts: FloatArray
    ): Int {
        val w = max(1e-4f, binCounts[bin])
        val r = (binR[bin] / w).roundToInt().coerceIn(0, 255)
        val g = (binG[bin] / w).roundToInt().coerceIn(0, 255)
        val b = (binB[bin] / w).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun ensureStageVibrancy(argb: Int, minSat: Float, minVal: Float): Int {
        val hsv = FloatArray(3)
        argbToHsv(argb, hsv)
        val sat = if (hsv[1] < 0.08f) minSat else max(hsv[1], minSat).coerceAtMost(0.95f)
        val v = max(hsv[2], minVal).coerceIn(0.68f, 1.0f)
        return hsvToArgb(hsv[0], sat, v)
    }

    private fun hueDistance(h1: Float, h2: Float): Float {
        val d = abs(h1 - h2) % 360f
        return if (d > 180f) 360f - d else d
    }

    private fun fnv1a32(input: String): Int {
        var hash = -0x7ee3623b // 0x811c9dc5
        for (ch in input) {
            hash = hash xor ch.code
            hash *= 0x01000193
        }
        return hash
    }

    private fun argbToHsv(argb: Int, out: FloatArray) {
        rgbToHsv((argb ushr 16) and 0xFF, (argb ushr 8) and 0xFF, argb and 0xFF, out)
    }

    private fun rgbToHsv(r: Int, g: Int, b: Int, out: FloatArray) {
        val rf = r / 255f
        val gf = g / 255f
        val bf = b / 255f
        val cMax = max(rf, max(gf, bf))
        val cMin = min(rf, min(gf, bf))
        val delta = cMax - cMin

        val h = when {
            delta < 1e-5f -> 0f
            cMax == rf -> 60f * (((gf - bf) / delta) % 6f)
            cMax == gf -> 60f * (((bf - rf) / delta) + 2f)
            else -> 60f * (((rf - gf) / delta) + 4f)
        }
        out[0] = (h + 360f) % 360f
        out[1] = if (cMax < 1e-5f) 0f else (delta / cMax)
        out[2] = cMax
    }

    private fun hsvToArgb(hue: Float, sat: Float, value: Float): Int {
        val h = ((hue % 360f) + 360f) % 360f
        val s = sat.coerceIn(0f, 1f)
        val v = value.coerceIn(0f, 1f)
        val c = v * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = v - c

        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun decodeSampledBitmap(bytes: ByteArray): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sampleSize = 1
            while (bounds.outWidth / sampleSize > MAX_ART_DIM * 2 &&
                bounds.outHeight / sampleSize > MAX_ART_DIM * 2
            ) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchArtworkBytes(artworkUrl: String): ByteArray? {
        if (artworkUrl.startsWith("data:image/", ignoreCase = true)) {
            val comma = artworkUrl.indexOf(',')
            if (comma > 0 && artworkUrl.substring(0, comma).contains("base64", ignoreCase = true)) {
                return runCatching {
                    Base64.decode(artworkUrl.substring(comma + 1), Base64.DEFAULT)
                }.getOrNull()
            }
            return null
        }
        if (!artworkUrl.startsWith("http://") && !artworkUrl.startsWith("https://")) return null
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(artworkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 3500
                readTimeout = 3500
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0")
            }
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > 2 * 1024 * 1024) break // cap at 2 MB
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
        } catch (_: Exception) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }
}
