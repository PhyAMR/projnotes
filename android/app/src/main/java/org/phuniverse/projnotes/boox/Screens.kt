package org.phuniverse.projnotes.boox

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Load an image from the notes folder, scaled down to at most [maxW] pixels wide. Decoded
 * without alpha (the pictures are ink or the page, on white): half the memory, which counts
 * for a pen page many screens long.
 */
fun loadBitmap(tree: Tree, path: String, maxW: Int): Bitmap? {
    val bytes = tree.readBytes(path) ?: return null
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
    var sample = 1
    while (o.outWidth / (sample * 2) >= maxW) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.RGB_565
    })
}

/**
 * A picture cut into strips at most [maxH] pixels tall. Each cut is made at the emptiest
 * row in the strip's lowest third, so a line of handwriting is rarely cut through. A
 * picture no taller than [maxH] comes back whole.
 */
fun strips(bmp: Bitmap, maxH: Int): List<Bitmap> {
    if (bmp.height <= maxH || maxH < 9) return listOf(bmp)
    val out = ArrayList<Bitmap>()
    val row = IntArray(bmp.width)
    var y = 0
    while (y < bmp.height) {
        var end = minOf(y + maxH, bmp.height)
        if (end < bmp.height) end = emptiest(bmp, end - maxH / 3, end, row)
        out.add(Bitmap.createBitmap(bmp, 0, y, bmp.width, end - y))
        y = end
    }
    return out
}

/** The row in [from, to) with the fewest dark pixels; the lowest such row, to keep strips long. */
private fun emptiest(bmp: Bitmap, from: Int, to: Int, row: IntArray): Int {
    var best = to
    var least = Int.MAX_VALUE
    for (y in to - 1 downTo from) {
        bmp.getPixels(row, 0, bmp.width, 0, y, bmp.width, 1)
        val dark = row.count { (it shr 8 and 0xff) < 160 }         // the green channel stands for lightness
        if (dark < least) { least = dark; best = y; if (dark == 0) break }
    }
    return best
}

fun plural(n: Int, word: String) = "$n $word" + if (n == 1) "" else "s"

/** The first line of what was written, or what kind of writing it is. */
fun gist(c: Content?, what: String): String =
    c?.text?.lines()?.firstOrNull { it.isNotBlank() }?.trim()
        ?: if (c?.ink?.isNotBlank() == true) "Handwritten $what" else what.replaceFirstChar { it.uppercase() }

/** A small vertical space. */
fun space(a: MainActivity, h: Float): View = View(a).apply { layoutParams = LinearLayout.LayoutParams(1, Ui.dp(a, h)) }

/** The first screen when no notes folder has been chosen yet. */
class PickScreen(a: MainActivity) : Screen(a) {
    override fun view(): View = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        val p = Ui.dp(a, 28f)
        setPadding(p, p * 2, p, p)
        addView(Ui.label(a, "Notes · Boox"))
        addView(Ui.text(a, "Choose the notes folder", 30f, Type.serifBold).apply { setPadding(0, Ui.dp(a, 6f), 0, Ui.dp(a, 10f)) })
        addView(Ui.text(a, "The folder Syncthing keeps in step with ~/notes on the laptop (Internal storage › notes). " +
            "The Boox gets only its PDFs there; the app writes its notes next to them, in _boox and in inbox/phone.", 19f))
        addView(space(a, 24f))
        addView(Ui.btn(a, "Choose the folder", primary = true) { a.pickFolder() })
    }
}

/**
 * A page made of a [Doc]: Norg rendered, or a generated list. Paged, with a small pager at
 * the bottom; the page is kept when the screen is shown again. A tab screen ([tabKey]) has
 * no back arrow and shows the tab bar.
 */
abstract class DocScreen(a: MainActivity) : Screen(a) {
    abstract val title: String
    open val kicker: String? = null
    open val tabKey: String? = null
    open fun actions(): List<View> = emptyList()
    abstract fun build(doc: Doc)
    open fun link(target: String) = openLink(a, target, null)
    protected var pv: PageView? = null
    protected var doc: Doc? = null
    private var page = 0

    fun docWidth() = a.resources.displayMetrics.widthPixels - Ui.dp(a, 44f)

    override fun view(): View {
        val pv = PageView(a, a.base)
        this.pv = pv
        val (pager, label) = Ui.pager(a, { pv.prev() }, { pv.next() })
        pv.onPage = { p, n -> page = p; label.text = "${p + 1} / $n" }
        pv.onLink = { link(it) }
        pv.onTurn = { a.pen.fullRefresh(pv) }
        val d = Doc(a.base, docWidth(), a.resources)
        build(d)
        doc = d
        pv.setText(d.sb, page)
        val key = tabKey
        val top = Ui.topBar(a, title, kicker, if (key == null) ({ a.onBackPressed() }) else null, *actions().toTypedArray())
        return if (key != null) Ui.screen(a, top, pv, pager, Ui.tabBar(a, key)) else Ui.screen(a, top, pv, pager)
    }

    /** Open at a heading of this document. */
    fun goToHeading(name: String) {
        val off = doc?.headings?.firstOrNull { it.first.equals(name.trim(), ignoreCase = true) }?.second ?: return
        pv?.showOffset(off)
    }

    override fun key(code: Int): Boolean {
        if (MainActivity.isNext(code)) pv?.next() else pv?.prev()
        return true
    }
}

/**
 * Follow a link. The Boox has only its PDFs: `pdf:` opens one in the reader, `* heading`
 * moves within the page; notes and other files are on the laptop.
 */
fun openLink(a: MainActivity, target: String, @Suppress("UNUSED_PARAMETER") from: String?, here: DocScreen? = null) {
    val tree = a.tree ?: return
    when {
        target.startsWith("pdf:") -> Shelf.load(tree).firstOrNull { it.slug == target.removePrefix("pdf:") }
            ?.let { openSource(a, it) }
        target.startsWith("*") || target.startsWith("#") -> here?.goToHeading(target.trimStart('*', '#', ' '))
        target.startsWith("http") -> a.toast("Web link (this app has no network): $target")
        target.startsWith("note:") || target.startsWith(":") || target.startsWith("/") ->
            a.toast("On the laptop: ${target.removePrefix("note:").trim(':', '/', ' ')}")
        else -> a.toast(target)
    }
}

/** Open a source in the reader, unless its PDF has left the shelf or hasn't synced yet. */
fun openSource(a: MainActivity, e: ShelfEntry, page: Int = -1) {
    val tree = a.tree ?: return
    when {
        !e.onShelf -> a.toast("No longer on the shelf: its questions stay, but the PDF is gone from the Boox")
        !tree.exists(e.shelf) -> a.toast("Not synced yet: ${e.shelf}")
        else -> a.push(PdfScreen(a, e, page))
    }
}

/** Where a question comes from, for lists: the source, the page, and whether the PDF is still here. */
fun whereFrom(s: Source, q: Item): String = "${s.entry.title} · " +
    (if (q.origin == "before") "before reading" else "p. ${q.page + 1}") +
    (if (q.origin == "laptop") " · from the laptop" else "") + if (s.entry.onShelf) "" else " · not on the shelf"

/** What to do now: review, unanswered questions, where you stopped. */
class TodayScreen(a: MainActivity) : Screen(a) {
    override fun view(): View {
        val sources = Study.all(tree)
        val review = Review(tree)
        val due = review.due(sources)
        val open = sources.flatMap { s -> s.open.map { s to it } }.sortedBy { it.second.created }
        // where you stopped: only a source still on the shelf; when state.json names one that
        // left, the shelved source written to last
        val last = Study.lastSource(tree).let { slug -> sources.firstOrNull { it.slug == slug && it.entry.onShelf } }
            ?: sources.filter { it.entry.onShelf && it.visited.isNotEmpty() }.maxByOrNull { tree.modified(Study.dataPath(it.entry)) }
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }

        val next = review.nextDue(sources)
        col.addView(Ui.hero(a, "Review",
            if (due.isEmpty()) "Nothing due" else "Your questions",
            if (due.isNotEmpty()) "about ${(due.size * 3 + 1) / 2} min: recall, then check"
            else next?.let { "next on $it" } ?: "answer a question to start",
            due.size.toString(), "due",
            if (due.isEmpty()) null else ({ a.tab("review") })))

        if (last != null) {
            col.addView(Ui.h2row(a, "Continue"))
            col.addView(Ui.row(a, last.entry.title, null,
                "p. ${last.lastPage + 1}" + (if (last.pages > 0) " of ${last.pages}" else "") +
                    " · ${plural(last.highlights.size, "highlight")} · ${plural(last.questions.size, "question")}") {
                openSource(a, last.entry)
            })
        }

        col.addView(Ui.h2row(a, "Unanswered", if (open.isEmpty()) "none" else "${open.size} open"))
        if (open.isEmpty()) col.addView(Ui.text(a, "Every question you asked has an answer.", 17f, Type.serifItalic)
            .apply { setPadding(0, Ui.dp(a, 10f), 0, 0) })
        for ((s, q) in open.take(2)) col.addView(Ui.row(a, gist(q.body, "question"), null, whereFrom(s, q)) {
            answer(a, s.entry, q)
        })
        if (open.size > 2) col.addView(Ui.row(a, "All ${open.size} questions", null, null) { a.push(QuestionsScreen(a)) })

        val (wrong, recalled) = review.calibration()
        if (recalled >= 5) col.addView(Ui.text(a, "Your grading, last four weeks: of $recalled times you marked a question " +
            "recalled, you missed it $wrong time${if (wrong == 1) "" else "s"} the next time (${100 * wrong / recalled} %).",
            16f, Type.serifItalic).apply { setPadding(0, Ui.dp(a, 16f), 0, 0) })

        val day = LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH))
        val scroll = ScrollView(a).apply { addView(Ui.padded(a, col)); a.pen.watchScroll(this) }
        return Ui.screen(a, Ui.topBar(a, "Today", day, null, Ui.icon(a, R.drawable.ic_folder, "Notes folder") { a.pickFolder() }),
            scroll, Ui.tabBar(a, "today"))
    }
}

/** The sources on the shelf, by community, with where you are in each. */
class ShelfScreen(a: MainActivity) : DocScreen(a) {
    override val title = "Shelf"
    override val kicker = "Sources on the Boox"
    override val tabKey = "shelf"

    override fun build(doc: Doc) {
        val sources = Study.all(tree)
        val review = Review(tree)
        if (sources.isEmpty()) {
            doc.italic("The shelf is empty. On the laptop, put a PDF on it with")
            doc.code("notes-shelf add path/to/file.pdf")
            doc.italic("and it arrives here with the next sync.")
            return
        }
        val dueIds = review.due(sources).map { it.second.id }.toSet()
        // by project, under the title the laptop gives it ("PMLS: Physical Models of Living Systems")
        for ((group, list) in sources.filter { it.entry.onShelf }.groupBy { it.entry.group }) {
            doc.label(group)
            for (s in list) {
                val bits = mutableListOf("p. ${s.lastPage + 1}" + if (s.pages > 0) " of ${s.pages}" else "")
                if (s.highlights.isNotEmpty()) bits.add(plural(s.highlights.size, "highlight"))
                if (s.open.isNotEmpty()) bits.add("${s.open.size} open")
                val d = s.questions.count { it.id in dueIds }
                if (d > 0) bits.add("$d due")
                if (s.visited.isEmpty()) bits.add("not started")
                doc.row(s.entry.title, bits.joinToString(" · "), "pdf:${s.slug}")
            }
            doc.gap(0.8f)
        }
        // sources whose PDF left the shelf: their sheet and questions stay
        val gone = sources.filter { !it.entry.onShelf && (it.items.isNotEmpty() || it.highlights.isNotEmpty()) }
        if (gone.isNotEmpty()) {
            doc.label("No longer on the shelf")
            for (s in gone) doc.row(s.entry.title, "${s.entry.group} · ${plural(s.questions.size, "question")}" +
                (if (s.open.isNotEmpty()) ", ${s.open.size} open" else "") + " · its sheet", "sheet:${s.slug}")
        }
    }

    override fun link(target: String) {
        if (!target.startsWith("sheet:")) return super.link(target)
        Study.all(tree).firstOrNull { it.slug == target.removePrefix("sheet:") }?.let { a.push(SheetScreen(a, it.entry)) }
    }
}

/** The PDF's table of contents. */
class ContentsScreen(a: MainActivity, override val title: String, private val toc: List<Toc>, private val go: (Int) -> Unit) : DocScreen(a) {
    data class Toc(val title: String, val page: Int, val depth: Int)
    override val kicker = "Contents"

    override fun build(doc: Doc) {
        if (toc.isEmpty()) doc.italic("This PDF has no table of contents.")
        // one line per entry, page number at the right; a hairline between top-level parts
        for ((i, t) in toc.withIndex()) {
            if (t.depth == 0 && i > 0) doc.hairline()
            doc.entry(t.title, "${t.page + 1}", "toc:$i", depth = t.depth, strong = t.depth == 0)
        }
    }

    override fun link(target: String) {
        val i = target.removePrefix("toc:").toIntOrNull() ?: return
        a.pop()
        go(toc[i].page)
    }
}
