package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.ActiveTransferProgress
import com.example.model.HotspotStatus
import com.example.model.ReceivedFileItem
import com.example.model.SessionSettings
import com.example.model.SharedFileItem

@Composable
fun TransferScreen(
    hotspotStatus: HotspotStatus,
    idleRemainingSeconds: Int?,
    activeTransfer: ActiveTransferProgress?,
    sharedFiles: List<SharedFileItem>,
    requirePin: Boolean,
    onStartHotspot: () -> Unit,
    onStopHotspot: () -> Unit,
    onOpenLocationSettings: () -> Unit,
    onOpenConnectGuide: () -> Unit,
    onShowQr: () -> Unit,
    onScanQr: () -> Unit,
    onCopyValue: (label: String, value: String) -> Unit,
    onPickDocuments: () -> Unit,
    onPickMedia: () -> Unit,
    onRemoveSharedFile: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 720.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "hero") {
            HotspotHeroCard(
                status = hotspotStatus,
                idleRemainingSeconds = idleRemainingSeconds,
                requirePin = requirePin,
                onStartHotspot = onStartHotspot,
                onStopHotspot = onStopHotspot,
                onOpenLocationSettings = onOpenLocationSettings,
                onOpenConnectGuide = onOpenConnectGuide,
                onShowQr = onShowQr,
                onScanQr = onScanQr,
                onCopyValue = onCopyValue
            )
        }

        item(key = "active_progress") {
            ActiveTransferBanner(progress = activeTransfer)
        }

        item(key = "send_header") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Send to Windows",
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            text = "${sharedFiles.size} file(s) staged with SHA-256",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilledTonalButton(
                        onClick = onPickDocuments,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("pick_files_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Add Files")
                    }
                    OutlinedButton(
                        onClick = onPickMedia,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("pick_media_button")
                    ) {
                        Icon(Icons.Rounded.PhotoLibrary, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Photos & Video")
                    }
                }
            }
        }

        if (sharedFiles.isEmpty()) {
            item(key = "empty_shared") {
                EmptyStateCard(
                    icon = Icons.Rounded.FolderOpen,
                    title = "No Files Staged Yet",
                    subtitle = "Pick files, documents, or media to download on Windows. To send from Windows to Android, drag & drop files inside the Windows browser portal."
                )
            }
        } else {
            items(sharedFiles, key = { it.id }) { item ->
                SharedFileCard(
                    item = item,
                    onRemove = { onRemoveSharedFile(item.id) }
                )
            }
        }
    }
}

@Composable
fun ReceivedScreen(
    receivedFiles: List<ReceivedFileItem>,
    onOpenFile: (ReceivedFileItem) -> Unit,
    onClearHistory: () -> Unit,
    onMoveSelectedFiles: (ids: Set<String>, destinationSubfolder: String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    var showMoveDialog by remember { mutableStateOf(false) }

    LaunchedEffect(receivedFiles) {
        val validIds = receivedFiles.mapTo(mutableSetOf()) { it.id }
        selectedIds = selectedIds.intersect(validIds)
        if (selectedIds.isEmpty()) showMoveDialog = false
    }

    if (showMoveDialog && selectedIds.isNotEmpty()) {
        val quickFolders = listOf("PulseBeam", "Documents", "Images", "Work", "Archives")
        var destination by remember { mutableStateOf("Documents") }
        AlertDialog(
            onDismissRequest = { showMoveDialog = false },
            icon = { Icon(Icons.Rounded.DriveFileMove, contentDescription = null) },
            title = { Text("Move ${selectedIds.size} file(s)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Choose a folder inside Downloads:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(quickFolders) { folder ->
                            FilterChip(
                                selected = destination.equals(folder, ignoreCase = true),
                                onClick = { destination = folder },
                                label = { Text(folder, maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = destination,
                        onValueChange = { destination = it },
                        label = { Text("Destination folder") },
                        prefix = { Text("Downloads/") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("received_move_destination_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val idsToMove = selectedIds
                        val target = destination.trim().ifBlank { "PulseBeam" }
                        showMoveDialog = false
                        selectedIds = emptySet()
                        onMoveSelectedFiles(idsToMove, target)
                    },
                    enabled = destination.isNotBlank(),
                    modifier = Modifier.testTag("confirm_received_move_button")
                ) {
                    Text("Move Here")
                }
            },
            dismissButton = {
                TextButton(onClick = { showMoveDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 720.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "received_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Received from Windows",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = "Select files to move directly to any Downloads folder",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (receivedFiles.isNotEmpty() && selectedIds.isEmpty()) {
                    TextButton(
                        onClick = onClearHistory,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("clear_received_button")
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Clear")
                    }
                }
            }
        }

        if (selectedIds.isNotEmpty()) {
            item(key = "contextual_move_bar") {
                AnimatedVisibility(visible = selectedIds.isNotEmpty()) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("received_move_action_bar")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            IconButton(
                                onClick = { selectedIds = emptySet() },
                                modifier = Modifier.testTag("clear_selection_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Clear selection",
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            Text(
                                text = "${selectedIds.size} selected",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = {
                                    selectedIds = if (selectedIds.size == receivedFiles.size) {
                                        emptySet()
                                    } else {
                                        receivedFiles.mapTo(mutableSetOf()) { it.id }
                                    }
                                },
                                modifier = Modifier.height(48.dp)
                            ) {
                                Text(if (selectedIds.size == receivedFiles.size) "None" else "All")
                            }
                            Button(
                                onClick = { showMoveDialog = true },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("move_selected_received_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DriveFileMove,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Move", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }

        if (receivedFiles.isEmpty()) {
            item(key = "empty_received") {
                EmptyStateCard(
                    icon = Icons.Rounded.DownloadDone,
                    title = "No Files Received Yet",
                    subtitle = "Start the Local-Only Hotspot, open the portal URL in your Windows browser, and drop any files to transfer them with 100% SHA-256 verification."
                )
            }
        } else {
            items(receivedFiles, key = { it.id }) { item ->
                val isSelected = item.id in selectedIds
                ReceivedFileCard(
                    item = item,
                    selected = isSelected,
                    selectionMode = selectedIds.isNotEmpty(),
                    onToggleSelect = {
                        selectedIds = if (isSelected) selectedIds - item.id else selectedIds + item.id
                    },
                    onOpenFile = { onOpenFile(item) }
                )
            }
        }
    }
}

@Composable
fun ShieldScreen(
    settings: SessionSettings,
    onAutoOffSelected: (Int) -> Unit,
    onRequirePinChanged: (Boolean) -> Unit,
    onVerifyChecksumsChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 720.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "shield_header") {
            Column {
                Text(
                    text = "Integrity & Battery Guard",
                    style = MaterialTheme.typography.titleLarge
                )
                Text(
                    text = "Strict local-only security with zero background drain",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item(key = "battery_card") {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BatterySaver,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary
                        )
                        Column {
                            Text(
                                text = "Auto-Shutdown Idle Timer",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "Automatically stops hotspot & server when idle so battery is never wasted.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(5 to "5m", 10 to "10m", 20 to "20m", 0 to "Off").forEach { (mins, label) ->
                            FilterChip(
                                selected = settings.autoOffMinutes == mins,
                                onClick = { onAutoOffSelected(mins) },
                                label = { Text(label) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("auto_off_${mins}")
                            )
                        }
                    }
                }
            }
        }

        item(key = "security_card") {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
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
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column {
                                Text(
                                    text = "6-Digit Session PIN",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = "Requires PIN before Windows can access files.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = settings.requirePin,
                            onCheckedChange = onRequirePinChanged,
                            modifier = Modifier.testTag("require_pin_switch")
                        )
                    }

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
                                imageVector = Icons.Rounded.VerifiedUser,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary
                            )
                            Column {
                                Text(
                                    text = "Strict SHA-256 Verification",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = "Verifies every 1 MB chunk and full file before saving.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = settings.verifyChecksums,
                            onCheckedChange = onVerifyChecksumsChanged,
                            modifier = Modifier.testTag("verify_checksums_switch")
                        )
                    }
                }
            }
        }

        item(key = "audit_card") {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.3f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = "Architecture Guarantees",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    AuditLine("100% E2EE protected: X25519 + HKDF-SHA256 + ChaCha20-Poly1305")
                    AuditLine("Local-only Wi-Fi hotspot over IPv4 (no router, no IPv6)")
                    AuditLine("Zero external servers, cloud accounts, or telemetry")
                    AuditLine("Zero Bluetooth, NFC, USB, or ADB dependencies")
                    AuditLine("Atomic .part staging: corrupted files are rejected before saving")
                    AuditLine("Zero background polling when hotspot is stopped")
                }
            }
        }
    }
}

@Composable
private fun AuditLine(text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.CheckCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.height(16.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
