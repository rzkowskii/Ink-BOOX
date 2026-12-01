package com.neonboox.ink.epd

import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.View
import com.onyx.android.sdk.api.device.epd.EpdController
import com.onyx.android.sdk.api.device.epd.UpdateMode
import com.onyx.android.sdk.device.Device
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * The only place that talks to ONYX's e-paper (EPD) firmware API.
 *
 * Every ONYX SDK call is reflection into the firmware class `android.onyx.ViewUpdateHelper`.
 * Android blocks that reflection for normal apps, and the SDK then does nothing without any
 * error. [unlockOnyxFramework] must therefore run before the first ONYX class loads, and
 * [frameworkAccessOk] reports whether the firmware is really reachable.
 *
 * All methods are safe to call on non-BOOX devices and emulators (they do nothing there).
 * Call from the main thread.
 */
object BooxEpdController {
    private const val TAG = "BooxEpdController"
    private const val MIN_GC_INTERVAL_MS = 950L

    /** Weighted partial updates allowed before an idle ghost-clearing refresh is due. */
    const val GHOST_BUDGET = 96
    const val WEIGHT_PEN_STROKE = 1
    /** Removing ink leaves a visible ghost, so it uses the budget faster. */
    const val WEIGHT_ERASE = 9

    @Volatile private var lastFullRefreshMs: Long = 0L
    @Volatile private var partialUpdateCount: Int = 0
    @Volatile private var unlockAttempted = false
    private val fastOwners = HashSet<String>()

    val isBooxDevice: Boolean by lazy {
        val brand = Build.BRAND.lowercase()
        val manufacturer = Build.MANUFACTURER.lowercase()
        val model = Build.MODEL.lowercase()
        brand.contains("onyx") || manufacturer.contains("onyx") ||
            brand.contains("boox") || model.contains("tabultrac") || model.contains("boox")
    }

    /**
     * Lifts Android's hidden-API restriction for the firmware classes the ONYX SDK reflects into.
     * Call once from Application.attachBaseContext, before any `com.onyx` class is touched
     * (this method itself only uses android.os.Build and the bypass library).
     */
    fun unlockOnyxFramework() {
        if (unlockAttempted) return
        unlockAttempted = true
        if (!isBooxDevice || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        val ok = runCatching {
            // ONYX adds its e-paper and pen entry points to these framework classes.
            HiddenApiBypass.addHiddenApiExemptions(
                "Landroid/onyx/",
                "Landroid/view/View;",
                "Landroid/view/ViewRootImpl;",
                "Landroid/view/SurfaceView;",
                "Landroid/os/Build;",
                "Landroid/os/SystemProperties;",
                // Finger-touch (palm) regions and window bounds the pen SDK queries.
                "Landroid/hardware/input/InputManager;",
                "Landroid/app/ActivityManager;->getTaskBounds",
                "Landroid/app/ActivityManager;->getTaskWindowingMode",
                "Landroid/app/ActivityManager;->isSystemInMultiWindowMode",
                "Landroid/app/ActivityManager;->getCurrentFocusTaskBound",
            )
        }.onFailure { Log.e(TAG, "Hidden-API exemption failed; ONYX pen and refresh calls will do nothing", it) }
            .getOrDefault(false)
        Log.i(TAG, "ONYX framework unlock requested: $ok")
    }

    /**
     * True when the firmware pen/e-paper entry points can really be reached. When this is false the
     * ONYX SDK silently does nothing, so callers must not rely on hardware ink or refresh modes.
     */
    val frameworkAccessOk: Boolean by lazy {
        if (!isBooxDevice) return@lazy false
        runCatching {
            val helper = Class.forName("android.onyx.ViewUpdateHelper")
            helper.declaredMethods.any { it.name == "setScreenHandWritingPenState" }
        }.onFailure { Log.e(TAG, "ONYX firmware API not reachable: ${it.message}") }
            .getOrDefault(false)
            .also { Log.i(TAG, "ONYX firmware API reachable: $it") }
    }

    private val regalSupport: Boolean by lazy {
        isBooxDevice && runCatching { Device.currentDevice().supportRegal() }.getOrDefault(false)
    }

    /** Whether the panel has the flicker-free REGAL text waveform. */
    fun regalSupported(): Boolean = regalSupport

    // ---- Per-view default update modes -------------------------------------------------------

    /** GU: fast partial updates for the drawing surface. */
    fun setPartialDrawingMode(view: View) {
        if (!isBooxDevice) return
        runCatching {
            EpdController.setViewDefaultUpdateMode(view, UpdateMode.GU)
        }.onFailure { Log.w(TAG, "setPartialDrawingMode fallback: ${it.message}") }
    }

    /** REGAL: low-ghosting updates for text that changes rarely. */
    fun setRegalReadingMode(view: View) {
        if (!isBooxDevice) return
        runCatching {
            EpdController.setViewDefaultUpdateMode(view, UpdateMode.REGAL)
        }.onFailure { Log.w(TAG, "setRegalReadingMode fallback: ${it.message}") }
    }

    /** Standing mode for the Compose root: REGAL where the panel has it, otherwise GU. */
    fun applyRootReadingMode(root: View) {
        if (!isBooxDevice) return
        runCatching {
            EpdController.setViewDefaultUpdateMode(root, if (regalSupported()) UpdateMode.REGAL else UpdateMode.GU)
        }.onFailure { Log.w(TAG, "applyRootReadingMode fallback: ${it.message}") }
    }

    /**
     * Runs [post] (a surface post) in ONYX's handwriting-repaint mode, which swaps firmware-drawn
     * ink for the app's own rendering without a visible flash, then restores GU.
     */
    inline fun withHandwritingRepaint(view: View, post: () -> Unit) {
        if (!isBooxDevice) {
            post()
            return
        }
        setHandwritingRepaintMode(view)
        try {
            post()
        } finally {
            setPartialDrawingMode(view)
        }
    }

    @PublishedApi
    internal fun setHandwritingRepaintMode(view: View) {
        runCatching {
            EpdController.setViewDefaultUpdateMode(view, UpdateMode.HAND_WRITING_REPAINT_MODE)
        }.onFailure { Log.w(TAG, "setHandwritingRepaintMode fallback: ${it.message}") }
    }

    // ---- Refreshes ---------------------------------------------------------------------------

    /**
     * Full GC (flashing) refresh of [view]. Requests inside [MIN_GC_INTERVAL_MS] of the last one are
     * dropped unless [force] is set, so back-to-back callers do not double-flash.
     * Returns true when a refresh was issued.
     *
     * Never call while hardware ink is enabled or the pen is down: pause raw drawing first.
     */
    fun fullRefresh(view: View, force: Boolean = false): Boolean {
        val now = SystemClock.uptimeMillis()
        if (!force && now - lastFullRefreshMs < MIN_GC_INTERVAL_MS) return false
        lastFullRefreshMs = now
        partialUpdateCount = 0

        if (!isBooxDevice) {
            view.invalidate()
            return true
        }
        runCatching {
            EpdController.invalidate(view, UpdateMode.GC)
        }.onFailure {
            Log.w(TAG, "fullRefresh fallback: ${it.message}")
            view.invalidate()
        }
        return true
    }

    /**
     * The Refresh button: one GC (flashing) refresh of the whole panel, status bar included, which
     * clears all ghosting. App posting is switched back on first so the flash shows current content.
     * Pause hardware ink before calling from a writing surface.
     */
    fun userFullRefresh(view: View) {
        lastFullRefreshMs = SystemClock.uptimeMillis()
        partialUpdateCount = 0
        if (!isBooxDevice) {
            view.rootView.invalidate()
            return
        }
        runCatching { EpdController.leaveScribbleMode(view) }
        runCatching {
            EpdController.repaintEveryThing(UpdateMode.GC)
        }.onFailure {
            Log.w(TAG, "userFullRefresh fallback: ${it.message}")
            runCatching { EpdController.refreshScreen(view.rootView, UpdateMode.GC) }
            view.rootView.invalidate()
        }
    }

    /** Milliseconds until a non-forced [fullRefresh] would be accepted (0 = now). */
    fun msUntilGcAllowed(): Long =
        (MIN_GC_INTERVAL_MS - (SystemClock.uptimeMillis() - lastFullRefreshMs)).coerceAtLeast(0L)

    /** Refreshes one view-local rectangle with [mode] (for example GC to clear an erase ghost). */
    fun refreshRegion(view: View, rect: Rect, mode: UpdateMode = UpdateMode.GC) {
        if (!isBooxDevice || rect.isEmpty) return
        runCatching {
            EpdController.refreshScreenRegion(view, rect.left, rect.top, rect.width(), rect.height(), mode)
        }.onFailure { Log.w(TAG, "refreshRegion fallback: ${it.message}") }
    }

    /** Repaints [view] once in REGAL without a flash (cleans light ghosting after fast mode). */
    fun softRefresh(view: View) {
        if (!isBooxDevice) {
            view.invalidate()
            return
        }
        runCatching {
            EpdController.invalidate(view, if (regalSupported()) UpdateMode.REGAL else UpdateMode.GU)
        }.onFailure { view.invalidate() }
    }

    // ---- Ghosting budget ---------------------------------------------------------------------

    /** Counts a partial update against the ghosting budget. */
    fun recordPartialUpdate(weight: Int = WEIGHT_PEN_STROKE) {
        partialUpdateCount = (partialUpdateCount + weight).coerceAtMost(GHOST_BUDGET)
    }

    val needsGhostClearing: Boolean
        get() = isBooxDevice && partialUpdateCount >= GHOST_BUDGET

    fun resetPartialCounter() {
        partialUpdateCount = 0
    }

    // ---- Fast (animation) mode ---------------------------------------------------------------

    /**
     * Enters the app's fast 1-bit update mode for scrolling or panning. Calls are owner-keyed and
     * idempotent: the mode stays on until every owner has called [endFast].
     */
    fun beginFast(owner: String) {
        if (!isBooxDevice) return
        val wasEmpty = fastOwners.isEmpty()
        if (!fastOwners.add(owner) || !wasEmpty) return
        runCatching {
            EpdController.applyTransientUpdate(UpdateMode.ANIMATION_QUALITY)
        }.onFailure { Log.w(TAG, "beginFast fallback: ${it.message}") }
    }

    /** Leaves fast mode for [owner]; when no owner is left the panel returns to normal updates. */
    fun endFast(owner: String, clear: Boolean = true) {
        if (!isBooxDevice) return
        if (!fastOwners.remove(owner) || fastOwners.isNotEmpty()) return
        runCatching {
            EpdController.clearTransientUpdate(clear)
        }.onFailure { Log.w(TAG, "endFast fallback: ${it.message}") }
    }

    /** Safety net for pause, focus loss and detach: leaves fast mode whoever owns it. */
    fun resetFast() {
        if (!isBooxDevice || fastOwners.isEmpty()) return
        fastOwners.clear()
        runCatching {
            EpdController.clearTransientUpdate(true)
        }.onFailure { Log.w(TAG, "resetFast fallback: ${it.message}") }
    }

    @Deprecated("Use beginFast/endFast with an owner key", ReplaceWith("if (enabled) beginFast(owner) else endFast(owner)"))
    fun setFastMode(packageName: String, enabled: Boolean) {
        if (enabled) beginFast("legacy") else endFast("legacy")
    }

    fun maxTouchPressure(): Float {
        if (!isBooxDevice) return 1.0f
        return runCatching {
            EpdController.getMaxTouchPressure().takeIf { it > 0f } ?: 4096f
        }.getOrDefault(4096f)
    }
}
