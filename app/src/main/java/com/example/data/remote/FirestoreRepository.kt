package com.example.data.remote

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID

class FirestoreRepository(
  private val db: FirebaseFirestore,
  private val auth: FirebaseAuth = Firebase.auth,
) {
  constructor(context: Context) : this(
    FirebaseFirestore.getInstance(
      context.applicationContext.getString(R.string.firestore_database_id),
    ),
  )

  private fun requireUserId(): String {
    return auth.currentUser?.uid
      ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
  }

  private fun <T> Flow<T>.wrapFirestoreFlowErrors(
    operationType: OperationType,
    path: String,
    uid: String,
  ): Flow<T> = catch { error ->
    val firestoreError = generateSequence(error) { it.cause }
      .filterIsInstance<FirebaseFirestoreException>()
      .firstOrNull()
    if (firestoreError == null && error is CancellationException) throw error
    val exceptionToLog = firestoreError ?: (error as? Exception)
    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
      handleFirestoreError(exceptionToLog, operationType, path)
    }
    throw error
  }

  suspend fun ensureUserProfile(user: FirebaseUser, e2eeSalt: String?): Result<Unit> {
    val uid = user.uid
    val path = "users/$uid"
    return try {
      val docRef = db.collection("users").document(uid)
      val existing = docRef.get().await()
      if (!existing.exists()) {
        val displayName = (user.displayName?.takeIf { it.isNotBlank() } ?: "Student").take(80)
        val payload = buildMap<String, Any> {
          put("userId", uid)
          put("displayName", displayName)
          user.email?.takeIf { it.isNotBlank() }?.let { put("email", it.take(120)) }
          put("dailyGoalMinutes", 60L)
          put("notifyLeadMinutes", 30L)
          put("preferredNotifyHour", 19L)
          put("preferredNotifyMinute", 0L)
          put("currentStreak", 0L)
          e2eeSalt?.takeIf { it.isNotBlank() }?.let { put("e2eeSalt", it.take(128)) }
          put("createdAt", FieldValue.serverTimestamp())
          put("updatedAt", FieldValue.serverTimestamp())
        }
        docRef.set(payload).await()
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, path)
      Result.failure(e)
    }
  }

  fun observeUserProfile(userId: String): Flow<UserProfileDto?> = flow {
    val uid = requireUserId()
    require(uid == userId)
    val path = "users/$uid"
    emitAll(
      db.collection("users").document(uid)
        .snapshots()
        .map { snap -> snap.toObject(UserProfileDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
        .wrapFirestoreFlowErrors(OperationType.GET, path, uid),
    )
  }

  suspend fun updateProfilePreferences(
    dailyGoalMinutes: Int,
    notifyLeadMinutes: Int,
    preferredNotifyHour: Int,
    preferredNotifyMinute: Int,
    currentStreak: Int,
    e2eeSalt: String?,
  ): Result<Unit> {
    var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
    return try {
      val uid = requireUserId()
      path = "users/$uid"
      val updates = buildMap<String, Any> {
        put("dailyGoalMinutes", dailyGoalMinutes.coerceIn(10, 720).toLong())
        put("notifyLeadMinutes", notifyLeadMinutes.coerceIn(5, 1440).toLong())
        put("preferredNotifyHour", preferredNotifyHour.coerceIn(0, 23).toLong())
        put("preferredNotifyMinute", preferredNotifyMinute.coerceIn(0, 59).toLong())
        put("currentStreak", currentStreak.coerceIn(0, 10000).toLong())
        e2eeSalt?.takeIf { it.isNotBlank() }?.let { put("e2eeSalt", it.take(128)) }
        put("updatedAt", FieldValue.serverTimestamp())
      }
      db.collection("users").document(uid).update(updates).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, path)
      Result.failure(e)
    }
  }

  fun observeStudyPlans(userId: String): Flow<List<StudyPlanDto>> = flow {
    val uid = requireUserId()
    require(uid == userId)
    val path = "users/$uid/study_plans"
    emitAll(
      db.collection("users").document(uid).collection("study_plans")
        .snapshots()
        .map { snap -> snap.toObjects(StudyPlanDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
        .wrapFirestoreFlowErrors(OperationType.LIST, path, uid),
    )
  }

  suspend fun createStudyPlan(
    planId: String,
    title: String,
    subject: String,
    dueAtMillis: Long,
    durationMinutes: Int,
    notifyEnabled: Boolean,
    notifyLeadMinutes: Int,
    groupId: String? = null,
  ): Result<Unit> {
    var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/study_plans/$planId"
    return try {
      val uid = requireUserId()
      val safeId = sanitizeDocId(planId)
      val docRef = db.collection("users").document(uid).collection("study_plans").document(safeId)
      path = docRef.path
      val payload = buildMap<String, Any> {
        put("userId", uid)
        put("title", title.trim().ifBlank { "Study Session" }.take(140))
        put("subject", subject.trim().ifBlank { "General" }.take(60))
        put("dueAtMillis", dueAtMillis.coerceAtLeast(1L))
        put("durationMinutes", durationMinutes.coerceIn(5, 600).toLong())
        put("completed", false)
        put("notifyEnabled", notifyEnabled)
        put("notifyLeadMinutes", notifyLeadMinutes.coerceIn(5, 1440).toLong())
        groupId?.takeIf { it.isNotBlank() }?.let { put("groupId", sanitizeDocId(it)) }
        put("createdAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
      }
      docRef.set(payload).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, path)
      Result.failure(e)
    }
  }

  suspend fun toggleStudyPlanCompleted(planId: String, completed: Boolean): Result<Unit> {
    var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/study_plans/$planId"
    return try {
      val uid = requireUserId()
      val safeId = sanitizeDocId(planId)
      val docRef = db.collection("users").document(uid).collection("study_plans").document(safeId)
      path = docRef.path
      docRef.update(
        mapOf(
          "completed" to completed,
          "updatedAt" to FieldValue.serverTimestamp(),
        ),
      ).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, path)
      Result.failure(e)
    }
  }

  suspend fun deleteStudyPlan(planId: String): Result<Unit> {
    var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/study_plans/$planId"
    return try {
      val uid = requireUserId()
      val safeId = sanitizeDocId(planId)
      val docRef = db.collection("users").document(uid).collection("study_plans").document(safeId)
      path = docRef.path
      docRef.delete().await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.DELETE, path)
      Result.failure(e)
    }
  }

  fun observeNotes(userId: String): Flow<List<EncryptedNoteDto>> = flow {
    val uid = requireUserId()
    require(uid == userId)
    val path = "users/$uid/notes"
    emitAll(
      db.collection("users").document(uid).collection("notes")
        .snapshots()
        .map { snap -> snap.toObjects(EncryptedNoteDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
        .wrapFirestoreFlowErrors(OperationType.LIST, path, uid),
    )
  }

  suspend fun saveEncryptedNote(
    noteId: String,
    subject: String,
    title: String,
    encryptedContent: String,
    iv: String,
  ): Result<Unit> {
    var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/notes/$noteId"
    return try {
      val uid = requireUserId()
      val safeId = sanitizeDocId(noteId)
      val docRef = db.collection("users").document(uid).collection("notes").document(safeId)
      path = docRef.path
      val payload = mapOf(
        "userId" to uid,
        "subject" to subject.trim().ifBlank { "General" }.take(60),
        "title" to title.trim().ifBlank { "Untitled Note" }.take(140),
        "encryptedContent" to encryptedContent.take(100000),
        "iv" to iv.take(64),
        "encrypted" to true,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp(),
      )
      docRef.set(payload).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, path)
      Result.failure(e)
    }
  }

  fun observeFlashcards(userId: String): Flow<List<FlashcardDto>> = flow {
    val uid = requireUserId()
    require(uid == userId)
    val path = "users/$uid/flashcards"
    emitAll(
      db.collection("users").document(uid).collection("flashcards")
        .snapshots()
        .map { snap -> snap.toObjects(FlashcardDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
        .wrapFirestoreFlowErrors(OperationType.LIST, path, uid),
    )
  }

  suspend fun saveFlashcardsBatch(cards: List<FlashcardDto>): Result<Unit> {
    var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/flashcards"
    return try {
      val uid = requireUserId()
      val batch = db.batch()
      val collection = db.collection("users").document(uid).collection("flashcards")
      cards.forEach { card ->
        val safeId = sanitizeDocId(card.id.ifBlank { UUID.randomUUID().toString() })
        val ref = collection.document(safeId)
        batch.set(
          ref,
          mapOf(
            "userId" to uid,
            "deckId" to sanitizeDocId(card.deckId.ifBlank { "default" }),
            "subject" to card.subject.trim().ifBlank { "General" }.take(60),
            "front" to card.front.trim().ifBlank { "Prompt" }.take(1000),
            "back" to card.back.trim().ifBlank { "Answer" }.take(2000),
            "masteryLevel" to card.masteryLevel.coerceIn(0L, 5L),
            "nextReviewAtMillis" to card.nextReviewAtMillis.coerceAtLeast(0L),
            "reviewCount" to card.reviewCount.coerceIn(0L, 100000L),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp(),
          ),
        )
      }
      batch.commit().await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, path)
      Result.failure(e)
    }
  }

  suspend fun updateFlashcardProgress(
    cardId: String,
    masteryLevel: Int,
    nextReviewAtMillis: Long,
    reviewCount: Int,
  ): Result<Unit> {
    var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/flashcards/$cardId"
    return try {
      val uid = requireUserId()
      val safeId = sanitizeDocId(cardId)
      val docRef = db.collection("users").document(uid).collection("flashcards").document(safeId)
      path = docRef.path
      docRef.update(
        mapOf(
          "masteryLevel" to masteryLevel.coerceIn(0, 5).toLong(),
          "nextReviewAtMillis" to nextReviewAtMillis.coerceAtLeast(0L),
          "reviewCount" to reviewCount.coerceIn(0, 100000).toLong(),
          "updatedAt" to FieldValue.serverTimestamp(),
        ),
      ).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, path)
      Result.failure(e)
    }
  }

  fun observeQuizAttempts(userId: String): Flow<List<QuizAttemptDto>> = flow {
    val uid = requireUserId()
    require(uid == userId)
    val path = "users/$uid/quiz_attempts"
    emitAll(
      db.collection("users").document(uid).collection("quiz_attempts")
        .snapshots()
        .map { snap -> snap.toObjects(QuizAttemptDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
        .wrapFirestoreFlowErrors(OperationType.LIST, path, uid),
    )
  }

  suspend fun recordQuizAttempt(
    attemptId: String,
    subject: String,
    topic: String,
    scorePercent: Int,
    totalQuestions: Int,
    weakTopics: List<String>,
  ): Result<Unit> {
    var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/quiz_attempts/$attemptId"
    return try {
      val uid = requireUserId()
      val safeId = sanitizeDocId(attemptId)
      val docRef = db.collection("users").document(uid).collection("quiz_attempts").document(safeId)
      path = docRef.path
      docRef.set(
        mapOf(
          "userId" to uid,
          "subject" to subject.trim().ifBlank { "General" }.take(60),
          "topic" to topic.trim().ifBlank { "Quiz" }.take(120),
          "score" to scorePercent.coerceIn(0, 100).toLong(),
          "totalQuestions" to totalQuestions.coerceIn(1, 100).toLong(),
          "weakTopics" to weakTopics.take(20).map { it.take(100) },
          "createdAt" to FieldValue.serverTimestamp(),
          "updatedAt" to FieldValue.serverTimestamp(),
        ),
      ).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, path)
      Result.failure(e)
    }
  }

  fun observeEncryptedBooks(userId: String): Flow<List<EncryptedBookDto>> = flow {
    val uid = requireUserId()
    require(uid == userId)
    val path = "users/$uid/encrypted_books"
    emitAll(
      db.collection("users").document(uid).collection("encrypted_books")
        .snapshots()
        .map { snap -> snap.toObjects(EncryptedBookDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
        .wrapFirestoreFlowErrors(OperationType.LIST, path, uid),
    )
  }

  suspend fun backupEncryptedBook(
    bookId: String,
    title: String,
    author: String,
    subject: String,
    sourceRepo: String,
    externalId: String,
    encryptedPayload: String,
    iv: String,
    checksum: String,
  ): Result<Unit> {
    var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/encrypted_books/$bookId"
    return try {
      val uid = requireUserId()
      val safeId = sanitizeDocId(bookId)
      val docRef = db.collection("users").document(uid).collection("encrypted_books").document(safeId)
      path = docRef.path
      docRef.set(
        mapOf(
          "userId" to uid,
          "title" to title.trim().ifBlank { "Untitled Book" }.take(200),
          "author" to author.trim().ifBlank { "Unknown Author" }.take(120),
          "subject" to subject.trim().ifBlank { "General" }.take(60),
          "sourceRepo" to sourceRepo.trim().ifBlank { "Vault" }.take(60),
          "externalId" to externalId.trim().ifBlank { safeId }.take(128),
          "encryptedPayload" to encryptedPayload.take(395000),
          "iv" to iv.take(64),
          "checksum" to checksum.take(128),
          "createdAt" to FieldValue.serverTimestamp(),
          "updatedAt" to FieldValue.serverTimestamp(),
        ),
      ).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, path)
      Result.failure(e)
    }
  }

  fun observeStudyLogs(userId: String): Flow<List<StudyLogDto>> = flow {
    val uid = requireUserId()
    require(uid == userId)
    val path = "users/$uid/study_logs"
    emitAll(
      db.collection("users").document(uid).collection("study_logs")
        .snapshots()
        .map { snap -> snap.toObjects(StudyLogDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
        .wrapFirestoreFlowErrors(OperationType.LIST, path, uid),
    )
  }

  suspend fun logStudySession(
    logId: String,
    dateKey: String,
    subject: String,
    minutesStudied: Int,
  ): Result<Unit> {
    var path = "users/${auth.currentUser?.uid ?: "unauthenticated"}/study_logs/$logId"
    return try {
      val uid = requireUserId()
      val safeId = sanitizeDocId(logId)
      val docRef = db.collection("users").document(uid).collection("study_logs").document(safeId)
      path = docRef.path
      docRef.set(
        mapOf(
          "userId" to uid,
          "dateKey" to dateKey.take(16),
          "subject" to subject.trim().ifBlank { "General" }.take(60),
          "minutesStudied" to minutesStudied.coerceIn(1, 1440).toLong(),
          "createdAt" to FieldValue.serverTimestamp(),
          "updatedAt" to FieldValue.serverTimestamp(),
        ),
      ).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, path)
      Result.failure(e)
    }
  }

  fun observeMyStudyGroups(userId: String): Flow<List<StudyGroupDto>> = flow {
    val uid = requireUserId()
    require(uid == userId)
    val path = "study_groups"
    emitAll(
      db.collection("study_groups")
        .whereArrayContains("memberUids", uid)
        .snapshots()
        .map { snap -> snap.toObjects(StudyGroupDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
        .wrapFirestoreFlowErrors(OperationType.LIST, path, uid),
    )
  }

  suspend fun createStudyGroup(
    name: String,
    subject: String,
    description: String,
  ): Result<String> {
    val groupId = "grp_${UUID.randomUUID().toString().replace("-", "").take(16)}"
    val inviteCode = UUID.randomUUID().toString().replace("-", "").take(6).uppercase()
    var path = "study_groups/$groupId"
    return try {
      val uid = requireUserId()
      val batch = db.batch()
      val groupRef = db.collection("study_groups").document(groupId)
      val inviteRef = db.collection("group_invites").document(inviteCode)
      path = groupRef.path
      val safeName = name.trim().ifBlank { "Study Group" }.take(100)
      val safeSubject = subject.trim().ifBlank { "General" }.take(60)
      batch.set(
        groupRef,
        mapOf(
          "ownerId" to uid,
          "name" to safeName,
          "subject" to safeSubject,
          "description" to description.trim().take(400),
          "inviteCode" to inviteCode,
          "memberUids" to listOf(uid),
          "createdAt" to FieldValue.serverTimestamp(),
          "updatedAt" to FieldValue.serverTimestamp(),
        ),
      )
      batch.set(
        inviteRef,
        mapOf(
          "groupId" to groupId,
          "ownerId" to uid,
          "groupName" to safeName,
          "subject" to safeSubject,
          "createdAt" to FieldValue.serverTimestamp(),
          "updatedAt" to FieldValue.serverTimestamp(),
        ),
      )
      batch.commit().await()
      Result.success(inviteCode)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, path)
      Result.failure(e)
    }
  }

  suspend fun joinStudyGroupByInviteCode(inviteCode: String): Result<String> {
    val cleanCode = inviteCode.trim().uppercase().replace(Regex("[^A-Z0-9_-]"), "")
    var path = "group_invites/$cleanCode"
    return try {
      val uid = requireUserId()
      require(cleanCode.length in 4..16) { "Invite code must be 4-16 alphanumeric characters." }
      val inviteSnap = db.collection("group_invites").document(cleanCode).get().await()
      if (!inviteSnap.exists()) {
        return Result.failure(IllegalArgumentException("No study group found for invite code $cleanCode"))
      }
      val groupId = inviteSnap.getString("groupId")
        ?: return Result.failure(IllegalStateException("Invite record missing groupId"))
      path = "study_groups/$groupId"
      val groupRef = db.collection("study_groups").document(groupId)
      val groupSnap = groupRef.get().await()
      val currentMembers = (groupSnap.get("memberUids") as? List<*>)
        ?.filterIsInstance<String>()
        ?: emptyList()
      if (uid in currentMembers) {
        return Result.success(groupSnap.getString("name") ?: "Study Group")
      }
      val updatedMembers = (currentMembers + uid).distinct().take(50)
      groupRef.update(
        mapOf(
          "memberUids" to updatedMembers,
          "updatedAt" to FieldValue.serverTimestamp(),
        ),
      ).await()
      Result.success(groupSnap.getString("name") ?: "Study Group")
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, path)
      Result.failure(e)
    }
  }

  fun observeGroupPosts(groupId: String, userId: String): Flow<List<GroupPostDto>> = flow {
    val uid = requireUserId()
    require(uid == userId)
    val safeGroupId = sanitizeDocId(groupId)
    val path = "study_groups/$safeGroupId/posts"
    emitAll(
      db.collection("study_groups").document(safeGroupId).collection("posts")
        .whereArrayContains("memberUids", uid)
        .snapshots()
        .map { snap -> snap.toObjects(GroupPostDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
        .wrapFirestoreFlowErrors(OperationType.LIST, path, uid),
    )
  }

  suspend fun createGroupPost(
    group: StudyGroupDto,
    authorName: String,
    title: String,
    body: String,
    postType: String,
    dueAtMillis: Long? = null,
  ): Result<Unit> {
    val postId = "post_${UUID.randomUUID().toString().replace("-", "").take(16)}"
    val safeGroupId = sanitizeDocId(group.id)
    val path = "study_groups/$safeGroupId/posts/$postId"
    return try {
      val uid = requireUserId()
      val validType = if (postType in listOf("NOTE", "DISCUSSION", "DEADLINE")) postType else "DISCUSSION"
      val payload = buildMap<String, Any> {
        put("groupId", safeGroupId)
        put("authorId", uid)
        put("authorName", authorName.trim().ifBlank { "Student" }.take(80))
        put("title", title.trim().ifBlank { "Update" }.take(140))
        put("body", body.trim().ifBlank { "Shared update" }.take(5000))
        put("postType", validType)
        dueAtMillis?.takeIf { it > 0L }?.let { put("dueAtMillis", it) }
        put("memberUids", group.memberUids)
        put("createdAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
      }
      db.collection("study_groups").document(safeGroupId)
        .collection("posts").document(postId)
        .set(payload).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, path)
      Result.failure(e)
    }
  }

  private fun sanitizeDocId(raw: String): String {
    val cleaned = raw.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
    return cleaned.take(128).ifBlank { UUID.randomUUID().toString().replace("-", "") }
  }
}
