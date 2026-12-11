package org.phuniverse.projnotes.boox

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.ParcelFileDescriptor
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.legere.pdfiumandroid.PdfDocument
import io.legere.pdfiumandroid.PdfTextPage
import io.legere.pdfiumandroid.PdfiumCore
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * The reader, with NeoReader's two modes.
 *
 * Reading (the default): hold a word (finger or pen) and drag to select, snapped to whole
 * words; on release a toolbar offers Highlight, Question and Note. A highlight is a light
 * grey band; tap it and a card opens on the other half of the page with the questions and
 * notes written on it (Questions | Notes), and buttons to add one or delete the highlight.
 * Taps elsewhere turn pages (left third back, the rest forward), as do swipes and the
 * volume keys.
 *
 * Writing (the pen icon in the top bar): the pen writes on a layer above the page with
 * Onyx's fast ink, kept per page in `_boox/ink/<slug>/p<N>.json`. The PDF is never changed.
 *
 * References, as in sioyek: tap "Figure 4.4", "(3.12)", "Theorem 2.1", "[12]" or "Levins
 * (1970a)" (or a link) and a card shows what it points to, without leaving the page; "Go to"
 * jumps there, with a way back. Found by the text ([Refs]), so it works without links.
 *
 * Pages are fitted whole (no scrolling), with one margin crop for the whole document so
 * every page sits in the same place.
 */
class PdfScreen(a: MainActivity, val entry: ShelfEntry, startPage: Int = -1) : Screen(a) {
    private val src = Study.load(tree, entry)
    private var core: PdfiumCore? = null
    private var doc: PdfDocument? = null
    private var fd: ParcelFileDescriptor? = null
    private var count = 0
    private var page = if (startPage >= 0) startPage else src.lastPage
    private var toc: List<ContentsScreen.Toc> = emptyList()
    private var crop = RectF(0f, 0f, 1f, 1f)          // in page fractions, for the whole document
    private val sizes = HashMap<Int, Pair<Float, Float>>()
    private var ink: InkView? = null
    private var frame: FrameLayout? = null
    private var label: TextView? = null
    private var pageBmp: Bitmap? = null
    private var box = RectF()                            // the page's crop area on screen
    private var pageW = 1f
    private var pageH = 1f
    private var dirty = false
    private var markFrom = 0L                            // strokes after this time form the current mark
    private val asked = ArrayList<String>()              // questions written during this visit
    private var opening = false
    private var writing = false
    private var erasing = false

    // the page's characters (index order), for selecting text
    private class Ch(val r: RectF?, val c: Char) { val space get() = r == null || c.isWhitespace() }
    private var chars: List<Ch> = emptyList()
    private var lineH = 0.015f

    // selection, in character indices; the anchor is the word first held
    private var selLo = -1
    private var selHi = -1
    private var anchorLo = -1
    private var anchorHi = -1
    private var selecting = false

    private var panelFor: String? = null
    private var panelTab = 0
    private var deleteArmed = false
    private var beforeOffered = false
    private var afterOffered = false

    // references: the page's text and links, every page's text (filled in the background,
    // read on the PDF thread), and the pages to go back to after following one
    private var pageStr = ""
    /** The PDF's layout from the laptop (notes-ocr), when it has one: scans' lines, equations, blocks. */
    private var layout: Layout? = null
    /** A whole equation selected (from the layout), instead of a range of characters. */
    private var selBlock: Layout.Block? = null
    private val hasSelection get() = selLo >= 0 || selBlock != null
    private var links: List<Pair<RectF, PdfDocument.Link>> = emptyList()
    private val texts = java.util.concurrent.ConcurrentHashMap<Int, String>()
    private val returns = ArrayList<Int>()

    override fun view(): View {
        val iv = InkView(a, Ui.dp(a, 1.6f).toFloat())
        ink = iv
        iv.drawing = writing
        iv.eraseMode = writing && erasing
        iv.onFinger = { e -> pointer(e) }
        iv.onStroke = { dirty = true }
        val lbl = Ui.meta(a, "opening…", 12.5f).apply { gravity = Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        label = lbl
        val tools = mutableListOf<View>()
        if (writing) tools.add(Ui.toggle(a, R.drawable.ic_eraser, if (erasing) "Eraser on" else "Eraser", erasing) {
            erasing = !erasing; a.refresh()
        })
        tools.add(Ui.icon(a, if (writing) R.drawable.ic_check else R.drawable.ic_write, if (writing) "Done writing" else "Write with the pen") {
            saveInk(); clearSelection(); closePanel(); writing = !writing; erasing = false; a.refresh()
        })
        val top = Ui.topBar(a, entry.title, if (writing && erasing) "Erasing · the pen removes strokes" else if (writing) "Writing · the pen draws"
            else entry.community, { a.onBackPressed() },
            *tools.toTypedArray(),
            Ui.icon(a, R.drawable.ic_contents, "Contents") { a.push(ContentsScreen(a, entry.title, toc) { go(it) }) },
            Ui.icon(a, R.drawable.ic_sheet, "Sheet") { saveInk(); persist(); a.push(SheetScreen(a, entry) { go(it) }) })
        val bottom = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(a, 6f), 0, Ui.dp(a, 6f), 0)
            addView(Ui.icon(a, R.drawable.ic_prev, "Previous page", 22f) { go(page - 1) })
            addView(Ui.iconLabel(a, R.drawable.ic_note, "Note") { write("note") })
            addView(lbl, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Ui.iconLabel(a, R.drawable.ic_question, "Question") { write("question") })
            addView(Ui.icon(a, R.drawable.ic_next, "Next page", 22f) { go(page + 1) })
        }
        val fr = FrameLayout(a).apply { addView(iv) }
        frame = fr
        fr.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) render()
        }
        if (doc == null) open() else fr.post { render() }
        fr.post { showReturn() }
        if (writing && !erasing) a.pen.attach(iv) else a.pen.detach()
        return Ui.screen(a, top, fr, bottom)
    }

    private fun open() {
        if (opening) return
        opening = true
        val f = tree.openFd(entry.shelf)
        if (f == null) { a.toast("Not synced yet: ${entry.shelf}"); return }
        fd = f
        a.bg {
            val c = PdfiumCore(a)
            val d = c.newDocument(f)
            val n = d.getPageCount()
            val t = ArrayList<ContentsScreen.Toc>()
            fun walk(list: List<PdfDocument.Bookmark>, depth: Int) {
                for (b in list) { t.add(ContentsScreen.Toc(b.title ?: "", b.pageIdx.toInt(), depth)); walk(b.children, depth + 1) }
            }
            runCatching { walk(d.getTableOfContents(), 0) }
            core = c
            doc = d
            count = n
            toc = t
            crop = findCrop(d, n)
            a.main.post {
                src.pages = n
                page = page.coerceIn(0, n - 1)
                render()
                index(0)
            }
        }
    }

    /** Every page's text, one page per turn of the PDF thread, so page turns don't wait. */
    private fun index(from: Int) {
        val d = doc ?: return
        var i = from
        while (i < count && texts.containsKey(i)) i++
        if (i >= count) return
        a.bg { pageText(d, i); a.main.post { index(i + 1) } }
    }

    /** A page's text (on the PDF thread only). */
    private fun pageText(d: PdfDocument, i: Int): String = texts.getOrPut(i) {
        runCatching {
            d.openPage(i).use { p -> p.openTextPage().use { tp ->
                val n = tp.textPageCountChars()
                if (n <= 0) "" else tp.textPageGetText(0, n) ?: ""
            } }
        }.getOrDefault("").ifBlank { scanChars(i).map { it.c }.joinToString("") }
    }

    /** A scanned page's characters, from the layout's OCR lines (none without a layout). PDF thread. */
    private fun scanChars(i: Int): List<Ch> =
        (runCatching { Layout.load(tree, entry) }.getOrNull()?.lineChars(i) ?: emptyList()).map { (r, c) -> Ch(r, c) }

    private fun size(d: PdfDocument, i: Int): Pair<Float, Float> = sizes.getOrPut(i) {
        d.openPage(i).use { p -> p.getPageWidthPoint().toFloat() to p.getPageHeightPoint().toFloat() }
    }

    /** The printed area of a few pages (not the cover), so blank margins can be cut. */
    private fun findCrop(d: PdfDocument, n: Int): RectF {
        val r = RectF(1f, 1f, 0f, 0f)
        // pages from the body (10 % to 90 %), not covers and front matter
        val sample = if (n <= 3) (0 until n).toList() else (0 until 12).map { (n * (0.1 + 0.8 * it / 11.0)).toInt() }.distinct()
        for (i in sample) d.openPage(i).use { p ->
            val (w, h) = p.getPageWidthPoint().toFloat() to p.getPageHeightPoint().toFloat()
            val bw = 240
            val bh = (bw * h / w).toInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            p.renderPageBitmap(bmp, 0, 0, bw, bh, false, false, Color.WHITE, Color.WHITE)
            var (x0, y0, x1, y1) = listOf(bw, bh, -1, -1)
            for (y in 0 until bh) for (x in 0 until bw) {
                val c = bmp.getPixel(x, y)
                if ((Color.red(c) + Color.green(c) + Color.blue(c)) / 3 < 200) {
                    if (x < x0) x0 = x; if (y < y0) y0 = y; if (x > x1) x1 = x; if (y > y1) y1 = y
                }
            }
            val pr = RectF(x0.toFloat() / bw, y0.toFloat() / bh, (x1 + 1f) / bw, (y1 + 1f) / bh)
            if (x1 > x0 && !(pr.width() > 0.92f && pr.height() > 0.92f)) r.union(pr)   // full-bleed images don't count
        }
        if (r.left >= r.right) return RectF(0f, 0f, 1f, 1f)
        r.inset(-0.025f, -0.025f)
        r.intersect(0f, 0f, 1f, 1f)
        if (r.width() < 0.5f) r.inset(-(0.5f - r.width()) / 2, 0f)
        if (r.height() < 0.5f) r.inset(0f, -(0.5f - r.height()) / 2)
        r.intersect(0f, 0f, 1f, 1f)
        return r
    }

    private fun render() {
        val d = doc ?: return
        val iv = ink ?: return
        val vw = iv.width
        val vh = iv.height
        if (vw == 0 || vh == 0) return
        val i = page
        a.bg {
            val (w, h) = size(d, i)
            val cw = crop.width() * w
            val ch = crop.height() * h
            val scale = minOf(vw / cw, vh / ch)
            val left = (vw - cw * scale) / 2
            val top = (vh - ch * scale) / 2
            val bmp = Bitmap.createBitmap(vw, vh, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            var cs: List<Ch> = emptyList()
            var lk: List<Pair<RectF, PdfDocument.Link>> = emptyList()
            d.openPage(i).use { p ->
                p.renderPageBitmap(bmp, (left - crop.left * w * scale).toInt(), (top - crop.top * h * scale).toInt(),
                    (w * scale).toInt(), (h * scale).toInt(), false, false, Color.WHITE, Color.WHITE)
                cs = runCatching { p.openTextPage().use { tp -> readChars(tp, w, h) } }.getOrDefault(emptyList())
                // a scan (no text layer): its words come from the laptop's OCR lines, when there are some
                if (cs.none { it.r != null }) scanChars(i).takeIf { it.isNotEmpty() }?.let { cs = it }
                lk = runCatching { pageLinks(d, p, w, h) }
                    .onFailure { android.util.Log.w("BooxRefs", "links of page $i", it) }.getOrDefault(emptyList())
            }
            val str = cs.map { it.c }.joinToString("")
            texts[i] = str
            val lay = runCatching { Layout.load(tree, entry) }.getOrNull()      // read again when it changed
            val strokes = loadInk(i)
            a.main.post {
                if (i != page) return@post
                pageW = w
                pageH = h
                box = RectF(left, top, left + cw * scale, top + ch * scale)
                pageBmp = bmp
                chars = cs
                pageStr = str
                layout = lay
                links = lk
                lineH = cs.mapNotNull { it.r?.height() }.sorted().let { if (it.isEmpty()) 0.015f else it[it.size / 2] }
                a.pen.hold {
                    iv.background = bmp
                    compose()
                    iv.setStrokes(strokes.map { toView(it) })
                }
                dirty = false
                markFrom = System.currentTimeMillis()
                src.visited.add(i)
                src.lastPage = i
                updateLabel()
                a.pen.fullRefresh(iv)    // a full refresh per page: no ghosts of the last one
                offer()
            }
        }
    }

    /**
     * The page's links, as page fractions. pdfiumandroid 1.0.32's `getPageLinks` returns none
     * (it skips every link whose rectangle it did get), so its natives are called directly.
     */
    private fun pageLinks(d: PdfDocument, p: io.legere.pdfiumandroid.PdfPage, w: Float, h: Float): List<Pair<RectF, PdfDocument.Link>> {
        val c = io.legere.pdfiumandroid.PdfPage::class.java
        val l = java.lang.Long.TYPE
        val all = c.getMethod("access\$nativeGetPageLinks", l)
        val rect = c.getMethod("access\$nativeGetLinkRect", l, l)
        val destOf = c.getMethod("access\$nativeGetDestPageIndex", l, l)
        val uriOf = c.getMethod("access\$nativeGetLinkURI", l, l)
        val doc = d.mNativeDocPtr
        return (all.invoke(null, p.pagePtr) as LongArray).toList().mapNotNull { lp ->
            val r = rect.invoke(null, doc, lp) as? FloatArray ?: return@mapNotNull null
            if (r.size != 4) return@mapNotNull null
            val dest = (destOf.invoke(null, doc, lp) as Int).takeIf { it >= 0 }
            val uri = uriOf.invoke(null, doc, lp) as String?
            if (dest == null && uri.isNullOrBlank()) return@mapNotNull null
            val b = RectF(r[0], r[1], r[2], r[3])
            fraction(b, w, h) to PdfDocument.Link(b, dest, uri)
        }
    }

    /** A rectangle in PDF points (origin bottom left) as page fractions (origin top left). */
    private fun fraction(b: RectF, pw: Float, ph: Float) =
        RectF(min(b.left, b.right) / pw, 1 - max(b.top, b.bottom) / ph, max(b.left, b.right) / pw, 1 - min(b.top, b.bottom) / ph)

    /** Every character of the page with its box (page fractions, top-left origin). */
    private fun readChars(tp: PdfTextPage, pw: Float, ph: Float): List<Ch> {
        val n = tp.textPageCountChars()
        return (0 until n.coerceAtLeast(0)).map { k ->
            val c = runCatching { tp.textPageGetUnicode(k) }.getOrDefault(' ')
            val r = runCatching { tp.textPageGetCharBox(k) }.getOrNull()?.let { b ->
                val l = min(b.left, b.right) / pw
                val rr = max(b.left, b.right) / pw
                val t = 1 - max(b.top, b.bottom) / ph
                val bt = 1 - min(b.top, b.bottom) / ph
                if (rr - l <= 0f || bt - t <= 0f) null else RectF(l, t, rr, bt)
            }
            Ch(r, c)
        }
    }

    /** The highlights of this page, as bands under the ink. */
    private fun compose() {
        val iv = ink ?: return
        iv.bands = src.highlights.filter { it.page == page }.flatMap { h -> h.rects.map { toView(it) } }
    }

    // page fractions (0..1 of the full page) <-> screen
    private fun scale() = box.width() / (crop.width() * pageW)
    private fun toView(s: Stroke): Stroke {
        val k = scale()
        return s.map(pageW * k, pageH * k, box.left - crop.left * pageW * k, box.top - crop.top * pageH * k, pageW * k)
    }
    private fun toPage(s: Stroke): Stroke {
        val k = scale()
        val sx = pageW * k
        val sy = pageH * k
        return s.map(1 / sx, 1 / sy, -(box.left - crop.left * pageW * k) / sx, -(box.top - crop.top * pageH * k) / sy, 1 / sx)
    }
    private fun toView(r: RectF): RectF {
        val k = scale()
        val x = { f: Float -> box.left + (f - crop.left) * pageW * k }
        val y = { f: Float -> box.top + (f - crop.top) * pageH * k }
        return RectF(x(r.left), y(r.top), x(r.right), y(r.bottom))
    }
    private fun toPageX(x: Float) = (x - box.left) / (pageW * scale()) + crop.left
    private fun toPageY(y: Float) = (y - box.top) / (pageH * scale()) + crop.top

    private fun inkPath(i: Int) = "${Study.inkDir(entry)}/p${i + 1}.json"

    private fun loadInk(i: Int): List<Stroke> {
        val t = tree.readText(inkPath(i)) ?: return emptyList()
        return runCatching {
            val arr = JSONObject(t).getJSONArray("strokes")
            (0 until arr.length()).map { Stroke.of(arr.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    private fun saveInk() {
        val iv = ink ?: return
        if (!dirty) return
        dirty = false
        val strokes = iv.strokes.map { toPage(it) }
        val path = inkPath(page)
        runCatching {
            if (strokes.isEmpty()) tree.delete(path)
            else tree.writeText(path, JSONObject().put("page", page + 1).put("strokes", JSONArray(strokes.map { it.json() })).toString())
        }.onFailure { a.toast("Could not save the ink: ${it.message}") }
    }

    fun go(p: Int) {
        if (count == 0) return
        val n = p.coerceIn(0, count - 1)
        if (n == page) return
        clearSelection()
        closePanel()
        closePeek()
        saveInk()
        page = n
        render()
    }

    private fun section(): String = toc.lastOrNull { it.page <= page }?.title ?: ""

    private fun updateLabel() {
        val s = section()
        label?.text = (if (s.isNotEmpty()) "§ $s\n" else "") + "p. ${page + 1} / $count"
    }

    // ------------------------------------------------------------------ touch
    private var downX = 0f
    private var downY = 0f
    private val longPress = Runnable { startSelection() }

    /** Fingers always, and the pen in reading mode: hold to select, tap, swipe. */
    private fun pointer(e: MotionEvent): Boolean {
        val iv = ink ?: return false
        val slop = Ui.dp(a, 24f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                selecting = false
                if (!writing) a.main.postDelayed(longPress, 450)
            }
            MotionEvent.ACTION_MOVE -> {
                if (selecting) extendSelection(e.x, e.y)
                else if (hypot(e.x - downX, e.y - downY) > slop) a.main.removeCallbacks(longPress)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                a.main.removeCallbacks(longPress)
                if (selecting) { selecting = false; showToolbar(); return true }
                if (e.actionMasked == MotionEvent.ACTION_CANCEL) return true
                val dx = e.x - downX
                val big = Ui.dp(a, 80f)
                if (abs(dx) > big && abs(dx) > abs(e.y - downY)) go(if (dx < 0) page + 1 else page - 1)
                else if (abs(dx) < slop && abs(e.y - downY) < slop) tap(e.x, e.y, iv.width)
            }
        }
        return true
    }

    private fun tap(x: Float, y: Float, width: Int) {
        if (frame?.findViewWithTag<View>("prompt") != null) { closePrompt(); return }
        if (frame?.findViewWithTag<View>("peek") != null) { closePeek(); return }
        if (hasSelection || panelFor != null) { clearSelection(); closePanel(); return }
        val nx = toPageX(x)
        val ny = toPageY(y)
        val turn = { go(if (x < width * 0.3f) page - 1 else page + 1) }
        val hit = src.highlights.filter { it.page == page }.lastOrNull { it.contains(nx, ny, 0.006f) }
        if (hit != null) openPanel(hit) else if (!reference(nx, ny, y, turn)) turn()
    }

    // ------------------------------------------------------------------ references
    /**
     * A tap on a reference or a link: true when it was one (the card opens, or says what
     * was not found). [orElse] runs for a quiet reference that leads nowhere (a bare "(2)").
     */
    private fun reference(nx: Float, ny: Float, y: Float, orElse: () -> Unit): Boolean {
        val d = doc ?: return false
        val slack = 0.004f
        val link = links.lastOrNull { (r, _) -> nx >= r.left - slack && nx <= r.right + slack && ny >= r.top - slack && ny <= r.bottom + slack }?.second
        if (link != null && link.destPageIdx == null && !link.uri.isNullOrBlank()) {
            a.toast("A web link (this app has no network): ${link.uri}")
            return true
        }
        val dest = link?.destPageIdx?.takeIf { it in 0 until count }
        // a link: the reference in its words (it often covers only the number); else the words under the tap
        val k = if (link != null) fraction(link.bounds, pageW, pageH).let { r -> charAt(r.centerX(), r.centerY(), 0.02f) }
            .takeIf { it >= 0 } ?: charAt(nx, ny, 0.012f) else charAt(nx, ny, 0.012f)
        val ref = if (k >= 0) Refs.parse(pageStr, k) else null
        android.util.Log.i("BooxRefs", "tap ${"%.3f".format(nx)},${"%.3f".format(ny)} char $k '${pageStr.getOrNull(k)}' " +
            "link ${link?.destPageIdx} -> ${ref?.kind} ${ref?.label} | " +
            pageStr.substring((k - 20).coerceAtLeast(0), (k + 20).coerceIn(0, pageStr.length)).replace(Regex("\\s+"), " "))
        if (ref == null && dest == null) return false
        val from = page
        val n = count
        val tocNow = toc
        val fr = frame ?: return false
        val width = fr.width - 2 * Ui.dp(a, 12f) - 2 * Ui.dp(a, 1.5f)
        a.bg {
            // an equation number the layout knows ("(3.12)", "Eq. (3.12)"): its block is the target
            val lay = runCatching { Layout.load(tree, entry) }.getOrNull()
            val eq = ref?.takeIf { it.kind == Refs.Kind.EQUATION }?.let { r -> lay?.numbered(r.key)
                ?.filter { (pg, b) -> !(pg == from && b.box.contains(nx, ny)) }
                ?.minWithOrNull(compareBy({ abs(it.first - from) }, { if (it.first <= from) 0 else 1 })) }
            var hit: Refs.Hit? = ref?.let { r ->
                // a chapter: the PDF's own contents first
                val chapter = if (r.kind == Refs.Kind.NAMED && r.word == "Chapter")
                    tocNow.firstOrNull { Regex("""(?i)^(chapter\s+)?${Regex.escape(r.key)}(?!\d|\.\d)""").containsMatchIn(it.title.trim()) }
                else null
                when {
                    eq != null -> Refs.Hit(eq.first, -1, -1)
                    chapter != null -> Refs.Hit(chapter.page, -1, -1)
                    else -> Refs.find(r, from, n, { pageText(d, it) }, dest)
                }
            }
            if (hit == null && dest != null) hit = Refs.Hit(dest, -1, -1)
            android.util.Log.i("BooxRefs", if (hit == null) "${ref?.label}: nothing found" else "found ${ref?.label} on p. ${hit.page + 1}: " +
                (hit.takeIf { it.lo >= 0 }?.let { h -> texts[h.page]?.let { t -> t.substring(h.lo, minOf(h.hi + 1, t.length, h.lo + 70)) } } ?: "")
                    .replace(Regex("\\s+"), " "))
            if (hit == null) {
                a.main.post { if (ref == null || ref.quiet) orElse() else a.toast("${ref.label}: not found in this text") }
                return@bg
            }
            val shown = peekPicture(d, hit, ref, width, eq?.second?.box)
            a.main.post { if (page == from) showPeek(ref?.label ?: "Link", hit.page, shown, ref?.kind, y) }
        }
        return true
    }

    /** What a peek shows: the target page at the card's width, and where the target sits on it (pixels). */
    private class Shown(val bmp: Bitmap, val top: Float, val bottom: Float)

    /** Render the target page (cropped as the reader crops) with a bar beside the target (PDF thread). */
    private fun peekPicture(d: PdfDocument, hit: Refs.Hit, ref: Refs.Ref?, width: Int, box: RectF? = null): Shown {
        val (w, h) = size(d, hit.page)
        val scale = width / (crop.width() * w)
        val bh = (crop.height() * h * scale).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(width.coerceAtLeast(1), bh, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        var target: RectF? = box?.let { RectF(it) }
        d.openPage(hit.page).use { p ->
            p.renderPageBitmap(bmp, (-crop.left * w * scale).toInt(), (-crop.top * h * scale).toInt(),
                (w * scale).toInt(), (h * scale).toInt(), false, false, Color.WHITE, Color.WHITE)
            if (hit.lo >= 0 && target == null) runCatching {
                val cs = p.openTextPage().use { tp -> readChars(tp, w, h) }.takeIf { c -> c.any { it.r != null } } ?: scanChars(hit.page)
                val str = cs.map { it.c }.joinToString("")
                // the indices come from the page's text; find again on these characters if they differ
                val h2 = if (str == texts[hit.page] || ref == null) hit
                    else Refs.find(ref, page, count, { if (it == hit.page) str else null }, hit.page) ?: hit
                val r = RectF()
                for (k in h2.lo..h2.hi.coerceAtMost(cs.size - 1)) cs.getOrNull(k)?.r?.let { if (r.isEmpty) r.set(it) else r.union(it) }
                if (!r.isEmpty) target = r
            }
        }
        val px = { f: Float -> (f - crop.left) * w * scale }
        val py = { f: Float -> (f - crop.top) * h * scale }
        val t = target
        if (t == null) return Shown(bmp, 0f, 0f)
        // a black bar in the margin beside the target, the app's way of pointing
        val c = Canvas(bmp)
        val bar = android.graphics.Paint().apply { color = Color.BLACK }
        val x = (px(t.left) - Ui.dp(a, 10f)).coerceAtLeast(Ui.dp(a, 2f).toFloat())
        c.drawRect(x - Ui.dp(a, 3f), py(t.top), x, py(t.bottom), bar)
        return Shown(bmp, py(t.top), py(t.bottom))
    }

    /** The card: on the half of the page away from the tap, the target scrolled into view. */
    private fun showPeek(label: String, target: Int, shown: Shown, kind: Refs.Kind?, tapY: Float) {
        val fr = frame ?: return
        fr.findViewWithTag<View>("peek")?.let { fr.removeView(it) }
        val margin = Ui.dp(a, 12f)
        val pad = Ui.dp(a, 18f)
        val panelH = (fr.height * 0.55f).toInt().coerceAtLeast(Ui.dp(a, 320f))
        val img = android.widget.ImageView(a).apply {
            setImageBitmap(shown.bmp)
            adjustViewBounds = true
            scaleType = android.widget.ImageView.ScaleType.FIT_START
        }
        val sv = ScrollView(a).apply { addView(img); isVerticalScrollBarEnabled = true }
        val card = LinearLayout(a).apply {
            tag = "peek"
            orientation = LinearLayout.VERTICAL
            background = card()
            isClickable = true
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(pad, Ui.dp(a, 2f), Ui.dp(a, 2f), 0)
                addView(Ui.label(a, "$label · p. ${target + 1}"), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(Ui.icon(a, R.drawable.ic_close, "Close") { closePeek() })
            })
            addView(Ui.rule(a))
            addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(Ui.rule(a))
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(pad, Ui.dp(a, 10f), pad, Ui.dp(a, 10f))
                val lp = { LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = Ui.dp(a, 8f) } }
                addView(Ui.btn(a, "Go to p. ${target + 1}", primary = true, small = true) {
                    val back = page
                    closePeek()
                    if (returns.lastOrNull() != back) returns.add(back)
                    go(target)
                    showReturn()
                }, lp())
                addView(Ui.btn(a, "Close", quiet = true, small = true) { closePeek() },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            })
        }
        fr.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, panelH,
            if (tapY < fr.height / 2f) Gravity.BOTTOM else Gravity.TOP).apply { setMargins(margin, margin, margin, margin) })
        sv.post {
            // a figure sits above its caption: the caption near the bottom; anything else near the top
            val y = if (kind == Refs.Kind.FIGURE) shown.bottom - sv.height * 0.8f else shown.top - sv.height * 0.12f
            sv.scrollTo(0, y.toInt().coerceAtLeast(0))
            a.pen.watchScroll(sv)
            a.pen.fullRefresh(fr)
        }
    }

    private fun closePeek() {
        val fr = frame ?: return
        fr.findViewWithTag<View>("peek")?.let { fr.removeView(it); a.pen.fullRefresh(fr) }
    }

    /** After following a reference: a way back, bottom left, until used. */
    private fun showReturn() {
        val fr = frame ?: return
        fr.findViewWithTag<View>("return")?.let { fr.removeView(it) }
        val p = returns.lastOrNull() ?: return
        val m = Ui.dp(a, 12f)
        fr.addView(Ui.btn(a, "Back to p. ${p + 1}", small = true) { goBack() }.apply { tag = "return" },
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START).apply { setMargins(m, m, m, m) })
    }

    private fun goBack() {
        val p = returns.removeLastOrNull() ?: return
        go(p)
        showReturn()
        frame?.let { a.pen.fullRefresh(it) }
    }

    // ------------------------------------------------------------------ selecting text
    private fun sameLine(a1: Ch, b1: Ch) =
        a1.r != null && b1.r != null && abs(a1.r.bottom - b1.r.bottom) < 0.5f * lineH

    /** The character under a point, or the nearest one on the page (within reach). */
    private fun charAt(nx: Float, ny: Float, reach: Float): Int {
        var best = -1
        var bestD = reach
        for ((k, ch) in chars.withIndex()) {
            val r = ch.r ?: continue
            val dx = if (nx < r.left) r.left - nx else if (nx > r.right) nx - r.right else 0f
            val dy = if (ny < r.top) r.top - ny else if (ny > r.bottom) ny - r.bottom else 0f
            val d = hypot(dx, dy * 2)                 // a line away counts more than a letter away
            if (d < bestD) { bestD = d; best = k }
        }
        return best
    }

    /** The word around a character: up to the spaces on its line. */
    private fun word(k: Int): Pair<Int, Int> {
        var lo = k
        var hi = k
        while (lo > 0 && !chars[lo - 1].space && sameLine(chars[lo - 1], chars[k])) lo--
        while (hi < chars.size - 1 && !chars[hi + 1].space && sameLine(chars[hi + 1], chars[k])) hi++
        return lo to hi
    }

    /** One rectangle per line of a range of characters (page fractions). */
    private fun rects(lo: Int, hi: Int): MutableList<RectF> {
        val out = ArrayList<RectF>()
        var last: Ch? = null
        for (k in lo..hi) {
            val ch = chars[k]
            val r = ch.r ?: continue
            if (last != null && sameLine(last, ch) && out.isNotEmpty()) out[out.size - 1].union(r) else out.add(RectF(r))
            last = ch
        }
        out.forEach { it.inset(-0.002f, -0.18f * lineH) }
        return out
    }

    private fun textOf(lo: Int, hi: Int): String =
        (lo..hi).map { chars[it].c }.joinToString("").replace(Regex("\\s+"), " ").trim()

    private fun startSelection() {
        // a displayed equation (from the layout) is selected whole: its box, its LaTeX, its number
        layout?.blockAt(page, toPageX(downX), toPageY(downY), "equation", 0.004f)?.let { b -> selectBlock(b); return }
        if (chars.isEmpty()) {
            a.toast(if (layout?.page(page)?.textLayer == false) "No OCR lines on this part of the page"
                else "This page has no text to select (a scan without its layout from the laptop yet?)")
            return
        }
        val k = charAt(toPageX(downX), toPageY(downY), 0.02f)
        if (k < 0) return
        closePanel()
        selBlock = null
        val (lo, hi) = word(k)
        anchorLo = lo
        anchorHi = hi
        selLo = lo
        selHi = hi
        selecting = true
        frame?.findViewWithTag<View>("toolbar")?.let { frame?.removeView(it) }
        showSelection()
    }

    /** Select a whole equation block. */
    private fun selectBlock(b: Layout.Block) {
        closePanel()
        selLo = -1
        selHi = -1
        selBlock = b
        selecting = true
        frame?.findViewWithTag<View>("toolbar")?.let { frame?.removeView(it) }
        showSelection()
    }

    private fun extendSelection(x: Float, y: Float) {
        if (selBlock != null) return          // an equation stays whole
        val k = charAt(toPageX(x), toPageY(y), 0.08f)
        if (k < 0) return
        val (wl, wh) = word(k)
        val lo = min(anchorLo, wl)
        val hi = max(anchorHi, wh)
        if (lo == selLo && hi == selHi) return
        selLo = lo
        selHi = hi
        showSelection()
    }

    private fun showSelection() {
        ink?.selection = selBlock?.let { listOf(toView(RectF(it.box))) }
            ?: if (selLo < 0) emptyList() else rects(selLo, selHi).map { toView(it) }
    }

    private fun clearSelection() {
        val had = hasSelection
        selBlock = null
        selLo = -1
        selHi = -1
        selecting = false
        ink?.selection = emptyList()
        frame?.findViewWithTag<View>("toolbar")?.let { frame?.removeView(it) }
        if (had) frame?.let { a.pen.fullRefresh(it) }
    }

    private fun card(): GradientDrawable = GradientDrawable().apply {
        setColor(Ui.PAPER)
        setStroke(Ui.dp(a, 1.5f), Ui.INK)
        cornerRadius = Ui.dp(a, 2f).toFloat()
    }

    /** The toolbar after a selection, above it (or below when there is no room). */
    private fun showToolbar() {
        val fr = frame ?: return
        if (!hasSelection) return
        fr.findViewWithTag<View>("toolbar")?.let { fr.removeView(it) }
        val sel = selBlock?.let { listOf(toView(RectF(it.box))) } ?: rects(selLo, selHi).map { toView(it) }
        val bounds = RectF(sel[0]).apply { sel.forEach { union(it) } }
        val bar = LinearLayout(a).apply {
            tag = "toolbar"
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = card()
            setPadding(Ui.dp(a, 8f), Ui.dp(a, 6f), Ui.dp(a, 2f), Ui.dp(a, 6f))
            val lp = { LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = Ui.dp(a, 6f) } }
            addView(Ui.btn(a, "Highlight", primary = true, small = true) { highlightSelection() }, lp())
            addView(Ui.btn(a, "Question", small = true) { highlightSelection()?.let { write("question", it) } }, lp())
            addView(Ui.btn(a, "Note", small = true) { highlightSelection()?.let { write("note", it) } }, lp())
            addView(Ui.icon(a, R.drawable.ic_close, "Cancel") { clearSelection() })
            isClickable = true
        }
        bar.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val bw = bar.measuredWidth
        val bh = bar.measuredHeight
        val gap = Ui.dp(a, 12f)
        val top = if (bounds.top - bh - gap > 0) bounds.top - bh - gap else min(bounds.bottom + gap, fr.height - bh.toFloat())
        val left = (bounds.centerX() - bw / 2).coerceIn(Ui.dp(a, 8f).toFloat(), (fr.width - bw - Ui.dp(a, 8f)).toFloat().coerceAtLeast(0f))
        fr.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = left.toInt()
            topMargin = top.toInt()
        })
        a.pen.fullRefresh(fr)
    }

    /** Keep the selection as a highlight. */
    private fun highlightSelection(): Highlight? {
        val b = selBlock
        val h = if (b != null) Highlight(Study.newId(), page, mutableListOf(RectF(b.box)),
                b.latex.ifBlank { "equation" }, System.currentTimeMillis(), b.k, b.latex, b.number)
            else if (selLo >= 0) Highlight(Study.newId(), page, rects(selLo, selHi), textOf(selLo, selHi), System.currentTimeMillis())
            else return null
        val fresh = Study.load(tree, entry)
        fresh.highlights.add(h)
        keepState(fresh)
        runCatching { Study.save(tree, fresh) }.onFailure { a.toast("Could not save the highlight: ${it.message}"); return null }
        src.highlights.clear()
        src.highlights.addAll(fresh.highlights)
        clearSelection()
        compose()
        return h
    }

    private fun keepState(fresh: Source) {
        fresh.lastPage = src.lastPage
        fresh.pages = src.pages
        fresh.visited.addAll(src.visited)
        if (toc.isNotEmpty()) fresh.toc = toc.map { Triple(it.title, it.page, it.depth) }
    }

    // ------------------------------------------------------------------ Before and After
    /**
     * Before: offered on opening a source that has no Before page (until written or
     * skipped), once per visit. After: offered on reaching the last page, once per visit.
     */
    private fun offer() {
        if (writing || frame?.findViewWithTag<View>("prompt") != null) return
        val s = Study.load(tree, entry)
        if (!beforeOffered && s.before == null && !s.beforeSkipped) {
            beforeOffered = true
            showPrompt("before")
        } else if (!afterOffered && count > 0 && page == count - 1 && s.after == null) {
            afterOffered = true
            showPrompt("after")
        }
    }

    private fun showPrompt(kind: String) {
        val fr = frame ?: return
        val before = kind == "before"
        val pad = Ui.dp(a, 18f)
        val card = LinearLayout(a).apply {
            tag = "prompt"
            orientation = LinearLayout.VERTICAL
            background = card()
            isClickable = true
            setPadding(pad, Ui.dp(a, 14f), pad, Ui.dp(a, 14f))
            addView(Ui.label(a, if (before) "Before reading" else "After reading"))
            addView(Ui.text(a, if (before) "Skim it first: the contents, the introduction, the index, the last pages. " +
                "Then note what kind of text it is, what it says in one sentence, how it is ordered, and the questions " +
                "you expect it to answer." else "You reached the end. Outline the whole from memory, then the claim, " +
                "the method and what you don't get; then check your outline against the text's.", 18f).apply {
                setPadding(0, Ui.dp(a, 6f), 0, Ui.dp(a, 12f))
            })
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                val lp = { LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = Ui.dp(a, 8f) } }
                addView(Ui.btn(a, "Write it", primary = true, small = true) {
                    closePrompt(); saveInk(); persist(); a.push(ReflectScreen(a, entry, kind, page))
                }, lp())
                addView(Ui.btn(a, if (before) "Later" else "Not yet", small = true) { closePrompt() }, lp())
                if (before) addView(Ui.btn(a, "Skip", quiet = true, small = true) {
                    val fresh = Study.load(tree, entry)
                    fresh.beforeSkipped = true
                    keepState(fresh)
                    runCatching { Study.save(tree, fresh) }
                    closePrompt()
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            })
        }
        val m = Ui.dp(a, 12f)
        fr.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM).apply { setMargins(m, m, m, m) })
        a.pen.fullRefresh(fr)
    }

    private fun closePrompt() {
        val fr = frame ?: return
        fr.findViewWithTag<View>("prompt")?.let { fr.removeView(it); a.pen.fullRefresh(fr) }
    }

    // ------------------------------------------------------------------ a highlight's card
    private fun openPanel(h: Highlight) {
        panelFor = h.id
        val items = Study.load(tree, entry).on(h)
        panelTab = if (items.none { it.isQuestion } && items.any { !it.isQuestion }) 1 else 0
        deleteArmed = false
        showPanel(h)
    }

    private fun closePanel() {
        val fr = frame ?: return
        if (panelFor == null) return
        panelFor = null
        fr.findViewWithTag<View>("panel")?.let { fr.removeView(it) }
        a.pen.fullRefresh(fr)
    }

    /** A card on the half of the page away from the highlight: the words, Questions | Notes, the items. */
    private fun showPanel(h: Highlight) {
        val fr = frame ?: return
        fr.findViewWithTag<View>("panel")?.let { fr.removeView(it) }
        val s = Study.load(tree, entry)
        val items = s.on(h)
        val qs = items.filter { it.isQuestion }.sortedBy { it.created }
        val ns = items.filter { !it.isQuestion }.sortedBy { it.created }
        val margin = Ui.dp(a, 12f)
        val panelH = (fr.height * 0.52f).toInt().coerceAtLeast(Ui.dp(a, 320f))
        val maxImg = (panelH * 0.32f).toInt()
        val pad = Ui.dp(a, 18f)
        val panel = LinearLayout(a).apply {
            tag = "panel"
            orientation = LinearLayout.VERTICAL
            background = card()
            isClickable = true                      // taps on the card don't reach the page
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(pad, Ui.dp(a, 2f), Ui.dp(a, 2f), 0)
                val what = if (h.isEquation) "Equation" + (if (h.number.isNotBlank()) " (${h.number})" else "") else "Highlight"
                addView(Ui.label(a, "$what · p. ${h.page + 1}"), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(Ui.icon(a, R.drawable.ic_close, "Close") { closePanel() })
            })
            // an equation shows as itself, the crop of the page (the LaTeX goes to the sheet, not here)
            val crop = if (h.isEquation) cropOf(h.bounds()) else null
            if (crop != null) addView(picture(a, crop, (panelH * 0.22f).toInt()).apply { setPadding(pad, 0, pad, Ui.dp(a, 10f)) })
            else addView(Ui.text(a, "“${h.text}”", 17f, Type.serifItalic).apply {
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                setPadding(pad, 0, pad, Ui.dp(a, 10f))
            })
            addView(Ui.padded(a, Ui.seg(a, listOf("Questions ${qs.size}", "Notes ${ns.size}"), panelTab) { i ->
                panelTab = i; showPanel(h)
            }, 18f, 0f))
            val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, Ui.dp(a, 2f), pad, Ui.dp(a, 6f)) }
            val shown = if (panelTab == 0) qs else ns
            if (shown.isEmpty()) list.addView(Ui.text(a, if (panelTab == 0) "No questions on this highlight yet." else
                "No notes on this highlight yet.", 17f, Type.serifItalic).apply { setPadding(0, Ui.dp(a, 12f), 0, 0) })
            for (it in shown) list.addView(itemView(it, maxImg))
            addView(ScrollView(a).apply { addView(list); a.pen.watchScroll(this) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(Ui.rule(a))
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(pad, Ui.dp(a, 10f), pad, Ui.dp(a, 10f))
                val lp = { LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = Ui.dp(a, 8f) } }
                addView(Ui.btn(a, "Question", small = true) { closePanel(); write("question", h) }, lp())
                addView(Ui.btn(a, "Note", small = true) { closePanel(); write("note", h) }, lp())
                addView(Ui.btn(a, if (deleteArmed) "Delete?" else "Delete", quiet = true, small = true) {
                    if (deleteArmed) deleteHighlight(h) else { deleteArmed = true; showPanel(h) }
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            })
        }
        val hv = toView(h.bounds())
        val atBottom = hv.centerY() < fr.height / 2f
        fr.addView(panel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, panelH,
            if (atBottom) Gravity.BOTTOM else Gravity.TOP).apply { setMargins(margin, margin, margin, margin) })
        a.pen.fullRefresh(fr)
    }

    /** A piece of the page as shown (page fractions), cut from the rendered page. */
    private fun cropOf(r: RectF): Bitmap? {
        val bmp = pageBmp ?: return null
        val v = toView(r).apply { inset(-Ui.dp(a, 6f).toFloat(), -Ui.dp(a, 6f).toFloat()) }
        val x = v.left.toInt().coerceIn(0, bmp.width - 1)
        val y = v.top.toInt().coerceIn(0, bmp.height - 1)
        val w = (v.right.toInt() - x).coerceIn(1, bmp.width - x)
        val h = (v.bottom.toInt() - y).coerceIn(1, bmp.height - y)
        return runCatching { Bitmap.createBitmap(bmp, x, y, w, h) }.getOrNull()
    }

    /** One question or note in the card, as written: typed text, or the handwriting itself. */
    private fun itemView(it: Item, maxImg: Int): View = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, Ui.dp(a, 12f), 0, 0)
        val state = (if (!it.isQuestion) "note · ${it.created.take(10)}" else when (it.status) {
            "open" -> "open · tap to answer"
            "nothere" -> "not answered by the text · tap to change"
            else -> "answered ${it.answered} · tap to change"
        }) + if (it.origin == "laptop") " · from the laptop" else ""
        addView(Ui.label(a, state))
        addView(contentView(a, it.body, 20f, maxImg).apply { setPadding(0, Ui.dp(a, 4f), 0, 0) })
        it.answer?.let { ans ->
            addView(Ui.label(a, "Answer").apply { setPadding(0, Ui.dp(a, 8f), 0, 0) })
            addView(contentView(a, ans, 19f, maxImg))
        }
        addView(View(a).apply { setBackgroundColor(Ui.INK) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { topMargin = Ui.dp(a, 12f) })
        if (it.isQuestion) {
            isClickable = true
            setOnClickListener { _ -> answer(a, entry, it) }
        }
    }

    private fun deleteHighlight(h: Highlight) {
        val fresh = Study.load(tree, entry)
        fresh.highlights.removeAll { it.id == h.id }
        keepState(fresh)
        runCatching { Study.save(tree, fresh) }
        src.highlights.clear()
        src.highlights.addAll(fresh.highlights)
        closePanel()
        compose()
    }

    // ------------------------------------------------------------------ notes and questions
    private var waited = false

    /**
     * Write a note or a question about [on] (a highlight), or else the current selection, or
     * else (writing mode) what was marked last with the pen, or else the page.
     */
    private fun write(kind: String, on: Highlight? = null) {
        val iv = ink ?: return
        if (!waited && iv.external) { waited = true; a.main.postDelayed({ write(kind, on) }, 400); return }   // let the last stroke land
        waited = false
        a.pen.release()
        val d = doc ?: return
        saveInk()
        val h = on ?: if (hasSelection) highlightSelection() else null
        val id = Study.newId()
        val i = page
        var rect: RectF? = null
        var text = ""
        var viewRect: RectF? = null
        if (h != null) {
            rect = h.bounds()
            text = h.text
            viewRect = toView(h.bounds()).apply { inset(-Ui.dp(a, 10f).toFloat(), -Ui.dp(a, 10f).toFloat()) }
        } else {
            val mark = iv.strokes.filter { it.time >= markFrom && it.n > 0 }
            if (mark.isNotEmpty()) {
                val r = RectF(mark[0].bounds())
                mark.forEach { r.union(it.bounds()) }
                r.inset(-Ui.dp(a, 12f).toFloat(), -Ui.dp(a, 12f).toFloat())
                r.intersect(box)
                viewRect = r
                rect = RectF(toPageX(r.left), toPageY(r.top), toPageX(r.right), toPageY(r.bottom))
                val pr = rect
                text = runCatching {   // the words under the mark (PDF coordinates: origin bottom left)
                    val fut = java.util.concurrent.FutureTask {
                        d.openPage(i).use { p -> p.openTextPage().use { tp ->
                            tp.textPageGetBoundedText(RectF(pr.left * pageW, pageH - pr.top * pageH, pr.right * pageW, pageH - pr.bottom * pageH), 4000)
                        } }
                    }
                    a.pdf.execute(fut)
                    fut.get(3, java.util.concurrent.TimeUnit.SECONDS) ?: ""
                }.getOrDefault("").replace(Regex("\\s+"), " ").trim()
            }
        }
        // A picture of the passage, with its band and marks, only where its words can't stand
        // in for it: an equation (shown as itself, see the highlight card) or a mark with no
        // text under it. Words, from the text layer or the laptop's OCR, are shown as text.
        var picture: Bitmap? = null
        var imgPath = ""
        if (text.isBlank() || h?.isEquation == true) viewRect?.let { r ->
            r.intersect(0f, 0f, iv.width.toFloat(), iv.height.toFloat())
            val ri = android.graphics.Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())
            if (ri.width() > 4 && ri.height() > 4) {
                val full = Bitmap.createBitmap(iv.width, iv.height, Bitmap.Config.ARGB_8888)
                iv.draw(Canvas(full))
                val pic = Bitmap.createBitmap(full, ri.left, ri.top, ri.width(), ri.height())
                picture = pic
                imgPath = "${Study.inkDir(entry)}/$id-passage.png"
                val out = ByteArrayOutputStream()
                pic.compress(Bitmap.CompressFormat.PNG, 100, out)
                runCatching { tree.write(imgPath, out.toByteArray()) }.onFailure { imgPath = "" }
            }
        }
        markFrom = System.currentTimeMillis()
        val ctx = PenPadScreen.Context(text, picture, if (kind == "question") "Ask why or how, not only what." else
            "In your own words: what it says, or what you think of it.")
        val mode = if (kind == "question") PenPadScreen.Mode.QUESTION else PenPadScreen.Mode.NOTE
        val r0 = rect
        val t0 = text
        val img0 = imgPath
        val hid = h?.id ?: ""
        a.push(PenPadScreen(a, mode, "p. ${i + 1}", ctx) { res ->
            val body = Capture.store(a, Study.inkDir(entry) + "/$id", res) ?: return@PenPadScreen false
            val item = Item(id, kind, i, r0, t0, img0, Study.now(), body,
                status = if (kind == "question") "open" else "note", highlight = hid)
            val fresh = Study.load(tree, entry)          // answers given elsewhere stay
            fresh.items.add(item)
            keepState(fresh)
            Study.save(tree, fresh)
            src.items.add(item)
            if (kind == "question") asked.add(id)
            true
        })
    }

    override fun back(): Boolean {
        if (frame?.findViewWithTag<View>("prompt") != null) { closePrompt(); return true }
        if (frame?.findViewWithTag<View>("peek") != null) { closePeek(); return true }
        if (panelFor != null) { closePanel(); return true }
        if (hasSelection) { clearSelection(); return true }
        if (returns.isNotEmpty()) { goBack(); return true }
        saveInk()
        persist()
        val open = if (asked.isEmpty()) emptyList() else Study.load(tree, entry).items.filter { it.id in asked && it.isOpen }
        if (open.isNotEmpty()) {
            asked.clear()
            a.replace(QuestionsScreen(a, only = open.map { it.id }.toSet(),
                note = "You asked ${plural(open.size, "question")} while reading. " +
                    "Answer ${if (open.size == 1) "it" else "them"} now, in your own words, or come back later."))
            return true
        }
        return false
    }

    private fun persist() {
        if (count == 0) return
        runCatching {
            val fresh = Study.load(tree, entry)          // items may have been answered on another screen
            keepState(fresh)
            Study.save(tree, fresh)
            Study.setLast(tree, entry.slug)
        }
    }

    override fun pause() {
        a.main.removeCallbacks(longPress)
        a.pen.detach()
        saveInk()
        persist()
    }

    override fun close() {
        val d = doc
        val f = fd
        doc = null
        a.bg { runCatching { d?.close() }; runCatching { f?.close() } }
    }
}
