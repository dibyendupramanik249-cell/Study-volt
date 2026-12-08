package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.ai.CurriculumAdjustment
import com.example.data.local.LocalStudyPlanEntity
import com.example.data.local.StudyPreferences
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun PlanCalendarScreen(
  plans: List<LocalStudyPlanEntity>,
  preferences: StudyPreferences,
  currentStreak: Int,
  isAiBusy: Boolean,
  curriculumAdjustment: CurriculumAdjustment?,
  onAddPlan: (String, String, Long, Int, Boolean, Int) -> Unit,
  onTogglePlan: (LocalStudyPlanEntity) -> Unit,
  onDeletePlan: (String) -> Unit,
  onAnalyzeGaps: () -> Unit,
  onApplyAdjustment: (CurriculumAdjustment) -> Unit,
  onUpdatePreferences: (Int, String, String) -> Unit,
) {
  val context = LocalContext.current
  var selectedDayOffset by remember { mutableIntStateOf(-1) } // -1 = All Upcoming
  var showAddDialog by remember { mutableStateOf(false) }
  var showTuneDialog by remember { mutableStateOf(false) }

  val notificationPermLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission(),
    onResult = { /* Scheduled cleanly when granted */ },
  )

  val days = remember {
    val cal = Calendar.getInstance()
    val dayFmt = SimpleDateFormat("EEE", Locale.US)
    val numFmt = SimpleDateFormat("dd", Locale.US)
    (0 until 7).map { offset ->
      val d = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, offset) }
      Triple(offset, dayFmt.format(d.time), numFmt.format(d.time))
    }
  }

  val filteredPlans = remember(plans, selectedDayOffset) {
    if (selectedDayOffset < 0) {
      plans
    } else {
      val target = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, selectedDayOffset) }
      val targetDay = target.get(Calendar.DAY_OF_YEAR)
      val targetYear = target.get(Calendar.YEAR)
      plans.filter { plan ->
        val c = Calendar.getInstance().apply { timeInMillis = plan.dueAtMillis }
        c.get(Calendar.DAY_OF_YEAR) == targetDay && c.get(Calendar.YEAR) == targetYear
      }
    }
  }

  Scaffold(
    floatingActionButton = {
      FloatingActionButton(
        onClick = { showAddDialog = true },
        containerColor = MaterialTheme.colorScheme.secondary,
        contentColor = MaterialTheme.colorScheme.onSecondary,
        modifier = Modifier.testTag("add_study_plan_fab"),
      ) {
        Icon(Icons.Rounded.Add, contentDescription = "Add study session")
      }
    },
  ) { innerPadding ->
    LazyColumn(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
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
            Text(
              text = "Shared Study Plan",
              style = MaterialTheme.typography.headlineMedium,
            )
            Text(
              text = "${preferences.dailyGoalMinutes}m goal • ${preferences.tutorPacing} • $currentStreak-day streak",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          IconButton(
            onClick = { showTuneDialog = true },
            modifier = Modifier.testTag("tune_ai_schedule_button"),
          ) {
            Icon(Icons.Rounded.Tune, contentDescription = "Customize AI study schedule")
          }
        }
      }

      // 7-day calendar strip
      item {
        LazyRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          item {
            FilterChip(
              selected = selectedDayOffset == -1,
              onClick = { selectedDayOffset = -1 },
              label = { Text("All (${plans.size})") },
              modifier = Modifier.testTag("calendar_all_chip"),
            )
          }
          items(days) { (offset, dow, dom) ->
            val selected = selectedDayOffset == offset
            Surface(
              color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
              shape = RoundedCornerShape(14.dp),
              tonalElevation = if (selected) 4.dp else 1.dp,
              modifier = Modifier
                .width(56.dp)
                .clickable { selectedDayOffset = offset }
                .testTag("calendar_day_$offset"),
            ) {
              Column(
                modifier = Modifier.padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
              ) {
                Text(
                  text = dow,
                  style = MaterialTheme.typography.labelSmall,
                  color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                  text = dom,
                  style = MaterialTheme.typography.titleMedium,
                  color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                )
              }
            }
          }
        }
      }

      // StudyBuddy-Lite AI Curriculum Optimizer Card
      item {
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = "StudyBuddy-Lite AI",
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "StudyBuddy-Lite Adaptive Curriculum",
                  style = MaterialTheme.typography.titleMedium,
                  color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                  text = "Identifies quiz & flashcard gaps and tunes your calendar",
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                )
              }
            }

            Button(
              onClick = onAnalyzeGaps,
              enabled = !isAiBusy,
              modifier = Modifier
                .fillMaxWidth()
                .testTag("analyze_gaps_button"),
            ) {
              if (isAiBusy) {
                CircularProgressIndicator(
                  modifier = Modifier.size(18.dp),
                  strokeWidth = 2.dp,
                  color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.width(8.dp))
                Text("Analyzing Knowledge Gaps...")
              } else {
                Text("Optimize Study Plan with AI")
              }
            }

            AnimatedVisibility(visible = curriculumAdjustment != null) {
              curriculumAdjustment?.let { adj ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                  Text(
                    text = adj.tutorSummary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                  )
                  if (adj.identifiedGaps.isNotEmpty()) {
                    Text(
                      text = "Detected gaps: ${adj.identifiedGaps.joinToString(" • ")}",
                      style = MaterialTheme.typography.labelLarge,
                      color = MaterialTheme.colorScheme.secondary,
                    )
                  }
                  adj.recommendedSessions.forEach { rec ->
                    Surface(
                      color = MaterialTheme.colorScheme.surface,
                      shape = RoundedCornerShape(10.dp),
                      modifier = Modifier.fillMaxWidth(),
                    ) {
                      Column(modifier = Modifier.padding(10.dp)) {
                        Text(
                          text = "${rec.subject}: ${rec.title} (${rec.durationMinutes}m)",
                          style = MaterialTheme.typography.labelLarge,
                        )
                        if (rec.reason.isNotBlank()) {
                          Text(
                            text = rec.reason,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                          )
                        }
                      }
                    }
                  }
                  OutlinedButton(
                    onClick = { onApplyAdjustment(adj) },
                    modifier = Modifier
                      .fillMaxWidth()
                      .testTag("apply_ai_sessions_button"),
                  ) {
                    Text("Add Recommended Sessions to Calendar")
                  }
                }
              }
            }
          }
        }
      }

      if (filteredPlans.isEmpty()) {
        item {
          Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Icon(
                imageVector = Icons.Rounded.Schedule,
                contentDescription = "Empty schedule",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(36.dp),
              )
              Text("No sessions scheduled", style = MaterialTheme.typography.titleMedium)
              Text(
                text = "Tap + to add a deadline or let StudyBuddy-Lite build one from your gaps.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      } else {
        items(filteredPlans, key = { it.id }) { plan ->
          StudyPlanCard(
            plan = plan,
            onToggle = { onTogglePlan(plan) },
            onDelete = { onDeletePlan(plan.id) },
          )
        }
      }

      item { Spacer(Modifier.height(72.dp)) }
    }
  }

  if (showAddDialog) {
    AddStudyPlanDialog(
      defaultLeadMinutes = preferences.notifyLeadMinutes,
      onDismiss = { showAddDialog = false },
      onConfirm = { title, subject, hoursAhead, duration, notifyEnabled, leadMinutes ->
        if (notifyEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
          ) == PackageManager.PERMISSION_GRANTED
          if (!granted) {
            notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
          }
        }
        val dueAt = System.currentTimeMillis() + (hoursAhead * 3600_000L)
        onAddPlan(title, subject, dueAt, duration, notifyEnabled, leadMinutes)
        showAddDialog = false
      },
    )
  }

  if (showTuneDialog) {
    TuneAiPreferencesDialog(
      preferences = preferences,
      onDismiss = { showTuneDialog = false },
      onSave = { goal, pacing, window ->
        onUpdatePreferences(goal, pacing, window)
        showTuneDialog = false
      },
    )
  }
}

@Composable
private fun StudyPlanCard(
  plan: LocalStudyPlanEntity,
  onToggle: () -> Unit,
  onDelete: () -> Unit,
) {
  val dateStr = remember(plan.dueAtMillis) {
    SimpleDateFormat("EEE, MMM d • h:mm a", Locale.US).format(Date(plan.dueAtMillis))
  }
  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    modifier = Modifier
      .fillMaxWidth()
      .testTag("plan_card_${plan.id}"),
  ) {
    Row(
      modifier = Modifier.padding(14.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      IconButton(
        onClick = onToggle,
        modifier = Modifier.testTag("toggle_plan_${plan.id}"),
      ) {
        Icon(
          imageVector = if (plan.completed) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
          contentDescription = if (plan.completed) "Completed" else "Mark completed",
          tint = if (plan.completed) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
        )
      }
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
          text = plan.title,
          style = MaterialTheme.typography.titleMedium,
          textDecoration = if (plan.completed) TextDecoration.LineThrough else null,
        )
        Text(
          text = "${plan.subject} • ${plan.durationMinutes} min • $dateStr",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (plan.notifyEnabled) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Icon(
              imageVector = Icons.Rounded.NotificationsActive,
              contentDescription = "Reminder set",
              tint = MaterialTheme.colorScheme.secondary,
              modifier = Modifier.size(14.dp),
            )
            Text(
              text = "Alert ${plan.notifyLeadMinutes}m before deadline",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.secondary,
            )
          }
        }
      }
      IconButton(onClick = onDelete) {
        Icon(
          imageVector = Icons.Rounded.DeleteOutline,
          contentDescription = "Delete study session",
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun AddStudyPlanDialog(
  defaultLeadMinutes: Int,
  onDismiss: () -> Unit,
  onConfirm: (String, String, Int, Int, Boolean, Int) -> Unit,
) {
  var title by remember { mutableStateOf("") }
  var subject by remember { mutableStateOf("Computer Science") }
  var hoursAhead by remember { mutableIntStateOf(24) }
  var duration by remember { mutableIntStateOf(45) }
  var notifyEnabled by remember { mutableStateOf(true) }
  var leadMinutes by remember { mutableIntStateOf(defaultLeadMinutes) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("New Study Session / Deadline") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
          value = title,
          onValueChange = { title = it },
          label = { Text("Title") },
          singleLine = true,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("plan_title_input"),
        )
        OutlinedTextField(
          value = subject,
          onValueChange = { subject = it },
          label = { Text("Subject") },
          singleLine = true,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("plan_subject_input"),
        )
        Text("Due in $hoursAhead hours (${duration}m study block)", style = MaterialTheme.typography.labelLarge)
        Slider(
          value = hoursAhead.toFloat(),
          onValueChange = { hoursAhead = it.toInt().coerceIn(1, 168) },
          valueRange = 1f..168f,
        )
        Slider(
          value = duration.toFloat(),
          onValueChange = { duration = (it.toInt() / 5 * 5).coerceIn(15, 180) },
          valueRange = 15f..180f,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
          Checkbox(checked = notifyEnabled, onCheckedChange = { notifyEnabled = it })
          Text("Push reminder ($leadMinutes min before)")
        }
        if (notifyEnabled) {
          Slider(
            value = leadMinutes.toFloat(),
            onValueChange = { leadMinutes = (it.toInt() / 5 * 5).coerceIn(5, 120) },
            valueRange = 5f..120f,
          )
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          onConfirm(title, subject, hoursAhead, duration, notifyEnabled, leadMinutes)
        },
        modifier = Modifier.testTag("save_plan_button"),
      ) {
        Text("Schedule")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    },
  )
}

@Composable
private fun TuneAiPreferencesDialog(
  preferences: StudyPreferences,
  onDismiss: () -> Unit,
  onSave: (Int, String, String) -> Unit,
) {
  var goalMinutes by remember { mutableIntStateOf(preferences.dailyGoalMinutes) }
  var pacing by remember { mutableStateOf(preferences.tutorPacing) }
  var focusWindow by remember { mutableStateOf(preferences.preferredFocusWindow) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Customize StudyBuddy-Lite AI") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Daily Study Target: $goalMinutes min", style = MaterialTheme.typography.labelLarge)
        Slider(
          value = goalMinutes.toFloat(),
          onValueChange = { goalMinutes = (it.toInt() / 15 * 15).coerceIn(15, 300) },
          valueRange = 15f..300f,
        )
        Text("Curriculum Pacing", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf("Gentle", "Balanced", "Intensive").forEach { option ->
            FilterChip(
              selected = pacing == option,
              onClick = { pacing = option },
              label = { Text(option) },
            )
          }
        }
        Text("Preferred Focus Window", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf("Morning", "Afternoon", "Evening").forEach { option ->
            FilterChip(
              selected = focusWindow == option,
              onClick = { focusWindow = option },
              label = { Text(option) },
            )
          }
        }
      }
    },
    confirmButton = {
      Button(onClick = { onSave(goalMinutes, pacing, focusWindow) }) {
        Text("Save AI Settings")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    },
  )
}
