package com.neonboox.ink

import com.neonboox.ink.ink.InkPoint
import com.neonboox.ink.ink.StrokeCommand
import com.neonboox.ink.ink.ToolMode
import com.neonboox.ink.ink.UndoRedoStack
import com.neonboox.ink.ink.VectorStroke
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PenCoreUnitTests {
    private fun stroke(id: String) = VectorStroke(id = id, pageId = "p", points = listOf(InkPoint(0f, 0f)))

    @Test
    fun eraseBatchesWithSameGestureIdAreOneUndoStep() {
        val stack = UndoRedoStack()
        stack.record(StrokeCommand.Remove(listOf(stroke("a"))), mergeKey = 7L)
        stack.record(StrokeCommand.Remove(listOf(stroke("b"), stroke("a"))), mergeKey = 7L)
        val undone = stack.popUndo() as StrokeCommand.Remove
        assertEquals(listOf("a", "b"), undone.strokes.map { it.id })
        assertFalse(stack.canUndo())
    }

    @Test
    fun differentGestureOrUnkeyedRecordDoesNotMerge() {
        val stack = UndoRedoStack()
        stack.record(StrokeCommand.Remove(listOf(stroke("a"))), mergeKey = 1L)
        stack.record(StrokeCommand.Remove(listOf(stroke("b"))), mergeKey = 2L)
        stack.record(StrokeCommand.Remove(listOf(stroke("c"))))
        stack.record(StrokeCommand.Remove(listOf(stroke("d"))))
        repeat(4) { assertTrue(stack.popUndo() != null) }
        assertNull(stack.popUndo())
    }

    @Test
    fun undoEndsTheMergeWindow() {
        val stack = UndoRedoStack()
        stack.record(StrokeCommand.Remove(listOf(stroke("a"))), mergeKey = 3L)
        stack.record(StrokeCommand.Add(stroke("x")))
        stack.popUndo()
        stack.record(StrokeCommand.Remove(listOf(stroke("b"))), mergeKey = 3L)
        assertEquals(listOf("b"), (stack.popUndo() as StrokeCommand.Remove).strokes.map { it.id })
        assertEquals(listOf("a"), (stack.popUndo() as StrokeCommand.Remove).strokes.map { it.id })
    }

    @Test
    fun inkToolsAndDefaultPen() {
        assertEquals(ToolMode.BALLPOINT, ToolMode.DEFAULT_PEN)
        assertTrue(ToolMode.BALLPOINT.isInk && ToolMode.FOUNTAIN.isInk && ToolMode.PEN.isInk && ToolMode.PENCIL.isInk)
        assertFalse(ToolMode.ERASER.isInk || ToolMode.LASSO.isInk || ToolMode.PAN_ZOOM.isInk)
    }
}
