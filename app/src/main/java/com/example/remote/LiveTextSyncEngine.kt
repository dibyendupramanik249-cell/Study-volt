package com.example.remote

/**
 * Result of computing the minimal edit operation between two text snapshots
 * for instant live transmission to the active Windows application.
 */
data class TextDiffEdit(
    val prefixLength: Int,
    val suffixLength: Int,
    val deletedCount: Int,
    val insertedText: String
) {
    val isNoOp: Boolean get() = deletedCount == 0 && insertedText.isEmpty()
    val isAtEnd: Boolean get() = suffixLength == 0
}

sealed interface LiveSyncAction {
    data object None : LiveSyncAction

    /**
     * Fast instant keystroke stream at the end of the active PC input
     * (backspaces followed by Unicode text / Enter newlines).
     */
    data class KeystrokePatch(
        val backspaces: Int,
        val textToType: String
    ) : LiveSyncAction

    /**
     * Full document/field replacement for mid-document edits, large pastes,
     * or multi-line cursor changes on writable non-truncated UIA inputs.
     */
    data class ReplaceAll(
        val fullText: String,
        val allowPasteFallback: Boolean
    ) : LiveSyncAction
}

data class EditorTextStats(
    val lines: Int,
    val words: Int,
    val characters: Int
)

/**
 * Pure Kotlin diff & transmission policy engine for the PulseBeam multi-line live synced editor.
 */
object LiveTextSyncEngine {
    const val MAX_INSTANT_KEYSTROKE_CHARS = 120
    const val MAX_INSTANT_BACKSPACES = 24
    const val ECHO_SUPPRESSION_MS = 950L

    fun computeDiff(previous: String, next: String): TextDiffEdit {
        if (previous == next) {
            return TextDiffEdit(
                prefixLength = previous.length,
                suffixLength = 0,
                deletedCount = 0,
                insertedText = ""
            )
        }

        val minLen = minOf(previous.length, next.length)
        var prefix = 0
        while (prefix < minLen && previous[prefix] == next[prefix]) {
            prefix++
        }

        var suffix = 0
        val maxSuffix = minLen - prefix
        while (
            suffix < maxSuffix &&
            previous[previous.length - 1 - suffix] == next[next.length - 1 - suffix]
        ) {
            suffix++
        }

        val deletedCount = previous.length - prefix - suffix
        val insertedText = next.substring(prefix, next.length - suffix)
        return TextDiffEdit(
            prefixLength = prefix,
            suffixLength = suffix,
            deletedCount = deletedCount,
            insertedText = insertedText
        )
    }

    /**
     * Normalizes CRLF/CR to LF so Android TextField diffs match Windows UIA snapshots reliably.
     */
    fun normalizeLineEndings(text: String): String =
        text.replace("\r\n", "\n").replace('\r', '\n')

    /**
     * Chooses the safest, lowest-latency way to transmit an edit immediately to Windows.
     */
    fun planTransmission(
        previous: String,
        next: String,
        supportsUiaText: Boolean,
        isPassword: Boolean,
        isReadOnly: Boolean,
        isTruncated: Boolean
    ): LiveSyncAction {
        if (isReadOnly) return LiveSyncAction.None

        val prevNorm = normalizeLineEndings(previous)
        val nextNorm = normalizeLineEndings(next)
        val diff = computeDiff(prevNorm, nextNorm)
        if (diff.isNoOp) return LiveSyncAction.None

        // Protected fields always stream pure keystrokes without ever doing full-text replacement
        if (isPassword) {
            return if (diff.deletedCount <= MAX_INSTANT_BACKSPACES &&
                diff.insertedText.length <= MAX_INSTANT_KEYSTROKE_CHARS
            ) {
                LiveSyncAction.KeystrokePatch(diff.deletedCount, diff.insertedText)
            } else {
                LiveSyncAction.None
            }
        }

        // Edits at the tail stream with zero clipboard touch and minimal latency
        if (diff.isAtEnd &&
            diff.deletedCount <= MAX_INSTANT_BACKSPACES &&
            diff.insertedText.length <= MAX_INSTANT_KEYSTROKE_CHARS
        ) {
            return LiveSyncAction.KeystrokePatch(
                backspaces = diff.deletedCount,
                textToType = diff.insertedText
            )
        }

        // Never overwrite a truncated (>4,000 char) PC document with a partial Android view
        if (isTruncated) {
            return if (diff.isAtEnd && diff.insertedText.isNotEmpty()) {
                LiveSyncAction.KeystrokePatch(
                    backspaces = diff.deletedCount.coerceAtMost(MAX_INSTANT_BACKSPACES),
                    textToType = diff.insertedText.take(MAX_INSTANT_KEYSTROKE_CHARS)
                )
            } else {
                LiveSyncAction.None
            }
        }

        // Mid-document edit or large paste: replace cleanly via UIA ValuePattern or Ctrl+A/Ctrl+V
        return if (supportsUiaText || diff.deletedCount > MAX_INSTANT_BACKSPACES || diff.insertedText.length > MAX_INSTANT_KEYSTROKE_CHARS) {
            LiveSyncAction.ReplaceAll(
                fullText = nextNorm,
                allowPasteFallback = true
            )
        } else {
            // Best-effort tail fallback for small non-UIA edits
            LiveSyncAction.KeystrokePatch(
                backspaces = diff.deletedCount,
                textToType = diff.insertedText
            )
        }
    }

    /**
     * Splits text on LF newlines so callers send Unicode text segments interleaved with VK_RETURN.
     */
    fun splitIntoKeystrokeLines(text: String): List<String> =
        normalizeLineEndings(text).split('\n')

    /**
     * Determines whether an incoming Windows UIA snapshot should overwrite the local Android buffer.
     */
    fun shouldAcceptRemoteSnapshot(
        localText: String,
        remoteText: String,
        nowMs: Long,
        lastLocalEditMs: Long,
        isPassword: Boolean,
        supportsUiaText: Boolean
    ): Boolean {
        if (isPassword || !supportsUiaText) return false
        val localNorm = normalizeLineEndings(localText)
        val remoteNorm = normalizeLineEndings(remoteText)
        if (localNorm == remoteNorm) return false
        if (localNorm.isEmpty() && remoteNorm.isNotEmpty()) return true
        return (nowMs - lastLocalEditMs) >= ECHO_SUPPRESSION_MS
    }

    fun computeStats(text: String): EditorTextStats {
        if (text.isEmpty()) return EditorTextStats(lines = 1, words = 0, characters = 0)
        val norm = normalizeLineEndings(text)
        val lines = norm.count { it == '\n' } + 1
        val words = norm.trim()
            .takeIf { it.isNotEmpty() }
            ?.split(Regex("\\s+"))
            ?.size ?: 0
        return EditorTextStats(lines = lines, words = words, characters = norm.length)
    }
}
