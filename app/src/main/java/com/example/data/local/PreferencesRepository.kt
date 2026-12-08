package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.studyVaultDataStore by preferencesDataStore(name = "studyvault_prefs")

data class StudyPreferences(
  val dailyGoalMinutes: Int = 60,
  val notifyLeadMinutes: Int = 30,
  val preferredNotifyHour: Int = 19,
  val preferredNotifyMinute: Int = 0,
  val tutorPacing: String = "Balanced",
  val preferredFocusWindow: String = "Evening",
  val localModelPath: String = "",
  val preferLocalGemma: Boolean = true,
  val e2eeSalt: String = "",
  val hasPassphrase: Boolean = false,
)

class PreferencesRepository(private val context: Context) {

  private object Keys {
    val DAILY_GOAL_MINUTES = intPreferencesKey("daily_goal_minutes")
    val NOTIFY_LEAD_MINUTES = intPreferencesKey("notify_lead_minutes")
    val NOTIFY_HOUR = intPreferencesKey("notify_hour")
    val NOTIFY_MINUTE = intPreferencesKey("notify_minute")
    val TUTOR_PACING = stringPreferencesKey("tutor_pacing")
    val FOCUS_WINDOW = stringPreferencesKey("focus_window")
    val LOCAL_MODEL_PATH = stringPreferencesKey("local_model_path")
    val PREFER_LOCAL_GEMMA = booleanPreferencesKey("prefer_local_gemma")
    val E2EE_SALT = stringPreferencesKey("e2ee_salt")
    val HAS_PASSPHRASE = booleanPreferencesKey("has_passphrase")
  }

  val preferences: Flow<StudyPreferences> = context.studyVaultDataStore.data.map { prefs ->
    StudyPreferences(
      dailyGoalMinutes = prefs[Keys.DAILY_GOAL_MINUTES] ?: 60,
      notifyLeadMinutes = prefs[Keys.NOTIFY_LEAD_MINUTES] ?: 30,
      preferredNotifyHour = prefs[Keys.NOTIFY_HOUR] ?: 19,
      preferredNotifyMinute = prefs[Keys.NOTIFY_MINUTE] ?: 0,
      tutorPacing = prefs[Keys.TUTOR_PACING] ?: "Balanced",
      preferredFocusWindow = prefs[Keys.FOCUS_WINDOW] ?: "Evening",
      localModelPath = prefs[Keys.LOCAL_MODEL_PATH] ?: "",
      preferLocalGemma = prefs[Keys.PREFER_LOCAL_GEMMA] ?: true,
      e2eeSalt = prefs[Keys.E2EE_SALT] ?: "",
      hasPassphrase = prefs[Keys.HAS_PASSPHRASE] ?: false,
    )
  }

  suspend fun updateNotificationSettings(leadMinutes: Int, hour: Int, minute: Int) {
    context.studyVaultDataStore.edit { prefs ->
      prefs[Keys.NOTIFY_LEAD_MINUTES] = leadMinutes.coerceIn(5, 1440)
      prefs[Keys.NOTIFY_HOUR] = hour.coerceIn(0, 23)
      prefs[Keys.NOTIFY_MINUTE] = minute.coerceIn(0, 59)
    }
  }

  suspend fun updateStudySettings(
    dailyGoalMinutes: Int,
    tutorPacing: String,
    focusWindow: String,
  ) {
    context.studyVaultDataStore.edit { prefs ->
      prefs[Keys.DAILY_GOAL_MINUTES] = dailyGoalMinutes.coerceIn(10, 720)
      prefs[Keys.TUTOR_PACING] = tutorPacing
      prefs[Keys.FOCUS_WINDOW] = focusWindow
    }
  }

  suspend fun setLocalModelPath(path: String) {
    context.studyVaultDataStore.edit { prefs ->
      prefs[Keys.LOCAL_MODEL_PATH] = path
    }
  }

  suspend fun setPreferLocalGemma(preferLocal: Boolean) {
    context.studyVaultDataStore.edit { prefs ->
      prefs[Keys.PREFER_LOCAL_GEMMA] = preferLocal
    }
  }

  suspend fun saveE2eeSalt(salt: String, hasPassphrase: Boolean) {
    context.studyVaultDataStore.edit { prefs ->
      prefs[Keys.E2EE_SALT] = salt
      prefs[Keys.HAS_PASSPHRASE] = hasPassphrase
    }
  }
}
