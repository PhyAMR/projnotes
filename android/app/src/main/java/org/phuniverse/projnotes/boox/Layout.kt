package org.phuniverse.projnotes.boox

import android.graphics.RectF
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

/**
 * A PDF's layout, made on the laptop by `notes-ocr` (lib/pdflayout.py, format "notes-ocr layout") and
 * synced next to the PDF as `<project>/boox/<slug>.layout.json`: each page's regions in
 * reading order (title, text, equation, figure, table, caption), their text (OCR lines on
 * pages without a text layer), and displayed equations as LaTeX with their number.
 *
 * The laptop writes it and may replace it at any time; the app only reads it (Tree refuses
 * to write `*.layout.json`). Boxes are fractions of the page as shown, origin top left, the
 * same frame as the reader's character boxes.
 */
class Layout private constructor(private val pages: Map<Int, Page>) {
    class Line(val box: RectF, val text: String)

    class Block(val k: Int, val kind: String, val box: RectF, val text: String, val latex: String,
                val number: String, val lines: List<Line>) {
        val isEquation get() = kind == "equation"
        val isTitle get() = kind == "title"
    }

    class Page(val n: Int, val textLayer: Boolean, val blocks: List<Block>)

    /** The page with 0-based index [i] (the file counts from 1, as "p. N" does). */
    fun page(i: Int): Page? = pages[i + 1]

    val pageIndices: Set<Int> get() = pages.keys.map { it - 1 }.toSet()

    /** The smallest block of [kind] (any kind when null) holding a point of page [i], with [slack]. */
    fun blockAt(i: Int, x: Float, y: Float, kind: String? = null, slack: Float = 0f): Block? =
        page(i)?.blocks?.filter { b -> (kind == null || b.kind == kind) &&
            x >= b.box.left - slack && x <= b.box.right + slack && y >= b.box.top - slack && y <= b.box.bottom + slack }
            ?.minByOrNull { it.box.width() * it.box.height() }

    /** The block a mark at [r] on page [i] belongs to: the one it overlaps most (by area of the overlap). */
    fun blockFor(i: Int, r: RectF): Block? = page(i)?.blocks
        ?.filter { it.kind != "figure" || r.width() * r.height() > 0f }
        ?.map { b -> b to overlap(b.box, r) }?.filter { it.second > 0f }
        ?.maxByOrNull { it.second }?.first
        ?: page(i)?.blocks?.firstOrNull { it.box.contains(r.centerX(), r.centerY()) }

    /** The heading a passage at height [y] of page [i] sits under: the nearest title above it, here or earlier. */
    fun titleBefore(i: Int, y: Float): String? {
        page(i)?.blocks?.filter { it.isTitle && it.box.top <= y }?.maxByOrNull { it.box.top }?.let { return it.text }
        for (p in pages.keys.filter { it - 1 < i }.sortedDescending())
            pages[p]?.blocks?.filter { it.isTitle }?.maxByOrNull { it.box.top }?.let { return it.text }
        return null
    }

    /** Equation blocks with a number, for "(3.12)" and "Eq. (3.12)": page index and block. */
    fun numbered(number: String): List<Pair<Int, Block>> {
        val key = number.replace(" ", "")
        return pages.values.flatMap { p -> p.blocks.filter { it.isEquation && it.number.replace(" ", "") == key }.map { p.n - 1 to it } }
    }

    /**
     * The characters of a page without a text layer, from its OCR lines in reading order:
     * each line split evenly by character (OCRia gives line boxes only), a line break after
     * each line. (box, char) pairs; the box is null for the breaks.
     */
    fun lineChars(i: Int): List<Pair<RectF?, Char>> {
        val p = page(i) ?: return emptyList()
        if (p.textLayer) return emptyList()
        val out = ArrayList<Pair<RectF?, Char>>()
        for (b in p.blocks.sortedBy { it.k }) for (l in b.lines) {
            val t = l.text
            if (t.isEmpty()) continue
            val w = l.box.width() / t.length
            for ((j, c) in t.withIndex()) out.add(RectF(l.box.left + j * w, l.box.top, l.box.left + (j + 1) * w, l.box.bottom) to c)
            out.add(null to '\r')
            out.add(null to '\n')
        }
        return out
    }

    companion object {
        private const val TAG = "BooxLayout"
        /**
         * The file's shape is its `format`. Its `version` is the reading's (the laptop raises it to
         * read every PDF again with better models) and says nothing about the shape, so it is not
         * checked: checking it hid every layout from 2026-12-08 to 12-10, when version 3 came.
         */
        private const val FORMAT = "notes-ocr layout"
        fun path(e: ShelfEntry) = "${e.box}/${e.slug}.layout.json"

        private class Cached(val modified: Long, val layout: Layout?)
        private val cache = HashMap<String, Cached>()

        /**
         * The layout of a source's PDF, or null when there is none (yet) or it was made from
         * another version of the PDF (its `size` differs). Read again whenever the file changes.
         */
        fun load(tree: Tree, e: ShelfEntry): Layout? {
            val p = path(e)
            val modified = tree.modified(p)
            if (modified == 0L) return null
            synchronized(cache) { cache[p]?.takeIf { it.modified == modified }?.let { return it.layout } }
            val layout = runCatching {
                val o = JSONObject(tree.readText(p) ?: return null)
                if (o.optString("format") != FORMAT) { Log.w(TAG, "$p: not a layout this app reads (${o.optString("format")})"); return@runCatching null }
                val size = o.optLong("size", -1L)
                val pdfSize = tree.size(e.shelf)
                if (size > 0 && pdfSize > 0 && size != pdfSize) { Log.i(TAG, "$p is for another version of the PDF"); return@runCatching null }
                parse(o)
            }.onFailure { Log.w(TAG, "could not read $p", it) }.getOrNull()
            synchronized(cache) { cache[p] = Cached(modified, layout) }
            return layout
        }

        private fun box(a: JSONArray?): RectF? = if (a == null || a.length() < 4) null
            else RectF(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getDouble(2).toFloat(), a.getDouble(3).toFloat())

        private fun parse(o: JSONObject): Layout {
            val pages = HashMap<Int, Page>()
            val ps = o.optJSONArray("pages") ?: JSONArray()
            for (i in 0 until ps.length()) {
                val p = ps.optJSONObject(i) ?: continue
                val bs = p.optJSONArray("blocks") ?: JSONArray()
                val blocks = (0 until bs.length()).mapNotNull { j ->
                    val b = bs.optJSONObject(j) ?: return@mapNotNull null
                    val r = box(b.optJSONArray("box")) ?: return@mapNotNull null
                    val ls = b.optJSONArray("lines")
                    val lines = if (ls == null) emptyList() else (0 until ls.length()).mapNotNull { m ->
                        val l = ls.optJSONArray(m) ?: return@mapNotNull null
                        if (l.length() < 5) null else Line(RectF(l.getDouble(0).toFloat(), l.getDouble(1).toFloat(),
                            l.getDouble(2).toFloat(), l.getDouble(3).toFloat()), l.optString(4))
                    }
                    Block(b.optInt("k"), b.optString("kind"), r, b.optString("text"), b.optString("latex"), b.optString("number"), lines)
                }
                val n = p.optInt("n")
                pages[n] = Page(n, p.optBoolean("text_layer", true), blocks)
            }
            return Layout(pages)
        }

        private fun overlap(a: RectF, b: RectF): Float {
            val w = minOf(a.right, b.right) - maxOf(a.left, b.left)
            val h = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
            return if (w > 0 && h > 0) w * h else 0f
        }
    }
}
