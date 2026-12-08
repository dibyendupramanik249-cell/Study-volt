package com.example.data.remote

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class UserProfileDto(
  @DocumentId val id: String = "",
  val userId: String = "",
  val displayName: String = "",
  val email: String? = null,
  val dailyGoalMinutes: Long = 60L,
  val notifyLeadMinutes: Long = 30L,
  val preferredNotifyHour: Long = 19L,
  val preferredNotifyMinute: Long = 0L,
  val currentStreak: Long = 0L,
  val e2eeSalt: String? = null,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class StudyPlanDto(
  @DocumentId val id: String = "",
  val userId: String = "",
  val title: String = "",
  val subject: String = "",
  val dueAtMillis: Long = 0L,
  val durationMinutes: Long = 45L,
  val completed: Boolean = false,
  val notifyEnabled: Boolean = true,
  val notifyLeadMinutes: Long = 30L,
  val groupId: String? = null,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class EncryptedNoteDto(
  @DocumentId val id: String = "",
  val userId: String = "",
  val subject: String = "",
  val title: String = "",
  val encryptedContent: String = "",
  val iv: String = "",
  val encrypted: Boolean = true,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FlashcardDto(
  @DocumentId val id: String = "",
  val userId: String = "",
  val deckId: String = "",
  val subject: String = "",
  val front: String = "",
  val back: String = "",
  val masteryLevel: Long = 0L,
  val nextReviewAtMillis: Long = 0L,
  val reviewCount: Long = 0L,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class QuizAttemptDto(
  @DocumentId val id: String = "",
  val userId: String = "",
  val subject: String = "",
  val topic: String = "",
  val score: Long = 0L,
  val totalQuestions: Long = 1L,
  val weakTopics: List<String> = emptyList(),
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class EncryptedBookDto(
  @DocumentId val id: String = "",
  val userId: String = "",
  val title: String = "",
  val author: String = "",
  val subject: String = "",
  val sourceRepo: String = "",
  val externalId: String = "",
  val encryptedPayload: String = "",
  val iv: String = "",
  val checksum: String = "",
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class StudyLogDto(
  @DocumentId val id: String = "",
  val userId: String = "",
  val dateKey: String = "",
  val subject: String = "",
  val minutesStudied: Long = 0L,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class StudyGroupDto(
  @DocumentId val id: String = "",
  val ownerId: String = "",
  val name: String = "",
  val subject: String = "",
  val description: String = "",
  val inviteCode: String = "",
  val memberUids: List<String> = emptyList(),
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class GroupPostDto(
  @DocumentId val id: String = "",
  val groupId: String = "",
  val authorId: String = "",
  val authorName: String = "",
  val title: String = "",
  val body: String = "",
  val postType: String = "DISCUSSION",
  val dueAtMillis: Long? = null,
  val memberUids: List<String> = emptyList(),
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)
