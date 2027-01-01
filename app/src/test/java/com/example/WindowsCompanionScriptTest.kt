package com.example

import com.example.remote.WindowsCompanionScript
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowsCompanionScriptTest {

    @Test
    fun buildCmdScriptEmbedsConnectionConfigAndProtocolHandlers() {
        val script = WindowsCompanionScript.buildCmdScript(
            hostIp = "192.168.43.1",
            tcpPort = 8766,
            udpPort = 8767,
            token = "tok_test_1234",
            e2eeKeyBase64 = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="
        )

        assertTrue(script.contains("192.168.43.1"))
        assertTrue(script.contains("8766"))
        assertTrue(script.contains("8767"))
        assertTrue(script.contains("tok_test_1234"))
        assertTrue(script.contains("MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="))

        // Core Windows safety & gesture handlers
        assertTrue(script.contains("EVENT_SYSTEM_FOREGROUND"))
        assertTrue(script.contains("SM_CXDRAG"))
        assertTrue(script.contains("ReleaseAllButtons"))

        // Context sync, file move, and PC file browser handlers
        assertTrue(script.contains("\"win_ctx\""))
        assertTrue(script.contains("\"set_text\""))
        assertTrue(script.contains("\"move_files\""))
        assertTrue(script.contains("\"fs_list\""))
        assertTrue(script.contains("\"fs_mkdir\""))
        assertTrue(script.contains("\"fs_rename\""))
        assertTrue(script.contains("\"fs_delete\""))
        assertTrue(script.contains("SendToRecycleBin"))
        assertTrue(script.contains("\"fs_open\""))
        assertTrue(script.contains("\"fs_entries\""))

        // Regression check against malformed PowerShell backtick-underscore interpolation
        assertFalse(script.contains("\$stem`_\$n"))
        assertFalse(script.contains("\$leaf`_\$n"))
    }
}
