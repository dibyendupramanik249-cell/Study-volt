package com.example.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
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
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.remote.ExplorerFileEntry
import com.example.remote.PcFileBrowserState
import com.example.remote.PcFsEntry
import com.example.remote.PointerPreset
import com.example.remote.RemoteSessionState
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

@Composable
fun PcFileBrowserDialog(
    browserState: PcFileBrowserState,
    isConnected: Boolean,
    onDismiss: () -> Unit,
    onNavigate: (String) -> Unit,
    onCreateFolder: (parent: String, name: String) -> Unit,
    onRenameEntry: (path: String, newName: String, refreshPath: String) -> Unit,
    onMoveEntries: (sources: List<String>, dest: String, refreshPath: String) -> Unit,
    onDeleteEntries: (paths: List<String>, refreshPath: String) -> Unit,
    onOpenEntry: (String) -> Unit
) {
    val selectedPaths = remember { mutableStateListOf<String>() }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf<PcFsEntry?>(null) }
    var showMoveDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    // Clear selection whenever the active directory changes
    LaunchedEffect(browserState.currentPath) {
        selectedPaths.clear()
    }

    val selectedEntries = remember(browserState.entries, selectedPaths.size, selectedPaths.toList()) {
        browserState.entries.filter { it.path in selectedPaths }
    }

    if (showNewFolderDialog && browserState.currentPath.isNotBlank()) {
        var folderName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            icon = { Icon(Icons.Rounded.CreateNewFolder, contentDescription = null) },
            title = { Text("New Folder") },
            text = {
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text("Folder name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pc_new_folder_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onCreateFolder(browserState.currentPath, folderName.trim())
                        showNewFolderDialog = false
                    },
                    enabled = folderName.isNotBlank(),
                    modifier = Modifier.testTag("pc_new_folder_confirm_button")
                ) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) { Text("Cancel") }
            }
        )
    }

    showRenameDialog?.let { target ->
        var newName by remember(target.path) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { showRenameDialog = null },
            icon = { Icon(Icons.Rounded.DriveFileRenameOutline, contentDescription = null) },
            title = { Text("Rename item") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("New name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pc_rename_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRenameEntry(target.path, newName.trim(), browserState.currentPath)
                        showRenameDialog = null
                        selectedPaths.clear()
                    },
                    enabled = newName.isNotBlank() && newName.trim() != target.name,
                    modifier = Modifier.testTag("pc_rename_confirm_button")
                ) {
                    Text("Rename")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = null }) { Text("Cancel") }
            }
        )
    }

    if (showMoveDialog && selectedEntries.isNotEmpty()) {
        PcDestinationPickerDialog(
            title = "Move ${selectedEntries.size} item(s)",
            subtitle = selectedEntries.joinToString(", ") { it.name },
            currentPath = browserState.currentPath,
            quickRoots = browserState.roots,
            onDismiss = { showMoveDialog = false },
            onConfirm = { dest ->
                onMoveEntries(selectedEntries.map { it.path }, dest, browserState.currentPath)
                showMoveDialog = false
                selectedPaths.clear()
            }
        )
    }

    if (showDeleteConfirm && selectedEntries.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            icon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null) },
            title = { Text("Move to Recycle Bin?") },
            text = {
                Text(
                    text = "Move ${selectedEntries.size} selected item(s) to the Windows Recycle Bin?\n" +
                        selectedEntries.take(4).joinToString("\n") { "• ${it.name}" } +
                        if (selectedEntries.size > 4) "\n• …and ${selectedEntries.size - 4} more" else "",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteEntries(selectedEntries.map { it.path }, browserState.currentPath)
                        showDeleteConfirm = false
                        selectedPaths.clear()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("pc_delete_confirm_button")
                ) {
                    Text("Recycle")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 2.dp,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 18.dp)
                .testTag("pc_file_browser_dialog")
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("pc_browser_close_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Close PC file browser")
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "PC Files",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1
                        )
                        Text(
                            text = browserState.currentPath.ifBlank { "Drives & Quick Folders" },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = { onNavigate("") },
                        enabled = isConnected,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("pc_browser_home_button")
                    ) {
                        Icon(Icons.Rounded.Home, contentDescription = "Drives and home folders")
                    }
                    IconButton(
                        onClick = { onNavigate(browserState.parentPath) },
                        enabled = isConnected && browserState.currentPath.isNotBlank(),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("pc_browser_up_button")
                    ) {
                        Icon(Icons.Rounded.ArrowUpward, contentDescription = "Go up one folder")
                    }
                    IconButton(
                        onClick = { onNavigate(browserState.currentPath) },
                        enabled = isConnected,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("pc_browser_refresh_button")
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh folder")
                    }
                    if (browserState.currentPath.isNotBlank()) {
                        IconButton(
                            onClick = { showNewFolderDialog = true },
                            enabled = isConnected,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("pc_browser_new_folder_button")
                        ) {
                            Icon(Icons.Rounded.CreateNewFolder, contentDescription = "Create new folder")
                        }
                    }
                }

                // Quick roots bar
                if (browserState.roots.isNotEmpty()) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(bottom = 8.dp)
                    ) {
                        items(browserState.roots, key = { it.path }) { root ->
                            FilterChip(
                                selected = browserState.currentPath.equals(root.path, ignoreCase = true),
                                onClick = { onNavigate(root.path) },
                                label = { Text(root.name, maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                }

                HorizontalDivider()

                // Contextual selection action bar
                AnimatedVisibility(visible = selectedEntries.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pc_browser_selection_bar")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "${selectedEntries.size} selected",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                            if (selectedEntries.size == 1) {
                                IconButton(
                                    onClick = { onOpenEntry(selectedEntries.first().path) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("pc_browser_open_button")
                                ) {
                                    Icon(
                                        Icons.Rounded.OpenInNew,
                                        contentDescription = "Open on PC",
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                                IconButton(
                                    onClick = { showRenameDialog = selectedEntries.first() },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("pc_browser_rename_button")
                                ) {
                                    Icon(
                                        Icons.Rounded.DriveFileRenameOutline,
                                        contentDescription = "Rename",
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                            }
                            FilledTonalButton(
                                onClick = { showMoveDialog = true },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("pc_browser_move_button")
                            ) {
                                Icon(Icons.Rounded.DriveFileMove, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Move", maxLines = 1, softWrap = false)
                            }
                            IconButton(
                                onClick = { showDeleteConfirm = true },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("pc_browser_delete_button")
                            ) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = "Move to Recycle Bin",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }

                // Body
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        !isConnected -> {
                            Text(
                                text = "Connect the Windows agent to browse PC folders.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.Center).padding(24.dp)
                            )
                        }
                        browserState.isLoading && browserState.entries.isEmpty() -> {
                            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                        }
                        browserState.errorMessage != null -> {
                            Column(
                                modifier = Modifier.align(Alignment.Center).padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = browserState.errorMessage,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                                OutlinedButton(onClick = { onNavigate("") }) {
                                    Text("Back to Drives")
                                }
                            }
                        }
                        browserState.entries.isEmpty() -> {
                            Text(
                                text = "This folder is empty.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                        else -> {
                            LazyColumn(
                                contentPadding = PaddingValues(vertical = 6.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(browserState.entries, key = { it.path }) { entry ->
                                    val isSelected = entry.path in selectedPaths
                                    val canSelect = browserState.currentPath.isNotBlank()
                                    Surface(
                                        onClick = {
                                            when {
                                                selectedPaths.isNotEmpty() && canSelect -> {
                                                    if (isSelected) selectedPaths.remove(entry.path)
                                                    else selectedPaths.add(entry.path)
                                                }
                                                entry.isDir -> onNavigate(entry.path)
                                                else -> onOpenEntry(entry.path)
                                            }
                                        },
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                        } else {
                                            Color.Transparent
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (entry.isDir) Icons.Rounded.Folder else Icons.Rounded.Description,
                                                contentDescription = if (entry.isDir) "Folder" else "File",
                                                tint = if (entry.isDir) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                modifier = Modifier.size(24.dp)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = entry.name,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = if (entry.isDir) FontWeight.Medium else FontWeight.Normal,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (!entry.isDir) {
                                                    Text(
                                                        text = formatPcFileSize(entry.sizeBytes),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                            if (canSelect) {
                                                IconButton(
                                                    onClick = {
                                                        if (isSelected) selectedPaths.remove(entry.path)
                                                        else selectedPaths.add(entry.path)
                                                    },
                                                    modifier = Modifier.minimumInteractiveComponentSize()
                                                ) {
                                                    Icon(
                                                        imageVector = if (isSelected) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                                                        contentDescription = if (isSelected) "Deselect ${entry.name}" else "Select ${entry.name}",
                                                        tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (browserState.isLoading && browserState.entries.isNotEmpty()) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(12.dp)
                                .size(22.dp),
                            strokeWidth = 2.dp
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PcDestinationPickerDialog(
    title: String,
    subtitle: String,
    currentPath: String,
    quickRoots: List<ExplorerFileEntry>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var destinationPath by remember(currentPath) {
        mutableStateOf(quickRoots.firstOrNull { !it.path.equals(currentPath, ignoreCase = true) }?.path ?: currentPath)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.DriveFileMove, contentDescription = null) },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (quickRoots.isNotEmpty()) {
                    Text(
                        text = "Quick destinations",
                        style = MaterialTheme.typography.labelMedium
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(quickRoots, key = { it.path }) { folder ->
                            FilterChip(
                                selected = destinationPath.equals(folder.path, ignoreCase = true),
                                onClick = { destinationPath = folder.path },
                                label = { Text(folder.name, maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = destinationPath,
                    onValueChange = { destinationPath = it },
                    label = { Text("Target folder path") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pc_move_destination_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(destinationPath.trim()) },
                enabled = destinationPath.isNotBlank(),
                modifier = Modifier.testTag("confirm_pc_move_button")
            ) {
                Text("Move Here")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun FullscreenLiveViewDialog(
    pcBitmap: ImageBitmap,
    isConnected: Boolean,
    dragLockActive: Boolean,
    selectTextMode: Boolean,
    onDismiss: () -> Unit,
    onToggleDrag: () -> Unit,
    onToggleSelect: () -> Unit,
    onOpenKeyboard: () -> Unit,
    onMouseDelta: (dxPx: Float, dyPx: Float, dtMs: Long) -> Unit,
    onResetPointer: () -> Unit,
    onClick: (button: String, action: String) -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    var isLandscape by remember { mutableStateOf(true) }

    // Switch to requested orientation and cleanly restore on dismiss
    DisposableEffect(activity) {
        val prevOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            activity?.requestedOrientation = prevOrientation
        }
    }

    LaunchedEffect(isLandscape) {
        activity?.requestedOrientation = if (isLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    var scale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    val currentScale by rememberUpdatedState(scale)
    val currentEnabled by rememberUpdatedState(isConnected)
    val currentDelta by rememberUpdatedState(onMouseDelta)
    val currentReset by rememberUpdatedState(onResetPointer)
    val currentClick by rememberUpdatedState(onClick)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .testTag("fullscreen_live_view_dialog")
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        firstDown.consume()
                        currentReset()
                        val downTime = System.currentTimeMillis()
                        var prevTime = downTime
                        var totalMove = 0f
                        var maxPointers = 1
                        val prevPositions = HashMap<PointerId, Offset>()
                        prevPositions[firstDown.id] = firstDown.position

                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break

                            maxPointers = maxOf(maxPointers, pressed.size)
                            val now = System.currentTimeMillis()
                            val dt = (now - prevTime).coerceIn(1L, 80L)
                            prevTime = now

                            if (pressed.size >= 2) {
                                // Pinch-to-zoom and 2-finger pan on the live PC frame
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                if (abs(zoomChange - 1f) > 0.005f || panChange.getDistance() > 0.5f) {
                                    val newScale = (scale * zoomChange).coerceIn(1f, 5f)
                                    scale = newScale
                                    if (newScale > 1.02f) {
                                        val maxPanX = (size.width * (newScale - 1f)) / 2f
                                        val maxPanY = (size.height * (newScale - 1f)) / 2f
                                        panOffset = Offset(
                                            x = (panOffset.x + panChange.x).coerceIn(-maxPanX, maxPanX),
                                            y = (panOffset.y + panChange.y).coerceIn(-maxPanY, maxPanY)
                                        )
                                    } else {
                                        panOffset = Offset.Zero
                                    }
                                    totalMove += panChange.getDistance() + abs(zoomChange - 1f) * 40f
                                }
                                // Keep positions updated so lifting back to 1 finger never jumps
                                prevPositions.clear()
                                pressed.forEach {
                                    prevPositions[it.id] = it.position
                                    it.consume()
                                }
                            } else {
                                val change = pressed.first()
                                val prev = prevPositions[change.id]
                                prevPositions.clear()
                                prevPositions[change.id] = change.position
                                if (prev != null) {
                                    val dx = change.position.x - prev.x
                                    val dy = change.position.y - prev.y
                                    val dist = hypot(dx, dy)
                                    totalMove += dist
                                    if (currentEnabled && dist > 0.1f) {
                                        if (currentScale > 1.05f && !dragLockActive && !selectTextMode) {
                                            val maxPanX = (size.width * (currentScale - 1f)) / 2f
                                            val maxPanY = (size.height * (currentScale - 1f)) / 2f
                                            panOffset = Offset(
                                                x = (panOffset.x + dx).coerceIn(-maxPanX, maxPanX),
                                                y = (panOffset.y + dy).coerceIn(-maxPanY, maxPanY)
                                            )
                                        } else {
                                            currentDelta(dx, dy, dt)
                                        }
                                    }
                                }
                                change.consume()
                            }
                        }

                        if (currentEnabled && totalMove < 14f && (System.currentTimeMillis() - downTime) < 260L) {
                            if (maxPointers >= 2) {
                                currentClick("right", "click")
                            } else {
                                currentClick("left", "click")
                            }
                        }
                    }
                }
        ) {
            Image(
                bitmap = pcBitmap,
                contentDescription = "Full-screen live PC view",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = panOffset.x
                        translationY = panOffset.y
                    }
            )

            // Floating control pill at the bottom
            Surface(
                shape = CircleShape,
                color = Color(0xCC121418),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 20.dp, start = 12.dp, end = 12.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("fullscreen_exit_button")
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Exit full screen", tint = Color.White)
                    }
                    IconButton(
                        onClick = { isLandscape = !isLandscape },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("fullscreen_rotate_button")
                    ) {
                        Icon(Icons.Rounded.ScreenRotation, contentDescription = "Toggle orientation", tint = Color.White)
                    }
                    if (scale > 1.05f) {
                        IconButton(
                            onClick = {
                                scale = 1f
                                panOffset = Offset.Zero
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("fullscreen_reset_zoom_button")
                        ) {
                            Icon(Icons.Rounded.ZoomOutMap, contentDescription = "Reset zoom", tint = Color.White)
                        }
                    }
                    IconButton(
                        onClick = onToggleDrag,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("fullscreen_drag_button")
                    ) {
                        Icon(
                            Icons.Rounded.OpenWith,
                            contentDescription = "Toggle drag hold",
                            tint = if (dragLockActive) MaterialTheme.colorScheme.primary else Color.White
                        )
                    }
                    IconButton(
                        onClick = onToggleSelect,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("fullscreen_select_button")
                    ) {
                        Icon(
                            Icons.Rounded.TextFields,
                            contentDescription = "Toggle select hold",
                            tint = if (selectTextMode) MaterialTheme.colorScheme.tertiary else Color.White
                        )
                    }
                    IconButton(
                        onClick = {
                            onOpenKeyboard()
                            onDismiss()
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("fullscreen_keyboard_button")
                    ) {
                        Icon(Icons.Rounded.Keyboard, contentDescription = "Open keyboard", tint = Color.White)
                    }
                }
            }

            // Zoom badge top-right when zoomed
            if (scale > 1.05f) {
                Surface(
                    shape = CircleShape,
                    color = Color(0xBB121418),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(16.dp)
                ) {
                    Text(
                        text = String.format(Locale.US, "%.1fx • Pan mode", scale),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun PointerPresetsSection(
    remoteState: RemoteSessionState,
    onPresetSelected: (PointerPreset) -> Unit,
    onSensitivityChanged: (Float) -> Unit,
    onAccelerationChanged: (Float) -> Unit,
    onScrollSpeedChanged: (Float) -> Unit,
    onHapticsChanged: (Boolean) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = "Touchpad Preset",
            style = MaterialTheme.typography.titleSmall
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(PointerPreset.entries, key = { it.name }) { preset ->
                FilterChip(
                    selected = remoteState.pointerPreset == preset,
                    onClick = { onPresetSelected(preset) },
                    label = {
                        Text(
                            text = preset.label,
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("pointer_preset_${preset.name.lowercase()}")
                )
            }
        }

        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Cursor Sensitivity", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = String.format(Locale.US, "%.2fx", remoteState.sensitivity),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Slider(
                value = remoteState.sensitivity,
                onValueChange = onSensitivityChanged,
                valueRange = 0.5f..2.8f,
                modifier = Modifier.testTag("remote_sensitivity_slider")
            )
        }

        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Pointer Acceleration", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = String.format(Locale.US, "%.2fx", remoteState.accelerationStrength),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Slider(
                value = remoteState.accelerationStrength,
                onValueChange = onAccelerationChanged,
                valueRange = 0.4f..1.8f,
                modifier = Modifier.testTag("remote_acceleration_slider")
            )
        }

        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Two-Finger Scroll Speed", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = String.format(Locale.US, "%.2fx", remoteState.scrollSpeed),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Slider(
                value = remoteState.scrollSpeed,
                onValueChange = onScrollSpeedChanged,
                valueRange = 0.4f..3.0f,
                modifier = Modifier.testTag("remote_scroll_speed_slider")
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Haptic Feedback", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = "Subtle vibration on clicks, holds, taps, and 3-finger gestures.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = remoteState.hapticsEnabled,
                onCheckedChange = onHapticsChanged,
                modifier = Modifier.testTag("remote_haptics_switch")
            )
        }
    }
}

private fun formatPcFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unitIndex = 0
    while (value >= 1024.0 && unitIndex < units.lastIndex) {
        value /= 1024.0
        unitIndex++
    }
    return if (unitIndex == 0) {
        "$bytes B"
    } else {
        String.format(Locale.US, "%.1f %s", value, units[unitIndex])
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
