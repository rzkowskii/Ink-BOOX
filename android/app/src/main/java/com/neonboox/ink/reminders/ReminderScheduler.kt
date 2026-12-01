package com.neonboox.ink.reminders

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.room.withTransaction
import com.neonboox.ink.data.InkDatabase
import com.neonboox.ink.data.ReminderEntity
import java.time.ZonedDateTime

object ReminderScheduler {
    const val CHANNEL_ID = "ink_reminders"
    const val EXTRA_REMINDER_ID = "reminder_id"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Ink Reminders",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Scheduled reminders and recurring tasks created in Ink"
            }
            nm.createNotificationChannel(ch)
        }
    }

    suspend fun restoreSchedules(context: Context): Int {
        val db = InkDatabase.getInstance(context)
        val now = ZonedDateTime.now()
        val nowMs = now.toInstant().toEpochMilli()
        var failures = 0
        for (saved in db.reminderDao().getActive()) {
            try {
                db.withTransaction {
                    val current = db.reminderDao().getById(saved.id) ?: return@withTransaction
                    if (current.completed) return@withTransaction
                    val due = current.snoozedUntilMs ?: current.triggerAtEpochMs
                    val missed = due <= nowMs - 60_000L || (current.lastFiredAtMs ?: Long.MIN_VALUE) >= due
                    val next = if (missed) {
                        ReminderParser.computeNextOccurrence(current.recurrenceRule, current.zoneId, now)
                    } else null
                    val reminder = if (next == null) current else {
                        current.copy(triggerAtEpochMs = next.toInstant().toEpochMilli(), snoozedUntilMs = null)
                            .also { db.reminderDao().upsert(it) }
                    }
                    schedule(context, reminder)
                }
            } catch (_: SecurityException) {
                failures++
            }
        }
        return failures
    }

    fun schedule(context: Context, reminder: ReminderEntity) {
        if (reminder.completed) {
            cancel(context, reminder.id)
            return
        }
        val triggerAt = reminder.snoozedUntilMs ?: reminder.triggerAtEpochMs
        if (triggerAt <= System.currentTimeMillis() - 60_000L ||
            (reminder.lastFiredAtMs ?: Long.MIN_VALUE) >= triggerAt
        ) return

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, ReminderAlarmReceiver::class.java).apply {
            putExtra(EXTRA_REMINDER_ID, reminder.id)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            reminder.id.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }

        if (reminder.isExact && canExact) {
            try {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                return
            } catch (_: SecurityException) {
                // Exact-alarm access may be revoked between the check and scheduling.
            }
        }
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
    }

    fun cancel(context: Context, reminderId: String) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, ReminderAlarmReceiver::class.java)
        val pi = PendingIntent.getBroadcast(
            context,
            reminderId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(pi)
    }
}
