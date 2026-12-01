package com.neonboox.ink.riddle

import android.content.Context
import androidx.room.withTransaction
import com.neonboox.ink.data.InkDatabase
import com.neonboox.ink.data.RiddleMemoryDao
import com.neonboox.ink.data.RiddleMemoryEntity
import com.neonboox.ink.data.RiddleMemoryStrokePayloadEntity
import com.neonboox.ink.ink.ToolMode
import com.neonboox.ink.ink.VectorStroke
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

data class RiddleMemoryEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestampMs: Long = System.currentTimeMillis(),
    val dateLabel: String = formatDiaryDate(timestampMs),
    val transcript: String,
    val reply: String,
    val strokes: List<VectorStroke>,
    val canvasWidth: Int = 0,
    val canvasHeight: Int = 0,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("timestampMs", timestampMs)
        put("dateLabel", dateLabel)
        put("transcript", transcript)
        put("reply", reply)
        put("canvasWidth", canvasWidth)
        put("canvasHeight", canvasHeight)
        put("strokes", strokesToJsonArray(strokes))
    }

    fun toIndexEntity(): RiddleMemoryEntity = RiddleMemoryEntity(
        id = id,
        timestampMs = timestampMs,
        dateLabel = dateLabel,
        transcript = transcript,
        reply = reply,
        canvasWidth = canvasWidth,
        canvasHeight = canvasHeight,
    )

    companion object {
        fun formatDiaryDate(timestampMs: Long): String {
            val fmt = SimpleDateFormat("EEEE, d MMMM yyyy · h:mm a", Locale.getDefault())
            return fmt.format(Date(timestampMs))
        }

        fun strokesToJsonArray(strokes: List<VectorStroke>): JSONArray = JSONArray().apply {
            for (s in strokes) {
                put(JSONObject().apply {
                    put("id", s.id)
                    put("strokeWidth", s.strokeWidth.toDouble())
                    put("color", s.color)
                    put("tool", s.tool.name)
                    put("points", s.toPointsJson())
                })
            }
        }

        fun strokesToJson(strokes: List<VectorStroke>): String = strokesToJsonArray(strokes).toString()

        fun strokesFromJsonArray(strokesArr: JSONArray): List<VectorStroke> {
            val strokes = ArrayList<VectorStroke>(strokesArr.length())
            for (i in 0 until strokesArr.length()) {
                val sObj = strokesArr.optJSONObject(i) ?: continue
                strokes.add(
                    VectorStroke(
                        id = sObj.optString("id", UUID.randomUUID().toString()),
                        pageId = "riddle-memory",
                        points = VectorStroke.pointsFromJson(sObj.optString("points", "[]")),
                        strokeWidth = sObj.optDouble("strokeWidth", 3.2).toFloat(),
                        color = sObj.optInt("color", 0xFF181818.toInt()),
                        tool = runCatching { ToolMode.valueOf(sObj.optString("tool", "PEN")) }.getOrDefault(ToolMode.PEN),
                    )
                )
            }
            return strokes
        }

        fun strokesFromJson(json: String): List<VectorStroke> {
            if (json.isBlank() || json == "[]") return emptyList()
            return runCatching { strokesFromJsonArray(JSONArray(json)) }.getOrDefault(emptyList())
        }

        fun fromIndexEntity(entity: RiddleMemoryEntity, strokes: List<VectorStroke> = emptyList()): RiddleMemoryEntry =
            RiddleMemoryEntry(
                id = entity.id,
                timestampMs = entity.timestampMs,
                dateLabel = entity.dateLabel,
                transcript = entity.transcript,
                reply = entity.reply,
                strokes = strokes,
                canvasWidth = entity.canvasWidth,
                canvasHeight = entity.canvasHeight,
            )

        fun fromJson(obj: JSONObject): RiddleMemoryEntry {
            val strokesArr = obj.optJSONArray("strokes") ?: JSONArray()
            val ts = obj.optLong("timestampMs", System.currentTimeMillis())
            return RiddleMemoryEntry(
                id = obj.optString("id", UUID.randomUUID().toString()),
                timestampMs = ts,
                dateLabel = obj.optString("dateLabel", formatDiaryDate(ts)),
                transcript = obj.optString("transcript", ""),
                reply = obj.optString("reply", ""),
                strokes = strokesFromJsonArray(strokesArr),
                canvasWidth = obj.optInt("canvasWidth", 0),
                canvasHeight = obj.optInt("canvasHeight", 0),
            )
        }
    }
}

sealed interface RiddleIntent {
    data object HelpGuide : RiddleIntent
    data object ListMemories : RiddleIntent
    data class RecallPage(val query: String) : RiddleIntent
    data object NormalEntry : RiddleIntent
}

object RiddleIntentDetector {
    // Commands must start the page (after an optional "dear diary," or "please") and be short,
    // so ordinary sentences such as "I could not find the page in my book" stay diary entries.
    private const val LEAD = """(?i)^\s*(?:(?:dear\s+)?diary|please)?[\s,]*"""
    private const val MAX_COMMAND_WORDS = 12

    private val recallPatterns = listOf(
        Regex(LEAD + """show\s+me\s+(?:what\s+i\s+wrote|the\s+page|my\s+page|my\s+entry)\s*(?:about|on|from)?\s*(.+)"""),
        Regex(LEAD + """find\s+(?:what\s+i\s+wrote|the\s+page|my\s+entry)\s+(?:about|on|from)\s+(.+)"""),
        Regex(LEAD + """conjure\s+(?:the\s+page\s+(?:about|on|from)?|about|on|from)\s*(.+)"""),
        Regex(LEAD + """remember\s+the\s+page\s+(?:about|on|from)\s+(.+)"""),
    )

    private val listMemoryPatterns = listOf(
        Regex(LEAD + """what\s+do\s+you\s+remember\b"""),
        Regex(LEAD + """what\s+pages\s+do\s+you\s+remember\b"""),
        Regex(LEAD + """list\s+(?:your\s+)?memories\b"""),
    )

    fun detect(transcript: String, strokes: List<VectorStroke>): RiddleIntent {
        val clean = transcript.trim()
        if (clean == "?" || clean == "¿" || isLargeQuestionMarkGesture(clean, strokes)) {
            return RiddleIntent.HelpGuide
        }
        if (clean.split(Regex("\\s+")).size > MAX_COMMAND_WORDS) return RiddleIntent.NormalEntry
        for (pat in listMemoryPatterns) {
            if (pat.containsMatchIn(clean)) return RiddleIntent.ListMemories
        }
        for (pat in recallPatterns) {
            val match = pat.find(clean)
            if (match != null) {
                val query = match.groupValues.getOrNull(1)?.trim()?.trimEnd('?', '.', '!') ?: ""
                if (query.isNotBlank()) return RiddleIntent.RecallPage(query)
            }
        }
        return RiddleIntent.NormalEntry
    }

    private fun isLargeQuestionMarkGesture(cleanTranscript: String, strokes: List<VectorStroke>): Boolean {
        if (strokes.isEmpty() || strokes.size > 3) return false
        if (cleanTranscript.length > 2) return false
        if (cleanTranscript.contains("?")) {
            val bounds = strokes.first().bounds()
            return bounds.height() >= 80f
        }
        return false
    }
}

/**
 * Persistence backend for The Diary (Riddle mode) memories.
 * Separates lightweight index queries from vector stroke payload reads.
 */
interface RiddleMemoryBackend {
    fun ensureMigrated() {}
    fun loadAllIndex(): List<RiddleMemoryEntity>
    fun loadRecentIndex(limit: Int): List<RiddleMemoryEntity>
    fun loadStrokePayload(memoryId: String): List<VectorStroke>
    fun loadAllWithStrokes(): List<RiddleMemoryEntry>
    fun save(entry: RiddleMemoryEntry, maxMemories: Int)
    fun count(): Int
    fun clearAll()
}

/**
 * Room SQLite backend storing lightweight index metadata in `riddle_memories`
 * and vector stroke JSON payloads separately in `riddle_memory_strokes`.
 * Automatically migrates any legacy `memories.json` file once on first access.
 */
class RoomRiddleMemoryBackend(
    private val dao: RiddleMemoryDao,
    private val runInTransaction: suspend (suspend () -> Unit) -> Unit,
    private val legacyFile: File? = null,
) : RiddleMemoryBackend {

    constructor(db: InkDatabase, legacyFile: File? = null) : this(
        dao = db.riddleMemoryDao(),
        runInTransaction = { block -> db.withTransaction { block() } },
        legacyFile = legacyFile,
    )

    private val migrationChecked = AtomicBoolean(false)

    override fun ensureMigrated() {
        ensureLegacyMigrated()
    }

    private fun ensureLegacyMigrated() {
        if (migrationChecked.get()) return
        synchronized(this) {
            if (migrationChecked.get()) return
            val file = legacyFile
            if (file != null && file.exists() && file.isFile) {
                val legacyEntries = runCatching {
                    val arr = JSONArray(file.readText())
                    val out = ArrayList<RiddleMemoryEntry>(arr.length())
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { out.add(RiddleMemoryEntry.fromJson(it)) }
                    }
                    out
                }.getOrNull()

                if (legacyEntries != null) {
                    val migrated = runCatching {
                        runBlocking(Dispatchers.IO) {
                            runInTransaction {
                                for (entry in legacyEntries.takeLast(RiddleMemoryStore.MAX_MEMORIES)) {
                                    dao.insertMissingIndex(entry.toIndexEntity())
                                    dao.insertMissingStrokePayload(
                                        RiddleMemoryStrokePayloadEntity(
                                            memoryId = entry.id,
                                            strokesJson = RiddleMemoryEntry.strokesToJson(entry.strokes),
                                        )
                                    )
                                }
                                dao.pruneOldest(RiddleMemoryStore.MAX_MEMORIES)
                            }
                        }
                    }.isSuccess

                    if (migrated) {
                        val archived = File(file.parentFile, "${file.name}.migrated")
                        if (!file.renameTo(archived)) {
                            file.delete()
                        }
                    }
                }
            }
            migrationChecked.set(true)
        }
    }

    override fun loadAllIndex(): List<RiddleMemoryEntity> {
        ensureLegacyMigrated()
        return runBlocking(Dispatchers.IO) { dao.getAllIndex() }
    }

    override fun loadRecentIndex(limit: Int): List<RiddleMemoryEntity> {
        ensureLegacyMigrated()
        return runBlocking(Dispatchers.IO) { dao.getRecentIndex(limit).reversed() }
    }

    override fun loadStrokePayload(memoryId: String): List<VectorStroke> {
        ensureLegacyMigrated()
        val payload = runBlocking(Dispatchers.IO) { dao.getStrokePayload(memoryId) } ?: return emptyList()
        return RiddleMemoryEntry.strokesFromJson(payload.strokesJson)
    }

    override fun loadAllWithStrokes(): List<RiddleMemoryEntry> {
        ensureLegacyMigrated()
        return runBlocking(Dispatchers.IO) {
            val indexRows = dao.getAllIndex()
            val payloadMap = dao.getAllStrokePayloads().associateBy { it.memoryId }
            indexRows.map { row ->
                val strokes = payloadMap[row.id]?.let { RiddleMemoryEntry.strokesFromJson(it.strokesJson) } ?: emptyList()
                RiddleMemoryEntry.fromIndexEntity(row, strokes)
            }
        }
    }

    override fun save(entry: RiddleMemoryEntry, maxMemories: Int) {
        ensureLegacyMigrated()
        runBlocking(Dispatchers.IO) {
            runInTransaction {
                dao.upsertIndex(entry.toIndexEntity())
                dao.upsertStrokePayload(
                    RiddleMemoryStrokePayloadEntity(
                        memoryId = entry.id,
                        strokesJson = RiddleMemoryEntry.strokesToJson(entry.strokes),
                    )
                )
                dao.pruneOldest(maxMemories)
            }
        }
    }

    override fun count(): Int {
        ensureLegacyMigrated()
        return runBlocking(Dispatchers.IO) { dao.count() }
    }

    override fun clearAll() {
        ensureLegacyMigrated()
        runBlocking(Dispatchers.IO) { dao.clearAll() }
        legacyFile?.let { if (it.exists()) it.delete() }
    }
}

/**
 * Legacy single-file JSON backend retained for pure-JVM unit tests without Android SQLite.
 */
class FileRiddleMemoryBackend(private val storageFile: File) : RiddleMemoryBackend {
    @Synchronized
    override fun loadAllWithStrokes(): List<RiddleMemoryEntry> {
        if (!storageFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(storageFile.readText())
            val out = ArrayList<RiddleMemoryEntry>(arr.length())
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { out.add(RiddleMemoryEntry.fromJson(it)) }
            }
            out
        }.getOrDefault(emptyList())
    }

    @Synchronized
    override fun loadAllIndex(): List<RiddleMemoryEntity> =
        loadAllWithStrokes().map { it.toIndexEntity() }

    @Synchronized
    override fun loadRecentIndex(limit: Int): List<RiddleMemoryEntity> =
        loadAllWithStrokes().takeLast(limit).map { it.toIndexEntity() }

    @Synchronized
    override fun loadStrokePayload(memoryId: String): List<VectorStroke> =
        loadAllWithStrokes().firstOrNull { it.id == memoryId }?.strokes ?: emptyList()

    @Synchronized
    override fun save(entry: RiddleMemoryEntry, maxMemories: Int) {
        val current = loadAllWithStrokes().toMutableList()
        current.add(entry)
        val trimmed = if (current.size > maxMemories) current.takeLast(maxMemories) else current
        storageFile.parentFile?.mkdirs()
        val arr = JSONArray()
        for (e in trimmed) arr.put(e.toJson())
        val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(storageFile)) {
            storageFile.writeText(arr.toString())
            tmp.delete()
        }
    }

    @Synchronized
    override fun count(): Int = loadAllWithStrokes().size

    @Synchronized
    override fun clearAll() {
        if (storageFile.exists()) storageFile.delete()
    }
}

/**
 * Memory store for The Diary (up to 400 remembered pages).
 * Backed by Room SQLite (with index table separate from vector stroke payloads)
 * when constructed with a Context or InkDatabase, so diary memories are fast,
 * O(1) to append, and automatically included in BackupManager ZIP exports.
 */
class RiddleMemoryStore(private val backend: RiddleMemoryBackend) {

    constructor(context: Context) : this(
        RoomRiddleMemoryBackend(
            db = InkDatabase.getInstance(context),
            legacyFile = File(File(context.filesDir, "riddle-memories"), "memories.json"),
        )
    )

    constructor(db: InkDatabase, legacyFile: File? = null) : this(
        RoomRiddleMemoryBackend(db = db, legacyFile = legacyFile)
    )

    constructor(storageFile: File) : this(FileRiddleMemoryBackend(storageFile))

    companion object {
        const val MAX_MEMORIES = 400
    }

    fun ensureMigrated() {
        backend.ensureMigrated()
    }

    @Synchronized
    fun loadAll(): List<RiddleMemoryEntry> = backend.loadAllWithStrokes()

    @Synchronized
    fun save(entry: RiddleMemoryEntry) {
        backend.save(entry, MAX_MEMORIES)
    }

    /**
     * Returns up to [limit] most recent diary entries in chronological order.
     * Uses only the lightweight index table (no stroke payload deserialization).
     */
    @Synchronized
    fun recent(limit: Int = 8): List<RiddleMemoryEntry> =
        backend.loadRecentIndex(limit).map { RiddleMemoryEntry.fromIndexEntity(it) }

    @Synchronized
    fun count(): Int = backend.count()

    @Synchronized
    fun clearAll() {
        backend.clearAll()
    }

    /**
     * Searches the lightweight index table for the best matching memory, then loads
     * the vector stroke payload ONLY for the single winning entry.
     */
    @Synchronized
    fun searchBestMatch(query: String): RiddleMemoryEntry? {
        val tokens = query.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 2 && it !in STOP_WORDS }
        val entries = backend.loadAllIndex()
        if (entries.isEmpty()) return null

        val winner: RiddleMemoryEntity? = if (tokens.isEmpty()) {
            entries.lastOrNull()
        } else {
            var bestEntry: RiddleMemoryEntity? = null
            var bestScore = 0
            for ((index, entry) in entries.withIndex()) {
                val haystack = "${entry.dateLabel} ${entry.transcript} ${entry.reply}".lowercase()
                var score = 0
                for (tok in tokens) {
                    if (haystack.contains(tok)) {
                        score += if (entry.transcript.lowercase().contains(tok)) 3 else 2
                    }
                }
                // Prefer more recent entries on tie
                if (score > bestScore || (score == bestScore && score > 0 && bestEntry != null)) {
                    bestScore = score
                    bestEntry = entry
                }
                if (score > 0 && score == bestScore && index == entries.lastIndex) {
                    bestEntry = entry
                }
            }
            bestEntry
        }

        if (winner == null) return null
        val strokes = backend.loadStrokePayload(winner.id)
        return RiddleMemoryEntry.fromIndexEntity(winner, strokes)
    }

    fun formatMemoryIndex(limit: Int = 8): String {
        val recentRows = backend.loadRecentIndex(limit).reversed()
        if (recentRows.isEmpty()) {
            return "The pages are still blank. Write to me, and I shall remember."
        }
        val lines = ArrayList<String>(recentRows.size + 1)
        lines.add("I remember these moments:")
        for (entry in recentRows) {
            val shortDate = SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(entry.timestampMs))
            val snippet = entry.transcript.ifBlank { entry.reply }
                .replace('\n', ' ')
                .trim()
                .take(54)
            lines.add("$shortDate — $snippet")
        }
        return lines.joinToString("\n")
    }

    private val STOP_WORDS = setOf(
        "the", "and", "for", "that", "this", "with", "about", "what", "wrote",
        "page", "from", "into", "your", "have", "show", "find", "me", "my", "on"
    )
}
