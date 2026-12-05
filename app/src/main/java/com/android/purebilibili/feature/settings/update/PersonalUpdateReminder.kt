package com.android.purebilibili.feature.settings

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.android.purebilibili.BuildConfig
import com.android.purebilibili.MainActivity
import com.android.purebilibili.R
import com.android.purebilibili.core.store.SettingsManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

internal object PersonalUpdateReminder {
    const val OPEN_UPDATE_ACTION = "com.android.purebilibili.action.OPEN_PERSONAL_UPDATE"
    private const val PERIODIC_WORK = "personal_update_reminder"
    private const val IMMEDIATE_WORK = "personal_update_reminder_once"
    private val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    suspend fun configure(context: Context, enabled: Boolean) = withContext(Dispatchers.IO) {
        if (!usesPersonalAppUpdates()) return@withContext
        val work = WorkManager.getInstance(context.applicationContext)
        if (enabled) {
            work.enqueueUniquePeriodicWork(
                PERIODIC_WORK,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<PersonalUpdateReminderWorker>(12, TimeUnit.HOURS)
                    .setConstraints(connected)
                    .build(),
            )
        } else {
            work.cancelUniqueWork(PERIODIC_WORK)
            work.cancelUniqueWork(IMMEDIATE_WORK)
        }
    }

    suspend fun checkOnce(context: Context) = withContext(Dispatchers.IO) {
        if (!usesPersonalAppUpdates()) return@withContext
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            IMMEDIATE_WORK,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<PersonalUpdateReminderWorker>().setConstraints(connected).build(),
        )
    }
}

internal class PersonalUpdateReminderWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val context = applicationContext
        if (!usesPersonalAppUpdates() ||
            !SettingsManager.getAutoCheckAppUpdate(context).first() ||
            !canPostPersonalUpdateNotification(context)
        ) return@withContext Result.success()

        val update = AppUpdateChecker.check(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
            .getOrElse { error ->
                if (error is CancellationException) throw error
                return@withContext if (runAttemptCount < 2) Result.retry() else Result.success()
            }
        if (update.isUpdateAvailable && SettingsManager.getAutoCheckAppUpdate(context).first()) {
            postReminder(context, update)
        }
        Result.success()
    }
}

private const val UPDATE_CHANNEL = "personal_app_updates"
private const val UPDATE_NOTIFICATION_ID = 7843
private const val LAST_NOTIFIED_CODE = "last_notified_version_code"
private val reminderLock = Any()

private fun canPostPersonalUpdateNotification(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) return false
    return context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
}

private fun postReminder(context: Context, update: AppUpdateCheckResult) {
    synchronized(reminderLock) {
        val code = update.buildMetadata?.versionCode ?: return
        val prefs = context.getSharedPreferences("personal_app_update_reminders", Context.MODE_PRIVATE)
        if (code <= prefs.getInt(LAST_NOTIFIED_CODE, 0) || !canPostPersonalUpdateNotification(context)) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val title = context.getString(R.string.personal_update_notification_title)
        manager.createNotificationChannel(NotificationChannel(UPDATE_CHANNEL, title, NotificationManager.IMPORTANCE_DEFAULT))
        if (manager.getNotificationChannel(UPDATE_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return

        val openUpdate = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).setAction(PersonalUpdateReminder.OPEN_UPDATE_ACTION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.notify(
            UPDATE_NOTIFICATION_ID,
            NotificationCompat.Builder(context, UPDATE_CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(context.getString(R.string.personal_update_notification_body, update.latestVersion))
                .setContentIntent(openUpdate)
                .setAutoCancel(true)
                .build(),
        )
        prefs.edit().putInt(LAST_NOTIFIED_CODE, code).apply()
    }
}
