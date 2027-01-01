package com.example

import com.example.data.FileStorageHelper
import com.example.remote.ActiveWindowContext
import com.example.remote.PointerPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteModelsAndProtocolTest {

    @Test
    fun activeWindowContextKeyIsolatesDifferentAppsAndDocuments() {
        val notepad = ActiveWindowContext(
            hwnd = 1001L,
            processName = "notepad.exe",
            appName = "Notepad",
            documentName = "notes.txt",
            windowTitle = "notes.txt - Notepad"
        )
        val wordpad = ActiveWindowContext(
            hwnd = 2002L,
            processName = "wordpad.exe",
            appName = "WordPad",
            documentName = "draft.rtf",
            windowTitle = "draft.rtf - WordPad"
        )
        val notepadOtherTab = notepad.copy(
            documentName = "todo.txt",
            windowTitle = "todo.txt - Notepad"
        )

        assertNotEquals(notepad.contextKey, wordpad.contextKey)
        assertNotEquals(notepad.contextKey, notepadOtherTab.contextKey)
        assertEquals("Notepad — notes.txt", notepad.headerLabel)
        assertEquals("WordPad — draft.rtf", wordpad.headerLabel)
    }

    @Test
    fun emptyActiveWindowUsesFallbackKeyAndHeader() {
        val empty = ActiveWindowContext()
        assertEquals("none", empty.contextKey)
        assertEquals("Windows Active Window", empty.headerLabel)
    }

    @Test
    fun pointerPresetsIncreaseFromPrecisionToFast() {
        assertTrue(PointerPreset.PRECISION.sensitivity < PointerPreset.BALANCED.sensitivity)
        assertTrue(PointerPreset.BALANCED.sensitivity < PointerPreset.FAST.sensitivity)
        assertTrue(PointerPreset.PRECISION.acceleration < PointerPreset.BALANCED.acceleration)
        assertTrue(PointerPreset.BALANCED.acceleration < PointerPreset.FAST.acceleration)
        assertTrue(PointerPreset.PRECISION.scrollSpeed < PointerPreset.BALANCED.scrollSpeed)
        assertTrue(PointerPreset.BALANCED.scrollSpeed < PointerPreset.FAST.scrollSpeed)
    }

    @Test
    fun sanitizeSubfolderPathRemovesTraversalAndNormalizesSlashes() {
        assertEquals("Docs/Work", FileStorageHelper.sanitizeSubfolderPath("Docs\\Work"))
        assertEquals("Safe/Folder", FileStorageHelper.sanitizeSubfolderPath("../Safe/./../Folder/"))
        assertEquals("", FileStorageHelper.sanitizeSubfolderPath("../../."))
        assertEquals("Projects/2027", FileStorageHelper.sanitizeSubfolderPath("  Projects / 2027  "))
    }
}
