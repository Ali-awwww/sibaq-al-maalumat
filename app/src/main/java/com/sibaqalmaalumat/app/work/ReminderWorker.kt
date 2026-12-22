package com.sibaqalmaalumat.app.work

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
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.sibaqalmaalumat.app.MainActivity
import com.sibaqalmaalumat.app.SibaqApp
import com.sibaqalmaalumat.app.domain.usecase.ReminderRules
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * Local reminders (SPEC §4.14, slice 8): no server, WorkManager only.
 * Runs every 6 hours and notifies at most once a day per kind:
 * - async turn waiting («دورك»)
 * - daily challenge ready
 * - streak at risk (streak alive, today unplayed)
 * Channel: `sibaq-reminders`.
 */
class ReminderWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as? SibaqApp)?.container ?: return Result.success()
        // Blocked channel / notifications off: notify() would be dropped
        // silently, so bail out BEFORE writing any reminded marker —
        // the next 6-hour run can still deliver today if unblocked.
        createChannel(applicationContext)
        if (!notificationsAllowed(applicationContext)) return Result.success()
        val today = LocalDate.now().toString()
        val remindedKey = { kind: String -> "reminded_${kind}_$today" }

        // Async turn pending (local cache — works offline).
        val myTurnPending = container.db.asyncMatchCacheDao().recent()
            .any { !it.mySubmitted && it.expiresAt > System.currentTimeMillis() }
        if (ReminderRules.shouldRemindAsyncTurn(myTurnPending, container.settings.getString(remindedKey("async")) != null)) {
            notify(1, "دورك في سباق المعلومات", "مباراة غير متزامنة بانتظار جولتك — العب قبل انتهاء الـ 48 ساعة.", "async")
            container.settings.setString(remindedKey("async"), "1")
        }

        // Daily challenge ready.
        val dailyDone = container.daily.let { !it.canPlayToday(today) }
        if (ReminderRules.shouldRemindDaily(dailyDone, container.settings.getString(remindedKey("daily")) != null)) {
            notify(2, "تحدي اليوم جاهز", "5 أسئلة بانتظارك — أكمل تحدي اليوم قبل انتهاء اليوم.", "daily")
            container.settings.setString(remindedKey("daily"), "1")
        }

        // Streak at risk: streak alive but nothing played today.
        val streakDays = runCatching { container.settings.streakDays.first() }.getOrDefault(0)
        val lastOpened = container.settings.getLastOpenedDate()
        val playedToday = lastOpened == today
        if (ReminderRules.shouldRemindStreak(streakDays, playedToday, container.settings.getString(remindedKey("streak")) != null)) {
            notify(3, "سلسلتك في خطر 🔥", "لم تلعب اليوم بعد — سلسلة $streakDays أيام تنقطع إن لم تلعب.", "streak")
            container.settings.setString(remindedKey("streak"), "1")
        }
        return Result.success()
    }

    private fun notify(id: Int, title: String, text: String, kind: String) {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // Tapping opens the app at the reminder's destination (async list /
        // daily race / home) instead of only dismissing the notification.
        val intent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_DESTINATION, ReminderRules.destinationFor(kind))
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        manager.notify(id, notification)
    }

    companion object {
        const val CHANNEL_ID = "sibaq-reminders"
        const val WORK_NAME = "sibaq-reminders"
        const val EXTRA_DESTINATION = "reminder_destination"

        /**
         * True only if a notification posted now would actually reach
         * the user: POST_NOTIFICATIONS granted (API 33+), app-level
         * notifications enabled, and the reminder channel not blocked
         * (importance NONE, API 26+). The permission alone is not
         * enough — with the channel blocked, notify() drops silently.
         */
        fun notificationsAllowed(context: Context): Boolean {
            val permissionGranted =
                Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) == PackageManager.PERMISSION_GRANTED
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channelEnabled = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                true
            } else {
                // A missing channel on API 26+ also drops notify().
                manager.getNotificationChannel(CHANNEL_ID)
                    ?.let { it.importance != NotificationManager.IMPORTANCE_NONE }
                    ?: false
            }
            return ReminderRules.canDeliverReminder(
                permissionGranted = permissionGranted,
                appNotificationsEnabled = manager.areNotificationsEnabled(),
                channelEnabled = channelEnabled,
            )
        }

        fun createChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "تذكيرات سباق المعلومات",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply { description = "تذكير بدورك في المباريات والتحدي اليومي والسلسلة" },
            )
        }

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ReminderWorker>(6, TimeUnit.HOURS)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}
