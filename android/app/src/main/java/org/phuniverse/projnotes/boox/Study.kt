package org.phuniverse.projnotes.boox

import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale
import java.util.TreeSet
import kotlin.random.Random

/**
 * One source: a line of `_boox/shelf.tsv` (written by `notes-shelf` on the laptop), or, when
 * its PDF has left the shelf, what its data file remembers ([onShelf] false: its questions
 * still come up for review, only the PDF can't be opened). [shelf] is the PDF's path,
 * `<project>/boox/<slug>.pdf`; [label] the project's title ("PMLS: Physical Models of
 * Living Systems"), since the project pages stay on the laptop.
 */
data class ShelfEntry(val shelf: String, val original: String, val community: String, val card: String,
                      val title: String, val added: String, val onShelf: Boolean = true, val label: String = "") {
    /** The id of its sheet: the shelf file name without `.pdf`. */
    val slug get() = Tree.name(shelf).removeSuffix(".pdf")
    /** The folder its PDF, data, sheet and ink share: `<project>/boox`. */
    val box get() = Tree.parent(shelf)
    /** How the shelf names its project. */
    val group get() = label.ifBlank { community }
}

object Shelf {
    const val TSV = "_boox/shelf.tsv"

    fun load(tree: Tree): List<ShelfEntry> = (tree.readText(TSV) ?: "").lines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { (it.split('\t') + List(7) { "" }).let { f -> ShelfEntry(f[0], f[1], f[2], f[3], f[4], f[5], label = f[6]) } }
}

/** What you wrote: typed text, or a pen page saved as a PNG (path from the notes folder). */
data class Content(val text: String = "", val ink: String = "",
                   /** How the text came: "recognized" (the Boox read it from your handwriting, even if you
                    *  corrected it after) or "typed"; missing means typed (data from before 2026-12-08). */
                   val how: String = "") {
    val isEmpty get() = text.isBlank() && ink.isBlank()
    val recognized get() = how == RECOGNIZED
    fun json(): JSONObject = JSONObject().put("text", text).put("ink", ink)
        .apply { if (text.isNotBlank()) put("how", how.ifBlank { TYPED }) }

    companion object {
        const val RECOGNIZED = "recognized"
        const val TYPED = "typed"
        fun of(o: JSONObject?) = if (o == null) null else Content(o.optString("text"), o.optString("ink"), o.optString("how"))
    }
}

/**
 * A note or a question written on a page. It keeps the page, the marked passage (its
 * rectangle on the page from 0 to 1, its text when the PDF has a text layer, and a
 * picture of it) and, for a question, your answer and its state.
 */
class Item(
    val id: String,
    val kind: String,                 // note | question
    val page: Int,                    // 0-based
    val rect: RectF?,
    val passage: String,
    var passageImg: String,          // a picture of the passage: kept only where its words can't stand in (Study.tidy)
    val created: String,
    var body: Content,
    var answer: Content? = null,
    var answered: String = "",
    var status: String = "",         // question: open | answered | nothere
    val highlight: String = "",      // the highlight it was written on, if any
    val origin: String = "",         // "before": asked on the Before page
) {
    val isQuestion get() = kind == "question"
    val isOpen get() = isQuestion && status == "open"

    fun json(): JSONObject = JSONObject().put("id", id).put("kind", kind).put("page", page)
        .put("rect", rect?.let { JSONArray(listOf(it.left, it.top, it.right, it.bottom)) })
        .put("passage", passage).put("passageImg", passageImg).put("created", created)
        .put("body", body.json()).put("answer", answer?.json()).put("answered", answered).put("status", status)
        .put("highlight", highlight).put("origin", origin)

    companion object {
        fun of(o: JSONObject): Item {
            val r = o.optJSONArray("rect")
            return Item(o.getString("id"), o.getString("kind"), o.getInt("page"),
                r?.let { RectF(it.getDouble(0).toFloat(), it.getDouble(1).toFloat(), it.getDouble(2).toFloat(), it.getDouble(3).toFloat()) },
                o.optString("passage"), o.optString("passageImg"), o.optString("created"),
                Content.of(o.optJSONObject("body")) ?: Content(), Content.of(o.optJSONObject("answer")),
                o.optString("answered"), o.optString("status"), o.optString("highlight"), o.optString("origin"))
        }
    }
}

/**
 * A highlight: words underlined with the pen, snapped to the PDF's text. One rectangle per
 * line (page fractions, top-left origin), the words, and when. [origin] "laptop" marks one
 * the laptop sent with its questions (`_boox/laptop.json`); it looks and works like your own.
 */
class Highlight(val id: String, val page: Int, val rects: MutableList<RectF>, var text: String, val created: Long,
                /** A whole equation from the layout: its block number on the page, its LaTeX and number. */
                val block: Int = -1, val latex: String = "", val number: String = "", val origin: String = "") {
    val isEquation get() = block >= 0 && latex.isNotBlank()

    fun bounds(): RectF = RectF(rects[0]).also { r -> rects.forEach { r.union(it) } }

    fun contains(x: Float, y: Float, slack: Float): Boolean =
        rects.any { RectF(it).apply { inset(-slack, -slack) }.contains(x, y) }

    fun json(): JSONObject = JSONObject().put("id", id).put("page", page).put("text", text).put("created", created)
        .put("rects", JSONArray(rects.map { JSONArray(listOf(it.left, it.top, it.right, it.bottom)) }))
        .apply { if (block >= 0) put("block", block).put("latex", latex).put("number", number) }
        .apply { if (origin.isNotBlank()) put("origin", origin) }

    companion object {
        fun of(o: JSONObject): Highlight {
            val a = o.getJSONArray("rects")
            val rects = (0 until a.length()).map { i -> a.getJSONArray(i).let {
                RectF(it.getDouble(0).toFloat(), it.getDouble(1).toFloat(), it.getDouble(2).toFloat(), it.getDouble(3).toFloat()) } }
            return Highlight(o.getString("id"), o.getInt("page"), rects.toMutableList(), o.optString("text"), o.optLong("created"),
                o.optInt("block", -1), o.optString("latex"), o.optString("number"), o.optString("origin"))
        }
    }
}

/**
 * The Before or After page of a source: what you wrote under each prompt, and when.
 * Before: kind, gist, order (Adler's structural notes). After: outline (from memory),
 * claim, method, unclear (the reading card's prompt).
 */
class Reflection(val parts: LinkedHashMap<String, Content>, val written: String) {
    fun json(): JSONObject = JSONObject().put("written", written)
        .put("parts", JSONObject().apply { parts.forEach { (k, v) -> put(k, v.json()) } })

    companion object {
        val BEFORE = linkedMapOf(
            "kind" to "What kind of text",
            "gist" to "What it is about, in one sentence",
            "order" to "How it is ordered: its main parts")
        val AFTER = linkedMapOf(
            "outline" to "The whole, from memory: its parts in order",
            "claim" to "The claim",
            "method" to "The method",
            "unclear" to "What I don't get")

        fun of(o: JSONObject?): Reflection? {
            if (o == null) return null
            val p = o.optJSONObject("parts") ?: return null
            val parts = LinkedHashMap<String, Content>()
            for (k in p.keys()) Content.of(p.optJSONObject(k))?.let { parts[k] = it }
            return Reflection(parts, o.optString("written"))
        }
    }
}

/** A shelved source and everything written on it. */
class Source(val entry: ShelfEntry) {
    val slug get() = entry.slug
    val items = ArrayList<Item>()
    val highlights = ArrayList<Highlight>()
    var lastPage = 0
    var pages = 0
    val visited = TreeSet<Int>()
    var before: Reflection? = null
    var after: Reflection? = null
    var beforeSkipped = false
    /** The PDF's own contents (title, page, depth), kept for the After check. */
    var toc: List<Triple<String, Int, Int>> = emptyList()
    /** What was taken in from `_boox/laptop.json`: "q:<id>" per question, "<id>@<date>" per answer. */
    val laptopTaken = LinkedHashSet<String>()

    val open get() = items.filter { it.isOpen }
    val questions get() = items.filter { it.isQuestion }
    val notes get() = items.filter { !it.isQuestion }

    /** What was written on a highlight (or, for older items, on the same lines of its page). */
    fun on(h: Highlight): List<Item> = items.filter { it.highlight == h.id ||
        (it.highlight.isEmpty() && it.page == h.page && it.rect != null && RectF.intersects(it.rect, h.bounds())) }
}

object Study {
    const val DIR = "_boox"
    /** A source's data (JSON, for the app), next to its PDF; synced to the laptop. */
    fun dataPath(e: ShelfEntry) = "${e.box}/${e.slug}.json"
    /** A source's sheet (Norg, text only), next to its PDF; synced to the laptop. */
    fun sheetPath(e: ShelfEntry) = "${e.box}/${e.slug}.norg"
    /**
     * A source's handwriting (strokes per page, pen pages, passage pictures):
     * `_ink/<project>/<slug>`. `_ink` is a Syncthing folder of its own, sent one way to a
     * backup on the laptop outside `~/notes`; the notes folder ignores it on both sides.
     */
    fun inkDir(e: ShelfEntry) = "$INK/${e.community.ifBlank { Tree.parent(e.box) }}/${e.slug}"
    const val INK = "_ink"
    const val REVIEW = "$DIR/review.tsv"
    const val STATE = "$DIR/state.json"

    fun today(): String = LocalDate.now().toString()
    fun now(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.ROOT).format(Date())
    fun stamp(): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
    fun newId(): String = stamp() + "-" + (1..3).map { "abcdefghjkmnpqrstuvwxyz"[Random.nextInt(23)] }.joinToString("")

    fun load(tree: Tree, e: ShelfEntry): Source {
        val o = tree.readText(dataPath(e))?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return Source(e)
        return fromJson(e, o)
    }

    /** A source from its data file's JSON. */
    fun fromJson(e: ShelfEntry, o: JSONObject): Source {
        val s = Source(e)
        s.lastPage = o.optInt("lastPage")
        s.pages = o.optInt("pages")
        o.optJSONArray("visited")?.let { a -> for (i in 0 until a.length()) s.visited.add(a.getInt(i)) }
        o.optJSONArray("items")?.let { a -> for (i in 0 until a.length()) runCatching { s.items.add(Item.of(a.getJSONObject(i))) } }
        o.optJSONArray("highlights")?.let { a -> for (i in 0 until a.length()) runCatching { s.highlights.add(Highlight.of(a.getJSONObject(i))) } }
        s.before = Reflection.of(o.optJSONObject("before"))
        s.after = Reflection.of(o.optJSONObject("after"))
        s.beforeSkipped = o.optBoolean("beforeSkipped")
        o.optJSONArray("laptopTaken")?.let { a -> for (i in 0 until a.length()) s.laptopTaken.add(a.optString(i)) }
        o.optJSONArray("toc")?.let { a -> s.toc = (0 until a.length()).mapNotNull { i ->
            a.optJSONArray(i)?.let { Triple(it.optString(0), it.optInt(1), it.optInt(2)) } } }
        return s
    }

    /**
     * Every source with something written on it or on the shelf: the shelf's, then those
     * whose PDF has left the shelf but whose data is still in a project's `boox/` folder.
     */
    fun all(tree: Tree): List<Source> {
        val shelf = Shelf.load(tree)
        val on = shelf.map { dataPath(it) }.toSet()
        val gone = boxes(tree).flatMap { box ->
            // a source's data: <slug>.json, not the laptop's <slug>.layout.json
            tree.list(box).filter { it.name.endsWith(".json") && !it.name.endsWith(".layout.json") &&
                !it.name.endsWith(".ink.json") && "$box/${it.name}" !in on }
                .mapNotNull { offShelf(tree, box, it.name.removeSuffix(".json")) }
        }
        return (shelf + gone).map { load(tree, it) }
    }

    private var boxCache: Pair<Long, List<String>>? = null

    /** The projects' `boox/` folders (a minute's cache: listing every project folder is slow). */
    private fun boxes(tree: Tree): List<String> {
        boxCache?.let { (t, b) -> if (System.currentTimeMillis() - t < 60_000) return b }
        val b = tree.list("").filter { it.isDir && !it.name.startsWith("_") }
            .mapNotNull { d -> "${d.name}/boox".takeIf { tree.isDir(it) } }
        boxCache = System.currentTimeMillis() to b
        return b
    }

    /** A source no longer on the shelf, rebuilt from what its data file remembers. */
    private fun offShelf(tree: Tree, box: String, slug: String): ShelfEntry? {
        val o = tree.readText("$box/$slug.json")?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        if (!o.has("items") && !o.has("source")) return null          // not a source's data
        return ShelfEntry("$box/$slug.pdf", o.optString("original"), o.optString("community").ifBlank { Tree.parent(box) },
            o.optString("card"), o.optString("title").ifBlank { slug }, "", onShelf = false, label = o.optString("label"))
    }

    /**
     * Once, from the earlier layouts. First: each source's data, sheet and ink move from
     * `_boox/data`, `_boox/sources` and `_boox/ink` next to its PDF (the ink to `_ink`).
     * Then: ink that sat next to the PDFs for a while (`<project>/boox/ink/<slug>`) moves to
     * `_ink` too. The picture paths in the data are rewritten, the emptied folders go.
     * Pictures are copied first and the old ones deleted only once the data points at the
     * copies. Returns how many sources moved.
     */
    fun migrate(tree: Tree): Int {
        val shelf = Shelf.load(tree).associateBy { it.slug }
        var moved = 0
        for (f in tree.list("$DIR/data").filter { it.name.endsWith(".json") }) {
            val slug = f.name.removeSuffix(".json")
            val o = tree.readText(f.path)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: continue
            val com = o.optString("community").ifBlank { shelf[slug]?.community.orEmpty() }
            if (com.isBlank()) { android.util.Log.w("BooxMigrate", "no project for $slug: left in place"); continue }
            val box = "$com/boox"
            val e = shelf[slug] ?: ShelfEntry("$box/$slug.pdf", o.optString("original"), com, o.optString("card"),
                o.optString("title").ifBlank { slug }, "", onShelf = false, label = o.optString("label"))
            val to = inkDir(e) + "/"
            val copied = copyFiles(tree, "$DIR/ink/$slug", to)
            val fixed = rewrite(o, "$DIR/ink/$slug/", to) as JSONObject
            fixed.put("shelf", e.shelf).put("community", com).put("label", e.label)
            tree.writeText(dataPath(e), fixed.toString(1))
            tree.delete(f.path)
            tree.delete("$DIR/sources/$slug.norg")
            save(tree, load(tree, e))                 // its sheet, rewritten in the new place (text only)
            copied.forEach { tree.delete(it) }
            removeIfEmpty(tree, "$DIR/ink/$slug")
            moved++
        }
        for (d in listOf("$DIR/ink", "$DIR/data", "$DIR/sources")) removeIfEmpty(tree, d)
        boxCache = null
        for (box in boxes(tree)) {
            val inkRoot = "$box/ink"
            if (!tree.isDir(inkRoot)) continue
            val com = Tree.parent(box)
            for (d in tree.list(inkRoot).filter { it.isDir }) {
                val to = "$INK/$com/${d.name}/"
                val copied = copyFiles(tree, d.path, to)
                val data = "$box/${d.name}.json"
                tree.readText(data)?.let { runCatching { JSONObject(it) }.getOrNull() }?.let { o ->
                    tree.writeText(data, (rewrite(o, "${d.path}/", to) as JSONObject).toString(1))
                }
                copied.forEach { tree.delete(it) }
                removeIfEmpty(tree, d.path)
                moved++
            }
            removeIfEmpty(tree, inkRoot)
        }
        boxCache = null
        return moved
    }

    /** Copy the files of [from] into [to] (a folder path ending in "/"); returns the copied originals. */
    private fun copyFiles(tree: Tree, from: String, to: String): List<String> =
        tree.list(from).filter { !it.isDir }.mapNotNull { f ->
            tree.readBytes(f.path)?.let { b -> tree.write(to + f.name, b); f.path }
        }

    private fun removeIfEmpty(tree: Tree, dir: String) {
        if (tree.isDir(dir) && tree.list(dir).isEmpty()) tree.delete(dir)
    }

    /** A copy of a JSON value with every string starting [from] starting [to] instead. */
    private fun rewrite(v: Any?, from: String, to: String): Any? = when (v) {
        is JSONObject -> JSONObject().also { o -> v.keys().forEach { k -> o.put(k, rewrite(v.get(k), from, to)) } }
        is JSONArray -> JSONArray().also { a -> for (i in 0 until v.length()) a.put(rewrite(v.get(i), from, to)) }
        is String -> if (v.startsWith(from)) to + v.removePrefix(from) else v
        else -> v
    }

    /**
     * Pictures that text has replaced (2026-12-10), once. A passage's picture goes when the
     * passage has its words (the text layer, or the laptop's OCR on a scan) and isn't an
     * equation, which shows as itself; the ink of a question goes when the question has
     * its text (questions are text only since 2026-12-07; older ones kept both). The
     * deleted pictures stay in the laptop's backup trash (`~/.local/share/boox-ink/.stversions`).
     * Returns how many went.
     */
    fun tidy(tree: Tree): Int {
        var n = 0
        for (old in all(tree)) {
            if (old.items.none { tidy(it, old).isNotEmpty() }) continue
            val s = load(tree, old.entry)            // read again just before writing: answers given meanwhile stay
            val gone = s.items.flatMap { tidy(it, s, apply = true) }
            if (gone.isEmpty()) continue
            save(tree, s)
            gone.forEach { p -> if (tree.exists(p)) runCatching { tree.delete(p) } }
            n += gone.count { !it.endsWith(".strokes.json") }
        }
        return n
    }

    /** The pictures of [it] that its text stands for; with [apply], taken off the item. */
    private fun tidy(it: Item, s: Source, apply: Boolean = false): List<String> {
        val gone = ArrayList<String>()
        if (it.passageImg.isNotBlank() && it.passage.isNotBlank() &&
            s.highlights.none { h -> h.id == it.highlight && h.isEquation }) {
            gone.add(it.passageImg)
            if (apply) it.passageImg = ""
        }
        if (it.isQuestion && it.body.text.isNotBlank() && it.body.ink.isNotBlank()) {
            gone.add(it.body.ink)
            gone.add(strokesPath(it.body.ink))
            if (apply) it.body = it.body.copy(ink = "")
        }
        return gone
    }

    /** The strokes kept beside a pen page's picture (`<name>.strokes.json`), to change it later. */
    fun strokesPath(ink: String) = ink.removeSuffix(".png") + ".strokes.json"

    /** Delete a pen page: its picture, and its strokes if they were kept. */
    fun dropInk(tree: Tree, ink: String) {
        runCatching { tree.delete(ink) }
        val s = strokesPath(ink)
        if (tree.exists(s)) runCatching { tree.delete(s) }
    }

    /** Delete a note or question, and the pictures that were only its own. */
    fun deleteItem(tree: Tree, e: ShelfEntry, id: String): Boolean {
        val s = load(tree, e)
        val it = s.items.firstOrNull { i -> i.id == id } ?: return false
        s.items.remove(it)
        save(tree, s)
        listOfNotNull(it.body.ink, it.answer?.ink).filter { p -> p.isNotBlank() }.forEach { p -> dropInk(tree, p) }
        if (it.passageImg.isNotBlank()) runCatching { tree.delete(it.passageImg) }
        return true
    }

    /** Save a source: its data (JSON, for the app) and its sheet (Norg, for you and the laptop). */
    fun save(tree: Tree, s: Source) {
        tree.writeText(dataPath(s.entry), dataJson(s).toString(1))
        tree.writeText(sheetPath(s.entry), sheet(s, Layout.load(tree, s.entry)))
    }

    /** A source's data file, as JSON. */
    fun dataJson(s: Source): JSONObject {
        return JSONObject().put("source", s.slug).put("title", s.entry.title).put("shelf", s.entry.shelf)
            .put("original", s.entry.original).put("community", s.entry.community).put("card", s.entry.card)
            .put("label", s.entry.label)
            .put("lastPage", s.lastPage).put("pages", s.pages).put("visited", JSONArray(s.visited.toList()))
            .put("items", JSONArray(s.items.map { it.json() }))
            .put("highlights", JSONArray(s.highlights.map { it.json() }))
            .put("before", s.before?.json()).put("after", s.after?.json()).put("beforeSkipped", s.beforeSkipped)
            .put("toc", JSONArray(s.toc.map { JSONArray(listOf(it.first, it.second, it.third)) }))
            .apply { if (s.laptopTaken.isNotEmpty()) put("laptopTaken", JSONArray(s.laptopTaken.toList())) }
    }

    /**
     * Sheets written before their PDF's layout arrived (or before it changed) are written
     * again, so older marks get their block links too. Only sources with data.
     */
    fun refreshSheets(tree: Tree): Int {
        var n = 0
        for (e in Shelf.load(tree)) {
            val lm = tree.modified(Layout.path(e))
            if (lm == 0L || !tree.exists(dataPath(e)) || lm <= tree.modified(sheetPath(e))) continue
            runCatching { tree.writeText(sheetPath(e), sheet(load(tree, e), Layout.load(tree, e))) }
                .onSuccess { n++ }.onFailure { android.util.Log.w("BooxSheet", "could not rewrite ${e.slug}", it) }
        }
        return n
    }

    /** Handwriting stays on the Boox: the sheet says where it is instead of showing it. */
    private const val HANDWRITTEN = "(handwritten, on the Boox)"

    /** The sheet: notes and questions in page order, as Norg the laptop can search and open. */
    fun sheet(s: Source, layout: Layout? = null): String {
        val b = StringBuilder()
        val created = s.items.minOfOrNull { it.created }?.take(10) ?: today()
        b.append("@document.meta\ntitle: ").append(s.entry.title).append(" (sheet)\ntype: reading-notes\nauthor: me\n")
            .append("community: ").append(s.entry.community).append("\nsource: ").append(s.entry.original)
            .append("\nreading: ").append(s.entry.card).append("\nwritten-on: boox\ncreated: ").append(created)
            .append("\nupdated: ").append(today()).append("\n@end\n\n")
            .append("Written by the Boox app from what you write while reading. The Boox owns this file:\n")
            .append("edits made here are overwritten. Handwriting stays on the Boox; this sheet has the text.\n\n")
        fun content(c: Content, ind: String) {
            if (c.text.isNotBlank()) styled(c).forEach { b.append(ind).append(it).append('\n') }
            else if (c.ink.isNotBlank()) b.append(ind).append(HANDWRITTEN).append('\n')
        }
        fun passage(it: Item, ind: String) {
            if (it.passage.isNotBlank()) b.append(ind).append("> ").append(it.passage.replace('\n', ' ').trim()).append('\n')
            else if (it.passageImg.isNotBlank()) b.append(ind).append("(a passage marked on the page; its picture is on the Boox)\n")
        }
        fun reflection(title: String, r: Reflection?, prompts: Map<String, String>) {
            if (r == null) return
            b.append("* ").append(title).append(" (").append(r.written).append(")\n")
            for ((k, label) in prompts) r.parts[k]?.takeIf { !it.isEmpty }?.let { c ->
                b.append("  ** ").append(label).append('\n')
                content(c, "     ")
            }
            b.append('\n')
        }
        if (layout != null) { sheetByPassage(s, layout, b, ::content, ::reflection); return b.toString() }
        reflection("Before reading", s.before, Reflection.BEFORE)
        reflection("After reading", s.after, Reflection.AFTER)
        val hs = s.highlights.sortedWith(compareBy({ it.page }, { it.rects.firstOrNull()?.top ?: 0f }))
        if (hs.isNotEmpty()) {
            b.append("* Highlights\n")
            for (h in hs) b.append("  > ").append(h.text.replace('\n', ' ').trim()).append("\n  -- p. ").append(h.page + 1).append("\n\n")
        }
        val notes = s.notes.sortedWith(compareBy({ it.page }, { it.created }))
        if (notes.isNotEmpty()) {
            b.append("* Notes\n")
            for (n in notes) {
                b.append("  ** p. ").append(n.page + 1).append('\n')
                content(n.body, "     ")
                passage(n, "     ")
            }
            b.append('\n')
        }
        val qs = s.questions.sortedWith(compareBy({ it.page }, { it.created }))
        if (qs.isNotEmpty()) {
            b.append("* Questions\n")
            for (q in qs) {
                val lines = if (q.body.text.isBlank()) listOf(HANDWRITTEN) else styled(q.body)
                b.append("  ** ").append(lines.first()).append(if (q.origin == "before") " (before reading)\n" else " (p. ${q.page + 1})\n")
                lines.drop(1).forEach { b.append("     ").append(it).append('\n') }
                passage(q, "     ")
                when (q.status) {
                    "open" -> b.append("     - ( ) not answered yet\n")
                    "nothere" -> b.append("     - (_) the text does not answer this\n")
                    else -> { b.append("     - (x) answered ").append(q.answered).append('\n'); q.answer?.let { content(it, "       ") } }
                }
            }
        }
        return b.toString()
    }

    private fun oneLine(t: String) = t.replace(Regex("""\s+"""), " ").trim()

    /**
     * A text's lines for the sheet: recognized ones in Norg italic (`/…/`), as the laptop's
     * folio shows them, unless the text has a slash of its own; typed ones plain.
     */
    private fun styled(c: Content): List<String> {
        val lines = c.text.trim().lines().map { it.trim() }
        return if (c.recognized && c.text.none { it == '/' }) lines.map { if (it.isEmpty()) it else "/$it/" } else lines
    }

    /**
     * The sheet when the PDF has a layout: one heading per marked passage, its words (or the
     * equation's LaTeX), a link to its block, then what was written on it.
     *
     *     * p. 38 · 1.2 Stability and complexity        (the nearest title above the passage)
     *       > quoted text
     *       -- p. 38 · block 4                          (`gp` in Neovim opens the PDF there)
     *       - (?) open question
     *       - (x) answered question
     *         answer
     *       - note
     *     * p. 64 · equation (3.12)
     *       @math
     *       \sigma \sqrt{nC} < 1
     *       @end
     *       -- p. 64 · eq. (3.12)
     *
     * Blocks are worked out here from each mark's position, so marks made before the layout
     * arrived get links too.
     */
    private fun sheetByPassage(s: Source, lay: Layout, b: StringBuilder, content: (Content, String) -> Unit,
                               reflection: (String, Reflection?, Map<String, String>) -> Unit) {
        fun item(it: Item, ind: String = "  ") {
            val lines = if (it.body.text.isNotBlank()) styled(it.body)
                else listOf(if (it.body.ink.isNotBlank()) HANDWRITTEN else "")
            val mark = if (!it.isQuestion) "" else when (it.status) { "open" -> "(?) "; "nothere" -> "(_) "; else -> "(x) " }
            b.append(ind).append("- ").append(mark).append(lines.first()).append('\n')
            lines.drop(1).forEach { l -> b.append(ind).append("  ").append(l).append('\n') }
            if (it.isQuestion && it.status == "nothere") b.append(ind).append("  the text does not answer this\n")
            it.answer?.let { a -> content(a, "$ind  ") }
        }
        // Before reading: its parts, then the questions asked before reading
        val beforeQs = s.questions.filter { it.origin == "before" }.sortedBy { it.created }
        if (s.before != null || beforeQs.isNotEmpty()) {
            if (s.before != null) {
                reflection("Before reading", s.before, Reflection.BEFORE)
                if (beforeQs.isNotEmpty()) {
                    b.setLength(b.length - 1)              // its closing blank line: the questions follow
                    b.append("  ** Questions you expected it to answer\n")
                    beforeQs.forEach { item(it, "     ") }
                    b.append('\n')
                }
            } else {
                b.append("* Before reading\n")
                beforeQs.forEach { item(it) }
                b.append('\n')
            }
        }
        reflection("After reading", s.after, Reflection.AFTER)
        // the marked passages: highlights with what was written on them, then marks of their own
        class Unit(val page: Int, val rect: RectF?, val h: Highlight?, val items: List<Item>, val passage: String, val picture: Boolean)
        val units = ArrayList<Unit>()
        val used = HashSet<String>()
        for (h in s.highlights) {
            val its = s.on(h).filter { it.origin != "before" }
            used += its.map { it.id }
            units.add(Unit(h.page, h.bounds(), h, its, h.text, false))
        }
        for (it in s.items) if (it.id !in used && it.origin != "before")
            units.add(Unit(it.page, it.rect, null, listOf(it), it.passage, it.passageImg.isNotBlank()))
        units.sortWith(compareBy({ it.page }, { it.rect?.top ?: 2f }))
        for (u in units) {
            val n = u.page + 1
            val blk = u.rect?.let { lay.blockFor(u.page, it) }
            val eq = u.h?.takeIf { it.isEquation }?.let { h -> lay.page(u.page)?.blocks?.firstOrNull { it.k == h.block && it.isEquation } }
                ?: blk?.takeIf { it.isEquation }
            val latex = eq?.latex?.ifBlank { null } ?: u.h?.latex?.ifBlank { null }
            if (eq != null && latex != null) {
                val number = eq.number.ifBlank { u.h?.number.orEmpty() }
                b.append("* p. ").append(n).append(" · equation").append(if (number.isNotBlank()) " ($number)" else "").append('\n')
                b.append("  @math\n")
                latex.lines().forEach { l -> b.append("  ").append(l).append('\n') }
                b.append("  @end\n")
                b.append("  -- p. ").append(n).append(" · ").append(if (number.isNotBlank()) "eq. ($number)" else "block ${eq.k}").append('\n')
            } else {
                val title = lay.titleBefore(u.page, u.rect?.top ?: 1f)?.let { oneLine(it) }?.takeIf { it.isNotEmpty() }
                b.append("* p. ").append(n).append(title?.let { " · $it" } ?: "").append('\n')
                when {
                    u.passage.isNotBlank() -> b.append("  > ").append(oneLine(u.passage)).append('\n')
                    u.picture -> b.append("  (a passage marked on the page; its picture is on the Boox)\n")
                }
                b.append("  -- p. ").append(n).append(blk?.let { " · block ${it.k}" } ?: "").append('\n')
            }
            u.items.sortedBy { it.created }.forEach { item(it) }
            b.append('\n')
        }
    }

    // ------------------------------------------------------------------ app state
    fun lastSource(tree: Tree): String = tree.readText(STATE)?.let { runCatching { JSONObject(it).optString("last") }.getOrNull() } ?: ""

    fun setLast(tree: Tree, slug: String) = tree.writeText(STATE, JSONObject().put("last", slug).toString())
}

/**
 * Review: the log is the truth. Each line is one attempt (date, question, source, grade);
 * the schedule is worked out from it, so nothing else needs storing or can drift.
 *
 * A question's first attempt on a day decides that day. Recalled on the first try moves
 * it one step up the ladder (1, 3, 7, 16, 35, 75 days); partly moves it one step down;
 * missed sends it back to the start. Recalled on the first try on three separate days in
 * a row makes it known (successive relearning). New answers are due the next day.
 */
class Review(private val tree: Tree) {
    data class Attempt(val date: String, val id: String, val source: String, val grade: String)
    data class Plan(val due: String, val level: Int, val known: Boolean, val days: Int)

    companion object {
        val LADDER = intArrayOf(1, 3, 7, 16, 35, 75)
        const val RECALLED = "recalled"
        const val PARTLY = "partly"
        const val MISSED = "missed"
        const val PER_DAY = 20
    }

    val log: List<Attempt> = (tree.readText(Study.REVIEW) ?: "").lines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .mapNotNull { l -> l.split('\t').takeIf { it.size >= 4 }?.let { Attempt(it[0], it[1], it[2], it[3]) } }

    private val byId = log.groupBy { it.id }

    fun record(item: Item, source: String, grade: String) {
        if (!tree.exists(Study.REVIEW)) tree.writeText(Study.REVIEW, "# date\tquestion\tsource\tgrade   (written by the Boox app)\n")
        tree.append(Study.REVIEW, "${Study.today()}\t${item.id}\t$source\t$grade\n")
    }

    /** First grade of each day, in date order. */
    private fun days(id: String): List<Pair<String, String>> =
        (byId[id] ?: emptyList()).groupBy { it.date }.toSortedMap().map { (d, a) -> d to a.first().grade }

    fun plan(item: Item): Plan {
        val days = days(item.id)
        if (days.isEmpty()) {
            val start = item.answered.ifBlank { item.created.take(10) }.ifBlank { Study.today() }
            return Plan(LocalDate.parse(start.take(10)).plusDays(1).toString(), 0, false, 0)
        }
        var level = 0
        var streak = 0
        for ((_, g) in days) when (g) {
            RECALLED -> { level++; streak++ }
            PARTLY -> { level = (level - 1).coerceAtLeast(0); streak = 0 }
            else -> { level = 0; streak = 0 }
        }
        val (last, g) = days.last()
        val step = if (g == RECALLED) LADDER[level.coerceAtMost(LADDER.size - 1)] else 1
        val known = streak >= 3
        val gap = if (known) maxOf(step, 35) else step
        return Plan(LocalDate.parse(last).plusDays(gap.toLong()).toString(), level, known, days.size)
    }

    /** Today's queue: answered questions that are due, oldest due first, sources taken in turn. */
    fun due(sources: List<Source>, today: String = Study.today()): List<Pair<Source, Item>> {
        val due = sources.flatMap { s -> s.questions.filter { it.status == "answered" }.map { s to it } }
            .map { Triple(it.first, it.second, plan(it.second)) }
            .filter { it.third.due <= today }
            .sortedBy { it.third.due }
        val bySource = due.groupBy { it.first.slug }.values.map { ArrayDeque(it) }
        val out = ArrayList<Pair<Source, Item>>()
        while (out.size < PER_DAY && bySource.any { it.isNotEmpty() }) {
            for (q in bySource) if (q.isNotEmpty() && out.size < PER_DAY) q.removeFirst().let { out.add(it.first to it.second) }
        }
        return out
    }

    fun nextDue(sources: List<Source>): String? = sources.flatMap { s -> s.questions.filter { it.status == "answered" } }
        .map { plan(it).due }.minOrNull()

    /**
     * How kind your grading is: of the times you marked a question recalled (in the last
     * four weeks), how often you missed it the next time.
     */
    fun calibration(): Pair<Int, Int> {
        val since = LocalDate.now().minusDays(28).toString()
        var recalled = 0
        var missedAfter = 0
        for (id in byId.keys) {
            val d = days(id)
            for (k in 0 until d.size - 1) if (d[k].second == RECALLED && d[k + 1].first >= since) {
                recalled++
                if (d[k + 1].second == MISSED) missedAfter++
            }
        }
        return missedAfter to recalled
    }
}
