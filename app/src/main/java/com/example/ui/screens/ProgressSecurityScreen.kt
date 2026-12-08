package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.data.local.StudyPreferences
import com.example.ui.state.AnalyticsSnapshot

@Composable
fun ProgressSecurityScreen(
  analytics: AnalyticsSnapshot,
  preferences: StudyPreferences,
  vaultFingerprint: String,
  userDisplayName: String,
  userEmail: String?,
  onLogStudySession: (String, Int) -> Unit,
  onSaveNotificationSettings: (Int, Int, Int) -> Unit,
  onConfigureSyncPassphrase: (String) -> Unit,
  onSignOut: () -> Unit,
) {
  val context = LocalContext.current
  var showLogDialog by remember { mutableStateOf(false) }
  var showPassphraseDialog by remember { mutableStateOf(false) }
  var leadMinutes by remember(preferences.notifyLeadMinutes) {
    mutableIntStateOf(preferences.notifyLeadMinutes)
  }
  var notifyHour by remember(preferences.preferredNotifyHour) {
    mutableIntStateOf(preferences.preferredNotifyHour)
  }
  var notifyMinute by remember(preferences.preferredNotifyMinute) {
    mutableIntStateOf(preferences.preferredNotifyMinute)
  }

  val notifPermLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission(),
    onResult = { granted ->
      if (granted) onSaveNotificationSettings(leadMinutes, notifyHour, notifyMinute)
    },
  )

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column {
          Text("Analytics & Vault", style = MaterialTheme.typography.headlineMedium)
          Text(
            text = "$userDisplayName • ${userEmail ?: "Signed in"}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Button(
          onClick = { showLogDialog = true },
          modifier = Modifier.testTag("log_study_session_button"),
        ) {
          Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("Log")
        }
      }
    }

    // Streak & 14-day Canvas Chart
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Icon(
                imageVector = Icons.Rounded.LocalFireDepartment,
                contentDescription = "Study streak",
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(28.dp),
              )
              Column {
                Text(
                  text = "${analytics.currentStreakDays}-Day Study Streak",
                  style = MaterialTheme.typography.titleLarge,
                )
                Text(
                  text = "${analytics.totalMinutesLast14Days} min studied in last 14 days",
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }

          val barActiveColor = MaterialTheme.colorScheme.primary
          val barGoalColor = MaterialTheme.colorScheme.tertiary
          val barEmptyColor = MaterialTheme.colorScheme.surfaceVariant
          val goalMinutes = preferences.dailyGoalMinutes.coerceAtLeast(15)

          Canvas(
            modifier = Modifier
              .fillMaxWidth()
              .height(130.dp),
          ) {
            val points = analytics.dailyHistory
            if (points.isNotEmpty()) {
              val maxMin = maxOf(goalMinutes, points.maxOf { it.minutes }, 30)
              val slotWidth = size.width / points.size
              val barWidth = (slotWidth * 0.62f).coerceAtLeast(6f)
              points.forEachIndexed { idx, pt ->
                val ratio = (pt.minutes.toFloat() / maxMin.toFloat()).coerceIn(0.06f, 1f)
                val barHeight = if (pt.minutes == 0) size.height * 0.08f else size.height * ratio
                val x = idx * slotWidth + (slotWidth - barWidth) / 2f
                val y = size.height - barHeight
                val color: Color = when {
                  pt.minutes >= goalMinutes -> barGoalColor
                  pt.minutes > 0 -> barActiveColor
                  else -> barEmptyColor
                }
                drawRoundRect(
                  color = color,
                  topLeft = Offset(x, y),
                  size = Size(barWidth, barHeight),
                  cornerRadius = CornerRadius(6f, 6f),
                )
              }
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            analytics.dailyHistory.takeLast(7).forEach { pt ->
              Text(
                text = pt.label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }

    // Subject Mastery Levels
    item {
      Text("Subject Mastery & Knowledge Gaps", style = MaterialTheme.typography.titleMedium)
    }

    if (analytics.subjectMasteries.isEmpty()) {
      item {
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = "Complete flashcards, quizzes, or study sessions to visualize per-subject mastery levels.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
          )
        }
      }
    } else {
      items(analytics.subjectMasteries, key = { it.subject }) { item ->
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(item.subject, style = MaterialTheme.typography.titleMedium)
              Text(
                text = "${item.masteryPercent}% Mastery • ${item.studyMinutes}m",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
              )
            }
            LinearProgressIndicator(
              progress = { item.masteryPercent / 100f },
              modifier = Modifier
                .fillMaxWidth()
                .height(8.dp),
              color = if (item.masteryPercent >= 70) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary,
            )
            if (item.weakTopics.isNotEmpty()) {
              Text(
                text = "Focus gaps: ${item.weakTopics.joinToString(" • ")}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
              )
            }
          }
        }
      }
    }

    // Customizable Push Notifications Card
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.NotificationsActive, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
            Text("Customizable Deadline Alerts", style = MaterialTheme.typography.titleMedium)
          }
          Text(
            text = "Lead time: $leadMinutes min before deadline • Daily check-in at ${"%02d:%02d".format(notifyHour, notifyMinute)}",
            style = MaterialTheme.typography.bodyMedium,
          )
          Slider(
            value = leadMinutes.toFloat(),
            onValueChange = { leadMinutes = (it.toInt() / 5 * 5).coerceIn(5, 180) },
            valueRange = 5f..180f,
          )
          Slider(
            value = notifyHour.toFloat(),
            onValueChange = { notifyHour = it.toInt().coerceIn(0, 23) },
            valueRange = 0f..23f,
          )
          Button(
            onClick = {
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                  context,
                  Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) {
                  notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                  return@Button
                }
              }
              onSaveNotificationSettings(leadMinutes, notifyHour, notifyMinute)
            },
            modifier = Modifier
              .fillMaxWidth()
              .testTag("save_notification_prefs_button"),
          ) {
            Text("Save Alert Schedule & Test Notification")
          }
        }
      }
    }

    // End-to-End Encryption Vault Card
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.Security, contentDescription = "E2EE Security")
            Text("End-to-End Encryption (AES-256-GCM)", style = MaterialTheme.typography.titleMedium)
          }
          Text(
            text = "Device Keystore Fingerprint: $vaultFingerprint",
            style = MaterialTheme.typography.labelSmall,
          )
          Text(
            text = if (preferences.hasPassphrase) {
              "Cross-device sync passphrase active (PBKDF2-SHA256 wrapped)."
            } else {
              "Set an E2EE sync passphrase to decrypt backed-up books across multiple devices."
            },
            style = MaterialTheme.typography.bodyMedium,
          )
          OutlinedButton(
            onClick = { showPassphraseDialog = true },
            modifier = Modifier
              .fillMaxWidth()
              .testTag("configure_e2ee_passphrase_button"),
          ) {
            Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (preferences.hasPassphrase) "Update E2EE Sync Passphrase" else "Set E2EE Sync Passphrase")
          }
        }
      }
    }

    item {
      OutlinedButton(
        onClick = onSignOut,
        modifier = Modifier
          .fillMaxWidth()
          .testTag("sign_out_button"),
      ) {
        Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Sign Out")
      }
      Spacer(Modifier.height(16.dp))
    }
  }

  if (showLogDialog) {
    LogStudyDialog(
      onDismiss = { showLogDialog = false },
      onLog = { subj, mins ->
        onLogStudySession(subj, mins)
        showLogDialog = false
      },
    )
  }

  if (showPassphraseDialog) {
    PassphraseDialog(
      onDismiss = { showPassphraseDialog = false },
      onSave = { pass ->
        onConfigureSyncPassphrase(pass)
        showPassphraseDialog = false
      },
    )
  }
}

@Composable
private fun LogStudyDialog(
  onDismiss: () -> Unit,
  onLog: (String, Int) -> Unit,
) {
  var subject by remember { mutableStateOf("Mathematics") }
  var minutes by remember { mutableIntStateOf(30) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Log Study Minutes") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
          value = subject,
          onValueChange = { subject = it },
          label = { Text("Subject") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Text("$minutes minutes studied", style = MaterialTheme.typography.labelLarge)
        Slider(
          value = minutes.toFloat(),
          onValueChange = { minutes = (it.toInt() / 5 * 5).coerceIn(5, 240) },
          valueRange = 5f..240f,
        )
      }
    },
    confirmButton = {
      Button(onClick = { onLog(subject, minutes) }) { Text("Save Log") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}

@Composable
private fun PassphraseDialog(
  onDismiss: () -> Unit,
  onSave: (String) -> Unit,
) {
  var pass by remember { mutableStateOf("") }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("E2EE Cross-Device Passphrase") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = "Your books and notes are encrypted locally with this key before uploading to Firebase.",
          style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedTextField(
          value = pass,
          onValueChange = { pass = it },
          label = { Text("Passphrase (min 6 characters)") },
          visualTransformation = PasswordVisualTransformation(),
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(onClick = { onSave(pass) }, enabled = pass.length >= 6) {
        Text("Unlock Key")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}
