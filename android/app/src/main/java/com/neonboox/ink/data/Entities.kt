package com.neonboox.ink.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class NotebookKind {
    NOTEBOOK,
    INKWELL,
    SKETCHBOOK
}

@Entity(tableName = "notebooks")
data class NotebookEntity(
    @PrimaryKey val id: String,
    val title: String,
    val kind: String, // NOTEBOOK | INKWELL | SKETCHBOOK
    val allowCrossNotebookRecall: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "pages",
    foreignKeys = [
        ForeignKey(
            entity = NotebookEntity::class,
            parentColumns = ["id"],
            childColumns = ["notebookId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("notebookId")]
)
data class PageEntity(
    @PrimaryKey val id: String,
    val notebookId: String,
    val pageNumber: Int,
    val title: String = "",
    val isBookmarked: Boolean = false,
    val isPrivate: Boolean = false, // Never submitted to AI when true
    val recognizedTranscript: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "strokes",
    foreignKeys = [
        ForeignKey(
            entity = PageEntity::class,
            parentColumns = ["id"],
            childColumns = ["pageId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("pageId")]
)
data class StrokeEntity(
    @PrimaryKey val id: String,
    val pageId: String,
    val pointsJson: String,
    val strokeWidth: Float,
    val color: Int,
    val tool: String,
    val layer: String = "user",
    val createdAt: Long
)

/**
 * Structured semantic content blocks stored separately from raw strokes:
 * - user_prompt: recognized/corrected handwriting prompt
 * - ai_reply: real Unicode AI response rendered in cursive or print
 * - tool_activity: concise record of web search / python / file analysis
 * - attachment: imported PDF page, photo, sketch transform, or interactive HTML artifact
 */
@Entity(
    tableName = "content_blocks",
    foreignKeys = [
        ForeignKey(
            entity = PageEntity::class,
            parentColumns = ["id"],
            childColumns = ["pageId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("pageId")]
)
data class ContentBlockEntity(
    @PrimaryKey val id: String,
    val pageId: String,
    val blockType: String, // user_prompt | ai_reply | tool_activity | image | pdf_page | html_artifact | voice_transcript
    val textContent: String = "",
    val assetPath: String? = null,
    val metadataJson: String = "{}",
    val anchorY: Float = 0f,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Inspectable, source-linked memory store for The Inkwell.
 * Distinguishes explicit user statements from AI inferences.
 */
@Entity(tableName = "inkwell_memories", indices = [Index("sourcePageId")])
data class InkwellMemoryEntity(
    @PrimaryKey val id: String,
    val summary: String,
    val sourceKind: String, // "user_statement" | "ai_inference"
    val sourcePageId: String,
    val sourceNotebookId: String,
    val pinned: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "reminders")
data class ReminderEntity(
    @PrimaryKey val id: String,
    val title: String,
    val triggerAtEpochMs: Long,
    val zoneId: String, // e.g., "Australia/Sydney"
    val recurrenceRule: String = "NONE", // NONE | DAILY | WEEKLY:WEDNESDAY:19:00
    val isExact: Boolean = true,
    val completed: Boolean = false,
    val snoozedUntilMs: Long? = null,
    val sourcePageId: String? = null,
    val lastFiredAtMs: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "agent_tasks")
data class AgentTaskEntity(
    @PrimaryKey val taskId: String,
    val pageId: String,
    val prompt: String,
    val provider: String,
    val status: String, // running | completed | cancelled | failed | pending_reconcile
    val responsePreview: String = "",
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

/**
 * Lightweight index row for The Diary (Riddle mode) memories.
 * Kept separate from stroke payloads so listing, counting, context lookup,
 * and search never deserialize multi-megabyte vector stroke arrays.
 */
@Entity(
    tableName = "riddle_memories",
    indices = [Index("timestampMs")]
)
data class RiddleMemoryEntity(
    @PrimaryKey val id: String,
    val timestampMs: Long,
    val dateLabel: String,
    val transcript: String,
    val reply: String,
    val canvasWidth: Int = 0,
    val canvasHeight: Int = 0,
)

/**
 * Vector stroke payload for a single Riddle Diary memory entry.
 * Cascade-deleted automatically when its index row in [RiddleMemoryEntity] is pruned or cleared.
 */
@Entity(
    tableName = "riddle_memory_strokes",
    foreignKeys = [
        ForeignKey(
            entity = RiddleMemoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["memoryId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class RiddleMemoryStrokePayloadEntity(
    @PrimaryKey val memoryId: String,
    val strokesJson: String,
)
