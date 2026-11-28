package com.lukichova.lifebuddy.notifications

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.lukichova.lifebuddy.MainActivity
import com.lukichova.lifebuddy.data.local.LocalStore
import com.lukichova.lifebuddy.model.Category
import com.lukichova.lifebuddy.model.Plan
import com.lukichova.lifebuddy.model.Settings
import com.lukichova.lifebuddy.model.TaskType
import com.lukichova.lifebuddy.model.minutesOf
import java.time.LocalDate
import java.time.ZoneId

/** Нагадування за N хвилин до справи через AlarmManager. */
object Reminders {
    const val CHANNEL_ID = "lifebuddy_reminders"
    private const val ACTION = "com.lukichova.lifebuddy.REMINDER"
    private const val EXTRA_TITLE = "title"
    private const val EXTRA_TEXT = "text"
    private const val EXTRA_ID = "id"

    fun createChannel(context: Context) {
        val channel = NotificationChannel(CHANNEL_ID, "Нагадування про справи", NotificationManager.IMPORTANCE_HIGH)
            .apply { description = "Сповіщення за кілька хвилин до початку справи" }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    /** Скасовує старі нагадування і ставить нові для всіх майбутніх справ. */
    fun reschedule(context: Context, store: LocalStore, plans: Collection<Plan>, settings: Settings) {
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        store.loadAlarmIds().forEach { id -> alarmManager.cancel(pendingIntent(context, id, "", "")) }

        val scheduled = mutableSetOf<Int>()
        if (settings.remindersEnabled) {
            val now = System.currentTimeMillis()
            val zone = ZoneId.systemDefault()
            for (plan in plans) {
                val date = runCatching { LocalDate.parse(plan.date) }.getOrNull() ?: continue
                for (task in plan.tasks) {
                    if (task.category == Category.FREE) continue // на вільний час не нагадуємо
                    val startMin = minutesOf(task.start)
                    // справа після півночі (заходить на час сну) — це вже наступна дата
                    val dayOffset = if (task.overflow && startMin < minutesOf(plan.dayStart)) 1L else 0L
                    val triggerAt = date.plusDays(dayOffset).atStartOfDay(zone)
                        .plusMinutes((startMin - settings.reminderMinutes).toLong())
                        .toInstant().toEpochMilli()
                    if (triggerAt <= now) continue

                    val id = (plan.date + task.id).hashCode()
                    val title = if (task.type == TaskType.REST) "Час відпочити 🌿" else task.title
                    val text = "Через ${settings.reminderMinutes} хв · ${task.start}–${task.end}"
                    val pi = pendingIntent(context, id, title, text)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                    } else {
                        alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                    }
                    scheduled += id
                }
            }
        }
        store.saveAlarmIds(scheduled)
    }

    /** Для демонстрації на захисті: показати сповіщення одразу. */
    fun showTest(context: Context) {
        show(context, 1, "LifeBuddy 🔔", "Так виглядатиме нагадування перед справою")
    }

    fun show(context: Context, id: Int, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return

        createChannel(context)
        val openApp = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (_: SecurityException) {
            // дозвіл на сповіщення відкликано — тихо пропускаємо
        }
    }

    private fun pendingIntent(context: Context, id: Int, title: String, text: String): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = ACTION
            putExtra(EXTRA_ID, id)
            putExtra(EXTRA_TITLE, title)
            putExtra(EXTRA_TEXT, text)
        }
        return PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    internal fun handle(context: Context, intent: Intent) {
        val title = intent.getStringExtra(EXTRA_TITLE) ?: return
        show(context, intent.getIntExtra(EXTRA_ID, 0), title, intent.getStringExtra(EXTRA_TEXT).orEmpty())
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Reminders.handle(context, intent)
    }
}
