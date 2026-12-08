package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface StudyVaultDao {
  // Books
  @Query("SELECT * FROM local_books WHERE userId = :userId ORDER BY updatedAtMillis DESC")
  fun observeBooks(userId: String): Flow<List<LocalBookEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertBook(book: LocalBookEntity)

  @Query("DELETE FROM local_books WHERE id = :bookId AND userId = :userId")
  suspend fun deleteBook(bookId: String, userId: String)

  @Query("UPDATE local_books SET cloudSynced = :synced WHERE id = :bookId AND userId = :userId")
  suspend fun markBookCloudSynced(bookId: String, userId: String, synced: Boolean)

  // Notes
  @Query("SELECT * FROM local_notes WHERE userId = :userId ORDER BY updatedAtMillis DESC")
  fun observeNotes(userId: String): Flow<List<LocalNoteEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertNote(note: LocalNoteEntity)

  @Query("DELETE FROM local_notes WHERE id = :noteId AND userId = :userId")
  suspend fun deleteNote(noteId: String, userId: String)

  // Flashcards
  @Query("SELECT * FROM local_flashcards WHERE userId = :userId ORDER BY nextReviewAtMillis ASC")
  fun observeFlashcards(userId: String): Flow<List<LocalFlashcardEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertFlashcards(cards: List<LocalFlashcardEntity>)

  @Query("DELETE FROM local_flashcards WHERE id = :cardId AND userId = :userId")
  suspend fun deleteFlashcard(cardId: String, userId: String)

  // Study plans
  @Query("SELECT * FROM local_study_plans WHERE userId = :userId ORDER BY dueAtMillis ASC")
  fun observeStudyPlans(userId: String): Flow<List<LocalStudyPlanEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertStudyPlan(plan: LocalStudyPlanEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertStudyPlans(plans: List<LocalStudyPlanEntity>)

  @Query("DELETE FROM local_study_plans WHERE id = :planId AND userId = :userId")
  suspend fun deleteStudyPlan(planId: String, userId: String)

  // Study logs
  @Query("SELECT * FROM local_study_logs WHERE userId = :userId ORDER BY dateKey DESC")
  fun observeStudyLogs(userId: String): Flow<List<LocalStudyLogEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertStudyLog(log: LocalStudyLogEntity)
}
