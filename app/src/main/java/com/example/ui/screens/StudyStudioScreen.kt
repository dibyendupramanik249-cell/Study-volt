package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Quiz
import androidx.compose.material.icons.rounded.Style
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ai.ActiveAiEngine
import com.example.ai.GeneratedQuizQuestion
import com.example.ai.TutorChatMessage
import com.example.data.local.LocalFlashcardEntity
import com.example.data.local.StudyPreferences
import com.example.ui.state.DecryptedNoteUi

@Composable
fun StudyStudioScreen(
  notes: List<DecryptedNoteUi>,
  flashcards: List<LocalFlashcardEntity>,
  activeQuiz: List<GeneratedQuizQuestion>,
  tutorMessages: List<TutorChatMessage>,
  streamingTutorReply: String?,
  isAiBusy: Boolean,
  activeEngine: ActiveAiEngine,
  localModelStatus: String,
  preferences: StudyPreferences,
  onSaveNote: (String, String, String, Boolean) -> Unit,
  onImportNoteFile: (Uri, String) -> Unit,
  onGenerateFlashcards: (String, String) -> Unit,
  onRateFlashcard: (LocalFlashcardEntity, Int) -> Unit,
  onGenerateQuiz: (String, String, String) -> Unit,
  onSubmitQuiz: (Int, Int, List<String>) -> Unit,
  onSendTutorMessage: (String) -> Unit,
  onImportLocalModel: (Uri) -> Unit,
  onTogglePreferLocalGemma: (Boolean) -> Unit,
) {
  var selectedTab by remember { mutableIntStateOf(0) } // 0 = Notes & Cards, 1 = Quiz Maker, 2 = StudyBuddy-Lite

  Column(modifier = Modifier.fillMaxSize()) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Text("Study Studio & AI", style = MaterialTheme.typography.headlineMedium)
      SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        val labels = listOf("Notes & Cards", "Quiz Maker", "StudyBuddy")
        labels.forEachIndexed { idx, label ->
          SegmentedButton(
            selected = selectedTab == idx,
            onClick = { selectedTab = idx },
            shape = SegmentedButtonDefaults.itemShape(index = idx, count = labels.size),
            modifier = Modifier.testTag("studio_tab_$idx"),
          ) {
            Text(label, maxLines = 1)
          }
        }
      }
    }

    when (selectedTab) {
      0 -> NotesAndFlashcardsPane(
        notes = notes,
        flashcards = flashcards,
        isAiBusy = isAiBusy,
        onSaveNote = onSaveNote,
        onImportNoteFile = onImportNoteFile,
        onGenerateFlashcards = onGenerateFlashcards,
        onRateFlashcard = onRateFlashcard,
      )
      1 -> QuizMakerPane(
        notes = notes,
        activeQuiz = activeQuiz,
        isAiBusy = isAiBusy,
        onGenerateQuiz = onGenerateQuiz,
        onSubmitQuiz = onSubmitQuiz,
      )
      else -> TutorChatPane(
        messages = tutorMessages,
        streamingReply = streamingTutorReply,
        isAiBusy = isAiBusy,
        activeEngine = activeEngine,
        localModelStatus = localModelStatus,
        preferLocalGemma = preferences.preferLocalGemma,
        onSendMessage = onSendTutorMessage,
        onImportLocalModel = onImportLocalModel,
        onTogglePreferLocalGemma = onTogglePreferLocalGemma,
      )
    }
  }
}

@Composable
private fun NotesAndFlashcardsPane(
  notes: List<DecryptedNoteUi>,
  flashcards: List<LocalFlashcardEntity>,
  isAiBusy: Boolean,
  onSaveNote: (String, String, String, Boolean) -> Unit,
  onImportNoteFile: (Uri, String) -> Unit,
  onGenerateFlashcards: (String, String) -> Unit,
  onRateFlashcard: (LocalFlashcardEntity, Int) -> Unit,
) {
  var showAddNote by remember { mutableStateOf(false) }
  var reviewingDeck by remember { mutableStateOf(false) }
  var currentCardIndex by remember { mutableIntStateOf(0) }
  var showBack by remember { mutableStateOf(false) }
  var importSubject by remember { mutableStateOf("General") }

  val noteFileLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
    onResult = { uri ->
      if (uri != null) onImportNoteFile(uri, importSubject)
    },
  )

  LazyColumn(
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Button(
          onClick = { showAddNote = true },
          modifier = Modifier
            .weight(1f)
            .testTag("new_encrypted_note_button"),
        ) {
          Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("New Note")
        }
        OutlinedButton(
          onClick = {
            noteFileLauncher.launch(arrayOf("text/plain", "text/markdown", "application/pdf"))
          },
          modifier = Modifier
            .weight(1f)
            .testTag("import_note_file_button"),
        ) {
          Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Upload File")
        }
      }
    }

    // Flashcards Deck Review Card
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Icon(Icons.Rounded.Style, contentDescription = "Flashcards")
              Text(
                text = "Flashcard Vault (${flashcards.size} cards)",
                style = MaterialTheme.typography.titleMedium,
              )
            }
            if (flashcards.isNotEmpty()) {
              Button(
                onClick = {
                  currentCardIndex = 0
                  showBack = false
                  reviewingDeck = !reviewingDeck
                },
                modifier = Modifier.testTag("study_flashcards_button"),
              ) {
                Text(if (reviewingDeck) "Close" else "Review")
              }
            }
          }

          if (reviewingDeck && flashcards.isNotEmpty()) {
            val card = flashcards[currentCardIndex % flashcards.size]
            Surface(
              color = MaterialTheme.colorScheme.surface,
              shape = RoundedCornerShape(16.dp),
              tonalElevation = 3.dp,
              modifier = Modifier
                .fillMaxWidth()
                .clickable { showBack = !showBack }
                .testTag("flashcard_flip_surface"),
            ) {
              Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Text(
                  text = "${card.subject} • Mastery ${card.masteryLevel}/5 • Tap to flip",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.primary,
                )
                Text(
                  text = if (showBack) card.back else card.front,
                  style = MaterialTheme.typography.titleLarge,
                )
              }
            }
            if (showBack) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                listOf("Again" to 0, "Hard" to 1, "Good" to 2, "Easy" to 3).forEach { (label, score) ->
                  OutlinedButton(
                    onClick = {
                      onRateFlashcard(card, score)
                      currentCardIndex = (currentCardIndex + 1) % flashcards.size
                      showBack = false
                    },
                    modifier = Modifier.weight(1f),
                  ) {
                    Text(label, maxLines = 1)
                  }
                }
              }
            }
          }
        }
      }
    }

    if (notes.isEmpty()) {
      item {
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text("No Encrypted Notes Yet", style = MaterialTheme.typography.titleMedium)
            Text(
              text = "Upload lecture notes or write a summary. All notes are AES-256-GCM encrypted locally before cloud sync.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    } else {
      items(notes, key = { it.id }) { note ->
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(note.title, style = MaterialTheme.typography.titleMedium)
                Text(
                  text = note.subject,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.primary,
                )
              }
              Icon(
                imageVector = if (note.cloudSynced) Icons.Rounded.CloudDone else Icons.Rounded.Lock,
                contentDescription = if (note.cloudSynced) "Encrypted & Cloud Synced" else "Encrypted Locally",
                tint = MaterialTheme.colorScheme.tertiary,
              )
            }
            Text(
              text = note.content.take(220) + if (note.content.length > 220) "..." else "",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
              onClick = { onGenerateFlashcards(note.subject, note.content) },
              enabled = !isAiBusy,
              modifier = Modifier
                .fillMaxWidth()
                .testTag("gen_cards_${note.id}"),
            ) {
              if (isAiBusy) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Generating Flashcards...")
              } else {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Generate AI Flashcards from Note")
              }
            }
          }
        }
      }
    }
  }

  if (showAddNote) {
    AddNoteDialog(
      onDismiss = { showAddNote = false },
      onSave = { title, subject, body, sync ->
        importSubject = subject
        onSaveNote(title, subject, body, sync)
        showAddNote = false
      },
    )
  }
}

@Composable
private fun QuizMakerPane(
  notes: List<DecryptedNoteUi>,
  activeQuiz: List<GeneratedQuizQuestion>,
  isAiBusy: Boolean,
  onGenerateQuiz: (String, String, String) -> Unit,
  onSubmitQuiz: (Int, Int, List<String>) -> Unit,
) {
  var subject by remember { mutableStateOf("Biology") }
  var topic by remember { mutableStateOf("Cellular Respiration") }
  var selectedNoteIdx by remember { mutableIntStateOf(-1) }
  val selectedAnswers = remember(activeQuiz) {
    mutableStateListOf<Int>().apply { repeat(activeQuiz.size) { add(-1) } }
  }
  var submitted by remember(activeQuiz) { mutableStateOf(false) }

  LazyColumn(
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.Quiz, contentDescription = "Active Recall Quiz Maker", tint = MaterialTheme.colorScheme.primary)
            Text("Active Recall Quiz Maker", style = MaterialTheme.typography.titleMedium)
          }
          OutlinedTextField(
            value = subject,
            onValueChange = { subject = it },
            label = { Text("Subject") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
            value = topic,
            onValueChange = { topic = it },
            label = { Text("Topic or Exam Chapter") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          if (notes.isNotEmpty()) {
            Text("Optional: Ground quiz in an encrypted note", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              notes.take(3).forEachIndexed { idx, note ->
                FilterChip(
                  selected = selectedNoteIdx == idx,
                  onClick = {
                    selectedNoteIdx = if (selectedNoteIdx == idx) -1 else idx
                    if (selectedNoteIdx >= 0) {
                      subject = note.subject
                      topic = note.title
                    }
                  },
                  label = { Text(note.title.take(16)) },
                )
              }
            }
          }
          Button(
            onClick = {
              val source = if (selectedNoteIdx in notes.indices) notes[selectedNoteIdx].content else ""
              onGenerateQuiz(subject, topic, source)
            },
            enabled = !isAiBusy,
            modifier = Modifier
              .fillMaxWidth()
              .testTag("generate_quiz_button"),
          ) {
            if (isAiBusy) {
              CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
              Spacer(Modifier.width(8.dp))
              Text("Building Quiz...")
            } else {
              Text("Generate 5-Question Quiz")
            }
          }
        }
      }
    }

    items(activeQuiz.size) { qIndex ->
      val q = activeQuiz[qIndex]
      val chosen = selectedAnswers.getOrElse(qIndex) { -1 }
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "Q${qIndex + 1} • ${q.topic}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
          )
          Text(q.question, style = MaterialTheme.typography.titleMedium)
          q.options.forEachIndexed { optIdx, optText ->
            val isSelected = chosen == optIdx
            val bgColor = when {
              submitted && optIdx == q.correctIndex -> MaterialTheme.colorScheme.tertiaryContainer
              submitted && isSelected && optIdx != q.correctIndex -> MaterialTheme.colorScheme.errorContainer
              isSelected -> MaterialTheme.colorScheme.primaryContainer
              else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            }
            Surface(
              color = bgColor,
              shape = RoundedCornerShape(10.dp),
              modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !submitted) {
                  if (qIndex < selectedAnswers.size) selectedAnswers[qIndex] = optIdx
                },
            ) {
              Text(
                text = optText,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(12.dp),
              )
            }
          }
          if (submitted && q.explanation.isNotBlank()) {
            Text(
              text = q.explanation,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }

    if (activeQuiz.isNotEmpty()) {
      item {
        if (!submitted) {
          Button(
            onClick = { submitted = true },
            modifier = Modifier
              .fillMaxWidth()
              .testTag("grade_quiz_button"),
          ) {
            Text("Check Answers")
          }
        } else {
          val correct = activeQuiz.indices.count { i -> selectedAnswers.getOrNull(i) == activeQuiz[i].correctIndex }
          val weakTopics = activeQuiz.indices
            .filter { i -> selectedAnswers.getOrNull(i) != activeQuiz[i].correctIndex }
            .map { activeQuiz[it].topic }
          Button(
            onClick = { onSubmitQuiz(correct, activeQuiz.size, weakTopics) },
            modifier = Modifier
              .fillMaxWidth()
              .testTag("save_quiz_score_button"),
          ) {
            Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Save Score ($correct/${activeQuiz.size}) & Update Analytics")
          }
        }
      }
    }
  }
}

@Composable
private fun TutorChatPane(
  messages: List<TutorChatMessage>,
  streamingReply: String?,
  isAiBusy: Boolean,
  activeEngine: ActiveAiEngine,
  localModelStatus: String,
  preferLocalGemma: Boolean,
  onSendMessage: (String) -> Unit,
  onImportLocalModel: (Uri) -> Unit,
  onTogglePreferLocalGemma: (Boolean) -> Unit,
) {
  var inputText by remember { mutableStateOf("") }
  val modelPickerLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
    onResult = { uri -> if (uri != null) onImportLocalModel(uri) },
  )

  Column(modifier = Modifier.fillMaxSize()) {
    LazyColumn(
      modifier = Modifier.weight(1f),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      item {
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Image(
                painter = painterResource(id = R.drawable.img_study_buddy_1796721533445),
                contentDescription = "StudyBuddy-Lite AI Mascot",
                modifier = Modifier
                  .size(44.dp)
                  .clip(RoundedCornerShape(12.dp)),
              )
              Column(modifier = Modifier.weight(1f)) {
                Text("StudyBuddy-Lite", style = MaterialTheme.typography.titleMedium)
                Text(
                  text = activeEngine.displayName,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.primary,
                )
              }
              Switch(
                checked = preferLocalGemma,
                onCheckedChange = onTogglePreferLocalGemma,
              )
            }
            Text(
              text = localModelStatus,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
              onClick = { modelPickerLauncher.launch(arrayOf("*/*")) },
              modifier = Modifier
                .fillMaxWidth()
                .testTag("import_gemma_model_button"),
            ) {
              Icon(Icons.Rounded.Memory, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Load Local Gemma 2b-it-v2 (.litertlm)")
            }
          }
        }
      }

      if (messages.isEmpty() && streamingReply == null) {
        item {
          Surface(
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = "Ask StudyBuddy-Lite to quiz you, explain a tricky concept, or review your weakest quiz topics.",
              style = MaterialTheme.typography.bodyMedium,
              modifier = Modifier.padding(16.dp),
            )
          }
        }
      }

      items(messages) { msg ->
        Box(
          modifier = Modifier.fillMaxWidth(),
          contentAlignment = if (msg.isUser) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
          Surface(
            color = if (msg.isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(16.dp),
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxWidth(0.88f),
          ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              if (!msg.isUser) {
                Text(
                  text = msg.engineLabel,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.secondary,
                )
              }
              Text(
                text = msg.text,
                style = MaterialTheme.typography.bodyLarge,
                color = if (msg.isUser) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
              )
            }
          }
        }
      }

      if (streamingReply != null) {
        item {
          Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(0.88f),
          ) {
            Column(modifier = Modifier.padding(14.dp)) {
              Text(
                text = streamingReply.ifBlank { "Thinking..." },
                style = MaterialTheme.typography.bodyLarge,
              )
            }
          }
        }
      }
    }

    Surface(tonalElevation = 4.dp, modifier = Modifier.fillMaxWidth()) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedTextField(
          value = inputText,
          onValueChange = { inputText = it },
          placeholder = { Text("Ask StudyBuddy-Lite...") },
          modifier = Modifier
            .weight(1f)
            .testTag("tutor_chat_input"),
          maxLines = 3,
        )
        IconButton(
          onClick = {
            val q = inputText.trim()
            if (q.isNotBlank()) {
              inputText = ""
              onSendMessage(q)
            }
          },
          enabled = !isAiBusy && inputText.isNotBlank(),
          modifier = Modifier.testTag("send_tutor_message_button"),
        ) {
          Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Send to StudyBuddy-Lite")
        }
      }
    }
  }
}

@Composable
private fun AddNoteDialog(
  onDismiss: () -> Unit,
  onSave: (String, String, String, Boolean) -> Unit,
) {
  var title by remember { mutableStateOf("") }
  var subject by remember { mutableStateOf("Biology") }
  var body by remember { mutableStateOf("") }
  var syncToCloud by remember { mutableStateOf(true) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("New Encrypted Study Note") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = title,
          onValueChange = { title = it },
          label = { Text("Title") },
          singleLine = true,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("note_title_input"),
        )
        OutlinedTextField(
          value = subject,
          onValueChange = { subject = it },
          label = { Text("Subject") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = body,
          onValueChange = { body = it },
          label = { Text("Notes content (AES-256-GCM encrypted)") },
          minLines = 4,
          maxLines = 8,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("note_body_input"),
        )
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text("E2EE Cloud Sync", style = MaterialTheme.typography.bodyMedium)
          Switch(checked = syncToCloud, onCheckedChange = { syncToCloud = it })
        }
      }
    },
    confirmButton = {
      Button(
        onClick = { onSave(title, subject, body, syncToCloud) },
        enabled = body.isNotBlank(),
        modifier = Modifier.testTag("save_note_button"),
      ) {
        Text("Encrypt & Save")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    },
  )
}
