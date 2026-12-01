package com.neonboox.ink.reminders

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * Snapshot of OS-level permissions and Doze / battery optimization settings
 * required for reminders to fire reliably on Android / BOOX devices.
 */
data class ReminderResilienceStatus(
    val notificationsGranted: Boolean,
    val exactAlarmsAllowed: Boolean,
    val ignoringBatteryOptimizations: Boolean,
) {
    val allGood: Boolean
        get() = notificationsGranted && exactAlarmsAllowed && ignoringBatteryOptimizations

    val missingCount: Int
        get() = (if (!notificationsGranted) 1 else 0) +
            (if (!exactAlarmsAllowed) 1 else 0) +
            (if (!ignoringBatteryOptimizations) 1 else 0)

    fun shouldShowOneTimePrompt(dismissed: Boolean): Boolean = !allGood && !dismissed
}

object ReminderResilience {

    fun requiresNotificationRuntimePermission(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    fun checkStatus(context: Context): ReminderResilienceStatus {
        val notificationsGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED &&
                NotificationManagerCompat.from(context).areNotificationsEnabled()
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        val exactAlarmsAllowed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager?.canScheduleExactAlarms() ?: false
        } else {
            true
        }

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val ignoringBatteryOptimizations =
            powerManager?.isIgnoringBatteryOptimizations(context.packageName) ?: false

        return ReminderResilienceStatus(
            notificationsGranted = notificationsGranted,
            exactAlarmsAllowed = exactAlarmsAllowed,
            ignoringBatteryOptimizations = ignoringBatteryOptimizations,
        )
    }

    fun appDetailsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
        }

    fun notificationSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }

    fun exactAlarmSettingsIntent(context: Context): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        } else {
            appDetailsIntent(context)
        }

    fun batteryUnrestrictedSettingsIntent(context: Context): Intent =
        appDetailsIntent(context)

    fun batteryOptimizationListIntent(): Intent =
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)

    fun launchSettingsSafely(context: Context, primary: Intent, fallback: Intent? = null) {
        val candidates = listOfNotNull(primary, fallback, appDetailsIntent(context))
        for (intent in candidates) {
            val copy = Intent(intent).apply {
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val launched = runCatching {
                context.startActivity(copy)
            }.isSuccess
            if (launched) return
        }
    }
}
