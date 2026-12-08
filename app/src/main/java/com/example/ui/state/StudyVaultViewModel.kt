package com.example.ui.state

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.ActiveAiEngine
import com.example.ai.CurriculumAdjustment
import com.example.ai.GeneratedQuizQuestion
import com.example.ai.StudyBuddyEngine
import com.example.ai.TutorChatMessage
import com.example.data.library.BookScraperRepository
import com.example.data.library.ScrapedBookCandidate
import com.example.data.local.LocalBookEntity
import com.example.data.local.LocalFlashcardEntity
import com.example.data.local.LocalNoteEntity
import com.example.data.local.LocalStudyLogEntity
import com.example.data.local.LocalStudyPlanEntity
import com.example.data.local.PreferencesRepository
import com.example.data.local.StudyPreferences
import com.example.data.local.StudyVaultDao
import com.example.data.remote.FirestoreRepository
import com.example.data.remote.FlashcardDto
import com.example.data.remote.GroupPostDto
import com.example.data.remote.QuizAttemptDto
import com.example.data.remote.StudyGroupDto
import com.example.notifications.DeadlineNotificationScheduler
import com.example.security.E2eeCryptoManager
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

sealed interface StreamState<out T> {
  data object Loading : StreamState<Nothing>
  data class Success<T>(val data: T) : StreamState<T>
  data class Error(val message: String) : StreamState<Nothing>
}

data class DecryptedBookUi(
  val id: String,
  val title: String,
  val author: String,
  val subject: String,
  val sourceRepo: String,
  val externalId: String,
  val content: String,
  val cloudSynced: Boolean,
  val checksum: String,
  val updatedAtMillis: Long,
)

data class DecryptedNoteUi(
  val id: String,
  val title: String,
  val subject: String,
  val content: String,
  val cloudSynced: Boolean,
  val updatedAtMillis: Long,
)

data class DailyStreakPoint(
  val dateKey: String,
  val label: String,
  val minutes: Int,
)

data class SubjectMasteryUi(
  val subject: String,
  val masteryPercent: Int,
  val studyMinutes: Int,
  val weakTopics: List<String>,
)

data class AnalyticsSnapshot(
  val currentStreakDays: Int,
  val totalMinutesLast14Days: Int,
  val dailyHistory: List<DailyStreakPoint>,
  val subjectMasteries: List<SubjectMasteryUi>,
)

data class StudyUiBanner(
  val message: String,
  val isError: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
class StudyVaultViewModel(
  private val currentUserId: String,
  private val appContext: Context,
  private val dao: StudyVaultDao,
  private val firestoreRepo: FirestoreRepository,
  private val prefsRepo: PreferencesRepository,
  private val cryptoManager: E2eeCryptoManager,
  private val aiEngine: StudyBuddyEngine,
  private val bookScraper: BookScraperRepository,
  private val notificationScheduler: DeadlineNotificationScheduler,
) : ViewModel() {

  private val _banner = MutableStateFlow<StudyUiBanner?>(null)
  val banner: StateFlow<StudyUiBanner?> = _banner.asStateFlow()

  private val _isAiBusy = MutableStateFlow(false)
  val isAiBusy: StateFlow<Boolean> = _isAiBusy.asStateFlow()

  private val _activeAiEngine = MutableStateFlow(ActiveAiEngine.FIREBASE_CLOUD)
  val activeAiEngine: StateFlow<ActiveAiEngine> = _activeAiEngine.asStateFlow()

  private val _localModelStatus = MutableStateFlow("Cloud Gemini active • Import Gemma 2b-it-v2 (.litertlm) for offline LLM")
  val localModelStatus: StateFlow<String> = _localModelStatus.asStateFlow()

  private val _curriculumAdjustment = MutableStateFlow<CurriculumAdjustment?>(null)
  val curriculumAdjustment: StateFlow<CurriculumAdjustment?> = _curriculumAdjustment.asStateFlow()

  private val _tutorMessages = MutableStateFlow<List<TutorChatMessage>>(emptyList())
  val tutorMessages: StateFlow<List<TutorChatMessage>> = _tutorMessages.asStateFlow()

  private val _streamingTutorReply = MutableStateFlow<String?>(null)
  val streamingTutorReply: StateFlow<String?> = _streamingTutorReply.asStateFlow()

  private val _activeQuiz = MutableStateFlow<List<GeneratedQuizQuestion>>(emptyList())
  val activeQuiz: StateFlow<List<GeneratedQuizQuestion>> = _activeQuiz.asStateFlow()

  private val _activeQuizSubject = MutableStateFlow("General")
  val activeQuizSubject: StateFlow<String> = _activeQuizSubject.asStateFlow()

  private val _activeQuizTopic = MutableStateFlow("Active Recall")
  val activeQuizTopic: StateFlow<String> = _activeQuizTopic.asStateFlow()

  private val _repoSearchResults = MutableStateFlow<List<ScrapedBookCandidate>>(emptyList())
  val repoSearchResults: StateFlow<List<ScrapedBookCandidate>> = _repoSearchResults.asStateFlow()

  private val _isScrapingBusy = MutableStateFlow(false)
  val isScrapingBusy: StateFlow<Boolean> = _isScrapingBusy.asStateFlow()

  private val _selectedGroupId = MutableStateFlow<String?>(null)
  val selectedGroupId: StateFlow<String?> = _selectedGroupId.asStateFlow()

  val preferences: StateFlow<StudyPreferences> = prefsRepo.preferences
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), StudyPreferences())

  private fun <T> Flow<T>.toStreamState(label: String): StateFlow<StreamState<T>> =
    map<T, StreamState<T>> { StreamState.Success(it) }
      .catch { error ->
        val firestoreError = generateSequence(error) { it.cause }
          .filterIsInstance<FirebaseFirestoreException>()
          .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val rootError = firestoreError ?: error
        Log.w(TAG, "Stream error on $label", rootError)
        emit(StreamState.Error(rootError.message ?: "Failed to load $label"))
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), StreamState.Loading)

  val studyPlans: StateFlow<List<LocalStudyPlanEntity>> = dao.observeStudyPlans(currentUserId)
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

  val notes: StateFlow<List<DecryptedNoteUi>> = dao.observeNotes(currentUserId)
    .map { entities ->
      entities.map { entity ->
        val plain = cryptoManager.decrypt(entity.encryptedContent, entity.iv).getOrElse {
          "[Encrypted — configure matching passphrase to unlock]"
        }
        DecryptedNoteUi(
          id = entity.id,
          title = entity.title,
          subject = entity.subject,
          content = plain,
          cloudSynced = entity.cloudSynced,
          updatedAtMillis = entity.updatedAtMillis,
        )
      }
    }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

  val books: StateFlow<List<DecryptedBookUi>> = dao.observeBooks(currentUserId)
    .map { entities ->
      entities.map { entity ->
        val plain = cryptoManager.decrypt(entity.encryptedContent, entity.iv).getOrElse {
          "[Encrypted — unlock with matching E2EE key]"
        }
        DecryptedBookUi(
          id = entity.id,
          title = entity.title,
          author = entity.author,
          subject = entity.subject,
          sourceRepo = entity.sourceRepo,
          externalId = entity.externalId,
          content = plain,
          cloudSynced = entity.cloudSynced,
          checksum = entity.checksum,
          updatedAtMillis = entity.updatedAtMillis,
        )
      }
    }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

  val flashcards: StateFlow<List<LocalFlashcardEntity>> = dao.observeFlashcards(currentUserId)
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

  val quizAttemptsState: StateFlow<StreamState<List<QuizAttemptDto>>> =
    firestoreRepo.observeQuizAttempts(currentUserId).toStreamState("quiz attempts")

  val studyGroupsState: StateFlow<StreamState<List<StudyGroupDto>>> =
    firestoreRepo.observeMyStudyGroups(currentUserId).toStreamState("study groups")

  val selectedGroupPostsState: StateFlow<StreamState<List<GroupPostDto>>> =
    _selectedGroupId.flatMapLatest { groupId ->
      if (groupId.isNullOrBlank()) {
        flowOf(StreamState.Success(emptyList()))
      } else {
        firestoreRepo.observeGroupPosts(groupId, currentUserId)
          .map<List<GroupPostDto>, StreamState<List<GroupPostDto>>> { posts ->
            StreamState.Success(posts.sortedByDescending { it.createdAt?.toDate()?.time ?: 0L })
          }
          .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
              .filterIsInstance<FirebaseFirestoreException>()
              .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val root = firestoreError ?: error
            emit(StreamState.Error(root.message ?: "Failed to load group posts"))
          }
      }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), StreamState.Success(emptyList()))

  val analytics: StateFlow<AnalyticsSnapshot> = combine(
    dao.observeStudyLogs(currentUserId),
    flashcards,
    quizAttemptsState,
  ) { logs, cards, quizState ->
    computeAnalytics(logs, cards, (quizState as? StreamState.Success)?.data.orEmpty())
  }.stateIn(
    viewModelScope,
    SharingStarted.WhileSubscribed(5000L),
    AnalyticsSnapshot(0, 0, emptyList(), emptyList()),
  )

  init {
    bootstrapSessionAndSync()
  }

  private fun bootstrapSessionAndSync() {
    viewModelScope.launch {
      val user = Firebase.auth.currentUser
      if (user != null) {
        val currentSalt = preferences.value.e2eeSalt.ifBlank { cryptoManager.generateSaltBase64() }
        prefsRepo.saveE2eeSalt(currentSalt, preferences.value.hasPassphrase)
        firestoreRepo.ensureUserProfile(user, currentSalt)
      }
    }

    // Sync cloud -> local encrypted Room database for cross-device continuity
    viewModelScope.launch {
      firestoreRepo.observeStudyPlans(currentUserId)
        .catch { e -> if (e is CancellationException) throw e }
        .collect { remotePlans ->
          val entities = remotePlans.map {
            LocalStudyPlanEntity(
              id = it.id,
              userId = currentUserId,
              title = it.title,
              subject = it.subject,
              dueAtMillis = it.dueAtMillis,
              durationMinutes = it.durationMinutes.toInt(),
              completed = it.completed,
              notifyEnabled = it.notifyEnabled,
              notifyLeadMinutes = it.notifyLeadMinutes.toInt(),
              groupId = it.groupId,
              updatedAtMillis = it.updatedAt?.toDate()?.time ?: System.currentTimeMillis(),
            )
          }
          dao.upsertStudyPlans(entities)
        }
    }

    viewModelScope.launch {
      firestoreRepo.observeNotes(currentUserId)
        .catch { e -> if (e is CancellationException) throw e }
        .collect { remoteNotes ->
          remoteNotes.forEach { dto ->
            val decrypted = cryptoManager.decrypt(dto.encryptedContent, dto.iv, fromCloudBackup = true)
            if (decrypted.isSuccess) {
              val reEncryptedLocal = cryptoManager.encrypt(decrypted.getOrThrow(), forCloudBackup = false)
              dao.upsertNote(
                LocalNoteEntity(
                  id = dto.id,
                  userId = currentUserId,
                  subject = dto.subject,
                  title = dto.title,
                  encryptedContent = reEncryptedLocal.ciphertextBase64,
                  iv = reEncryptedLocal.ivBase64,
                  cloudSynced = true,
                  updatedAtMillis = dto.updatedAt?.toDate()?.time ?: System.currentTimeMillis(),
                ),
              )
            }
          }
        }
    }

    viewModelScope.launch {
      firestoreRepo.observeFlashcards(currentUserId)
        .catch { e -> if (e is CancellationException) throw e }
        .collect { remoteCards ->
          dao.upsertFlashcards(
            remoteCards.map {
              LocalFlashcardEntity(
                id = it.id,
                userId = currentUserId,
                deckId = it.deckId,
                subject = it.subject,
                front = it.front,
                back = it.back,
                masteryLevel = it.masteryLevel.toInt(),
                nextReviewAtMillis = it.nextReviewAtMillis,
                reviewCount = it.reviewCount.toInt(),
                updatedAtMillis = it.updatedAt?.toDate()?.time ?: System.currentTimeMillis(),
              )
            },
          )
        }
    }

    viewModelScope.launch {
      firestoreRepo.observeStudyLogs(currentUserId)
        .catch { e -> if (e is CancellationException) throw e }
        .collect { remoteLogs ->
          remoteLogs.forEach { dto ->
            dao.upsertStudyLog(
              LocalStudyLogEntity(
                id = dto.id,
                userId = currentUserId,
                dateKey = dto.dateKey,
                subject = dto.subject,
                minutesStudied = dto.minutesStudied.toInt(),
                updatedAtMillis = dto.updatedAt?.toDate()?.time ?: System.currentTimeMillis(),
              ),
            )
          }
        }
    }

    viewModelScope.launch {
      firestoreRepo.observeEncryptedBooks(currentUserId)
        .catch { e -> if (e is CancellationException) throw e }
        .collect { remoteBooks ->
          remoteBooks.forEach { dto ->
            val decrypted = cryptoManager.decrypt(dto.encryptedPayload, dto.iv, fromCloudBackup = true)
            if (decrypted.isSuccess) {
              val localEnc = cryptoManager.encrypt(decrypted.getOrThrow(), forCloudBackup = false)
              dao.upsertBook(
                LocalBookEntity(
                  id = dto.id,
                  userId = currentUserId,
                  title = dto.title,
                  author = dto.author,
                  subject = dto.subject,
                  sourceRepo = dto.sourceRepo,
                  externalId = dto.externalId,
                  encryptedContent = localEnc.ciphertextBase64,
                  iv = localEnc.ivBase64,
                  checksum = dto.checksum,
                  cloudSynced = true,
                  updatedAtMillis = dto.updatedAt?.toDate()?.time ?: System.currentTimeMillis(),
                ),
              )
            }
          }
        }
    }

    viewModelScope.launch {
      val savedPath = preferences.value.localModelPath
      if (savedPath.isNotBlank()) {
        val loaded = aiEngine.loadLocalModelIfConfigured(savedPath)
        if (loaded.getOrNull() == true) {
          _activeAiEngine.value = ActiveAiEngine.LOCAL_GEMMA_2B
          _localModelStatus.value = "Gemma 2b-it-v2 loaded offline (${File(savedPath).name})"
        }
      }
    }
  }

  fun dismissBanner() {
    _banner.value = null
  }

  private fun showBanner(message: String, isError: Boolean = false) {
    _banner.value = StudyUiBanner(message, isError)
  }

  // --- Study Plans & Notifications ---
  fun addStudyPlan(
    title: String,
    subject: String,
    dueAtMillis: Long,
    durationMinutes: Int,
    notifyEnabled: Boolean,
    notifyLeadMinutes: Int,
    groupId: String? = null,
  ) {
    viewModelScope.launch {
      val planId = "plan_${UUID.randomUUID().toString().replace("-", "").take(16)}"
      val local = LocalStudyPlanEntity(
        id = planId,
        userId = currentUserId,
        title = title.trim().ifBlank { "Study Session" },
        subject = subject.trim().ifBlank { "General" },
        dueAtMillis = dueAtMillis,
        durationMinutes = durationMinutes.coerceIn(5, 600),
        completed = false,
        notifyEnabled = notifyEnabled,
        notifyLeadMinutes = notifyLeadMinutes.coerceIn(5, 1440),
        groupId = groupId,
      )
      dao.upsertStudyPlan(local)
      if (notifyEnabled) {
        notificationScheduler.scheduleDeadlineReminder(
          planId = planId,
          title = local.title,
          subject = local.subject,
          dueAtMillis = dueAtMillis,
          leadMinutes = local.notifyLeadMinutes,
        )
      }
      val res = firestoreRepo.createStudyPlan(
        planId = planId,
        title = local.title,
        subject = local.subject,
        dueAtMillis = dueAtMillis,
        durationMinutes = local.durationMinutes,
        notifyEnabled = notifyEnabled,
        notifyLeadMinutes = local.notifyLeadMinutes,
        groupId = groupId,
      )
      if (res.isFailure) {
        showBanner("Saved locally; cloud sync pending (${res.exceptionOrNull()?.localizedMessage})", isError = false)
      } else {
        showBanner("Scheduled \"${local.title}\"")
      }
    }
  }

  fun toggleStudyPlanCompleted(plan: LocalStudyPlanEntity) {
    viewModelScope.launch {
      val nextState = !plan.completed
      dao.upsertStudyPlan(plan.copy(completed = nextState, updatedAtMillis = System.currentTimeMillis()))
      if (nextState) {
        notificationScheduler.cancelReminder(plan.id)
        logStudyMinutes(plan.subject, plan.durationMinutes)
      }
      firestoreRepo.toggleStudyPlanCompleted(plan.id, nextState)
    }
  }

  fun deleteStudyPlan(planId: String) {
    viewModelScope.launch {
      dao.deleteStudyPlan(planId, currentUserId)
      notificationScheduler.cancelReminder(planId)
      firestoreRepo.deleteStudyPlan(planId)
    }
  }

  fun logStudyMinutes(subject: String, minutes: Int) {
    viewModelScope.launch {
      val dateKey = todayDateKey()
      val logId = "log_${dateKey}_${subject.lowercase().replace(Regex("[^a-z0-9]"), "").take(12)}_${UUID.randomUUID().toString().take(6)}"
      dao.upsertStudyLog(
        LocalStudyLogEntity(
          id = logId,
          userId = currentUserId,
          dateKey = dateKey,
          subject = subject.ifBlank { "General" },
          minutesStudied = minutes.coerceIn(1, 1440),
        ),
      )
      firestoreRepo.logStudySession(logId, dateKey, subject, minutes)
      showBanner("Logged $minutes min for $subject")
    }
  }

  fun updateNotificationPreferences(leadMinutes: Int, hour: Int, minute: Int) {
    viewModelScope.launch {
      prefsRepo.updateNotificationSettings(leadMinutes, hour, minute)
      firestoreRepo.updateProfilePreferences(
        dailyGoalMinutes = preferences.value.dailyGoalMinutes,
        notifyLeadMinutes = leadMinutes,
        preferredNotifyHour = hour,
        preferredNotifyMinute = minute,
        currentStreak = analytics.value.currentStreakDays,
        e2eeSalt = preferences.value.e2eeSalt.takeIf { it.isNotBlank() },
      )
      notificationScheduler.sendImmediateTestReminder("StudyVault", leadMinutes)
      showBanner("Custom alert timing saved ($leadMinutes min lead)")
    }
  }

  fun updateAiSchedulePreferences(dailyGoalMinutes: Int, pacing: String, focusWindow: String) {
    viewModelScope.launch {
      prefsRepo.updateStudySettings(dailyGoalMinutes, pacing, focusWindow)
      firestoreRepo.updateProfilePreferences(
        dailyGoalMinutes = dailyGoalMinutes,
        notifyLeadMinutes = preferences.value.notifyLeadMinutes,
        preferredNotifyHour = preferences.value.preferredNotifyHour,
        preferredNotifyMinute = preferences.value.preferredNotifyMinute,
        currentStreak = analytics.value.currentStreakDays,
        e2eeSalt = preferences.value.e2eeSalt.takeIf { it.isNotBlank() },
      )
      showBanner("AI study preferences updated ($pacing • $focusWindow)")
    }
  }

  // --- Encrypted Notes, AI Flashcards, Quiz & Personalized Tutor ---
  fun saveEncryptedNote(title: String, subject: String, content: String, syncToCloud: Boolean = true) {
    viewModelScope.launch {
      val noteId = "note_${UUID.randomUUID().toString().replace("-", "").take(16)}"
      val localEnc = cryptoManager.encrypt(content, forCloudBackup = false)
      dao.upsertNote(
        LocalNoteEntity(
          id = noteId,
          userId = currentUserId,
          subject = subject.trim().ifBlank { "General" },
          title = title.trim().ifBlank { "Untitled Note" },
          encryptedContent = localEnc.ciphertextBase64,
          iv = localEnc.ivBase64,
          cloudSynced = false,
        ),
      )
      if (syncToCloud) {
        val cloudEnc = cryptoManager.encrypt(content, forCloudBackup = true)
        val res = firestoreRepo.saveEncryptedNote(
          noteId = noteId,
          subject = subject.trim().ifBlank { "General" },
          title = title.trim().ifBlank { "Untitled Note" },
          encryptedContent = cloudEnc.ciphertextBase64,
          iv = cloudEnc.ivBase64,
        )
        if (res.isSuccess) {
          dao.upsertNote(
            LocalNoteEntity(
              id = noteId,
              userId = currentUserId,
              subject = subject.trim().ifBlank { "General" },
              title = title.trim().ifBlank { "Untitled Note" },
              encryptedContent = localEnc.ciphertextBase64,
              iv = localEnc.ivBase64,
              cloudSynced = true,
            ),
          )
          showBanner("Note encrypted & synced to cloud")
        } else {
          showBanner("Note encrypted offline (sync error: ${res.exceptionOrNull()?.localizedMessage})", isError = true)
        }
      } else {
        showBanner("Note encrypted locally")
      }
    }
  }

  fun importNoteFile(uri: Uri, subject: String) {
    viewModelScope.launch {
      val res = bookScraper.extractTextFromDocumentUri(appContext, uri)
      res.onSuccess { (fileName, text) ->
        saveEncryptedNote(
          title = fileName.substringBeforeLast("."),
          subject = subject,
          content = text,
          syncToCloud = true,
        )
      }.onFailure { err ->
        showBanner("Could not import note: ${err.localizedMessage}", isError = true)
      }
    }
  }

  fun generateFlashcardsFromNote(subject: String, sourceText: String, count: Int = 6) {
    if (sourceText.isBlank()) {
      showBanner("Add or select study material first.", isError = true)
      return
    }
    viewModelScope.launch {
      _isAiBusy.value = true
      val res = aiEngine.generateFlashcards(
        subject = subject.ifBlank { "General" },
        notesText = sourceText,
        count = count,
        preferLocal = preferences.value.preferLocalGemma,
      )
      _isAiBusy.value = false
      res.onSuccess { (generated, engine) ->
        _activeAiEngine.value = engine
        val deckId = "deck_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val now = System.currentTimeMillis()
        val entities = generated.map { item ->
          LocalFlashcardEntity(
            id = "fc_${UUID.randomUUID().toString().replace("-", "").take(16)}",
            userId = currentUserId,
            deckId = deckId,
            subject = subject.ifBlank { "General" },
            front = item.front,
            back = item.back,
            masteryLevel = 0,
            nextReviewAtMillis = now,
            reviewCount = 0,
            updatedAtMillis = now,
          )
        }
        dao.upsertFlashcards(entities)
        firestoreRepo.saveFlashcardsBatch(
          entities.map {
            FlashcardDto(
              id = it.id,
              userId = currentUserId,
              deckId = it.deckId,
              subject = it.subject,
              front = it.front,
              back = it.back,
              masteryLevel = it.masteryLevel.toLong(),
              nextReviewAtMillis = it.nextReviewAtMillis,
              reviewCount = it.reviewCount.toLong(),
            )
          },
        )
        showBanner("Generated ${entities.size} flashcards via ${engine.displayName}")
      }.onFailure { err ->
        showBanner("Flashcard AI error: ${err.localizedMessage}", isError = true)
      }
    }
  }

  fun rateFlashcard(card: LocalFlashcardEntity, confidence: Int) {
    // 0 = Again, 1 = Hard, 2 = Good, 3 = Easy
    viewModelScope.launch {
      val nextMastery = when (confidence) {
        0 -> 0
        1 -> (card.masteryLevel).coerceIn(1, 3)
        2 -> (card.masteryLevel + 1).coerceAtMost(5)
        else -> (card.masteryLevel + 2).coerceAtMost(5)
      }
      val delayHours = when (confidence) {
        0 -> 0L
        1 -> 6L
        2 -> 24L * (nextMastery.coerceAtLeast(1))
        else -> 72L * (nextMastery.coerceAtLeast(1))
      }
      val nextReview = System.currentTimeMillis() + delayHours * 3600_000L
      val updated = card.copy(
        masteryLevel = nextMastery,
        nextReviewAtMillis = nextReview,
        reviewCount = card.reviewCount + 1,
        updatedAtMillis = System.currentTimeMillis(),
      )
      dao.upsertFlashcards(listOf(updated))
      firestoreRepo.updateFlashcardProgress(card.id, nextMastery, nextReview, updated.reviewCount)
    }
  }

  fun generateQuiz(subject: String, topic: String, material: String) {
    viewModelScope.launch {
      _isAiBusy.value = true
      _activeQuizSubject.value = subject.ifBlank { "General" }
      _activeQuizTopic.value = topic.ifBlank { subject.ifBlank { "Core Concepts" } }
      val source = material.ifBlank {
        "Subject: $subject, Topic: $topic. Test foundational principles and common misconceptions."
      }
      val res = aiEngine.generateQuiz(
        subject = _activeQuizSubject.value,
        topic = _activeQuizTopic.value,
        sourceMaterial = source,
        count = 5,
        preferLocal = preferences.value.preferLocalGemma,
      )
      _isAiBusy.value = false
      res.onSuccess { (questions, engine) ->
        _activeAiEngine.value = engine
        _activeQuiz.value = questions
        showBanner("Quiz ready (${questions.size} questions)")
      }.onFailure { err ->
        showBanner("Quiz AI error: ${err.localizedMessage}", isError = true)
      }
    }
  }

  fun submitQuizResults(correctCount: Int, totalQuestions: Int, weakTopics: List<String>) {
    viewModelScope.launch {
      val pct = if (totalQuestions > 0) (correctCount * 100) / totalQuestions else 0
      val attemptId = "quiz_${UUID.randomUUID().toString().replace("-", "").take(16)}"
      firestoreRepo.recordQuizAttempt(
        attemptId = attemptId,
        subject = _activeQuizSubject.value,
        topic = _activeQuizTopic.value,
        scorePercent = pct,
        totalQuestions = totalQuestions,
        weakTopics = weakTopics.distinct(),
      )
      logStudyMinutes(_activeQuizSubject.value, 15)
      _activeQuiz.value = emptyList()
      showBanner("Quiz recorded: $pct% • Knowledge gaps updated")
    }
  }

  fun analyzeKnowledgeGapsAndTunePlan() {
    viewModelScope.launch {
      _isAiBusy.value = true
      val quizzes = (quizAttemptsState.value as? StreamState.Success)?.data.orEmpty()
      val subjectMastery = analytics.value.subjectMasteries.associate { it.subject to it.masteryPercent }
      val planTitles = studyPlans.value.filter { !it.completed }.map { "${it.subject}: ${it.title}" }
      val res = aiEngine.analyzeKnowledgeGapsAndTunePlan(
        preferences = preferences.value,
        weakQuizTopics = quizzes,
        lowMasterySubjects = subjectMastery,
        upcomingPlanTitles = planTitles,
        preferLocal = preferences.value.preferLocalGemma,
      )
      _isAiBusy.value = false
      res.onSuccess { adjustment ->
        _curriculumAdjustment.value = adjustment
        showBanner("StudyBuddy-Lite analyzed ${adjustment.identifiedGaps.size} knowledge gaps")
      }.onFailure { err ->
        showBanner("Tutor analysis error: ${err.localizedMessage}", isError = true)
      }
    }
  }

  fun applyRecommendedSessions(adjustment: CurriculumAdjustment) {
    val baseDue = System.currentTimeMillis() + 3600_000L * 4
    adjustment.recommendedSessions.forEachIndexed { idx, rec ->
      addStudyPlan(
        title = rec.title,
        subject = rec.subject,
        dueAtMillis = baseDue + (idx * 86_400_000L),
        durationMinutes = rec.durationMinutes,
        notifyEnabled = true,
        notifyLeadMinutes = preferences.value.notifyLeadMinutes,
      )
    }
    _curriculumAdjustment.value = null
  }

  fun sendTutorMessage(question: String) {
    if (question.isBlank()) return
    val currentHistory = _tutorMessages.value
    _tutorMessages.value = currentHistory + TutorChatMessage(isUser = true, text = question)
    _streamingTutorReply.value = ""

    viewModelScope.launch {
      _isAiBusy.value = true
      val contextSummary = buildString {
        appendLine("Streak: ${analytics.value.currentStreakDays} days")
        appendLine("Preferences: ${preferences.value.tutorPacing} pacing, ${preferences.value.dailyGoalMinutes}m/day")
        analytics.value.subjectMasteries.take(5).forEach {
          appendLine("- ${it.subject}: ${it.masteryPercent}% mastery, weak topics=${it.weakTopics.joinToString()}")
        }
      }
      var finalText = ""
      var usedEngine = ActiveAiEngine.FIREBASE_CLOUD
      try {
        aiEngine.streamTutorChat(
          history = currentHistory,
          userMessage = question,
          studentContextSummary = contextSummary,
          preferLocal = preferences.value.preferLocalGemma,
        ).collect { (partial, engine) ->
          finalText = partial
          usedEngine = engine
          _activeAiEngine.value = engine
          _streamingTutorReply.value = partial
        }
        if (finalText.isNotBlank()) {
          _tutorMessages.value = _tutorMessages.value + TutorChatMessage(
            isUser = false,
            text = finalText,
            engineLabel = usedEngine.displayName,
          )
        } else {
          showBanner("StudyBuddy-Lite returned an empty response.", isError = true)
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        showBanner("StudyBuddy-Lite error: ${e.localizedMessage}", isError = true)
      } finally {
        _streamingTutorReply.value = null
        _isAiBusy.value = false
      }
    }
  }

  fun importLocalGemmaModel(uri: Uri) {
    viewModelScope.launch {
      _isAiBusy.value = true
      _localModelStatus.value = "Importing Gemma 2b-it-v2 model..."
      val copyRes = withContext(Dispatchers.IO) {
        runCatching {
          val modelsDir = File(appContext.filesDir, "models").apply { mkdirs() }
          var fileName = "gemma_2b_it_v2.litertlm"
          appContext.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (c.moveToFirst() && idx >= 0) {
              fileName = c.getString(idx) ?: fileName
            }
          }
          val dest = File(modelsDir, fileName)
          appContext.contentResolver.openInputStream(uri)?.use { input ->
            dest.outputStream().use { out -> input.copyTo(out) }
          } ?: error("Cannot read selected model file")
          dest.absolutePath
        }
      }
      copyRes.onSuccess { path ->
        val loadRes = aiEngine.loadLocalModelIfConfigured(path)
        loadRes.onSuccess { loaded ->
          if (loaded) {
            prefsRepo.setLocalModelPath(path)
            prefsRepo.setPreferLocalGemma(true)
            _activeAiEngine.value = ActiveAiEngine.LOCAL_GEMMA_2B
            _localModelStatus.value = "Gemma 2b-it-v2 active offline (${File(path).name})"
            showBanner("StudyBuddy-Lite running locally on Gemma 2b-it-v2")
          }
        }.onFailure { err ->
          _localModelStatus.value = "Local load failed: ${err.localizedMessage}"
          showBanner("Could not initialize local Gemma model: ${err.localizedMessage}", isError = true)
        }
      }.onFailure { err ->
        _localModelStatus.value = "Import failed: ${err.localizedMessage}"
        showBanner("Model import error: ${err.localizedMessage}", isError = true)
      }
      _isAiBusy.value = false
    }
  }

  fun togglePreferLocalGemma(preferLocal: Boolean) {
    viewModelScope.launch {
      prefsRepo.setPreferLocalGemma(preferLocal)
      _activeAiEngine.value = if (preferLocal && aiEngine.isLocalModelLoaded()) {
        ActiveAiEngine.LOCAL_GEMMA_2B
      } else {
        ActiveAiEngine.FIREBASE_CLOUD
      }
    }
  }

  // --- Encrypted Digital Book Vault & Open Repository Scraping ---
  fun searchOnlineRepositories(query: String, subject: String) {
    viewModelScope.launch {
      _isScrapingBusy.value = true
      val res = bookScraper.searchOpenRepositories(query, subject.ifBlank { "General" })
      _isScrapingBusy.value = false
      res.onSuccess { list ->
        _repoSearchResults.value = list
        if (list.isEmpty()) showBanner("No open-access books matched \"$query\".")
      }.onFailure { err ->
        showBanner("Repository search failed: ${err.localizedMessage}", isError = true)
      }
    }
  }

  fun indexAndSaveBookOffline(candidate: ScrapedBookCandidate, syncBackupToFirebase: Boolean) {
    viewModelScope.launch {
      _isScrapingBusy.value = true
      val contentRes = bookScraper.fetchAndExtractBookContent(candidate)
      contentRes.onSuccess { fullText ->
        saveBookToEncryptedVault(
          title = candidate.title,
          author = candidate.author,
          subject = candidate.subject,
          sourceRepo = candidate.sourceRepo,
          externalId = candidate.externalId,
          plainText = fullText,
          backupToCloud = syncBackupToFirebase,
        )
      }.onFailure { err ->
        showBanner("Failed to index book: ${err.localizedMessage}", isError = true)
      }
      _isScrapingBusy.value = false
    }
  }

  fun importLocalBookFile(uri: Uri, subject: String, backupToCloud: Boolean) {
    viewModelScope.launch {
      _isScrapingBusy.value = true
      val res = bookScraper.extractTextFromDocumentUri(appContext, uri)
      res.onSuccess { (name, text) ->
        saveBookToEncryptedVault(
          title = name.substringBeforeLast("."),
          author = "Imported Document",
          subject = subject.ifBlank { "General" },
          sourceRepo = "LocalSAF",
          externalId = "local_${UUID.randomUUID().toString().take(10)}",
          plainText = text,
          backupToCloud = backupToCloud,
        )
      }.onFailure { err ->
        showBanner("File import failed: ${err.localizedMessage}", isError = true)
      }
      _isScrapingBusy.value = false
    }
  }

  private suspend fun saveBookToEncryptedVault(
    title: String,
    author: String,
    subject: String,
    sourceRepo: String,
    externalId: String,
    plainText: String,
    backupToCloud: Boolean,
  ) {
    val bookId = "book_${externalId.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(80)}"
    val localEnc = cryptoManager.encrypt(plainText, forCloudBackup = false)
    val entity = LocalBookEntity(
      id = bookId,
      userId = currentUserId,
      title = title.take(200),
      author = author.take(120),
      subject = subject.take(60),
      sourceRepo = sourceRepo.take(60),
      externalId = externalId.take(128),
      encryptedContent = localEnc.ciphertextBase64,
      iv = localEnc.ivBase64,
      checksum = localEnc.checksumSha256,
      cloudSynced = false,
    )
    dao.upsertBook(entity)

    if (backupToCloud) {
      backupBookToFirebase(
        bookId = bookId,
        title = title,
        author = author,
        subject = subject,
        sourceRepo = sourceRepo,
        externalId = externalId,
        plainText = plainText,
      )
    } else {
      showBanner("Saved \"$title\" to encrypted local vault")
    }
  }

  fun backupExistingBookToCloud(book: DecryptedBookUi) {
    viewModelScope.launch {
      backupBookToFirebase(
        bookId = book.id,
        title = book.title,
        author = book.author,
        subject = book.subject,
        sourceRepo = book.sourceRepo,
        externalId = book.externalId,
        plainText = book.content,
      )
    }
  }

  private suspend fun backupBookToFirebase(
    bookId: String,
    title: String,
    author: String,
    subject: String,
    sourceRepo: String,
    externalId: String,
    plainText: String,
  ) {
    val user = Firebase.auth.currentUser
    if (user == null) {
      showBanner("Sign in to your Firebase account before saving books to server.", isError = true)
      return
    }
    // Keep within Firestore 1MB document ceiling (~260KB plaintext -> ~350KB base64)
    val cloudEnc = cryptoManager.encrypt(plainText.take(220_000), forCloudBackup = true)
    val res = firestoreRepo.backupEncryptedBook(
      bookId = bookId,
      title = title,
      author = author,
      subject = subject,
      sourceRepo = sourceRepo,
      externalId = externalId,
      encryptedPayload = cloudEnc.ciphertextBase64,
      iv = cloudEnc.ivBase64,
      checksum = cloudEnc.checksumSha256,
    )
    if (res.isSuccess) {
      dao.markBookCloudSynced(bookId, currentUserId, true)
      showBanner("Book encrypted & backed up to your Firebase account")
    } else {
      showBanner("Cloud backup failed: ${res.exceptionOrNull()?.localizedMessage}", isError = true)
    }
  }

  fun deleteLocalBook(bookId: String) {
    viewModelScope.launch {
      dao.deleteBook(bookId, currentUserId)
      showBanner("Book removed from local vault")
    }
  }

  // --- E2EE Passphrase ---
  fun configureE2eeSyncPassphrase(passphrase: String) {
    if (passphrase.length < 6) {
      showBanner("Use at least 6 characters for your E2EE sync passphrase.", isError = true)
      return
    }
    viewModelScope.launch {
      val salt = preferences.value.e2eeSalt.ifBlank { cryptoManager.generateSaltBase64() }
      cryptoManager.configureSyncPassphrase(passphrase, salt)
      prefsRepo.saveE2eeSalt(salt, hasPassphrase = true)
      firestoreRepo.updateProfilePreferences(
        dailyGoalMinutes = preferences.value.dailyGoalMinutes,
        notifyLeadMinutes = preferences.value.notifyLeadMinutes,
        preferredNotifyHour = preferences.value.preferredNotifyHour,
        preferredNotifyMinute = preferences.value.preferredNotifyMinute,
        currentStreak = analytics.value.currentStreakDays,
        e2eeSalt = salt,
      )
      showBanner("Cross-device E2EE sync key unlocked")
    }
  }

  fun getVaultFingerprint(): String = cryptoManager.getDeviceVaultFingerprint()

  // --- Collaborative Study Groups ---
  fun selectStudyGroup(groupId: String?) {
    _selectedGroupId.value = groupId
  }

  fun createStudyGroup(name: String, subject: String, description: String) {
    viewModelScope.launch {
      val res = firestoreRepo.createStudyGroup(name, subject, description)
      res.onSuccess { code ->
        showBanner("Group created! Share invite code: $code")
      }.onFailure { err ->
        showBanner("Failed to create group: ${err.localizedMessage}", isError = true)
      }
    }
  }

  fun joinStudyGroup(inviteCode: String) {
    viewModelScope.launch {
      val res = firestoreRepo.joinStudyGroupByInviteCode(inviteCode)
      res.onSuccess { name ->
        showBanner("Joined \"$name\"")
      }.onFailure { err ->
        showBanner("Could not join group: ${err.localizedMessage}", isError = true)
      }
    }
  }

  fun createGroupPost(
    group: StudyGroupDto,
    title: String,
    body: String,
    postType: String,
    dueAtMillis: Long? = null,
  ) {
    viewModelScope.launch {
      val authorName = Firebase.auth.currentUser?.displayName ?: "Student"
      val res = firestoreRepo.createGroupPost(
        group = group,
        authorName = authorName,
        title = title,
        body = body,
        postType = postType,
        dueAtMillis = dueAtMillis,
      )
      res.onSuccess {
        if (postType == "DEADLINE" && dueAtMillis != null) {
          addStudyPlan(
            title = "[${group.name}] $title",
            subject = group.subject,
            dueAtMillis = dueAtMillis,
            durationMinutes = 45,
            notifyEnabled = true,
            notifyLeadMinutes = preferences.value.notifyLeadMinutes,
            groupId = group.id,
          )
        } else {
          showBanner("Posted to ${group.name}")
        }
      }.onFailure { err ->
        showBanner("Post failed: ${err.localizedMessage}", isError = true)
      }
    }
  }

  fun syncDeadlinePostToMyCalendar(group: StudyGroupDto, post: GroupPostDto) {
    val due = post.dueAtMillis ?: (System.currentTimeMillis() + 86_400_000L)
    addStudyPlan(
      title = "[${group.name}] ${post.title}",
      subject = group.subject,
      dueAtMillis = due,
      durationMinutes = 45,
      notifyEnabled = true,
      notifyLeadMinutes = preferences.value.notifyLeadMinutes,
      groupId = group.id,
    )
  }

  private fun computeAnalytics(
    logs: List<LocalStudyLogEntity>,
    cards: List<LocalFlashcardEntity>,
    quizzes: List<QuizAttemptDto>,
  ): AnalyticsSnapshot {
    val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val labelFmt = SimpleDateFormat("dd", Locale.US)
    val minutesByDate = logs.groupBy { it.dateKey }.mapValues { (_, list) ->
      list.sumOf { it.minutesStudied }
    }

    val history = buildList {
      val cal = Calendar.getInstance()
      cal.add(Calendar.DAY_OF_YEAR, -13)
      for (i in 0 until 14) {
        val date = cal.time
        val key = dateFmt.format(date)
        add(
          DailyStreakPoint(
            dateKey = key,
            label = labelFmt.format(date),
            minutes = minutesByDate[key] ?: 0,
          ),
        )
        cal.add(Calendar.DAY_OF_YEAR, 1)
      }
    }

    var streak = 0
    val cal = Calendar.getInstance()
    while (true) {
      val key = dateFmt.format(cal.time)
      if ((minutesByDate[key] ?: 0) > 0) {
        streak++
        cal.add(Calendar.DAY_OF_YEAR, -1)
      } else {
        if (streak == 0) {
          // Allow active streak if studied yesterday even if not yet today
          cal.add(Calendar.DAY_OF_YEAR, -1)
          val yesterdayKey = dateFmt.format(cal.time)
          if ((minutesByDate[yesterdayKey] ?: 0) > 0) {
            streak++
            cal.add(Calendar.DAY_OF_YEAR, -1)
            continue
          }
        }
        break
      }
    }

    val allSubjects = (
      logs.map { it.subject } +
        cards.map { it.subject } +
        quizzes.map { it.subject }
      ).distinct().filter { it.isNotBlank() }

    val subjectStats = allSubjects.map { subj ->
      val subjMinutes = logs.filter { it.subject.equals(subj, ignoreCase = true) }.sumOf { it.minutesStudied }
      val subjCards = cards.filter { it.subject.equals(subj, ignoreCase = true) }
      val cardPct = if (subjCards.isNotEmpty()) {
        (subjCards.map { it.masteryLevel * 20 }.average()).toInt()
      } else {
        0
      }
      val subjQuizzes = quizzes.filter { it.subject.equals(subj, ignoreCase = true) }
      val quizPct = if (subjQuizzes.isNotEmpty()) {
        subjQuizzes.map { it.score.toInt() }.average().toInt()
      } else {
        0
      }
      val mastery = when {
        subjCards.isNotEmpty() && subjQuizzes.isNotEmpty() -> (cardPct + quizPct) / 2
        subjQuizzes.isNotEmpty() -> quizPct
        subjCards.isNotEmpty() -> cardPct
        else -> (subjMinutes.coerceAtMost(180) * 100) / 180
      }.coerceIn(0, 100)
      val weak = subjQuizzes.flatMap { it.weakTopics }.distinct().take(4)
      SubjectMasteryUi(
        subject = subj,
        masteryPercent = mastery,
        studyMinutes = subjMinutes,
        weakTopics = weak,
      )
    }.sortedByDescending { it.studyMinutes }

    return AnalyticsSnapshot(
      currentStreakDays = streak,
      totalMinutesLast14Days = history.sumOf { it.minutes },
      dailyHistory = history,
      subjectMasteries = subjectStats,
    )
  }

  private fun todayDateKey(): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

  override fun onCleared() {
    super.onCleared()
    aiEngine.shutdown()
  }

  private companion object {
    const val TAG = "StudyVaultVM"
  }
}
