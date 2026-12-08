package com.example.ai

import android.content.Context
import android.util.Log
import com.example.data.local.StudyPreferences
import com.example.data.remote.QuizAttemptDto
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

data class GeneratedFlashcard(
  val front: String,
  val back: String,
)

data class GeneratedQuizQuestion(
  val question: String,
  val options: List<String>,
  val correctIndex: Int,
  val topic: String,
  val explanation: String,
)

data class CurriculumRecommendation(
  val title: String,
  val subject: String,
  val durationMinutes: Int,
  val reason: String,
)

data class CurriculumAdjustment(
  val identifiedGaps: List<String>,
  val tutorSummary: String,
  val recommendedSessions: List<CurriculumRecommendation>,
  val engineUsed: String,
)

data class TutorChatMessage(
  val isUser: Boolean,
  val text: String,
  val engineLabel: String = "StudyBuddy-Lite",
)

enum class ActiveAiEngine(val displayName: String) {
  LOCAL_GEMMA_2B("StudyBuddy-Lite • Gemma 2B-it-v2 (Offline)"),
  FIREBASE_CLOUD("StudyBuddy-Lite • Firebase AI Cloud"),
}

class StudyBuddyEngine(private val context: Context) {

  private val llmExecutor = Executors.newSingleThreadExecutor()
  private val llmDispatcher: CoroutineDispatcher = llmExecutor.asCoroutineDispatcher()
  private val localMutex = Mutex()
  private var localEngine: Engine? = null
  private var localConversation: Conversation? = null
  private var loadedModelPath: String? = null
  @Volatile
  private var localStreamingBusy = false

  fun isLocalModelLoaded(): Boolean = localEngine != null && localConversation != null

  suspend fun loadLocalModelIfConfigured(modelPath: String): Result<Boolean> =
    withContext(llmDispatcher) {
      localMutex.withLock {
        if (modelPath.isBlank()) {
          releaseLocalInternal()
          return@withContext Result.success(false)
        }
        val file = File(modelPath)
        if (!file.exists() || !file.isFile) {
          releaseLocalInternal()
          return@withContext Result.failure(
            IllegalStateException("Imported Gemma 2b-it-v2 model file not found."),
          )
        }
        if (loadedModelPath == modelPath && localEngine != null && localConversation != null) {
          return@withContext Result.success(true)
        }
        releaseLocalInternal()
        try {
          val config = EngineConfig(
            modelPath = modelPath,
            backend = Backend.CPU(),
            cacheDir = context.applicationContext.cacheDir.path,
          )
          val engine = Engine(config).also { it.initialize() }
          val conv = engine.createConversation(
            ConversationConfig(
              systemInstruction = Contents.of(
                "You are StudyBuddy-Lite (gemma 2b-it-v2), a concise, accurate academic tutor helping a student master subjects, identify knowledge gaps, and generate active recall study material.",
              ),
            ),
          )
          localEngine = engine
          localConversation = conv
          loadedModelPath = modelPath
          Result.success(true)
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.e(TAG, "Failed to initialize local Gemma 2b-it-v2 model", e)
          releaseLocalInternal()
          Result.failure(e)
        }
      }
    }

  private suspend fun releaseLocalInternal() {
    while (localStreamingBusy) {
      localConversation?.cancelProcess()
      delay(100)
    }
    try {
      localConversation?.close()
    } catch (_: Exception) {
    }
    localConversation = null
    try {
      localEngine?.close()
    } catch (_: Exception) {
    }
    localEngine = null
    loadedModelPath = null
  }

  fun shutdown() {
    llmExecutor.execute {
      try {
        localConversation?.cancelProcess()
        localConversation?.close()
      } catch (_: Exception) {
      }
      localConversation = null
      try {
        localEngine?.close()
      } catch (_: Exception) {
      }
      localEngine = null
      loadedModelPath = null
    }
    llmExecutor.shutdown()
  }

  private fun createCloudModel(
    modelName: String,
    level: ThinkingLevel,
    schema: Schema? = null,
    systemPrompt: String? = null,
    maxTokens: Int = 4096,
  ): GenerativeModel {
    return Firebase.ai.generativeModel(
      modelName = modelName,
      generationConfig = generationConfig {
        if (schema != null) {
          responseMimeType = "application/json"
          responseSchema = schema
        }
        maxOutputTokens = maxTokens
        thinkingConfig = thinkingConfig {
          thinkingLevel = level
        }
      },
      systemInstruction = systemPrompt?.let { content { text(it) } },
    )
  }

  private val flashcardSchema by lazy {
    Schema.obj(
      properties = mapOf(
        "cards" to Schema.array(
          items = Schema.obj(
            properties = mapOf(
              "front" to Schema.string(description = "Concise active recall question or prompt"),
              "back" to Schema.string(description = "Accurate, clear answer or explanation"),
            ),
          ),
          description = "List of generated flashcards",
        ),
      ),
    )
  }

  private val quizSchema by lazy {
    Schema.obj(
      properties = mapOf(
        "questions" to Schema.array(
          items = Schema.obj(
            properties = mapOf(
              "question" to Schema.string(description = "Multiple-choice question testing deep understanding"),
              "options" to Schema.array(
                items = Schema.string(),
                description = "Exactly 4 answer choices",
              ),
              "correctIndex" to Schema.integer(description = "0-based index (0 to 3) of the correct option"),
              "topic" to Schema.string(description = "Specific sub-topic tag for knowledge gap tracking"),
              "explanation" to Schema.string(description = "Short explanation of why the answer is correct"),
            ),
          ),
        ),
      ),
    )
  }

  private val curriculumSchema by lazy {
    Schema.obj(
      properties = mapOf(
        "identifiedGaps" to Schema.array(
          items = Schema.string(),
          description = "Specific weak concepts or knowledge gaps detected",
        ),
        "tutorSummary" to Schema.string(
          description = "Personalized coaching guidance tailored to the student's pacing and gaps",
        ),
        "recommendedSessions" to Schema.array(
          items = Schema.obj(
            properties = mapOf(
              "title" to Schema.string(description = "Actionable study session title"),
              "subject" to Schema.string(description = "Subject name"),
              "durationMinutes" to Schema.integer(description = "Recommended session duration in minutes (15 to 120)"),
              "reason" to Schema.string(description = "Why this session addresses a gap or deadline"),
            ),
          ),
        ),
      ),
    )
  }

  private val primaryFlashcardModel by lazy {
    createCloudModel("gemini-4-hydrogen", ThinkingLevel.LOW, flashcardSchema)
  }
  private val fallbackFlashcardModel by lazy {
    createCloudModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, flashcardSchema)
  }

  private val primaryQuizModel by lazy {
    createCloudModel("gemini-4-hydrogen", ThinkingLevel.LOW, quizSchema, maxTokens = 6144)
  }
  private val fallbackQuizModel by lazy {
    createCloudModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, quizSchema, maxTokens = 6144)
  }

  private val primaryCurriculumModel by lazy {
    createCloudModel("gemini-4-hydrogen", ThinkingLevel.LOW, curriculumSchema)
  }
  private val fallbackCurriculumModel by lazy {
    createCloudModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, curriculumSchema)
  }

  private val primaryChatModel by lazy {
    createCloudModel(
      "gemini-4-hydrogen",
      ThinkingLevel.LOW,
      systemPrompt = "You are StudyBuddy-Lite, a personalized academic tutor. Diagnose student knowledge gaps, ask Socratic follow-up questions, explain concepts clearly, and suggest concrete study steps.",
    )
  }
  private val fallbackChatModel by lazy {
    createCloudModel(
      "gemini-3.5-flash-lite",
      ThinkingLevel.MINIMAL,
      systemPrompt = "You are StudyBuddy-Lite, a personalized academic tutor. Diagnose student knowledge gaps, ask Socratic follow-up questions, explain concepts clearly, and suggest concrete study steps.",
    )
  }

  private fun isTransientAiFailure(e: Exception): Boolean {
    if (e is RequestTimeoutException || e is QuotaExceededException) return true
    if (e is ServerException) {
      val message = e.message.orEmpty().lowercase()
      if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
        return false
      }
      return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
        TRANSIENT_SERVER_ERROR_PHRASES.any { it in message }
    }
    return false
  }

  private suspend fun <T> runWithFallback(
    primary: GenerativeModel,
    fallback: GenerativeModel,
    block: suspend (GenerativeModel) -> T,
  ): T {
    try {
      return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
    } catch (e: TimeoutCancellationException) {
      currentCoroutineContext().ensureActive()
      Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; failing over", e)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (!isTransientAiFailure(e)) throw e
      Log.w(TAG, "Primary model hit transient error; failing over", e)
    }
    return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
  }

  private suspend fun generateLocalBlocking(prompt: String): String = withContext(llmDispatcher) {
    val conv = localConversation ?: throw IllegalStateException("Local Gemma 2b-it-v2 not loaded")
    localStreamingBusy = true
    try {
      val buffer = StringBuilder()
      conv.sendMessageAsync(prompt).collect { chunk ->
        buffer.append(chunk.toString())
      }
      buffer.toString()
    } finally {
      localStreamingBusy = false
    }
  }

  suspend fun generateFlashcards(
    subject: String,
    notesText: String,
    count: Int = 6,
    preferLocal: Boolean = true,
  ): Result<Pair<List<GeneratedFlashcard>, ActiveAiEngine>> {
    return try {
      val prompt = """
        Create $count high-yield active-recall flashcards for the subject "$subject" from the study notes below.
        Keep each front question crisp and focused on a single concept, and each back answer accurate and memorable.
        
        Study material:
        ${notesText.take(8000)}
      """.trimIndent()

      if (preferLocal && isLocalModelLoaded()) {
        val localPrompt = "$prompt\n\nReturn strictly valid JSON: {\"cards\":[{\"front\":\"...\",\"back\":\"...\"}]}"
        val raw = generateLocalBlocking(localPrompt)
        val parsed = parseFlashcardsJson(extractJsonObject(raw))
        if (parsed.isNotEmpty()) {
          return Result.success(parsed to ActiveAiEngine.LOCAL_GEMMA_2B)
        }
      }

      val jsonString = runWithFallback(primaryFlashcardModel, fallbackFlashcardModel) { model ->
        val buffer = StringBuilder()
        model.generateContentStream(prompt).collect { chunk ->
          buffer.append(chunk.text.orEmpty())
        }
        buffer.toString()
      }
      if (jsonString.isBlank()) {
        return Result.failure(IllegalStateException("StudyBuddy-Lite returned an empty response."))
      }
      val cards = parseFlashcardsJson(jsonString)
      if (cards.isEmpty()) {
        return Result.failure(IllegalStateException("No flashcards could be parsed from response."))
      }
      Result.success(cards to ActiveAiEngine.FIREBASE_CLOUD)
    } catch (e: TimeoutCancellationException) {
      Log.e(TAG, "Flashcard generation timed out", e)
      Result.failure(IllegalStateException("Flashcard generation timed out. Please try again."))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "Flashcard generation failed", e)
      Result.failure(e)
    }
  }

  suspend fun generateQuiz(
    subject: String,
    topic: String,
    sourceMaterial: String,
    count: Int = 5,
    preferLocal: Boolean = true,
  ): Result<Pair<List<GeneratedQuizQuestion>, ActiveAiEngine>> {
    return try {
      val prompt = """
        Generate $count active-recall multiple-choice quiz questions for subject "$subject" (focus topic: "$topic").
        Each question must have 4 options, a valid 0-based correctIndex (0..3), a granular sub-topic tag, and a concise explanation.
        
        Reference notes / context:
        ${sourceMaterial.take(8000)}
      """.trimIndent()

      if (preferLocal && isLocalModelLoaded()) {
        val localPrompt = "$prompt\n\nReturn strictly valid JSON: {\"questions\":[{\"question\":\"...\",\"options\":[\"A\",\"B\",\"C\",\"D\"],\"correctIndex\":0,\"topic\":\"...\",\"explanation\":\"...\"}]}"
        val raw = generateLocalBlocking(localPrompt)
        val parsed = parseQuizJson(extractJsonObject(raw))
        if (parsed.isNotEmpty()) {
          return Result.success(parsed to ActiveAiEngine.LOCAL_GEMMA_2B)
        }
      }

      val jsonString = runWithFallback(primaryQuizModel, fallbackQuizModel) { model ->
        val buffer = StringBuilder()
        model.generateContentStream(prompt).collect { chunk ->
          buffer.append(chunk.text.orEmpty())
        }
        buffer.toString()
      }
      if (jsonString.isBlank()) {
        return Result.failure(IllegalStateException("StudyBuddy-Lite returned an empty quiz."))
      }
      val questions = parseQuizJson(jsonString)
      if (questions.isEmpty()) {
        return Result.failure(IllegalStateException("No quiz questions were generated."))
      }
      Result.success(questions to ActiveAiEngine.FIREBASE_CLOUD)
    } catch (e: TimeoutCancellationException) {
      Log.e(TAG, "Quiz generation timed out", e)
      Result.failure(IllegalStateException("Quiz generation timed out. Please try again."))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "Quiz generation failed", e)
      Result.failure(e)
    }
  }

  suspend fun analyzeKnowledgeGapsAndTunePlan(
    preferences: StudyPreferences,
    weakQuizTopics: List<QuizAttemptDto>,
    lowMasterySubjects: Map<String, Int>,
    upcomingPlanTitles: List<String>,
    preferLocal: Boolean = true,
  ): Result<CurriculumAdjustment> {
    return try {
      val weakSummary = weakQuizTopics.take(8).joinToString("\n") {
        "- ${it.subject} (${it.topic}): ${it.score}% | weak: ${it.weakTopics.joinToString(", ")}"
      }.ifBlank { "No quiz attempts recorded yet." }

      val masterySummary = lowMasterySubjects.entries.joinToString("\n") { (subj, pct) ->
        "- $subj: $pct% flashcard mastery"
      }.ifBlank { "No flashcards reviewed yet." }

      val prompt = """
        Analyze this student's current study telemetry and adjust their curriculum:
        Preferences: Daily goal=${preferences.dailyGoalMinutes}m, Pacing=${preferences.tutorPacing}, Focus Window=${preferences.preferredFocusWindow}.
        
        Recent Quiz Performance & Weak Topics:
        $weakSummary
        
        Flashcard Mastery by Subject:
        $masterySummary
        
        Current Scheduled Sessions:
        ${upcomingPlanTitles.take(10).joinToString(", ").ifBlank { "None scheduled yet" }}
        
        Identify 2-4 specific knowledge gaps, give concise personalized tutor guidance, and propose 3 concrete study sessions tailored to their preferred pacing and focus window.
      """.trimIndent()

      if (preferLocal && isLocalModelLoaded()) {
        val localPrompt = "$prompt\n\nReturn strictly valid JSON: {\"identifiedGaps\":[\"...\"],\"tutorSummary\":\"...\",\"recommendedSessions\":[{\"title\":\"...\",\"subject\":\"...\",\"durationMinutes\":45,\"reason\":\"...\"}]}"
        val raw = generateLocalBlocking(localPrompt)
        val parsed = parseCurriculumJson(extractJsonObject(raw), ActiveAiEngine.LOCAL_GEMMA_2B.displayName)
        if (parsed.recommendedSessions.isNotEmpty() || parsed.identifiedGaps.isNotEmpty()) {
          return Result.success(parsed)
        }
      }

      val jsonString = runWithFallback(primaryCurriculumModel, fallbackCurriculumModel) { model ->
        val buffer = StringBuilder()
        model.generateContentStream(prompt).collect { chunk ->
          buffer.append(chunk.text.orEmpty())
        }
        buffer.toString()
      }
      if (jsonString.isBlank()) {
        return Result.failure(IllegalStateException("Tutor analysis returned an empty response."))
      }
      Result.success(parseCurriculumJson(jsonString, ActiveAiEngine.FIREBASE_CLOUD.displayName))
    } catch (e: TimeoutCancellationException) {
      Log.e(TAG, "Curriculum adjustment timed out", e)
      Result.failure(IllegalStateException("Tutor analysis timed out. Please try again."))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "Curriculum adjustment failed", e)
      Result.failure(e)
    }
  }

  fun streamTutorChat(
    history: List<TutorChatMessage>,
    userMessage: String,
    studentContextSummary: String,
    preferLocal: Boolean = true,
  ): Flow<Pair<String, ActiveAiEngine>> = flow {
    if (preferLocal && isLocalModelLoaded()) {
      localMutex.withLock {
        val conv = localConversation
        if (conv != null) {
          localStreamingBusy = true
          try {
            val enrichedPrompt = if (history.isEmpty()) {
              "Student Context:\n$studentContextSummary\n\nStudent Question: $userMessage"
            } else {
              userMessage
            }
            val acc = StringBuilder()
            conv.sendMessageAsync(enrichedPrompt).collect { chunk ->
              val piece = chunk.toString()
              if (piece.isNotEmpty()) {
                acc.append(piece)
                emit(acc.toString() to ActiveAiEngine.LOCAL_GEMMA_2B)
              }
            }
            if (acc.isNotBlank()) return@flow
          } finally {
            localStreamingBusy = false
          }
        }
      }
    }

    val chatHistory: List<Content> = buildList {
      if (studentContextSummary.isNotBlank()) {
        add(content("user") { text("Here is my current study telemetry:\n$studentContextSummary") })
        add(content("model") { text("Got it! I will tailor my explanations and exercises to your weak areas and goals.") })
      }
      history.takeLast(8).forEach { msg ->
        add(content(if (msg.isUser) "user" else "model") { text(msg.text) })
      }
    }

    val replyBuilder = StringBuilder()
    runWithFallback(primaryChatModel, fallbackChatModel) { model ->
      replyBuilder.clear()
      val chat = model.startChat(history = chatHistory)
      chat.sendMessageStream(userMessage).collect { chunk ->
        val delta = chunk.text
        if (!delta.isNullOrEmpty()) {
          replyBuilder.append(delta)
          emit(replyBuilder.toString() to ActiveAiEngine.FIREBASE_CLOUD)
        }
      }
    }
  }.flowOn(llmDispatcher)

  private fun extractJsonObject(raw: String): String {
    val start = raw.indexOf('{')
    val end = raw.lastIndexOf('}')
    return if (start >= 0 && end > start) raw.substring(start, end + 1) else raw
  }

  private fun parseFlashcardsJson(jsonString: String): List<GeneratedFlashcard> {
    val obj = JSONObject(jsonString)
    val arr = obj.optJSONArray("cards") ?: JSONArray()
    return buildList {
      for (i in 0 until arr.length()) {
        val item = arr.optJSONObject(i) ?: continue
        val front = item.optString("front").trim()
        val back = item.optString("back").trim()
        if (front.isNotBlank() && back.isNotBlank()) {
          add(GeneratedFlashcard(front = front.take(1000), back = back.take(2000)))
        }
      }
    }
  }

  private fun parseQuizJson(jsonString: String): List<GeneratedQuizQuestion> {
    val obj = JSONObject(jsonString)
    val arr = obj.optJSONArray("questions") ?: JSONArray()
    return buildList {
      for (i in 0 until arr.length()) {
        val item = arr.optJSONObject(i) ?: continue
        val question = item.optString("question").trim()
        val optsArr = item.optJSONArray("options") ?: JSONArray()
        val options = (0 until optsArr.length()).map { optsArr.optString(it).trim() }.filter { it.isNotBlank() }
        val correctIndex = item.optInt("correctIndex", 0).coerceIn(0, (options.size - 1).coerceAtLeast(0))
        val topic = item.optString("topic", "Core Concept").trim()
        val explanation = item.optString("explanation", "").trim()
        if (question.isNotBlank() && options.size >= 2) {
          add(
            GeneratedQuizQuestion(
              question = question,
              options = options,
              correctIndex = correctIndex,
              topic = topic.ifBlank { "Core Concept" },
              explanation = explanation,
            ),
          )
        }
      }
    }
  }

  private fun parseCurriculumJson(jsonString: String, engineUsed: String): CurriculumAdjustment {
    val obj = JSONObject(jsonString)
    val gapsArr = obj.optJSONArray("identifiedGaps") ?: JSONArray()
    val gaps = (0 until gapsArr.length()).mapNotNull { gapsArr.optString(it).takeIf { s -> s.isNotBlank() } }
    val summary = obj.optString("tutorSummary", "Focus on your weakest topics first.").trim()
    val sessionsArr = obj.optJSONArray("recommendedSessions") ?: JSONArray()
    val sessions = buildList {
      for (i in 0 until sessionsArr.length()) {
        val item = sessionsArr.optJSONObject(i) ?: continue
        val title = item.optString("title").trim()
        val subject = item.optString("subject", "General").trim()
        val duration = item.optInt("durationMinutes", 45).coerceIn(15, 120)
        val reason = item.optString("reason", "").trim()
        if (title.isNotBlank()) {
          add(CurriculumRecommendation(title, subject, duration, reason))
        }
      }
    }
    return CurriculumAdjustment(
      identifiedGaps = gaps,
      tutorSummary = summary,
      recommendedSessions = sessions,
      engineUsed = engineUsed,
    )
  }

  private companion object {
    const val TAG = "StudyBuddyEngine"
    const val PRIMARY_TIMEOUT_MS = 25_000L
    const val FALLBACK_TIMEOUT_MS = 35_000L
    val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
    val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
    val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
      "unavailable",
      "overloaded",
      "high demand",
      "resource exhausted",
      "resource_exhausted",
      "quota",
      "rate limit",
      "too many requests",
      "deadline exceeded",
    )
  }
}
