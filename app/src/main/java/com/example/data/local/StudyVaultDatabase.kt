package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
  entities = [
    LocalBookEntity::class,
    LocalNoteEntity::class,
    LocalFlashcardEntity::class,
    LocalStudyPlanEntity::class,
    LocalStudyLogEntity::class,
  ],
  version = 1,
  exportSchema = false,
)
abstract class StudyVaultDatabase : RoomDatabase() {
  abstract fun dao(): StudyVaultDao

  companion object {
    @Volatile
    private var instance: StudyVaultDatabase? = null

    fun getInstance(context: Context): StudyVaultDatabase {
      return instance ?: synchronized(this) {
        instance ?: Room.databaseBuilder(
          context.applicationContext,
          StudyVaultDatabase::class.java,
          "studyvault_encrypted.db",
        ).build().also { instance = it }
      }
    }
  }
}
