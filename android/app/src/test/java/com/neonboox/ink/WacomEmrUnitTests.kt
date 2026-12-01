package com.neonboox.ink

import com.neonboox.ink.ink.InkPoint
import com.neonboox.ink.ink.TiltStrokeRenderer
import com.neonboox.ink.ink.ToolMode
import com.neonboox.ink.ink.VectorStroke
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class WacomEmrUnitTests {

    @Test
    fun inkPoint_optionalTiltJsonRoundTripAndBackwardsCompat() {
        val stroke = VectorStroke(
            id = "tilt-1",
            pageId = "p-1",
            tool = ToolMode.PENCIL,
            points = listOf(
                InkPoint(10f, 20f, 0.5f, 100L),
                InkPoint(30f, 40f, 0.8f, 110L, tiltX = -0.5f, tiltY = 0.75f)
            )
        )
        val json = stroke.toPointsJson()
        // First point has no tilt so JSON stays compact for non-tilt points
        assertTrue(json.contains("\"tx\":-0.5"))
        assertTrue(json.contains("\"ty\":0.75"))

        val restored = VectorStroke.pointsFromJson(json)
        assertEquals(2, restored.size)
        assertNull(restored[0].tiltX)
        assertNull(restored[0].tiltY)
        assertEquals(-0.5f, restored[1].tiltX!!, 0.001f)
        assertEquals(0.75f, restored[1].tiltY!!, 0.001f)

        // Legacy JSON without tilt keys still parses cleanly
        val legacy = VectorStroke.pointsFromJson("""[{"x":5,"y":6,"p":0.6,"t":50}]""")
        assertEquals(1, legacy.size)
        assertNull(legacy[0].tiltX)
        assertNull(legacy[0].tiltY)
    }

    @Test
    fun normalizeRawTilt_mapsWacomRangeMinus63To63() {
        val (zeroX, zeroY) = TiltStrokeRenderer.normalizeRawTilt(0, 0)
        assertNull(zeroX)
        assertNull(zeroY)

        val (maxX, minY) = TiltStrokeRenderer.normalizeRawTilt(63, -63)
        assertEquals(1.0f, maxX!!, 0.001f)
        assertEquals(-1.0f, minY!!, 0.001f)

        val (clampedX, clampedY) = TiltStrokeRenderer.normalizeRawTilt(90, -90)
        assertEquals(1.0f, clampedX!!, 0.001f)
        assertEquals(-1.0f, clampedY!!, 0.001f)

        val (halfX, halfY) = TiltStrokeRenderer.normalizeRawTilt(31, 0)
        assertEquals(31f / 63f, halfX!!, 0.001f)
        assertEquals(0f, halfY!!, 0.001f)
    }

    @Test
    fun tiltFromPolar_convertsMotionEventAxesToCartesian() {
        val (noneX, noneY) = TiltStrokeRenderer.tiltFromPolar(0f, 0f)
        assertNull(noneX)
        assertNull(noneY)

        // Tilted 90 deg toward right (+X -> orientation = pi/2)
        val (rightX, rightY) = TiltStrokeRenderer.tiltFromPolar((PI / 2.0).toFloat(), (PI / 2.0).toFloat())
        assertEquals(1.0f, rightX!!, 0.001f)
        assertEquals(0.0f, rightY!!, 0.001f)

        // Tilted 30 deg toward top (-Y -> orientation = 0)
        val (topX, topY) = TiltStrokeRenderer.tiltFromPolar((PI / 6.0).toFloat(), 0f)
        assertEquals(0.0f, topX!!, 0.001f)
        assertEquals(-0.5f, topY!!, 0.001f)
    }

    @Test
    fun pencilTiltShading_broadensAndSoftensWhenTilted() {
        val upright0 = InkPoint(0f, 0f, pressure = 0.6f, tiltX = 0.05f, tiltY = 0.05f)
        val upright1 = InkPoint(10f, 0f, pressure = 0.6f, tiltX = 0.05f, tiltY = 0.05f)
        val uprightStyle = TiltStrokeRenderer.computeSegmentStyle(ToolMode.PENCIL, 3.2f, upright0, upright1)

        val tilted0 = InkPoint(0f, 0f, pressure = 0.6f, tiltX = 0.85f, tiltY = 0.25f)
        val tilted1 = InkPoint(10f, 0f, pressure = 0.6f, tiltX = 0.85f, tiltY = 0.25f)
        val tiltedStyle = TiltStrokeRenderer.computeSegmentStyle(ToolMode.PENCIL, 3.2f, tilted0, tilted1)

        assertEquals(0, uprightStyle.shadePassAlpha)
        assertTrue("Tilted pencil should be wider than upright", tiltedStyle.strokeWidth > uprightStyle.strokeWidth * 1.5f)
        assertTrue("Tilted pencil core alpha should soften for shading", tiltedStyle.alpha < uprightStyle.alpha)
        assertTrue("Tilted pencil should emit a broad graphite shading pass", tiltedStyle.shadePassAlpha > 0)
        assertTrue("Shading pass should be wider than core", tiltedStyle.shadePassWidth > tiltedStyle.strokeWidth)
        assertTrue("Shading offset should align with positive tiltX", tiltedStyle.shadeOffsetX > 0f)
    }

    @Test
    fun fountainPenNibAngle_variesWidthByStrokeDirectionVsTilt() {
        // Stylus tilted right (+X, nib slit along X axis)
        val p0 = InkPoint(0f, 0f, pressure = 0.6f, tiltX = 0.8f, tiltY = 0.0f)
        val parallelEnd = InkPoint(20f, 0f, pressure = 0.6f, tiltX = 0.8f, tiltY = 0.0f)
        val crossEnd = InkPoint(0f, 20f, pressure = 0.6f, tiltX = 0.8f, tiltY = 0.0f)

        val hairline = TiltStrokeRenderer.computeSegmentStyle(ToolMode.PEN, 3.2f, p0, parallelEnd)
        val broad = TiltStrokeRenderer.computeSegmentStyle(ToolMode.PEN, 3.2f, p0, crossEnd)

        assertTrue(
            "Cross-nib stroke (${broad.strokeWidth}) must be much wider than parallel hairline (${hairline.strokeWidth})",
            broad.strokeWidth > hairline.strokeWidth * 2.2f
        )

        // Without tilt data, direction has no effect
        val neutral0 = InkPoint(0f, 0f, pressure = 0.6f)
        val neutralH = TiltStrokeRenderer.computeSegmentStyle(ToolMode.PEN, 3.2f, neutral0, InkPoint(20f, 0f, 0.6f))
        val neutralV = TiltStrokeRenderer.computeSegmentStyle(ToolMode.PEN, 3.2f, neutral0, InkPoint(0f, 20f, 0.6f))
        assertEquals(neutralH.strokeWidth, neutralV.strokeWidth, 0.001f)
    }

    @Test
    fun hoverRingAlpha_scalesSmoothlyWithAbsDistance() {
        val nearRaw = TiltStrokeRenderer.hoverRingAlpha(10f)
        val midRaw = TiltStrokeRenderer.hoverRingAlpha(128f)
        val farRaw = TiltStrokeRenderer.hoverRingAlpha(255f)
        assertTrue(nearRaw > midRaw)
        assertTrue(midRaw > farRaw)
        assertTrue(farRaw >= 85)
        assertFalse(nearRaw > 185)

        // Also works if driver normalizes AXIS_DISTANCE to 0..1
        val nearNorm = TiltStrokeRenderer.hoverRingAlpha(0.05f)
        val farNorm = TiltStrokeRenderer.hoverRingAlpha(0.95f)
        assertTrue(nearNorm > farNorm)
    }

    @Test
    fun dirtyRectPadding_expandsForTiltedPencilAndScale() {
        val penPad = TiltStrokeRenderer.dirtyRectPadding(ToolMode.PEN, 3.2f, 1.0f)
        val pencilPad = TiltStrokeRenderer.dirtyRectPadding(ToolMode.PENCIL, 3.2f, 1.0f)
        val zoomedPencilPad = TiltStrokeRenderer.dirtyRectPadding(ToolMode.PENCIL, 3.2f, 2.0f)
        assertTrue("Pencil dirty pad should exceed pen pad for shading pass", pencilPad > penPad)
        assertTrue("Zoomed dirty pad should scale up", zoomedPencilPad > pencilPad)
    }
}
