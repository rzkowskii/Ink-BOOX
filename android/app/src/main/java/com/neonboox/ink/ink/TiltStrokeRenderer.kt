package com.neonboox.ink.ink

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Computes and renders Wacom EMR tilt-aware strokes for BOOX Tab Ultra C Pro:
 * - ToolMode.PENCIL: natural graphite tilt-shading (broadens and softens lead when tilted on its side).
 * - ToolMode.PEN: angled fountain-pen / calligraphy nib variation (thick cross-strokes, thin hairlines).
 *
 * All math helpers are pure Kotlin so they can be verified directly in JVM unit tests.
 */
object TiltStrokeRenderer {
    /** BOOX Tab Ultra C Pro Wacom EMR digitizer reports ABS_TILT_X / ABS_TILT_Y in -63..63. */
    const val WACOM_MAX_TILT: Float = 63f

    /** Maximum raw EMR hover distance (ABS_DISTANCE: 0..255). */
    const val WACOM_MAX_HOVER_DISTANCE: Float = 255f

    data class SegmentStyle(
        val strokeWidth: Float,
        val alpha: Int,
        val shadePassWidth: Float = 0f,
        val shadePassAlpha: Int = 0,
        val shadeOffsetX: Float = 0f,
        val shadeOffsetY: Float = 0f,
    )

    private class MutableSegmentStyle {
        var strokeWidth: Float = 0f
        var alpha: Int = 255
        var shadePassWidth: Float = 0f
        var shadePassAlpha: Int = 0
        var shadeOffsetX: Float = 0f
        var shadeOffsetY: Float = 0f
    }

    private val scratchStyle = ThreadLocal.withInitial { MutableSegmentStyle() }

    /**
     * Normalizes raw Wacom ABS_TILT_X / ABS_TILT_Y (-63..63) to [-1f, 1f].
     * Returns (null, null) when both axes are zero (upright or tilt unavailable) to keep storage compact.
     */
    fun normalizeRawTilt(rawTiltX: Int, rawTiltY: Int): Pair<Float?, Float?> {
        if (rawTiltX == 0 && rawTiltY == 0) return null to null
        val tx = (rawTiltX / WACOM_MAX_TILT).coerceIn(-1f, 1f)
        val ty = (rawTiltY / WACOM_MAX_TILT).coerceIn(-1f, 1f)
        return tx to ty
    }

    /**
     * Converts Android MotionEvent polar tilt (AXIS_TILT in [0, pi/2], AXIS_ORIENTATION in [-pi, pi])
     * into normalized cartesian (tiltX, tiltY) in [-1f, 1f].
     */
    fun tiltFromPolar(tiltRad: Float, orientationRad: Float): Pair<Float?, Float?> {
        if (!tiltRad.isFinite() || tiltRad <= 0.001f) return null to null
        val clampedTilt = tiltRad.coerceIn(0f, (PI / 2.0).toFloat())
        val sinTilt = sin(clampedTilt)
        if (sinTilt <= 0.001f) return null to null
        val orient = if (orientationRad.isFinite()) orientationRad else 0f
        val tx = (sinTilt * sin(orient)).coerceIn(-1f, 1f)
        val ty = (-sinTilt * cos(orient)).coerceIn(-1f, 1f)
        return tx to ty
    }

    fun tiltFromMotionEvent(event: MotionEvent, pointerIndex: Int = 0): Pair<Float?, Float?> {
        val tilt = event.getAxisValue(MotionEvent.AXIS_TILT, pointerIndex)
        val orientation = event.getAxisValue(MotionEvent.AXIS_ORIENTATION, pointerIndex)
        return tiltFromPolar(tilt, orientation)
    }

    fun historicalTiltFromMotionEvent(
        event: MotionEvent,
        historyPos: Int,
        pointerIndex: Int = 0,
    ): Pair<Float?, Float?> {
        val tilt = event.getHistoricalAxisValue(MotionEvent.AXIS_TILT, pointerIndex, historyPos)
        val orientation = event.getHistoricalAxisValue(MotionEvent.AXIS_ORIENTATION, pointerIndex, historyPos)
        return tiltFromPolar(tilt, orientation)
    }

    /**
     * Computes a subtle E-Ink-friendly alpha for the hover preview ring based on EMR hover distance.
     * Supports both raw 0..255 ABS_DISTANCE values and normalized 0..1 driver values.
     */
    fun hoverRingAlpha(axisDistance: Float): Int {
        if (!axisDistance.isFinite() || axisDistance <= 0f) return 185
        val normalized = if (axisDistance > 1.5f) {
            (axisDistance / WACOM_MAX_HOVER_DISTANCE).coerceIn(0f, 1f)
        } else {
            axisDistance.coerceIn(0f, 1f)
        }
        // Crisper when close to the glass (185), subtler when hovering high (85)
        return (185f - normalized * 100f).toInt().coerceIn(85, 185)
    }

    private fun computeSegmentStyleInto(
        out: MutableSegmentStyle,
        tool: ToolMode,
        baseWidth: Float,
        p0: InkPoint,
        p1: InkPoint,
        baseAlpha: Int = 255,
        minWidthPx: Float = 0f,
    ) {
        val clampedBaseAlpha = baseAlpha.coerceIn(0, 255)
        val alphaScale = clampedBaseAlpha / 255f
        val pressure = p1.pressure.coerceIn(0.08f, 1.0f)
        val hasTilt = p1.tiltX != null || p1.tiltY != null || p0.tiltX != null || p0.tiltY != null
        val tx = (p1.tiltX ?: p0.tiltX ?: 0f).coerceIn(-1f, 1f)
        val ty = (p1.tiltY ?: p0.tiltY ?: 0f).coerceIn(-1f, 1f)
        val tiltMag = if (hasTilt) hypot(tx, ty).coerceIn(0f, 1f) else 0f

        out.shadePassWidth = 0f
        out.shadePassAlpha = 0
        out.shadeOffsetX = 0f
        out.shadeOffsetY = 0f

        when (tool) {
            ToolMode.PENCIL -> {
                val shadeFactor = ((tiltMag - 0.18f) / 0.82f).coerceIn(0f, 1f)
                val coreWidth = (baseWidth * (0.50f + pressure * 0.72f) * (1f + shadeFactor * 1.15f))
                    .coerceAtLeast(minWidthPx)
                val uprightAlpha = 165f + pressure * 55f
                val shadedAlpha = 95f + pressure * 48f
                val coreAlpha = ((uprightAlpha + (shadedAlpha - uprightAlpha) * shadeFactor) * alphaScale)
                    .toInt()
                    .coerceIn(0, 255)

                out.strokeWidth = coreWidth
                out.alpha = coreAlpha
                if (shadeFactor > 0.10f) {
                    val shadeWidth = (baseWidth * (1.20f + pressure * 0.85f) * (1f + shadeFactor * 2.25f))
                        .coerceAtLeast(minWidthPx)
                    val shadeAlpha = ((44f + 54f * pressure) * shadeFactor * alphaScale)
                        .toInt()
                        .coerceIn(0, 140)
                    val offsetMag = baseWidth * 0.45f * shadeFactor
                    out.shadePassWidth = shadeWidth
                    out.shadePassAlpha = shadeAlpha
                    out.shadeOffsetX = tx * offsetMag
                    out.shadeOffsetY = ty * offsetMag
                }
            }

            ToolMode.PEN -> {
                // Calibrated to closely match ONYX STROKE_STYLE_FOUNTAIN weight progression
                val pressureWidth = baseWidth * (0.65f + pressure * 0.70f)
                val dx = p1.x - p0.x
                val dy = p1.y - p0.y
                val dist = if (hasTilt && tiltMag > 0.10f) hypot(dx, dy) else 0f
                if (hasTilt && tiltMag > 0.10f && dist > 0.25f) {
                    val nibAngle = atan2(ty, tx)
                    val strokeAngle = atan2(dy, dx)
                    val cross = abs(sin(strokeAngle - nibAngle))
                    val nibInfluence = ((tiltMag - 0.10f) / 0.65f).coerceIn(0f, 1f)
                    // 0.42x parallel to nib (thin hairline) -> 1.45x perpendicular to nib (broad downstroke)
                    val targetMultiplier = 0.42f + 1.03f * cross
                    val nibMultiplier = 1f + nibInfluence * (targetMultiplier - 1f)
                    out.strokeWidth = (pressureWidth * nibMultiplier).coerceAtLeast(maxOf(baseWidth * 0.28f, minWidthPx))
                } else {
                    out.strokeWidth = pressureWidth.coerceAtLeast(minWidthPx)
                }
                out.alpha = clampedBaseAlpha
            }

            ToolMode.BALLPOINT -> {
                // Constant width, opaque: identical to ONYX hardware ink, so pen-up changes nothing.
                out.strokeWidth = baseWidth.coerceAtLeast(minWidthPx)
                out.alpha = clampedBaseAlpha
            }

            ToolMode.FOUNTAIN -> {
                // Pressure only (no tilt nib), following ONYX STROKE_STYLE_FOUNTAIN.
                out.strokeWidth = (baseWidth * (0.65f + pressure * 0.70f)).coerceAtLeast(minWidthPx)
                out.alpha = clampedBaseAlpha
            }

            else -> {
                out.strokeWidth = (baseWidth * (0.55f + pressure * 0.85f)).coerceAtLeast(minWidthPx)
                out.alpha = clampedBaseAlpha
            }
        }
    }

    /**
     * Computes segment width, alpha, and optional graphite shading pass from stylus pressure and tilt.
     */
    fun computeSegmentStyle(
        tool: ToolMode,
        baseWidth: Float,
        p0: InkPoint,
        p1: InkPoint,
        baseAlpha: Int = 255,
        minWidthPx: Float = 0f,
    ): SegmentStyle {
        val s = scratchStyle.get()!!
        computeSegmentStyleInto(s, tool, baseWidth, p0, p1, baseAlpha, minWidthPx)
        return SegmentStyle(
            strokeWidth = s.strokeWidth,
            alpha = s.alpha,
            shadePassWidth = s.shadePassWidth,
            shadePassAlpha = s.shadePassAlpha,
            shadeOffsetX = s.shadeOffsetX,
            shadeOffsetY = s.shadeOffsetY,
        )
    }

    fun drawSegment(
        canvas: Canvas,
        paint: Paint,
        tool: ToolMode,
        baseWidth: Float,
        color: Int,
        p0: InkPoint,
        p1: InkPoint,
        baseAlpha: Int = 255,
        minWidthPx: Float = 0f,
    ) {
        val style = scratchStyle.get()!!
        computeSegmentStyleInto(style, tool, baseWidth, p0, p1, baseAlpha, minWidthPx)
        paint.color = color
        if (style.shadePassAlpha > 0 && style.shadePassWidth > 0f) {
            paint.alpha = style.shadePassAlpha
            paint.strokeWidth = style.shadePassWidth
            canvas.drawLine(
                p0.x + style.shadeOffsetX,
                p0.y + style.shadeOffsetY,
                p1.x + style.shadeOffsetX,
                p1.y + style.shadeOffsetY,
                paint
            )
        }
        paint.alpha = style.alpha
        paint.strokeWidth = style.strokeWidth
        canvas.drawLine(p0.x, p0.y, p1.x, p1.y, paint)
    }

    fun drawLineSegment(
        canvas: Canvas,
        paint: Paint,
        tool: ToolMode,
        baseWidth: Float,
        color: Int,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        p0: InkPoint,
        p1: InkPoint,
        baseAlpha: Int = 255,
        minWidthPx: Float = 0f,
    ) {
        val style = scratchStyle.get()!!
        computeSegmentStyleInto(style, tool, baseWidth, p0, p1, baseAlpha, minWidthPx)
        paint.color = color
        if (style.shadePassAlpha > 0 && style.shadePassWidth > 0f) {
            paint.alpha = style.shadePassAlpha
            paint.strokeWidth = style.shadePassWidth
            canvas.drawLine(
                x0 + style.shadeOffsetX,
                y0 + style.shadeOffsetY,
                x1 + style.shadeOffsetX,
                y1 + style.shadeOffsetY,
                paint
            )
        }
        paint.alpha = style.alpha
        paint.strokeWidth = style.strokeWidth
        canvas.drawLine(x0, y0, x1, y1, paint)
    }

    fun drawQuadSegment(
        canvas: Canvas,
        paint: Paint,
        reusablePath: Path,
        tool: ToolMode,
        baseWidth: Float,
        color: Int,
        startX: Float,
        startY: Float,
        ctrl: InkPoint,
        endX: Float,
        endY: Float,
        prevPoint: InkPoint,
        baseAlpha: Int = 255,
        minWidthPx: Float = 0f,
    ) {
        val style = scratchStyle.get()!!
        computeSegmentStyleInto(style, tool, baseWidth, prevPoint, ctrl, baseAlpha, minWidthPx)
        paint.color = color
        if (style.shadePassAlpha > 0 && style.shadePassWidth > 0f) {
            paint.alpha = style.shadePassAlpha
            paint.strokeWidth = style.shadePassWidth
            reusablePath.rewind()
            reusablePath.moveTo(startX + style.shadeOffsetX, startY + style.shadeOffsetY)
            reusablePath.quadTo(
                ctrl.x + style.shadeOffsetX,
                ctrl.y + style.shadeOffsetY,
                endX + style.shadeOffsetX,
                endY + style.shadeOffsetY,
            )
            canvas.drawPath(reusablePath, paint)
        }
        paint.alpha = style.alpha
        paint.strokeWidth = style.strokeWidth
        reusablePath.rewind()
        reusablePath.moveTo(startX, startY)
        reusablePath.quadTo(ctrl.x, ctrl.y, endX, endY)
        canvas.drawPath(reusablePath, paint)
    }

    fun drawSinglePoint(
        canvas: Canvas,
        paint: Paint,
        tool: ToolMode,
        baseWidth: Float,
        color: Int,
        point: InkPoint,
        baseAlpha: Int = 255,
        minWidthPx: Float = 0f,
    ) {
        val style = scratchStyle.get()!!
        computeSegmentStyleInto(style, tool, baseWidth, point, point, baseAlpha, minWidthPx)
        paint.color = color
        if (style.shadePassAlpha > 0 && style.shadePassWidth > 0f) {
            paint.alpha = style.shadePassAlpha
            paint.strokeWidth = style.shadePassWidth
            canvas.drawPoint(point.x + style.shadeOffsetX, point.y + style.shadeOffsetY, paint)
        }
        paint.alpha = style.alpha
        paint.strokeWidth = style.strokeWidth
        canvas.drawPoint(point.x, point.y, paint)
    }

    fun dirtyRectPadding(tool: ToolMode, baseWidth: Float, scaleFactor: Float = 1f): Int {
        val multiplier = if (tool == ToolMode.PENCIL) 5.0f else 3.2f
        return (baseWidth * multiplier * scaleFactor).toInt() + 14
    }
}
