package com.neonboox.ink.data

import android.util.Log
import androidx.room.withTransaction
import com.neonboox.ink.ink.ToolMode
import com.neonboox.ink.ink.VectorStroke
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

enum class SaveState {
    SAVED,
    SAVING,
    FAILED
}

class InkRepository(private val db: InkDatabase) {
    private val _saveState = MutableStateFlow(SaveState.SAVED)
    val saveState: StateFlow<SaveState> = _saveState

    fun observeNotebooks(): Flow<List<NotebookEntity>> = db.notebookDao().observeAll()
    fun observePages(notebookId: String): Flow<List<PageEntity>> = db.pageDao().observePages(notebookId)
    fun observeBookmarkedPages(): Flow<List<PageEntity>> = db.pageDao().observeBookmarked()
    fun observeBlocks(pageId: String): Flow<List<ContentBlockEntity>> = db.contentBlockDao().observeForPage(pageId)
    fun observeMemories(): Flow<List<InkwellMemoryEntity>> = db.inkwellMemoryDao().observeAll()
    fun observeReminders(): Flow<List<ReminderEntity>> = db.reminderDao().observeAll()
    fun observeAgentTasks(): Flow<List<AgentTaskEntity>> = db.agentTaskDao().observeRecent()

    suspend fun ensureDefaultNotebooks(): Map<NotebookKind, Pair<NotebookEntity, PageEntity>> {
        val result = LinkedHashMap<NotebookKind, Pair<NotebookEntity, PageEntity>>()
        val defaults = listOf(
            Triple(NotebookKind.NOTEBOOK, "notebook-default", "Notebook"),
            Triple(NotebookKind.INKWELL, "inkwell-default", "The Inkwell"),
            Triple(NotebookKind.SKETCHBOOK, "sketchbook-default", "Sketchbook"),
        )
        db.withTransaction {
            for ((kind, defaultId, defaultTitle) in defaults) {
                val nb = db.notebookDao().getFirstByKind(kind.name) ?: NotebookEntity(
                    id = defaultId,
                    title = defaultTitle,
                    kind = kind.name
                ).also { db.notebookDao().upsert(it) }

                val pages = db.pageDao().getPages(nb.id)
                val firstPage = pages.firstOrNull() ?: PageEntity(
                    id = "${nb.id}-p1",
                    notebookId = nb.id,
                    pageNumber = 1,
                    title = if (kind == NotebookKind.INKWELL) "Entry 1" else "Page 1"
                ).also { db.pageDao().upsert(it) }

                result[kind] = nb to firstPage
            }
        }
        return result
    }

    suspend fun createNotebook(title: String, kind: NotebookKind): Pair<NotebookEntity, PageEntity> {
        val nb = NotebookEntity(id = UUID.randomUUID().toString(), title = title, kind = kind.name)
        val page = PageEntity(id = UUID.randomUUID().toString(), notebookId = nb.id, pageNumber = 1, title = "Page 1")
        db.withTransaction {
            db.notebookDao().upsert(nb)
            db.pageDao().upsert(page)
        }
        return nb to page
    }

    suspend fun createPage(notebookId: String): PageEntity {
        val existing = db.pageDao().getPages(notebookId)
        val nextNum = (existing.maxOfOrNull { it.pageNumber } ?: 0) + 1
        val page = PageEntity(
            id = UUID.randomUUID().toString(),
            notebookId = notebookId,
            pageNumber = nextNum,
            title = "Page $nextNum"
        )
        db.pageDao().upsert(page)
        return page
    }

    suspend fun getNotebooks(): List<NotebookEntity> = db.notebookDao().getAll()
    suspend fun getPages(notebookId: String): List<PageEntity> = db.pageDao().getPages(notebookId)
    suspend fun getPageCountsByNotebook(): Map<String, Int> =
        db.pageDao().getPageCountsByNotebook().associate { it.notebookId to it.pageCount }
    suspend fun getPage(pageId: String): PageEntity? = db.pageDao().getById(pageId)
    suspend fun searchPages(query: String): List<PageEntity> = db.pageDao().searchPages(query)

    /**
     * Loads a page's strokes. Decoding runs off the main thread, and a stroke whose stored points
     * cannot be read is skipped (and logged) instead of crashing the page open.
     */
    suspend fun loadStrokes(pageId: String): List<VectorStroke> {
        val entities = db.strokeDao().getForPage(pageId)
        return withContext(Dispatchers.Default) {
            entities.mapNotNull { entity ->
                runCatching {
                    VectorStroke(
                        id = entity.id,
                        pageId = entity.pageId,
                        points = VectorStroke.pointsFromJson(entity.pointsJson),
                        strokeWidth = entity.strokeWidth,
                        color = entity.color,
                        tool = runCatching { ToolMode.valueOf(entity.tool) }.getOrDefault(ToolMode.PEN),
                        createdAt = entity.createdAt,
                        layer = entity.layer
                    )
                }.onFailure { Log.e("InkRepository", "Skipping unreadable stroke ${entity.id} on page $pageId", it) }
                    .getOrNull()
            }
        }
    }

    suspend fun saveStrokes(strokes: List<VectorStroke>) {
        _saveState.value = SaveState.SAVING
        runCatching {
            withContext(Dispatchers.IO) {
                db.strokeDao().insertAll(strokes.map { stroke ->
                    StrokeEntity(
                        id = stroke.id,
                        pageId = stroke.pageId,
                        pointsJson = stroke.toPointsJson(),
                        strokeWidth = stroke.strokeWidth,
                        color = stroke.color,
                        tool = stroke.tool.name,
                        layer = stroke.layer,
                        createdAt = stroke.createdAt
                    )
                })
            }
        }.onSuccess {
            _saveState.value = SaveState.SAVED
        }.onFailure {
            _saveState.value = SaveState.FAILED
        }
    }

    suspend fun deleteStrokes(ids: List<String>) {
        if (ids.isEmpty()) return
        _saveState.value = SaveState.SAVING
        runCatching {
            db.strokeDao().deleteByIds(ids)
        }.onSuccess {
            _saveState.value = SaveState.SAVED
        }.onFailure {
            _saveState.value = SaveState.FAILED
        }
    }

    suspend fun renamePage(pageId: String, title: String): Boolean =
        db.pageDao().rename(pageId, title, System.currentTimeMillis()) == 1

    suspend fun setPageBookmarked(pageId: String, bookmarked: Boolean) =
        db.pageDao().setBookmarked(pageId, bookmarked, System.currentTimeMillis())

    suspend fun setPagePrivate(pageId: String, privatePage: Boolean) =
        db.pageDao().setPrivate(pageId, privatePage, System.currentTimeMillis())

    suspend fun appendPublicTranscript(pageId: String, text: String) =
        db.pageDao().appendPublicTranscript(pageId, text, System.currentTimeMillis())

    suspend fun getNotebook(notebookId: String): NotebookEntity? = db.notebookDao().getById(notebookId)

    suspend fun upsertBlock(block: ContentBlockEntity) {
        _saveState.value = SaveState.SAVING
        runCatching {
            db.contentBlockDao().upsert(block)
        }.onSuccess {
            _saveState.value = SaveState.SAVED
        }.onFailure {
            _saveState.value = SaveState.FAILED
        }
    }

    suspend fun deleteBlock(id: String) = db.contentBlockDao().deleteById(id)
    suspend fun getBlocks(pageId: String): List<ContentBlockEntity> = db.contentBlockDao().getForPage(pageId)

    // Inkwell memories
    suspend fun getRecallCandidates(notebookId: String, allowCrossNotebook: Boolean): List<InkwellMemoryEntity> =
        db.inkwellMemoryDao().getRecallCandidates(notebookId, allowCrossNotebook)

    suspend fun updateMemory(memory: InkwellMemoryEntity) = db.inkwellMemoryDao().update(memory)
    suspend fun upsertMemory(memory: InkwellMemoryEntity) = db.inkwellMemoryDao().upsert(memory)
    suspend fun deleteMemory(id: String) = db.inkwellMemoryDao().deleteById(id)
    suspend fun forgetPageMemories(pageId: String) = db.inkwellMemoryDao().deleteForPage(pageId)

    // Reminders
    suspend fun upsertReminder(reminder: ReminderEntity) = db.reminderDao().upsert(reminder)
    suspend fun deleteReminder(id: String) = db.reminderDao().deleteById(id)
    suspend fun getReminder(id: String): ReminderEntity? = db.reminderDao().getById(id)

    // Agent tasks
    suspend fun upsertTask(task: AgentTaskEntity) = db.agentTaskDao().upsert(task)
    suspend fun saveCompletedReply(task: AgentTaskEntity, reply: ContentBlockEntity?) = db.withTransaction {
        if (reply != null) db.contentBlockDao().upsert(reply)
        db.agentTaskDao().upsert(task)
    }

    suspend fun getTask(taskId: String): AgentTaskEntity? = db.agentTaskDao().getById(taskId)
}
