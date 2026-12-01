package com.neonboox.ink.riddle

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.neonboox.ink.ai.SettingsStore
import com.neonboox.ink.epd.BooxEpdController
import com.neonboox.ink.epd.BooxPenAdapter
import com.neonboox.ink.ink.InkPoint
import com.neonboox.ink.ink.TiltStrokeRenderer
import com.neonboox.ink.ink.ToolMode
import com.neonboox.ink.ink.VectorStroke
import com.neonboox.ink.ui.InkPalette
import java.util.ArrayDeque
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

enum class DiarySurfacePhase {
    WRITING,
    DRINKING,
    THINKING,
    REPLYING,
    LINGERING,
    FADING_REPLY,
    CONJURED,
    GUIDE,
}

/**
 * Parchment native SurfaceView for the Riddle Diary on BOOX Tab Ultra C Pro.
 * Handles:
 * - Clean initial EPD fullRefresh before ONYX TouchHelper locks raw pen mode
 * - Zero-latency ONYX TouchHelper hardware pen input + direct stylus fallback + stylus eraser
 * - 5-finger tap exit gesture
 * - "Drinking ink" alpha fade-out animation
 * - Stroke-by-stroke animated replay of synthesized Dancing Script replies & conjured memories
 * - Immediate pen-touch wake to start a fresh page at any moment
 */
class RiddleDiarySurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : SurfaceView(context, attrs), SurfaceHolder.Callback {

    companion object {
        const val PARCHMENT_BG: Int = 0xFFF6F2E7.toInt()
        const val PARCHMENT_BORDER: Int = 0xFFCFC7B4.toInt()
        const val USER_INK_COLOR: Int = 0xFF1A1917.toInt()
        const val REPLY_INK_COLOR: Int = 0xFF1D3557.toInt()   // Deep fountain-pen blue-black
        const val FADED_MEMORY_INK: Int = 0xFF6E5D4F.toInt()  // Antique sepia for conjured pages
        const val GUIDE_INK_COLOR: Int = 0xFF3B3A36.toInt()

        const val PURE_WHITE_BG: Int = 0xFFFFFFFF.toInt()
        const val PURE_WHITE_BORDER: Int = 0xFFCCCCCC.toInt()
        const val PURE_WHITE_USER_INK: Int = 0xFF000000.toInt()
        const val PURE_WHITE_REPLY_INK: Int = 0xFF102A54.toInt()
        const val PURE_WHITE_MEMORY_INK: Int = 0xFF4A4A4A.toInt()
        const val PURE_WHITE_GUIDE_INK: Int = 0xFF222222.toInt()

        /** Matches Tab Ultra C Pro's 38 Hz BSR panel (~26.3 ms/frame). */
        const val DISPLAY_REFRESH_HZ: Float = 38f
        const val DEFAULT_REPLAY_STEP_DELAY_MS: Long = 26L
        const val DEFAULT_REPLAY_SEGMENTS_PER_TICK: Int = 22
        private const val VSYNC_JITTER_TOLERANCE_MS: Long = 2L

        /**
         * Determines whether enough time has elapsed since [lastFrameNanos] to advance
         * a replay frame at the 38 Hz (~26.3 ms) display cadence without skipping vsyncs
         * on 38 Hz hardware or over-submitting on 60/120 Hz displays.
         */
        fun shouldAdvanceReplayFrame(
            lastFrameNanos: Long,
            frameTimeNanos: Long,
            stepDelayMs: Long = DEFAULT_REPLAY_STEP_DELAY_MS,
        ): Boolean {
            if (lastFrameNanos <= 0L) return true
            val effectiveDelayMs = max(DEFAULT_REPLAY_STEP_DELAY_MS, stepDelayMs)
            val thresholdNanos = (effectiveDelayMs - VSYNC_JITTER_TOLERANCE_MS).coerceAtLeast(0L) * 1_000_000L
            return (frameTimeNanos - lastFrameNanos) >= thresholdNanos
        }

        fun backgroundColorFor(mode: String): Int =
            if (InkPalette.isPureWhite(mode)) PURE_WHITE_BG else PARCHMENT_BG

        fun replyInkColorFor(mode: String): Int =
            if (InkPalette.isPureWhite(mode)) PURE_WHITE_REPLY_INK else REPLY_INK_COLOR

        fun memoryInkColorFor(mode: String): Int =
            if (InkPalette.isPureWhite(mode)) PURE_WHITE_MEMORY_INK else FADED_MEMORY_INK

        fun guideInkColorFor(mode: String): Int =
            if (InkPalette.isPureWhite(mode)) PURE_WHITE_GUIDE_INK else GUIDE_INK_COLOR
    }

    var allowFingerDrawing: Boolean = false
    var strokeWidth: Float = 3.4f
        set(value) {
            if (field == value) return
            field = value
            booxAdapter?.updateTool(ToolMode.PEN, effectivePenStrokeWidth(), activeUserInkColor())
        }
    var eraserRadius: Float = 28f

    /** "blank" (default) | "lined" | "grid" | "dot". */
    var paperTemplate: String = "blank"
        set(value) {
            if (field == value) return
            field = value
            if (surfaceReady && phase == DiarySurfacePhase.WRITING) {
                drawParchmentBackground()
                if (userStrokes.isEmpty() && showEmptyHint) drawEmptyHint()
                redrawUserStrokes(alpha = 255)
                presentToSurface()
            }
        }

    // True while a menu or panel covers the page. Remembered whatever the phase, so a reply fading
    // out or a failed send underneath never turns hardware ink back on over the panel.
    private var menuOpen = false

    /** Pauses or resumes hardware ink (and ignores touches) while a menu covers the page. */
    fun setMenuOpen(open: Boolean) {
        if (menuOpen == open) return
        menuOpen = open
        if (open) {
            directContactActive = false
            booxAdapter?.setEnabled(false)
        } else if (phase == DiarySurfacePhase.WRITING) {
            setRawDrawingEnabled(true)
        }
    }
    var paperColorMode: String = SettingsStore.PAPER_MODE_WARM
        set(value) {
            val normalized = if (InkPalette.isPureWhite(value)) {
                SettingsStore.PAPER_MODE_PURE_WHITE
            } else {
                SettingsStore.PAPER_MODE_WARM
            }
            if (field == normalized) return
            field = normalized
            applyPaperPalette()
            booxAdapter?.updateTool(ToolMode.PEN, effectivePenStrokeWidth(), activeUserInkColor())
            if (surfaceReady) {
                val wasRaw = booxAdapter?.isEnabled == true
                if (wasRaw) booxAdapter?.setEnabled(false)
                redrawCurrentScene()
                presentToSurface()
                BooxEpdController.fullRefresh(this, force = true)
                if (wasRaw) mainHandler.postDelayed({ setRawDrawingEnabled(true) }, 100L)
            }
        }

    var onUserStrokeCommitted: ((VectorStroke, List<VectorStroke>) -> Unit)? = null
    var onUserStrokesErased: ((List<VectorStroke>) -> Unit)? = null
    var onPenWakeFromOverlay: (() -> Unit)? = null
    var onCancelDrinking: (() -> Unit)? = null
    var onExitGesture: (() -> Unit)? = null
    var onReplyQueueDrained: (() -> Unit)? = null
    var onPhaseChanged: ((DiarySurfacePhase) -> Unit)? = null

    @Volatile
    var phase: DiarySurfacePhase = DiarySurfacePhase.WRITING
        private set(value) {
            if (field != value) {
                field = value
                if (value != DiarySurfacePhase.WRITING) {
                    clearHoverPreview(redraw = true)
                }
                post { onPhaseChanged?.invoke(value) }
            }
        }

    private var showEmptyHint = true

    private val mainHandler = Handler(Looper.getMainLooper())

    // Pen contact tracking for the idle auto-send: the page must never be sent while the pen is down.
    @Volatile private var lastPenContactUptimeMs = 0L
    private var directContactActive = false
    // Five-finger exit must be a quick tap, so a resting palm cannot leave the diary.
    private var fiveFingerDownAtMs = 0L

    /** True while the pen touches the page (hardware or direct path). */
    fun isPenDown(): Boolean = booxAdapter?.isGestureActive == true || directContactActive

    /** Milliseconds since the pen last touched or left the page. */
    fun msSinceLastPenContact(): Long = SystemClock.uptimeMillis() - lastPenContactUptimeMs

    /**
     * Puts the user's writing back on the page after a send failed, so nothing they wrote is lost.
     * Main thread only.
     */
    fun restoreUserStrokes(strokes: List<VectorStroke>) {
        stopAllAnimations()
        val wasRaw = booxAdapter?.isEnabled == true
        if (wasRaw) booxAdapter?.setEnabled(false)
        userStrokes.clear()
        userStrokes.addAll(strokes)
        drinkingSnapshot = emptyList()
        activePoints.clear()
        drawnReplyPaths.clear()
        showEmptyHint = false
        phase = DiarySurfacePhase.WRITING
        BooxEpdController.setPartialDrawingMode(this)
        drawParchmentBackground()
        redrawUserStrokes(alpha = 255)
        presentToSurface()
        BooxEpdController.fullRefresh(this, force = true)
        mainHandler.postDelayed({ setRawDrawingEnabled(true) }, 100L)
    }
    private val userStrokes = ArrayList<VectorStroke>()
    private val activePoints = ArrayList<InkPoint>(128)
    private val drawnReplyPaths = ArrayList<Pair<SynthesizedPath, Int>>()

    private data class QueuedStroke(
        val path: SynthesizedPath,
        val color: Int,
        val stepDelayMs: Long,
        val segmentsPerTick: Int,
    )

    private val replayQueue = ArrayDeque<QueuedStroke>()
    private var activeReplay: QueuedStroke? = null
    private var activeReplayPointIdx: Int = 1
    private var replayRunning: Boolean = false
    private var lastReplayFrameNanos: Long = 0L
    private var fastModeActive: Boolean = false

    private var backingBitmap: Bitmap? = null
    private var backingCanvas: Canvas? = null
    private var surfaceReady = false
    private var booxAdapter: BooxPenAdapter? = null
    private var rawSession = 0
    private val initBooxPenRunnable = Runnable { initBooxPenIfAvailable() }

    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val segmentPath = Path()

    private val rulingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = (1.1f * resources.displayMetrics.density).coerceAtLeast(1.8f)
        color = InkPalette.WarmColors.ruledLineArgb
    }

    private val rulingDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = InkPalette.WarmColors.dotArgb
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = PARCHMENT_BORDER
        strokeWidth = (1.25f * resources.displayMetrics.density).coerceAtLeast(2.0f)
    }

    private val whisperPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#555555")
        style = Paint.Style.FILL
    }

    private val hintTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#555555")
        textAlign = Paint.Align.CENTER
        textSize = (18f * resources.displayMetrics.density).coerceIn(22f, 42f)
    }

    private var drinkingSnapshot: List<VectorStroke> = emptyList()

    private val hoverRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4A443A")
        style = Paint.Style.STROKE
        strokeWidth = (1.5f * resources.displayMetrics.density).coerceAtLeast(2.0f)
        pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f)
    }

    private var hoverEraserActive = false
    private var hoverX = 0f
    private var hoverY = 0f
    private var hoverAlpha = 160
    private var hoverRect: Rect? = null
    private var lastHoverDrawMs = 0L

    init {
        holder.addCallback(this)
        isFocusable = true
        isFocusableInTouchMode = true
        BooxEpdController.setPartialDrawingMode(this)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady = true
        ensureBackingBitmap()
        drawParchmentBackground()
        if (userStrokes.isEmpty() && showEmptyHint) drawEmptyHint()
        redrawUserStrokes(alpha = 255)
        presentToSurface()
        // Trigger a clean full E-Ink refresh first so the previous screen clears before TouchHelper locks raw mode
        BooxEpdController.fullRefresh(this)
        scheduleBooxPenInit(140L)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        ensureBackingBitmap()
        drawParchmentBackground()
        if (userStrokes.isEmpty() && showEmptyHint) drawEmptyHint()
        redrawUserStrokes(alpha = 255)
        presentToSurface()
        BooxEpdController.fullRefresh(this)
        if (booxAdapter == null) {
            scheduleBooxPenInit(140L)
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        clearHoverPreview(redraw = false)
        stopAllAnimations()
        closeRawDrawing()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        clearHoverPreview(redraw = false)
        stopAllAnimations()
        closeRawDrawing()
        backingBitmap?.recycle()
        backingBitmap = null
        backingCanvas = null
    }

    fun getUserStrokesSnapshot(): List<VectorStroke> = userStrokes.toList()

    /** What is on the page right now, including ink that is mid-way through being "drunk". Call before pauseForExit. */
    fun pageStrokesForDraft(): List<VectorStroke> =
        if (phase == DiarySurfacePhase.DRINKING && drinkingSnapshot.isNotEmpty()) drinkingSnapshot else userStrokes.toList()

    /** Puts a kept page back as the user's own writing, before or after the surface exists. Main thread only. */
    fun seedUserStrokes(strokes: List<VectorStroke>) {
        userStrokes.clear()
        userStrokes.addAll(strokes)
        showEmptyHint = false
        if (surfaceReady && phase == DiarySurfacePhase.WRITING) {
            drawParchmentBackground()
            redrawUserStrokes(alpha = 255)
            presentToSurface()
        }
    }

    /**
     * Captures the user's current handwriting as a crisp grayscale PNG-ready bitmap
     * (max 1024px wide) for vision LLM reading.
     */
    fun captureGrayscalePageBitmap(): Bitmap? {
        if (userStrokes.isEmpty() || width <= 0 || height <= 0) return null
        val targetW = min(width, 768)
        val scale = targetW.toFloat() / width.toFloat()
        val targetH = max(1, (height * scale).toInt())

        val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.RGB_565)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        canvas.scale(scale, scale)

        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = Color.BLACK
        }
        for (stroke in userStrokes) {
            drawStrokeOnCanvas(canvas, stroke, p, 255)
        }
        return bmp
    }

    /**
     * Animates the page "drinking" the user's ink (progressive fade into parchment),
     * then clears the page and invokes [onFinished].
     */
    fun startDrinkingInk(onFinished: () -> Unit) {
        stopAllAnimations()
        phase = DiarySurfacePhase.DRINKING
        setRawDrawingEnabled(false)
        setFastModeActive(true)
        val snapshot = userStrokes.toList()
        drinkingSnapshot = snapshot
        val steps = intArrayOf(180, 110, 45, 0)
        var stepIdx = 0

        val runnable = object : Runnable {
            override fun run() {
                if (phase != DiarySurfacePhase.DRINKING) {
                    setFastModeActive(false)
                    return
                }
                val alpha = steps[stepIdx]
                drawParchmentBackground()
                if (alpha > 0) {
                    for (s in snapshot) {
                        drawStrokeOnCanvas(backingCanvas ?: break, s, inkPaint, alpha)
                    }
                }
                presentToSurface()
                stepIdx++
                if (stepIdx < steps.size) {
                    mainHandler.postDelayed(this, 110L)
                } else {
                    userStrokes.clear()
                    drawnReplyPaths.clear()
                    setFastModeActive(false)
                    BooxEpdController.fullRefresh(this@RiddleDiarySurfaceView, force = true)
                    phase = DiarySurfacePhase.THINKING
                    showThinkingWhisper()
                    onFinished()
                }
            }
        }
        mainHandler.post(runnable)
    }

    /**
     * Draws a subtle, quiet three-dot ink whisper in the upper margin while the oracle thinks.
     */
    fun showThinkingWhisper() {
        val canvas = backingCanvas ?: return
        drawParchmentBackground()
        val cx = width / 2f
        val cy = (height * 0.14f).coerceIn(72f, 160f)
        canvas.drawCircle(cx - 18f, cy, 3.6f, whisperPaint)
        canvas.drawCircle(cx, cy, 3.6f, whisperPaint)
        canvas.drawCircle(cx + 18f, cy, 3.6f, whisperPaint)
        presentToSurface()
    }

    /**
     * Enqueues synthesized handwriting paths to animate stroke-by-stroke onto the paper,
     * synced to the Tab Ultra C Pro's 38 Hz BSR display (~26.3 ms/frame) via Choreographer.
     */
    fun enqueueReplyPaths(
        paths: List<SynthesizedPath>,
        color: Int = replyInkColorFor(paperColorMode),
        targetPhase: DiarySurfacePhase = DiarySurfacePhase.REPLYING,
        clearPaperFirst: Boolean = false,
        stepDelayMs: Long = DEFAULT_REPLAY_STEP_DELAY_MS,
        segmentsPerTick: Int = DEFAULT_REPLAY_SEGMENTS_PER_TICK,
    ) {
        if (clearPaperFirst || phase == DiarySurfacePhase.THINKING) {
            showEmptyHint = false
            drawParchmentBackground()
            drawnReplyPaths.clear()
            presentToSurface()
        }
        phase = targetPhase
        setRawDrawingEnabled(false)
        BooxEpdController.setPartialDrawingMode(this)
        val pacedDelayMs = max(DEFAULT_REPLAY_STEP_DELAY_MS, stepDelayMs)
        for (p in paths) {
            replayQueue.addLast(QueuedStroke(p, color, pacedDelayMs, segmentsPerTick))
        }
        if (!replayRunning) {
            replayRunning = true
            lastReplayFrameNanos = 0L
            scheduleNextReplayFrame()
        }
    }

    fun isReplayIdle(): Boolean = !replayRunning && replayQueue.isEmpty() && activeReplay == null

    /**
     * Transitions to LINGERING after the reply finishes writing, then fades the reply into the
     * paper after [lingerMs] unless the user touches the pen first.
     */
    fun scheduleReplyFadeOut(lingerMs: Long = 6500L) {
        if (phase != DiarySurfacePhase.REPLYING && phase != DiarySurfacePhase.LINGERING) return
        phase = DiarySurfacePhase.LINGERING
        BooxEpdController.setRegalReadingMode(this)
        mainHandler.postDelayed(fadeOutReplyRunnable, lingerMs)
    }

    /**
     * Immediately wakes the page back to a clean, blank writing surface.
     */
    fun resetToBlankWritingPage(triggerFullRefresh: Boolean = true, showHint: Boolean = false) {
        stopAllAnimations()
        val wasRaw = booxAdapter?.isEnabled == true
        if (wasRaw) booxAdapter?.setEnabled(false)
        userStrokes.clear()
        drinkingSnapshot = emptyList()
        activePoints.clear()
        drawnReplyPaths.clear()
        directContactActive = false
        showEmptyHint = showHint
        phase = DiarySurfacePhase.WRITING
        BooxEpdController.setPartialDrawingMode(this)
        drawParchmentBackground()
        if (showHint) drawEmptyHint()
        presentToSurface()
        if (triggerFullRefresh) {
            BooxEpdController.fullRefresh(this, force = true)
        }
        mainHandler.postDelayed({ setRawDrawingEnabled(true) }, if (triggerFullRefresh) 100L else 0L)
    }

    fun forceEpdRefresh() {
        val wasRaw = booxAdapter?.isEnabled == true
        if (wasRaw) booxAdapter?.setEnabled(false)
        presentToSurface()
        // Let the firmware leave pen mode first, and keep ink paused until the GC flash is done.
        mainHandler.postDelayed({ BooxEpdController.userFullRefresh(this) }, if (wasRaw) 80L else 0L)
        if (wasRaw) mainHandler.postDelayed({ setRawDrawingEnabled(true) }, 80L + 650L)
    }

    fun pauseForExit() {
        drinkingSnapshot = emptyList()
        stopAllAnimations()
        closeRawDrawing()
    }

    private fun setFastModeActive(enabled: Boolean) {
        if (fastModeActive == enabled) return
        fastModeActive = enabled
        BooxEpdController.setFastMode(context.packageName, enabled)
    }

    private fun stopAllAnimations() {
        mainHandler.removeCallbacksAndMessages(null)
        runCatching { Choreographer.getInstance().removeFrameCallback(replayFrameCallback) }
        setFastModeActive(false)
        replayQueue.clear()
        activeReplay = null
        replayRunning = false
        lastReplayFrameNanos = 0L
    }

    private val fadeOutReplyRunnable = Runnable {
        if (phase != DiarySurfacePhase.LINGERING) return@Runnable
        phase = DiarySurfacePhase.FADING_REPLY
        setFastModeActive(true)
        val snapshot = drawnReplyPaths.toList()
        val steps = intArrayOf(190, 130, 75, 30, 0)
        var idx = 0

        val stepRunnable = object : Runnable {
            override fun run() {
                if (phase != DiarySurfacePhase.FADING_REPLY) {
                    setFastModeActive(false)
                    return
                }
                val alpha = steps[idx]
                drawParchmentBackground()
                if (alpha > 0) {
                    val canvas = backingCanvas
                    if (canvas != null) {
                        for ((path, color) in snapshot) {
                            drawSynthesizedPath(canvas, path, color, alpha)
                        }
                    }
                }
                presentToSurface()
                idx++
                if (idx < steps.size) {
                    mainHandler.postDelayed(this, 175L)
                } else {
                    drawnReplyPaths.clear()
                    setFastModeActive(false)
                    BooxEpdController.setPartialDrawingMode(this@RiddleDiarySurfaceView)
                    BooxEpdController.fullRefresh(this@RiddleDiarySurfaceView, force = true)
                    phase = DiarySurfacePhase.WRITING
                    mainHandler.postDelayed({ setRawDrawingEnabled(true) }, 100L)
                }
            }
        }
        mainHandler.post(stepRunnable)
    }

    private fun scheduleNextReplayFrame() {
        Choreographer.getInstance().postFrameCallback(replayFrameCallback)
    }

    private val replayFrameCallback = Choreographer.FrameCallback { frameTimeNanos ->
        if (!replayRunning) return@FrameCallback
        val targetDelayMs = activeReplay?.stepDelayMs
            ?: replayQueue.peekFirst()?.stepDelayMs
            ?: DEFAULT_REPLAY_STEP_DELAY_MS
        if (!shouldAdvanceReplayFrame(lastReplayFrameNanos, frameTimeNanos, targetDelayMs)) {
            scheduleNextReplayFrame()
            return@FrameCallback
        }
        lastReplayFrameNanos = frameTimeNanos
        runReplayTick()
    }

    private fun runReplayTick() {
        if (!replayRunning) return
        val canvas = backingCanvas
        if (canvas == null || !surfaceReady) {
            replayRunning = false
            return
        }

        if (activeReplay == null) {
            activeReplay = replayQueue.pollFirst()
            activeReplayPointIdx = 1
            if (activeReplay == null) {
                replayRunning = false
                if (phase == DiarySurfacePhase.CONJURED || phase == DiarySurfacePhase.GUIDE) {
                    BooxEpdController.setRegalReadingMode(this)
                }
                onReplyQueueDrained?.invoke()
                return
            }
            val current = activeReplay!!
            drawnReplyPaths.add(current.path to current.color)
            if (current.path.points.size == 1) {
                val pt = current.path.points[0]
                inkPaint.color = current.color
                inkPaint.alpha = 255
                inkPaint.strokeWidth = max(current.path.strokeWidth, minInkWidthPx())
                canvas.drawPoint(pt.x, pt.y, inkPaint)
                val pad = 12
                presentToSurface(
                    Rect(
                        (pt.x.toInt() - pad).coerceIn(0, width),
                        (pt.y.toInt() - pad).coerceIn(0, height),
                        (pt.x.toInt() + pad).coerceIn(0, width),
                        (pt.y.toInt() + pad).coerceIn(0, height),
                    )
                )
                activeReplay = null
                scheduleNextReplayFrame()
                return
            }
        }

        val current = activeReplay!!
        val pts = current.path.points
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        val minWidth = minInkWidthPx()

        inkPaint.color = current.color
        inkPaint.alpha = 255
        var drawn = 0
        while (activeReplayPointIdx < pts.size && drawn < current.segmentsPerTick) {
            val idx = activeReplayPointIdx
            val p0 = pts[idx - 1]
            val p1 = pts[idx]
            inkPaint.strokeWidth = max(current.path.strokeWidth * (0.65f + p1.pressure * 0.55f), minWidth)
            if (pts.size == 2) {
                canvas.drawLine(p0.x, p0.y, p1.x, p1.y, inkPaint)
                minX = min(minX, min(p0.x, p1.x))
                minY = min(minY, min(p0.y, p1.y))
                maxX = max(maxX, max(p0.x, p1.x))
                maxY = max(maxY, max(p0.y, p1.y))
            } else {
                if (idx == 1) {
                    val midX = (p0.x + p1.x) * 0.5f
                    val midY = (p0.y + p1.y) * 0.5f
                    canvas.drawLine(p0.x, p0.y, midX, midY, inkPaint)
                    minX = min(minX, min(p0.x, midX))
                    minY = min(minY, min(p0.y, midY))
                    maxX = max(maxX, max(p0.x, midX))
                    maxY = max(maxY, max(p0.y, midY))
                } else {
                    val pPrev2 = pts[idx - 2]
                    val m1x = (pPrev2.x + p0.x) * 0.5f
                    val m1y = (pPrev2.y + p0.y) * 0.5f
                    val m2x = (p0.x + p1.x) * 0.5f
                    val m2y = (p0.y + p1.y) * 0.5f
                    segmentPath.rewind()
                    segmentPath.moveTo(m1x, m1y)
                    segmentPath.quadTo(p0.x, p0.y, m2x, m2y)
                    canvas.drawPath(segmentPath, inkPaint)
                    minX = min(minX, min(m1x, min(p0.x, m2x)))
                    minY = min(minY, min(m1y, min(p0.y, m2y)))
                    maxX = max(maxX, max(m1x, max(p0.x, m2x)))
                    maxY = max(maxY, max(m1y, max(p0.y, m2y)))
                }
                if (idx == pts.size - 1) {
                    val midX = (p0.x + p1.x) * 0.5f
                    val midY = (p0.y + p1.y) * 0.5f
                    canvas.drawLine(midX, midY, p1.x, p1.y, inkPaint)
                    minX = min(minX, min(midX, p1.x))
                    minY = min(minY, min(midY, p1.y))
                    maxX = max(maxX, max(midX, p1.x))
                    maxY = max(maxY, max(midY, p1.y))
                }
            }
            activeReplayPointIdx++
            drawn++
        }

        if (drawn > 0) {
            val pad = (max(current.path.strokeWidth, minWidth) * 3f).toInt() + 10
            val dirty = Rect(
                (minX.toInt() - pad).coerceIn(0, width),
                (minY.toInt() - pad).coerceIn(0, height),
                (maxX.toInt() + pad).coerceIn(0, width),
                (maxY.toInt() + pad).coerceIn(0, height),
            )
            presentToSurface(dirty)
        }

        if (activeReplayPointIdx >= pts.size) {
            activeReplay = null
        }
        scheduleNextReplayFrame()
    }

    private fun scheduleBooxPenInit(delayMs: Long = 140L) {
        mainHandler.removeCallbacks(initBooxPenRunnable)
        mainHandler.postDelayed(initBooxPenRunnable, delayMs)
    }

    private fun initBooxPenIfAvailable() {
        mainHandler.removeCallbacks(initBooxPenRunnable)
        if (!surfaceReady || !BooxEpdController.isBooxDevice || width <= 0 || height <= 0) return
        if (booxAdapter != null) return
        val session = rawSession
        val adapter = BooxPenAdapter(
            surfaceView = this,
            onRawEventConfirmed = {},
            onStrokeCompleted = { pts ->
                lastPenContactUptimeMs = SystemClock.uptimeMillis()
                post {
                    if (session != rawSession) return@post
                    if (phase != DiarySurfacePhase.WRITING) return@post
                    commitPointsAsUserStroke(pts)
                }
            },
            onLiveErasePoints = { pts ->
                lastPenContactUptimeMs = SystemClock.uptimeMillis()
                post {
                    if (session == rawSession && phase == DiarySurfacePhase.WRITING) {
                        eraseAlongPoints(pts)
                    }
                }
            }
        )
        adapter.open(
            emptyList(),
            effectivePenStrokeWidth(),
            ToolMode.PEN,
            phase == DiarySurfacePhase.WRITING && !menuOpen,
            activeUserInkColor()
        )
        booxAdapter = adapter
    }

    private fun setRawDrawingEnabled(enabled: Boolean) {
        // An open menu keeps hardware ink off; closing it turns ink back on (see setMenuOpen).
        if (enabled && menuOpen) return
        if (booxAdapter == null && enabled) {
            initBooxPenIfAvailable()
        } else {
            booxAdapter?.setEnabled(enabled)
        }
    }

    private fun closeRawDrawing() {
        directContactActive = false
        mainHandler.removeCallbacks(initBooxPenRunnable)
        rawSession++
        booxAdapter?.close()
        booxAdapter = null
    }

    private fun clearHoverPreview(redraw: Boolean) {
        if (!hoverEraserActive) return
        val prev = hoverRect
        hoverEraserActive = false
        hoverRect = null
        if (redraw && surfaceReady && prev != null && !prev.isEmpty) {
            presentToSurface(prev)
        }
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        var stylusIdx = -1
        for (i in 0 until event.pointerCount) {
            val tt = event.getToolType(i)
            if (tt == MotionEvent.TOOL_TYPE_STYLUS || tt == MotionEvent.TOOL_TYPE_ERASER) {
                stylusIdx = i
                break
            }
        }
        if (stylusIdx < 0) return super.onHoverEvent(event)
        val toolType = event.getToolType(stylusIdx)
        val hx = event.getX(stylusIdx)
        val hy = event.getY(stylusIdx)

        val isEraserHover = toolType == MotionEvent.TOOL_TYPE_ERASER ||
            (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0

        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                if (phase == DiarySurfacePhase.WRITING && isEraserHover) {
                    val movedEnough = !hoverEraserActive ||
                        (hypot(hx - hoverX, hy - hoverY) >= 4f &&
                            event.eventTime - lastHoverDrawMs >= 32L)
                    if (movedEnough) {
                        val prev = hoverRect
                        hoverEraserActive = true
                        hoverX = hx
                        hoverY = hy
                        hoverAlpha = TiltStrokeRenderer.hoverRingAlpha(
                            event.getAxisValue(MotionEvent.AXIS_DISTANCE, stylusIdx)
                        )
                        lastHoverDrawMs = event.eventTime
                        val pad = (eraserRadius + hoverRingPaint.strokeWidth * 2f + 6f).toInt()
                        val curr = Rect(
                            (hoverX.toInt() - pad).coerceIn(0, width),
                            (hoverY.toInt() - pad).coerceIn(0, height),
                            (hoverX.toInt() + pad).coerceIn(0, width),
                            (hoverY.toInt() + pad).coerceIn(0, height)
                        )
                        hoverRect = curr
                        val dirty = Rect(curr)
                        if (prev != null && !prev.isEmpty) dirty.union(prev)
                        presentToSurface(dirty)
                    }
                } else if (hoverEraserActive) {
                    clearHoverPreview(redraw = true)
                }
                return true
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                clearHoverPreview(redraw = true)
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onHoverEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // A quick 5-finger tap leaves the diary (as in MaximeRivest/riddle). Only fingers count,
        // and it fires on release within a short time, so a palm resting on the page cannot trigger it.
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN && event.pointerCount >= 5 &&
            (0 until event.pointerCount).all { event.getToolType(it) == MotionEvent.TOOL_TYPE_FINGER }
        ) {
            fiveFingerDownAtMs = SystemClock.uptimeMillis()
            return true
        }
        if (fiveFingerDownAtMs != 0L) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                val quick = event.actionMasked == MotionEvent.ACTION_UP &&
                    SystemClock.uptimeMillis() - fiveFingerDownAtMs <= FIVE_FINGER_TAP_MS
                fiveFingerDownAtMs = 0L
                if (quick) onExitGesture?.invoke()
            }
            return true
        }

        // While a menu covers the page nothing is drawn, erased or woken; the menu closes from its own controls.
        if (menuOpen) return true

        val toolType = event.getToolType(0)
        val isStylus = toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER
        val isEraserTip = toolType == MotionEvent.TOOL_TYPE_ERASER ||
            (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0

        if (!isStylus && !allowFingerDrawing) {
            return true
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                directContactActive = true
                lastPenContactUptimeMs = SystemClock.uptimeMillis()
            }
            MotionEvent.ACTION_MOVE -> lastPenContactUptimeMs = SystemClock.uptimeMillis()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                directContactActive = false
                lastPenContactUptimeMs = SystemClock.uptimeMillis()
            }
        }

        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            clearHoverPreview(redraw = true)
            if (isStylus) parent?.requestDisallowInterceptTouchEvent(true)
        }

        // Pen-down during DRINKING cancels the auto-commit and restores the user's strokes!
        if (event.actionMasked == MotionEvent.ACTION_DOWN && phase == DiarySurfacePhase.DRINKING) {
            stopAllAnimations()
            if (drinkingSnapshot.isNotEmpty()) {
                userStrokes.clear()
                userStrokes.addAll(drinkingSnapshot)
                drinkingSnapshot = emptyList()
            }
            phase = DiarySurfacePhase.WRITING
            BooxEpdController.setPartialDrawingMode(this)
            drawParchmentBackground()
            redrawUserStrokes(alpha = 255)
            presentToSurface()
            setRawDrawingEnabled(true)
            onCancelDrinking?.invoke()
        }

        // Touching the pen during linger, fade, conjured memory, or guide wakes today's blank page
        if (event.actionMasked == MotionEvent.ACTION_DOWN &&
            phase in setOf(
                DiarySurfacePhase.LINGERING,
                DiarySurfacePhase.FADING_REPLY,
                DiarySurfacePhase.CONJURED,
                DiarySurfacePhase.GUIDE
            )
        ) {
            resetToBlankWritingPage(triggerFullRefresh = false)
            onPenWakeFromOverlay?.invoke()
        }

        if (phase != DiarySurfacePhase.WRITING) return true

        val rawHandlingStylus = booxAdapter?.let { it.isOpen && it.isEnabled && it.hasConfirmedRawInput } == true
        if (rawHandlingStylus && isStylus) return true

        if (isEraserTip) {
            val pt = InkPoint(event.x, event.y, 1f, event.eventTime)
            if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_MOVE) {
                eraseAlongPoints(listOf(pt))
            }
            return true
        }

        handleDirectDrawTouch(event)
        return true
    }

    private fun handleDirectDrawTouch(event: MotionEvent) {
        val (tx, ty) = TiltStrokeRenderer.tiltFromMotionEvent(event)
        val pt = InkPoint(
            x = event.x,
            y = event.y,
            pressure = event.pressure.coerceIn(0.15f, 1.0f),
            timestamp = event.eventTime,
            tiltX = tx,
            tiltY = ty
        )
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePoints.clear()
                activePoints.add(pt)
            }
            MotionEvent.ACTION_MOVE -> {
                if (activePoints.isEmpty()) return
                val startIdx = (activePoints.size - 1).coerceAtLeast(0)
                for (h in 0 until event.historySize) {
                    val (htx, hty) = TiltStrokeRenderer.historicalTiltFromMotionEvent(event, h)
                    activePoints.add(
                        InkPoint(
                            x = event.getHistoricalX(h),
                            y = event.getHistoricalY(h),
                            pressure = event.getHistoricalPressure(h).coerceIn(0.15f, 1.0f),
                            timestamp = event.getHistoricalEventTime(h),
                            tiltX = htx,
                            tiltY = hty
                        )
                    )
                }
                activePoints.add(pt)
                val dirty = drawIncrementalUserSegments(startIdx)
                presentToSurface(dirty)
            }
            MotionEvent.ACTION_UP -> {
                if (activePoints.isEmpty()) return
                val startIdx = (activePoints.size - 1).coerceAtLeast(0)
                activePoints.add(pt)
                val dirty = drawIncrementalUserSegments(startIdx, finalizeStroke = true)
                val committed = activePoints.toList()
                activePoints.clear()
                commitPointsAsUserStroke(committed, alreadyDrawn = true, dirtyRect = dirty)
            }
            MotionEvent.ACTION_CANCEL -> {
                activePoints.clear()
                drawParchmentBackground()
                redrawUserStrokes(255)
                presentToSurface()
            }
        }
    }

    private fun strokeDirtyRect(stroke: VectorStroke): Rect? {
        if (stroke.points.isEmpty() || width <= 0 || height <= 0) return null
        val b = stroke.bounds()
        val pad = TiltStrokeRenderer.dirtyRectPadding(stroke.tool, max(stroke.strokeWidth, minInkWidthPx()))
        val left = (floor(b.left).toInt() - pad).coerceIn(0, width)
        val top = (floor(b.top).toInt() - pad).coerceIn(0, height)
        val right = (ceil(b.right).toInt() + pad).coerceIn(0, width)
        val bottom = (ceil(b.bottom).toInt() + pad).coerceIn(0, height)
        if (right <= left || bottom <= top) return null
        return Rect(left, top, right, bottom)
    }

    private fun commitPointsAsUserStroke(
        points: List<InkPoint>,
        alreadyDrawn: Boolean = false,
        dirtyRect: Rect? = null,
    ) {
        if (points.isEmpty()) return
        val hadHint = showEmptyHint
        showEmptyHint = false
        val stroke = VectorStroke(
            pageId = "riddle-live",
            points = points,
            strokeWidth = effectivePenStrokeWidth(),
            color = activeUserInkColor(),
            tool = ToolMode.PEN
        )
        userStrokes.add(stroke)
        if (hadHint) {
            drawParchmentBackground()
            redrawUserStrokes(255)
            presentToSurface()
        } else {
            if (!alreadyDrawn) {
                backingCanvas?.let { drawStrokeOnCanvas(it, stroke, inkPaint, 255) }
            }
            val effectiveDirty = dirtyRect ?: strokeDirtyRect(stroke)
            presentToSurface(effectiveDirty)
        }
        onUserStrokeCommitted?.invoke(stroke, userStrokes.toList())
    }

    private fun eraseAlongPoints(erasePts: List<InkPoint>, radius: Float = eraserRadius) {
        if (erasePts.isEmpty() || userStrokes.isEmpty()) return
        var eMinX = Float.MAX_VALUE
        var eMinY = Float.MAX_VALUE
        var eMaxX = -Float.MAX_VALUE
        var eMaxY = -Float.MAX_VALUE
        for (ep in erasePts) {
            if (ep.x < eMinX) eMinX = ep.x
            if (ep.y < eMinY) eMinY = ep.y
            if (ep.x > eMaxX) eMaxX = ep.x
            if (ep.y > eMaxY) eMaxY = ep.y
        }
        val radiusSq = radius * radius

        val toRemove = ArrayList<VectorStroke>()
        for (stroke in userStrokes) {
            if (!stroke.boundsIntersects(eMinX, eMinY, eMaxX, eMaxY, radius)) continue
            var hit = false
            for (ep in erasePts) {
                if (erasePts.size > 1 && !stroke.boundsIntersects(ep.x, ep.y, ep.x, ep.y, radius)) continue
                for (sp in stroke.points) {
                    val dx = sp.x - ep.x
                    val dy = sp.y - ep.y
                    if (dx * dx + dy * dy <= radiusSq) {
                        hit = true
                        break
                    }
                }
                if (hit) break
            }
            if (hit) toRemove.add(stroke)
        }
        if (toRemove.isNotEmpty()) {
            val unionDirty = Rect()
            for (s in toRemove) {
                strokeDirtyRect(s)?.let { r ->
                    if (unionDirty.isEmpty) unionDirty.set(r) else unionDirty.union(r)
                }
            }
            val removeSet = toRemove.mapTo(HashSet(toRemove.size)) { it.id }
            userStrokes.removeAll { it.id in removeSet }
            if (!unionDirty.isEmpty) {
                redrawBackingRegion(unionDirty)
                presentToSurface(unionDirty)
            } else {
                drawParchmentBackground()
                redrawUserStrokes(255)
                presentToSurface()
            }
            onUserStrokesErased?.invoke(userStrokes.toList())
        }
    }

    private fun redrawBackingRegion(dirty: Rect) {
        val canvas = backingCanvas ?: return
        canvas.save()
        canvas.clipRect(dirty)
        drawParchmentBackground()
        val left = dirty.left.toFloat()
        val top = dirty.top.toFloat()
        val right = dirty.right.toFloat()
        val bottom = dirty.bottom.toFloat()
        for (s in userStrokes) {
            val pad = max(s.strokeWidth, minInkWidthPx()) * 3.5f + 12f
            if (!s.boundsIntersects(left, top, right, bottom, pad)) continue
            drawStrokeOnCanvas(canvas, s, inkPaint, 255)
        }
        canvas.restore()
    }

    private fun ensureBackingBitmap() {
        if (width <= 0 || height <= 0) return
        val existing = backingBitmap
        if (existing != null && !existing.isRecycled && existing.width == width && existing.height == height) return
        existing?.recycle()
        // RGB_565 halves RAM (9.2 MB vs 18.4 MB) and blit bandwidth on the 1860x2480 Kaleido 3 display
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
        backingBitmap = bmp
        backingCanvas = Canvas(bmp)
    }

    private fun effectivePenStrokeWidth(): Float =
        InkPalette.effectivePenStrokeWidth(strokeWidth, paperColorMode)

    private fun minInkWidthPx(): Float =
        InkPalette.minInkWidthPx(paperColorMode)

    private fun activeUserInkColor(): Int =
        if (InkPalette.isPureWhite(paperColorMode)) PURE_WHITE_USER_INK else USER_INK_COLOR

    private fun applyPaperPalette() {
        val pureWhite = InkPalette.isPureWhite(paperColorMode)
        val colors = InkPalette.colorsFor(paperColorMode)
        rulingPaint.color = colors.ruledLineArgb
        rulingDotPaint.color = colors.dotArgb
        borderPaint.color = if (pureWhite) PURE_WHITE_BORDER else PARCHMENT_BORDER
        whisperPaint.color = if (pureWhite) Color.parseColor("#525252") else Color.parseColor("#6F685C")
        hintTextPaint.color = if (pureWhite) Color.parseColor("#525252") else Color.parseColor("#7A7367")
        hoverRingPaint.color = if (pureWhite) Color.parseColor("#333333") else Color.parseColor("#4A443A")
    }

    private fun redrawCurrentScene() {
        drawParchmentBackground()
        if (userStrokes.isEmpty() && drawnReplyPaths.isEmpty() && showEmptyHint) {
            drawEmptyHint()
        }
        redrawUserStrokes(255)
        val canvas = backingCanvas
        if (canvas != null && drawnReplyPaths.isNotEmpty()) {
            for ((path, color) in drawnReplyPaths) {
                drawSynthesizedPath(canvas, path, color, 255)
            }
        }
    }

    private fun drawParchmentBackground() {
        val canvas = backingCanvas ?: return
        canvas.drawColor(backgroundColorFor(paperColorMode))
        if (width > 120 && height > 120) {
            val inset = PAGE_INSET
            canvas.drawRect(inset, inset, width - inset, height - inset, borderPaint)
            drawPaperRuling(canvas, inset)
        }
    }

    /** Spacing of the ruled lines, or null when the page has no lines to write on. */
    fun ruledLineSpacing(): Float? =
        if (paperTemplate == "lined" || paperTemplate == "grid") rulingSpacing() else null

    /** The first ruled line at or below [y], as a writing baseline sitting just on the line. */
    fun snapToRuledBaseline(y: Float): Float {
        val spacing = ruledLineSpacing() ?: return y
        val first = PAGE_INSET + spacing
        val k = kotlin.math.ceil(((y - first) / spacing).toDouble()).toInt().coerceAtLeast(0)
        return first + k * spacing - RULED_BASELINE_LIFT
    }

    private fun rulingSpacing(): Float = (46f * resources.displayMetrics.density).coerceAtLeast(44f)

    /** Lined, grid or dot ruling inside the page border, matching the notebook's spacing. */
    private fun drawPaperRuling(canvas: Canvas, inset: Float) {
        val density = resources.displayMetrics.density
        val spacing = rulingSpacing()
        val pad = inset + 16f * density
        val left = pad
        val right = width - pad
        val top = inset + spacing
        val bottom = height - pad
        when (paperTemplate) {
            "lined" -> {
                var y = top
                while (y < bottom) {
                    canvas.drawLine(left, y, right, y, rulingPaint)
                    y += spacing
                }
            }
            "grid" -> {
                var y = top
                while (y < bottom) {
                    canvas.drawLine(left, y, right, y, rulingPaint)
                    y += spacing
                }
                var x = left
                while (x <= right) {
                    canvas.drawLine(x, inset + spacing, x, bottom, rulingPaint)
                    x += spacing
                }
            }
            "dot" -> {
                val r = (1.5f * density).coerceAtLeast(2.4f)
                var y = top
                while (y < bottom) {
                    var x = left
                    while (x <= right) {
                        canvas.drawCircle(x, y, r, rulingDotPaint)
                        x += spacing
                    }
                    y += spacing
                }
            }
            else -> Unit // blank
        }
    }

    private fun drawEmptyHint() {
        val canvas = backingCanvas ?: return
        if (width <= 0 || height <= 0) return
        canvas.drawText(
            "Write on the page, then rest your pen…",
            width / 2f,
            height * 0.46f,
            hintTextPaint
        )
    }

    private fun redrawUserStrokes(alpha: Int) {
        val canvas = backingCanvas ?: return
        for (s in userStrokes) {
            drawStrokeOnCanvas(canvas, s, inkPaint, alpha)
        }
    }

    private fun drawIncrementalUserSegments(fromIndex: Int, finalizeStroke: Boolean = false): Rect? {
        val canvas = backingCanvas ?: return null
        val count = activePoints.size
        if (count == 0) return null
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var drew = false

        fun include(x: Float, y: Float) {
            minX = min(minX, x)
            minY = min(minY, y)
            maxX = max(maxX, x)
            maxY = max(maxY, y)
            drew = true
        }

        val baseWidth = effectivePenStrokeWidth()
        val minWidth = minInkWidthPx()
        val inkColor = activeUserInkColor()

        if (count == 1) {
            if (finalizeStroke) {
                val p0 = activePoints[0]
                TiltStrokeRenderer.drawSinglePoint(
                    canvas, inkPaint, ToolMode.PEN, baseWidth, inkColor, p0, minWidthPx = minWidth
                )
                include(p0.x, p0.y)
            }
        } else {
            if (fromIndex <= 0 && count >= 2) {
                val p0 = activePoints[0]
                val p1 = activePoints[1]
                val midX = (p0.x + p1.x) * 0.5f
                val midY = (p0.y + p1.y) * 0.5f
                TiltStrokeRenderer.drawLineSegment(
                    canvas, inkPaint, ToolMode.PEN, baseWidth, inkColor,
                    p0.x, p0.y, midX, midY, p0, p0, minWidthPx = minWidth
                )
                include(p0.x, p0.y)
                include(midX, midY)
            }
            val startIdx = max(2, fromIndex + 1)
            for (i in startIdx until count) {
                val pPrev2 = activePoints[i - 2]
                val pCtrl = activePoints[i - 1]
                val pCurr = activePoints[i]
                val m1x = (pPrev2.x + pCtrl.x) * 0.5f
                val m1y = (pPrev2.y + pCtrl.y) * 0.5f
                val m2x = (pCtrl.x + pCurr.x) * 0.5f
                val m2y = (pCtrl.y + pCurr.y) * 0.5f
                TiltStrokeRenderer.drawQuadSegment(
                    canvas, inkPaint, segmentPath, ToolMode.PEN, baseWidth, inkColor,
                    m1x, m1y, pCtrl, m2x, m2y, pPrev2, minWidthPx = minWidth
                )
                include(m1x, m1y)
                include(pCtrl.x, pCtrl.y)
                include(m2x, m2y)
            }
            if (finalizeStroke) {
                val prev = activePoints[count - 2]
                val last = activePoints[count - 1]
                val midX = (prev.x + last.x) * 0.5f
                val midY = (prev.y + last.y) * 0.5f
                TiltStrokeRenderer.drawLineSegment(
                    canvas, inkPaint, ToolMode.PEN, baseWidth, inkColor,
                    midX, midY, last.x, last.y, prev, last, minWidthPx = minWidth
                )
                include(midX, midY)
                include(last.x, last.y)
            }
        }

        if (!drew) return null
        val pad = TiltStrokeRenderer.dirtyRectPadding(ToolMode.PEN, max(baseWidth, minWidth))
        val left = (floor(minX).toInt() - pad).coerceIn(0, width)
        val top = (floor(minY).toInt() - pad).coerceIn(0, height)
        val right = (ceil(maxX).toInt() + pad).coerceIn(0, width)
        val bottom = (ceil(maxY).toInt() + pad).coerceIn(0, height)
        if (right <= left || bottom <= top) return null
        return Rect(left, top, right, bottom)
    }

    private fun drawStrokeOnCanvas(canvas: Canvas, stroke: VectorStroke, paint: Paint, alpha: Int) {
        val pts = stroke.points
        val count = pts.size
        if (count == 0) return
        val minWidth = minInkWidthPx()
        if (count == 1) {
            TiltStrokeRenderer.drawSinglePoint(
                canvas, paint, stroke.tool, stroke.strokeWidth, stroke.color, pts[0],
                baseAlpha = alpha, minWidthPx = minWidth
            )
            return
        }
        if (count == 2) {
            TiltStrokeRenderer.drawSegment(
                canvas, paint, stroke.tool, stroke.strokeWidth, stroke.color, pts[0], pts[1],
                baseAlpha = alpha, minWidthPx = minWidth
            )
            return
        }
        val p0 = pts[0]
        val p1 = pts[1]
        var prevMidX = (p0.x + p1.x) * 0.5f
        var prevMidY = (p0.y + p1.y) * 0.5f
        TiltStrokeRenderer.drawLineSegment(
            canvas, paint, stroke.tool, stroke.strokeWidth, stroke.color,
            p0.x, p0.y, prevMidX, prevMidY, p0, p0, baseAlpha = alpha, minWidthPx = minWidth
        )

        for (i in 1 until count - 1) {
            val prev = pts[i - 1]
            val ctrl = pts[i]
            val next = pts[i + 1]
            val nextMidX = (ctrl.x + next.x) * 0.5f
            val nextMidY = (ctrl.y + next.y) * 0.5f
            TiltStrokeRenderer.drawQuadSegment(
                canvas, paint, segmentPath, stroke.tool, stroke.strokeWidth, stroke.color,
                prevMidX, prevMidY, ctrl, nextMidX, nextMidY, prev, baseAlpha = alpha, minWidthPx = minWidth
            )
            prevMidX = nextMidX
            prevMidY = nextMidY
        }

        val prev = pts[count - 2]
        val last = pts[count - 1]
        TiltStrokeRenderer.drawLineSegment(
            canvas, paint, stroke.tool, stroke.strokeWidth, stroke.color,
            prevMidX, prevMidY, last.x, last.y, prev, last, baseAlpha = alpha, minWidthPx = minWidth
        )
    }

    private fun drawSynthesizedPath(canvas: Canvas, path: SynthesizedPath, color: Int, alpha: Int) {
        val pts = path.points
        val count = pts.size
        if (count == 0) return
        val minWidth = minInkWidthPx()
        inkPaint.color = color
        inkPaint.alpha = alpha
        if (count == 1) {
            inkPaint.strokeWidth = max(path.strokeWidth, minWidth)
            canvas.drawPoint(pts[0].x, pts[0].y, inkPaint)
            return
        }
        if (count == 2) {
            inkPaint.strokeWidth = max(path.strokeWidth * (0.65f + pts[1].pressure * 0.55f), minWidth)
            canvas.drawLine(pts[0].x, pts[0].y, pts[1].x, pts[1].y, inkPaint)
            return
        }
        val p0 = pts[0]
        val p1 = pts[1]
        var prevMidX = (p0.x + p1.x) * 0.5f
        var prevMidY = (p0.y + p1.y) * 0.5f
        inkPaint.strokeWidth = max(path.strokeWidth * (0.65f + p0.pressure * 0.55f), minWidth)
        canvas.drawLine(p0.x, p0.y, prevMidX, prevMidY, inkPaint)

        for (i in 1 until count - 1) {
            val ctrl = pts[i]
            val next = pts[i + 1]
            val nextMidX = (ctrl.x + next.x) * 0.5f
            val nextMidY = (ctrl.y + next.y) * 0.5f
            inkPaint.strokeWidth = max(path.strokeWidth * (0.65f + ctrl.pressure * 0.55f), minWidth)
            segmentPath.rewind()
            segmentPath.moveTo(prevMidX, prevMidY)
            segmentPath.quadTo(ctrl.x, ctrl.y, nextMidX, nextMidY)
            canvas.drawPath(segmentPath, inkPaint)
            prevMidX = nextMidX
            prevMidY = nextMidY
        }

        val last = pts[count - 1]
        inkPaint.strokeWidth = max(path.strokeWidth * (0.65f + last.pressure * 0.55f), minWidth)
        canvas.drawLine(prevMidX, prevMidY, last.x, last.y, inkPaint)
    }

    private fun presentToSurface(dirty: Rect? = null) {
        if (!surfaceReady) return
        val bmp = backingBitmap ?: return
        val lockRect = if (dirty != null && !dirty.isEmpty) Rect(dirty) else null
        val canvas = try {
            if (lockRect != null) holder.lockCanvas(lockRect) else holder.lockCanvas()
        } catch (_: Exception) {
            null
        } ?: return
        try {
            if (lockRect != null && lockRect.intersect(0, 0, bmp.width, bmp.height)) {
                canvas.drawBitmap(bmp, lockRect, lockRect, null)
            } else {
                canvas.drawBitmap(bmp, 0f, 0f, null)
            }
            if (hoverEraserActive) {
                hoverRingPaint.alpha = hoverAlpha
                canvas.drawCircle(hoverX, hoverY, eraserRadius, hoverRingPaint)
            }
        } finally {
            runCatching { holder.unlockCanvasAndPost(canvas) }
        }
    }
}

private const val FIVE_FINGER_TAP_MS = 400L

private const val PAGE_INSET = 22f
// Handwriting sits on the line, not through it.
private const val RULED_BASELINE_LIFT = 4f
