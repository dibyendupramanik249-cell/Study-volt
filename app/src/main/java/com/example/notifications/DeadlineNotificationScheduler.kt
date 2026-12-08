package com.example.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.R
import java.util.concurrent.TimeUnit

object NotificationChannels {
  const val DEADLINE_CHANNEL_ID = "studyvault_deadlines"

  fun ensureChannels(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
      val channel = NotificationChannel(
        DEADLINE_CHANNEL_ID,
        "Study Deadlines & Reminders",
        NotificationManager.IMPORTANCE_HIGH,
      ).apply {
        description = "Customizable deadline and daily study alerts from StudyVault"
      }
      manager.createNotificationChannel(channel)
    }
  }
}

class DeadlineReminderWorker(
  appContext: Context,
  params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result {
    val title = inputData.getString(KEY_TITLE) ?: "Upcoming Study Deadline"
    val subject = inputData.getString(KEY_SUBJECT) ?: "StudyVault"
    val leadMinutes = inputData.getInt(KEY_LEAD_MINUTES, 30)

    NotificationChannels.ensureChannels(applicationContext)

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val granted = ContextCompat.checkSelfPermission(
        applicationContext,
        Manifest.permission.POST_NOTIFICATIONS,
      ) == PackageManager.PERMISSION_GRANTED
      if (!granted) return Result.success()
    }

    val notification = NotificationCompat.Builder(applicationContext, NotificationChannels.DEADLINE_CHANNEL_ID)
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle("$subject • Deadline in $leadMinutes min")
      .setContentText(title)
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setAutoCancel(true)
      .build()

    NotificationManagerCompat.from(applicationContext)
      .notify((title.hashCode() and 0x7FFFFFFF), notification)

    return Result.success()
  }

  companion object {
    const val KEY_TITLE = "title"
    const val KEY_SUBJECT = "subject"
    const val KEY_LEAD_MINUTES = "lead_minutes"
  }
}

class DeadlineNotificationScheduler(private val context: Context) {

  fun scheduleDeadlineReminder(
    planId: String,
    title: String,
    subject: String,
    dueAtMillis: Long,
    leadMinutes: Int,
  ) {
    NotificationChannels.ensureChannels(context)
    val triggerAt = dueAtMillis - (leadMinutes * 60_000L)
    val delayMillis = (triggerAt - System.currentTimeMillis()).coerceAtLeast(5_000L)
    val data = Data.Builder()
      .putString(DeadlineReminderWorker.KEY_TITLE, title)
      .putString(DeadlineReminderWorker.KEY_SUBJECT, subject)
      .putInt(DeadlineReminderWorker.KEY_LEAD_MINUTES, leadMinutes)
      .build()

    val request = OneTimeWorkRequestBuilder<DeadlineReminderWorker>()
      .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
      .setInputData(data)
      .build()

    WorkManager.getInstance(context)
      .enqueueUniqueWork("deadline_$planId", ExistingWorkPolicy.REPLACE, request)
  }

  fun cancelReminder(planId: String) {
    WorkManager.getInstance(context).cancelUniqueWork("deadline_$planId")
  }

  fun sendImmediateTestReminder(subject: String, leadMinutes: Int) {
    NotificationChannels.ensureChannels(context)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val granted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS,
      ) == PackageManager.PERMISSION_GRANTED
      if (!granted) return
    }
    val notification = NotificationCompat.Builder(context, NotificationChannels.DEADLINE_CHANNEL_ID)
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle("StudyVault Alert Configured")
      .setContentText("Reminders will trigger $leadMinutes min before $subject deadlines.")
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setAutoCancel(true)
      .build()
    NotificationManagerCompat.from(context).notify(9001, notification)
  }
}
