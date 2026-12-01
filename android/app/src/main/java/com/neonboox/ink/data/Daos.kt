package com.neonboox.ink.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface NotebookDao {
    @Query("SELECT * FROM notebooks ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<NotebookEntity>>

    @Query("SELECT * FROM notebooks ORDER BY updatedAt DESC")
    suspend fun getAll(): List<NotebookEntity>

    @Query("SELECT * FROM notebooks WHERE kind = :kind ORDER BY updatedAt DESC LIMIT 1")
    suspend fun getFirstByKind(kind: String): NotebookEntity?

    @Query("SELECT * FROM notebooks WHERE id = :id")
    suspend fun getById(id: String): NotebookEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(notebook: NotebookEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissing(notebook: NotebookEntity)
}

data class NotebookPageCount(
    val notebookId: String,
    val pageCount: Int,
)

@Dao
interface PageDao {
    @Query("SELECT notebookId, COUNT(*) AS pageCount FROM pages GROUP BY notebookId")
    suspend fun getPageCountsByNotebook(): List<NotebookPageCount>

    @Query("SELECT * FROM pages WHERE notebookId = :notebookId ORDER BY pageNumber ASC")
    fun observePages(notebookId: String): Flow<List<PageEntity>>

    @Query("SELECT * FROM pages WHERE notebookId = :notebookId ORDER BY pageNumber ASC")
    suspend fun getPages(notebookId: String): List<PageEntity>

    @Query("SELECT * FROM pages ORDER BY updatedAt DESC")
    suspend fun getAllPages(): List<PageEntity>

    @Query("SELECT * FROM pages WHERE id = :pageId")
    suspend fun getById(pageId: String): PageEntity?

    @Query("SELECT * FROM pages WHERE isBookmarked = 1 ORDER BY updatedAt DESC")
    fun observeBookmarked(): Flow<List<PageEntity>>

    @Query(
        """
        SELECT DISTINCT p.* FROM pages p
        LEFT JOIN content_blocks b ON b.pageId = p.id
        WHERE instr(lower(p.title), lower(:query)) > 0
           OR instr(lower(p.recognizedTranscript), lower(:query)) > 0
           OR instr(lower(b.textContent), lower(:query)) > 0
        ORDER BY p.updatedAt DESC
        """
    )
    suspend fun searchPages(query: String): List<PageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(page: PageEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissing(page: PageEntity)

    @Query("UPDATE pages SET title = :title, updatedAt = :now WHERE id = :id")
    suspend fun rename(id: String, title: String, now: Long): Int

    @Query("UPDATE pages SET isBookmarked = :bookmarked, updatedAt = :now WHERE id = :id")
    suspend fun setBookmarked(id: String, bookmarked: Boolean, now: Long)

    @Query("UPDATE pages SET isPrivate = :privatePage, updatedAt = :now WHERE id = :id")
    suspend fun setPrivate(id: String, privatePage: Boolean, now: Long)

    @Query("""
        UPDATE pages SET recognizedTranscript =
            CASE WHEN recognizedTranscript = '' THEN :text ELSE recognizedTranscript || char(10) || :text END,
            updatedAt = :now WHERE id = :id AND isPrivate = 0
    """)
    suspend fun appendPublicTranscript(id: String, text: String, now: Long)
}

@Dao
interface StrokeDao {
    @Query("SELECT * FROM strokes WHERE pageId = :pageId ORDER BY createdAt ASC")
    suspend fun getForPage(pageId: String): List<StrokeEntity>

    @Query("SELECT * FROM strokes ORDER BY createdAt ASC")
    suspend fun getAll(): List<StrokeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(stroke: StrokeEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(strokes: List<StrokeEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissing(strokes: List<StrokeEntity>)

    @Query("DELETE FROM strokes WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)
}

@Dao
interface ContentBlockDao {
    @Query("SELECT * FROM content_blocks WHERE pageId = :pageId ORDER BY createdAt ASC")
    fun observeForPage(pageId: String): Flow<List<ContentBlockEntity>>

    @Query("SELECT * FROM content_blocks WHERE pageId = :pageId ORDER BY createdAt ASC")
    suspend fun getForPage(pageId: String): List<ContentBlockEntity>

    @Query("SELECT * FROM content_blocks ORDER BY createdAt ASC")
    suspend fun getAll(): List<ContentBlockEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(block: ContentBlockEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissing(block: ContentBlockEntity): Long

    @Query("DELETE FROM content_blocks WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface InkwellMemoryDao {
    @Query("SELECT * FROM inkwell_memories ORDER BY pinned DESC, updatedAt DESC")
    fun observeAll(): Flow<List<InkwellMemoryEntity>>

    @Query("SELECT * FROM inkwell_memories ORDER BY pinned DESC, updatedAt DESC")
    suspend fun getAll(): List<InkwellMemoryEntity>

    @Query("""
        SELECT m.* FROM inkwell_memories m
        JOIN pages p ON p.id = m.sourcePageId AND p.notebookId = m.sourceNotebookId
        WHERE p.isPrivate = 0 AND (p.notebookId = :notebookId OR :allowCrossNotebook)
        ORDER BY m.pinned DESC, m.updatedAt DESC
    """)
    suspend fun getRecallCandidates(notebookId: String, allowCrossNotebook: Boolean): List<InkwellMemoryEntity>

    @Update
    suspend fun update(memory: InkwellMemoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(memory: InkwellMemoryEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissing(memory: InkwellMemoryEntity)

    @Query("DELETE FROM inkwell_memories WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM inkwell_memories WHERE sourcePageId = :pageId")
    suspend fun deleteForPage(pageId: String)
}

@Dao
interface ReminderDao {
    @Query("SELECT * FROM reminders ORDER BY completed ASC, triggerAtEpochMs ASC")
    fun observeAll(): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders WHERE completed = 0 ORDER BY triggerAtEpochMs ASC")
    suspend fun getActive(): List<ReminderEntity>

    @Query("SELECT * FROM reminders")
    suspend fun getAll(): List<ReminderEntity>

    @Query("SELECT * FROM reminders WHERE id = :id")
    suspend fun getById(id: String): ReminderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(reminder: ReminderEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissing(reminder: ReminderEntity)

    @Query("DELETE FROM reminders WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface AgentTaskDao {
    @Query("SELECT * FROM agent_tasks ORDER BY updatedAt DESC LIMIT 50")
    fun observeRecent(): Flow<List<AgentTaskEntity>>

    @Query("SELECT * FROM agent_tasks WHERE taskId = :taskId")
    suspend fun getById(taskId: String): AgentTaskEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: AgentTaskEntity)
}

@Dao
interface RiddleMemoryDao {
    @Query("SELECT * FROM riddle_memories ORDER BY timestampMs ASC")
    suspend fun getAllIndex(): List<RiddleMemoryEntity>

    @Query("SELECT * FROM riddle_memories ORDER BY timestampMs DESC LIMIT :limit")
    suspend fun getRecentIndex(limit: Int): List<RiddleMemoryEntity>

    @Query("SELECT COUNT(*) FROM riddle_memories")
    suspend fun count(): Int

    @Query("SELECT * FROM riddle_memory_strokes WHERE memoryId = :memoryId")
    suspend fun getStrokePayload(memoryId: String): RiddleMemoryStrokePayloadEntity?

    @Query("SELECT * FROM riddle_memory_strokes")
    suspend fun getAllStrokePayloads(): List<RiddleMemoryStrokePayloadEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertIndex(entry: RiddleMemoryEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissingIndex(entry: RiddleMemoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStrokePayload(payload: RiddleMemoryStrokePayloadEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissingStrokePayload(payload: RiddleMemoryStrokePayloadEntity)

    @Query("DELETE FROM riddle_memories WHERE id NOT IN (SELECT id FROM riddle_memories ORDER BY timestampMs DESC, id DESC LIMIT :maxCount)")
    suspend fun pruneOldest(maxCount: Int)

    @Query("DELETE FROM riddle_memories")
    suspend fun clearAll()
}
