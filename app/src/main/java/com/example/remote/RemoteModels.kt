package com.example.remote

enum class RemoteClientStatus {
    DISCONNECTED,
    WAITING_FOR_PC,
    CONNECTED
}

enum class PointerPreset(
    val label: String,
    val sensitivity: Float,
    val acceleration: Float,
    val scrollSpeed: Float
) {
    PRECISION("Precision", sensitivity = 0.85f, acceleration = 0.65f, scrollSpeed = 0.75f),
    BALANCED("Balanced", sensitivity = 1.35f, acceleration = 1.0f, scrollSpeed = 1.15f),
    FAST("Fast", sensitivity = 1.95f, acceleration = 1.45f, scrollSpeed = 1.75f),
    CUSTOM("Custom", sensitivity = 1.35f, acceleration = 1.0f, scrollSpeed = 1.15f)
}

data class RemoteAppShortcut(
    val id: String,
    val label: String,
    val command: String,
    val category: String = "System",
    val isBuiltIn: Boolean = true
)

data class ActiveWindowContext(
    val hwnd: Long = 0L,
    val focusHwnd: Long = 0L,
    val processName: String = "",
    val appName: String = "",
    val windowTitle: String = "",
    val documentName: String = "",
    val typingFocused: Boolean = false,
    val supportsUiaText: Boolean = false,
    val editorText: String = "",
    val selectionText: String = "",
    val isPassword: Boolean = false,
    val isReadOnly: Boolean = false,
    val textTruncated: Boolean = false
) {
    /**
     * Unique buffer key isolated per window handle, app, and active document/tab title.
     */
    val contextKey: String
        get() = when {
            hwnd == 0L && windowTitle.isBlank() && processName.isBlank() -> "none"
            else -> "$hwnd|${processName.lowercase()}|$documentName|$windowTitle"
        }

    val headerLabel: String
        get() {
            val app = appName.ifBlank { processName }
            val doc = documentName.ifBlank {
                windowTitle.takeIf { it.isNotBlank() && !it.equals(app, ignoreCase = true) }.orEmpty()
            }
            return when {
                app.isNotBlank() && doc.isNotBlank() -> "$app — $doc"
                app.isNotBlank() -> app
                doc.isNotBlank() -> doc
                else -> "Windows Active Window"
            }
        }
}

data class ExplorerFileEntry(
    val name: String,
    val path: String,
    val isDir: Boolean = false
)

data class ExplorerSelectionState(
    val currentFolder: String = "",
    val selectedFiles: List<ExplorerFileEntry> = emptyList(),
    val quickFolders: List<ExplorerFileEntry> = emptyList()
)

data class PcFsEntry(
    val name: String,
    val path: String,
    val isDir: Boolean = false,
    val sizeBytes: Long = 0L,
    val modifiedMs: Long = 0L
)

data class PcFileBrowserState(
    val currentPath: String = "",
    val parentPath: String = "",
    val entries: List<PcFsEntry> = emptyList(),
    val roots: List<ExplorerFileEntry> = emptyList(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null
)

data class RemoteSessionState(
    val status: RemoteClientStatus = RemoteClientStatus.DISCONNECTED,
    val pcHostAddress: String? = null,
    val pcName: String? = null,
    val rttLatencyMs: Long? = null,
    val pointerPreset: PointerPreset = PointerPreset.BALANCED,
    val sensitivity: Float = PointerPreset.BALANCED.sensitivity,
    val accelerationStrength: Float = PointerPreset.BALANCED.acceleration,
    val scrollSpeed: Float = PointerPreset.BALANCED.scrollSpeed,
    val hapticsEnabled: Boolean = true,
    val autoKeyboardOnFocus: Boolean = true,
    val instantLiveTyping: Boolean = true,
    val dynamicClipboardSync: Boolean = true,
    val isScreenSharingToPc: Boolean = false,
    val dynamicScreenSync: Boolean = false,
    val pcScreenFrameJpeg: ByteArray? = null,
    val pcScreenFrameSeq: Long = 0L,
    val pcTypingFocusDetected: Boolean = false,
    val focusedWindowHandle: Long = 0L,
    val activeWindow: ActiveWindowContext = ActiveWindowContext(),
    val explorerSelection: ExplorerSelectionState = ExplorerSelectionState(),
    val pcFileBrowser: PcFileBrowserState = PcFileBrowserState(),
    val leftButtonHeld: Boolean = false,
    val lastSyncedClipboard: String = "",
    val lastStatusNote: String = "",
    val apps: List<RemoteAppShortcut> = defaultRemoteApps()
)

fun defaultRemoteApps(): List<RemoteAppShortcut> = listOf(
    RemoteAppShortcut(id = "explorer", label = "Files", command = "explorer", category = "System"),
    RemoteAppShortcut(id = "browser", label = "Browser", command = "browser", category = "Web"),
    RemoteAppShortcut(id = "notepad", label = "Notepad", command = "notepad", category = "Work"),
    RemoteAppShortcut(id = "terminal", label = "Terminal", command = "terminal", category = "Tools"),
    RemoteAppShortcut(id = "calc", label = "Calculator", command = "calc", category = "Tools"),
    RemoteAppShortcut(id = "settings", label = "Settings", command = "settings", category = "System"),
    RemoteAppShortcut(id = "taskmgr", label = "Task Mgr", command = "taskmgr", category = "Tools"),
    RemoteAppShortcut(id = "snip", label = "Snipping", command = "snip", category = "Tools")
)
