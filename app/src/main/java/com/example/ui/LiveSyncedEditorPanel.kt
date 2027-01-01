package com.example.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.automirrored.rounded.KeyboardTab
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.remote.ActiveWindowContext
import com.example.remote.LiveTextSyncEngine
import com.example.ui.theme.MonoFontFamily

@Composable
fun LiveSyncedEditorContent(
    activeWindow: ActiveWindowContext,
    appIcon: ImageVector,
    editorValue: TextFieldValue,
    isConnected: Boolean,
    instantLiveTyping: Boolean,
    lastTransmitLabel: String,
    isExpanded: Boolean,
    focusRequester: FocusRequester? = null,
    onValueChange: (TextFieldValue) -> Unit,
    onInstantLiveTypingChanged: (Boolean) -> Unit,
    onPullLatest: () -> Unit,
    onPushFullText: (String) -> Unit,
    onSendKey: (vkCode: Int, modifiers: List<String>) -> Unit,
    onCopyToPhone: (String) -> Unit,
    onClearEditor: () -> Unit,
    onExpand: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val clipboardManager = LocalClipboardManager.current
    val stats = remember(editorValue.text) { LiveTextSyncEngine.computeStats(editorValue.text) }
    val indicatorColor by animateColorAsState(
        targetValue = when {
            !isConnected -> MaterialTheme.colorScheme.outline
            activeWindow.isPassword -> MaterialTheme.colorScheme.tertiary
            instantLiveTyping -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.secondary
        },
        label = "live_sync_dot"
    )

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Header: active app + document title + mode badge + expand/close + refresh
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = if (isExpanded) Icons.Rounded.EditNote else appIcon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(if (isExpanded) 22.dp else 18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = activeWindow.headerLabel,
                        style = if (isExpanded) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag(if (isExpanded) "expanded_editor_header" else "active_window_header")
                    )
                    if (isExpanded) {
                        val modeSubtitle = when {
                            activeWindow.isPassword -> "Protected field — private keystroke stream"
                            activeWindow.supportsUiaText && activeWindow.isReadOnly -> "Live UIA sync (read-only)"
                            activeWindow.supportsUiaText -> "Multi-line live UIA editor"
                            else -> "Multi-line keystroke & push editor"
                        }
                        Text(
                            text = modeSubtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (!isExpanded) {
                val modeText = when {
                    activeWindow.isPassword -> "Protected"
                    activeWindow.isReadOnly -> "Read-Only"
                    activeWindow.supportsUiaText -> "Live UIA"
                    else -> "Keystroke"
                }
                Surface(
                    shape = CircleShape,
                    color = if (activeWindow.supportsUiaText && !activeWindow.isPassword) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    }
                ) {
                    Text(
                        text = modeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (activeWindow.supportsUiaText && !activeWindow.isPassword) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            if (onExpand != null) {
                IconButton(
                    onClick = onExpand,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("expand_window_editor_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.OpenInFull,
                        contentDescription = "Expand full-screen editor",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            IconButton(
                onClick = onPullLatest,
                enabled = isConnected && !activeWindow.isPassword,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag(if (isExpanded) "editor_pull_latest_button" else "refresh_window_context_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Pull latest text from active Windows app",
                    modifier = Modifier.size(18.dp)
                )
            }

            if (onClose != null) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("close_editor_dialog_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close editor"
                    )
                }
            }
        }

        // Live status dot + transmission label + stats
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                Surface(
                    shape = CircleShape,
                    color = indicatorColor,
                    modifier = Modifier.size(8.dp)
                ) {}
                Text(
                    text = when {
                        !isConnected -> "Offline — draft saved per window"
                        activeWindow.isPassword -> "Private streaming • text hidden"
                        lastTransmitLabel.isNotBlank() -> lastTransmitLabel
                        instantLiveTyping -> "Live • Instant transmission active"
                        else -> "Paused • Tap Push to send"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag(if (isExpanded) "expanded_editor_status" else "inline_editor_status")
                )
            }
            if (!activeWindow.isPassword) {
                Text(
                    text = "${stats.lines}L • ${stats.words}W • ${stats.characters}C",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
        }

        // Truncated document safety notice
        if (activeWindow.textTruncated && !activeWindow.isPassword) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.72f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Long document (>4,000 chars): showing latest tail. Instant edits only append at the end to keep earlier text safe.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        // Active PC selection chip
        if (activeWindow.selectionText.isNotBlank() && !activeWindow.isPassword) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f)
            ) {
                Text(
                    text = "Selected on PC: \"${activeWindow.selectionText.take(64)}\"",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }

        // Multi-line live synced editor input
        val inputModifier = Modifier
            .fillMaxWidth()
            .then(
                if (isExpanded) Modifier.heightIn(min = 240.dp, max = 420.dp)
                else Modifier.heightIn(min = 108.dp, max = 220.dp)
            )
            .let { mod -> if (focusRequester != null) mod.focusRequester(focusRequester) else mod }
            .testTag(if (isExpanded) "multiline_editor_input" else "live_keyboard_input")

        OutlinedTextField(
            value = editorValue,
            onValueChange = onValueChange,
            readOnly = activeWindow.isReadOnly,
            singleLine = false,
            minLines = if (isExpanded) 10 else 4,
            maxLines = if (isExpanded) 18 else 9,
            visualTransformation = if (activeWindow.isPassword) {
                PasswordVisualTransformation()
            } else {
                VisualTransformation.None
            },
            placeholder = {
                Text(
                    text = when {
                        activeWindow.isPassword -> "Type here — keystrokes stream privately to PC…"
                        activeWindow.isReadOnly -> "Read-only field on Windows"
                        instantLiveTyping -> "Start typing — every line syncs instantly to ${activeWindow.appName.ifBlank { "Windows" }}…"
                        else -> "Compose multi-line text, then tap Push to send…"
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = MonoFontFamily),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                autoCorrectEnabled = !activeWindow.isPassword,
                imeAction = ImeAction.Default
            ),
            modifier = inputModifier
        )

        // Formatting, editing, and sync toolbar
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            item(key = "instant_toggle") {
                FilterChip(
                    selected = instantLiveTyping,
                    onClick = { onInstantLiveTypingChanged(!instantLiveTyping) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text("Instant", fontSize = 12.sp, maxLines = 1, softWrap = false) },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag(if (isExpanded) "expanded_instant_sync_chip" else "inline_instant_sync_chip")
                )
            }
            item(key = "tab_key") {
                EditorToolChip(
                    label = "Tab",
                    icon = Icons.AutoMirrored.Rounded.KeyboardTab,
                    enabled = isConnected && !activeWindow.isReadOnly,
                    testTag = if (isExpanded) "expanded_tab_chip" else "inline_tab_chip",
                    onClick = {
                        if (activeWindow.isPassword) {
                            onSendKey(0x09, emptyList())
                        } else {
                            val selStart = editorValue.selection.start.coerceIn(0, editorValue.text.length)
                            val selEnd = editorValue.selection.end.coerceIn(selStart, editorValue.text.length)
                            val updated = editorValue.text.replaceRange(selStart, selEnd, "\t")
                            onValueChange(TextFieldValue(updated, TextRange(selStart + 1)))
                        }
                    }
                )
            }
            item(key = "enter_key") {
                EditorToolChip(
                    label = "Enter",
                    icon = Icons.AutoMirrored.Rounded.KeyboardReturn,
                    enabled = isConnected,
                    testTag = if (isExpanded) "editor_enter_button" else "keyboard_enter_button",
                    onClick = {
                        if (activeWindow.isPassword || !instantLiveTyping) {
                            onSendKey(0x0D, emptyList())
                        } else {
                            val selStart = editorValue.selection.start.coerceIn(0, editorValue.text.length)
                            val selEnd = editorValue.selection.end.coerceIn(selStart, editorValue.text.length)
                            val updated = editorValue.text.replaceRange(selStart, selEnd, "\n")
                            onValueChange(TextFieldValue(updated, TextRange(selStart + 1)))
                        }
                    }
                )
            }
            item(key = "backspace_key") {
                EditorToolChip(
                    label = "Del",
                    icon = Icons.AutoMirrored.Rounded.Backspace,
                    enabled = isConnected && !activeWindow.isReadOnly,
                    testTag = if (isExpanded) "expanded_backspace_chip" else "inline_backspace_chip",
                    onClick = {
                        if (editorValue.text.isNotEmpty() && !activeWindow.isPassword) {
                            val start = editorValue.selection.start.coerceIn(0, editorValue.text.length)
                            val end = editorValue.selection.end.coerceIn(start, editorValue.text.length)
                            val (nextText, nextCursor) = when {
                                end > start -> editorValue.text.removeRange(start, end) to start
                                start > 0 -> editorValue.text.removeRange(start - 1, start) to (start - 1)
                                else -> editorValue.text to 0
                            }
                            onValueChange(TextFieldValue(nextText, TextRange(nextCursor)))
                        } else {
                            onSendKey(0x08, emptyList())
                        }
                    }
                )
            }
            item(key = "undo_key") {
                EditorToolChip(
                    label = "Undo",
                    icon = Icons.AutoMirrored.Rounded.Undo,
                    enabled = isConnected,
                    testTag = if (isExpanded) "expanded_undo_chip" else "inline_undo_chip",
                    onClick = {
                        onSendKey(0x5A, listOf("ctrl"))
                        onPullLatest()
                    }
                )
            }
            item(key = "redo_key") {
                EditorToolChip(
                    label = "Redo",
                    icon = Icons.AutoMirrored.Rounded.Redo,
                    enabled = isConnected,
                    testTag = if (isExpanded) "expanded_redo_chip" else "inline_redo_chip",
                    onClick = {
                        onSendKey(0x59, listOf("ctrl"))
                        onPullLatest()
                    }
                )
            }
            item(key = "select_all_key") {
                EditorToolChip(
                    label = "All",
                    icon = Icons.Rounded.SelectAll,
                    enabled = isConnected,
                    testTag = if (isExpanded) "expanded_select_all_chip" else "inline_select_all_chip",
                    onClick = {
                        if (editorValue.text.isNotEmpty()) {
                            onValueChange(editorValue.copy(selection = TextRange(0, editorValue.text.length)))
                        }
                        onSendKey(0x41, listOf("ctrl"))
                    }
                )
            }
            item(key = "paste_key") {
                EditorToolChip(
                    label = "Paste",
                    icon = Icons.Rounded.ContentPaste,
                    enabled = isConnected && !activeWindow.isReadOnly,
                    testTag = if (isExpanded) "expanded_paste_chip" else "inline_paste_chip",
                    onClick = {
                        val clip = clipboardManager.getText()?.text.orEmpty()
                        if (clip.isNotEmpty()) {
                            val selStart = editorValue.selection.start.coerceIn(0, editorValue.text.length)
                            val selEnd = editorValue.selection.end.coerceIn(selStart, editorValue.text.length)
                            val nextText = editorValue.text.replaceRange(selStart, selEnd, clip)
                            onValueChange(TextFieldValue(nextText, TextRange(selStart + clip.length)))
                        }
                    }
                )
            }
            item(key = "copy_key") {
                EditorToolChip(
                    label = "Copy",
                    icon = Icons.Rounded.ContentCopy,
                    enabled = editorValue.text.isNotEmpty() && !activeWindow.isPassword,
                    testTag = if (isExpanded) "editor_copy_button" else "inline_editor_copy_chip",
                    onClick = { onCopyToPhone(editorValue.text) }
                )
            }
            item(key = "clear_key") {
                EditorToolChip(
                    label = "Clear",
                    icon = Icons.Rounded.DeleteSweep,
                    enabled = editorValue.text.isNotEmpty(),
                    testTag = if (isExpanded) "editor_clear_button" else "inline_editor_clear_chip",
                    onClick = onClearEditor
                )
            }
        }

        // Primary full-sync button (prominent when Instant is off or expanded, compact row otherwise)
        if (!instantLiveTyping || isExpanded) {
            Button(
                onClick = { onPushFullText(editorValue.text) },
                enabled = isConnected && !activeWindow.isPassword && !activeWindow.isReadOnly,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag(if (isExpanded) "editor_push_text_button" else "inline_push_text_button")
            ) {
                Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (instantLiveTyping) "Force Sync Full Text to PC" else "Push Text to Active PC Window",
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun ActiveWindowEditorDialog(
    activeWindow: ActiveWindowContext,
    appIcon: ImageVector,
    editorValue: TextFieldValue,
    isConnected: Boolean,
    instantLiveTyping: Boolean,
    lastTransmitLabel: String,
    onDismiss: () -> Unit,
    onValueChange: (TextFieldValue) -> Unit,
    onInstantLiveTypingChanged: (Boolean) -> Unit,
    onPullLatest: () -> Unit,
    onPushFullText: (String) -> Unit,
    onSendKey: (vkCode: Int, modifiers: List<String>) -> Unit,
    onCopyToPhone: (String) -> Unit,
    onClearEditor: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 20.dp)
                .widthIn(max = 720.dp)
                .testTag("active_window_editor_dialog")
        ) {
            LiveSyncedEditorContent(
                activeWindow = activeWindow,
                appIcon = appIcon,
                editorValue = editorValue,
                isConnected = isConnected,
                instantLiveTyping = instantLiveTyping,
                lastTransmitLabel = lastTransmitLabel,
                isExpanded = true,
                onValueChange = onValueChange,
                onInstantLiveTypingChanged = onInstantLiveTypingChanged,
                onPullLatest = onPullLatest,
                onPushFullText = onPushFullText,
                onSendKey = onSendKey,
                onCopyToPhone = onCopyToPhone,
                onClearEditor = onClearEditor,
                onClose = onDismiss,
                modifier = Modifier.padding(16.dp)
            )
        }
    }
}

@Composable
private fun EditorToolChip(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    AssistChip(
        onClick = onClick,
        enabled = enabled,
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(15.dp)
            )
        },
        label = {
            Text(
                text = label,
                fontSize = 12.sp,
                maxLines = 1,
                softWrap = false
            )
        },
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag(testTag)
    )
}
