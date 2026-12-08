package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "local_books")
data class LocalBookEntity(
  @PrimaryKey val id: String,
  val userId: String,
  val title: String,
  val author: String,
  val subject: String,
  val sourceRepo: String,
  val externalId: String,
  val encryptedContent: String,
  val iv: String,
  val checksum: String,
  val cloudSynced: Boolean = false,
  val updatedAtMillis: Long = System.currentTimeMillis(),
)

@Entity(tableName = "local_notes")
data class LocalNoteEntity(
  @PrimaryKey val id: String,
  val userId: String,
  val subject: String,
  val title: String,
  val encryptedContent: String,
  val iv: String,
  val cloudSynced: Boolean = false,
  val updatedAtMillis: Long = System.currentTimeMillis(),
)

@Entity(tableName = "local_flashcards")
data class LocalFlashcardEntity(
  @PrimaryKey val id: String,
  val userId: String,
  val deckId: String,
  val subject: String,
  val front: String,
  val back: String,
  val masteryLevel: Int = 0,
  val nextReviewAtMillis: Long = System.currentTimeMillis(),
  val reviewCount: Int = 0,
  val updatedAtMillis: Long = System.currentTimeMillis(),
)

@Entity(tableName = "local_study_plans")
data class LocalStudyPlanEntity(
  @PrimaryKey val id: String,
  val userId: String,
  val title: String,
  val subject: String,
  val dueAtMillis: Long,
  val durationMinutes: Int,
  val completed: Boolean = false,
  val notifyEnabled: Boolean = true,
  val notifyLeadMinutes: Int = 30,
  val groupId: String? = null,
  val updatedAtMillis: Long = System.currentTimeMillis(),
)

@Entity(tableName = "local_study_logs")
data class LocalStudyLogEntity(
  @PrimaryKey val id: String,
  val userId: String,
  val dateKey: String,
  val subject: String,
  val minutesStudied: Int,
  val updatedAtMillis: Long = System.currentTimeMillis(),
)
