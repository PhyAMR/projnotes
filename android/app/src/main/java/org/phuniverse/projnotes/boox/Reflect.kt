package org.phuniverse.projnotes.boox

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.Editable
import android.text.TextPaint
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * The Before or After page of a source (DESIGN.md 5.7), one page with a zone per prompt.
 *
 * Before (Adler's inspectional reading, after a skim): what kind of text it is, what it is
 * about in one sentence, how it is ordered, and up to three questions you expect it to
 * answer; those become open questions. After (from memory, the reading card's prompt): the
 * whole outlined in order, the claim, the method, what you don't get; then a check against
 * the text's own contents.
 *
 * The pen writes on one surface (so Onyx's fast ink covers all of it); on saving, each
 * stroke goes to the zone it sits in and each zone becomes its own picture. Typing gives
 * one field per prompt. The questions are the exception: they are kept as text only, read
 * by the Boox's recognizer and shown for checking before anything is saved.
 *
 * Writing the page again merges part by part: a part left empty keeps what was there.
 */
class ReflectScreen(a: MainActivity, private val entry: ShelfEntry, private val kind: String,
                    private val page: Int) : Screen(a) {
    private val before = kind == "before"
    private val prompts: List<Triple<String, String, Float>> = if (before) listOf(
        Triple("kind", "What kind of text: textbook, paper, review, monograph? About what?", 0.12f),
        Triple("gist", "What it is about, in one sentence", 0.15f),
        Triple("order", "How it is ordered: its main parts", 0.28f),
        Triple("q1", "A question you expect it to answer (why, how)", 0.15f),
        Triple("q2", "Another question", 0.15f),
        Triple("q3", "Another question", 0.15f))
    else listOf(
        Triple("outline", "The whole, from memory: its parts, in order", 0.46f),
        Triple("claim", "The claim", 0.18f),
        Triple("method", "The method", 0.18f),
        Triple("unclear", "What I don't get", 0.18f))

    private var strokes: List<Stroke> = emptyList()
    private val typed = HashMap<String, String>()
    private var typing = false
    private var erasing = false
    private var ink: InkView? = null
    private var waited = false
    /** The Boox's recognizer reads the questions written with the pen (not the rest). */
    private var hwr: Hwr? = null
    private var readingNow = false
    /** Questions as read, shown for checking before saving (key to text); null while writing. */
    private var checking: LinkedHashMap<String, String>? = null
    /** The question zones whose text the recognizer read (kept as "recognized" even when corrected). */
    private var recognized: Set<String> = emptySet()
    private var zones: Map<Int, List<Stroke>> = emptyMap()

    override fun view(): View {
        checking?.let { return checkView(it) }
        val actions = mutableListOf<View>()
        if (!typing) actions.add(Ui.toggle(a, R.drawable.ic_eraser, if (erasing) "Eraser on" else "Eraser", erasing) {
            erasing = !erasing; a.refresh()
        })
        actions.add(Ui.icon(a, if (typing) R.drawable.ic_note else R.drawable.ic_keyboard, if (typing) "Write with the pen" else "Type") {
            typing = !typing; a.refresh()
        })
        actions.add(Ui.btn(a, "Save", primary = true, small = true) { save() })
        val top = Ui.topBar(a, if (before) "Before reading" else "After reading", entry.title, { a.onBackPressed() },
            *actions.toTypedArray())
        val intro = Ui.meta(a, if (before) "Skim first: the contents, the introduction, the index, the last pages. Then write under each prompt."
            else "From memory: don't look at the text until you have written.", 12.5f).apply {
            setPadding(Ui.dp(a, 20f), Ui.dp(a, 10f), Ui.dp(a, 20f), Ui.dp(a, 10f))
        }
        val body: View = if (typing) typedView() else penView()
        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            addView(intro)
            addView(Ui.rule(a, thick = true))
            addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        return Ui.screen(a, top, col)
    }

    /** One pen surface with the prompts printed on it, a hairline between zones. */
    private fun penView(): View {
        val iv = InkView(a, Ui.dp(a, 1.4f).toFloat())
        ink = iv
        iv.setStrokes(strokes)
        iv.onStroke = { strokes = ArrayList(iv.strokes) }
        iv.eraseMode = erasing
        iv.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) iv.background = guide(r - l, b - t)
        }
        if (erasing) a.pen.detach() else a.pen.attach(iv)
        return FrameLayout(a).apply { addView(iv) }
    }

    private fun zoneTops(h: Int): List<Float> {
        var y = 0f
        return prompts.map { p -> y.also { y += p.third * h } }
    }

    private fun guide(w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w.coerceAtLeast(1), h.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        val line = Paint().apply { color = Color.BLACK; strokeWidth = 1f }
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            typeface = Type.monoMedium
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, a.resources.displayMetrics)
            letterSpacing = 0.08f
        }
        val pad = Ui.dp(a, 20f).toFloat()
        for ((i, y) in zoneTops(h).withIndex()) {
            if (i > 0) c.drawLine(0f, y, w.toFloat(), y, line)
            c.drawText(prompts[i].second.uppercase(), pad, y + pad, tp)
        }
        return bmp
    }

    private fun typedView(): View {
        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(a, 20f)
            setPadding(p, Ui.dp(a, 6f), p, p)
        }
        for ((key, label, _) in prompts) {
            col.addView(Ui.label(a, label).apply { setPadding(0, Ui.dp(a, 14f), 0, Ui.dp(a, 4f)) })
            col.addView(EditText(a).apply {
                setText(typed[key] ?: "")
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
                typeface = Type.serif
                setTextColor(Ui.INK)
                gravity = Gravity.TOP or Gravity.START
                minLines = if (key == "outline" || key == "order") 4 else 2
                background = null
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
                    override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable?) { typed[key] = s?.toString() ?: "" }
                })
            })
            col.addView(Ui.rule(a))
        }
        return ScrollView(a).apply { addView(col); a.pen.watchScroll(this) }
    }

    private fun save() {
        if (readingNow) return
        // the pen service hands a stroke over a moment after the pen lifts
        if (!waited && ink?.external == true) { waited = true; a.main.postDelayed({ save() }, 400); return }
        waited = false
        val iv = ink
        val h = iv?.height ?: 0
        val tops = if (h > 0) zoneTops(h) else emptyList()
        fun zoneOf(s: Stroke): Int { val y = s.bounds().centerY(); return tops.indexOfLast { it <= y }.coerceAtLeast(0) }
        val byZone = if (iv != null && h > 0) strokes.groupBy { zoneOf(it) } else emptyMap()
        // questions written with the pen are read, one after the other, then shown for checking
        val penQs = if (!before) emptyList() else prompts.withIndex().filter { (i, p) ->
            p.first.startsWith("q") && typed[p.first].isNullOrBlank() && !byZone[i].isNullOrEmpty()
        }
        if (penQs.isEmpty()) { commit(byZone, emptyMap()); return }
        zones = byZone
        val read = HashMap<String, String>()
        fun check() {
            readingNow = false
            a.pen.detach()
            checking = LinkedHashMap(penQs.associate { (_, p) -> p.first to read[p.first].orEmpty() })
            recognized = read.filterValues { it.isNotBlank() }.keys
            a.refresh()
        }
        if (!Hwr.available(a)) { check(); return }
        readingNow = true
        a.toast("Reading your questions…")
        val r = hwr ?: Hwr(a).also { hwr = it }
        fun next(k: Int) {
            if (k == penQs.size) { check(); return }
            val (i, p) = penQs[k]
            r.recognize(byZone.getValue(i)) { t -> if (t != null) read[p.first] = t; next(k + 1) }
        }
        next(0)
    }

    /** The questions as read: correct them, or leave one empty to drop it; only this text is kept. */
    private fun checkView(qs: LinkedHashMap<String, String>): View {
        val top = Ui.topBar(a, "Your questions", entry.title, { a.onBackPressed() },
            Ui.btn(a, "Save", primary = true, small = true) { commit(zones, qs) })
        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(a, 20f)
            setPadding(p, Ui.dp(a, 10f), p, p)
        }
        col.addView(Ui.meta(a, "Questions are kept as text, not handwriting. Correct what was read; " +
            "leave one empty to drop it. Back returns to the page.", 12.5f))
        for ((n, key) in qs.keys.withIndex()) {
            col.addView(Ui.label(a, "Question ${n + 1}").apply { setPadding(0, Ui.dp(a, 16f), 0, Ui.dp(a, 4f)) })
            col.addView(EditText(a).apply {
                setText(qs[key])
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
                typeface = Type.serif
                setTextColor(Ui.INK)
                setHintTextColor(Ui.INK)
                if (qs[key].isNullOrBlank()) hint = if (Hwr.available(a)) "Could not read it: type it, or leave it empty"
                    else "The handwriting reader is not available: type it"
                gravity = Gravity.TOP or Gravity.START
                minLines = 2
                background = null
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
                    override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable?) { qs[key] = s?.toString() ?: "" }
                })
            })
            col.addView(Ui.rule(a))
        }
        return Ui.screen(a, top, ScrollView(a).apply { addView(col); a.pen.watchScroll(this) })
    }

    private fun commit(byZone: Map<Int, List<Stroke>>, read: Map<String, String>) {
        val tree = a.tree ?: return
        val iv = ink
        val stamp = Study.stamp()
        val got = LinkedHashMap<String, Content>()
        for ((i, p) in prompts.withIndex()) {
            val text = typed[p.first].orEmpty().trim().ifEmpty { read[p.first].orEmpty().trim() }
            // a question is its text: no ink, and none at all when nothing was read or typed
            if (p.first.startsWith("q")) {
                val how = if (typed[p.first].isNullOrBlank() && p.first in recognized) Content.RECOGNIZED else Content.TYPED
                if (text.isNotEmpty()) got[p.first] = Content(text, "", how)
                continue
            }
            val png = byZone[i]?.let { iv?.pngOf(it) }
            var path = ""
            if (png != null) {
                path = "${Study.inkDir(entry)}/$kind-${p.first}-$stamp.png"
                runCatching { tree.write(path, png) }.onFailure { a.toast("Could not save: ${it.message}"); return }
            }
            if (text.isNotEmpty() || path.isNotEmpty()) got[p.first] = Content(text, path, if (text.isNotEmpty()) Content.TYPED else "")
        }
        if (got.isEmpty()) { a.toast("Nothing written yet"); return }
        a.pen.detach()
        val src = Study.load(tree, entry)
        val parts = got.filterKeys { !it.startsWith("q") }
        // writing the page again: each part written now replaces its earlier version, a part
        // left empty keeps it
        val old = if (before) src.before else src.after
        val merged = LinkedHashMap<String, Content>()
        for ((k, _, _) in prompts) (parts[k] ?: old?.parts?.get(k))?.let { merged[k] = it }
        old?.parts?.forEach { (k, v) -> if (k !in merged) merged[k] = v }
        val r = Reflection(merged, if (parts.isNotEmpty() || old == null) Study.today() else old.written)
        if (before) {
            src.before = r
            for (q in listOf("q1", "q2", "q3")) got[q]?.let { c ->
                src.items.add(Item(Study.newId(), "question", page, null, "", "", Study.now(), c, status = "open", origin = "before"))
            }
        } else src.after = r
        runCatching { Study.save(tree, src) }.onFailure { a.toast("Could not save: ${it.message}"); return }
        if (before) {
            val n = got.keys.count { it.startsWith("q") }
            if (n > 0) a.toast("${plural(n, "question")} to answer as you read")
            a.pop()
        } else a.replace(AfterCheckScreen(a, entry))
    }

    override fun back(): Boolean {
        if (checking != null) { checking = null; a.refresh(); return true }      // back to the page
        if (strokes.isEmpty() && typed.values.all { it.isBlank() }) return false
        save()
        return true
    }

    override fun pause() { a.pen.detach() }

    override fun close() { hwr?.close(); hwr = null }
}

/**
 * After the After page: your outline next to the text's own contents (feedback for the
 * recall), and the questions asked before reading, to answer or close. What the outline
 * missed can become a question.
 */
class AfterCheckScreen(a: MainActivity, private val entry: ShelfEntry) : DocScreen(a) {
    override val title = "Check your outline"
    override val kicker = entry.title
    private var src = Study.load(tree, entry)

    override fun actions(): List<View> = listOf(Ui.icon(a, R.drawable.ic_question, "Ask about what you missed") {
        a.push(PenPadScreen(a, PenPadScreen.Mode.QUESTION, "What the outline missed", PenPadScreen.Context("", null,
            "Something your outline left out or got wrong: ask about it.")) { r ->
            val tree = a.tree!!
            val id = Study.newId()
            val body = Capture.store(a, Study.inkDir(entry) + "/$id", r) ?: return@PenPadScreen false
            val fresh = Study.load(tree, entry)
            fresh.items.add(Item(id, "question", (fresh.pages - 1).coerceAtLeast(0), null, "", "", Study.now(), body,
                status = "open", origin = "after"))
            Study.save(tree, fresh)
            true
        })
    })

    override fun build(doc: Doc) {
        src = Study.load(tree, entry)
        val maxH = a.resources.displayMetrics.heightPixels / 3
        doc.italic("Compare your outline with the text's own. What you left out or got wrong is worth a question (the ? above).")
        doc.heading(2, "Your outline")
        val outline = src.after?.parts?.get("outline")
        if (outline == null || outline.isEmpty) doc.italic("No outline written.")
        else {
            if (outline.text.isNotBlank()) doc.para(outline.text)
            if (outline.ink.isNotBlank()) doc.image(loadBitmap(tree, outline.ink, doc.width), "outline", maxH)
        }
        doc.heading(2, "The text's contents")
        if (src.toc.isEmpty()) doc.italic("This PDF has no contents list: compare with its contents pages.")
        for ((t, p, d) in src.toc) {
            val line = android.text.SpannableStringBuilder(t).append("  ")
            val at = line.length
            line.append("p. ${p + 1}")
            line.setSpan(FontSpan(Type.mono), at, line.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            line.setSpan(android.text.style.AbsoluteSizeSpan((doc.base * 0.64f).toInt()), at, line.length,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            doc.para(line, indent = (d * doc.base * 1.2f).toInt())
        }
        val qs = src.items.filter { it.isQuestion && it.origin == "before" }
        doc.heading(2, "Your questions from before reading")
        if (qs.isEmpty()) doc.italic("You asked none before reading.")
        for (q in qs) doc.row(gist(q.body, "question"), when (q.status) {
            "open" -> "open · did the text answer it? tap"
            "nothere" -> "not answered by the text"
            else -> "answered ${q.answered}"
        }, "q:${q.id}")
    }

    override fun link(target: String) {
        val q = src.items.firstOrNull { it.id == target.removePrefix("q:") } ?: return
        if (q.isQuestion) answer(a, entry, q)
    }
}
