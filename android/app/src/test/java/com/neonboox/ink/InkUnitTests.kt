package com.neonboox.ink

import com.neonboox.ink.data.AgentTaskEntity
import com.neonboox.ink.ink.InkPoint
import com.neonboox.ink.ink.StrokeCommand
import com.neonboox.ink.ink.UndoRedoStack
import com.neonboox.ink.ink.VectorStroke
import com.neonboox.ink.reminders.ReminderParser
import com.neonboox.ink.reminders.ReminderResilienceStatus
import com.neonboox.ink.ui.InkViewModel
import com.neonboox.ink.ui.ParsedSegment
import com.neonboox.ink.ui.parseReplySegments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.ZonedDateTime

class InkUnitTests {

    @Test
    fun reminderParser_parsesWeeklyBinsInSydneyDst() {
        val sydney = ZoneId.of("Australia/Sydney")
        // Sunday before AEDT->AEST transition in April 2027 (tests DST wall-clock preservation)
        val now = ZonedDateTime.of(2026, 11, 29, 14, 0, 0, 0, sydney)
        val parsed = ReminderParser.parse("Remind me to take the bins out every Wednesday at 7 pm", now)

        assertEquals("Take the bins out", parsed.title)
        assertEquals(DayOfWeek.WEDNESDAY, parsed.nextTrigger.dayOfWeek)
        assertEquals(19, parsed.nextTrigger.hour)
        assertEquals(0, parsed.nextTrigger.minute)
        assertEquals("WEEKLY:WEDNESDAY:19:00", parsed.recurrenceRule)
        assertEquals(sydney, parsed.zoneId)

        // Advance across April 2027 DST transition: wall-clock hour must stay 19:00 in Australia/Sydney
        val preDst = ZonedDateTime.of(2027, 4, 1, 19, 0, 0, 0, sydney)
        val postDst = ReminderParser.computeNextOccurrence(parsed.recurrenceRule, "Australia/Sydney", preDst)!!
        assertEquals(19, postDst.hour)
        assertEquals(DayOfWeek.WEDNESDAY, postDst.dayOfWeek)
    }

    @Test
    fun recurringReminder_findsLaterSameDayAndAdvancesInSavedZone() {
        val sydney = ZoneId.of("Australia/Sydney")
        val wednesday = ZonedDateTime.of(2027, 4, 7, 10, 0, 0, 0, sydney)
        val due = wednesday.withHour(19)
        val after = wednesday.withZoneSameInstant(ZoneId.of("UTC"))
        assertEquals(due, ReminderParser.computeNextOccurrence("DAILY:19:00", sydney.id, after))
        assertEquals(due, ReminderParser.computeNextOccurrence("WEEKLY:WEDNESDAY:19:00", sydney.id, after))
        assertEquals(due.plusDays(1), ReminderParser.computeNextOccurrence("DAILY:19:00", sydney.id, due))
        assertEquals(due.plusWeeks(1), ReminderParser.computeNextOccurrence("WEEKLY:WEDNESDAY:19:00", sydney.id, due))
    }

    @Test
    fun replyParser_preservesWhitespaceAndShorterFencesInsideCode() {
        val fence = 96.toChar().toString().repeat(4)
        val code = "  alpha  \n" + fence.dropLast(1) + "\n\n"
        val raw = fence + "text\n" + code + "\n" + fence
        assertEquals(listOf(ParsedSegment.CodeBlock("text", code)), parseReplySegments(raw))
    }

    @Test
    fun replyParser_preservesCodeAndTablesExact() {
        val sample = """
            Here is a quick note.
            ```bash
            adb install -r app-release.apk
            ```
            | Col A | Col B |
            | --- | --- |
            | 1 | 2 |
        """.trimIndent()
        val segments = parseReplySegments(sample)
        assertEquals(3, segments.size)
        assertTrue(segments[0] is ParsedSegment.Prose)
        assertTrue(segments[1] is ParsedSegment.CodeBlock)
        assertEquals("adb install -r app-release.apk", (segments[1] as ParsedSegment.CodeBlock).code)
        assertTrue(segments[2] is ParsedSegment.TableBlock)
    }

    @Test
    fun reminderDescription_isPlainWords() {
        val zone = ZoneId.of("Australia/Sydney")
        val wedTen = ZonedDateTime.of(2026, 12, 2, 10, 0, 0, 0, zone).toInstant().toEpochMilli()
        val sunNine = ZonedDateTime.of(2026, 12, 6, 9, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("Once · Wed 2 Dec, 10:00 AM", ReminderParser.describe("NONE", wedTen, "Australia/Sydney"))
        assertEquals("Every Sunday · next Sun 6 Dec, 9:00 AM", ReminderParser.describe("WEEKLY:SUNDAY:09:00", sunNine, "Australia/Sydney"))
        assertEquals("Every day · next Wed 2 Dec, 10:00 AM", ReminderParser.describe("DAILY:10:00", wedTen, "Australia/Sydney"))
        assertEquals(
            "Once · Wed 2 Dec, 10:00 AM · snoozed until 10:15 AM",
            ReminderParser.describe("NONE", wedTen, "Australia/Sydney", snoozedUntilMs = wedTen + 15 * 60_000, nowMs = wedTen)
        )
    }

    @Test
    fun replyMarkdown_isDroppedFromHandwrittenProse() {
        val raw = "## Answer\n- **Asterisk (*):** the *most* direct reading, see `README`.\n* second point\nPlain 2 * 3 * 4 stays."
        val prose = (parseReplySegments(raw).single() as ParsedSegment.Prose).text
        assertEquals(
            "Answer\n• Asterisk (*): the most direct reading, see README.\n• second point\nPlain 2 * 3 * 4 stays.",
            prose
        )
        // A reply cut mid-stream must not show a dangling bold marker.
        assertEquals("Half bold", com.neonboox.ink.ui.cleanReplyMarkdown("Half **bold"))
    }

    @Test
    fun replyMarkdown_leavesCodeBlocksUntouched() {
        val fence = "```"
        val raw = "Run:\n${fence}python\nx = a ** 2  # **not bold**\n$fence"
        val segments = parseReplySegments(raw)
        assertEquals("x = a ** 2  # **not bold**", (segments[1] as ParsedSegment.CodeBlock).code)
    }

    @Test
    fun vectorStroke_jsonRoundTripAndUndoRedo() {
        val stroke = VectorStroke(
            id = "s-1",
            pageId = "p-1",
            points = listOf(InkPoint(10f, 20f, 0.7f, 100L), InkPoint(30f, 40f, 0.9f, 110L))
        )
        val restored = VectorStroke.pointsFromJson(stroke.toPointsJson())
        assertEquals(2, restored.size)
        assertEquals(30f, restored[1].x, 0.01f)

        val stack = UndoRedoStack()
        stack.record(StrokeCommand.Add(stroke))
        assertTrue(stack.canUndo())
        val undone = stack.popUndo()
        assertTrue(undone is StrokeCommand.Add)
        assertTrue(stack.canRedo())
    }

    @Test
    fun reminderResilienceStatus_computesMissingCountAndOneTimePromptVisibility() {
        val allSet = ReminderResilienceStatus(
            notificationsGranted = true,
            exactAlarmsAllowed = true,
            ignoringBatteryOptimizations = true,
        )
        assertTrue(allSet.allGood)
        assertEquals(0, allSet.missingCount)
        assertFalse(allSet.shouldShowOneTimePrompt(dismissed = false))

        val missingBatteryAndExact = ReminderResilienceStatus(
            notificationsGranted = true,
            exactAlarmsAllowed = false,
            ignoringBatteryOptimizations = false,
        )
        assertFalse(missingBatteryAndExact.allGood)
        assertEquals(2, missingBatteryAndExact.missingCount)
        assertTrue(missingBatteryAndExact.shouldShowOneTimePrompt(dismissed = false))
        assertFalse(missingBatteryAndExact.shouldShowOneTimePrompt(dismissed = true))
    }

    @Test
    fun vectorStroke_cachedBoundsIntersectsRejectsNonOverlapping() {
        val stroke = VectorStroke(
            id = "s-bounds",
            pageId = "p-1",
            points = listOf(
                InkPoint(100f, 200f, 0.5f, 1L),
                InkPoint(180f, 240f, 0.7f, 2L),
                InkPoint(150f, 290f, 0.6f, 3L),
            )
        )
        // Inside bounding box
        assertTrue(stroke.boundsIntersects(120f, 220f, 130f, 230f, pad = 0f))
        // Outside without pad, inside with pad=26
        assertFalse(stroke.boundsIntersects(195f, 250f, 205f, 260f, pad = 0f))
        assertTrue(stroke.boundsIntersects(195f, 250f, 205f, 260f, pad = 26f))
        // Far away even with pad=26
        assertFalse(stroke.boundsIntersects(500f, 500f, 520f, 520f, pad = 26f))

        val emptyStroke = VectorStroke(id = "s-empty", pageId = "p-1", points = emptyList())
        assertFalse(emptyStroke.boundsIntersects(0f, 0f, 1000f, 1000f, pad = 50f))
    }

    @Test
    fun monthlyBudgetEstimator_sumsLastThirtyDaysOnly() {
        val now = 1_800_000_000_000L
        val fortyDaysAgo = now - 40L * 24L * 60L * 60L * 1000L
        val tasks = listOf(
            AgentTaskEntity(
                taskId = "t-recent",
                pageId = "p-1",
                prompt = "hi",
                provider = "claude",
                status = "completed",
                inputTokens = 1_000_000,
                outputTokens = 100_000,
                createdAt = now - 1000L
            ),
            AgentTaskEntity(
                taskId = "t-old",
                pageId = "p-1",
                prompt = "old",
                provider = "claude",
                status = "completed",
                inputTokens = 10_000_000,
                outputTokens = 10_000_000,
                createdAt = fortyDaysAgo
            )
        )
        // 1M input ($3) + 0.1M output ($1.50) = $4.50; old task excluded
        assertEquals(4.5, InkViewModel.estimateMonthlySpendUsd(tasks, nowMs = now), 0.001)
    }
}
