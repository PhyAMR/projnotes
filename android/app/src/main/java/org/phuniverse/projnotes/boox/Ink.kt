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
import kotlin.math.hypot

/** A pen stroke: points as x, y, pressure triples, in the coordinates of whoever holds it. */
class Stroke(val pts: FloatArray, val width: Float, val time: Long = System.currentTimeMillis()) {
    val n get() = pts.size / 3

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

    fun clear() = setStrokes(emptyList())

    /** Take one stroke away (an underline that became a highlight). */
    fun removeStroke(s: Stroke) {
        if (strokes.remove(s)) redraw()
    }

    /** A stroke that arrived from elsewhere (the Onyx pen service draws it itself). */
    fun addStroke(s: Stroke) {
        strokes.add(s)
        buf?.let { Stroke.draw(Canvas(it), s) }
        invalidate()
        onStroke?.invoke(s)
    }

    fun redraw() {
        val b = buf ?: return
        val c = Canvas(b)
        c.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
        for (s in strokes) Stroke.draw(c, s)
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        background?.let { c.drawBitmap(it, 0f, 0f, null) }
        for (r in bands) c.drawRect(r, bandPaint)
        for (r in selection) c.drawRect(r, selPaint)
        buf?.let { c.drawBitmap(it, 0f, 0f, null) }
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
                    val s = Stroke(pts.toFloatArray(), penWidth)
                    strokes.add(s)
                    onStroke?.invoke(s)
                }
                cur = null
                erasing = false
            }
        }
        return true
    }

    fun eraseAt(x: Float, y: Float) = erase(x, y)

    private fun erase(x: Float, y: Float) {
        val d = penWidth * 4 + Ui.dp(context, 6f)
        if (strokes.removeAll { it.near(x, y, d) }) { redraw(); onStroke?.invoke(Stroke(FloatArray(0), 0f)) }
    }

    /** The strokes as a PNG: black on white, cropped to the writing with a margin. Null when empty. */
    fun png(): ByteArray? = pngOf(strokes)

    /** Some of the strokes as a PNG, cropped to them (the zones of a Before or After page). */
    fun pngOf(list: List<Stroke>): ByteArray? {
        if (list.isEmpty()) return null
        val r = RectF(list[0].bounds())
        list.forEach { r.union(it.bounds()) }
        val m = Ui.dp(context, 16f).toFloat()
        r.inset(-m, -m)
        r.intersect(0f, 0f, width.toFloat(), height.toFloat())
        val bmp = Bitmap.createBitmap(r.width().toInt().coerceAtLeast(1), r.height().toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        c.translate(-r.left, -r.top)
        list.forEach { Stroke.draw(c, it) }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }
}
