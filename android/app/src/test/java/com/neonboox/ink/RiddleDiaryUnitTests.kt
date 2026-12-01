package com.neonboox.ink

import com.neonboox.ink.data.RiddleMemoryDao
import com.neonboox.ink.data.RiddleMemoryEntity
import com.neonboox.ink.data.RiddleMemoryStrokePayloadEntity
import com.neonboox.ink.ink.InkPoint
import com.neonboox.ink.ink.VectorStroke
import com.neonboox.ink.riddle.CachedWordSkeleton
import com.neonboox.ink.riddle.RiddleIntent
import com.neonboox.ink.riddle.RiddleIntentDetector
import com.neonboox.ink.riddle.RiddleMemoryEntry
import com.neonboox.ink.riddle.RiddleMemoryStore
import com.neonboox.ink.riddle.RoomRiddleMemoryBackend
import com.neonboox.ink.riddle.SentenceStreamSplitter
import com.neonboox.ink.riddle.SkeletonTracer
import com.neonboox.ink.riddle.WordSkeletonCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RiddleDiaryUnitTests {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun sentenceStreamSplitter_emitsSentencesIncrementallyAndFlushesTail() {
        val emitted = mutableListOf<String>()
        val splitter = SentenceStreamSplitter(minCharsPerEmit = 10) { emitted.add(it) }

        splitter.append("Hello there, ")
        splitter.append("traveler. The ")
        assertEquals(listOf("Hello there, traveler."), emitted)

        splitter.append("ink remembers everything! What ")
        assertEquals(listOf("Hello there, traveler.", "The ink remembers everything!"), emitted)

        splitter.append("do you seek")
        splitter.flush()
        assertEquals(
            listOf("Hello there, traveler.", "The ink remembers everything!", "What do you seek"),
            emitted
        )
    }

    @Test
    fun skeletonTracer_thinsThickBarAndTracesLeftToRightStroke() {
        val w = 24
        val h = 11
        val grid = BooleanArray(w * h)
        // Draw a 3px-tall horizontal ink bar from x=2..21, y=4..6
        for (y in 4..6) {
            for (x in 2..21) {
                grid[y * w + x] = true
            }
        }

        val thinned = SkeletonTracer.thinZhangSuen(grid, w, h)
        val remainingPixels = thinned.count { it }
        assertTrue("Expected thinned skeleton to have fewer pixels than original 60, got $remainingPixels", remainingPixels in 12..24)

        val strokes = SkeletonTracer.traceStrokes(thinned, w, h, offsetX = 100f, offsetY = 50f, scale = 2f)
        assertEquals(1, strokes.size)
        val pts = strokes.first()
        assertTrue("Traced stroke should span left-to-right", pts.last().x > pts.first().x + 20f)
    }

    @Test
    fun intentDetector_recognizesGuideRecallAndMemoryIndex() {
        val bigQuestionStroke = VectorStroke(
            pageId = "riddle",
            points = listOf(InkPoint(100f, 100f), InkPoint(140f, 240f))
        )
        assertEquals(RiddleIntent.HelpGuide, RiddleIntentDetector.detect("?", listOf(bigQuestionStroke)))
        assertEquals(RiddleIntent.ListMemories, RiddleIntentDetector.detect("What do you remember?", emptyList()))
        assertEquals(
            RiddleIntent.RecallPage("the garden"),
            RiddleIntentDetector.detect("Show me what I wrote about the garden?", emptyList())
        )
        assertEquals(
            RiddleIntent.NormalEntry,
            RiddleIntentDetector.detect("It has been a quiet rainy evening.", emptyList())
        )
        // Ordinary sentences that merely contain command words stay diary entries.
        assertEquals(
            RiddleIntent.NormalEntry,
            RiddleIntentDetector.detect("I could not find the page in my book today", emptyList())
        )
        assertEquals(
            RiddleIntent.NormalEntry,
            RiddleIntentDetector.detect("The magician tried to conjure a rabbit from his hat", emptyList())
        )
        assertEquals(
            RiddleIntent.NormalEntry,
            RiddleIntentDetector.detect("Mum asked me what do you remember about the old house and I could not answer her", emptyList())
        )
        assertEquals(
            RiddleIntent.RecallPage("the garden"),
            RiddleIntentDetector.detect("Dear diary, show me the page about the garden", emptyList())
        )
    }

    @Test
    fun memoryStore_persistsStrokesSearchesAndFormatsIndex() {
        val storeFile = tempFolder.newFile("riddle_memories.json")
        storeFile.delete()
        val store = RiddleMemoryStore(storeFile)

        val gardenStroke = VectorStroke(
            pageId = "riddle-live",
            points = listOf(InkPoint(12f, 34f, 0.8f, 100L), InkPoint(56f, 78f, 0.9f, 120L))
        )
        store.save(
            RiddleMemoryEntry(
                transcript = "We planted rosemary in the garden today",
                reply = "Rosemary keeps its fragrance long after the rain.",
                strokes = listOf(gardenStroke),
                canvasWidth = 1200,
                canvasHeight = 1600
            )
        )
        store.save(
            RiddleMemoryEntry(
                transcript = "Finished reading a chapter on quantum optics",
                reply = "Light remembers the paths it might have taken.",
                strokes = emptyList(),
                canvasWidth = 1200,
                canvasHeight = 1600
            )
        )

        assertEquals(2, store.count())
        val found = store.searchBestMatch("garden rosemary")
        assertNotNull(found)
        assertTrue(found!!.transcript.contains("garden"))
        assertEquals(1, found.strokes.size)
        assertEquals(56f, found.strokes.first().points[1].x, 0.01f)

        val index = store.formatMemoryIndex()
        assertTrue(index.contains("I remember these moments:"))
        assertTrue(index.contains("rosemary"))

        store.clearAll()
        assertEquals(0, store.count())
    }

    @Test
    fun wordSkeletonCache_reusesEntriesAndEvictsLru() {
        val cache = WordSkeletonCache(maxEntries = 2)
        var computeCount = 0
        val s1 = cache.getOrPut("44|hello") {
            computeCount++
            CachedWordSkeleton(listOf(listOf(InkPoint(0f, 0f))), advancePx = 40f)
        }
        val s1Again = cache.getOrPut("44|hello") {
            computeCount++
            CachedWordSkeleton(emptyList(), advancePx = 0f)
        }
        assertEquals(1, computeCount)
        assertEquals(s1, s1Again)

        cache.getOrPut("44|world") {
            computeCount++
            CachedWordSkeleton(emptyList(), advancePx = 42f)
        }
        // Access "hello" so "world" becomes LRU
        cache.getOrPut("44|hello") { error("Should be cached") }
        cache.getOrPut("44|diary") {
            computeCount++
            CachedWordSkeleton(emptyList(), advancePx = 38f)
        }
        assertEquals(2, cache.size())
        // "world" should have been evicted, so it must recompute
        cache.getOrPut("44|world") {
            computeCount++
            CachedWordSkeleton(emptyList(), advancePx = 42f)
        }
        assertEquals(4, computeCount)
    }

    @Test
    fun skeletonTracer_handlesEmptyAndLargeSparseBitmapsQuickly() {
        val w = 300
        val h = 40
        val empty = BooleanArray(w * h)
        val thinnedEmpty = SkeletonTracer.thinZhangSuen(empty, w, h)
        assertEquals(0, thinnedEmpty.count { it })
        assertTrue(SkeletonTracer.traceStrokes(thinnedEmpty, w, h).isEmpty())

        // Draw a thick L-shape in a mostly empty 300x40 grid
        val sparse = BooleanArray(w * h)
        for (y in 8..30) for (x in 15..19) sparse[y * w + x] = true
        for (y in 26..30) for (x in 15..55) sparse[y * w + x] = true

        val thinned = SkeletonTracer.thinZhangSuen(sparse, w, h)
        val origCount = sparse.count { it }
        val thinCount = thinned.count { it }
        assertTrue("Expected thinned count ($thinCount) << original ($origCount)", thinCount in 40..(origCount / 3))
        val strokes = SkeletonTracer.traceStrokes(thinned, w, h)
        assertTrue(strokes.isNotEmpty())
    }

    @Test
    fun roomMemoryBackend_separatesIndexFromStrokePayloadsAndMigratesLegacyJson() {
        // Seed a legacy memories.json file to test automatic one-time migration
        val legacyFile = tempFolder.newFile("memories.json")
        legacyFile.delete()
        val legacyStore = RiddleMemoryStore(legacyFile)
        val legacyStroke = VectorStroke(
            pageId = "riddle-live",
            points = listOf(InkPoint(10f, 20f, 0.7f, 100L), InkPoint(40f, 50f, 0.8f, 120L))
        )
        legacyStore.save(
            RiddleMemoryEntry(
                id = "legacy-1",
                timestampMs = 1_000L,
                transcript = "Legacy entry about autumn leaves",
                reply = "The parchment keeps every fallen leaf.",
                strokes = listOf(legacyStroke),
                canvasWidth = 1000,
                canvasHeight = 1400,
            )
        )
        assertTrue(legacyFile.exists())

        val fakeDao = FakeRiddleMemoryDao()
        val backend = RoomRiddleMemoryBackend(
            dao = fakeDao,
            runInTransaction = { block -> block() },
            legacyFile = legacyFile,
        )
        val store = RiddleMemoryStore(backend)

        // Trigger migration via count()
        assertEquals(1, store.count())
        assertFalse("Legacy memories.json should be archived after migration", legacyFile.exists())
        assertTrue(File(legacyFile.parentFile, "memories.json.migrated").exists())
        assertEquals(0, fakeDao.payloadReads)

        // Save a second entry
        val secondStroke = VectorStroke(
            pageId = "riddle-live",
            points = listOf(InkPoint(70f, 80f, 0.9f, 200L), InkPoint(90f, 95f, 0.9f, 220L))
        )
        store.save(
            RiddleMemoryEntry(
                id = "room-2",
                timestampMs = 2_000L,
                transcript = "Second entry about coastal rain",
                reply = "Salt and rain linger on the page.",
                strokes = listOf(secondStroke),
                canvasWidth = 1000,
                canvasHeight = 1400,
            )
        )

        // recent() and formatMemoryIndex() must NOT read stroke payloads
        val recent = store.recent(5)
        assertEquals(2, recent.size)
        assertEquals("legacy-1", recent[0].id)
        assertEquals("room-2", recent[1].id)
        assertTrue(store.formatMemoryIndex(5).contains("coastal rain"))
        assertEquals(0, fakeDao.payloadReads)
        assertEquals(0, fakeDao.allPayloadReads)

        // searchBestMatch() should load ONLY the winning entry's stroke payload
        val matched = store.searchBestMatch("autumn leaves")
        assertNotNull(matched)
        assertEquals("legacy-1", matched!!.id)
        assertEquals(1, matched.strokes.size)
        assertEquals(40f, matched.strokes.first().points[1].x, 0.01f)
        assertEquals(1, fakeDao.payloadReads)
        assertEquals(0, fakeDao.allPayloadReads)

        store.clearAll()
        assertEquals(0, store.count())
    }

    private class FakeRiddleMemoryDao : RiddleMemoryDao {
        private val indexMap = linkedMapOf<String, RiddleMemoryEntity>()
        private val payloadMap = linkedMapOf<String, RiddleMemoryStrokePayloadEntity>()
        var payloadReads = 0
        var allPayloadReads = 0

        override suspend fun getAllIndex(): List<RiddleMemoryEntity> =
            indexMap.values.sortedBy { it.timestampMs }

        override suspend fun getRecentIndex(limit: Int): List<RiddleMemoryEntity> =
            indexMap.values.sortedByDescending { it.timestampMs }.take(limit)

        override suspend fun count(): Int = indexMap.size

        override suspend fun getStrokePayload(memoryId: String): RiddleMemoryStrokePayloadEntity? {
            payloadReads++
            return payloadMap[memoryId]
        }

        override suspend fun getAllStrokePayloads(): List<RiddleMemoryStrokePayloadEntity> {
            allPayloadReads++
            return payloadMap.values.toList()
        }

        override suspend fun upsertIndex(entry: RiddleMemoryEntity) {
            indexMap[entry.id] = entry
        }

        override suspend fun insertMissingIndex(entry: RiddleMemoryEntity) {
            indexMap.putIfAbsent(entry.id, entry)
        }

        override suspend fun upsertStrokePayload(payload: RiddleMemoryStrokePayloadEntity) {
            payloadMap[payload.memoryId] = payload
        }

        override suspend fun insertMissingStrokePayload(payload: RiddleMemoryStrokePayloadEntity) {
            payloadMap.putIfAbsent(payload.memoryId, payload)
        }

        override suspend fun pruneOldest(maxCount: Int) {
            val keepIds = indexMap.values.sortedByDescending { it.timestampMs }.take(maxCount).map { it.id }.toSet()
            indexMap.keys.retainAll(keepIds)
            payloadMap.keys.retainAll(keepIds)
        }

        override suspend fun clearAll() {
            indexMap.clear()
            payloadMap.clear()
        }
    }
}
