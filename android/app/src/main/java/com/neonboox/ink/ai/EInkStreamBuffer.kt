package com.neonboox.ink.ai

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Buffers streamed AI tokens into E-Ink friendly stable chunks so the panel is never
 * repainted on every single token. Supports optional restrained ink-appearing cadence
 * and immediate instant reveal without blocking writing or cancellation.
 */
class EInkStreamBuffer(
    private val scope: CoroutineScope,
    private val chunkIntervalMs: Long = 700L,
    private val minCharsPerFlush: Int = 48,
    private val instantReveal: Boolean = false,
    private val onFlush: (accumulatedText: String) -> Unit,
) {
    private val accumulated = StringBuilder()
    private var pendingChars = 0
    private var flushJob: Job? = null

    fun append(delta: String) {
        if (delta.isEmpty()) return
        synchronized(accumulated) {
            accumulated.append(delta)
            pendingChars += delta.length
        }
        val hitBoundary = delta.contains('\n') || delta.contains(". ") || delta.contains("? ") || delta.contains("! ")
        if (instantReveal || (hitBoundary && pendingChars >= minCharsPerFlush) || pendingChars >= 160) {
            flushNow()
        } else if (flushJob == null || flushJob?.isActive != true) {
            flushJob = scope.launch {
                delay(chunkIntervalMs)
                flushNow()
            }
        }
    }

    fun flushNow() {
        flushJob?.cancel()
        flushJob = null
        val snapshot = synchronized(accumulated) {
            pendingChars = 0
            accumulated.toString()
        }
        onFlush(snapshot)
    }

    fun cancel() {
        flushJob?.cancel()
        flushJob = null
    }
}
