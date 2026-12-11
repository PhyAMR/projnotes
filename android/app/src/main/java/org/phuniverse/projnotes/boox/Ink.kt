package org.phuniverse.projnotes.boox

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.hypot

/** A pen stroke: points as x, y, pressure triples, in the coordinates of whoever holds it. */
class Stroke(val pts: FloatArray, val width: Float, val time: Long = System.currentTimeMillis()) {
    val n get() = pts.size / 3

    /** Its bounds, worked out once (a long page redraws only the strokes it shows). */
    val box: RectF by lazy { bounds() }

    fun bounds(): RectF {
        val r = RectF(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (i in 0 until n) r.union(pts[3 * i], pts[3 * i + 1])
        r.inset(-width, -width)
        return r
    }

    fun near(x: Float, y: Float, d: Float): Boolean =
        (0 until n).any { hypot(pts[3 * it] - x, pts[3 * it + 1] - y) < d }

    /** The same stroke under x' = x * sx + dx, y' = y * sy + dy. */
    fun map(sx: Float, sy: Float, dx: Float, dy: Float, sw: Float): Stroke {
        val q = pts.copyOf()
        for (i in 0 until n) { q[3 * i] = pts[3 * i] * sx + dx; q[3 * i + 1] = pts[3 * i + 1] * sy + dy }
        return Stroke(q, width * sw, time)
    }

    fun json(): JSONObject = JSONObject().put("w", width.toDouble()).put("t", time)
        .put("p", JSONArray().apply { for (v in pts) put(Math.round(v * 10000) / 10000.0) })

    companion object {
        fun of(o: JSONObject): Stroke {
            val a = o.getJSONArray("p")
            return Stroke(FloatArray(a.length()) { a.getDouble(it).toFloat() }, o.getDouble("w").toFloat(), o.optLong("t"))
        }

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        /** Draw a stroke, thicker where the pen pressed harder. */
        fun draw(c: Canvas, s: Stroke, from: Int = 1) {
            if (s.n == 1) {
                paint.strokeWidth = s.width
                c.drawPoint(s.pts[0], s.pts[1], paint)
                return
            }
            for (i in maxOf(from, 1) until s.n) {
                val p = s.pts[3 * i + 2].coerceIn(0.05f, 1f)
                paint.strokeWidth = s.width * (0.55f + 0.9f * p)
                c.drawLine(s.pts[3 * i - 3], s.pts[3 * i - 2], s.pts[3 * i], s.pts[3 * i + 1], paint)
            }
        }
    }
}

/**
 * A surface to write on. Pen strokes are kept (to save, erase or move to another page);
 * the pen's eraser end or its side button erases whole strokes. Finger taps are passed on
 * ([onFinger]) so the page underneath can still be turned; fingers never draw.
 *
 * A page without end ([scrollable]) keeps its strokes in page coordinates: [offset] is the
 * page's y at the top of the view, and a finger dragged up or down moves the page. The
 * view itself never moves or changes size, so Onyx's pen keeps its region; strokes arrive
 * in view coordinates and are put on the page here.
 */
@SuppressLint("ViewConstructor")
class InkView(ctx: Context, var penWidth: Float) : View(ctx) {
    val strokes = ArrayList<Stroke>()
    var onFinger: ((MotionEvent) -> Boolean)? = null
    var onStroke: ((Stroke) -> Unit)? = null
    var background: Bitmap? = null
        set(v) { field = v; redraw() }

    private var buf: Bitmap? = null
    private var cur: ArrayList<Float>? = null
    private var erasing = false

    /**
     * True while Onyx's pen service draws and delivers the strokes ([OnyxPen]). Android
     * still sends the pen's own events then; they are swallowed so nothing draws twice.
     */
    var external = false
    var onFingerDown: (() -> Unit)? = null

    /** False in reading mode: the pen points like a finger (selects text) and draws nothing. */
    var drawing = true

    /** The eraser tool: the pen takes away whole strokes it touches (the fast pen is off). */
    var eraseMode = false

    /** A page without end, moved by a finger (see the class comment). */
    var scrollable = false
    /** The page's y at the top of the view. */
    var offset = 0f
    /** True when a finger starts moving the page, false when it lets go (the fast pen pauses meanwhile). */
    var onScroll: ((Boolean) -> Unit)? = null

    /**
     * What was written before, as a picture at the top of the page (an answer saved before its
     * strokes were kept): drawn under the strokes, moved with the page, and part of [png].
     * The eraser can't take it apart; it goes whole or stays.
     */
    var under: Bitmap? = null
        set(v) { field = v; redraw() }
    private var dragY = 0f
    private var dragFrom = 0f
    private var dragging = false
    private val barPaint = Paint().apply { color = Color.BLACK }

    /** Highlight bands and the live selection, in view coordinates, drawn under the ink. */
    var bands: List<RectF> = emptyList()
        set(v) { field = v; invalidate() }
    var selection: List<RectF> = emptyList()
        set(v) { field = v; invalidate() }
    private val bandPaint = Paint().apply {
        color = 0xFFD2D2D2.toInt(); xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.MULTIPLY)
    }
    private val selPaint = Paint().apply {
        color = 0xFFAAAAAA.toInt(); xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.MULTIPLY)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        if (w > 0 && h > 0) {
            buf = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            redraw()
        }
    }

    fun setStrokes(list: List<Stroke>) {
        strokes.clear()
        strokes.addAll(list)
        redraw()
    }

    fun clear() { offset = 0f; setStrokes(emptyList()) }

    /** The bottom of the lowest writing on the page. */
    private fun lowest(): Float = maxOf(strokes.maxOfOrNull { it.box.bottom } ?: 0f, under?.height?.toFloat() ?: 0f)

    /**
     * How far down the page can be moved: until the lowest writing is a quarter of the way
     * down the view, so three quarters below it are always empty to write on.
     */
    private fun maxOffset(): Float = if (!scrollable) 0f else maxOf(0f, offset, lowest() - height * 0.25f)

    /** Move the page so that [y] is at the top of the view. */
    fun scrollTo(y: Float) {
        val v = y.coerceIn(0f, maxOffset())
        if (v != offset) { offset = v; redraw() }
    }

    /** By a fraction of the view: 0.75 shows the next three quarters, -0.75 goes back. */
    fun scrollBy(views: Float) = scrollTo(offset + views * height)

    /** A stroke from view coordinates onto the page. */
    private fun toPage(s: Stroke): Stroke = if (offset == 0f) s else s.map(1f, 1f, 0f, offset, 1f)

    /** Take one stroke away (an underline that became a highlight). */
    fun removeStroke(s: Stroke) {
        if (strokes.remove(s)) redraw()
    }

    /** A stroke that arrived from elsewhere, in view coordinates (the Onyx pen service draws it itself). */
    fun addStroke(s: Stroke) {
        val p = toPage(s)
        strokes.add(p)
        buf?.let { Stroke.draw(Canvas(it), s) }
        invalidate()
        onStroke?.invoke(p)
    }

    fun redraw() {
        val b = buf ?: return
        val c = Canvas(b)
        c.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
        c.translate(0f, -offset)
        under?.let { c.drawBitmap(it, 0f, 0f, null) }
        val bottom = offset + b.height
        for (s in strokes) if (s.box.bottom >= offset && s.box.top <= bottom) Stroke.draw(c, s)
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        background?.let { c.drawBitmap(it, 0f, 0f, null) }
        for (r in bands) c.drawRect(r, bandPaint)
        for (r in selection) c.drawRect(r, selPaint)
        buf?.let { c.drawBitmap(it, 0f, 0f, null) }
        if (scrollable && offset > 0f) bar(c)
    }

    /**
     * Where the view is on the page, once it has moved down: a thin bar on the right edge,
     * as long as the view is against the page written so far and three quarters of a view.
     */
    private fun bar(c: Canvas) {
        val h = height.toFloat()
        val total = maxOf(lowest() + h * 0.75f, offset + h)
        val w = Ui.dp(context, 3f).toFloat()
        val top = offset / total * h
        c.drawRect(width - w, top, width.toFloat(), top + h * h / total, barPaint)
    }

    /** A finger on a page without end: dragged up or down, it moves the page with it. */
    private fun drag(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { dragY = e.y; dragFrom = offset; dragging = false }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && abs(e.y - dragY) > Ui.dp(context, 12f)) {
                    dragging = true
                    dragY = e.y
                    onScroll?.invoke(true)
                }
                if (dragging) scrollTo(dragFrom - (e.y - dragY))
            }
            // the page ends where the finger lifts: on a slow redraw the last stretch of a drag
            // comes only with the lift
            MotionEvent.ACTION_UP -> if (dragging) { scrollTo(dragFrom - (e.y - dragY)); dragging = false; onScroll?.invoke(false) }
            MotionEvent.ACTION_CANCEL -> if (dragging) { dragging = false; onScroll?.invoke(false) }
        }
        return true
    }

    private fun isPen(e: MotionEvent, i: Int = 0) = e.getToolType(i).let {
        it == MotionEvent.TOOL_TYPE_STYLUS || it == MotionEvent.TOOL_TYPE_ERASER
    } || e.isFromSource(android.view.InputDevice.SOURCE_STYLUS)

    private fun eraserOn(e: MotionEvent) = e.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER ||
        (e.buttonState and (MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_STYLUS_SECONDARY)) != 0

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!drawing) return onFinger?.invoke(e) ?: false
        if (!isPen(e)) {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) onFingerDown?.invoke()
            if (scrollable) return drag(e)
            return onFinger?.invoke(e) ?: false
        }
        if (external) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                erasing = eraseMode || eraserOn(e)
                if (erasing) erase(e.x, e.y) else cur = arrayListOf(e.x, e.y, e.pressure)
            }
            MotionEvent.ACTION_MOVE -> {
                if (erasing) { for (h in 0 until e.historySize) erase(e.getHistoricalX(h), e.getHistoricalY(h)); erase(e.x, e.y) }
                else cur?.let { pts ->
                    val start = pts.size / 3
                    for (h in 0 until e.historySize) pts.addAll(listOf(e.getHistoricalX(h), e.getHistoricalY(h), e.getHistoricalPressure(h)))
                    pts.addAll(listOf(e.x, e.y, e.pressure))
                    val s = Stroke(pts.toFloatArray(), penWidth)
                    buf?.let { Stroke.draw(Canvas(it), s, start) }
                    val r = s.bounds()
                    invalidate(r.left.toInt() - 2, r.top.toInt() - 2, r.right.toInt() + 2, r.bottom.toInt() + 2)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!erasing) cur?.let { pts ->
                    val s = toPage(Stroke(pts.toFloatArray(), penWidth))
                    strokes.add(s)
                    onStroke?.invoke(s)
                }
                cur = null
                erasing = false
            }
        }
        return true
    }

    /** Erase at a point in view coordinates. */
    fun eraseAt(x: Float, y: Float) = erase(x, y)

    private fun erase(x: Float, y: Float) {
        val d = penWidth * 4 + Ui.dp(context, 6f)
        if (strokes.removeAll { it.near(x, y + offset, d) }) { redraw(); onStroke?.invoke(Stroke(FloatArray(0), 0f)) }
    }

    /** The page as a PNG: black on white, cropped to the writing with a margin. Null when empty. */
    fun png(): ByteArray? = pngOf(strokes, under)

    /**
     * Some of the strokes as a PNG, cropped to them (the zones of a Before or After page).
     * On a page without end the picture is as tall as the writing; it has no alpha (RGB_565
     * holds black on white in half the memory of ARGB). A [base] picture is kept whole, with
     * no margin added (it has its own), so saving a page again doesn't grow it.
     */
    fun pngOf(list: List<Stroke>, base: Bitmap? = null): ByteArray? {
        if (list.isEmpty() && base == null) return null
        val r = RectF()
        if (list.isNotEmpty()) {
            r.set(list[0].bounds())
            list.forEach { r.union(it.bounds()) }
            val m = Ui.dp(context, 16f).toFloat()
            r.inset(-m, -m)
        }
        base?.let { r.union(0f, 0f, it.width.toFloat(), it.height.toFloat()) }
        r.intersect(0f, 0f, width.toFloat(), if (scrollable) Float.MAX_VALUE else height.toFloat())
        val bmp = Bitmap.createBitmap(r.width().toInt().coerceAtLeast(1), r.height().toInt().coerceAtLeast(1), Bitmap.Config.RGB_565)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        c.translate(-r.left, -r.top)
        base?.let { c.drawBitmap(it, 0f, 0f, null) }
        list.forEach { Stroke.draw(c, it) }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }
}
