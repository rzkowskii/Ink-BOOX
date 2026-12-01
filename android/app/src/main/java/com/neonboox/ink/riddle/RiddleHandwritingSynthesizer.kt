package com.neonboox.ink.riddle

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.neonboox.ink.R
import com.neonboox.ink.ink.InkPoint
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure-Kotlin handwriting synthesis pipeline inspired by MaximeRivest/riddle:
 * text -> word-wrap -> rasterize with Dancing Script -> Zhang-Suen thinning ->
 * 8-connected stroke tracing -> ordered pen paths for animated replay on e-ink.
 */
data class SynthesizedPath(
    val points: List<InkPoint>,
    val strokeWidth: Float = 2.6f,
)

data class SynthesizedBlock(
    val paths: List<SynthesizedPath>,
    val nextBaselineY: Float,
)

/**
 * Accumulates streamed LLM text deltas and emits complete sentences/clauses
 * so the diary can start writing stroke-by-stroke before the full reply finishes.
 */
class SentenceStreamSplitter(
    private val minCharsPerEmit: Int = 18,
    private val onSentence: (String) -> Unit,
) {
    private val buffer = StringBuilder()

    fun append(delta: String) {
        if (delta.isEmpty()) return
        buffer.append(delta)
        extractReady()
    }

    fun flush() {
        val remaining = buffer.toString().trim()
        buffer.clear()
        if (remaining.isNotEmpty()) {
            onSentence(remaining)
        }
    }

    private fun extractReady() {
        while (true) {
            val str = buffer.toString()
            val cutIdx = findBoundary(str)
            if (cutIdx < 0) break
            val piece = str.substring(0, cutIdx).trim()
            buffer.delete(0, cutIdx)
            if (piece.isNotEmpty()) {
                onSentence(piece)
            }
        }
    }

    private fun findBoundary(s: String): Int {
        if (s.length < minCharsPerEmit) return -1
        for (i in minCharsPerEmit until s.length) {
            val c = s[i]
            if (c == '\n') return i + 1
            if (c == '.' || c == '!' || c == '?' || c == '…') {
                val next = s.getOrNull(i + 1)
                if (next == null || next.isWhitespace() || next == '"' || next == '\'' || next == '”') {
                    if (c == '.' && s.getOrNull(i + 1) == '.') continue
                    val end = if (next != null && (next == '"' || next == '\'' || next == '”')) i + 2 else i + 1
                    return end
                }
            }
            // For long sentences, emit early on natural clause breaks so ink starts flowing sooner
            if (i >= 36 && (c == ',' || c == ';' || c == '—')) {
                val next = s.getOrNull(i + 1)
                if (next != null && next.isWhitespace()) return i + 1
            }
        }
        return -1
    }
}

/**
 * Pure-Kotlin Zhang-Suen morphological thinning (with sparse active-foreground worklist
 * and 256-entry neighborhood LUT) and connected-component stroke tracing.
 * Separated from Android Bitmap so it can be deterministically unit-tested on JVM.
 */
object SkeletonTracer {

    private val ZS_REMOVE_PASS1 = BooleanArray(256)
    private val ZS_REMOVE_PASS2 = BooleanArray(256)
    private val STEP_LEN = floatArrayOf(
        1f, 1.4142135f, 1f, 1.4142135f, 1f, 1.4142135f, 1f, 1.4142135f
    )

    init {
        for (mask in 0 until 256) {
            val p2 = (mask and 1) != 0
            val p3 = (mask and 2) != 0
            val p4 = (mask and 4) != 0
            val p5 = (mask and 8) != 0
            val p6 = (mask and 16) != 0
            val p7 = (mask and 32) != 0
            val p8 = (mask and 64) != 0
            val p9 = (mask and 128) != 0

            val b = countTrue(p2, p3, p4, p5, p6, p7, p8, p9)
            if (b in 2..6 && transitions(p2, p3, p4, p5, p6, p7, p8, p9) == 1) {
                ZS_REMOVE_PASS1[mask] = !(p2 && p4 && p6) && !(p4 && p6 && p8)
                ZS_REMOVE_PASS2[mask] = !(p2 && p4 && p8) && !(p2 && p6 && p8)
            }
        }
    }

    /**
     * Performs Zhang-Suen thinning on a binary bitmap stored as a row-major
     * BooleanArray of size [width * height], returning the thinned grid.
     *
     * Uses a compacted active-foreground-pixel worklist + precomputed 256-entry
     * neighborhood LUT to avoid scanning whitespace and already-removed pixels.
     */
    fun thinZhangSuen(input: BooleanArray, width: Int, height: Int, maxIterations: Int = 32): BooleanArray {
        val grid = input.copyOf()
        if (width < 3 || height < 3 || input.size < width * height) return grid

        // Collect interior foreground pixels into a sparse active worklist
        var activeCount = 0
        for (y in 1 until height - 1) {
            val row = y * width
            for (x in 1 until width - 1) {
                if (grid[row + x]) activeCount++
            }
        }
        if (activeCount == 0) return grid

        var active = IntArray(activeCount)
        var nextActive = IntArray(activeCount)
        val removeBuf = IntArray(activeCount)

        var fillIdx = 0
        for (y in 1 until height - 1) {
            val row = y * width
            for (x in 1 until width - 1) {
                val idx = row + x
                if (grid[idx]) active[fillIdx++] = idx
            }
        }

        val wMinus1 = width - 1
        val wPlus1 = width + 1

        for (iter in 0 until maxIterations) {
            // Sub-iteration 1
            var removeCount1 = 0
            var nextCount1 = 0
            for (k in 0 until activeCount) {
                val idx = active[k]
                var mask = 0
                if (grid[idx - width]) mask = mask or 1
                if (grid[idx - wMinus1]) mask = mask or 2
                if (grid[idx + 1]) mask = mask or 4
                if (grid[idx + wPlus1]) mask = mask or 8
                if (grid[idx + width]) mask = mask or 16
                if (grid[idx + wMinus1]) mask = mask or 32
                if (grid[idx - 1]) mask = mask or 64
                if (grid[idx - wPlus1]) mask = mask or 128

                if (ZS_REMOVE_PASS1[mask]) {
                    removeBuf[removeCount1++] = idx
                } else {
                    nextActive[nextCount1++] = idx
                }
            }
            if (removeCount1 > 0) {
                for (r in 0 until removeCount1) {
                    grid[removeBuf[r]] = false
                }
                val tmp = active
                active = nextActive
                nextActive = tmp
                activeCount = nextCount1
            }

            // Sub-iteration 2
            var removeCount2 = 0
            var nextCount2 = 0
            for (k in 0 until activeCount) {
                val idx = active[k]
                var mask = 0
                if (grid[idx - width]) mask = mask or 1
                if (grid[idx - wMinus1]) mask = mask or 2
                if (grid[idx + 1]) mask = mask or 4
                if (grid[idx + wPlus1]) mask = mask or 8
                if (grid[idx + width]) mask = mask or 16
                if (grid[idx + wMinus1]) mask = mask or 32
                if (grid[idx - 1]) mask = mask or 64
                if (grid[idx - wPlus1]) mask = mask or 128

                if (ZS_REMOVE_PASS2[mask]) {
                    removeBuf[removeCount2++] = idx
                } else {
                    nextActive[nextCount2++] = idx
                }
            }
            if (removeCount2 > 0) {
                for (r in 0 until removeCount2) {
                    grid[removeBuf[r]] = false
                }
                val tmp = active
                active = nextActive
                nextActive = tmp
                activeCount = nextCount2
            }

            if ((removeCount1 == 0 && removeCount2 == 0) || activeCount == 0) break
        }
        return grid
    }

    /**
     * Traces 8-connected skeleton pixels into ordered polylines (left-to-right).
     * Prefers starting at stroke endpoints (degree == 1) so letters draw naturally,
     * then traces remaining closed loops.
     */
    fun traceStrokes(
        skeleton: BooleanArray,
        width: Int,
        height: Int,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        scale: Float = 1f,
    ): List<List<InkPoint>> {
        // Compute tight bounding box of foreground skeleton pixels
        var minX = width
        var maxX = -1
        var minY = height
        var maxY = -1
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                if (skeleton[row + x]) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX) return emptyList()

        val visited = BooleanArray(width * height)
        val rawPaths = ArrayList<List<Pair<Int, Int>>>()

        val dx = intArrayOf(1, 1, 0, -1, -1, -1, 0, 1)
        val dy = intArrayOf(0, 1, 1, 1, 0, -1, -1, -1)

        fun degree(x: Int, y: Int): Int {
            var count = 0
            for (d in 0 until 8) {
                val nx = x + dx[d]
                val ny = y + dy[d]
                if (nx in 0 until width && ny in 0 until height && skeleton[ny * width + nx]) {
                    count++
                }
            }
            return count
        }

        fun traceFrom(startX: Int, startY: Int): List<Pair<Int, Int>> {
            val path = ArrayList<Pair<Int, Int>>(32)
            var cx = startX
            var cy = startY
            var prevDx = 1f
            var prevDy = 0f

            while (true) {
                val idx = cy * width + cx
                visited[idx] = true
                path.add(cx to cy)

                var bestX = -1
                var bestY = -1
                var bestScore = Float.NEGATIVE_INFINITY

                for (d in 0 until 8) {
                    val nx = cx + dx[d]
                    val ny = cy + dy[d]
                    if (nx !in 0 until width || ny !in 0 until height) continue
                    val nIdx = ny * width + nx
                    if (!skeleton[nIdx] || visited[nIdx]) continue

                    val stepLen = STEP_LEN[d]
                    val dirDot = (dx[d] * prevDx + dy[d] * prevDy) / stepLen
                    // Slight preference for continuing smoothly and moving left-to-right
                    val score = dirDot * 2f + (if (dx[d] >= 0) 0.15f else 0f) - (if (stepLen > 1.1f) 0.05f else 0f)
                    if (score > bestScore) {
                        bestScore = score
                        bestX = nx
                        bestY = ny
                    }
                }

                if (bestX < 0) break
                val ndx = (bestX - cx).toFloat()
                val ndy = (bestY - cy).toFloat()
                val nlen = hypot(ndx, ndy).coerceAtLeast(1f)
                prevDx = ndx / nlen
                prevDy = ndy / nlen
                cx = bestX
                cy = bestY
            }
            return path
        }

        // Pass 1: start from endpoints (degree == 1), scanning left-to-right within tight bounds
        for (x in minX..maxX) {
            for (y in minY..maxY) {
                val idx = y * width + x
                if (skeleton[idx] && !visited[idx] && degree(x, y) == 1) {
                    val path = traceFrom(x, y)
                    if (path.size >= 2) rawPaths.add(path)
                }
            }
        }

        // Pass 2: pick up any remaining pixels (closed loops, dots on i/j, punctuation)
        for (x in minX..maxX) {
            for (y in minY..maxY) {
                val idx = y * width + x
                if (skeleton[idx] && !visited[idx]) {
                    val path = traceFrom(x, y)
                    if (path.isNotEmpty()) rawPaths.add(path)
                }
            }
        }

        // Sort strokes left-to-right by their starting x (with gentle grouping)
        rawPaths.sortBy { it.first().first }

        return rawPaths.map { pts ->
            simplifyAndConvert(pts, offsetX, offsetY, scale)
        }.filter { it.isNotEmpty() }
    }

    private fun simplifyAndConvert(
        pts: List<Pair<Int, Int>>,
        offsetX: Float,
        offsetY: Float,
        scale: Float,
    ): List<InkPoint> {
        if (pts.size <= 2) {
            return pts.map { (x, y) ->
                InkPoint(offsetX + x * scale, offsetY + y * scale, pressure = 0.65f, timestamp = 0L)
            }
        }
        // Keep every 2nd pixel + corners/endpoints to stay crisp and lightweight
        val out = ArrayList<InkPoint>(pts.size / 2 + 2)
        out.add(InkPoint(offsetX + pts[0].first * scale, offsetY + pts[0].second * scale, 0.55f, 0L))
        var i = 1
        while (i < pts.lastIndex) {
            val prev = pts[i - 1]
            val curr = pts[i]
            val next = pts[i + 1]
            val dx1 = curr.first - prev.first
            val dy1 = curr.second - prev.second
            val dx2 = next.first - curr.first
            val dy2 = next.second - curr.second
            val isCorner = dx1 != dx2 || dy1 != dy2
            if (isCorner || i % 2 == 0) {
                // Subtle calligraphic pressure modulation along vertical strokes
                val downstroke = if (dy1 > 0) 0.85f else 0.55f
                out.add(InkPoint(offsetX + curr.first * scale, offsetY + curr.second * scale, downstroke, 0L))
            }
            i++
        }
        val last = pts.last()
        out.add(InkPoint(offsetX + last.first * scale, offsetY + last.second * scale, 0.50f, 0L))
        return out
    }

    private fun countTrue(
        p2: Boolean, p3: Boolean, p4: Boolean, p5: Boolean,
        p6: Boolean, p7: Boolean, p8: Boolean, p9: Boolean
    ): Int {
        var c = 0
        if (p2) c++; if (p3) c++; if (p4) c++; if (p5) c++
        if (p6) c++; if (p7) c++; if (p8) c++; if (p9) c++
        return c
    }

    private fun transitions(
        p2: Boolean, p3: Boolean, p4: Boolean, p5: Boolean,
        p6: Boolean, p7: Boolean, p8: Boolean, p9: Boolean
    ): Int {
        var t = 0
        if (!p2 && p3) t++
        if (!p3 && p4) t++
        if (!p4 && p5) t++
        if (!p5 && p6) t++
        if (!p6 && p7) t++
        if (!p7 && p8) t++
        if (!p8 && p9) t++
        if (!p9 && p2) t++
        return t
    }
}

/**
 * Cached word-level traced skeleton in baseline-relative 1x page coordinates
 * (origin = word left edge, y = 0 at text baseline) plus horizontal advance.
 */
data class CachedWordSkeleton(
    val strokes: List<List<InkPoint>>,
    val advancePx: Float,
)

/**
 * Thread-safe pure-Kotlin LRU cache for thinned word/glyph skeletons.
 * Preserves cursive joins within words while avoiding re-rasterization and
 * re-thinning for repeated words across replies, guides, and memory indices.
 */
class WordSkeletonCache(private val maxEntries: Int = 512) {
    private val map = object : LinkedHashMap<String, CachedWordSkeleton>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedWordSkeleton>?): Boolean {
            return size > maxEntries
        }
    }

    @Synchronized
    fun getOrPut(key: String, compute: () -> CachedWordSkeleton): CachedWordSkeleton {
        map[key]?.let { return it }
        val computed = compute()
        map[key] = computed
        return computed
    }

    @Synchronized
    fun size(): Int = map.size

    @Synchronized
    fun clear() {
        map.clear()
    }
}

class RiddleHandwritingSynthesizer(context: Context) {
    private val typeface: Typeface =
        runCatching { ResourcesCompat.getFont(context, R.font.dancing_script) }.getOrNull()
            ?: Typeface.create(Typeface.SERIF, Typeface.ITALIC)

    companion object {
        private val sharedWordCache = WordSkeletonCache(maxEntries = 512)
    }

    private val wordCache: WordSkeletonCache = sharedWordCache

    fun clearCache() {
        wordCache.clear()
    }

    /**
     * Synthesizes [text] into animated calligraphic stroke paths positioned on a page of
     * size [pageWidth] x [pageHeight], starting at [startY].
     */
    fun synthesize(
        text: String,
        pageWidth: Int,
        pageHeight: Int,
        startY: Float,
        textSizePx: Float = (pageWidth * 0.044f).coerceIn(36f, 64f),
        marginX: Float = (pageWidth * 0.085f).coerceIn(48f, 120f),
        strokeWidth: Float = 2.7f,
        // When set (ruled paper), every line advances exactly this much so the writing stays on the lines.
        lineHeightPx: Float? = null,
    ): SynthesizedBlock {
        if (text.isBlank() || pageWidth <= 0 || pageHeight <= 0) {
            return SynthesizedBlock(emptyList(), startY)
        }

        val maxLineWidth = (pageWidth - marginX * 2f).coerceAtLeast(160f)
        val measurePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = this@RiddleHandwritingSynthesizer.typeface
            this.textSize = textSizePx
            color = Color.BLACK
        }

        val lines = wrapText(text, measurePaint, maxLineWidth)
        val lineHeight = lineHeightPx ?: (textSizePx * 1.48f)
        val allPaths = ArrayList<SynthesizedPath>()
        var cursorY = startY

        // Rasterize at 0.50x internal scale + sparse worklist thinning + word skeleton cache
        val rasterScale = 0.50f
        val invScale = 1f / rasterScale
        val rasterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = this@RiddleHandwritingSynthesizer.typeface
            this.textSize = textSizePx * rasterScale
            color = Color.BLACK
        }
        val fm = rasterPaint.fontMetrics
        val padX = 8f
        val padY = 4f
        val baselineInBmp = -fm.ascent + padY
        val lineBmpHeight = ceil(fm.descent - fm.ascent + 12f).toInt().coerceAtLeast(24)
        val maxWordBmpW = ceil(maxLineWidth * rasterScale + padX * 2f).toInt().coerceAtLeast(16)
        val sizeBucket = (textSizePx * 2f).roundToInt()
        val spaceAdvance = measurePaint.measureText(" ")

        for (line in lines) {
            if (line.isBlank()) {
                cursorY += if (lineHeightPx != null) lineHeight else lineHeight * 0.6f
                continue
            }
            if (cursorY > pageHeight - marginX) break

            val words = line.split(' ')
            var cursorX = marginX

            for (word in words) {
                if (word.isEmpty()) {
                    cursorX += spaceAdvance
                    continue
                }
                val cacheKey = "$sizeBucket|$word"
                val cached = wordCache.getOrPut(cacheKey) {
                    rasterizeAndTraceWord(
                        word = word,
                        measurePaint = measurePaint,
                        rasterPaint = rasterPaint,
                        padX = padX,
                        baselineInBmp = baselineInBmp,
                        lineBmpHeight = lineBmpHeight,
                        maxWordBmpW = maxWordBmpW,
                        invScale = invScale,
                    )
                }

                for (pts in cached.strokes) {
                    val translated = ArrayList<InkPoint>(pts.size)
                    for (pt in pts) {
                        translated.add(
                            InkPoint(
                                x = cursorX + pt.x,
                                y = cursorY + pt.y,
                                pressure = pt.pressure,
                                timestamp = pt.timestamp,
                            )
                        )
                    }
                    allPaths.add(SynthesizedPath(points = translated, strokeWidth = strokeWidth))
                }
                cursorX += cached.advancePx + spaceAdvance
            }
            cursorY += lineHeight
        }

        return SynthesizedBlock(paths = allPaths, nextBaselineY = cursorY)
    }

    private fun rasterizeAndTraceWord(
        word: String,
        measurePaint: Paint,
        rasterPaint: Paint,
        padX: Float,
        baselineInBmp: Float,
        lineBmpHeight: Int,
        maxWordBmpW: Int,
        invScale: Float,
    ): CachedWordSkeleton {
        val advancePx = measurePaint.measureText(word)
        val measuredRasterW = ceil(rasterPaint.measureText(word) + padX * 2f).toInt().coerceAtLeast(16)
        val bmpW = min(measuredRasterW, maxWordBmpW)

        val bmp = Bitmap.createBitmap(bmpW, lineBmpHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        canvas.drawText(word, padX, baselineInBmp, rasterPaint)

        val pixels = IntArray(bmpW * lineBmpHeight)
        bmp.getPixels(pixels, 0, bmpW, 0, 0, bmpW, lineBmpHeight)
        bmp.recycle()

        val binary = BooleanArray(pixels.size) { i ->
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            (r + g + b) < 420 // dark ink pixels
        }

        val thinned = SkeletonTracer.thinZhangSuen(binary, bmpW, lineBmpHeight)
        val traced = SkeletonTracer.traceStrokes(
            skeleton = thinned,
            width = bmpW,
            height = lineBmpHeight,
            offsetX = -padX * invScale,
            offsetY = -baselineInBmp * invScale,
            scale = invScale,
        )
        return CachedWordSkeleton(strokes = traced, advancePx = advancePx)
    }

    private fun wrapText(text: String, paint: Paint, maxWidth: Float): List<String> {
        val result = ArrayList<String>()
        for (paragraph in text.split('\n')) {
            val trimmed = paragraph.trim()
            if (trimmed.isEmpty()) {
                result.add("")
                continue
            }
            val words = trimmed.split(Regex("\\s+"))
            val current = StringBuilder()
            for (word in words) {
                val candidate = if (current.isEmpty()) word else "$current $word"
                if (paint.measureText(candidate) <= maxWidth || current.isEmpty()) {
                    if (current.isNotEmpty()) current.append(' ')
                    current.append(word)
                } else {
                    result.add(current.toString())
                    current.clear()
                    current.append(word)
                }
            }
            if (current.isNotEmpty()) result.add(current.toString())
        }
        return result
    }
}
