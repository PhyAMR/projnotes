package org.phuniverse.projnotes.boox

import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.util.Log
import android.view.View
import android.view.ViewTreeObserver
import com.onyx.android.sdk.api.device.epd.EpdController
import com.onyx.android.sdk.api.device.epd.UpdateMode
import com.onyx.android.sdk.data.note.TouchPoint
import com.onyx.android.sdk.pen.RawInputCallback
import com.onyx.android.sdk.pen.TouchHelper
import com.onyx.android.sdk.pen.data.TouchPointList

/**
 * Onyx's pen service: strokes drawn straight to the e-ink panel in its fast mode while
 * the pen moves (no lag), handed to the app on pen-up. Used only on Onyx devices, and
 * dropped for good the first time it fails or stays silent; then [InkView] draws the
 * plain Android way.
 *
 * The SDK works in screen coordinates; strokes are moved into the view's own.
 */
class OnyxPen private constructor(private val onyx: Boolean) {
    private var helper: TouchHelper? = null
    private var target: InkView? = null
    private var broken = false

    companion object {
        private const val TAG = "OnyxPen"
        fun create(ctx: Context) = OnyxPen(Build.MANUFACTURER.equals("ONYX", ignoreCase = true))
    }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var pending: View? = null
    private var how = ""
    private val gc = Runnable {
        val v = pending
        pending = null
        // the same repaint as the system's own refresh button; asking a view to redraw in GC
        // mode is not enough when nothing in it changed
        val done = runCatching { EpdController.repaintEveryThing(UpdateMode.GC); "repaintEveryThing" }
            .recoverCatching { v?.let { EpdController.refreshScreen(it, UpdateMode.GC) }; "refreshScreen" }
            .recoverCatching { v?.let { EpdController.invalidate(it, UpdateMode.GC) }; "invalidate" }
            .getOrElse { Log.w(TAG, "full refresh failed", it); "" }
        if (done != how) { how = done; Log.i(TAG, "full refresh by $done") }
    }

    /**
     * Clear ghosting: one full (black-flash) refresh of the whole screen, once things have
     * settled. Every change asks for it; changes in quick succession (a drag, a scroll) put it
     * off, so it comes once, after the last one, on the new picture.
     */
    fun fullRefresh(v: View, delay: Long = 280) {
        if (!onyx) return
        pending = v.rootView ?: v
        handler.removeCallbacks(gc)
        handler.postDelayed(gc, delay)
    }

    /** Scrolling leaves ghosts too: refresh once the scrolling stops. */
    fun watchScroll(v: View) {
        if (!onyx) return
        v.setOnScrollChangeListener { view, _, _, _, _ -> fullRefresh(view, 450) }
    }

    /** Redraw one region cleanly (greys included), flashing only that region. */
    fun refresh(v: View, r: android.graphics.RectF) {
        if (!onyx) { v.invalidate(); return }
        v.postDelayed({
            runCatching { EpdController.invalidate(v, r.left.toInt() - 8, r.top.toInt() - 8, r.right.toInt() + 8, r.bottom.toInt() + 8, UpdateMode.GC) }
                .onFailure { v.invalidate() }
        }, 150)
    }

    /** The whole window in the high-quality waveform, which leaves the fewest ghosts. */
    fun quality(root: View) {
        if (!onyx) return
        runCatching { EpdController.setViewDefaultUpdateMode(root, UpdateMode.REGAL) }.onFailure { Log.w(TAG, "REGAL mode failed", it) }
    }

    fun attach(ink: InkView) {
        if (!onyx || broken) return
        detach()
        target = ink
        ink.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                ink.viewTreeObserver.removeOnGlobalLayoutListener(this)
                start(ink)
            }
        })
    }

    private fun start(ink: InkView) {
        if (target !== ink || helper != null || !ink.isAttachedToWindow) return
        try {
            // On this firmware the SDK works in the view's own coordinates, both for the region
            // and for the points (as in Onyx's demo app), whatever third-party notes say.
            val r = Rect()
            if (!ink.getLocalVisibleRect(r) || r.isEmpty) return
            val maxP = runCatching { EpdController.getMaxTouchPressure() }.getOrDefault(4095f).takeIf { it > 1f } ?: 4095f
            val h = TouchHelper.create(ink, callback(ink, maxP))
            h.setStrokeWidth(ink.penWidth * 1.3f)
            h.setLimitRect(mutableListOf(r), mutableListOf())
            h.openRawDrawing()
            h.setRawDrawingRenderEnabled(true)
            h.setPenUpRefreshEnabled(false)
            h.setRawDrawingEnabled(true)
            helper = h
            ink.external = true
            ink.onFingerDown = { release() }
            runCatching { EpdController.setViewDefaultUpdateMode(ink, UpdateMode.HAND_WRITING_REPAINT_MODE) }
            Log.i(TAG, "fast pen on, region $r, max pressure $maxP")
        } catch (t: Throwable) {
            Log.w(TAG, "fast pen unavailable", t)
            broken = true
            ink.external = false
        }
    }

    private fun callback(ink: InkView, maxP: Float) = object : RawInputCallback() {
        override fun onBeginRawDrawing(b: Boolean, p: TouchPoint) {}
        override fun onEndRawDrawing(b: Boolean, p: TouchPoint) {}
        override fun onRawDrawingTouchPointMoveReceived(p: TouchPoint) {}
        override fun onRawDrawingTouchPointListReceived(list: TouchPointList) {
            val pts = list.points
            if (pts.isEmpty()) return
            val arr = FloatArray(pts.size * 3)
            for ((i, p) in pts.withIndex()) {
                arr[3 * i] = p.x
                arr[3 * i + 1] = p.y
                arr[3 * i + 2] = (p.pressure / maxP).coerceIn(0f, 1f)
            }
            ink.post { ink.addStroke(Stroke(arr, ink.penWidth)) }
        }
        override fun onBeginRawErasing(b: Boolean, p: TouchPoint) {}
        override fun onEndRawErasing(b: Boolean, p: TouchPoint) {}
        override fun onRawErasingTouchPointMoveReceived(p: TouchPoint) {}
        override fun onRawErasingTouchPointListReceived(list: TouchPointList) {
            val pts = list.points.map { it.x to it.y }
            ink.post { for ((x, y) in pts) ink.eraseAt(x, y) }
        }
    }

    /**
     * Run a change of what the view shows (a page turn): the fast mode is paused so the
     * panel shows the new content, then resumed.
     */
    fun hold(block: () -> Unit) {
        val h = helper
        runCatching { h?.setRawDrawingEnabled(false) }
        block()
        target?.postDelayed({ if (helper === h) runCatching { h?.setRawDrawingEnabled(true) } }, 350)
    }

    /**
     * A finger moving a page without end ([InkView.scrollable]): while it moves the fast mode
     * is off, so the panel shows the page moving; when it lets go the fast mode comes back
     * and one full refresh clears what the moving left.
     */
    fun scrolling(v: View, moving: Boolean) {
        val h = helper
        if (moving) { runCatching { h?.setRawDrawingEnabled(false) }; return }
        target?.postDelayed({ if (helper === h) runCatching { h?.setRawDrawingEnabled(true) } }, 350)
        fullRefresh(v, 200)
    }

    /**
     * After a stroke the panel stays in the pen's fast black-and-white mode, which leaves
     * ghosts and blocks system gestures; cycling the fast render hands the panel back.
     */
    fun release() {
        val h = helper ?: return
        runCatching { h.setRawDrawingRenderEnabled(false); h.setRawDrawingRenderEnabled(true) }
    }

    fun detach() {
        helper?.let { h -> runCatching { h.setRawDrawingEnabled(false); h.closeRawDrawing() } }
        helper = null
        target?.let { t -> t.external = false; t.onFingerDown = null; runCatching { EpdController.resetViewUpdateMode(t) } }
        target = null
    }
}
