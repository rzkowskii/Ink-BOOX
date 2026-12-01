package com.neonboox.ink.ink

import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class ToolMode {
    /** Legacy tilt-nib pen. Kept so strokes stored before v1.3 keep their look; not offered in the dock. */
    PEN,
    PENCIL,
    ERASER,
    LASSO,
    PAN_ZOOM,
    /** Default pen: constant width, opaque. Matches ONYX hardware ink exactly, so nothing changes at pen-up. */
    BALLPOINT,
    /** Pressure-sensitive pen (ONYX hardware fountain style). */
    FOUNTAIN;

    /** True for tools that lay down ink (as opposed to erasing, selecting or moving the page). */
    val isInk: Boolean
        get() = this == BALLPOINT || this == FOUNTAIN || this == PEN || this == PENCIL

    companion object {
        /** The tool a new page starts with. */
        val DEFAULT_PEN: ToolMode = BALLPOINT
    }
}

data class InkPoint(
    val x: Float,
    val y: Float,
    val pressure: Float = 0.5f,
    val timestamp: Long = System.currentTimeMillis(),
    /** Optional normalized horizontal stylus tilt in [-1f, 1f] (Wacom ABS_TILT_X -63..63). */
    val tiltX: Float? = null,
    /** Optional normalized vertical stylus tilt in [-1f, 1f] (Wacom ABS_TILT_Y -63..63). */
    val tiltY: Float? = null,
)

data class VectorStroke(
    val id: String = UUID.randomUUID().toString(),
    val pageId: String,
    val points: List<InkPoint>,
    val strokeWidth: Float = 3.2f,
    val color: Int = 0xFF111111.toInt(),
    val tool: ToolMode = ToolMode.PEN,
    val createdAt: Long = System.currentTimeMillis(),
    val layer: String = "user" // "user" or "annotation"
) {
    private class FloatBounds(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    )

    @delegate:Transient
    private val floatBounds: FloatBounds? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        if (points.isEmpty()) {
            null
        } else {
            var minX = Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            for (p in points) {
                if (p.x < minX) minX = p.x
                if (p.y < minY) minY = p.y
                if (p.x > maxX) maxX = p.x
                if (p.y > maxY) maxY = p.y
            }
            FloatBounds(minX, minY, maxX, maxY)
        }
    }

    @delegate:Transient
    private val cachedBounds: RectF by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val b = floatBounds ?: return@lazy RectF()
        RectF(b.left, b.top, b.right, b.bottom)
    }

    fun bounds(): RectF = RectF(cachedBounds)

    fun boundsIntersects(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        pad: Float = 0f,
    ): Boolean {
        val b = floatBounds ?: return false
        return b.right + pad >= left &&
            b.left - pad <= right &&
            b.bottom + pad >= top &&
            b.top - pad <= bottom
    }

    fun toPointsJson(): String {
        val arr = JSONArray()
        for (p in points) {
            val obj = JSONObject()
            obj.put("x", p.x.toDouble())
            obj.put("y", p.y.toDouble())
            obj.put("p", p.pressure.toDouble())
            obj.put("t", p.timestamp)
            p.tiltX?.let { obj.put("tx", it.toDouble()) }
            p.tiltY?.let { obj.put("ty", it.toDouble()) }
            arr.put(obj)
        }
        return arr.toString()
    }

    companion object {
        fun pointsFromJson(json: String): List<InkPoint> {
            val arr = JSONArray(json)
            val list = ArrayList<InkPoint>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val tx = if (obj.has("tx") && !obj.isNull("tx")) obj.optDouble("tx").toFloat().takeIf { it.isFinite() } else null
                val ty = if (obj.has("ty") && !obj.isNull("ty")) obj.optDouble("ty").toFloat().takeIf { it.isFinite() } else null
                list.add(
                    InkPoint(
                        x = obj.getDouble("x").toFloat(),
                        y = obj.getDouble("y").toFloat(),
                        pressure = obj.optDouble("p", 0.5).toFloat(),
                        timestamp = obj.optLong("t", 0L),
                        tiltX = tx,
                        tiltY = ty
                    )
                )
            }
            return list
        }
    }
}

sealed interface StrokeCommand {
    data class Add(val stroke: VectorStroke) : StrokeCommand
    data class Remove(val strokes: List<VectorStroke>) : StrokeCommand
    data class Move(val before: List<VectorStroke>, val after: List<VectorStroke>) : StrokeCommand
}

class UndoRedoStack {
    private val undoStack = ArrayDeque<StrokeCommand>()
    private val redoStack = ArrayDeque<StrokeCommand>()
    // Merge key of the entry on top of the undo stack; 0 = not mergeable.
    private var topMergeKey = 0L

    /**
     * Records a command. A [StrokeCommand.Remove] recorded with the same non-zero [mergeKey] as the
     * entry currently on top is folded into that entry, so one erase gesture is one undo step.
     * Any other record, undo, redo or clear ends the merge window.
     */
    fun record(cmd: StrokeCommand, mergeKey: Long = 0L) {
        val top = undoStack.lastOrNull()
        if (mergeKey != 0L && mergeKey == topMergeKey && cmd is StrokeCommand.Remove && top is StrokeCommand.Remove) {
            val known = top.strokes.mapTo(HashSet(top.strokes.size)) { it.id }
            undoStack[undoStack.lastIndex] = StrokeCommand.Remove(top.strokes + cmd.strokes.filterNot { it.id in known })
            redoStack.clear()
            return
        }
        undoStack.addLast(cmd)
        topMergeKey = mergeKey
        redoStack.clear()
        if (undoStack.size > 200) undoStack.removeFirst()
    }

    fun canUndo(): Boolean = undoStack.isNotEmpty()
    fun canRedo(): Boolean = redoStack.isNotEmpty()

    fun popUndo(): StrokeCommand? {
        topMergeKey = 0L
        val cmd = undoStack.removeLastOrNull() ?: return null
        redoStack.addLast(cmd)
        return cmd
    }

    fun popRedo(): StrokeCommand? {
        topMergeKey = 0L
        val cmd = redoStack.removeLastOrNull() ?: return null
        undoStack.addLast(cmd)
        return cmd
    }

    fun clear() {
        topMergeKey = 0L
        undoStack.clear()
        redoStack.clear()
    }
}
