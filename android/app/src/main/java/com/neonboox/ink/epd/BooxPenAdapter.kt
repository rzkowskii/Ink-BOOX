package com.neonboox.ink.epd

import android.graphics.Color
import android.graphics.Rect
import android.util.Log
import android.view.SurfaceView
import com.neonboox.ink.ink.InkPoint
import com.neonboox.ink.ink.TiltStrokeRenderer
import com.neonboox.ink.ink.ToolMode
import com.onyx.android.sdk.data.note.TouchPoint
import com.onyx.android.sdk.pen.RawInputCallback
import com.onyx.android.sdk.pen.TouchHelper
import com.onyx.android.sdk.pen.data.TouchPointList

/**
 * Bridges ONYX TouchHelper raw stylus drawing & erasing to Ink's SurfaceInkView.
 * Tracks whether hardware raw callbacks have actually fired so SurfaceInkView never
 * silently drops stylus events if a specific firmware blocks or delays TouchHelper.
 */
class BooxPenAdapter(
    private val surfaceView: SurfaceView,
    private val onRawEventConfirmed: () -> Unit,
    private val onStrokeCompleted: (points: List<InkPoint>) -> Unit,
    private val onLiveErasePoints: (points: List<InkPoint>) -> Unit,
    private val onPenHoverActive: ((x: Float?, y: Float?) -> Unit)? = null,
    private val onRawEraseBoundary: () -> Unit = {},
) {
    companion object {
        private const val TAG = "BooxPenAdapter"
        private const val POST_RESUME_DELAY_MS = 350L
    }

    @Volatile private var generation = 0
    private var requestedEnabled = false
    private var requestedTool = ToolMode.DEFAULT_PEN
    private var requestedWidth = 3.2f
    private var requestedColor = Color.parseColor("#181818")
    private var requestedExcludeRects: List<Rect> = emptyList()
    private var appliedLimit: Rect? = null
    private var appliedExcludeRects: List<Rect> = emptyList()
    private var touchHelper: TouchHelper? = null
    @Volatile var isOpen: Boolean = false
        private set
    @Volatile var isEnabled: Boolean = false
        private set
    @Volatile var hasConfirmedRawInput: Boolean = false
        private set
    @Volatile var isGestureActive: Boolean = false
        private set

    private val maxPressure: Float = BooxEpdController.maxTouchPressure()
    private val currentStrokePoints = ArrayList<InkPoint>(128)
    private var receivedEraseMoveSamples = false
    private var boundsPending = false
    // Set by discardGesture(): ignore the rest of the stroke in progress until the pen lands again.
    private var dropUntilBegin = false
    // Hardware ink rendering paused (input still live) so app-side repaints reach the panel.
    private var renderSuspended = false
    // True while the ERASER tool is used with the pen tip: the SDK reports that as drawing.
    private var toolEraseGesture = false

    // At pen-down the firmware stops showing the app's ordinary screen updates (dock, menus,
    // replies) and only shows them again when hardware ink render is paused. Without this, a tap
    // on the dock after writing could take seconds to appear. Runs once the pen has rested.
    private val resumeAppPosting = Runnable {
        if (isGestureActive || renderSuspended) return@Runnable
        setRenderSuspended(true)
        setRenderSuspended(false)
    }

    private fun scheduleAppPostingResume() {
        surfaceView.removeCallbacks(resumeAppPosting)
        surfaceView.postDelayed(resumeAppPosting, POST_RESUME_DELAY_MS)
    }

    /** Runs bounds changes deferred during a stroke, after the stroke's commit has been posted. */
    private fun flushPendingBounds(session: Int) {
        if (!boundsPending) return
        surfaceView.postDelayed({ if (session == generation && boundsPending) applyBounds() }, 48L)
    }

    // ONYX ignores an empty exclude list and keeps the previous one (native state is process-wide),
    // so "no exclusions" is sent as a 1 px rect that overwrites it.
    private fun sdkExcludes(): List<Rect> =
        requestedExcludeRects.filterNot { it.isEmpty }.ifEmpty { listOf(Rect(0, 0, 1, 1)) }

    fun open(
        excludeRects: List<Rect>,
        strokeWidth: Float,
        tool: ToolMode,
        enabled: Boolean,
        strokeColor: Int = requestedColor,
    ) {
        if (!BooxEpdController.isBooxDevice) return
        close()
        requestedEnabled = enabled
        requestedTool = tool
        requestedWidth = strokeWidth
        requestedColor = strokeColor
        requestedExcludeRects = excludeRects.map { Rect(it) }
        val session = generation
        surfaceView.post {
            if (session != generation) return@post
            val limit = Rect()
            if (!surfaceView.getLocalVisibleRect(limit) || limit.width() <= 0 || limit.height() <= 0) {
                limit.set(0, 0, surfaceView.width, surfaceView.height)
            }
            if (limit.width() <= 0 || limit.height() <= 0) return@post

            runCatching {
                val callback = object : RawInputCallback() {
                    override fun onBeginRawDrawing(b: Boolean, touchPoint: TouchPoint?) {
                        if (session != generation) return
                        surfaceView.removeCallbacks(resumeAppPosting)
                        dropUntilBegin = false
                        onRawEraseBoundary()
                        isGestureActive = true
                        if (!hasConfirmedRawInput) {
                            hasConfirmedRawInput = true
                            onRawEventConfirmed()
                        }
                        currentStrokePoints.clear()
                        toolEraseGesture = requestedTool == ToolMode.ERASER
                        if (toolEraseGesture) {
                            receivedEraseMoveSamples = false
                            touchPoint?.let { onLiveErasePoints(listOf(it.toInkPoint())) }
                            return
                        }
                        touchPoint?.let { currentStrokePoints.add(it.toInkPoint()) }
                    }

                    override fun onRawDrawingTouchPointMoveReceived(touchPoint: TouchPoint?) {
                        if (session != generation) return
                        if (dropUntilBegin) return
                        if (toolEraseGesture) {
                            touchPoint?.let {
                                receivedEraseMoveSamples = true
                                onLiveErasePoints(listOf(it.toInkPoint()))
                            }
                            return
                        }
                        touchPoint?.let { currentStrokePoints.add(it.toInkPoint()) }
                    }

                    override fun onRawDrawingTouchPointListReceived(touchPointList: TouchPointList?) {
                        if (session != generation) return
                        if (dropUntilBegin) return
                        if (toolEraseGesture) {
                            if (receivedEraseMoveSamples) return
                            val pts = touchPointList?.points ?: return
                            if (pts.isNotEmpty()) {
                                receivedEraseMoveSamples = true
                                onLiveErasePoints(pts.map { it.toInkPoint() })
                            }
                            return
                        }
                        val pts = touchPointList?.points ?: return
                        if (pts.isNotEmpty() && currentStrokePoints.size < pts.size) {
                            currentStrokePoints.clear()
                            for (tp in pts) currentStrokePoints.add(tp.toInkPoint())
                        }
                    }

                    override fun onEndRawDrawing(b: Boolean, touchPoint: TouchPoint?) {
                        if (session != generation) return
                        if (dropUntilBegin) {
                            isGestureActive = false
                            return
                        }
                        isGestureActive = false
                        if (toolEraseGesture) {
                            toolEraseGesture = false
                            touchPoint?.let { onLiveErasePoints(listOf(it.toInkPoint())) }
                            onRawEraseBoundary()
                            flushPendingBounds(session)
                            return
                        }
                        touchPoint?.let { currentStrokePoints.add(it.toInkPoint()) }
                        if (currentStrokePoints.isNotEmpty()) {
                            val committed = currentStrokePoints.toList()
                            currentStrokePoints.clear()
                            onStrokeCompleted(committed)
                        }
                        flushPendingBounds(session)
                        scheduleAppPostingResume()
                    }

                    override fun onBeginRawErasing(b: Boolean, touchPoint: TouchPoint?) {
                        if (session != generation) return
                        dropUntilBegin = false
                        isGestureActive = true
                        if (!hasConfirmedRawInput) {
                            hasConfirmedRawInput = true
                            onRawEventConfirmed()
                        }
                        onRawEraseBoundary()
                        receivedEraseMoveSamples = false
                        // While hardware ink renders, the panel ignores the app's surface posts, so
                        // erased ink would stay visible. Pause rendering for the rubber gesture.
                        setRenderSuspended(true)
                        touchPoint?.let { onLiveErasePoints(listOf(it.toInkPoint())) }
                    }

                    override fun onRawErasingTouchPointMoveReceived(touchPoint: TouchPoint?) {
                        if (session != generation) return
                        if (dropUntilBegin) return
                        touchPoint?.let {
                            val pt = it.toInkPoint()
                            receivedEraseMoveSamples = true
                            onLiveErasePoints(listOf(pt))
                        }
                    }

                    override fun onRawErasingTouchPointListReceived(touchPointList: TouchPointList?) {
                        if (session != generation) return
                        if (dropUntilBegin) return
                        if (receivedEraseMoveSamples) return
                        val pts = touchPointList?.points ?: return
                        if (pts.isNotEmpty()) {
                            receivedEraseMoveSamples = true
                            onLiveErasePoints(pts.map { it.toInkPoint() })
                        }
                    }

                    override fun onEndRawErasing(b: Boolean, touchPoint: TouchPoint?) {
                        if (session != generation) return
                        if (dropUntilBegin) {
                            isGestureActive = false
                            return
                        }
                        isGestureActive = false
                        touchPoint?.let { onLiveErasePoints(listOf(it.toInkPoint())) }
                        onRawEraseBoundary()
                        setRenderSuspended(false)
                        flushPendingBounds(session)
                        scheduleAppPostingResume()
                    }

                    override fun onPenActive(touchPoint: TouchPoint?) {
                        if (session != generation) return
                        onPenHoverActive?.invoke(touchPoint?.x, touchPoint?.y)
                    }
                }

                val helper = TouchHelper.create(surfaceView, callback)
                    .setStrokeWidth(requestedWidth)
                    .setLimitRect(limit, sdkExcludes())
                applyStrokeColor(helper, requestedColor)
                runCatching { helper.enableSideBtnErase(true) }
                helper.openRawDrawing()
                // openRawDrawing() resets the hardware stroke style to PENCIL, so set it afterwards.
                applyToolStyle(helper, requestedTool)
                applyEnabled(helper, requestedEnabled)
                touchHelper = helper
                appliedLimit = Rect(limit)
                appliedExcludeRects = requestedExcludeRects
                isOpen = true
                isEnabled = requestedEnabled
                Log.i(TAG, "ONYX TouchHelper opened on rect=$limit excludes=${requestedExcludeRects.size}")
            }.onFailure {
                Log.w(TAG, "TouchHelper unavailable on this firmware, using direct stylus path: ${it.message}")
                touchHelper = null
                isOpen = false
                isEnabled = false
            }
        }
    }

    fun updateTool(tool: ToolMode, strokeWidth: Float, strokeColor: Int = requestedColor) {
        requestedTool = tool
        requestedWidth = strokeWidth
        requestedColor = strokeColor
        val helper = touchHelper ?: return
        runCatching {
            helper.setStrokeWidth(strokeWidth)
            applyStrokeColor(helper, strokeColor)
            applyToolStyle(helper, tool)
            helper.setRawDrawingRenderEnabled(isEnabled && rendersHardwareInk() && !renderSuspended)
        }.onFailure { Log.w(TAG, "updateTool error: ${it.message}") }
    }

    /**
     * Forgets the stroke in progress without closing the pen session (page turns keep one
     * TouchHelper). Its remaining points and pen-up are ignored, so it cannot land on the new page.
     */
    fun discardGesture() {
        currentStrokePoints.clear()
        isGestureActive = false
        toolEraseGesture = false
        receivedEraseMoveSamples = false
        dropUntilBegin = true
    }

    fun setEnabled(enabled: Boolean) {
        requestedEnabled = enabled
        val helper = touchHelper ?: return
        if (!isOpen || isEnabled == enabled) return
        runCatching {
            applyEnabled(helper, enabled)
            isEnabled = enabled
            if (!enabled) {
                isGestureActive = false
                toolEraseGesture = false
                renderSuspended = false
                onRawEraseBoundary()
            }
        }.onFailure { Log.w(TAG, "setEnabled($enabled) error: ${it.message}") }
        if (!enabled && boundsPending) applyBounds()
    }

    /**
     * Re-applies the limit rect and overlay exclusion rects whenever the SurfaceView
     * resizes, moves, or Compose overlays open/close over it.
     */
    fun updateBounds(excludeRects: List<Rect>) {
        requestedExcludeRects = excludeRects.map { Rect(it) }
        applyBounds()
    }

    private fun applyBounds() {
        val helper = touchHelper ?: return
        if (!isOpen) return
        // Toggling raw drawing with the pen down ends the stroke and wipes its live ink.
        // Apply the new bounds once the pen lifts instead.
        if (isEnabled && isGestureActive) {
            boundsPending = true
            return
        }
        boundsPending = false
        val limit = Rect()
        if (!surfaceView.getLocalVisibleRect(limit) || limit.width() <= 0 || limit.height() <= 0) {
            limit.set(0, 0, surfaceView.width, surfaceView.height)
        }
        if (limit.width() <= 0 || limit.height() <= 0) return
        if (limit == appliedLimit && requestedExcludeRects == appliedExcludeRects) return
        runCatching {
            if (isEnabled) {
                helper.setRawDrawingEnabled(false)
                isEnabled = false
                isGestureActive = false
                onRawEraseBoundary()
            }
            helper.setLimitRect(limit, sdkExcludes())
        }.onFailure { Log.w(TAG, "updateBounds error: ${it.message}") }
            .onSuccess {
                appliedLimit = Rect(limit)
                appliedExcludeRects = requestedExcludeRects
            }
        setEnabled(requestedEnabled)
    }

    fun close() {
        generation++
        surfaceView.removeCallbacks(resumeAppPosting)
        appliedLimit = null
        appliedExcludeRects = emptyList()
        hasConfirmedRawInput = false
        isGestureActive = false
        receivedEraseMoveSamples = false
        boundsPending = false
        toolEraseGesture = false
        renderSuspended = false
        val helper = touchHelper ?: return
        runCatching {
            if (isEnabled) helper.setRawDrawingEnabled(false)
            helper.closeRawDrawing()
        }.onFailure { Log.w(TAG, "close error: ${it.message}") }
        touchHelper = null
        isOpen = false
        isEnabled = false
    }

    /**
     * Pauses or resumes hardware ink rendering while keeping pen input live, so repaints that remove
     * ink (erase, undo) reach the panel. No effect unless raw drawing is on and the tool draws ink.
     */
    fun setRenderSuspended(suspended: Boolean) {
        val helper = touchHelper ?: return
        if (!isOpen || !isEnabled || !rendersHardwareInk() || renderSuspended == suspended) return
        runCatching { helper.setRawDrawingRenderEnabled(!suspended) }
            .onSuccess { renderSuspended = suspended }
            .onFailure { Log.w(TAG, "setRenderSuspended($suspended) error: ${it.message}") }
    }

    private fun applyStrokeColor(helper: TouchHelper, color: Int) {
        runCatching { helper.setStrokeColor(color) }
    }

    private fun rendersHardwareInk(): Boolean =
        requestedTool.isInk

    private fun applyEnabled(helper: TouchHelper, enabled: Boolean) {
        // Style is a process-wide firmware setting that another surface's close resets to PENCIL.
        if (enabled && rendersHardwareInk()) {
            applyToolStyle(helper, requestedTool)
            runCatching { helper.setStrokeWidth(requestedWidth) }
            applyStrokeColor(helper, requestedColor)
        }
        helper.setRawDrawingEnabled(enabled)
        // The SDK toggles rendering and input together. Erasing only needs raw input.
        if (enabled && (!rendersHardwareInk() || renderSuspended)) helper.setRawDrawingRenderEnabled(false)
    }

    private fun applyToolStyle(helper: TouchHelper, tool: ToolMode) {
        val style = when (tool) {
            // ONYX "pencil" is its plain constant-width style.
            ToolMode.BALLPOINT, ToolMode.PENCIL -> TouchHelper.STROKE_STYLE_PENCIL
            else -> TouchHelper.STROKE_STYLE_FOUNTAIN
        }
        runCatching { helper.setStrokeStyle(style) }
    }

    private fun TouchPoint.toInkPoint(): InkPoint {
        val normPressure = (pressure / maxPressure).coerceIn(0.08f, 1.0f)
        val (tx, ty) = TiltStrokeRenderer.normalizeRawTilt(tiltX, tiltY)
        return InkPoint(
            x = x,
            y = y,
            pressure = normPressure,
            timestamp = timestamp,
            tiltX = tx,
            tiltY = ty
        )
    }
}
