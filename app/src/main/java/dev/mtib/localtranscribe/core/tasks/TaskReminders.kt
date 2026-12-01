package dev.mtib.localtranscribe.core.tasks

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dev.mtib.localtranscribe.phone.TaskAlarmReceiver

/**
 * Local reminders for tasks that came with a usable time. Inexact alarms on purpose: a reminder a
 * few minutes late is fine, and exact ones need a special permission on Android 12+.
 */
object TaskReminders {
    private const val MAX_REMINDERS = 40
    private const val HORIZON_MS = 30L * 24 * 60 * 60 * 1000

    fun reschedule(context: Context) {
        val app = context.applicationContext
        val manager = app.getSystemService(AlarmManager::class.java) ?: return
        val now = System.currentTimeMillis()
        val upcoming = TaskStore(app).all()
            .filter { !it.done && it.dueAt != null && it.dueAt > now && it.dueAt < now + HORIZON_MS }
            .sortedBy { it.dueAt }
            .take(MAX_REMINDERS)
        for (task in upcoming) {
            val intent = Intent(app, TaskAlarmReceiver::class.java)
                .putExtra(TaskAlarmReceiver.EXTRA_KEY, task.key)
                .putExtra(TaskAlarmReceiver.EXTRA_TEXT, task.text)
            val pending = PendingIntent.getBroadcast(
                app,
                task.key.hashCode(),
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            runCatching { manager.set(AlarmManager.RTC_WAKEUP, task.dueAt!!, pending) }
        }
    }
}
