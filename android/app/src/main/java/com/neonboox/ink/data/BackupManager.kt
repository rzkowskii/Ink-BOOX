package com.neonboox.ink.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.room.withTransaction
import com.neonboox.ink.ink.VectorStroke
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Full notebook backup & restore (ZIP archive with machine-readable JSON + human-readable Markdown + managed assets).
 * Credentials are stored separately in EncryptedSharedPreferences and are NEVER included in notebook backups.
 */
class BackupManager(private val context: Context, private val db: InkDatabase) {

    /** [missingAssets]: attachments whose files were gone from the tablet and were left out. */
    data class ExportResult(val pageCount: Int, val strokeCount: Int, val missingAssets: Int = 0)
    data class RestoreResult(val pageCount: Int, val firstPage: PageEntity?)

    // Everything except stroke data, read in one transaction so parents and children match.
    private data class Snapshot(
        val notebooks: List<NotebookEntity>,
        val pages: List<PageEntity>,
        val blocks: List<ContentBlockEntity>,
        val memories: List<InkwellMemoryEntity>,
        val reminders: List<ReminderEntity>,
        val riddleMemories: List<RiddleMemoryEntity>,
    )

    fun suggestedFilename(): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return "ink-backup-$stamp.zip"
    }

    /**
     * Writes a full backup to [destination]. Strokes are streamed page by page, so the notebook is
     * never held in memory at once, and the archive is built in a temporary file and only copied to
     * the destination once complete: a failure never leaves a truncated file that looks like a backup.
     * The archive format (schemaVersion 2) is unchanged.
     */
    suspend fun exportFullBackup(destination: Uri): ExportResult = withContext(Dispatchers.IO) {
        // Ensure any legacy filesDir/riddle-memories/memories.json entries are migrated into Room before export
        com.neonboox.ink.riddle.RiddleMemoryStore(context).ensureMigrated()
        val snap = db.withTransaction {
            Snapshot(
                db.notebookDao().getAll(),
                db.pageDao().getAllPages(),
                db.contentBlockDao().getAll(),
                db.inkwellMemoryDao().getAll(),
                db.reminderDao().getAll(),
                db.riddleMemoryDao().getAllIndex(),
            )
        }
        // Never write a child whose parent is not in the archive: restore would reject the whole file.
        val notebookIds = snap.notebooks.mapTo(HashSet()) { it.id }
        val pages = snap.pages.filter { it.notebookId in notebookIds }
        val pageIds = pages.mapTo(HashSet()) { it.id }
        val blocks = snap.blocks.filter { it.pageId in pageIds }
        val referencedAssets = blocks.mapNotNull { it.assetPath }.distinct()
        val presentAssets = referencedAssets
            .filter { isAssetPath(it) && File(context.filesDir, it).isFile }
            .toSet()

        val temp = File(context.cacheDir, "ink-export-${UUID.randomUUID()}.tmp")
        try {
            val strokeCount = writeArchive(temp, snap.copy(pages = pages, blocks = blocks), presentAssets)
            publish(temp, destination)
            ExportResult(pages.size, strokeCount, referencedAssets.size - presentAssets.size)
        } catch (t: Throwable) {
            discardFailedDestination(destination)
            throw t
        } finally {
            temp.delete()
        }
    }

    /** Builds the whole archive in [target]; returns the number of strokes written. */
    private suspend fun writeArchive(target: File, snap: Snapshot, presentAssets: Set<String>): Int {
        var strokeCount = 0
        ZipOutputStream(BufferedOutputStream(FileOutputStream(target))).use { zos ->
            zos.putNextEntry(ZipEntry("ink-data.json"))
            // Not closed: closing the writer would close the ZIP stream. Flushed before closeEntry.
            val w = BufferedWriter(OutputStreamWriter(zos, Charsets.UTF_8))
            w.write("{\"schemaVersion\":2,\"exportedAt\":${System.currentTimeMillis()}")
            writeArray(w, "notebooks", snap.notebooks) { n ->
                JSONObject().apply {
                    put("id", n.id); put("title", n.title); put("kind", n.kind)
                    put("allowCrossNotebookRecall", n.allowCrossNotebookRecall)
                    put("createdAt", n.createdAt); put("updatedAt", n.updatedAt)
                }
            }
            writeArray(w, "pages", snap.pages) { p ->
                JSONObject().apply {
                    put("id", p.id); put("notebookId", p.notebookId); put("pageNumber", p.pageNumber)
                    put("title", p.title); put("isBookmarked", p.isBookmarked); put("isPrivate", p.isPrivate)
                    put("recognizedTranscript", p.recognizedTranscript)
                    put("createdAt", p.createdAt); put("updatedAt", p.updatedAt)
                }
            }
            // Strokes: one page in memory at a time.
            w.write(",\"strokes\":[")
            for (page in snap.pages) {
                for (s in db.strokeDao().getForPage(page.id)) {
                    if (strokeCount > 0) w.write(",")
                    w.write(
                        JSONObject().apply {
                            put("id", s.id); put("pageId", s.pageId); put("pointsJson", s.pointsJson)
                            put("strokeWidth", s.strokeWidth.toDouble()); put("color", s.color)
                            put("tool", s.tool); put("layer", s.layer); put("createdAt", s.createdAt)
                        }.toString()
                    )
                    strokeCount++
                }
            }
            w.write("]")
            writeArray(w, "contentBlocks", snap.blocks) { b ->
                JSONObject().apply {
                    put("id", b.id); put("pageId", b.pageId); put("blockType", b.blockType)
                    put("textContent", b.textContent)
                    put("assetPath", b.assetPath?.takeIf { it in presentAssets } ?: JSONObject.NULL)
                    put("metadataJson", b.metadataJson); put("anchorY", b.anchorY.toDouble())
                    put("createdAt", b.createdAt)
                }
            }
            writeArray(w, "memories", snap.memories) { m ->
                JSONObject().apply {
                    put("id", m.id); put("summary", m.summary); put("sourceKind", m.sourceKind)
                    put("sourcePageId", m.sourcePageId); put("sourceNotebookId", m.sourceNotebookId)
                    put("pinned", m.pinned); put("createdAt", m.createdAt); put("updatedAt", m.updatedAt)
                }
            }
            writeArray(w, "reminders", snap.reminders) { r ->
                JSONObject().apply {
                    put("id", r.id); put("title", r.title); put("triggerAtEpochMs", r.triggerAtEpochMs)
                    put("zoneId", r.zoneId); put("recurrenceRule", r.recurrenceRule)
                    put("isExact", r.isExact); put("completed", r.completed)
                    put("snoozedUntilMs", r.snoozedUntilMs ?: JSONObject.NULL)
                    put("lastFiredAtMs", r.lastFiredAtMs ?: JSONObject.NULL)
                    put("sourcePageId", r.sourcePageId ?: JSONObject.NULL); put("createdAt", r.createdAt)
                }
            }
            // Diary pages: stroke payloads one row at a time.
            w.write(",\"riddleMemories\":[")
            snap.riddleMemories.forEachIndexed { i, rm ->
                if (i > 0) w.write(",")
                val strokesJson = db.riddleMemoryDao().getStrokePayload(rm.id)?.strokesJson ?: "[]"
                w.write(
                    JSONObject().apply {
                        put("id", rm.id)
                        put("timestampMs", rm.timestampMs)
                        put("dateLabel", rm.dateLabel)
                        put("transcript", rm.transcript)
                        put("reply", rm.reply)
                        put("canvasWidth", rm.canvasWidth)
                        put("canvasHeight", rm.canvasHeight)
                        put("strokesJson", strokesJson)
                    }.toString()
                )
            }
            w.write("]}")
            w.flush()
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("readable-export.md"))
            val markdown = buildHumanReadableMarkdown(snap.notebooks, snap.pages, snap.blocks, snap.memories, snap.reminders, snap.riddleMemories)
            zos.write(markdown.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            for (path in presentAssets) {
                // Open before adding the entry, so a file removed meanwhile cannot leave an empty entry.
                FileInputStream(File(context.filesDir, path)).use { input ->
                    zos.putNextEntry(ZipEntry(path))
                    input.copyTo(zos)
                    zos.closeEntry()
                }
            }
        }
        return strokeCount
    }

    private inline fun <T> writeArray(w: BufferedWriter, name: String, rows: List<T>, toJson: (T) -> JSONObject) {
        w.write(",\"")
        w.write(name)
        w.write("\":[")
        rows.forEachIndexed { i, row ->
            if (i > 0) w.write(",")
            w.write(toJson(row).toString())
        }
        w.write("]")
    }

    /** Copies a finished archive to its destination: rename for local files, a stream copy otherwise. */
    private fun publish(archive: File, destination: Uri) {
        if (destination.scheme == "file") {
            val target = File(requireNotNull(destination.path) { "Invalid backup destination." })
            // Never ends in .zip, so restoring "the latest local backup" can never pick a half-written file.
            val part = File(target.parentFile, target.name + ".part")
            archive.copyTo(part, overwrite = true)
            check(part.renameTo(target)) { "Could not save the backup." }
            return
        }
        val output = context.contentResolver.openOutputStream(destination, "wt")
            ?: error("Could not open the backup destination.")
        output.use { out -> archive.inputStream().use { it.copyTo(out) } }
    }

    /** After a failed export, removes what the destination may hold so no broken backup remains. */
    private fun discardFailedDestination(destination: Uri) {
        if (destination.scheme == "file") {
            destination.path?.let { File("$it.part").delete() }
            return
        }
        runCatching {
            if (DocumentsContract.isDocumentUri(context, destination)) {
                DocumentsContract.deleteDocument(context.contentResolver, destination)
            }
        }
    }

    suspend fun restoreFromBackup(uri: Uri): RestoreResult = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(uri) ?: error("Could not open the backup ZIP.")
        input.use { restore(it) }
    }

    suspend fun restoreLatestLocalBackup(): RestoreResult = withContext(Dispatchers.IO) {
        val latest = File(context.filesDir, "exports").listFiles()
            ?.filter { it.isFile && it.extension == "zip" }
            ?.maxByOrNull { it.lastModified() } ?: error("No local backup ZIP found.")
        latest.inputStream().use { restore(it) }
    }

    private fun isAssetPath(path: String): Boolean =
        path.startsWith("assets/") && path.removePrefix("assets/").let {
            it.isNotBlank() && it != "." && it != ".." && '/' !in it && '\\' !in it
        }

    private suspend fun restore(input: InputStream): RestoreResult {
        val staging = File(context.cacheDir, "ink-restore-${UUID.randomUUID()}")
        check(staging.mkdirs()) { "Could not prepare the backup." }
        val installedAssets = mutableMapOf<String, File>()
        val retainedAssets = mutableSetOf<String>()
        var committed = false
        try {
            var jsonText: String? = null
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    when {
                        entry.name == "ink-data.json" -> {
                            check(jsonText == null) { "Duplicate backup metadata." }
                            jsonText = zip.readBytes().toString(Charsets.UTF_8)
                        }
                        !entry.isDirectory && entry.name.startsWith("assets/") -> {
                            require(isAssetPath(entry.name)) { "Invalid asset path in backup." }
                            val staged = File(staging, File(entry.name).name)
                            check(staged.createNewFile()) { "Duplicate asset in backup." }
                            staged.outputStream().use { zip.copyTo(it) }
                        }
                    }
                    zip.closeEntry()
                }
            }
            val root = JSONObject(jsonText ?: error("Backup archive missing ink-data.json"))
            require(root.optInt("schemaVersion") in 1..2) { "Unsupported Ink backup version." }
            val pages = root.getJSONArray("pages")
            val firstPageId = pages.optJSONObject(0)?.getString("id")
            val assetsDir = File(context.filesDir, "assets")
            fun installAsset(path: String): File = installedAssets.getOrPut(path) {
                require(isAssetPath(path)) { "Invalid asset reference in backup." }
                val staged = File(staging, File(path).name)
                check(staged.isFile) { "Backup is missing an asset." }
                check(assetsDir.isDirectory || assetsDir.mkdirs()) { "Could not create the asset folder." }
                val extension = staged.extension.takeIf { it.length in 1..8 && it.all(Char::isLetterOrDigit) }
                val target = File(assetsDir, "restored-${UUID.randomUUID()}" + (extension?.let { ".$it" } ?: ""))
                try {
                    staged.copyTo(target)
                } catch (error: Exception) {
                    target.delete()
                    throw error
                }
            }
            withContext(NonCancellable) {
                db.withTransaction {
                    val nbs = root.getJSONArray("notebooks")
                    for (i in 0 until nbs.length()) {
                        val o = nbs.getJSONObject(i)
                        db.notebookDao().insertMissing(
                            NotebookEntity(
                                id = o.getString("id"),
                                title = o.getString("title"),
                                kind = o.getString("kind"),
                                allowCrossNotebookRecall = o.optBoolean("allowCrossNotebookRecall", false),
                                createdAt = o.optLong("createdAt"),
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                    }
                    for (i in 0 until pages.length()) {
                        val o = pages.getJSONObject(i)
                        db.pageDao().insertMissing(
                            PageEntity(
                                id = o.getString("id"),
                                notebookId = o.getString("notebookId"),
                                pageNumber = o.getInt("pageNumber"),
                                title = o.optString("title"),
                                isBookmarked = o.optBoolean("isBookmarked"),
                                isPrivate = o.optBoolean("isPrivate"),
                                recognizedTranscript = o.optString("recognizedTranscript"),
                                createdAt = o.optLong("createdAt"),
                                updatedAt = o.optLong("updatedAt")
                            )
                        )
                        if (o.optBoolean("isPrivate")) {
                            db.pageDao().setPrivate(o.getString("id"), true, System.currentTimeMillis())
                        }
                    }
                    val sts = root.optJSONArray("strokes") ?: JSONArray()
                    val strokeList = ArrayList<StrokeEntity>(sts.length())
                    for (i in 0 until sts.length()) {
                        val o = sts.getJSONObject(i)
                        val pointsJson = o.getString("pointsJson")
                        VectorStroke.pointsFromJson(pointsJson)
                        strokeList.add(
                            StrokeEntity(
                                id = o.getString("id"),
                                pageId = o.getString("pageId"),
                                pointsJson = pointsJson,
                                strokeWidth = o.getDouble("strokeWidth").toFloat(),
                                color = o.getInt("color"),
                                tool = o.getString("tool"),
                                layer = o.optString("layer", "user"),
                                createdAt = o.optLong("createdAt")
                            )
                        )
                    }
                    db.strokeDao().insertMissing(strokeList)

                    val blks = root.optJSONArray("contentBlocks") ?: JSONArray()
                    for (i in 0 until blks.length()) {
                        val o = blks.getJSONObject(i)
                        val path = o.optString("assetPath").takeUnless { o.isNull("assetPath") || it.isBlank() }
                        val asset = path?.let(::installAsset)
                        val inserted = db.contentBlockDao().insertMissing(
                            ContentBlockEntity(
                                id = o.getString("id"),
                                pageId = o.getString("pageId"),
                                blockType = o.getString("blockType"),
                                textContent = o.optString("textContent"),
                                assetPath = asset?.let { "assets/${it.name}" },
                                metadataJson = o.optString("metadataJson", "{}"),
                                anchorY = o.optDouble("anchorY", 0.0).toFloat(),
                                createdAt = o.optLong("createdAt")
                            )
                        )
                        if (inserted != -1L && path != null) retainedAssets.add(path)
                    }
                    val mems = root.optJSONArray("memories") ?: JSONArray()
                    for (i in 0 until mems.length()) {
                        val o = mems.getJSONObject(i)
                        db.inkwellMemoryDao().insertMissing(
                            InkwellMemoryEntity(
                                id = o.getString("id"),
                                summary = o.getString("summary"),
                                sourceKind = o.getString("sourceKind"),
                                sourcePageId = o.getString("sourcePageId"),
                                sourceNotebookId = o.getString("sourceNotebookId"),
                                pinned = o.optBoolean("pinned"),
                                createdAt = o.optLong("createdAt"),
                                updatedAt = o.optLong("updatedAt")
                            )
                        )
                    }
                    val rems = root.optJSONArray("reminders") ?: JSONArray()
                    for (i in 0 until rems.length()) {
                        val o = rems.getJSONObject(i)
                        db.reminderDao().insertMissing(
                            ReminderEntity(
                                id = o.getString("id"),
                                title = o.getString("title"),
                                triggerAtEpochMs = o.getLong("triggerAtEpochMs"),
                                zoneId = o.optString("zoneId", "").ifBlank { java.time.ZoneId.systemDefault().id },
                                recurrenceRule = o.optString("recurrenceRule", "NONE"),
                                isExact = o.optBoolean("isExact", true),
                                completed = o.optBoolean("completed", false),
                                snoozedUntilMs = if (o.isNull("snoozedUntilMs")) null else o.getLong("snoozedUntilMs"),
                                sourcePageId = if (o.isNull("sourcePageId")) null else o.optString("sourcePageId"),
                                lastFiredAtMs = if (o.isNull("lastFiredAtMs")) null else o.getLong("lastFiredAtMs"),
                                createdAt = o.optLong("createdAt")
                            )
                        )
                    }
                    val riddleMems = root.optJSONArray("riddleMemories") ?: JSONArray()
                    for (i in 0 until riddleMems.length()) {
                        val o = riddleMems.getJSONObject(i)
                        val id = o.getString("id")
                        db.riddleMemoryDao().insertMissingIndex(
                            RiddleMemoryEntity(
                                id = id,
                                timestampMs = o.optLong("timestampMs", System.currentTimeMillis()),
                                dateLabel = o.optString("dateLabel", ""),
                                transcript = o.optString("transcript", ""),
                                reply = o.optString("reply", ""),
                                canvasWidth = o.optInt("canvasWidth", 0),
                                canvasHeight = o.optInt("canvasHeight", 0),
                            )
                        )
                        val strokesJson = o.optString("strokesJson", "[]")
                        db.riddleMemoryDao().insertMissingStrokePayload(
                            RiddleMemoryStrokePayloadEntity(
                                memoryId = id,
                                strokesJson = strokesJson,
                            )
                        )
                    }
                }
                committed = true
            }
            return RestoreResult(pages.length(), firstPageId?.let { db.pageDao().getById(it) })
        } finally {
            installedAssets.forEach { (path, file) ->
                if (!committed || path !in retainedAssets) file.delete()
            }
            staging.deleteRecursively()
        }
    }

    private fun buildHumanReadableMarkdown(
        notebooks: List<NotebookEntity>,
        pages: List<PageEntity>,
        blocks: List<ContentBlockEntity>,
        memories: List<InkwellMemoryEntity>,
        reminders: List<ReminderEntity>,
        riddleMemories: List<RiddleMemoryEntity> = emptyList(),
    ): String = buildString {
        appendLine("# Ink Notebook Export")
        appendLine()
        for (nb in notebooks) {
            appendLine("## ${nb.title} (${nb.kind})")
            val nbPages = pages.filter { it.notebookId == nb.id }.sortedBy { it.pageNumber }
            for (p in nbPages) {
                appendLine("### ${p.title} (Page ${p.pageNumber})${if (p.isPrivate) " [Private]" else ""}")
                if (p.recognizedTranscript.isNotBlank()) {
                    appendLine("**Handwriting transcript:** ${p.recognizedTranscript}")
                    appendLine()
                }
                blocks.filter { it.pageId == p.id }.forEach { b ->
                    appendLine("- **${b.blockType}**: ${b.textContent}")
                }
                appendLine()
            }
        }
        if (memories.isNotEmpty()) {
            appendLine("## The Inkwell Memories")
            memories.forEach { m ->
                appendLine("- [${m.sourceKind}]${if (m.pinned) " [Pinned]" else ""} ${m.summary} (source page: ${m.sourcePageId})")
            }
            appendLine()
        }
        if (riddleMemories.isNotEmpty()) {
            appendLine("## The Diary Memories")
            riddleMemories.forEach { rm ->
                appendLine("### ${rm.dateLabel}")
                if (rm.transcript.isNotBlank()) {
                    appendLine("**Written:** ${rm.transcript}")
                }
                if (rm.reply.isNotBlank()) {
                    appendLine("**Diary:** ${rm.reply}")
                }
                appendLine()
            }
        }
        if (reminders.isNotEmpty()) {
            appendLine("## Reminders")
            reminders.forEach { r ->
                appendLine("- [${if (r.completed) "x" else " "}] ${r.title} (${r.recurrenceRule}, tz=${r.zoneId})")
            }
        }
    }
}
