package com.neonboox.ink.reminders

import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

data class ParsedReminder(
    val title: String,
    val nextTrigger: ZonedDateTime,
    val recurrenceRule: String, // NONE | DAILY | WEEKLY:WEDNESDAY:19:00
    val zoneId: ZoneId,
    val humanSummary: String,
)

/**
 * Natural-language reminder parser that resolves schedules in the device's timezone
 * (including Australia/Sydney and DST transitions via java.time.ZonedDateTime).
 */
object ReminderParser {
    private val dayMap = mapOf(
        "monday" to DayOfWeek.MONDAY,
        "tuesday" to DayOfWeek.TUESDAY,
        "wednesday" to DayOfWeek.WEDNESDAY,
        "thursday" to DayOfWeek.THURSDAY,
        "friday" to DayOfWeek.FRIDAY,
        "saturday" to DayOfWeek.SATURDAY,
        "sunday" to DayOfWeek.SUNDAY,
    )

    fun parse(
        input: String,
        now: ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault())
    ): ParsedReminder {
        val zone = now.zone
        val cleaned = input.trim()
        val lower = cleaned.lowercase(Locale.US)

        // Extract time like "7 pm", "7:30pm", "19:00", "8 am"
        val timeRegex = Regex("""\b(\d{1,2})(?::(\d{2}))?\s*(am|pm)?\b""")
        var hour = 9
        var minute = 0
        var timeMatchText = ""
        for (m in timeRegex.findAll(lower)) {
            val h = m.groupValues[1].toIntOrNull() ?: continue
            val min = m.groupValues[2].toIntOrNull() ?: 0
            val ampm = m.groupValues[3]
            if (ampm.isEmpty() && m.groupValues[2].isEmpty()) continue // avoid matching bare numbers
            if (h in 0..23 && min in 0..59) {
                hour = when {
                    ampm == "pm" && h in 1..11 -> h + 12
                    ampm == "am" && h == 12 -> 0
                    else -> h
                }
                minute = min
                timeMatchText = m.value
                break
            }
        }
        val targetTime = LocalTime.of(hour, minute)

        // Detect recurrence & target date
        val matchedDay = dayMap.entries.firstOrNull { lower.contains(it.key) }
        val isRecurringWeekly = lower.contains("every ") && matchedDay != null
        val isRecurringDaily = lower.contains("every day") || lower.contains("daily")

        val nextTrigger: ZonedDateTime
        val recurrenceRule: String

        when {
            isRecurringWeekly -> {
                val dow = matchedDay!!.value
                var candidate = now.with(TemporalAdjusters.nextOrSame(dow))
                    .withHour(hour).withMinute(minute).withSecond(0).withNano(0)
                if (!candidate.isAfter(now)) {
                    candidate = candidate.plusWeeks(1)
                }
                nextTrigger = candidate
                recurrenceRule = "WEEKLY:${dow.name}:${"%02d:%02d".format(hour, minute)}"
            }
            isRecurringDaily -> {
                var candidate = now.withHour(hour).withMinute(minute).withSecond(0).withNano(0)
                if (!candidate.isAfter(now)) candidate = candidate.plusDays(1)
                nextTrigger = candidate
                recurrenceRule = "DAILY:${"%02d:%02d".format(hour, minute)}"
            }
            lower.contains("tomorrow") -> {
                nextTrigger = now.plusDays(1).withHour(hour).withMinute(minute).withSecond(0).withNano(0)
                recurrenceRule = "NONE"
            }
            matchedDay != null -> {
                var candidate = now.with(TemporalAdjusters.nextOrSame(matchedDay.value))
                    .withHour(hour).withMinute(minute).withSecond(0).withNano(0)
                if (!candidate.isAfter(now)) candidate = candidate.plusWeeks(1)
                nextTrigger = candidate
                recurrenceRule = "NONE"
            }
            else -> {
                var candidate = now.withHour(hour).withMinute(minute).withSecond(0).withNano(0)
                if (!candidate.isAfter(now)) candidate = candidate.plusDays(1)
                nextTrigger = candidate
                recurrenceRule = "NONE"
            }
        }

        val title = cleaned
            .replace(Regex("""(?i)^remind me to\s+"""), "")
            .replace(Regex("""(?i)\bevery\s+(monday|tuesday|wednesday|thursday|friday|saturday|sunday|day)\b"""), "")
            .replace(Regex("""(?i)\b(tomorrow|today|daily)\b"""), "")
            .replace(Regex("""(?i)\bat\s+${Regex.escape(timeMatchText)}"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .ifBlank { cleaned }

        val fmt = DateTimeFormatter.ofPattern("EEE d MMM yyyy, h:mm a z", Locale.US)
        val recLabel = when {
            recurrenceRule.startsWith("WEEKLY:") -> "Repeats weekly • Next: ${nextTrigger.format(fmt)}"
            recurrenceRule.startsWith("DAILY:") -> "Repeats daily • Next: ${nextTrigger.format(fmt)}"
            else -> "Once • ${nextTrigger.format(fmt)}"
        }

        return ParsedReminder(
            title = title.replaceFirstChar { it.uppercase() },
            nextTrigger = nextTrigger,
            recurrenceRule = recurrenceRule,
            zoneId = zone,
            humanSummary = recLabel
        )
    }

    /**
     * Computes the next occurrence for a recurring rule in its saved ZoneId so DST
     * transitions (e.g., Australia/Sydney AEDT <-> AEST) preserve wall-clock time.
     */
    fun computeNextOccurrence(recurrenceRule: String, zoneIdStr: String, after: ZonedDateTime): ZonedDateTime? {
        val zone = runCatching { ZoneId.of(zoneIdStr) }.getOrDefault(ZoneId.systemDefault())
        val base = after.withZoneSameInstant(zone)
        val parts = recurrenceRule.split(":")
        val weekday = when {
            parts.size == 3 && parts[0] == "DAILY" -> null
            parts.size == 4 && parts[0] == "WEEKLY" ->
                runCatching { DayOfWeek.valueOf(parts[1]) }.getOrNull() ?: return null
            else -> return null
        }
        val hour = parts[parts.size - 2].toIntOrNull()?.takeIf { it in 0..23 } ?: return null
        val minute = parts.last().toIntOrNull()?.takeIf { it in 0..59 } ?: return null
        val time = LocalTime.of(hour, minute)
        val today = base.toLocalDate()
        val date = if (weekday == null) today else today.with(TemporalAdjusters.nextOrSame(weekday))
        val candidate = date.atTime(time).atZone(zone)
        if (candidate.isAfter(base)) return candidate
        return date.plusDays(if (weekday == null) 1 else 7).atTime(time).atZone(zone)
    }

    /**
     * Plain words for a saved reminder, for lists: "Once · Wed 2 Dec, 10:00 AM",
     * "Every Sunday · next Sun 6 Dec, 9:00 AM", "Every day · next Thu 3 Dec, 7:30 AM",
     * with "snoozed until 10:15 AM" when a snooze is in effect.
     */
    fun describe(
        recurrenceRule: String,
        triggerAtEpochMs: Long,
        zoneId: String,
        snoozedUntilMs: Long? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): String {
        val zone = runCatching { ZoneId.of(zoneId) }.getOrDefault(ZoneId.systemDefault())
        val whenFmt = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a", Locale.US)
        val next = java.time.Instant.ofEpochMilli(triggerAtEpochMs).atZone(zone).format(whenFmt)
        val parts = recurrenceRule.split(":")
        val label = when {
            parts.firstOrNull() == "DAILY" -> "Every day · next $next"
            parts.firstOrNull() == "WEEKLY" && parts.size >= 2 ->
                "Every ${parts[1].lowercase().replaceFirstChar { it.uppercase() }} · next $next"
            else -> "Once · $next"
        }
        val snooze = snoozedUntilMs?.takeIf { it > nowMs }?.let {
            " · snoozed until " + java.time.Instant.ofEpochMilli(it).atZone(zone).format(DateTimeFormatter.ofPattern("h:mm a", Locale.US))
        } ?: ""
        return label + snooze
    }
}
