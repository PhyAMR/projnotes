package org.phuniverse.projnotes.boox

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * Text laid out in pages, never scrolled. A page ends at the last line that fits whole,
 * so no line is ever cut, and the same text at the same size breaks at the same places
 * every time (it keeps its place, like paper).
 *
 * Taps: a link is followed; a line holding a single link is a target as a whole (rows);
 * elsewhere the left third goes back a page and the rest goes forward. Horizontal swipes
 * turn pages too.
 */
@SuppressLint("ViewConstructor")
class PageView(ctx: Context, val base: Float) : View(ctx) {
    private var text: CharSequence = ""
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = base; typeface = Type.serif }
    private var layout: StaticLayout? = null
    private val starts = ArrayList<Int>()
    private val pad = Ui.dp(ctx, 22f)
    private var pendingOffset = -1

    var page = 0
        private set
    var onPage: ((Int, Int) -> Unit)? = null
    var onLink: ((String) -> Unit)? = null
    var onTurn: (() -> Unit)? = null

    val textWidth get() = (if (width > 0) width else resources.displayMetrics.widthPixels) - 2 * pad

    fun setText(t: CharSequence, startPage: Int = 0) {
        text = t
        layout = null
        page = startPage
        invalidate()
    }

    /** Open at the page holding this character offset (a heading). */
    fun showOffset(off: Int) {
        pendingOffset = off
        layout = null
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        layout = null
    }

    private fun ensure(): StaticLayout? {
        layout?.let { return it }
        if (width == 0 || height == 0) return null
        val l = StaticLayout.Builder.obtain(text, 0, text.length, paint, width - 2 * pad)
            .setLineSpacing(0f, SPACING).setIncludePad(true).build()
        layout = l
        starts.clear()
        starts.add(0)
        val h = height - 2 * pad
        var top = 0
        // Trailing space (a gap after the last group) never starts a page of its own:
        // the shelf showed an empty last page when its closing gap just didn't fit.
        val sp = text as? Spanned
        val last = (l.lineCount - 1 downTo 0).firstOrNull { line ->
            val a = l.getLineStart(line)
            val b = l.getLineEnd(line)
            text.subSequence(a, b).isNotBlank() || (sp?.getSpans(a, b, RuleSpan::class.java)?.isNotEmpty() ?: false)
        } ?: 0
        for (line in 0..last) {
            if (l.getLineBottom(line) - top > h && line > starts.last()) {
                starts.add(line)
                top = l.getLineTop(line)
            }
        }
        if (pendingOffset >= 0) {
            val line = l.getLineForOffset(pendingOffset.coerceAtMost(text.length))
            page = starts.indexOfLast { it <= line }.coerceAtLeast(0)
            pendingOffset = -1
        }
        page = page.coerceIn(0, starts.size - 1)
        post { onPage?.invoke(page, starts.size) }
        return l
    }

    val pageCount: Int get() { ensure(); return starts.size.coerceAtLeast(1) }

    fun go(p: Int) {
        ensure() ?: return
        val n = p.coerceIn(0, starts.size - 1)
        if (n == page) return
        page = n
        invalidate()
        onPage?.invoke(page, starts.size)
        onTurn?.invoke()
    }

    fun next() = go(page + 1)
    fun prev() = go(page - 1)

    override fun onDraw(c: Canvas) {
        c.drawColor(Color.WHITE)
        val l = ensure() ?: return
        val first = starts[page]
        val end = if (page + 1 < starts.size) starts[page + 1] else l.lineCount
        val top = l.getLineTop(first)
        val bottom = l.getLineTop(end)
        c.save()
        c.translate(pad.toFloat(), (pad - top).toFloat())
        c.clipRect(0, top, l.width, bottom)
        l.draw(c)
        c.restore()
    }

    private var downX = 0f
    private var downY = 0f

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y }
            MotionEvent.ACTION_UP -> {
                val dx = e.x - downX
                val slop = Ui.dp(context, 40f)
                if (abs(dx) > slop * 2 && abs(dx) > abs(e.y - downY)) { if (dx < 0) next() else prev() }
                else if (abs(dx) < slop && abs(e.y - downY) < slop) tap(e.x, e.y)
            }
        }
        return true
    }

    companion object {
        /** Line spacing, as a multiple of the line's height. */
        const val SPACING = 1.22f
    }

    private fun tap(x: Float, y: Float) {
        val l = ensure() ?: return
        val sp = text as? Spanned
        val top = l.getLineTop(starts[page])
        val ly = (y - pad + top).toInt()
        val endLine = if (page + 1 < starts.size) starts[page + 1] else l.lineCount
        if (sp != null && ly >= top && ly < l.getLineTop(endLine)) {
            val line = l.getLineForVertical(ly)
            val ls = l.getLineStart(line)
            val le = l.getLineEnd(line)
            val links = sp.getSpans(ls, le, LinkSpan::class.java)
            // rows: the whole line; links in prose: their own width, plus a finger's slack
            val hit = links.firstOrNull { it.row } ?: run {
                val slack = base * 1.2f
                val lx = x - pad
                links.firstOrNull {
                    val x0 = l.getPrimaryHorizontal(maxOf(sp.getSpanStart(it), ls))
                    val x1 = if (sp.getSpanEnd(it) >= le) l.getLineRight(line) else l.getPrimaryHorizontal(sp.getSpanEnd(it))
                    lx >= minOf(x0, x1) - slack && lx <= maxOf(x0, x1) + slack
                }
            }
            if (hit != null) { onLink?.invoke(hit.target); return }
        }
        if (x < width * 0.3f) prev() else next()
    }
}
