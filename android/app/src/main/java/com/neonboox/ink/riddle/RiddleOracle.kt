package com.neonboox.ink.riddle

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Base64
import com.neonboox.ink.ai.CancellableRequest
import com.neonboox.ink.ai.GatewayClient
import com.neonboox.ink.ai.SettingsStore
import com.neonboox.ink.ai.StreamEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Orchestrates the enchanted diary persona ("The Oracle") over NeonBoox's existing
 * GatewayClient (supporting Claude, GPT, Gemini, Qwen, DeepSeek, Local Mac, and Gateway).
 * Streams replies sentence/clause-by-clause and retries once on transient Wi-Fi roams.
 */
class RiddleOracle(
    private val gatewayClient: GatewayClient,
    private val settingsStore: SettingsStore,
) {
    companion object {
        private val MARKDOWN_DECOR_REGEX = Regex("""\*\*|__|`|#+\s*""")
        private val BULLET_PREFIX_REGEX = Regex("""(?m)^\s*[-*•]\s+""")
        private val EXTRA_NEWLINES_REGEX = Regex("""\n{3,}""")
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    suspend fun ask(
        taskId: String,
        pagePngBitmap: Bitmap?,
        mlKitTranscript: String,
        recentMemories: List<RiddleMemoryEntry>,
        onSentenceReady: (String) -> Unit,
        onComplete: (fullReply: String) -> Unit,
        onError: (friendlyDiaryMessage: String) -> Unit,
    ): CancellableRequest {
        val cfg = settingsStore.load()
        val supportsVision = cfg.connectionMode != "direct" ||
            com.neonboox.ink.ai.AiRouting.supportsVision(cfg, com.neonboox.ink.ai.AiRouting.providerFor(cfg, "riddle_diary", hasImages = true))

        val messages = ArrayList<Pair<String, String>>()
        for (mem in recentMemories.takeLast(5)) {
            if (mem.transcript.isNotBlank()) {
                messages.add("user" to "[${mem.dateLabel}] ${mem.transcript}")
            }
            if (mem.reply.isNotBlank()) {
                messages.add("assistant" to mem.reply)
            }
        }

        val currentPrompt = buildString {
            if (supportsVision && pagePngBitmap != null) {
                append("Read what I have just written on this page of the diary and answer in your flowing hand.")
                if (mlKitTranscript.isNotBlank()) {
                    append("\n(Handwriting hint: \"")
                    append(mlKitTranscript.trim())
                    append("\")")
                }
            } else if (mlKitTranscript.isNotBlank()) {
                append(mlKitTranscript.trim())
            } else {
                append("The ink was faint on the page. Ask me gently to write again.")
            }
        }
        messages.add("user" to currentPrompt)

        val images = if (supportsVision && pagePngBitmap != null) {
            withContext(Dispatchers.Default) {
                val baos = ByteArrayOutputStream()
                pagePngBitmap.compress(Bitmap.CompressFormat.JPEG, 82, baos)
                listOf("image/jpeg" to Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP))
            }
        } else {
            emptyList()
        }

        val cancelled = AtomicBoolean(false)
        var currentReq: CancellableRequest? = null

        fun startAttempt(attempt: Int) {
            if (cancelled.get()) return
            val splitter = SentenceStreamSplitter(minCharsPerEmit = 10) { sentence ->
                val clean = sanitizeForParchment(sentence)
                if (clean.isNotBlank()) onSentenceReady(clean)
            }
            val fullAcc = StringBuilder()

            currentReq = gatewayClient.streamAsk(
                taskId = if (attempt == 0) taskId else "$taskId-retry",
                mode = "riddle_diary",
                systemPrompt = DiaryVoices.systemPrompt(cfg.riddleVoice, cfg.riddleCustomPrompt),
                messages = messages,
                imagesBase64 = images,
                enableTools = false
            ) { ev ->
                if (cancelled.get()) return@streamAsk
                when (ev) {
                    is StreamEvent.Started -> Unit
                    is StreamEvent.Delta -> {
                        fullAcc.append(ev.text)
                        splitter.append(ev.text)
                    }
                    is StreamEvent.ToolStart, is StreamEvent.ToolResult -> Unit
                    is StreamEvent.Done -> {
                        splitter.flush()
                        val finalClean = sanitizeForParchment(ev.fullText.ifBlank { fullAcc.toString() })
                        onComplete(finalClean)
                    }
                    is StreamEvent.Cancelled -> Unit
                    is StreamEvent.Failed -> {
                        val isTransientNet = isTransientNetworkError(ev.message)
                        if (attempt == 0 && fullAcc.isEmpty() && isTransientNet) {
                            mainHandler.postDelayed({ startAttempt(1) }, 1400L)
                        } else {
                            onError(formatFriendlyError(ev.message, cfg.preferredProvider))
                        }
                    }
                }
            }
        }

        startAttempt(0)

        return object : CancellableRequest {
            override fun cancel() {
                cancelled.set(true)
                mainHandler.removeCallbacksAndMessages(null)
                currentReq?.cancel()
            }
        }
    }

    private fun isTransientNetworkError(rawError: String): Boolean {
        val lower = rawError.lowercase()
        return lower.contains("unable to resolve host") ||
            lower.contains("failed to connect") ||
            lower.contains("connection reset") ||
            lower.contains("timeout")
    }

    private fun sanitizeForParchment(raw: String): String {
        return raw
            .replace(MARKDOWN_DECOR_REGEX, "")
            .replace(BULLET_PREFIX_REGEX, "")
            .replace(EXTRA_NEWLINES_REGEX, "\n\n")
            .trim()
    }

    private fun formatFriendlyError(rawError: String, provider: String): String {
        val lower = rawError.lowercase()
        return when {
            lower.contains("key is empty") || lower.contains("api key") || lower.contains("401") ->
                "The pages are silent — add your $provider key in Settings so the diary may answer."
            isTransientNetworkError(rawError) ->
                "The ink cannot travel without a connection. Check your Wi-Fi or gateway, then write again."
            else ->
                "The diary could not answer just now: ${rawError.take(110)}"
        }
    }
}
