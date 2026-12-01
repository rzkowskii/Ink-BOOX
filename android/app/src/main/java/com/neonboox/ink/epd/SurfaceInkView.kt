package com.neonboox.ink.epd

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.neonboox.ink.ai.SettingsStore
import com.neonboox.ink.ink.InkPoint
import com.neonboox.ink.ink.TiltStrokeRenderer
import com.neonboox.ink.ink.ToolMode
import com.neonboox.ink.ink.VectorStroke
import com.neonboox.ink.ui.InkPalette
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Dedicated native SurfaceView for low-latency pen rendering on BOOX e-paper.
 * Uses ONYX TouchHelper raw hardware drawing when confirmed active on BOOX hardware,
 * and falls back seamlessly to pressure-sensitive dirty-rect Android MotionEvent rendering.
 */
class SurfaceInkView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : SurfaceView(context, attrs), SurfaceHolder.Callback {

    data class Viewport(val scale: Float = 1f, val panX: Float = 0f, val panY: Float = 0f)

    fun viewport(): Viewport = Viewport(scaleFactor, panX, panY)

    var pageId: String = ""
        private set
    var currentTool: ToolMode = ToolMode.DEFAULT_PEN
        set(value) {
            if (field == value) return
            field = value
            if (value != ToolMode.LASSO) clearSelection()
            clearHoverPreviewOnly(redraw = true)
            booxAdapter?.updateTool(value, hardwareStrokeWidth(), strokeColor)
            updateRawDrawingEnabled()
        }
    var strokeWidth: Float = 3.2f
        set(value) {
            if (field == value) return
            field = value
            booxAdapter?.updateTool(currentTool, hardwareStrokeWidth(), strokeColor)
        }
    var strokeColor: Int = InkPalette.WarmColors.inkBlackArgb
        set(value) {
            if (field == value) return
            field = value
            booxAdapter?.updateTool(currentTool, hardwareStrokeWidth(), value)
        }
    var allowFingerDrawing: Boolean = false
    var paperColor: Int = InkPalette.WarmColors.paperArgb
    var paperColorMode: String = SettingsStore.PAPER_MODE_WARM
        set(value) {
            val normalized = if (InkPalette.isPureWhite(value)) {
                SettingsStore.PAPER_MODE_PURE_WHITE
            } else {
                SettingsStore.PAPER_MODE_WARM
            }
            if (field == normalized) return
            field = normalized
            val colors = InkPalette.colorsFor(normalized)
            paperColor = colors.paperArgb
            if (strokeColor == InkPalette.WarmColors.inkBlackArgb ||
                strokeColor == InkPalette.PureWhiteColors.inkBlackArgb ||
                strokeColor == Color.BLACK
            ) {
                strokeColor = colors.inkBlackArgb
            }
            ruledPaint.color = colors.ruledLineArgb
            dotPaint.color = colors.dotArgb
            marginPaint.color = colors.marginGuideArgb
            templateCacheKey = null
            booxAdapter?.updateTool(currentTool, hardwareStrokeWidth(), strokeColor)
            if (surfaceReady) {
                val wasRaw = booxAdapter?.isEnabled == true
                if (wasRaw) booxAdapter?.setEnabled(false)
                ensureBackingBitmap()
                redrawBackingFromStrokes()
                presentToSurface()
                BooxEpdController.fullRefresh(this, force = true)
                if (wasRaw) updateRawDrawingEnabled()
            }
        }
    var paperTemplate: String = "lined" // "lined" | "blank" | "grid" | "dot"
        set(value) {
            if (field != value) {
                field = value
                if (surfaceReady) {
                    val wasRaw = booxAdapter?.isEnabled == true
                    if (wasRaw) booxAdapter?.setEnabled(false)
                    ensureBackingBitmap()
                    redrawBackingFromStrokes()
                    presentToSurface()
                    BooxEpdController.fullRefresh(this, force = true)
                    if (wasRaw) updateRawDrawingEnabled()
                }
            }
        }
    var showMarginGuide: Boolean = true
    var useBooxHardwareRawDrawing: Boolean = true
    var eraserRadius: Float = 26f

    var onStrokeCommitted: ((VectorStroke) -> Unit)? = null
    /** Second argument is the erase gesture id (0 = none): batches with the same id are one undo step. */
    var onStrokesErased: ((List<VectorStroke>, Long) -> Unit)? = null
    var onLassoCompleted: ((List<VectorStroke>) -> Unit)? = null
    var onLassoMoved: ((Set<String>, Float, Float) -> Unit)? = null
    var onPenPathChanged: ((String) -> Unit)? = null
    var onViewportChanged: ((Viewport) -> Unit)? = null
    var onStylusHoverChanged: ((Boolean) -> Unit)? = null

    private data class TemplateCacheKey(
        val width: Int,
        val height: Int,
        val paperColor: Int,
        val paperTemplate: String,
        val showMarginGuide: Boolean,
        val scaleFactor: Float,
        val panX: Float,
        val panY: Float,
    )

    private val strokes = ArrayList<VectorStroke>()
    // The view model publishes a new list for every stroke-content change.
    private var syncedStrokes: List<VectorStroke>? = null
    private val recentlyCommitted = HashMap<String, Long>()
    private var backingBitmap: Bitmap? = null
    private var backingCanvas: Canvas? = null
    private var templateBitmap: Bitmap? = null
    private var templateCacheKey: TemplateCacheKey? = null
    private var surfaceReady = false
    private var rawSession = 0
    private var overlayOpen = false
    private var booxAdapter: BooxPenAdapter? = null
    private var excludeRects: List<Rect> = emptyList()

    // Wacom EMR hover & side-button state
    private var isStylusHovering = false
    private var hoverPreviewActive = false
    private var hoverPreviewX = 0f
    private var hoverPreviewY = 0f
    private var hoverPreviewAlpha = 160
    private var hoverPreviewIsLasso = false
    private var hoverPreviewRect: Rect? = null
    private var lastHoverDrawTimeMs = 0L
    private var secondaryButtonHeldInHover = false
    private var secondaryButtonLassoActive = false
    private val hoverTimeoutRunnable = Runnable { clearHoverState(redraw = true) }

    private var lastDirectErasePoint: InkPoint? = null
    private var lastRawErasePoint: InkPoint? = null
    private val pendingRawErasePoints = ArrayList<InkPoint>()
    private val rawEraseFrame = Runnable { flushRawErasePoints() }
    private val activePoints = ArrayList<InkPoint>(128)
    private var activeIsStylus = false
    // Area of a direct-path stroke abandoned to the raw path, repainted with the next commit.
    private var abandonedRepairRect: Rect? = null
    // Erase batches with the same id belong to one gesture and become one undo step.
    private var eraseGestureId = 0L
    private var activePointerId: Int = MotionEvent.INVALID_POINTER_ID
    private val lassoPath = Path()
    private var lassoRegion: Region? = null
    private var lassoSelection = emptySet<String>()
    private var dragStart: InkPoint? = null
    private var dragX = 0f
    private var dragY = 0f

    private val viewMatrix = Matrix()
    private var scaleFactor = 1.0f
    private var panX = 0f
    private var panY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var panPreviewDx = 0f
    private var panPreviewDy = 0f

    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val pencilPath = Path()
    private val segmentPath = Path()

    private val density: Float = resources.displayMetrics.density.coerceAtLeast(1f)

    private val ruledPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = InkPalette.WarmColors.ruledLineArgb
        strokeWidth = (1.1f * density).coerceAtLeast(1.8f)
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = InkPalette.WarmColors.dotArgb
        style = Paint.Style.FILL
    }

    private val marginPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = InkPalette.WarmColors.marginGuideArgb
        strokeWidth = (1.1f * density).coerceAtLeast(1.8f)
        pathEffect = DashPathEffect(floatArrayOf(10f, 10f), 0f)
    }

    private var rawPausedForRefresh = false
    private var windowFocused = true
    private var deferRawUntilPenUp = false
    private val resumeRawAfterRefresh = Runnable {
        rawPausedForRefresh = false
        updateRawDrawingEnabled()
    }
    private val idleGcRefreshRunnable = Runnable {
        if (!surfaceReady || overlayOpen || activePoints.isNotEmpty() || isStylusHovering ||
            !BooxEpdController.needsGhostClearing
        ) return@Runnable
        if (booxAdapter?.isGestureActive == true) {
            scheduleIdleGhostClearing()
            return@Runnable
        }
        val wasRaw = booxAdapter?.isEnabled == true
        if (wasRaw) {
            rawPausedForRefresh = true
            booxAdapter?.setEnabled(false)
            postDelayed(resumeRawAfterRefresh, 120L)
        }
        BooxEpdController.fullRefresh(this)
    }

    private val lassoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
        pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
    }

    private val hoverRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#444444")
        style = Paint.Style.STROKE
        strokeWidth = (1.5f * density).coerceAtLeast(2.0f)
        pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f)
    }

    init {
        holder.addCallback(this)
        isFocusable = true
        isFocusableInTouchMode = true
        BooxEpdController.setPartialDrawingMode(this)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady = true
        ensureBackingBitmap()
        redrawBackingFromStrokes()
        presentToSurface()
        initBooxPenIfAvailable()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        ensureBackingBitmap()
        redrawBackingFromStrokes()
        presentToSurface()
        if (booxAdapter == null) {
            initBooxPenIfAvailable()
        } else {
            // Re-sync TouchHelper limit rect whenever surface dimensions or layout shift
            booxAdapter?.updateBounds(excludeRects)
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        removeCallbacks(idleGcRefreshRunnable)
        activePoints.clear()
        activePointerId = MotionEvent.INVALID_POINTER_ID
        clearHoverState(redraw = false)
        closeRawDrawing()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(idleGcRefreshRunnable)
        removeCallbacks(hoverTimeoutRunnable)
        clearHoverState(redraw = false)
        closeRawDrawing()
        templateBitmap?.recycle()
        templateBitmap = null
        templateCacheKey = null
        backingBitmap?.recycle()
        backingBitmap = null
        backingCanvas = null
    }

    fun setExcludeRects(rects: List<Rect>) {
        if (excludeRects == rects) return
        excludeRects = rects.map { Rect(it) }
        booxAdapter?.updateBounds(excludeRects)
    }

    private fun initBooxPenIfAvailable() {
        if (!surfaceReady || pageId.isBlank()) return
        if (!useBooxHardwareRawDrawing || !BooxEpdController.isBooxDevice || width <= 0 || height <= 0) {
            onPenPathChanged?.invoke("standard pen")
            return
        }
        val session = rawSession
        val adapter = BooxPenAdapter(
            surfaceView = this,
            onRawEventConfirmed = {
                handleRawEvent(session) {
                    if (activeIsStylus) abandonDirectStroke()
                    onPenPathChanged?.invoke("fast pen (BOOX hardware ink)")
                }
            },
            onStrokeCompleted = { pts ->
                handleRawEvent(session) {
                    if (activeIsStylus) abandonDirectStroke()
                    val pagePts = toPageSpace(pts)
                    if (currentTool == ToolMode.ERASER) {
                        eraseAlongPoints(pagePts, sweep = true)
                    } else {
                        commitPointsAsStroke(pagePts)
                    }
                }
            },
            onLiveErasePoints = { pts ->
                handleRawEvent(session) {
                    if (pendingRawErasePoints.isEmpty()) {
                        lastRawErasePoint?.let(pendingRawErasePoints::add)
                        postOnAnimation(rawEraseFrame)
                    }
                    pendingRawErasePoints.addAll(toPageSpace(pts))
                }
            },
            onRawEraseBoundary = {
                handleRawEvent(session) {
                    if (pendingRawErasePoints.isNotEmpty()) {
                        removeCallbacks(rawEraseFrame)
                        flushRawErasePoints()
                    }
                    lastRawErasePoint = null
                    eraseGestureId++
                }
            },
            onPenHoverActive = { px, py ->
                handleRawEvent(session) {
                    if (overlayOpen) return@handleRawEvent
                    if (px != null && py != null && isInsideExcludeRect(px, py)) {
                        clearHoverState(redraw = true)
                        return@handleRawEvent
                    }
                    parent?.requestDisallowInterceptTouchEvent(true)
                    setStylusHovering(true)
                    bumpHoverTimeout()
                }
            }
        )
        adapter.open(excludeRects, hardwareStrokeWidth(), currentTool, rawDrawingAllowed(), strokeColor)
        booxAdapter = adapter
        onPenPathChanged?.invoke("fast pen ready")
    }

    private inline fun handleRawEvent(session: Int, crossinline handle: () -> Unit) {
        // TouchHelper normally delivers on the host view's thread already.
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (session == rawSession) handle()
        } else {
            post { if (session == rawSession) handle() }
        }
    }

    private fun closeRawDrawing() {
        removeCallbacks(resumeRawAfterRefresh)
        removeCallbacks(quickRefreshRunnable)
        removeCallbacks(rawEraseFrame)
        pendingRawErasePoints.clear()
        lastRawErasePoint = null
        rawPausedForRefresh = false
        deferRawUntilPenUp = false
        rawSession++
        booxAdapter?.close()
        booxAdapter = null
    }

    private fun flushRawErasePoints() {
        if (pendingRawErasePoints.isEmpty()) return
        lastRawErasePoint = pendingRawErasePoints.last()
        eraseAlongPoints(pendingRawErasePoints, sweep = true)
        pendingRawErasePoints.clear()
    }

    private fun rawDrawingAllowed(): Boolean =
        windowFocused && !overlayOpen && !rawPausedForRefresh && !deferRawUntilPenUp &&
            !secondaryButtonHeldInHover && !secondaryButtonLassoActive &&
            (currentTool.isInk || currentTool == ToolMode.ERASER)

    /** Hardware ink is drawn in screen pixels, so its width follows the zoom. */
    private fun hardwareStrokeWidth(): Float = effectivePenStrokeWidth() * scaleFactor

    /** Raw pen points arrive in view coordinates; strokes are stored in page coordinates. */
    private fun toPageSpace(pts: List<InkPoint>): List<InkPoint> {
        if (scaleFactor == 1f && panX == 0f && panY == 0f) return pts
        return pts.map { it.copy(x = (it.x - panX) / scaleFactor, y = (it.y - panY) / scaleFactor) }
    }

    /** Re-applies the hardware stroke width and redraws after the viewport changed. */
    private fun onViewportApplied() {
        booxAdapter?.updateTool(currentTool, hardwareStrokeWidth(), strokeColor)
        updateRawDrawingEnabled()
        redrawBackingFromStrokes()
        presentRemovingInk()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (windowFocused == hasWindowFocus) return
        windowFocused = hasWindowFocus
        // Another window (notification shade, system dialog) is on top: hardware ink must not
        // keep drawing underneath it, and fast mode must not outlive the app.
        if (!hasWindowFocus) BooxEpdController.resetFast()
        updateRawDrawingEnabled()
    }

    private fun updateRawDrawingEnabled() {
        if (booxAdapter == null) initBooxPenIfAvailable()
        else booxAdapter?.setEnabled(rawDrawingAllowed())
    }

    fun setOverlayOpen(open: Boolean) {
        if (overlayOpen == open) return
        overlayOpen = open
        if (open) {
            deferRawUntilPenUp = false
            clearHoverState(redraw = true)
        }
        updateRawDrawingEnabled()
        if (!open) scheduleIdleGhostClearing()
    }

    fun syncPage(newPageId: String, loadedStrokes: List<VectorStroke>, initialViewport: Viewport = Viewport()) {
        val pageChanged = pageId != newPageId
        if (!pageChanged) {
            if (syncedStrokes === loadedStrokes) return
            // Avoid clobbering an in-progress stroke or reacting to a lagging StateFlow emission
            if (activePoints.isNotEmpty()) return
            if (strokes == loadedStrokes) {
                syncedStrokes = loadedStrokes
                recentlyCommitted.clear()
                return
            }
            val loadedIds = loadedStrokes.mapTo(HashSet(loadedStrokes.size)) { it.id }
            // Once StateFlow has acknowledged a committed stroke, clear it so an immediate Undo is never ignored
            recentlyCommitted.keys.removeAll { it in loadedIds }
            val now = SystemClock.uptimeMillis()
            recentlyCommitted.entries.removeAll { now - it.value > 250L }
            if (recentlyCommitted.isNotEmpty()) {
                val localMinusRecent = strokes.filterNot { it.id in recentlyCommitted }
                if (localMinusRecent.size == loadedStrokes.size && localMinusRecent.all { it.id in loadedIds }) {
                    return
                }
            }
        }
        if (pageChanged) {
            removeCallbacks(idleGcRefreshRunnable)
            // Keep the pen session open across page turns (reopening it costs a native reader
            // restart and re-arms the first-stroke race). Drop the stroke in progress instead.
            removeCallbacks(rawEraseFrame)
            pendingRawErasePoints.clear()
            lastRawErasePoint = null
            booxAdapter?.discardGesture()
            booxAdapter?.setEnabled(false)
            activePoints.clear()
            activePointerId = MotionEvent.INVALID_POINTER_ID
            recentlyCommitted.clear()
            pageId = newPageId
            scaleFactor = initialViewport.scale
            panX = initialViewport.panX
            panY = initialViewport.panY
            updateViewMatrix()
            onViewportChanged?.invoke(viewport())
        }
        strokes.clear()
        strokes.addAll(loadedStrokes)
        syncedStrokes = loadedStrokes
        resetLasso()
        redrawBackingFromStrokes()
        if (pageChanged) presentToSurface() else presentRemovingInk()
        if (pageChanged) {
            if (booxAdapter == null) {
                BooxEpdController.fullRefresh(this)
                initBooxPenIfAvailable()
            } else {
                // Refresh the new page with hardware ink paused, then resume it.
                booxAdapter?.updateTool(currentTool, hardwareStrokeWidth(), strokeColor)
                removeCallbacks(resumeRawAfterRefresh)
                rawPausedForRefresh = true
                BooxEpdController.fullRefresh(this)
                postDelayed(resumeRawAfterRefresh, 120L)
            }
        }
    }

    fun renderFullPageBitmap(): Bitmap? = backingBitmap?.copy(Bitmap.Config.RGB_565, false)

    private fun resetLasso() {
        lassoPath.reset()
        lassoRegion = null
        lassoSelection = emptySet()
        dragStart = null
        dragX = 0f
        dragY = 0f
    }

    fun clearSelection() {
        if (lassoPath.isEmpty && lassoSelection.isEmpty()) return
        resetLasso()
        presentRemovingInk()
    }

    /**
     * Posts a repaint that removes ink (undo, redo, lasso move). While hardware ink renders the panel
     * ignores surface posts, so rendering is paused around the post. Never mid-stroke: a live
     * hardware stroke would vanish.
     */
    private fun presentRemovingInk(dirty: Rect? = null) {
        val adapter = booxAdapter
        if (adapter == null || !adapter.isEnabled || adapter.isGestureActive) {
            presentToSurface(dirty)
            return
        }
        adapter.setRenderSuspended(true)
        presentToSurface(dirty)
        adapter.setRenderSuspended(false)
    }

    /**
     * One-tap e-ink clean-up asked for by the user: a forced full (flashing) refresh that clears
     * ghosting. Hardware ink is paused around it, because a GC refresh while raw drawing is on
     * is ignored by the panel. Ignored while the pen is on the glass.
     */
    fun quickRefresh() {
        if (activePoints.isNotEmpty() || booxAdapter?.isGestureActive == true) return
        // A pause that is already running (an earlier tap, a page turn, the idle GC) counts too:
        // its resume is cancelled below, so this call must post a new one or ink stays off.
        val pausing = booxAdapter?.isEnabled == true || rawPausedForRefresh
        removeCallbacks(resumeRawAfterRefresh)
        removeCallbacks(quickRefreshRunnable)
        if (pausing) {
            rawPausedForRefresh = true
            booxAdapter?.setEnabled(false)
        }
        presentToSurface()
        // Give the firmware a moment to leave pen mode, so the flash is not swallowed, and keep
        // ink paused until the GC waveform (about half a second) has finished.
        postDelayed(quickRefreshRunnable, if (pausing) 80L else 0L)
        if (pausing) postDelayed(resumeRawAfterRefresh, 80L + 650L)
    }

    private val quickRefreshRunnable = Runnable { BooxEpdController.userFullRefresh(this) }

    fun resetZoom() {
        scaleFactor = 1.0f
        panX = 0f
        panY = 0f
        viewMatrix.reset()
        onViewportChanged?.invoke(viewport())
        onViewportApplied()
        BooxEpdController.fullRefresh(this)
    }

    fun zoomBy(factor: Float) {
        val oldScale = scaleFactor
        val newScale = (scaleFactor * factor).coerceIn(0.6f, 3.0f)
        if (newScale == oldScale) return
        // Zoom around center of canvas
        val cx = width / 2f
        val cy = height / 2f
        panX = cx - (cx - panX) * (newScale / oldScale)
        panY = cy - (cy - panY) * (newScale / oldScale)
        scaleFactor = newScale
        updateViewMatrix()
        onViewportChanged?.invoke(viewport())
        onViewportApplied()
    }

    private fun updateViewMatrix() {
        viewMatrix.reset()
        viewMatrix.postScale(scaleFactor, scaleFactor)
        viewMatrix.postTranslate(panX, panY)
    }

    /**
     * Finds the active stylus/eraser pointer across all pointers so a palm landing first
     * never hides the stylus on the fallback MotionEvent path.
     */
    private fun findStylusPointerIndex(event: MotionEvent): Int {
        for (i in 0 until event.pointerCount) {
            val tt = event.getToolType(i)
            if (tt == MotionEvent.TOOL_TYPE_STYLUS || tt == MotionEvent.TOOL_TYPE_ERASER) {
                return i
            }
        }
        return -1
    }

    private fun setStylusHovering(hovering: Boolean) {
        if (isStylusHovering == hovering) return
        isStylusHovering = hovering
        onStylusHoverChanged?.invoke(hovering)
    }

    private fun computeHoverPreviewRect(x: Float, y: Float, isLasso: Boolean): Rect {
        val radius = if (isLasso) {
            (14f * density).coerceAtLeast(16f)
        } else {
            (eraserRadius * scaleFactor).coerceAtLeast(12f)
        }
        val pad = (radius + hoverRingPaint.strokeWidth * 2f + 6f).toInt()
        return Rect(
            (x.toInt() - pad).coerceIn(0, width),
            (y.toInt() - pad).coerceIn(0, height),
            (x.toInt() + pad).coerceIn(0, width),
            (y.toInt() + pad).coerceIn(0, height)
        )
    }

    private fun clearHoverPreviewOnly(redraw: Boolean = true) {
        if (!hoverPreviewActive) return
        val prev = hoverPreviewRect
        hoverPreviewActive = false
        hoverPreviewRect = null
        if (redraw && surfaceReady && prev != null && !prev.isEmpty) {
            presentToSurface(prev)
        }
    }

    private fun isInsideExcludeRect(x: Float, y: Float): Boolean {
        val ix = x.toInt()
        val iy = y.toInt()
        for (r in excludeRects) {
            if (r.contains(ix, iy)) return true
        }
        return false
    }

    private fun bumpHoverTimeout() {
        removeCallbacks(hoverTimeoutRunnable)
        postDelayed(hoverTimeoutRunnable, 550L)
    }

    private fun clearHoverState(redraw: Boolean) {
        removeCallbacks(hoverTimeoutRunnable)
        clearHoverPreviewOnly(redraw)
        val hadSecondary = secondaryButtonHeldInHover
        secondaryButtonHeldInHover = false
        if (hadSecondary) updateRawDrawingEnabled()
        parent?.requestDisallowInterceptTouchEvent(false)
        val wasHovering = isStylusHovering
        setStylusHovering(false)
        if (wasHovering && redraw) scheduleIdleGhostClearing()
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (overlayOpen || pageId.isBlank()) {
            clearHoverState(redraw = true)
            return super.onHoverEvent(event)
        }
        val stylusIdx = findStylusPointerIndex(event)
        if (stylusIdx < 0) return super.onHoverEvent(event)
        val toolType = event.getToolType(stylusIdx)
        val hx = event.getX(stylusIdx)
        val hy = event.getY(stylusIdx)

        val primarySideBtn = (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
        val secondarySideBtn = (event.buttonState and MotionEvent.BUTTON_STYLUS_SECONDARY) != 0

        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                if (isInsideExcludeRect(hx, hy)) {
                    clearHoverState(redraw = true)
                    return false
                }
                removeCallbacks(idleGcRefreshRunnable)
                // Preemptively pause parent Compose gesture/scroll interception before nib contact
                parent?.requestDisallowInterceptTouchEvent(true)
                setStylusHovering(true)
                bumpHoverTimeout()

                val wantSecondaryLasso = secondarySideBtn && currentTool.isInk
                if (secondaryButtonHeldInHover != wantSecondaryLasso) {
                    secondaryButtonHeldInHover = wantSecondaryLasso
                    updateRawDrawingEnabled()
                }

                val showEraserPreview = currentTool == ToolMode.ERASER ||
                    toolType == MotionEvent.TOOL_TYPE_ERASER ||
                    primarySideBtn
                val showLassoPreview = !showEraserPreview && wantSecondaryLasso

                if (showEraserPreview || showLassoPreview) {
                    val movedEnough = !hoverPreviewActive ||
                        hoverPreviewIsLasso != showLassoPreview ||
                        (hypot(hx - hoverPreviewX, hy - hoverPreviewY) >= 4f &&
                            event.eventTime - lastHoverDrawTimeMs >= 32L)
                    if (movedEnough) {
                        val prevRect = hoverPreviewRect
                        hoverPreviewActive = true
                        hoverPreviewX = hx
                        hoverPreviewY = hy
                        hoverPreviewIsLasso = showLassoPreview
                        hoverPreviewAlpha = TiltStrokeRenderer.hoverRingAlpha(
                            event.getAxisValue(MotionEvent.AXIS_DISTANCE, stylusIdx)
                        )
                        lastHoverDrawTimeMs = event.eventTime
                        val currRect = computeHoverPreviewRect(hoverPreviewX, hoverPreviewY, showLassoPreview)
                        hoverPreviewRect = currRect
                        val dirty = Rect(currRect)
                        if (prevRect != null && !prevRect.isEmpty) dirty.union(prevRect)
                        presentToSurface(dirty)
                    }
                } else if (hoverPreviewActive) {
                    clearHoverPreviewOnly(redraw = true)
                }
                return true
            }

            MotionEvent.ACTION_HOVER_EXIT -> {
                clearHoverState(redraw = true)
                return true
            }
        }
        return super.onHoverEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (overlayOpen || pageId.isBlank()) return true

        val stylusIdx = findStylusPointerIndex(event)
        val ptrIdx = if (stylusIdx >= 0) stylusIdx else 0
        val toolType = event.getToolType(ptrIdx)
        val isStylus = toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER
        val isEraserTip = toolType == MotionEvent.TOOL_TYPE_ERASER ||
            (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
        val isSecondarySideButton = (event.buttonState and MotionEvent.BUTTON_STYLUS_SECONDARY) != 0

        // Palm rejection: ignore finger/palm touches for pen, pencil, eraser AND lasso unless finger drawing is enabled
        if (!isStylus && !allowFingerDrawing && currentTool != ToolMode.PAN_ZOOM) {
            return true
        }

        val action = event.actionMasked
        val isStylusDown = action == MotionEvent.ACTION_DOWN ||
            (action == MotionEvent.ACTION_POINTER_DOWN && event.actionIndex == stylusIdx)
        val isStylusUp = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL ||
            (action == MotionEvent.ACTION_POINTER_UP && event.actionIndex == stylusIdx)

        if (isStylusDown) {
            removeCallbacks(idleGcRefreshRunnable)
            lastDirectErasePoint = null
            if (isStylus && rawPausedForRefresh && booxAdapter?.isEnabled == false) {
                // Keep this gesture on the direct path even if the refresh finishes mid-stroke.
                deferRawUntilPenUp = true
            }
            clearHoverPreviewOnly(redraw = true)
            if (isStylus) parent?.requestDisallowInterceptTouchEvent(true)
            if (isStylus && isSecondarySideButton && currentTool.isInk) {
                secondaryButtonLassoActive = true
                updateRawDrawingEnabled()
            }
        }

        // Only defer to ONYX hardware raw drawing if TouchHelper is open, enabled, AND confirmed receiving raw events
        val rawHandlingStylus = booxAdapter?.let { it.isOpen && it.isEnabled && it.hasConfirmedRawInput } == true
        if (rawHandlingStylus && isStylus && !secondaryButtonLassoActive &&
            currentTool != ToolMode.LASSO && currentTool != ToolMode.PAN_ZOOM
        ) {
            if (activeIsStylus) abandonDirectStroke()
            return true
        }

        // Let Android batch motion samples. One surface post per delivered move avoids
        // saturating the buffer queue, and handleDrawTouch still renders event history.
        when (currentTool) {
            ToolMode.PAN_ZOOM -> handlePanTouch(event, ptrIdx)
            ToolMode.LASSO -> handleLassoTouch(event, ptrIdx)
            ToolMode.ERASER -> handleEraseTouch(event, ptrIdx)
            ToolMode.PEN, ToolMode.PENCIL, ToolMode.BALLPOINT, ToolMode.FOUNTAIN -> {
                when {
                    secondaryButtonLassoActive -> handleLassoTouch(event, ptrIdx)
                    isEraserTip -> handleEraseTouch(event, ptrIdx)
                    else -> {
                        lastDirectErasePoint = null
                        handleDrawTouch(event, ptrIdx)
                    }
                }
            }
        }

        if (isStylusUp) {
            if (secondaryButtonLassoActive || deferRawUntilPenUp) {
                if (secondaryButtonLassoActive) secondaryButtonHeldInHover = false
                secondaryButtonLassoActive = false
                deferRawUntilPenUp = false
                updateRawDrawingEnabled()
            }
            if (!isStylusHovering) {
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return true
    }

    private fun handlePanTouch(event: MotionEvent, ptrIdx: Int) {
        val x = event.getX(ptrIdx)
        val y = event.getY(ptrIdx)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = x
                lastTouchY = y
                panPreviewDx = 0f
                panPreviewDy = 0f
                BooxEpdController.beginFast("pan")
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = x - lastTouchX
                val dy = y - lastTouchY
                panPreviewDx += dx
                panPreviewDy += dy
                lastTouchX = x
                lastTouchY = y
                // Fast bitmap-translation preview during drag; full crisp vector redraw on lift
                presentPanPreview(panPreviewDx, panPreviewDy)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                panX += panPreviewDx
                panY += panPreviewDy
                panPreviewDx = 0f
                panPreviewDy = 0f
                updateViewMatrix()
                onViewportChanged?.invoke(viewport())
                BooxEpdController.endFast("pan")
                onViewportApplied()
            }
        }
    }

    private fun handleDrawTouch(event: MotionEvent, ptrIdx: Int) {
        val ex = event.getX(ptrIdx)
        val ey = event.getY(ptrIdx)
        val ep = event.getPressure(ptrIdx).coerceIn(0.15f, 1.0f)
        val (tx, ty) = TiltStrokeRenderer.tiltFromMotionEvent(event, ptrIdx)
        val pt = InkPoint(
            x = (ex - panX) / scaleFactor,
            y = (ey - panY) / scaleFactor,
            pressure = ep,
            timestamp = event.eventTime,
            tiltX = tx,
            tiltY = ty
        )
        val action = event.actionMasked
        val pointerId = event.getPointerId(ptrIdx)

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (activePointerId == MotionEvent.INVALID_POINTER_ID || action == MotionEvent.ACTION_DOWN) {
                    activePointerId = pointerId
                    val tt = event.getToolType(ptrIdx)
                    activeIsStylus = tt == MotionEvent.TOOL_TYPE_STYLUS || tt == MotionEvent.TOOL_TYPE_ERASER
                    activePoints.clear()
                    activePoints.add(pt)
                    val pad = TiltStrokeRenderer.dirtyRectPadding(
                        currentTool, max(effectivePenStrokeWidth(), minInkWidthPx()), scaleFactor
                    )
                    val dirty = screenDirtyRect(pt.x, pt.y, pt.x, pt.y, pad)
                    if (dirty != null) presentToSurface(dirty)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (activePoints.isEmpty()) return
                if (activePointerId != MotionEvent.INVALID_POINTER_ID && pointerId != activePointerId) return
                val startIdx = (activePoints.size - 1).coerceAtLeast(0)
                for (h in 0 until event.historySize) {
                    val (htx, hty) = TiltStrokeRenderer.historicalTiltFromMotionEvent(event, h, ptrIdx)
                    activePoints.add(
                        InkPoint(
                            x = (event.getHistoricalX(ptrIdx, h) - panX) / scaleFactor,
                            y = (event.getHistoricalY(ptrIdx, h) - panY) / scaleFactor,
                            pressure = event.getHistoricalPressure(ptrIdx, h).coerceIn(0.15f, 1.0f),
                            timestamp = event.getHistoricalEventTime(h),
                            tiltX = htx,
                            tiltY = hty
                        )
                    )
                }
                activePoints.add(pt)
                val dirty = drawIncrementalSegments(startIdx)
                if (dirty != null) presentToSurface(dirty)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (activePoints.isEmpty()) return
                if (action == MotionEvent.ACTION_POINTER_UP && event.getPointerId(event.actionIndex) != activePointerId) return
                val startIdx = (activePoints.size - 1).coerceAtLeast(0)
                activePoints.add(pt)
                val dirty = drawIncrementalSegments(startIdx, finalizeStroke = true)
                val committed = activePoints.toList()
                activePoints.clear()
                activePointerId = MotionEvent.INVALID_POINTER_ID
                commitPointsAsStroke(committed, alreadyDrawnOnBacking = true, dirtyRect = dirty)
            }
            MotionEvent.ACTION_CANCEL -> {
                activePoints.clear()
                activePointerId = MotionEvent.INVALID_POINTER_ID
                redrawBackingFromStrokes()
                presentToSurface()
            }
        }
    }

    private fun handleEraseTouch(event: MotionEvent, ptrIdx: Int) {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_CANCEL) {
            lastDirectErasePoint = null
            return
        }
        if (action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_MOVE &&
            action != MotionEvent.ACTION_UP
        ) return
        if (action == MotionEvent.ACTION_DOWN) eraseGestureId++

        // Hit-test the entire motion batch, then redraw and save the erasure once.
        val points = buildList(event.historySize + 1) {
            for (h in 0 until event.historySize) {
                add(
                    InkPoint(
                        x = (event.getHistoricalX(ptrIdx, h) - panX) / scaleFactor,
                        y = (event.getHistoricalY(ptrIdx, h) - panY) / scaleFactor,
                        pressure = 1f,
                        timestamp = event.getHistoricalEventTime(h)
                    )
                )
            }
            add(
                InkPoint(
                    x = (event.getX(ptrIdx) - panX) / scaleFactor,
                    y = (event.getY(ptrIdx) - panY) / scaleFactor,
                    pressure = 1f,
                    timestamp = event.eventTime
                )
            )
        }
        val start = lastDirectErasePoint
        eraseAlongPoints(if (start == null) points else listOf(start) + points, sweep = true)
        lastDirectErasePoint = if (action == MotionEvent.ACTION_UP) null else points.last()
    }

    private fun handleLassoTouch(event: MotionEvent, ptrIdx: Int) {
        val ex = event.getX(ptrIdx)
        val ey = event.getY(ptrIdx)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (lassoRegion?.contains(ex.toInt(), ey.toInt()) == true) {
                    dragStart = InkPoint(ex, ey)
                } else {
                    resetLasso()
                    onLassoCompleted?.invoke(emptyList())
                    lassoPath.moveTo(ex, ey)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val start = dragStart
                if (start == null) {
                    lassoPath.lineTo(ex, ey)
                } else {
                    dragX = ex - start.x
                    dragY = ey - start.y
                }
                presentToSurface()
            }
            MotionEvent.ACTION_UP -> {
                val start = dragStart
                if (start != null) {
                    val dx = ex - start.x
                    val dy = ey - start.y
                    if (hypot(dx, dy) >= 4f) {
                        val moved = lassoSelection
                        clearSelection()
                        onLassoMoved?.invoke(moved, dx / scaleFactor, dy / scaleFactor)
                    } else {
                        dragStart = null
                        dragX = 0f
                        dragY = 0f
                        presentToSurface()
                    }
                } else {
                    lassoPath.lineTo(ex, ey)
                    finishLassoSelection()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                clearSelection()
                onLassoCompleted?.invoke(emptyList())
            }
        }
    }

    private fun finishLassoSelection() {
        lassoPath.close()
        val bounds = RectF()
        lassoPath.computeBounds(bounds, true)
        if (bounds.width() < 12f || bounds.height() < 12f) {
            clearSelection()
            return
        }

        val inverse = Matrix()
        if (!viewMatrix.invert(inverse)) return
        val pageLasso = Path()
        lassoPath.transform(inverse, pageLasso)
        val pageBounds = RectF()
        pageLasso.computeBounds(pageBounds, true)
        val selected = strokes.filter { stroke ->
            stroke.boundsIntersects(
                pageBounds.left,
                pageBounds.top,
                pageBounds.right,
                pageBounds.bottom,
                pad = stroke.strokeWidth
            ) && intersectsLasso(stroke, pageLasso)
        }

        if (selected.isEmpty()) {
            clearSelection()
            return
        }
        lassoRegion = Region().apply {
            setPath(lassoPath, Region(0, 0, width, height))
        }
        lassoSelection = selected.map { it.id }.toSet()
        presentToSurface()
        onLassoCompleted?.invoke(selected)
    }

    private fun intersectsLasso(stroke: VectorStroke, lasso: Path): Boolean {
        val first = stroke.points.firstOrNull() ?: return false
        val footprint = Path()
        if (stroke.points.size == 1) {
            footprint.addCircle(first.x, first.y, stroke.strokeWidth / 2f, Path.Direction.CW)
        } else {
            val centerLine = Path()
            centerLine.moveTo(first.x, first.y)
            for (point in stroke.points.drop(1)) centerLine.lineTo(point.x, point.y)
            val paint = Paint(inkPaint).apply { strokeWidth = stroke.strokeWidth }
            paint.getFillPath(centerLine, footprint)
        }
        return footprint.op(lasso, Path.Op.INTERSECT) && !footprint.isEmpty
    }

    private fun strokeScreenDirtyRect(stroke: VectorStroke): Rect? {
        if (stroke.points.isEmpty()) return null
        val b = stroke.bounds()
        val pad = TiltStrokeRenderer.dirtyRectPadding(stroke.tool, max(stroke.strokeWidth, minInkWidthPx()), scaleFactor)
        return screenDirtyRect(b.left, b.top, b.right, b.bottom, pad)
    }

    private fun screenDirtyRect(minX: Float, minY: Float, maxX: Float, maxY: Float, pad: Int): Rect? {
        val left = (floor(minX * scaleFactor + panX).toInt() - pad).coerceIn(0, width)
        val top = (floor(minY * scaleFactor + panY).toInt() - pad).coerceIn(0, height)
        val right = (ceil(maxX * scaleFactor + panX).toInt() + pad).coerceIn(0, width)
        val bottom = (ceil(maxY * scaleFactor + panY).toInt() + pad).coerceIn(0, height)
        if (right <= left || bottom <= top) return null
        return Rect(left, top, right, bottom)
    }

    private fun commitPointsAsStroke(
        points: List<InkPoint>,
        alreadyDrawnOnBacking: Boolean = false,
        dirtyRect: Rect? = null
    ) {
        if (points.isEmpty()) return
        val stroke = VectorStroke(
            pageId = pageId,
            points = points,
            strokeWidth = effectivePenStrokeWidth(),
            color = strokeColor,
            tool = currentTool
        )
        syncedStrokes = null
        strokes.add(stroke)
        recentlyCommitted[stroke.id] = SystemClock.uptimeMillis()

        if (!alreadyDrawnOnBacking) {
            drawStrokeOnBacking(stroke)
        }
        // Always pass a tight dirty rect so pen-lift never triggers a full-surface EPD flash
        val effectiveDirty = (dirtyRect ?: strokeScreenDirtyRect(stroke))?.let { Rect(it) }
        abandonedRepairRect?.let { repair -> effectiveDirty?.union(repair) }
        abandonedRepairRect = null
        if (effectiveDirty != null) presentToSurface(effectiveDirty)
        onStrokeCommitted?.invoke(stroke)

        BooxEpdController.recordPartialUpdate()
        scheduleIdleGhostClearing()
    }

    /**
     * Drops a MotionEvent stroke that started before ONYX raw input took over the same gesture, so
     * activePoints cannot stay stuck (it blocks undo sync and idle refresh). Its pixels are restored
     * from committed strokes now and posted with the next commit: posting mid-stroke could wipe
     * the live hardware ink.
     */
    private fun abandonDirectStroke() {
        if (activePoints.isEmpty()) return
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (p in activePoints) {
            if (p.x < minX) minX = p.x
            if (p.y < minY) minY = p.y
            if (p.x > maxX) maxX = p.x
            if (p.y > maxY) maxY = p.y
        }
        val pad = TiltStrokeRenderer.dirtyRectPadding(currentTool, max(effectivePenStrokeWidth(), minInkWidthPx()), scaleFactor)
        val rect = screenDirtyRect(minX, minY, maxX, maxY, pad)
        if (rect != null) {
            if (activePoints.size > 1) redrawBackingRegion(rect)
            abandonedRepairRect = abandonedRepairRect?.apply { union(rect) } ?: rect
        }
        activePoints.clear()
        activePointerId = MotionEvent.INVALID_POINTER_ID
        activeIsStylus = false
    }

    private fun scheduleIdleGhostClearing() {
        removeCallbacks(idleGcRefreshRunnable)
        if (surfaceReady && !overlayOpen && !isStylusHovering && BooxEpdController.needsGhostClearing) {
            postDelayed(idleGcRefreshRunnable, 1800L)
        }
    }

    private fun eraseAlongPoints(erasePts: List<InkPoint>, radius: Float = eraserRadius, sweep: Boolean = false) {
        if (erasePts.isEmpty() || strokes.isEmpty()) return
        // Compute quick bounding box of the erase gesture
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
        for (stroke in strokes) {
            if (!stroke.boundsIntersects(eMinX, eMinY, eMaxX, eMaxY, radius)) continue
            var hit = false
            for (i in erasePts.indices) {
                val end = erasePts[i]
                val start = if (sweep && i > 0) erasePts[i - 1] else end
                if (erasePts.size > 1 && !stroke.boundsIntersects(
                        min(start.x, end.x), min(start.y, end.y),
                        max(start.x, end.x), max(start.y, end.y), radius
                    )
                ) continue
                val vx = end.x - start.x
                val vy = end.y - start.y
                val lengthSq = vx * vx + vy * vy
                for (sp in stroke.points) {
                    val dx = sp.x - start.x
                    val dy = sp.y - start.y
                    val t = if (lengthSq > 0f) ((dx * vx + dy * vy) / lengthSq).coerceIn(0f, 1f) else 0f
                    val sx = dx - t * vx
                    val sy = dy - t * vy
                    if (sx * sx + sy * sy <= radiusSq) {
                        hit = true
                        break
                    }
                }
                if (hit) break
            }
            if (hit) toRemove.add(stroke)
        }
        if (toRemove.isNotEmpty()) {
            // Compute union dirty rect of erased strokes so we only redraw & present the affected patch
            val unionDirty = Rect()
            for (s in toRemove) {
                strokeScreenDirtyRect(s)?.let { r ->
                    if (unionDirty.isEmpty) unionDirty.set(r) else unionDirty.union(r)
                }
                recentlyCommitted.remove(s.id)
            }
            val removeSet = toRemove.mapTo(HashSet(toRemove.size)) { it.id }
            syncedStrokes = null
            strokes.removeAll { it.id in removeSet }

            if (!unionDirty.isEmpty) {
                redrawBackingRegion(unionDirty)
                presentToSurface(unionDirty)
            } else {
                redrawBackingFromStrokes()
                presentToSurface()
            }
            onStrokesErased?.invoke(toRemove, eraseGestureId)
            BooxEpdController.recordPartialUpdate(weight = 3)
            scheduleIdleGhostClearing()
        }
    }

    private fun ensureBackingBitmap() {
        if (width <= 0 || height <= 0) return
        val existing = backingBitmap
        if (existing != null && !existing.isRecycled && existing.width == width && existing.height == height) return
        existing?.recycle()
        // RGB_565 halves RAM (9.2 MB vs 18.4 MB at 1860x2480) and blit bandwidth while exceeding Kaleido 3's 4-bit/channel gamut
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
        backingBitmap = bmp
        backingCanvas = Canvas(bmp)
    }

    private fun drawTemplateAndMargin(canvas: Canvas) {
        val padX = 24f * density
        val padY = 24f * density
        // ~46 dp (~7.3 mm on 300 ppi BOOX Tab Ultra C Pro) comfortable stylus ruling
        val spacing = (46f * density).coerceAtLeast(44f)

        // Compute visible page-space bounds so templates stay anchored to strokes under pan/zoom
        val minPageX = ((0f - panX) / scaleFactor).coerceAtMost(0f)
        val minPageY = ((0f - panY) / scaleFactor).coerceAtMost(0f)
        val maxPageX = ((width - panX) / scaleFactor).coerceAtLeast(width.toFloat())
        val maxPageY = ((height - panY) / scaleFactor).coerceAtLeast(height.toFloat())

        when (paperTemplate) {
            "lined" -> {
                var y = padY + spacing
                while (y < maxPageY - padY) {
                    if (y >= minPageY) {
                        canvas.drawLine(padX, y, max(width.toFloat(), maxPageX) - padX, y, ruledPaint)
                    }
                    y += spacing
                }
            }
            "grid" -> {
                var y = padY
                while (y < maxPageY - padY) {
                    if (y >= minPageY) {
                        canvas.drawLine(padX, y, max(width.toFloat(), maxPageX) - padX, y, ruledPaint)
                    }
                    y += spacing
                }
                var x = padX
                while (x < maxPageX - padX) {
                    if (x >= minPageX) {
                        canvas.drawLine(x, padY, x, max(height.toFloat(), maxPageY) - padY, ruledPaint)
                    }
                    x += spacing
                }
            }
            "dot" -> {
                val dotRadius = (1.5f * density).coerceAtLeast(2.4f)
                var y = padY + spacing * 0.5f
                while (y < maxPageY - padY) {
                    if (y >= minPageY) {
                        var x = padX
                        while (x < maxPageX - padX) {
                            if (x >= minPageX) {
                                canvas.drawCircle(x, y, dotRadius, dotPaint)
                            }
                            x += spacing
                        }
                    }
                    y += spacing
                }
            }
            else -> Unit // "blank"
        }
        if (showMarginGuide && width > 600) {
            val marginX = width * 0.72f
            canvas.drawLine(marginX, padY, marginX, max(height.toFloat(), maxPageY) - padY, marginPaint)
        }
    }

    private fun ensureTemplateBitmap(): Bitmap? {
        if (width <= 0 || height <= 0) return null
        val key = TemplateCacheKey(
            width = width,
            height = height,
            paperColor = paperColor,
            paperTemplate = paperTemplate,
            showMarginGuide = showMarginGuide,
            scaleFactor = scaleFactor,
            panX = panX,
            panY = panY,
        )
        val existing = templateBitmap
        if (existing != null && !existing.isRecycled && templateCacheKey == key) {
            return existing
        }
        val bmp = if (existing != null && !existing.isRecycled && existing.width == width && existing.height == height) {
            existing
        } else {
            existing?.recycle()
            Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
        }
        val tCanvas = Canvas(bmp)
        tCanvas.drawColor(paperColor)
        tCanvas.save()
        tCanvas.concat(viewMatrix)
        drawTemplateAndMargin(tCanvas)
        tCanvas.restore()
        templateBitmap = bmp
        templateCacheKey = key
        return bmp
    }

    private fun redrawBackingFromStrokes() {
        val canvas = backingCanvas ?: return
        val bg = ensureTemplateBitmap()
        if (bg != null) {
            canvas.drawBitmap(bg, 0f, 0f, null)
        } else {
            canvas.drawColor(paperColor)
        }
        canvas.save()
        canvas.concat(viewMatrix)
        for (stroke in strokes) {
            drawStroke(canvas, stroke)
        }
        canvas.restore()
    }

    private fun redrawBackingRegion(screenDirty: Rect) {
        val canvas = backingCanvas ?: return
        val bg = ensureTemplateBitmap()
        canvas.save()
        canvas.clipRect(screenDirty)
        if (bg != null) {
            canvas.drawBitmap(bg, screenDirty, screenDirty, null)
        } else {
            canvas.drawColor(paperColor)
        }
        canvas.concat(viewMatrix)

        val pageLeft = (screenDirty.left - panX) / scaleFactor
        val pageTop = (screenDirty.top - panY) / scaleFactor
        val pageRight = (screenDirty.right - panX) / scaleFactor
        val pageBottom = (screenDirty.bottom - panY) / scaleFactor
        for (stroke in strokes) {
            val pad = stroke.strokeWidth * if (stroke.tool == ToolMode.PENCIL) 5.5f else 3.2f
            if (!stroke.boundsIntersects(pageLeft, pageTop, pageRight, pageBottom, pad)) continue
            drawStroke(canvas, stroke)
        }
        canvas.restore()
    }

    private fun drawStrokeOnBacking(stroke: VectorStroke) {
        val canvas = backingCanvas ?: return
        canvas.save()
        canvas.concat(viewMatrix)
        drawStroke(canvas, stroke)
        canvas.restore()
    }

    private fun effectivePenStrokeWidth(): Float =
        InkPalette.effectivePenStrokeWidth(strokeWidth, paperColorMode)

    private fun minInkWidthPx(): Float =
        InkPalette.minInkWidthPx(paperColorMode)

    private fun drawIncrementalSegments(fromIndex: Int, finalizeStroke: Boolean = false): Rect? {
        val canvas = backingCanvas ?: return null
        val count = activePoints.size
        if (count == 0) return null
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var drew = false
        val baseWidth = effectivePenStrokeWidth()
        val minWidth = minInkWidthPx()

        fun include(x: Float, y: Float) {
            minX = min(minX, x)
            minY = min(minY, y)
            maxX = max(maxX, x)
            maxY = max(maxY, y)
            drew = true
        }

        canvas.save()
        canvas.concat(viewMatrix)
        if (count == 1) {
            if (finalizeStroke) {
                val p0 = activePoints[0]
                TiltStrokeRenderer.drawSinglePoint(
                    canvas, inkPaint, currentTool, baseWidth, strokeColor, p0, minWidthPx = minWidth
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
                    canvas, inkPaint, currentTool, baseWidth, strokeColor,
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
                    canvas, inkPaint, segmentPath, currentTool, baseWidth, strokeColor,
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
                    canvas, inkPaint, currentTool, baseWidth, strokeColor,
                    midX, midY, last.x, last.y, prev, last, minWidthPx = minWidth
                )
                include(midX, midY)
                include(last.x, last.y)
            }
        }
        canvas.restore()

        if (!drew) return null
        val pad = TiltStrokeRenderer.dirtyRectPadding(currentTool, max(baseWidth, minWidth), scaleFactor)
        return screenDirtyRect(minX, minY, maxX, maxY, pad)
    }

    private fun drawStroke(canvas: Canvas, stroke: VectorStroke) {
        val pts = stroke.points
        val count = pts.size
        if (count == 0) return
        val minWidth = minInkWidthPx()
        if (count == 1) {
            TiltStrokeRenderer.drawSinglePoint(
                canvas, inkPaint, stroke.tool, stroke.strokeWidth, stroke.color, pts[0], minWidthPx = minWidth
            )
            return
        }
        val hasTilt = pts.any { it.tiltX != null || it.tiltY != null }
        if (stroke.tool == ToolMode.PENCIL && !hasTilt) {
            // Single quadratic Bézier path prevents overlapping-cap beads at segment joints
            inkPaint.color = stroke.color
            inkPaint.alpha = 195
            inkPaint.strokeWidth = max(stroke.strokeWidth * 0.95f, minWidth)
            pencilPath.rewind()
            pencilPath.moveTo(pts[0].x, pts[0].y)
            if (count == 2) {
                pencilPath.lineTo(pts[1].x, pts[1].y)
            } else {
                for (i in 1 until count - 1) {
                    val ctrl = pts[i]
                    val next = pts[i + 1]
                    pencilPath.quadTo(ctrl.x, ctrl.y, (ctrl.x + next.x) * 0.5f, (ctrl.y + next.y) * 0.5f)
                }
                val last = pts[count - 1]
                pencilPath.lineTo(last.x, last.y)
            }
            canvas.drawPath(pencilPath, inkPaint)
            return
        }
        if (count == 2) {
            TiltStrokeRenderer.drawSegment(
                canvas, inkPaint, stroke.tool, stroke.strokeWidth, stroke.color, pts[0], pts[1], minWidthPx = minWidth
            )
            return
        }
        val p0 = pts[0]
        val p1 = pts[1]
        var prevMidX = (p0.x + p1.x) * 0.5f
        var prevMidY = (p0.y + p1.y) * 0.5f
        TiltStrokeRenderer.drawLineSegment(
            canvas, inkPaint, stroke.tool, stroke.strokeWidth, stroke.color,
            p0.x, p0.y, prevMidX, prevMidY, p0, p0, minWidthPx = minWidth
        )
        for (i in 1 until count - 1) {
            val prev = pts[i - 1]
            val ctrl = pts[i]
            val next = pts[i + 1]
            val nextMidX = (ctrl.x + next.x) * 0.5f
            val nextMidY = (ctrl.y + next.y) * 0.5f
            TiltStrokeRenderer.drawQuadSegment(
                canvas, inkPaint, segmentPath, stroke.tool, stroke.strokeWidth, stroke.color,
                prevMidX, prevMidY, ctrl, nextMidX, nextMidY, prev, minWidthPx = minWidth
            )
            prevMidX = nextMidX
            prevMidY = nextMidY
        }
        val prev = pts[count - 2]
        val last = pts[count - 1]
        TiltStrokeRenderer.drawLineSegment(
            canvas, inkPaint, stroke.tool, stroke.strokeWidth, stroke.color,
            prevMidX, prevMidY, last.x, last.y, prev, last, minWidthPx = minWidth
        )
    }

    private fun presentPanPreview(dx: Float, dy: Float) {
        if (!surfaceReady) return
        val bmp = backingBitmap ?: return
        val canvas = try {
            holder.lockCanvas()
        } catch (_: Exception) {
            null
        } ?: return
        try {
            canvas.drawColor(paperColor)
            canvas.drawBitmap(bmp, dx, dy, null)
        } finally {
            runCatching { holder.unlockCanvasAndPost(canvas) }
        }
    }

    private fun presentToSurface(dirty: Rect? = null) {
        if (!surfaceReady) return
        val bmp = backingBitmap ?: return
        val useDirty = dirty != null && !dirty.isEmpty && lassoPath.isEmpty
        val lockRect = if (useDirty) Rect(dirty) else null
        val canvas = try {
            if (lockRect != null) {
                holder.lockCanvas(lockRect)
            } else {
                holder.lockCanvas()
            }
        } catch (_: Exception) {
            null
        } ?: return
        try {
            if (lockRect != null && lockRect.intersect(0, 0, bmp.width, bmp.height)) {
                canvas.drawBitmap(bmp, lockRect, lockRect, null)
            } else {
                canvas.drawBitmap(bmp, 0f, 0f, null)
            }
            // The first point is a preview. The first segment replaces it on the next post.
            val firstPoint = activePoints.singleOrNull()
            if (firstPoint != null) {
                canvas.save()
                canvas.concat(viewMatrix)
                TiltStrokeRenderer.drawSinglePoint(
                    canvas, inkPaint, currentTool, effectivePenStrokeWidth(), strokeColor,
                    firstPoint, minWidthPx = minInkWidthPx()
                )
                canvas.restore()
            }
            if (!lassoPath.isEmpty) {
                canvas.save()
                canvas.translate(dragX, dragY)
                canvas.drawPath(lassoPath, lassoPaint)
                canvas.restore()
            }
            if (hoverPreviewActive) {
                hoverRingPaint.alpha = hoverPreviewAlpha
                if (hoverPreviewIsLasso) {
                    val r = (14f * density).coerceAtLeast(16f)
                    canvas.drawCircle(hoverPreviewX, hoverPreviewY, r, hoverRingPaint)
                    canvas.drawPoint(hoverPreviewX, hoverPreviewY, hoverRingPaint)
                } else {
                    val r = (eraserRadius * scaleFactor).coerceAtLeast(12f)
                    canvas.drawCircle(hoverPreviewX, hoverPreviewY, r, hoverRingPaint)
                }
            }
        } finally {
            runCatching { holder.unlockCanvasAndPost(canvas) }
        }
    }
}
