package com.neonboox.ink

import com.neonboox.ink.ai.InkwellMemoryEngine.Companion.normalizeTurns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiHistoryUnitTests {
    private fun u(t: String) = "user" to t
    private fun a(t: String) = "assistant" to t

    private fun assertValid(history: List<Pair<String, String>>) {
        if (history.isEmpty()) return
        assertEquals("user", history.first().first)
        assertEquals("assistant", history.last().first)
        history.zipWithNext().forEach { (x, y) -> assertTrue(x.first != y.first) }
    }

    @Test
    fun emptyAndSingleExchange() {
        assertEquals(emptyList<Pair<String, String>>(), normalizeTurns(emptyList()))
        assertEquals(listOf(u("q"), a("r")), normalizeTurns(listOf(u("q"), a("r"))))
    }

    @Test
    fun currentQuestionAtTheEndIsNotRepeated() {
        val h = normalizeTurns(listOf(u("q1"), a("r1"), u("now")))
        assertEquals(listOf(u("q1"), a("r1")), h)
    }

    @Test
    fun keepsTheLastThreeExchangesStartingWithAQuestion() {
        val turns = (1..4).flatMap { listOf(u("q$it"), a("r$it")) } + u("now")
        val h = normalizeTurns(turns)
        assertEquals(listOf(u("q2"), a("r2"), u("q3"), a("r3"), u("q4"), a("r4")), h)
        assertValid(h)
    }

    @Test
    fun failedQuestionInTheMiddleIsDropped() {
        val h = normalizeTurns(listOf(u("q1"), a("r1"), u("failed"), u("q2"), a("r2")))
        assertEquals(listOf(u("q1"), a("r1"), u("q2"), a("r2")), h)
    }

    @Test
    fun orphanAnswersAreMergedOrDroppedAndBlanksIgnored() {
        val h = normalizeTurns(listOf(a("orphan"), u("q"), u(" "), a("r1"), a("r2")))
        assertEquals(listOf(u("q"), a("r1\n\nr2")), h)
        assertValid(h)
    }
}
