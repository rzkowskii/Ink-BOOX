package com.neonboox.ink.reminders

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.neonboox.ink.MainActivity
import com.neonboox.ink.data.InkDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

class ReminderAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reminderId = intent.getStringExtra(ReminderScheduler.EXTRA_REMINDER_ID) ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = InkDatabase.getInstance(context)
                val reminder = db.reminderDao().getById(reminderId) ?: return@launch
                if (reminder.completed) return@launch

                val nowMs = System.currentTimeMillis()
                val due = reminder.snoozedUntilMs ?: reminder.triggerAtEpochMs
                if (due > nowMs || (reminder.lastFiredAtMs ?: Long.MIN_VALUE) >= due) return@launch

                ReminderScheduler.ensureChannel(context)
                val openIntent = Intent(context, MainActivity::class.java)
                val openPi = PendingIntent.getActivity(
                    context,
                    reminderId.hashCode(),
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                val notification = NotificationCompat.Builder(context, ReminderScheduler.CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_popup_reminder)
                    .setContentTitle("Ink Reminder")
                    .setContentText(reminder.title)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .setAutoCancel(true)
                    .setContentIntent(openPi)
                    .build()

                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(reminderId, 0, notification)

                // Advance recurring reminders cleanly in their saved timezone (DST-safe)
                val next = ReminderParser.computeNextOccurrence(
                    reminder.recurrenceRule,
                    reminder.zoneId,
                    Instant.ofEpochMilli(maxOf(nowMs, reminder.triggerAtEpochMs)).atZone(ZoneId.systemDefault())
                )
                val updated = if (next != null) {
                    reminder.copy(
                        triggerAtEpochMs = next.toInstant().toEpochMilli(),
                        snoozedUntilMs = null,
                        lastFiredAtMs = nowMs
                    )
                } else {
                    reminder.copy(snoozedUntilMs = null, lastFiredAtMs = nowMs)
                }
                db.reminderDao().upsert(updated)
                if (next != null) {
                    ReminderScheduler.schedule(context, updated)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}

class ReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED)) return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                ReminderScheduler.restoreSchedules(context)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
