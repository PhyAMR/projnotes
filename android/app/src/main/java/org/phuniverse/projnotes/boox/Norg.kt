package org.phuniverse.projnotes.boox

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.CharacterStyle
import android.text.style.ImageSpan
import android.text.style.LeadingMarginSpan
import android.text.style.LineBackgroundSpan
import android.text.style.LineHeightSpan
import android.text.style.ReplacementSpan
import android.text.style.TabStopSpan
import android.text.style.UnderlineSpan

/** A tap target. [row] makes the whole line it sits on the target (lists of things). */
class LinkSpan(val target: String, val row: Boolean = false) : CharacterStyle() {
    override fun updateDrawState(tp: TextPaint) {
        if (!row) tp.isUnderlineText = true
    }
}

/** Lines at least [h] pixels tall, the extra split above and below: a row a finger can hit. */
class RowHeight(private val h: Int) : LineHeightSpan {
    override fun chooseHeight(text: CharSequence, start: Int, end: Int, spanstartv: Int, lineHeight: Int,
                              fm: Paint.FontMetricsInt) {
        val extra = h - (fm.descent - fm.ascent)
        if (extra <= 0) return
        fm.ascent -= extra / 2
        fm.descent += extra - extra / 2
        fm.top = minOf(fm.top, fm.ascent)
        fm.bottom = maxOf(fm.bottom, fm.descent)
    }
}

/** A black bar in the left margin (quotes, code). */
class BarSpan(private val indent: Int, private val bar: Int, private val gap: Int) : LeadingMarginSpan {
    override fun getLeadingMargin(first: Boolean) = indent + bar + gap
    override fun drawLeadingMargin(c: Canvas, p: Paint, x: Int, dir: Int, top: Int, baseline: Int, bottom: Int,
                                   text: CharSequence, start: Int, end: Int, first: Boolean, layout: Layout?) {
        val (st, col) = p.style to p.color
        p.style = Paint.Style.FILL
        p.color = Color.BLACK
        c.drawRect((x + indent).toFloat(), top.toFloat(), (x + indent + bar).toFloat(), bottom.toFloat(), p)
        p.style = st
        p.color = col
    }
}

/** A rule across the page at the bottom of its line: under headings (thick) and rows (hairline). */
class RuleSpan(private val w: Float, private val atMiddle: Boolean = false) : LineBackgroundSpan {
    override fun drawBackground(c: Canvas, p: Paint, left: Int, right: Int, top: Int, baseline: Int, bottom: Int,
                                text: CharSequence, start: Int, end: Int, lnum: Int) {
        val (st, col, sw) = Triple(p.style, p.color, p.strokeWidth)
        p.style = Paint.Style.FILL
        p.color = Color.BLACK
        val y = if (atMiddle) (top + bottom) / 2f else bottom.toFloat() - w
        c.drawRect(left.toFloat(), y, right.toFloat(), y + w, p)
        p.style = st
        p.color = col
        p.strokeWidth = sw
    }
}

/** Text in a box: tags; [inverse] for badges ("machine-read"). */
class BoxSpan(private val pad: Float, private val inverse: Boolean = false) : ReplacementSpan() {
    override fun getSize(p: Paint, t: CharSequence, s: Int, e: Int, fm: Paint.FontMetricsInt?): Int =
        (p.measureText(t, s, e) + 3 * pad).toInt()

    override fun draw(c: Canvas, t: CharSequence, s: Int, e: Int, x: Float, top: Int, y: Int, bottom: Int, p: Paint) {
        val w = p.measureText(t, s, e)
        val fm = p.fontMetrics
        val r = RectF(x, y + fm.ascent - pad / 2, x + w + 2 * pad, y + fm.descent + pad / 2)
        val (st, col, sw) = Triple(p.style, p.color, p.strokeWidth)
        p.color = Color.BLACK
        p.style = if (inverse) Paint.Style.FILL else Paint.Style.STROKE
        p.strokeWidth = 1.5f
        c.drawRoundRect(r, 3f, 3f, p)
        p.style = Paint.Style.FILL
        p.color = if (inverse) Color.WHITE else Color.BLACK
        c.drawText(t, s, e, x + pad, y.toFloat(), p)
        p.style = st
        p.color = col
        p.strokeWidth = sw
    }
}

/**
 * A document being built: Norg rendered for reading, or a generated page (lists of
 * sources, questions ...). Sizes are in pixels; [base] is the body text size. Black and
 * white only: what other designs make grey is set in mono or italic here.
 */
class Doc(val base: Float, val width: Int, private val res: Resources) {
    val sb = SpannableStringBuilder()
    val headings = ArrayList<Pair<String, Int>>()
    private val hair = (base / 20f).coerceAtLeast(1f)

    private fun span(start: Int, vararg spans: Any) {
        for (s in spans) sb.setSpan(s, start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun newline() {
        if (sb.isNotEmpty() && sb[sb.length - 1] != '\n') sb.append('\n')
    }

    /** Vertical space: an empty line at a fraction of the body size. */
    fun gap(f: Float = 0.6f) {
        newline()
        val s = sb.length
        sb.append(" \n")
        span(s, AbsoluteSizeSpan((base * f).toInt()))
    }

    /** A hairline across the page. */
    fun hairline(thick: Boolean = false) {
        newline()
        val s = sb.length
        sb.append(" \n")
        span(s, AbsoluteSizeSpan((base * 0.5f).toInt()), RuleSpan(if (thick) hair * 1.6f else hair, atMiddle = true))
    }

    fun heading(level: Int, text: CharSequence, badge: String? = null) {
        if (sb.isNotEmpty()) gap(if (level <= 2) 1.1f else 0.7f)
        newline()
        val s = sb.length
        headings.add(text.toString() to s)
        sb.append(text)
        val f = when (level) { 1 -> 1.6f; 2 -> 1.3f; 3 -> 1.12f; else -> 1.04f }
        span(s, AbsoluteSizeSpan((base * f).toInt()), FontSpan(Type.serifBold))
        if (badge != null) {
            sb.append("  ")
            val b = sb.length
            sb.append(badge.uppercase())
            span(b, BoxSpan(base * 0.22f, inverse = true), AbsoluteSizeSpan((base * 0.55f).toInt()), FontSpan(Type.monoMedium))
        }
        sb.append('\n')
        if (level == 2) hairline(thick = true)
    }

    fun para(text: CharSequence, indent: Int = 0, size: Float = 1f) {
        newline()
        val s = sb.length
        sb.append(text)
        if (indent > 0) span(s, LeadingMarginSpan.Standard(indent))
        if (size != 1f) span(s, AbsoluteSizeSpan((base * size).toInt()))
        sb.append('\n')
    }

    /** Facts in mono: dates, counts, pages. */
    fun meta(text: CharSequence, indent: Int = 0) {
        newline()
        val s = sb.length
        sb.append(text)
        span(s, FontSpan(Type.mono), AbsoluteSizeSpan((base * 0.64f).toInt()))
        if (indent > 0) span(s, LeadingMarginSpan.Standard(indent))
        sb.append('\n')
    }

    /** Small mono capitals: a label over what follows. */
    fun label(text: String) {
        newline()
        val s = sb.length
        sb.append(text.uppercase())
        span(s, FontSpan(Type.monoMedium), AbsoluteSizeSpan((base * 0.56f).toInt()), Spacing(0.1f))
        sb.append('\n')
    }

    fun italic(text: CharSequence) {
        newline()
        val s = sb.length
        sb.append(text)
        span(s, FontSpan(Type.serifItalic))
        sb.append('\n')
    }

    /** A list item with a hanging indent under its glyph. */
    fun item(depth: Int, glyph: String, text: CharSequence) {
        newline()
        val s = sb.length
        val indent = ((depth - 1) * base * 1.4f).toInt()
        val tp = TextPaint().apply { textSize = base; typeface = Type.serif }
        val hang = tp.measureText("$glyph ").toInt()
        sb.append(glyph).append(' ').append(text)
        span(s, LeadingMarginSpan.Standard(indent, indent + hang))
        sb.append('\n')
    }

    fun quote(text: CharSequence, depth: Int = 1) {
        newline()
        val s = sb.length
        sb.append(text)
        span(s, BarSpan(((depth - 1) * base).toInt(), (base * 0.1f).toInt().coerceAtLeast(2), (base * 0.7f).toInt()),
            FontSpan(Type.serifItalic))
        sb.append('\n')
    }

    fun code(text: String, machine: Boolean = false) {
        newline()
        val s = sb.length
        sb.append(text.trimEnd('\n'))
        span(s, FontSpan(Type.mono), AbsoluteSizeSpan((base * 0.74f).toInt()),
            BarSpan(0, (base * if (machine) 0.3f else 0.1f).toInt().coerceAtLeast(2), (base * 0.7f).toInt()))
        sb.append('\n')
    }

    fun image(bmp: Bitmap?, alt: String, maxH: Int = Int.MAX_VALUE) {
        newline()
        if (bmp == null) {
            meta("[image not found: $alt]")
            return
        }
        val w = minOf(width, bmp.width * 2)
        val scale = w.toFloat() / bmp.width
        // A picture taller than maxH (a long pen page) is cut into strips of half that, each a
        // line of its own with no spacing between them: it reads at full width, as one
        // picture, and goes on over the page break instead of shrinking.
        val parts = if (maxH == Int.MAX_VALUE || bmp.height * scale <= maxH) listOf(bmp)
            else strips(bmp, (maxH / 2 / scale).toInt())
        for (part in parts) {
            val h = (part.height * scale).toInt().coerceAtLeast(1)
            val d = BitmapDrawable(res, part).apply { setBounds(0, 0, w, h) }
            val s = sb.length
            sb.append('￼')
            span(s, ImageSpan(d, ImageSpan.ALIGN_BOTTOM))
            if (parts.size > 1) span(s, PictureLine(h))
            sb.append('\n')
        }
    }

    /**
     * A line holding one strip of a picture: exactly the strip's height. The text's line
     * spacing ([PageView.SPACING]) is added to every line's height, so the line is made
     * that much shorter first; otherwise each strip would have a gap under it.
     */
    private class PictureLine(private val h: Int) : LineHeightSpan {
        override fun chooseHeight(text: CharSequence, start: Int, end: Int, spanstartv: Int, lineHeight: Int,
                                  fm: Paint.FontMetricsInt) {
            val a = (h / PageView.SPACING).toInt()
            fm.ascent = -a; fm.top = -a; fm.descent = 0; fm.bottom = 0
        }
    }

    /** A tappable row: serif title, mono facts under it, a hairline below; the lines are the target. */
    fun row(title: CharSequence, sub: CharSequence?, target: String, depth: Int = 0) {
        newline()
        val s = sb.length
        sb.append(title)
        span(s, AbsoluteSizeSpan((base * 1.05f).toInt()), FontSpan(Type.serifMedium), LinkSpan(target, row = true))
        if (depth > 0) span(s, LeadingMarginSpan.Standard((depth * base * 1.4f).toInt()))
        sb.append('\n')
        if (sub != null) {
            val t = sb.length
            sb.append(sub)
            span(t, AbsoluteSizeSpan((base * 0.64f).toInt()), FontSpan(Type.mono), LinkSpan(target, row = true))
            if (depth > 0) span(t, LeadingMarginSpan.Standard((depth * base * 1.4f).toInt()))
            sb.append('\n')
        }
        hairline()
    }

    /**
     * A compact row on one line: the title, and a small mono number at the right edge (a
     * contents list). The whole line is the target; [strong] for top-level entries.
     */
    fun entry(title: CharSequence, right: String, target: String, depth: Int = 0, strong: Boolean = false) {
        newline()
        val s = sb.length
        val indent = (depth * base * 1.1f).toInt()
        val numSize = (base * 0.6f).toInt()
        val rw = TextPaint().apply { textSize = numSize.toFloat(); typeface = Type.mono }.measureText(right)
        sb.append(title)
        span(s, AbsoluteSizeSpan((base * if (strong) 0.9f else 0.82f).toInt()), FontSpan(if (strong) Type.serifMedium else Type.serif))
        sb.append('\t')
        val t = sb.length
        sb.append(right)
        span(t, AbsoluteSizeSpan(numSize), FontSpan(Type.mono))
        // tab stops count from the start of the line's text, after the indent
        span(s, LinkSpan(target, row = true), LeadingMarginSpan.Standard(indent),
            TabStopSpan.Standard((width - indent - rw - 2).toInt().coerceAtLeast(0)), RowHeight((base * 1.5f).toInt()))
        sb.append('\n')
    }

    /** Tags as small boxed mono words. */
    fun tags(tags: List<String>) {
        if (tags.isEmpty()) return
        newline()
        for (t in tags) {
            val s = sb.length
            sb.append("#").append(t)
            span(s, BoxSpan(base * 0.22f), AbsoluteSizeSpan((base * 0.62f).toInt()), FontSpan(Type.mono))
            sb.append(" ")
        }
        sb.append('\n')
    }
}

/** Letter spacing inside text. */
class Spacing(private val em: Float) : android.text.style.MetricAffectingSpan() {
    override fun updateDrawState(tp: TextPaint) { tp.letterSpacing = em }
    override fun updateMeasureState(tp: TextPaint) { tp.letterSpacing = em }
}

/**
 * The Norg the notes actually use: the meta block, headings (also indented ones), nested
 * lists with tasks, quotes, `@code` blocks, `.image` lines, links of four kinds and inline
 * bold, italic, underline, code and maths. Anything else shows as plain text.
 */
object Norg {
    val META = Regex("^@document\\.meta\\s*$")
    private val HEADING = Regex("^(\\*+)\\s+(.*)$")
    private val LIST = Regex("^(-+|~+)\\s+(.*)$")
    private val QUOTE = Regex("^(>+)\\s?(.*)$")
    private val TASK = Regex("^\\((.)\\)\\s+(.*)$")
    private val TASKS = mapOf(' ' to "☐", 'x' to "☑", '-' to "◐", '!' to "⚠", '=' to "⏸", '_' to "☒", '?' to "?", '+' to "↻")
    private val BULLETS = listOf("•", "◦", "▪", "‣", "•", "◦")

    data class Parsed(val meta: Map<String, String>, val body: List<String>)

    fun parse(text: String): Parsed {
        val lines = text.replace("\r", "").split('\n')
        if (lines.isEmpty() || !META.matches(lines[0].trim())) return Parsed(emptyMap(), lines)
        val meta = LinkedHashMap<String, String>()
        var i = 1
        while (i < lines.size && lines[i].trim() != "@end") {
            val l = lines[i]
            val k = l.substringBefore(':', "")
            if (k.isNotBlank() && !l.startsWith(" ")) meta[k.trim()] = l.substringAfter(':').trim()
            i++
        }
        return Parsed(meta, lines.drop(i + 1))
    }

    fun list(v: String?): List<String> =
        (v ?: "").trim().trim('[', ']').split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * Render a note into [doc]. [image] loads a `.image` path (relative to the note).
     */
    fun render(text: String, doc: Doc, image: (String) -> Bitmap?) {
        val p = parse(text)
        val m = p.meta
        if (m.isNotEmpty()) {
            val title = m["title"] ?: ""
            if (title.isNotEmpty()) doc.heading(1, title)
            val bits = listOfNotNull(m["type"], m["community"], m["source"]?.let { "source: " + it.substringAfterLast('/') },
                m["created"]?.let { "created $it" }, m["updated"]?.let { "updated $it" })
            if (bits.isNotEmpty()) doc.meta(bits.joinToString(" · "))
            doc.tags(list(m["categories"]))
            doc.gap(0.8f)
        }
        val para = StringBuilder()
        var paraIndent = 0
        var lastItem: Triple<Int, String, StringBuilder>? = null   // depth, glyph, text
        var lastItemCol = -1
        var section = ""
        var ordinal = IntArray(8)

        fun flush() {
            if (para.isNotEmpty()) {
                doc.para(inline(para.toString().trim()), indent = if (paraIndent > 0) (doc.base * 0.8f).toInt() else 0)
                para.clear()
            }
            lastItem?.let { (d, g, t) -> doc.item(d, g, inline(t.toString().trim())) }
            lastItem = null
        }

        val body = p.body
        var i = 0
        while (i < body.size) {
            val raw = body[i]
            val line = raw.trimStart()
            val col = raw.length - line.length
            when {
                line.isEmpty() -> { flush(); ordinal = IntArray(8) }
                line.startsWith("@") && !line.startsWith("@end") -> {
                    flush()
                    val buf = StringBuilder()
                    i++
                    while (i < body.size && body[i].trim() != "@end") { buf.append(body[i]).append('\n'); i++ }
                    doc.code(buf.toString(), machine = section.equals("Machine transcription", ignoreCase = true))
                }
                HEADING.matches(line) -> {
                    flush()
                    val g = HEADING.find(line)!!.groupValues
                    val title = g[2].trim()
                    if (g[1].length == 1) section = title
                    val machine = title.equals("Machine transcription", ignoreCase = true)
                    doc.heading(g[1].length + 1, inline(title), if (machine) "machine-read" else null)
                }
                line.startsWith(".image ") -> {
                    flush()
                    val path = line.removePrefix(".image ").trim()
                    doc.image(image(path), path)
                }
                LIST.matches(line) -> {
                    flush()
                    val g = LIST.find(line)!!.groupValues
                    val depth = g[1].length.coerceAtMost(6)
                    var rest = g[2]
                    val glyph = if (g[1][0] == '~') {
                        ordinal[depth]++
                        for (k in depth + 1 until 8) ordinal[k] = 0
                        "${ordinal[depth]}."
                    } else {
                        val t = TASK.find(rest)
                        if (t != null) { rest = t.groupValues[2]; TASKS[t.groupValues[1][0]] ?: "☐" } else BULLETS[depth - 1]
                    }
                    lastItem = Triple(depth, glyph, StringBuilder(rest))
                    lastItemCol = col
                }
                QUOTE.matches(line) -> {
                    flush()
                    val g = QUOTE.find(line)!!.groupValues
                    doc.quote(inline(g[2]), g[1].length)
                }
                line.startsWith("___") || line.startsWith("===") -> { flush(); doc.gap(0.5f) }
                else -> {
                    val li = lastItem
                    if (li != null && col > lastItemCol) li.third.append(' ').append(line)
                    else {
                        if (li != null) flush()
                        if (para.isEmpty()) paraIndent = col
                        para.append(' ').append(line)
                    }
                }
            }
            i++
        }
        flush()
    }

    // ------------------------------------------------------------------ inline
    /** Display text of a link without a description. */
    private fun linkLabel(target: String): String {
        val t = target.trim()
        return when {
            t.startsWith(":") -> t.trim(':').substringBefore(':').substringAfterLast('/')
            t.startsWith("/ ") -> t.removePrefix("/ ").trim().substringAfterLast('/')
            t.startsWith("*") || t.startsWith("#") -> t.trimStart('*', '#', ' ')
            else -> t
        }
    }

    fun inline(s: String): CharSequence {
        val out = SpannableStringBuilder()
        var i = 0
        fun boundaryBefore(k: Int) = k == 0 || !s[k - 1].isLetterOrDigit()
        fun boundaryAfter(k: Int) = k >= s.length || !s[k].isLetterOrDigit()
        while (i < s.length) {
            val c = s[i]
            if (c == '{') {
                val close = s.indexOf('}', i + 1)
                if (close > i) {
                    val target = s.substring(i + 1, close)
                    var label = linkLabel(target)
                    var end = close + 1
                    if (end < s.length && s[end] == '[') {
                        val rb = s.indexOf(']', end + 1)
                        if (rb > end) { label = s.substring(end + 1, rb); end = rb + 1 }
                    }
                    val st = out.length
                    out.append(inline(label))
                    out.setSpan(LinkSpan(target.trim()), st, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    i = end
                    continue
                }
            }
            if (c == '`' || (c == '$' && i + 1 < s.length && !s[i + 1].isWhitespace())) {
                val close = s.indexOf(c, i + 1)
                if (close > i + 1) {
                    val st = out.length
                    out.append(s, i + 1, close)
                    out.setSpan(FontSpan(Type.mono), st, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    i = close + 1
                    continue
                }
            }
            if ((c == '*' || c == '/' || c == '_') && boundaryBefore(i) && i + 1 < s.length && !s[i + 1].isWhitespace()) {
                var j = s.indexOf(c, i + 2)
                while (j > 0 && (s[j - 1].isWhitespace() || !boundaryAfter(j + 1))) j = s.indexOf(c, j + 1)
                val inner = if (j > i) s.substring(i + 1, j) else ""
                if (j > i + 1 && !(c == '/' && (inner.contains('/') || inner.contains('~'))) && !inner.contains('{')) {
                    val st = out.length
                    out.append(inline(inner))
                    val sp: Any = when (c) { '*' -> FontSpan(Type.serifBold); '/' -> FontSpan(Type.serifItalic); else -> UnderlineSpan() }
                    out.setSpan(sp, st, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    i = j + 1
                    continue
                }
            }
            out.append(c)
            i++
        }
        return out
    }
}
