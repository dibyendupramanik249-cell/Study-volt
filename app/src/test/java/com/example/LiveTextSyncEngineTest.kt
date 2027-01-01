package com.example

import com.example.remote.LiveSyncAction
import com.example.remote.LiveTextSyncEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTextSyncEngineTest {

    @Test
    fun tailAppendUsesInstantKeystrokePatch() {
        val action = LiveTextSyncEngine.planTransmission(
            previous = "Hello",
            next = "Hello world\n",
            supportsUiaText = true,
            isPassword = false,
            isReadOnly = false,
            isTruncated = false
        )
        assertEquals(LiveSyncAction.KeystrokePatch(backspaces = 0, textToType = " world\n"), action)
    }

    @Test
    fun tailBackspaceUsesMinimalBackspaces() {
        val action = LiveTextSyncEngine.planTransmission(
            previous = "Hello!",
            next = "Hello",
            supportsUiaText = true,
            isPassword = false,
            isReadOnly = false,
            isTruncated = false
        )
        assertEquals(LiveSyncAction.KeystrokePatch(backspaces = 1, textToType = ""), action)
    }

    @Test
    fun midDocumentEditUsesFullReplacementOnWritableUiaField() {
        val action = LiveTextSyncEngine.planTransmission(
            previous = "Line 1\nLine 2\nLine 3",
            next = "Line 1\nLine TWO\nLine 3",
            supportsUiaText = true,
            isPassword = false,
            isReadOnly = false,
            isTruncated = false
        )
        assertEquals(
            LiveSyncAction.ReplaceAll(fullText = "Line 1\nLine TWO\nLine 3", allowPasteFallback = true),
            action
        )
    }

    @Test
    fun truncatedDocumentNeverTriggersDestructiveFullReplace() {
        val action = LiveTextSyncEngine.planTransmission(
            previous = "Alpha Beta Gamma",
            next = "Alpha ZETA Gamma",
            supportsUiaText = true,
            isPassword = false,
            isReadOnly = false,
            isTruncated = true
        )
        assertEquals(LiveSyncAction.None, action)
    }

    @Test
    fun passwordFieldStreamsKeystrokesAndNeverReplacesFullText() {
        val tail = LiveTextSyncEngine.planTransmission(
            previous = "sec",
            next = "secr",
            supportsUiaText = true,
            isPassword = true,
            isReadOnly = false,
            isTruncated = false
        )
        assertEquals(LiveSyncAction.KeystrokePatch(backspaces = 0, textToType = "r"), tail)

        val largePaste = "x".repeat(200)
        val blocked = LiveTextSyncEngine.planTransmission(
            previous = "",
            next = largePaste,
            supportsUiaText = true,
            isPassword = true,
            isReadOnly = false,
            isTruncated = false
        )
        assertEquals(LiveSyncAction.None, blocked)
    }

    @Test
    fun readOnlyFieldSuppressesAllTransmissions() {
        val action = LiveTextSyncEngine.planTransmission(
            previous = "abc",
            next = "abcd",
            supportsUiaText = true,
            isPassword = false,
            isReadOnly = true,
            isTruncated = false
        )
        assertEquals(LiveSyncAction.None, action)
    }

    @Test
    fun echoSuppressionProtectsRecentLocalEdits() {
        val now = 10_000L
        assertFalse(
            LiveTextSyncEngine.shouldAcceptRemoteSnapshot(
                localText = "Hello world",
                remoteText = "Hello wor",
                nowMs = now,
                lastLocalEditMs = now - 250L,
                isPassword = false,
                supportsUiaText = true
            )
        )
        assertTrue(
            LiveTextSyncEngine.shouldAcceptRemoteSnapshot(
                localText = "Hello world",
                remoteText = "Hello world from PC",
                nowMs = now,
                lastLocalEditMs = now - 1_500L,
                isPassword = false,
                supportsUiaText = true
            )
        )
    }

    @Test
    fun splitIntoKeystrokeLinesNormalizesCrLf() {
        assertEquals(listOf("One", "Two", "Three"), LiveTextSyncEngine.splitIntoKeystrokeLines("One\r\nTwo\nThree"))
    }

    @Test
    fun computeStatsCountsLinesWordsAndChars() {
        val stats = LiveTextSyncEngine.computeStats("First line\r\nSecond line here")
        assertEquals(2, stats.lines)
        assertEquals(5, stats.words)
        assertEquals("First line\nSecond line here".length, stats.characters)
    }
}
