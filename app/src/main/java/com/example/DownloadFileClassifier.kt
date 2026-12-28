package com.example

import java.net.URLDecoder
import java.util.Locale

/**
 * Pure-Kotlin helpers for classifying, naming, sniffing, and formatting universal downloads.
 */
object DownloadFileClassifier {

    enum class DownloadStatus {
        QUEUED,
        DOWNLOADING,
        PAUSED,
        COMPLETED,
        FAILED,
        CANCELLED
    }

    enum class FileCategory(val label: String) {
        VIDEO("Video"),
        AUDIO("Audio"),
        IMAGE("Image"),
        DOCUMENT("Document"),
        ARCHIVE("Archive"),
        APP("App"),
        OTHER("File")
    }

    data class DownloadProgressItem(
        val id: Long,
        val url: String,
        val fileName: String,
        val mimeType: String,
        val category: FileCategory,
        val status: DownloadStatus,
        val bytesDownloaded: Long = 0L,
        val totalBytes: Long = -1L,
        val speedBytesPerSec: Long = 0L,
        val errorMessage: String = "",
        val savedUriString: String = "",
        val savedFilePath: String = "",
        val createdAtMs: Long = System.currentTimeMillis(),
        val updatedAtMs: Long = System.currentTimeMillis()
    ) {
        val progressPercent: Int
            get() = when {
                status == DownloadStatus.COMPLETED -> 100
                totalBytes > 0L -> ((bytesDownloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                else -> -1
            }

        val isTerminal: Boolean
            get() = status == DownloadStatus.COMPLETED || status == DownloadStatus.CANCELLED
    }

    private val MIME_OVERRIDES = mapOf(
        "txt" to "text/plain",
        "log" to "text/plain",
        "md" to "text/markdown",
        "csv" to "text/csv",
        "json" to "application/json",
        "xml" to "text/xml",
        "html" to "text/html",
        "htm" to "text/html",
        "pdf" to "application/pdf",
        "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" to "application/vnd.ms-powerpoint",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "epub" to "application/epub+zip",
        "zip" to "application/zip",
        "rar" to "application/vnd.rar",
        "7z" to "application/x-7z-compressed",
        "tar" to "application/x-tar",
        "gz" to "application/gzip",
        "apk" to "application/vnd.android.package-archive",
        "mp3" to "audio/mpeg",
        "m4a" to "audio/mp4",
        "aac" to "audio/aac",
        "ogg" to "audio/ogg",
        "wav" to "audio/wav",
        "flac" to "audio/flac",
        "opus" to "audio/opus",
        "mp4" to "video/mp4",
        "m4v" to "video/mp4",
        "webm" to "video/webm",
        "mkv" to "video/x-matroska",
        "mov" to "video/quicktime",
        "avi" to "video/x-msvideo",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "png" to "image/png",
        "webp" to "image/webp",
        "gif" to "image/gif",
        "svg" to "image/svg+xml",
        "bmp" to "image/bmp"
    )

    private val EXT_FROM_MIME = mapOf(
        "application/pdf" to ".pdf",
        "application/zip" to ".zip",
        "application/x-zip-compressed" to ".zip",
        "application/gzip" to ".gz",
        "application/x-gzip" to ".gz",
        "application/vnd.rar" to ".rar",
        "application/x-7z-compressed" to ".7z",
        "application/vnd.android.package-archive" to ".apk",
        "application/msword" to ".doc",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to ".docx",
        "application/vnd.ms-excel" to ".xls",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to ".xlsx",
        "application/vnd.ms-powerpoint" to ".ppt",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" to ".pptx",
        "application/epub+zip" to ".epub",
        "application/json" to ".json",
        "text/csv" to ".csv",
        "text/plain" to ".txt",
        "text/html" to ".html",
        "video/mp4" to ".mp4",
        "video/webm" to ".webm",
        "video/x-matroska" to ".mkv",
        "video/quicktime" to ".mov",
        "audio/mpeg" to ".mp3",
        "audio/mp4" to ".m4a",
        "audio/ogg" to ".ogg",
        "audio/wav" to ".wav",
        "audio/flac" to ".flac",
        "image/jpeg" to ".jpg",
        "image/png" to ".png",
        "image/webp" to ".webp",
        "image/gif" to ".gif",
        "image/svg+xml" to ".svg"
    )

    fun mimeFromExtension(fileNameOrExt: String): String {
        val ext = fileNameOrExt.substringAfterLast('.', fileNameOrExt).trim().lowercase(Locale.US)
        return MIME_OVERRIDES[ext] ?: ""
    }

    fun extensionFromMime(mimeType: String): String {
        val bare = mimeType.substringBefore(';').trim().lowercase(Locale.US)
        return EXT_FROM_MIME[bare] ?: ""
    }

    fun categorize(mimeType: String, fileName: String): FileCategory {
        val m = mimeType.substringBefore(';').trim().lowercase(Locale.US)
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        return when {
            m.startsWith("video/") || ext in setOf("mp4", "mkv", "webm", "mov", "avi", "m4v") -> FileCategory.VIDEO
            m.startsWith("audio/") || ext in setOf("mp3", "m4a", "aac", "ogg", "wav", "flac", "opus") -> FileCategory.AUDIO
            m.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "svg") -> FileCategory.IMAGE
            m == "application/vnd.android.package-archive" || ext == "apk" -> FileCategory.APP
            m.contains("zip") || m.contains("rar") || m.contains("7z") || m.contains("tar") || m.contains("gzip") ||
                ext in setOf("zip", "rar", "7z", "tar", "gz", "tgz") -> FileCategory.ARCHIVE
            m == "application/pdf" || m.startsWith("text/") || m.contains("word") || m.contains("excel") ||
                m.contains("powerpoint") || m.contains("officedocument") || m == "application/json" ||
                ext in setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "json", "xml", "md", "epub") -> FileCategory.DOCUMENT
            else -> FileCategory.OTHER
        }
    }

    fun sanitizeFileName(raw: String): String {
        val cleaned = raw.trim()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[\\r\\n\\t\\u0000/\\\\:*?\"<>|]"), "_")
            .trim('.', ' ')
        return if (cleaned.isEmpty()) "download_${System.currentTimeMillis()}" else cleaned.take(120)
    }

    fun parseContentDispositionFilename(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val utf8Match = Regex("filename\\*\\s*=\\s*(?:UTF-8|utf-8)''([^;]+)", RegexOption.IGNORE_CASE)
            .find(header)?.groupValues?.getOrNull(1)
        if (!utf8Match.isNullOrBlank()) {
            val decoded = runCatching { URLDecoder.decode(utf8Match.trim(), "UTF-8") }.getOrDefault(utf8Match.trim())
            val sanitized = sanitizeFileName(decoded)
            if (sanitized.isNotEmpty()) return sanitized
        }
        val quotedMatch = Regex("filename\\s*=\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)
            .find(header)?.groupValues?.getOrNull(1)
        if (!quotedMatch.isNullOrBlank()) {
            val sanitized = sanitizeFileName(quotedMatch)
            if (sanitized.isNotEmpty()) return sanitized
        }
        val bareMatch = Regex("filename\\s*=\\s*([^;\\s]+)", RegexOption.IGNORE_CASE)
            .find(header)?.groupValues?.getOrNull(1)
        if (!bareMatch.isNullOrBlank()) {
            val sanitized = sanitizeFileName(bareMatch)
            if (sanitized.isNotEmpty()) return sanitized
        }
        return null
    }

    fun sniffMagicBytes(b: ByteArray, length: Int = b.size): Pair<String, String> {
        val len = minOf(length, b.size)
        if (len <= 0) return "" to ""
        fun at(i: Int, c: Char) = i < len && b[i] == c.code.toByte()

        val headText = try {
            String(b, 0, minOf(len, 64), Charsets.ISO_8859_1).trim().lowercase(Locale.US)
        } catch (_: Exception) { "" }
        if (headText.startsWith("<!doctype") || headText.startsWith("<html") || headText.startsWith("<head")) {
            return "text/html" to ".html"
        }

        return when {
            len > 12 && b[0] == 0x1A.toByte() && b[1] == 0x45.toByte() && b[2] == 0xDF.toByte() && b[3] == 0xA3.toByte() ->
                "video/webm" to ".webm"
            len > 12 && at(4, 'f') && at(5, 't') && at(6, 'y') && at(7, 'p') ->
                "video/mp4" to ".mp4"
            len > 4 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() ->
                "image/jpeg" to ".jpg"
            len > 8 && b[0] == 0x89.toByte() && at(1, 'P') && at(2, 'N') && at(3, 'G') ->
                "image/png" to ".png"
            len > 12 && at(0, 'R') && at(1, 'I') && at(2, 'F') && at(3, 'F') &&
                at(8, 'W') && at(9, 'E') && at(10, 'B') && at(11, 'P') ->
                "image/webp" to ".webp"
            len > 4 && at(0, 'G') && at(1, 'I') && at(2, 'F') ->
                "image/gif" to ".gif"
            len > 4 && at(0, '%') && at(1, 'P') && at(2, 'D') && at(3, 'F') ->
                "application/pdf" to ".pdf"
            len > 6 && at(0, 'R') && at(1, 'a') && at(2, 'r') && at(3, '!') ->
                "application/vnd.rar" to ".rar"
            len > 6 && b[0] == 0x37.toByte() && b[1] == 0x7A.toByte() && b[2] == 0xBC.toByte() && b[3] == 0xAF.toByte() ->
                "application/x-7z-compressed" to ".7z"
            len > 3 && b[0] == 0x1F.toByte() && b[1] == 0x8B.toByte() ->
                "application/gzip" to ".gz"
            len > 3 && at(0, 'P') && at(1, 'K') ->
                "application/zip" to ""
            len > 3 && at(0, 'I') && at(1, 'D') && at(2, '3') ->
                "audio/mpeg" to ".mp3"
            len > 2 && b[0] == 0xFF.toByte() && ((b[1].toInt() and 0xE0) == 0xE0) ->
                "audio/mpeg" to ".mp3"
            len > 4 && at(0, 'f') && at(1, 'L') && at(2, 'a') && at(3, 'C') ->
                "audio/flac" to ".flac"
            len > 3 && at(0, 'O') && at(1, 'g') && at(2, 'g') ->
                "audio/ogg" to ".ogg"
            len > 12 && at(0, 'R') && at(1, 'I') && at(2, 'F') && at(3, 'F') &&
                at(8, 'W') && at(9, 'A') && at(10, 'V') ->
                "audio/wav" to ".wav"
            else -> "" to ""
        }
    }

    /**
     * Resolves final `(fileName, mimeType)` from URL path, Content-Disposition, server MIME, and magic bytes.
     */
    fun resolveFileNameAndMime(
        url: String,
        contentDisposition: String?,
        serverMime: String?,
        hintMime: String? = null,
        sniffedMime: String = "",
        sniffedExt: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): Pair<String, String> {
        val bareServerMime = serverMime?.substringBefore(';')?.trim()?.lowercase(Locale.US)
            ?.takeIf { it.isNotEmpty() && it != "application/octet-stream" && it != "*/*" } ?: ""
        val bareHintMime = hintMime?.substringBefore(';')?.trim()?.lowercase(Locale.US)
            ?.takeIf { it.isNotEmpty() && it != "application/octet-stream" && it != "*/*" } ?: ""

        val cdName = parseContentDispositionFilename(contentDisposition)
        val urlPath = url.substringBefore('?').substringBefore('#')
        val rawUrlSegment = urlPath.substringAfterLast('/', "").trim()
        val urlName = if (rawUrlSegment.isNotEmpty() && rawUrlSegment.contains('.')) {
            val decoded = runCatching { URLDecoder.decode(rawUrlSegment, "UTF-8") }.getOrDefault(rawUrlSegment)
            sanitizeFileName(decoded)
        } else ""

        var baseName = when {
            !cdName.isNullOrBlank() -> cdName
            urlName.isNotBlank() && !urlName.endsWith(".php", ignoreCase = true) -> urlName
            else -> ""
        }

        val extFromName = baseName.substringAfterLast('.', "").lowercase(Locale.US)
        val mimeFromName = if (extFromName.isNotEmpty()) mimeFromExtension(extFromName) else ""

        val finalMime = when {
            sniffedMime.isNotEmpty() && !(sniffedMime == "application/zip" && mimeFromName.isNotEmpty()) -> sniffedMime
            mimeFromName.isNotEmpty() -> mimeFromName
            bareServerMime.isNotEmpty() -> bareServerMime
            bareHintMime.isNotEmpty() -> bareHintMime
            else -> "application/octet-stream"
        }

        val finalExt = when {
            sniffedExt.isNotEmpty() && (extFromName.isEmpty() || extFromName == "bin" || extFromName == "php") -> sniffedExt
            extFromName.length in 2..6 && extFromName != "bin" -> ".$extFromName"
            sniffedMime == "application/zip" && (extFromName.isEmpty() || extFromName == "bin") -> ".zip"
            else -> extensionFromMime(finalMime).ifEmpty { ".bin" }
        }

        if (baseName.isBlank()) {
            val catPrefix = when (categorize(finalMime, finalExt)) {
                FileCategory.VIDEO -> "Pulse_Video_"
                FileCategory.AUDIO -> "Pulse_Audio_"
                FileCategory.IMAGE -> "Pulse_Image_"
                else -> "Pulse_File_"
            }
            baseName = "$catPrefix$nowMs$finalExt"
        } else if (!baseName.contains('.') || baseName.endsWith(".bin", ignoreCase = true) || baseName.endsWith(".php", ignoreCase = true)) {
            val stem = baseName.substringBeforeLast('.', baseName)
            baseName = "$stem$finalExt"
        }

        return baseName to finalMime
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 0L) return ""
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
            mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
            kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
            else -> "$bytes B"
        }
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return ""
        return "${formatBytes(bytesPerSec)}/s"
    }

    fun formatEta(bytesDownloaded: Long, totalBytes: Long, speedBytesPerSec: Long): String {
        if (totalBytes <= 0L || speedBytesPerSec <= 0L || bytesDownloaded >= totalBytes) return ""
        val remSec = ((totalBytes - bytesDownloaded) / speedBytesPerSec).coerceAtLeast(1L)
        return when {
            remSec >= 3600L -> "${remSec / 3600L}h ${(remSec % 3600L) / 60L}m left"
            remSec >= 60L -> "${remSec / 60L}m ${remSec % 60L}s left"
            else -> "${remSec}s left"
        }
    }
}
