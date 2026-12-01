package com.neonboox.ink

import com.neonboox.ink.ai.SettingsStore
import com.neonboox.ink.ink.InkPoint
import com.neonboox.ink.ink.TiltStrokeRenderer
import com.neonboox.ink.ink.ToolMode
import com.neonboox.ink.riddle.RiddleDiarySurfaceView
import com.neonboox.ink.ui.InkPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Kaleido3DisplayUnitTests {

    @Test
    fun replayCadence_matches38HzDisplayAndSkipsOverFast60HzFrames() {
        assertEquals(26L, RiddleDiarySurfaceView.DEFAULT_REPLAY_STEP_DELAY_MS)
        assertTrue(
            "Expected 20..24 segments/tick at 38 Hz, got ${RiddleDiarySurfaceView.DEFAULT_REPLAY_SEGMENTS_PER_TICK}",
            RiddleDiarySurfaceView.DEFAULT_REPLAY_SEGMENTS_PER_TICK in 20..24
        )

        // First frame always advances
        assertTrue(RiddleDiarySurfaceView.shouldAdvanceReplayFrame(0L, 1_000_000_000L))

        val t0 = 1_000_000_000L
        // 16.6 ms (60 Hz) frame must not over-submit on a 38 Hz BSR panel
        assertFalse(RiddleDiarySurfaceView.shouldAdvanceReplayFrame(t0, t0 + 16_600_000L))
        // 26.3 ms (38 Hz) vsync frame advances cleanly
        assertTrue(RiddleDiarySurfaceView.shouldAdvanceReplayFrame(t0, t0 + 26_300_000L))
        // Slight vsync jitter (25 ms) on a 38 Hz panel still advances without dropping to 19 Hz
        assertTrue(RiddleDiarySurfaceView.shouldAdvanceReplayFrame(t0, t0 + 25_000_000L))
    }

    @Test
    fun pureWhiteKaleido3Mode_usesPureWhitePaperAndMinimum32PxInk() {
        val pureWhite = InkPalette.colorsFor(SettingsStore.PAPER_MODE_PURE_WHITE)
        assertEquals(0xFFFFFFFF.toInt(), pureWhite.paperArgb)
        assertEquals(0xFFFFFFFF.toInt(), pureWhite.diaryPaperArgb)
        assertEquals(0xFF000000.toInt(), pureWhite.inkBlackArgb)

        val minInk = InkPalette.minInkWidthPx(SettingsStore.PAPER_MODE_PURE_WHITE)
        assertTrue("Expected min ink width >= 3.2px, got $minInk", minInk >= 3.2f)
        assertTrue(InkPalette.effectivePenStrokeWidth(2.4f, SettingsStore.PAPER_MODE_PURE_WHITE) >= 3.2f)
        assertTrue(InkPalette.effectiveSynthesizedStrokeWidth(2.2f, SettingsStore.PAPER_MODE_PURE_WHITE) >= 3.2f)

        // Even at light pressure + tilted hairline, Pure White minWidthPx floor holds >= 3.2px
        val p0 = InkPoint(0f, 0f, pressure = 0.15f, timestamp = 1L, tiltX = 0.7f, tiltY = 0f)
        val p1 = InkPoint(10f, 0f, pressure = 0.15f, timestamp = 2L, tiltX = 0.7f, tiltY = 0f)
        val style = TiltStrokeRenderer.computeSegmentStyle(
            tool = ToolMode.PEN,
            baseWidth = 3.2f,
            p0 = p0,
            p1 = p1,
            minWidthPx = minInk,
        )
        assertTrue("Expected rendered stroke width >= 3.2px, got ${style.strokeWidth}", style.strokeWidth >= 3.2f)
    }
}
