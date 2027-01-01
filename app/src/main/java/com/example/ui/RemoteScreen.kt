package com.example.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.KeyboardHide
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.ScreenshotMonitor
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.StopScreenShare
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.HotspotStatus
import com.example.remote.LiveSyncAction
import com.example.remote.LiveTextSyncEngine
import com.example.remote.PointerPreset
import com.example.remote.RemoteAppShortcut
import com.example.remote.RemoteClientStatus
import com.example.remote.RemoteSessionState
import kotlin.math.abs
import kotlin.math.hypot

@Composable
fun RemoteScreen(
    hotspotStatus: HotspotStatus,
    remoteState: RemoteSessionState,
    onStartHotspot: () -> Unit,
    onOpenConnectGuide: () -> Unit,
    onMouseDelta: (dxPx: Float, dyPx: Float, dtMs: Long) -> Unit,
    onResetPointer: () -> Unit,
    onScroll: (wheelDelta: Int, horizontal: Boolean) -> Unit,
    onScrollDelta: (dxPx: Float, dyPx: Float) -> Unit = { _, _ -> },
    onClick: (button: String, action: String) -> Unit,
    onSendText: (String) -> Unit,
    onSendKey: (vkCode: Int, modifiers: List<String>) -> Unit,
    onLaunchApp: (RemoteAppShortcut) -> Unit,
    onSyncClipboardNow: () -> Unit,
    onSensitivityChanged: (Float) -> Unit,
    onAutoKeyboardChanged: (Boolean) -> Unit,
    onDynamicClipboardChanged: (Boolean) -> Unit,
    onClearPcTypingSignal: () -> Unit,
    onMovePcFiles: (sources: List<String>, destination: String, refreshPath: String?) -> Unit = { _, _, _ -> },
    onRequestWindowContextRefresh: () -> Unit = {},
    onPushWindowText: (text: String, replace: Boolean, silent: Boolean) -> Unit = { _, _, _ -> },
    onInstantLiveTypingChanged: (Boolean) -> Unit = {},
    onListPcDirectory: (path: String) -> Unit = {},
    onCreatePcFolder: (parent: String, name: String) -> Unit = { _, _ -> },
    onRenamePcEntry: (path: String, newName: String, refreshPath: String?) -> Unit = { _, _, _ -> },
    onDeletePcEntries: (paths: List<String>, refreshPath: String?) -> Unit = { _, _ -> },
    onOpenPcEntry: (path: String) -> Unit = {},
    onPresetSelected: (PointerPreset) -> Unit = {},
    onAccelerationChanged: (Float) -> Unit = {},
    onScrollSpeedChanged: (Float) -> Unit = {},
    onHapticsChanged: (Boolean) -> Unit = {},
    onCopyToPhone: (label: String, text: String) -> Unit = { _, _ -> },
    onLockPc: () -> Unit = {},
    onOpenStartMenu: () -> Unit = {},
    onToggleScreenShareToPc: () -> Unit = {},
    onDynamicScreenSyncChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val haptic = LocalHapticFeedback.current
    val focusRequester = remember { FocusRequester() }
    var keyboardActive by remember { mutableStateOf(false) }
    var dragLockActive by remember { mutableStateOf(false) }
    var selectTextMode by remember { mutableStateOf(false) }
    var showMovePcDialog by remember { mutableStateOf(false) }
    var showEditorDialog by remember { mutableStateOf(false) }
    var showPcBrowserDialog by remember { mutableStateOf(false) }
    var showFullscreenLiveView by remember { mutableStateOf(false) }
    var appSearchQuery by remember { mutableStateOf("") }
    var customCommand by remember { mutableStateOf("") }
    val activeWindow = remoteState.activeWindow
    val currentContextKey = activeWindow.contextKey
    val draftBuffersByWindow = remember { mutableStateMapOf<String, String>() }
    var trackedContextKey by remember { mutableStateOf(currentContextKey) }
    var editorValue by remember { mutableStateOf(TextFieldValue("")) }
    var lastLocalEditMs by remember { mutableStateOf(0L) }
    var lastTransmitLabel by remember { mutableStateOf("") }

    val tapHaptic: () -> Unit = {
        if (remoteState.hapticsEnabled) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
    val strongHaptic: () -> Unit = {
        if (remoteState.hapticsEnabled) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    val openAndroidKeyboard: () -> Unit = {
        keyboardActive = true
        onRequestWindowContextRefresh()
        runCatching { focusRequester.requestFocus() }
        keyboardController?.show()
    }

    val closeAndroidKeyboard = {
        keyboardActive = false
        keyboardController?.hide()
        onClearPcTypingSignal()
    }

    val toggleDragLock = {
        if (remoteState.status == RemoteClientStatus.CONNECTED) {
            strongHaptic()
            if (dragLockActive) {
                dragLockActive = false
                onClick("left", "up")
            } else {
                if (selectTextMode) {
                    selectTextMode = false
                    onClick("left", "up")
                }
                dragLockActive = true
                onClick("left", "drag_start")
            }
        }
    }

    val toggleSelectMode = {
        if (remoteState.status == RemoteClientStatus.CONNECTED) {
            strongHaptic()
            if (selectTextMode) {
                selectTextMode = false
                onClick("left", "up")
            } else {
                if (dragLockActive) {
                    dragLockActive = false
                    onClick("left", "up")
                }
                selectTextMode = true
                onClick("left", "select_down")
            }
        }
    }

    val handleThreeFingerGesture: (String) -> Unit = { gesture ->
        if (remoteState.status == RemoteClientStatus.CONNECTED) {
            strongHaptic()
            when (gesture) {
                "swipe_left" -> onSendKey(0x27, listOf("win", "ctrl"))   // Next virtual desktop
                "swipe_right" -> onSendKey(0x25, listOf("win", "ctrl"))  // Previous virtual desktop
                "swipe_up" -> onSendKey(0x09, listOf("win"))             // Task View (Win+Tab)
                "swipe_down" -> onSendKey(0x44, listOf("win"))           // Show Desktop (Win+D)
                "tap" -> onSendKey(0x09, listOf("alt"))                  // Alt+Tab
            }
        }
    }

    val openPcBrowser: () -> Unit = {
        showPcBrowserDialog = true
        onListPcDirectory(remoteState.pcFileBrowser.currentPath)
    }

    val pcBitmap = remember(remoteState.pcScreenFrameSeq) {
        remoteState.pcScreenFrameJpeg?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
        }
    }

    // Automatically clear stuck hold pills on disconnect or Windows auto-release
    LaunchedEffect(remoteState.status, remoteState.leftButtonHeld) {
        if (remoteState.status != RemoteClientStatus.CONNECTED) {
            dragLockActive = false
            selectTextMode = false
            showMovePcDialog = false
            showFullscreenLiveView = false
        } else if (!remoteState.leftButtonHeld && (dragLockActive || selectTextMode)) {
            dragLockActive = false
            selectTextMode = false
        }
    }

    // Isolate and swap the Android draft buffer whenever active Windows app/document changes
    LaunchedEffect(currentContextKey) {
        if (trackedContextKey != currentContextKey) {
            draftBuffersByWindow[trackedContextKey] = if (activeWindow.isPassword) "" else editorValue.text
            trackedContextKey = currentContextKey
            val swapped = when {
                activeWindow.isPassword -> ""
                activeWindow.supportsUiaText && activeWindow.editorText.isNotEmpty() ->
                    LiveTextSyncEngine.normalizeLineEndings(activeWindow.editorText)
                else -> draftBuffersByWindow[currentContextKey].orEmpty()
            }
            editorValue = TextFieldValue(swapped, selection = TextRange(swapped.length))
            lastLocalEditMs = 0L
            lastTransmitLabel = ""
        }
    }

    // Keep synced UIA editor updated for the active window without overwriting rapid local typing
    LaunchedEffect(currentContextKey, activeWindow.editorText, activeWindow.supportsUiaText, activeWindow.isPassword) {
        if (activeWindow.isPassword) {
            editorValue = TextFieldValue("")
            return@LaunchedEffect
        }
        val shouldSync = LiveTextSyncEngine.shouldAcceptRemoteSnapshot(
            localText = editorValue.text,
            remoteText = activeWindow.editorText,
            nowMs = System.currentTimeMillis(),
            lastLocalEditMs = lastLocalEditMs,
            isPassword = activeWindow.isPassword,
            supportsUiaText = activeWindow.supportsUiaText
        )
        if (shouldSync) {
            val remoteNorm = LiveTextSyncEngine.normalizeLineEndings(activeWindow.editorText)
            val nextCursor = editorValue.selection.end.coerceIn(0, remoteNorm.length)
            editorValue = TextFieldValue(remoteNorm, selection = TextRange(nextCursor))
            draftBuffersByWindow[currentContextKey] = remoteNorm
            lastTransmitLabel = "Synced from ${activeWindow.appName.ifBlank { "PC" }}"
        }
    }

    val handleEditorValueChange: (TextFieldValue) -> Unit = { updated ->
        val previousText = editorValue.text
        val nextText = LiveTextSyncEngine.normalizeLineEndings(updated.text)
        val clampedCursor = TextRange(
            updated.selection.start.coerceIn(0, nextText.length),
            updated.selection.end.coerceIn(0, nextText.length)
        )
        editorValue = updated.copy(text = nextText, selection = clampedCursor)
        if (!activeWindow.isPassword) {
            draftBuffersByWindow[currentContextKey] = nextText
        }

        if (remoteState.status == RemoteClientStatus.CONNECTED &&
            remoteState.instantLiveTyping &&
            previousText != nextText
        ) {
            lastLocalEditMs = System.currentTimeMillis()
            when (
                val action = LiveTextSyncEngine.planTransmission(
                    previous = previousText,
                    next = nextText,
                    supportsUiaText = activeWindow.supportsUiaText,
                    isPassword = activeWindow.isPassword,
                    isReadOnly = activeWindow.isReadOnly,
                    isTruncated = activeWindow.textTruncated
                )
            ) {
                LiveSyncAction.None -> Unit
                is LiveSyncAction.KeystrokePatch -> {
                    repeat(action.backspaces) {
                        onSendKey(0x08, emptyList())
                    }
                    if (action.textToType.isNotEmpty()) {
                        val lines = LiveTextSyncEngine.splitIntoKeystrokeLines(action.textToType)
                        lines.forEachIndexed { idx, segment ->
                            if (segment.isNotEmpty()) onSendText(segment)
                            if (idx < lines.lastIndex) onSendKey(0x0D, emptyList())
                        }
                    }
                    lastTransmitLabel = if (activeWindow.isPassword) {
                        "Private streaming active"
                    } else {
                        "Sent instantly"
                    }
                }
                is LiveSyncAction.ReplaceAll -> {
                    onPushWindowText(action.fullText, action.allowPasteFallback, true)
                    lastTransmitLabel = "Live synced full text"
                }
            }
        }
    }

    val handlePullLatestFromPc: () -> Unit = {
        lastLocalEditMs = 0L
        lastTransmitLabel = "Pulling latest…"
        onRequestWindowContextRefresh()
    }

    val handlePushFullText: (String) -> Unit = { fullText ->
        tapHaptic()
        lastLocalEditMs = System.currentTimeMillis()
        onPushWindowText(fullText, true, false)
        lastTransmitLabel = "Pushed full text"
    }

    val handleClearEditor: () -> Unit = {
        tapHaptic()
        if (remoteState.status == RemoteClientStatus.CONNECTED &&
            remoteState.instantLiveTyping &&
            !activeWindow.isPassword &&
            !activeWindow.isReadOnly &&
            !activeWindow.textTruncated
        ) {
            lastLocalEditMs = System.currentTimeMillis()
            if (activeWindow.supportsUiaText) {
                onPushWindowText("", true, true)
            } else {
                repeat(editorValue.text.length.coerceAtMost(LiveTextSyncEngine.MAX_INSTANT_BACKSPACES)) {
                    onSendKey(0x08, emptyList())
                }
            }
            lastTransmitLabel = "Cleared"
        }
        editorValue = TextFieldValue("")
        draftBuffersByWindow[currentContextKey] = ""
    }

    LaunchedEffect(remoteState.pcTypingFocusDetected, remoteState.autoKeyboardOnFocus) {
        if (remoteState.autoKeyboardOnFocus &&
            remoteState.pcTypingFocusDetected &&
            remoteState.status == RemoteClientStatus.CONNECTED
        ) {
            keyboardActive = true
            runCatching { focusRequester.requestFocus() }
            keyboardController?.show()
        }
    }

    if (showMovePcDialog && remoteState.explorerSelection.selectedFiles.isNotEmpty()) {
        PcDestinationPickerDialog(
            title = "Move ${remoteState.explorerSelection.selectedFiles.size} PC item(s)",
            subtitle = remoteState.explorerSelection.selectedFiles.joinToString(", ") { it.name },
            currentPath = remoteState.explorerSelection.currentFolder,
            quickRoots = remoteState.explorerSelection.quickFolders,
            onDismiss = { showMovePcDialog = false },
            onConfirm = { destination ->
                val sources = remoteState.explorerSelection.selectedFiles.map { it.path }
                showMovePcDialog = false
                onMovePcFiles(sources, destination, null)
            }
        )
    }

    if (showEditorDialog) {
        ActiveWindowEditorDialog(
            activeWindow = activeWindow,
            appIcon = iconForRemoteApp(activeWindow.processName),
            editorValue = editorValue,
            isConnected = remoteState.status == RemoteClientStatus.CONNECTED,
            instantLiveTyping = remoteState.instantLiveTyping,
            lastTransmitLabel = lastTransmitLabel,
            onDismiss = { showEditorDialog = false },
            onValueChange = handleEditorValueChange,
            onInstantLiveTypingChanged = onInstantLiveTypingChanged,
            onPullLatest = handlePullLatestFromPc,
            onPushFullText = handlePushFullText,
            onSendKey = onSendKey,
            onCopyToPhone = { text -> onCopyToPhone("Editor text", text) },
            onClearEditor = handleClearEditor
        )
    }

    if (showPcBrowserDialog) {
        PcFileBrowserDialog(
            browserState = remoteState.pcFileBrowser,
            isConnected = remoteState.status == RemoteClientStatus.CONNECTED,
            onDismiss = { showPcBrowserDialog = false },
            onNavigate = onListPcDirectory,
            onCreateFolder = onCreatePcFolder,
            onRenameEntry = onRenamePcEntry,
            onMoveEntries = onMovePcFiles,
            onDeleteEntries = onDeletePcEntries,
            onOpenEntry = onOpenPcEntry
        )
    }

    if (showFullscreenLiveView && pcBitmap != null) {
        FullscreenLiveViewDialog(
            pcBitmap = pcBitmap,
            isConnected = remoteState.status == RemoteClientStatus.CONNECTED,
            dragLockActive = dragLockActive,
            selectTextMode = selectTextMode,
            onDismiss = { showFullscreenLiveView = false },
            onToggleDrag = toggleDragLock,
            onToggleSelect = toggleSelectMode,
            onOpenKeyboard = openAndroidKeyboard,
            onMouseDelta = onMouseDelta,
            onResetPointer = onResetPointer,
            onClick = { btn, act ->
                tapHaptic()
                onClick(btn, act)
            }
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 760.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "remote_status_bar") {
            RemoteStatusBanner(
                hotspotStatus = hotspotStatus,
                remoteState = remoteState,
                onStartHotspot = onStartHotspot,
                onOpenConnectGuide = onOpenConnectGuide
            )
        }

        item(key = "remote_app_launcher") {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Apps,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Touch App Launcher",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        if (remoteState.lastStatusNote.isNotBlank()) {
                            Text(
                                text = remoteState.lastStatusNote,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalButton(
                            onClick = onOpenStartMenu,
                            enabled = remoteState.status == RemoteClientStatus.CONNECTED,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("remote_start_button")
                        ) {
                            Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Start", maxLines = 1, softWrap = false)
                        }
                        FilledTonalButton(
                            onClick = openPcBrowser,
                            enabled = remoteState.status == RemoteClientStatus.CONNECTED,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1.1f)
                                .height(48.dp)
                                .testTag("browse_pc_files_button")
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("PC Files", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = onLockPc,
                            enabled = remoteState.status == RemoteClientStatus.CONNECTED,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("remote_lock_pc_button")
                        ) {
                            Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Lock", maxLines = 1, softWrap = false)
                        }
                    }

                    OutlinedTextField(
                        value = appSearchQuery,
                        onValueChange = { appSearchQuery = it },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        placeholder = { Text("Search installed & Store apps…") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("app_search_input")
                    )

                    val filteredApps = remember(remoteState.apps, appSearchQuery) {
                        val q = appSearchQuery.trim().lowercase()
                        if (q.isEmpty()) remoteState.apps
                        else remoteState.apps.filter {
                            it.label.lowercase().contains(q) || it.command.lowercase().contains(q)
                        }
                    }

                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filteredApps, key = { it.id }) { app ->
                            Surface(
                                onClick = { onLaunchApp(app) },
                                enabled = remoteState.status == RemoteClientStatus.CONNECTED,
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .width(88.dp)
                                    .height(74.dp)
                                    .testTag("launch_app_${app.id}")
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = iconForRemoteApp(app.command),
                                        contentDescription = "Open ${app.label}",
                                        tint = if (remoteState.status == RemoteClientStatus.CONNECTED) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = app.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = customCommand,
                            onValueChange = { customCommand = it },
                            placeholder = { Text("Run app or URL on PC (e.g. code, winword)") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("custom_app_input")
                        )
                        FilledTonalButton(
                            onClick = {
                                val cmd = customCommand.trim()
                                if (cmd.isNotEmpty()) {
                                    onLaunchApp(
                                        RemoteAppShortcut(
                                            id = "custom",
                                            label = cmd,
                                            command = cmd,
                                            isBuiltIn = false
                                        )
                                    )
                                    customCommand = ""
                                }
                            },
                            enabled = remoteState.status == RemoteClientStatus.CONNECTED && customCommand.isNotBlank(),
                            modifier = Modifier
                                .height(56.dp)
                                .testTag("custom_app_launch_button")
                        ) {
                            Text("Open")
                        }
                    }
                }
            }
        }

        item(key = "remote_trackpad") {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (remoteState.status == RemoteClientStatus.CONNECTED) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.TouchApp,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Precision Touchpad",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        Text(
                            text = "1-tap Click • 2-finger Scroll/Right • 3-finger Desktop/Alt+Tab",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(start = 8.dp)
                        )
                    }

                    val dotColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                    val padBorderColor = when {
                        dragLockActive -> MaterialTheme.colorScheme.primary
                        selectTextMode -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.outlineVariant
                    }
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        border = BorderStroke(
                            width = if (dragLockActive || selectTextMode) 2.dp else 1.dp,
                            color = padBorderColor
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(250.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .testTag("remote_trackpad_surface")
                            .remotePointerSurface(
                                enabled = remoteState.status == RemoteClientStatus.CONNECTED,
                                holdModeActive = dragLockActive || selectTextMode,
                                onResetPointer = onResetPointer,
                                onMouseDelta = onMouseDelta,
                                onScrollDelta = onScrollDelta,
                                onClick = { btn, act ->
                                    if (act == "drag_start") strongHaptic() else tapHaptic()
                                    onClick(btn, act)
                                },
                                onThreeFingerGesture = handleThreeFingerGesture
                            )
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val step = 28.dp.toPx()
                                var x = step
                                while (x < size.width) {
                                    var y = step
                                    while (y < size.height) {
                                        drawCircle(
                                            color = dotColor,
                                            radius = 1.4.dp.toPx(),
                                            center = Offset(x, y)
                                        )
                                        y += step
                                    }
                                    x += step
                                }
                            }

                            if (dragLockActive) {
                                Surface(
                                    onClick = { toggleDragLock() },
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(12.dp)
                                        .testTag("drag_hold_badge")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.OpenWith,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = "DRAG HELD • TAP TO DROP",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            } else if (selectTextMode) {
                                Surface(
                                    onClick = { toggleSelectMode() },
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(12.dp)
                                        .testTag("select_hold_badge")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.TextFields,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onTertiary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = "SELECTING • TAP TO RELEASE",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onTertiary,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }

                            if (remoteState.status != RemoteClientStatus.CONNECTED) {
                                Column(
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Mouse,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = "Touchpad unlocks when Windows agent connects",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    // Balanced single-line Left Click / Drag / Select / Right Click row
                    val isConnected = remoteState.status == RemoteClientStatus.CONNECTED
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalButton(
                            onClick = {
                                tapHaptic()
                                if (dragLockActive) dragLockActive = false
                                if (selectTextMode) selectTextMode = false
                                onClick("left", "click")
                            },
                            enabled = isConnected,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1.08f)
                                .height(48.dp)
                                .testTag("mouse_left_click_button")
                        ) {
                            Text(
                                text = "Left Click",
                                fontSize = 12.sp,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        TrackpadHoldPill(
                            label = "Drag",
                            icon = Icons.Rounded.OpenWith,
                            active = dragLockActive,
                            enabled = isConnected,
                            activeContainerColor = MaterialTheme.colorScheme.primary,
                            activeContentColor = MaterialTheme.colorScheme.onPrimary,
                            onClick = { toggleDragLock() },
                            modifier = Modifier
                                .weight(0.86f)
                                .height(48.dp)
                                .testTag("mouse_drag_lock_chip")
                        )

                        TrackpadHoldPill(
                            label = "Select",
                            icon = Icons.Rounded.TextFields,
                            active = selectTextMode,
                            enabled = isConnected,
                            activeContainerColor = MaterialTheme.colorScheme.tertiary,
                            activeContentColor = MaterialTheme.colorScheme.onTertiary,
                            onClick = { toggleSelectMode() },
                            modifier = Modifier
                                .weight(0.96f)
                                .height(48.dp)
                                .testTag("select_text_mode_chip")
                        )

                        FilledTonalButton(
                            onClick = {
                                tapHaptic()
                                onClick("right", "click")
                            },
                            enabled = isConnected,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1.10f)
                                .height(48.dp)
                                .testTag("mouse_right_click_button")
                        ) {
                            Text(
                                text = "Right Click",
                                fontSize = 12.sp,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // Active Drag-Lock status bar
                    AnimatedVisibility(visible = dragLockActive && isConnected) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Left button held for drag. Reposition across multiple swipes, then tap Drop.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                FilledTonalButton(
                                    onClick = { toggleDragLock() },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("drop_drag_button")
                                ) {
                                    Text("Drop", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }

                    // Active Text-Selection Hold status bar
                    AnimatedVisibility(visible = selectTextMode && isConnected) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.75f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Holding mouse down to select text. Copy or release when done.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                FilledTonalButton(
                                    onClick = {
                                        onSendKey(0x43, listOf("ctrl"))
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("copy_selected_text_button")
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Copy", maxLines = 1, softWrap = false)
                                }
                                OutlinedButton(
                                    onClick = { toggleSelectMode() },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("release_select_button")
                                ) {
                                    Text("Done", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }

                    // Contextual Explorer "Move" bar whenever 1+ files are selected on Windows
                    val selectedPcFiles = remoteState.explorerSelection.selectedFiles
                    AnimatedVisibility(visible = isConnected && selectedPcFiles.isNotEmpty()) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("pc_explorer_move_bar")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Folder,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${selectedPcFiles.size} selected in Explorer",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = selectedPcFiles.joinToString(", ") { it.name },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Button(
                                    onClick = { showMovePcDialog = true },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                    modifier = Modifier
                                        .height(44.dp)
                                        .testTag("pc_move_files_button")
                                ) {
                                    Icon(Icons.Rounded.DriveFileMove, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text("Move", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }

                    // Live Keyboard Input Bar + Auto-open Android IME
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                if (keyboardActive) closeAndroidKeyboard() else openAndroidKeyboard()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("toggle_keyboard_button")
                        ) {
                            Icon(
                                imageVector = if (keyboardActive) Icons.Rounded.KeyboardHide else Icons.Rounded.Keyboard,
                                contentDescription = null
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (keyboardActive) "Hide Android Keyboard" else "Type with Android Keyboard",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // Context-Aware Multi-Line Live Synced Editor with Instant Transmission
                    AnimatedVisibility(visible = keyboardActive || remoteState.pcTypingFocusDetected || (isConnected && activeWindow.appName.isNotBlank())) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (remoteState.pcTypingFocusDetected || (isConnected && remoteState.instantLiveTyping)) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("active_window_typing_panel")
                        ) {
                            LiveSyncedEditorContent(
                                activeWindow = activeWindow,
                                appIcon = iconForRemoteApp(activeWindow.processName),
                                editorValue = editorValue,
                                isConnected = isConnected,
                                instantLiveTyping = remoteState.instantLiveTyping,
                                lastTransmitLabel = lastTransmitLabel,
                                isExpanded = false,
                                focusRequester = focusRequester,
                                onValueChange = handleEditorValueChange,
                                onInstantLiveTypingChanged = onInstantLiveTypingChanged,
                                onPullLatest = handlePullLatestFromPc,
                                onPushFullText = handlePushFullText,
                                onSendKey = onSendKey,
                                onCopyToPhone = { text -> onCopyToPhone("Editor text", text) },
                                onClearEditor = handleClearEditor,
                                onExpand = { showEditorDialog = true },
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }
                    }

                    // Quick PC Keys & Media Remote
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item {
                            QuickKeyChip("Esc") { onSendKey(0x1B, emptyList()) }
                        }
                        item {
                            QuickKeyChip("Win") { onSendKey(0x5B, emptyList()) }
                        }
                        item {
                            QuickKeyChip("Alt+Tab") { onSendKey(0x09, listOf("alt")) }
                        }
                        item {
                            QuickKeyChip("Ctrl+C") { onSendKey(0x43, listOf("ctrl")) }
                        }
                        item {
                            QuickKeyChip("Ctrl+V") { onSendKey(0x56, listOf("ctrl")) }
                        }
                        item {
                            QuickKeyChip("Ctrl+Z") { onSendKey(0x5A, listOf("ctrl")) }
                        }
                        item {
                            AssistChip(
                                onClick = { onSendKey(0x25, emptyList()) },
                                label = { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Left arrow", modifier = Modifier.size(16.dp)) }
                            )
                        }
                        item {
                            AssistChip(
                                onClick = { onSendKey(0x26, emptyList()) },
                                label = { Icon(Icons.Rounded.ArrowUpward, contentDescription = "Up arrow", modifier = Modifier.size(16.dp)) }
                            )
                        }
                        item {
                            AssistChip(
                                onClick = { onSendKey(0x28, emptyList()) },
                                label = { Icon(Icons.Rounded.ArrowDownward, contentDescription = "Down arrow", modifier = Modifier.size(16.dp)) }
                            )
                        }
                        item {
                            AssistChip(
                                onClick = { onSendKey(0x27, emptyList()) },
                                label = { Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Right arrow", modifier = Modifier.size(16.dp)) }
                            )
                        }
                        item {
                            AssistChip(
                                onClick = { onSendKey(0xB3, emptyList()) },
                                label = { Icon(Icons.Rounded.PlayArrow, contentDescription = "Play/Pause media", modifier = Modifier.size(16.dp)) }
                            )
                        }
                        item {
                            AssistChip(
                                onClick = { onSendKey(0xAF, emptyList()) },
                                label = { Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = "Volume Up", modifier = Modifier.size(16.dp)) }
                            )
                        }
                        item {
                            AssistChip(
                                onClick = { onSendKey(0xAD, emptyList()) },
                                label = { Icon(Icons.AutoMirrored.Rounded.VolumeOff, contentDescription = "Mute", modifier = Modifier.size(16.dp)) }
                            )
                        }
                    }
                }
            }
        }

        item(key = "dynamic_sync_share_card") {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Sync,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Dynamic Sync & Screen Share",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }

                    Button(
                        onClick = onToggleScreenShareToPc,
                        enabled = remoteState.status == RemoteClientStatus.CONNECTED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("share_screen_to_pc_button")
                    ) {
                        Icon(
                            imageVector = if (remoteState.isScreenSharingToPc) Icons.Rounded.StopScreenShare else Icons.Rounded.ScreenShare,
                            contentDescription = null
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(if (remoteState.isScreenSharingToPc) "Stop Sharing Screen to Windows" else "Share Android Screen to Windows")
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Dynamic PC Live View & Scroll Sync",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = "Mirror PC screen live on Android so scrolling or camera/app updates sync in real time.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = remoteState.dynamicScreenSync,
                            onCheckedChange = onDynamicScreenSyncChanged,
                            enabled = remoteState.status == RemoteClientStatus.CONNECTED,
                            modifier = Modifier.testTag("dynamic_screen_sync_switch")
                        )
                    }

                    if (remoteState.dynamicScreenSync && pcBitmap != null) {
                        var liveViewTall by remember { mutableStateOf(false) }
                        var liveViewZoom by remember { mutableStateOf(1f) }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilterChip(
                                selected = liveViewTall,
                                onClick = { liveViewTall = !liveViewTall },
                                label = { Text(if (liveViewTall) "Tall" else "Default", maxLines = 1, softWrap = false) }
                            )
                            AssistChip(
                                onClick = { liveViewZoom = (liveViewZoom - 0.5f).coerceAtLeast(1f) },
                                label = { Text("−") }
                            )
                            Text(
                                text = "${(liveViewZoom * 100).toInt()}%",
                                style = MaterialTheme.typography.labelMedium
                            )
                            AssistChip(
                                onClick = { liveViewZoom = (liveViewZoom + 0.5f).coerceAtMost(4f) },
                                label = { Text("+") }
                            )
                            Spacer(Modifier.weight(1f))
                            FilledTonalButton(
                                onClick = { showFullscreenLiveView = true },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("open_fullscreen_live_view_button")
                            ) {
                                Icon(Icons.Rounded.Fullscreen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Full", maxLines = 1, softWrap = false)
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(if (liveViewTall) 420.dp else 200.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .testTag("dynamic_pc_live_view")
                                .remotePointerSurface(
                                    enabled = remoteState.status == RemoteClientStatus.CONNECTED,
                                    holdModeActive = dragLockActive || selectTextMode,
                                    onResetPointer = onResetPointer,
                                    onMouseDelta = onMouseDelta,
                                    onScrollDelta = onScrollDelta,
                                    onClick = { btn, act ->
                                        tapHaptic()
                                        onClick(btn, act)
                                    },
                                    onThreeFingerGesture = handleThreeFingerGesture
                                )
                        ) {
                            Image(
                                bitmap = pcBitmap,
                                contentDescription = "Live PC Screen Sync",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        scaleX = liveViewZoom
                                        scaleY = liveViewZoom
                                    }
                            )
                        }
                    }
                }
            }
        }

        item(key = "dynamic_clipboard_card") {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentPaste,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary
                            )
                            Column {
                                Text(
                                    text = "Dynamic Clipboard Sync",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "Copy on phone, then long-press or Ctrl+V paste normally across Windows apps.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = remoteState.dynamicClipboardSync,
                            onCheckedChange = onDynamicClipboardChanged,
                            modifier = Modifier.testTag("dynamic_clipboard_switch")
                        )
                    }

                    if (remoteState.lastSyncedClipboard.isNotEmpty()) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Synced: \"${remoteState.lastSyncedClipboard.take(90)}\"",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = onSyncClipboardNow,
                            enabled = remoteState.status == RemoteClientStatus.CONNECTED,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("push_clipboard_now_button")
                        ) {
                            Text("Sync Phone Clipboard → PC")
                        }
                    }
                }
            }
        }

        item(key = "precision_tuning_card") {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Accuracy & Keyboard Behavior",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }

                    PointerPresetsSection(
                        remoteState = remoteState,
                        onPresetSelected = onPresetSelected,
                        onSensitivityChanged = onSensitivityChanged,
                        onAccelerationChanged = onAccelerationChanged,
                        onScrollSpeedChanged = onScrollSpeedChanged,
                        onHapticsChanged = onHapticsChanged
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto-Open Android Keyboard",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = "Automatically pops up keyboard when you click a text box on Windows.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = remoteState.autoKeyboardOnFocus,
                            onCheckedChange = onAutoKeyboardChanged,
                            modifier = Modifier.testTag("auto_keyboard_switch")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoteStatusBanner(
    hotspotStatus: HotspotStatus,
    remoteState: RemoteSessionState,
    onStartHotspot: () -> Unit,
    onOpenConnectGuide: () -> Unit
) {
    val isConnected = remoteState.status == RemoteClientStatus.CONNECTED
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = if (isConnected) {
                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        border = BorderStroke(
            1.dp,
            if (isConnected) {
                MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DesktopWindows,
                        contentDescription = null,
                        tint = if (isConnected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = when (remoteState.status) {
                                RemoteClientStatus.DISCONNECTED -> "Remote PC Inactive"
                                RemoteClientStatus.WAITING_FOR_PC -> "Waiting for Windows Agent"
                                RemoteClientStatus.CONNECTED -> remoteState.pcName ?: "Windows PC Connected"
                            },
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = when {
                                hotspotStatus !is HotspotStatus.Active ->
                                    "Start Local-Only Hotspot first, then run PulseBeam-Remote.cmd on Windows."
                                remoteState.status == RemoteClientStatus.WAITING_FOR_PC ->
                                    "Open ${hotspotStatus.portalUrl} on Windows & run PulseBeam-Remote.cmd."
                                else ->
                                    "UDP + TCP local link • ${remoteState.pcHostAddress ?: ""}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (isConnected) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Speed,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = remoteState.rttLatencyMs?.let { "${it} ms" } ?: "<5 ms",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            }

            if (hotspotStatus !is HotspotStatus.Active) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onStartHotspot,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("remote_start_hotspot_button")
                    ) {
                        Icon(Icons.Rounded.Bolt, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Start Hotspot")
                    }
                    OutlinedButton(
                        onClick = onOpenConnectGuide,
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text("Setup Guide")
                    }
                }
            } else if (!isConnected) {
                TextButton(
                    onClick = onOpenConnectGuide,
                    modifier = Modifier.testTag("remote_open_guide_button")
                ) {
                    Text("Need help connecting Windows? View 4-step Setup Guide")
                }
            }
        }
    }
}

@Composable
private fun QuickKeyChip(
    label: String,
    onClick: () -> Unit
) {
    AssistChip(
        onClick = onClick,
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium
            )
        }
    )
}

@Composable
private fun TrackpadHoldPill(
    label: String,
    icon: ImageVector,
    active: Boolean,
    enabled: Boolean,
    activeContainerColor: androidx.compose.ui.graphics.Color,
    activeContentColor: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor = when {
        active -> activeContainerColor
        enabled -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    val contentColor = when {
        active -> activeContentColor
        enabled -> MaterialTheme.colorScheme.onSurface
        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(
            width = if (active) 1.5.dp else 1.dp,
            color = if (active) activeContainerColor else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(3.dp))
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                color = contentColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun Modifier.remotePointerSurface(
    enabled: Boolean,
    holdModeActive: Boolean,
    onResetPointer: () -> Unit,
    onMouseDelta: (dxPx: Float, dyPx: Float, dtMs: Long) -> Unit,
    onScrollDelta: (dxPx: Float, dyPx: Float) -> Unit,
    onClick: (button: String, action: String) -> Unit,
    onThreeFingerGesture: (String) -> Unit = {}
): Modifier {
    val currentEnabled by rememberUpdatedState(enabled)
    val currentHoldMode by rememberUpdatedState(holdModeActive)
    val currentReset by rememberUpdatedState(onResetPointer)
    val currentDelta by rememberUpdatedState(onMouseDelta)
    val currentScrollDelta by rememberUpdatedState(onScrollDelta)
    val currentClick by rememberUpdatedState(onClick)
    val currentThreeFinger by rememberUpdatedState(onThreeFingerGesture)

    return this.pointerInput(Unit) {
        var lastTapUpMs = 0L
        awaitEachGesture {
            val firstDown = awaitFirstDown(requireUnconsumed = false)
            if (!currentEnabled) return@awaitEachGesture
            firstDown.consume()
            currentReset()

            val downTime = System.currentTimeMillis()
            var prevTime = downTime
            var totalMove = 0f
            var maxPointers = 1
            var tempDragActive = false
            var threeFingerFired = false
            var threeFingerAccumDx = 0f
            var threeFingerAccumDy = 0f
            // Explicit previous positions per pointerId enforce pure relative delta tracking
            val prevPositions = HashMap<PointerId, Offset>()
            prevPositions[firstDown.id] = firstDown.position

            // Laptop gesture: quick double-tap-and-hold drags temporarily when neither lock pill is active
            val doubleTapHoldCandidate = !currentHoldMode && (downTime - lastTapUpMs) in 1L..300L

            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val pressed = event.changes.filter { it.pressed }
                if (pressed.isEmpty()) break

                maxPointers = maxOf(maxPointers, pressed.size)
                val now = System.currentTimeMillis()
                val dt = (now - prevTime).coerceIn(1L, 80L)
                prevTime = now

                if (pressed.size >= 3) {
                    var sumDx = 0f
                    var sumDy = 0f
                    var validCount = 0
                    val nextMap = HashMap<PointerId, Offset>(pressed.size)
                    for (change in pressed) {
                        val prev = prevPositions[change.id]
                        if (prev != null) {
                            sumDx += (change.position.x - prev.x)
                            sumDy += (change.position.y - prev.y)
                            validCount++
                        }
                        nextMap[change.id] = change.position
                        change.consume()
                    }
                    prevPositions.clear()
                    prevPositions.putAll(nextMap)
                    if (validCount > 0 && !threeFingerFired) {
                        threeFingerAccumDx += sumDx / validCount
                        threeFingerAccumDy += sumDy / validCount
                        totalMove += hypot(sumDx / validCount, sumDy / validCount)
                        val threshold = 72f
                        if (abs(threeFingerAccumDx) >= threshold && abs(threeFingerAccumDx) > abs(threeFingerAccumDy) * 1.15f) {
                            threeFingerFired = true
                            currentThreeFinger(if (threeFingerAccumDx < 0f) "swipe_left" else "swipe_right")
                        } else if (abs(threeFingerAccumDy) >= threshold && abs(threeFingerAccumDy) > abs(threeFingerAccumDx) * 1.15f) {
                            threeFingerFired = true
                            currentThreeFinger(if (threeFingerAccumDy < 0f) "swipe_up" else "swipe_down")
                        }
                    }
                } else if (pressed.size == 1 && maxPointers == 1) {
                    val change = pressed.first()
                    val prev = prevPositions[change.id]
                    prevPositions.clear()
                    prevPositions[change.id] = change.position
                    if (prev != null) {
                        val dx = change.position.x - prev.x
                        val dy = change.position.y - prev.y
                        val dist = hypot(dx, dy)
                        totalMove += dist
                        if (doubleTapHoldCandidate && !tempDragActive && totalMove > 8f) {
                            tempDragActive = true
                            currentClick("left", "drag_start")
                        }
                        if (dist > 0.1f) {
                            currentDelta(dx, dy, dt)
                        }
                    }
                    change.consume()
                } else if (pressed.size == 2 && maxPointers == 2) {
                    var sumDx = 0f
                    var sumDy = 0f
                    var validCount = 0
                    val nextMap = HashMap<PointerId, Offset>(pressed.size)
                    for (change in pressed) {
                        val prev = prevPositions[change.id]
                        if (prev != null) {
                            sumDx += (change.position.x - prev.x)
                            sumDy += (change.position.y - prev.y)
                            validCount++
                        }
                        nextMap[change.id] = change.position
                        change.consume()
                    }
                    prevPositions.clear()
                    prevPositions.putAll(nextMap)
                    if (validCount > 0) {
                        val avgDx = sumDx / validCount
                        val avgDy = sumDy / validCount
                        totalMove += hypot(avgDx, avgDy)
                        if (hypot(avgDx, avgDy) > 0.25f) {
                            currentScrollDelta(avgDx, avgDy)
                        }
                    }
                } else {
                    // Transitioning down from 2+ or 3+ fingers: update position map without jumping cursor
                    prevPositions.clear()
                    pressed.forEach {
                        prevPositions[it.id] = it.position
                        it.consume()
                    }
                }
            }

            if (tempDragActive) {
                currentClick("left", "up")
            } else if (!currentHoldMode && !threeFingerFired) {
                val elapsed = System.currentTimeMillis() - downTime
                if (totalMove < 18f && elapsed < 280L) {
                    if (maxPointers >= 3) {
                        currentThreeFinger("tap")
                    } else if (maxPointers == 2) {
                        currentClick("right", "click")
                    } else {
                        val now = System.currentTimeMillis()
                        if (now - lastTapUpMs < 260L) {
                            currentClick("left", "dbl")
                            lastTapUpMs = 0L
                        } else {
                            currentClick("left", "click")
                            lastTapUpMs = now
                        }
                    }
                }
            }
        }
    }
}

private fun iconForRemoteApp(command: String): ImageVector {
    val cmd = command.lowercase()
    return when {
        cmd.contains("explorer") -> Icons.Rounded.Folder
        cmd.contains("browser") || cmd.contains("chrome") || cmd.contains("edge") -> Icons.Rounded.Language
        cmd.contains("notepad") || cmd.contains("word") -> Icons.Rounded.EditNote
        cmd.contains("terminal") || cmd.contains("cmd") || cmd.contains("powershell") -> Icons.Rounded.Terminal
        cmd.contains("calc") -> Icons.Rounded.Calculate
        cmd.contains("settings") -> Icons.Rounded.Settings
        cmd.contains("snip") -> Icons.Rounded.ScreenshotMonitor
        else -> Icons.Rounded.DesktopWindows
    }
}
