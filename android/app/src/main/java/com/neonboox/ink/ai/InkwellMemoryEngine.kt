package com.neonboox.ink.ai

import com.neonboox.ink.data.InkRepository
import com.neonboox.ink.data.InkwellMemoryEntity
import com.neonboox.ink.data.NotebookEntity
import com.neonboox.ink.data.PageEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class InkwellMemoryEngine(private val repo: InkRepository) {
    companion object {
        private val SENTENCE_SPLIT_REGEX = Regex("[.!?\\n]+")
        private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")

        /**
         * Shapes stored page blocks into a valid chat history: strictly alternating, starting with a
         * question and ending with its answer. Questions that never got an answer (failed, cancelled,
         * or the one being asked now) are dropped first, so they are not resent or doubled; providers
         * such as Claude reject histories that start with an answer or repeat a role.
         */
        internal fun normalizeTurns(turns: List<Pair<String, String>>, maxTurns: Int = 6): List<Pair<String, String>> {
            val answered = ArrayList<Pair<String, String>>()
            val clean = turns.filter { it.second.isNotBlank() }
            for ((i, turn) in clean.withIndex()) {
                if (turn.first == "user" && clean.getOrNull(i + 1)?.first != "assistant") continue
                answered.add(turn)
            }
            val merged = ArrayList<Pair<String, String>>()
            for (turn in answered) {
                val last = merged.lastOrNull()
                if (last != null && last.first == turn.first) {
                    merged[merged.lastIndex] = last.first to (last.second + "\n\n" + turn.second)
                } else {
                    merged.add(turn)
                }
            }
            val recent = merged.takeLast(maxTurns).toMutableList()
            while (recent.firstOrNull()?.first == "assistant") recent.removeAt(0)
            return recent
        }
    }

    data class RetrievedContext(
        val systemPrompt: String,
        val matchedMemories: List<InkwellMemoryEntity>,
        val recentTurns: List<Pair<String, String>>,
    )

    suspend fun buildContextForPrompt(
        notebook: NotebookEntity,
        currentPage: PageEntity,
        userPrompt: String,
        toneStyle: String = "calm, direct, reflective",
        excludeBlockId: String? = null
    ): RetrievedContext {
        val scopedMemories = if (notebook.kind == "INKWELL" || notebook.allowCrossNotebookRecall) {
            repo.getRecallCandidates(notebook.id, notebook.allowCrossNotebookRecall)
        } else {
            emptyList()
        }
        val queryWords = extractKeywords(userPrompt)
        val topMemories = scopedMemories
            .sortedByDescending { mem ->
                val matches = extractKeywords(mem.summary).count { it in queryWords }
                (if (mem.pinned) 100 else 0) + matches * 10
            }
            .take(8)

        val visiblePages = repo.getPages(notebook.id).filter { !it.isPrivate && it.id != currentPage.id }
            .sortedBy { it.updatedAt }.takeLast(3) +
            listOfNotNull(repo.getPage(currentPage.id)?.takeUnless { it.isPrivate })
        val recentTurns = mutableListOf<Pair<String, String>>()
        for (page in visiblePages) {
            for (block in repo.getBlocks(page.id)) {
                if (block.id == excludeBlockId) continue
                when (block.blockType) {
                    "user_prompt" -> recentTurns.add("user" to block.textContent)
                    "ai_reply" -> recentTurns.add("assistant" to block.textContent)
                }
            }
        }

        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val memoryLines = if (topMemories.isEmpty()) {
            "None recorded."
        } else {
            topMemories.joinToString("\n") { m ->
                val origin = if (m.sourceKind == "user_statement") "User" else "Inferred"
                "- [$origin | ${fmt.format(Date(m.createdAt))} | page:${m.sourcePageId}] ${m.summary}"
            }
        }

        val prompt = if (notebook.kind == "INKWELL") {
            buildString {
                appendLine("Mode: The Inkwell persistent diary correspondent.")
                appendLine("Always be honest that you are an AI; never imply sentience or emotional dependence.")
                appendLine("Style: $toneStyle. Keep replies suited to handwritten paper.")
                appendLine("Relevant local memories:")
                appendLine(memoryLines)
            }
        } else {
            buildString {
                appendLine("Mode: Ink personal notebook assistant.")
                appendLine("Keep code, commands, URLs, equations, and tables exact.")
                if (topMemories.isNotEmpty() && notebook.allowCrossNotebookRecall) {
                    appendLine("Cross-notebook memories:")
                    appendLine(memoryLines)
                }
            }
        }

        // The caller appends the new question itself, so history must end on an answer.
        return RetrievedContext(prompt, topMemories, normalizeTurns(recentTurns))
    }

    suspend fun captureCandidateMemories(
        notebook: NotebookEntity,
        page: PageEntity,
        userText: String
    ): List<InkwellMemoryEntity> {
        if (repo.getPage(page.id)?.isPrivate != false) return emptyList()
        val markers = listOf("i prefer", "i like", "remember that", "my goal", "i am working on", "i want to")
        val added = mutableListOf<InkwellMemoryEntity>()
        val parts = userText.split(SENTENCE_SPLIT_REGEX).map { it.trim() }.filter { it.length in 10..200 }
        for (part in parts) {
            val lower = part.lowercase()
            if (markers.any { lower.contains(it) }) {
                val entity = InkwellMemoryEntity(
                    id = UUID.randomUUID().toString(),
                    summary = part,
                    sourceKind = "user_statement",
                    sourcePageId = page.id,
                    sourceNotebookId = notebook.id,
                    pinned = false
                )
                repo.upsertMemory(entity)
                added.add(entity)
            }
        }
        return added
    }

    suspend fun forgetMemory(memoryId: String) {
        repo.deleteMemory(memoryId)
    }

    private fun extractKeywords(text: String): Set<String> =
        text.lowercase().split(NON_ALNUM_REGEX).filter { it.length >= 3 }.toSet()
}
