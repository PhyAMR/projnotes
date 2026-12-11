package org.phuniverse.projnotes.boox

import android.graphics.Bitmap
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * Show what was written: typed text, or the pen page as a picture (see [inkPicture] for
 * pen pages longer than [maxH]; [more] says where the rest is).
 */
fun contentView(a: MainActivity, c: Content, sp: Float = 21f, maxH: Int = Int.MAX_VALUE,
                more: String = "continues: the whole page is on the sheet"): View {
    val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    if (c.text.isNotBlank()) col.addView(Ui.text(a, c.text.trim(), sp))
    if (c.ink.isNotBlank()) col.addView(inkPicture(a, a.tree?.let { loadBitmap(it, c.ink, a.resources.displayMetrics.widthPixels) }, maxH, more))
    return col
}

/**
 * A pen page, as wide as the screen allows. A page somewhat taller than [maxH] shrinks to
 * fit, as before; a long one (a page without end) is cut to its top part at full width,
 * with a line saying it [more], since shrinking it would make the writing unreadable.
 * Without a limit it shows whole, in strips (one bitmap many screens tall is too big to
 * draw at once).
 */
fun inkPicture(a: MainActivity, bmp: Bitmap?, maxH: Int, more: String = "continues: the whole page is on the sheet"): View {
    if (bmp == null) return picture(a, null, maxH)
    val shown = (a.resources.displayMetrics.widthPixels - Ui.dp(a, 40f)).coerceAtLeast(1)
    val perPx = bmp.width.toFloat() / shown                 // picture pixels per pixel on screen
    val tall = bmp.height / perPx
    if (maxH == Int.MAX_VALUE) {
        if (bmp.height <= 2000) return picture(a, bmp, maxH)
        return LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            strips(bmp, 2000).forEach { addView(picture(a, it, Int.MAX_VALUE)) }
        }
    }
    if (tall <= maxH * 1.6f) return picture(a, bmp, maxH)
    return LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        addView(picture(a, strips(bmp, (maxH * perPx).toInt()).first(), Int.MAX_VALUE))
        addView(Ui.meta(a, "… $more", 12.5f).apply { setPadding(0, Ui.dp(a, 4f), 0, 0) })
    }
}

fun picture(a: MainActivity, bmp: Bitmap?, maxH: Int): ImageView = ImageView(a).apply {
    setImageBitmap(bmp)
    adjustViewBounds = true
    maxHeight = maxH
    scaleType = ImageView.ScaleType.FIT_START
}

/** Where pen pages and typed text go. */
object Capture {
    /**
     * Store a note's, question's or answer's content: the pen page as `<base>.png`, and its
     * strokes as `<base>.strokes.json`, so the page can be changed stroke by stroke later. No
     * strokes when the picture has an older one in it (whose strokes are gone), and none left
     * behind from before.
     */
    fun store(a: MainActivity, base: String, r: PenPadScreen.Result): Content? = runCatching {
        val tree = a.tree!!
        var ink = ""
        r.png?.let { bytes -> tree.write("$base.png", bytes); ink = "$base.png" }
        val sp = Study.strokesPath("$base.png")
        val kept = r.strokes
        if (r.png != null && !kept.isNullOrEmpty())
            tree.writeText(sp, JSONObject().put("version", 1).put("strokes", JSONArray(kept.map { it.json() })).toString())
        else if (tree.exists(sp)) tree.delete(sp)
        Content(r.text.trim(), ink, if (r.text.isBlank()) "" else r.how.ifBlank { Content.TYPED })
    }.onFailure { a.toast("Could not save: ${it.message}") }.getOrNull()

    /** The strokes kept beside a pen page's picture ([store]), or null when there are none. */
    fun strokesOf(tree: Tree, ink: String): List<Stroke>? = tree.readText(Study.strokesPath(ink))?.let { t ->
        runCatching { JSONObject(t).getJSONArray("strokes").let { s -> (0 until s.length()).map { Stroke.of(s.getJSONObject(it)) } } }
            .getOrNull()
    }

    /**
     * A fleeting note for the laptop's inbox, as text only: `inbox/phone/boox-<time>.md` (the
     * laptop marks boox-… captures `via: boox`). Handwriting never leaves the Boox, so a pen
     * page is read by the recognizer first and only its text is sent. Written under a hidden
     * name and renamed, so the laptop never picks up half a file.
     */
    fun save(a: MainActivity, r: PenPadScreen.Result): Boolean = runCatching {
        if (r.text.isBlank()) { a.toast("Nothing to send"); return false }
        a.tree!!.writeText("inbox/phone/boox-${Study.stamp()}.md", r.text.trim() + "\n", atomic = true)
        a.toast("Sent to the laptop's inbox with the next sync")
        true
    }.onFailure { a.toast("Could not save: ${it.message}") }.getOrDefault(false)
}

/**
 * A page to write on: pen by default, typing one tap away. Above it, what you are writing
 * about (the passage, or the question you answer) and a one-line prompt. Back keeps what you
 * wrote; the bin throws it away (tap twice).
 *
 * A question, and a fleeting note for the laptop, are kept as text only: Read sends the
 * handwriting to the Boox's recognizer, you can correct what it read, and the ink is not
 * saved. Notes and answers keep their ink, which stays on the Boox. Nothing on the page
 * moves or changes while you write: the "Reads as" line has its size from the start.
 */
class PenPadScreen(a: MainActivity, private val mode: Mode, private val header: String,
                   private val context: Context?, private val onSave: (Result) -> Boolean) : Screen(a) {
    enum class Mode { NOTE, QUESTION, ANSWER, FLEETING }
    class Context(val text: String, val picture: Bitmap?, val hint: String, val question: Content? = null)
    /**
     * [how]: "recognized" when the text came from the recognizer (even if corrected), else
     * "typed". [strokes]: the page's strokes, to keep beside its picture (null when the picture
     * has an older one in it). [changed]: false when changing an answer and only the question
     * changed. [question]: the question's text, when it was corrected here.
     */
    class Result(val text: String, val png: ByteArray?, val notHere: Boolean = false, val how: String = "",
                 val strokes: List<Stroke>? = null, val changed: Boolean = true, val question: String? = null)

    private var strokes: List<Stroke> = emptyList()
    private var typed = ""
    /** Kept as text only (a question, or a fleeting note: the laptop gets no handwriting). */
    private val question = mode == Mode.QUESTION || mode == Mode.FLEETING
    /**
     * Questions and fleeting notes are kept as text: the Boox's own recognizer (the
     * keyboard's) reads them when you press Read (never by itself, so the page stays still
     * while you write), and the line above the page shows the text. Without the
     * recognizer they are typed. Notes and answers are not read here.
     */
    private val reading = question && Hwr.available(a)
    private var typing = question && !reading
    private val what = if (mode == Mode.FLEETING) "note" else "question"
    private var erasing = false
    private var discardArmed = false
    private var deleteArmed = false
    private var ink: InkView? = null
    private var waited = false
    /** Where the page without end was moved to, kept when the screen is rebuilt. */
    private var scrollTop = 0f

    /** Set to offer "Delete question" (answering a question): true when it was deleted. */
    var onDelete: (() -> Boolean)? = null

    /** An answer given before, to change: its text goes in the typing field, its pen page under the pen. */
    var previous: Content? = null
    /** The question's text, to correct it here ("Edit question"); null: not offered. */
    var questionText: String? = null
    /** Opens the page the question is on; what you wrote here waits for you to come back. */
    var onOpenPage: (() -> Unit)? = null

    private var primed = false
    private var questionStart: String? = null
    private var editingQuestion = false
    /** The earlier answer's picture, when its strokes weren't kept: at the top of the page, under the pen. */
    private var base: Bitmap? = null
    /** The answer itself changed (changing one given before). */
    private var touched = false

    private var hwr: Hwr? = null
    private var read: String? = null
    private var readOf: List<Stroke>? = null
    private var readsView: TextView? = null
    /** The handwriting could not be read: say so on the page, offer typing; a second back leaves. */
    private var unread = false
    /** The typed text started as what the recognizer read (Correct): it still counts as handwriting. */
    private var fromReading = false
    private var saving = false

    /**
     * Once, changing an answer given before: its text to type on, and its pen page, as strokes
     * when they were kept (every stroke can then be erased), else as the picture under the pen.
     */
    private fun prime() {
        primed = true
        questionStart = questionText
        val p = previous ?: return
        typed = p.text
        if (p.ink.isNotBlank()) {
            val kept = Capture.strokesOf(tree, p.ink)
            if (kept != null) strokes = kept else base = loadBitmap(tree, p.ink, a.resources.displayMetrics.widthPixels)
        }
        typing = p.ink.isBlank() && p.text.isNotBlank()
    }

    /** The question's corrected text, when it was changed here (never blank). */
    private fun changedQuestion(): String? =
        questionText?.trim()?.takeIf { it.isNotBlank() && it != questionStart?.trim() }

    override fun view(): View {
        if (!primed) prime()
        val iv = InkView(a, Ui.dp(a, 1.4f).toFloat())
        ink = iv
        // the page has no end: a finger moves it down to write further (the pen never scrolls)
        iv.scrollable = true
        iv.offset = scrollTop
        iv.setStrokes(strokes)
        iv.under = base
        iv.onStroke = { strokes = ArrayList(iv.strokes); touched = true }   // nothing else changes while you write
        iv.onScroll = { moving -> a.pen.scrolling(iv, moving); if (!moving) scrollTop = iv.offset }
        if (reading && hwr == null) hwr = Hwr(a).also { it.warm() }
        val edit = EditText(a).apply {
            setText(typed)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f)
            typeface = Type.serif
            gravity = Gravity.TOP or Gravity.START
            setBackgroundColor(Ui.PAPER)
            setTextColor(Ui.INK)
            setHintTextColor(Ui.INK)
            hint = when {
                question && !reading -> "Type your $what (the Boox's handwriting reader is not available here)"
                question -> "Type or correct your $what"
                else -> "Type here"
            }
            val p = Ui.dp(a, 20f)
            setPadding(p, p, p, p)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { typed = s?.toString() ?: ""; touched = true }
            })
            visibility = if (typing) View.VISIBLE else View.GONE
        }
        iv.visibility = if (typing) View.GONE else View.VISIBLE
        iv.eraseMode = erasing
        val actions = mutableListOf<View>()
        onOpenPage?.let { open -> actions.add(Ui.icon(a, R.drawable.ic_open, "Open the page") { a.pen.detach(); open() }) }
        if (!typing) actions.add(Ui.toggle(a, R.drawable.ic_eraser, if (erasing) "Eraser on" else "Eraser", erasing) {
            erasing = !erasing; a.refresh()
        })
        actions.addAll(listOf(
            Ui.icon(a, if (typing) R.drawable.ic_note else R.drawable.ic_keyboard, if (typing) "Write with the pen" else "Type") {
                typing = !typing; a.refresh()
            },
            Ui.icon(a, R.drawable.ic_trash, if (discardArmed) "Tap again to discard" else "Discard") {
                if (discardArmed) a.pop() else { discardArmed = true; a.toast("Tap the bin again to throw this away") }
            }))
        onDelete?.let { del ->
            actions.add(Ui.btn(a, if (deleteArmed) "Delete?" else "Delete question", quiet = true, small = true) {
                if (!deleteArmed) { deleteArmed = true; a.toast("Tap again to delete the question itself"); a.refresh() }
                else { a.pen.detach(); if (del()) { a.toast("Question deleted"); a.pop() } }
            }.apply { layoutParams = gapRight() })
        }
        if (mode == Mode.ANSWER) actions.add(Ui.btn(a, "Not in text", quiet = true, small = true) { save(true) }
            .apply { layoutParams = gapRight() })
        // reading the handwriting is a button, never automatic: the page stays still while you write
        if (reading && !typing) actions.add(Ui.btn(a, "Read", quiet = true, small = true) { readPressed() }
            .apply { layoutParams = gapRight() })
        actions.add(Ui.btn(a, "Save", primary = true, small = true) { save(false) })
        val kicker = when (mode) { Mode.NOTE -> "Note"; Mode.QUESTION -> "Question"; Mode.ANSWER -> "Answer"; Mode.FLEETING -> "To the laptop's inbox" }
        val top = Ui.topBar(a, header, kicker, { a.onBackPressed() }, *actions.toTypedArray())

        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val ctxBox = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(a, 20f)
            setPadding(p, Ui.dp(a, 12f), p, Ui.dp(a, 12f))
        }
        val maxH = a.resources.displayMetrics.heightPixels / 4
        context?.question?.let { q ->
            val head = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(Ui.label(a, "Question"), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (questionText != null) head.addView(Ui.btn(a, if (editingQuestion) "Done" else "Edit question", quiet = true, small = true) {
                editingQuestion = !editingQuestion; a.refresh()
            })
            ctxBox.addView(head)
            if (editingQuestion) {
                // a question kept as handwriting shows it, to type it from
                if (q.ink.isNotBlank() && q.text.isBlank()) ctxBox.addView(contentView(a, Content(ink = q.ink), 21f, maxH))
                val qe = EditText(a).apply {
                    setText(questionText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
                    typeface = Type.serif
                    setBackgroundColor(Ui.PAPER)
                    setTextColor(Ui.INK)
                    setHintTextColor(Ui.INK)
                    hint = "Type the question"
                    addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
                        override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                        override fun afterTextChanged(s: Editable?) { questionText = s?.toString() ?: "" }
                    })
                }
                ctxBox.addView(qe)
                qe.post {
                    qe.requestFocus()
                    qe.setSelection(qe.text.length)
                    (a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(qe, 0)
                }
            } else ctxBox.addView(contentView(a, changedQuestion()?.let { Content(it) } ?: q, 21f, maxH))
        }
        context?.picture?.let { bmp -> ctxBox.addView(picture(a, bmp, maxH).apply { setPadding(0, Ui.dp(a, 8f), 0, 0) }) }
        if (context?.picture == null && !context?.text.isNullOrBlank())
            ctxBox.addView(Ui.text(a, "“${context!!.text.take(400)}”", 18f, Type.serifItalic))
        context?.hint?.let { h ->
            val more = if (mode == Mode.NOTE || mode == Mode.ANSWER) " The page has no end: drag a finger up to write further down." else ""
            ctxBox.addView(Ui.meta(a, h + more, 12.5f).apply { setPadding(0, Ui.dp(a, 8f), 0, 0) })
        }
        if (ctxBox.childCount > 0) { col.addView(ctxBox); col.addView(Ui.rule(a)) }
        readsView = null
        if (reading && !typing) {
            val line = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val p = Ui.dp(a, 20f)
                setPadding(p, Ui.dp(a, 10f), p, Ui.dp(a, 10f))
            }
            // fixed sizes: the label keeps its width, the text always takes two lines, so Read
            // and Save change words in place and never move the writing area
            line.addView(Ui.label(a, if (unread) "Not read" else "Reads as").apply {
                setPadding(0, 0, Ui.dp(a, 12f), 0)
                minWidth = Ui.dp(a, 84f)
            })
            val t = Ui.text(a, readsText(), 19f).apply {
                setLines(2)
                ellipsize = TextUtils.TruncateAt.END
            }
            line.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            readsView = t
            // what the recognizer read is what is kept: correct it with the keyboard
            // ("Type it" and "Correct" are the same width in the mono face)
            line.addView(Ui.btn(a, if (unread) "Type it" else "Correct", quiet = true, small = true) {
                a.pen.release()
                if (typed.isBlank()) {
                    val r = if (readOf === strokes) read else null
                    typed = r.orEmpty()
                    fromReading = !r.isNullOrBlank()
                }
                typing = true
                a.refresh()
            })
            col.addView(line)
            col.addView(Ui.rule(a))
        }
        if (base != null && !typing) {
            // an answer saved before its strokes were kept: one picture, to write under or beside
            val line = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val p = Ui.dp(a, 20f)
                setPadding(p, Ui.dp(a, 8f), p, Ui.dp(a, 8f))
            }
            line.addView(Ui.meta(a, "Your answer so far is the picture at the top: write under or beside it.", 12.5f),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            line.addView(Ui.btn(a, "Start again", quiet = true, small = true) { base = null; touched = true; a.refresh() })
            col.addView(line)
            col.addView(Ui.rule(a))
        }
        val area = FrameLayout(a).apply { addView(iv); addView(edit) }
        col.addView(area, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        if (typing && !editingQuestion) edit.post {
            edit.requestFocus()
            (a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(edit, 0)
        }
        if (!typing && !erasing && !editingQuestion) a.pen.attach(iv) else a.pen.detach()
        return Ui.screen(a, top, col)
    }

    private fun hasContent() = strokes.isNotEmpty() || typed.isNotBlank() || base != null

    private fun readsText(): String = when {
        unread -> "could not read the handwriting: write it again, or type it"
        strokes.isEmpty() -> if (mode == Mode.FLEETING) "write below, then Read; only this text goes to the laptop"
            else "write your question below, then Read; only this text is kept"
        readOf === strokes -> read ?: "(nothing read: write more clearly, or type it)"
        else -> "press Read to see the text"
    }

    /** The Read button: the handwriting as it is now, read by the recognizer, into the line above. */
    private fun readPressed() {
        if (saving) return
        if (strokes.isEmpty()) { a.toast("Nothing written yet"); return }
        // the pen service hands a stroke over a moment after the pen lifts
        if (!waited && ink?.external == true) { waited = true; a.main.postDelayed({ readPressed() }, 400); return }
        waited = false
        saving = true
        readNow { t ->
            saving = false
            if (t.isNullOrBlank()) { unread = true; a.toast("Could not read the handwriting: write it again, or type it"); a.refresh() }
        }
    }

    /** Read the strokes as they are now; [then] gets the text (null if unread). */
    private fun readNow(then: (String?) -> Unit) {
        val h = hwr
        val snap = strokes
        if (h == null || snap.isEmpty()) { readsView?.let { a.pen.release(); it.text = readsText() }; then(null); return }
        if (readOf === snap) { then(read); return }
        h.recognize(snap) { text ->
            if (snap === strokes) { read = text; readOf = snap; if (text != null) unread = false }
            readsView?.let { v ->
                // after a stroke the panel stays in the pen's fast mode; hand it back first
                a.pen.release()
                v.text = readsText()
            }
            then(text)
        }
    }

    private fun save(notHere: Boolean) {
        if (saving) return
        // the pen service hands a stroke over a moment after the pen lifts
        if (!waited && ink?.external == true) { waited = true; a.main.postDelayed({ save(notHere) }, 400); return }
        waited = false
        if (!notHere && !hasContent() && changedQuestion() == null) { a.toast("Nothing written yet"); return }
        if (question && !typing && typed.isBlank()) {
            // a question is its text: Save without Read reads the ink and shows the text first;
            // the next Save keeps it. Nothing is kept if nothing was read.
            if (readOf !== strokes) {
                saving = true
                a.toast("Reading your handwriting…")
                readNow { t ->
                    saving = false
                    if (t.isNullOrBlank()) save(notHere)
                    else a.toast("Check what it reads above, then Save again (or Correct it)")
                }
                return
            }
            if (read.isNullOrBlank()) {
                unread = true
                a.toast("Could not read the handwriting. Nothing saved: write it again, or type it")
                a.refresh()
                return
            }
        }
        finish(notHere)
    }

    private fun finish(notHere: Boolean) {
        // changing an answer: it is written again only if it changed (the question may be all that did)
        val changed = if (previous == null) hasContent() else touched
        val png = if (!question && changed && (strokes.isNotEmpty() || base != null)) ink?.png() else null  // questions keep no ink
        val text = typed.ifBlank { if (question && readOf === strokes) read.orEmpty() else "" }.trim()
        if (question && text.isBlank()) { a.toast("Nothing to save yet"); return }
        val how = when {
            text.isBlank() -> ""
            typed.isBlank() || fromReading -> Content.RECOGNIZED      // read by the recognizer, maybe corrected
            else -> Content.TYPED
        }
        a.pen.detach()
        if (onSave(Result(text, png, notHere, how, if (png != null && base == null) strokes else null, changed, changedQuestion()))) {
            if (question) a.toast("Saved: “$text”")
            a.pop()
        }
    }

    override fun back(): Boolean {
        val asked = changedQuestion() != null
        if (!hasContent() && !asked) return false
        if (previous != null && !touched && !asked) return false     // an answer opened and left as it was
        if (unread) return false            // asked once already: leave without saving
        save(false)
        return true
    }

    /** The page keys move the page without end by three quarters of the view. */
    override fun key(code: Int): Boolean {
        val iv = ink ?: return false
        if (typing) return false
        a.pen.scrolling(iv, true)
        iv.scrollBy(if (MainActivity.isNext(code)) 0.75f else -0.75f)
        scrollTop = iv.offset
        a.pen.scrolling(iv, false)
        return true
    }

    /** Space between two buttons in the top bar. */
    private fun gapRight() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        .apply { rightMargin = Ui.dp(a, 6f) }

    override fun pause() { a.pen.detach() }

    override fun close() { hwr?.close(); hwr = null }
}

/** Answer a question (or close it as not answered by the text). */
/**
 * Answer a question (or close it as not answered by the text), or change one: an answer
 * given before opens as it was, and the question's own text can be corrected. Changing an
 * answer keeps its date and its reviews.
 */
fun answer(a: MainActivity, entry: ShelfEntry, q: Item, after: () -> Unit = {}) {
    val passage = if (q.passageImg.isNotBlank()) a.tree?.let { loadBitmap(it, q.passageImg, a.resources.displayMetrics.widthPixels) } else null
    val before = q.answer?.takeIf { !it.isEmpty }
    val hint = if (before != null) "Your answer as you left it: change it, or add to it."
        else "In your words. Read the part it is about first if you need to."
    a.push(PenPadScreen(a, PenPadScreen.Mode.ANSWER, "p. ${q.page + 1}", PenPadScreen.Context(q.passage, passage, hint, q.body)) { r ->
        val tree = a.tree!!
        val src = Study.load(tree, entry)
        val item = src.items.firstOrNull { it.id == q.id } ?: return@PenPadScreen false
        r.question?.let { t ->
            val old = item.body
            // corrected recognizer text still came from your handwriting; a question typed over its ink is typed
            item.body = Content(t, "", if (old.text.isNotBlank()) old.how.ifBlank { Content.TYPED } else Content.TYPED)
            if (old.ink.isNotBlank()) Study.dropInk(tree, old.ink)
        }
        if (r.notHere) item.status = "nothere"
        else if (r.changed) {
            val old = item.answer
            val new = Capture.store(a, Study.inkDir(entry) + "/${item.id}-answer", r) ?: return@PenPadScreen false
            if (old != null && old.ink.isNotBlank() && old.ink != new.ink) Study.dropInk(tree, old.ink)
            item.answer = new
            if (item.status != "answered") { item.status = "answered"; item.answered = Study.today() }
        }
        Study.save(tree, src)
        after()
        true
    }.apply {
        previous = before
        questionText = q.body.text
        onOpenPage = if (entry.onShelf) ({ openSource(a, entry, q.page) }) else null
        // a question that isn't one ("No more questions") can go
        onDelete = { a.tree?.let { Study.deleteItem(it, entry, q.id) } == true }
    })
}

/** A source's sheet: highlights, questions and notes, in page order. */
class SheetScreen(a: MainActivity, private val entry: ShelfEntry, private val goPage: ((Int) -> Unit)? = null) : DocScreen(a) {
    override val title = entry.title
    override val kicker = "Sheet"
    private var src = Study.load(tree, entry)

    override fun build(doc: Doc) {
        src = Study.load(tree, entry)
        val maxH = a.resources.displayMetrics.heightPixels / 4
        val review = Review(tree)
        val readings = Readings.load(tree, entry)
        doc.meta("${entry.community} · ${plural(src.highlights.size, "highlight")} · ${plural(src.questions.size, "question")}, " +
            "${src.open.size} open · ${plural(src.notes.size, "note")}")
        if (entry.card.isNotBlank()) doc.meta("Reading card, on the laptop: ${entry.card}")
        reflection(doc, "Before reading", src.before, Reflection.BEFORE, "before",
            if (src.beforeSkipped) "skipped · tap to write it anyway" else "not written · tap to write", maxH, readings)
        reflection(doc, "After reading", src.after, Reflection.AFTER, "after", "not written · tap to write", maxH, readings)
        if (src.after != null) doc.row("Check your outline", "against the text's contents; your questions from before", "check:")
        val qs = src.questions.sortedWith(compareBy({ it.status != "open" }, { it.page }))
        if (qs.isNotEmpty()) doc.heading(2, "Questions")
        for (q in qs) {
            val state = when (q.status) {
                "open" -> "open · tap to answer"
                "nothere" -> "not answered by the text · tap to change"
                else -> review.plan(q).let { if (it.known) "known" else "answered · next review ${it.due}" } + " · tap to change"
            }
            val where = (if (q.origin == "before") "before reading" else "p. ${q.page + 1}") +
                if (q.origin == "laptop") " · from the laptop" else ""
            doc.row(gist(q.body, "question"), "$where · $state", "item:${q.id}")
            if (q.body.ink.isNotBlank()) doc.image(loadBitmap(tree, q.body.ink, doc.width), "question", maxH)
            offer(doc, readings, q.body, "keep:${q.id}:body")
            q.answer?.let { ans ->
                doc.label("Answer")
                if (ans.text.isNotBlank()) doc.para(Norg.inline(ans.text))
                if (ans.ink.isNotBlank()) doc.image(loadBitmap(tree, ans.ink, doc.width), "answer", maxH)
                offer(doc, readings, ans, "keep:${q.id}:answer")
            }
        }
        val hs = src.highlights.sortedWith(compareBy({ it.page }, { it.rects.firstOrNull()?.top ?: 0f }))
        if (hs.isNotEmpty()) doc.heading(2, "Highlights")
        for (h in hs) {
            doc.quote(h.text.take(400))
            doc.meta("p. ${h.page + 1}" + src.on(h).let { if (it.isEmpty()) "" else " · ${plural(it.size, "item")}" })
            doc.gap(0.4f)
        }
        val notes = src.notes.sortedWith(compareBy({ it.page }, { it.created }))
        if (notes.isNotEmpty()) doc.heading(2, "Notes")
        for (n in notes) {
            doc.row(gist(n.body, "note"), "p. ${n.page + 1}", "item:${n.id}")
            if (n.body.ink.isNotBlank()) doc.image(loadBitmap(tree, n.body.ink, doc.width), "note", maxH)
            offer(doc, readings, n.body, "keep:${n.id}:body")
        }
        if (qs.isEmpty() && notes.isEmpty() && hs.isEmpty())
            doc.italic("Nothing on this source yet. In the reader, underline a passage with the pen, then tap it.")
    }

    private fun reflection(doc: Doc, title: String, r: Reflection?, prompts: Map<String, String>, key: String,
                           missing: String, maxH: Int, readings: Readings) {
        doc.row(title, if (r == null) missing else "written ${r.written} · tap to write again", "$key:")
        if (r == null) return
        for ((k, label) in prompts) r.parts[k]?.takeIf { !it.isEmpty }?.let { c ->
            doc.label(label)
            if (c.text.isNotBlank()) doc.para(Norg.inline(c.text))
            if (c.ink.isNotBlank()) doc.image(loadBitmap(tree, c.ink, doc.width), label, maxH)
            if (key == "before") offer(doc, readings, c, "keep:before:$k")    // the laptop reads the Before page only
        }
        doc.gap(0.6f)
    }

    /** What the laptop read of this handwriting, if it has, and the row that keeps it as the text. */
    private fun offer(doc: Doc, readings: Readings, c: Content, target: String) {
        val r = readings.of(tree, c) ?: return
        doc.label("Read on the laptop")
        doc.para(Norg.inline(r.text.replace("\n", " / ")))
        if (!r.keepable) { doc.meta("It also has ${r.marks.joinToString(", ")}: it stays handwriting"); return }
        doc.row("Keep as text", "check it against your writing; then the handwriting goes" +
            if (r.unsure.isNotEmpty()) " · the reader was unsure in places" else "", target)
    }

    override fun link(target: String) {
        when (target) {
            "before:", "after:" -> { a.push(ReflectScreen(a, entry, target.removeSuffix(":"), src.lastPage)); return }
            "check:" -> { a.push(AfterCheckScreen(a, entry)); return }
        }
        if (target.startsWith("keep:")) {
            val f = target.removePrefix("keep:").split(':')
            a.push(KeepTextScreen(a, entry, f[0], f.getOrElse(1) { "body" }))
            return
        }
        if (!target.startsWith("item:")) return super.link(target)
        val it = src.items.firstOrNull { i -> i.id == target.removePrefix("item:") } ?: return
        if (it.isQuestion) { answer(a, entry, it); return }       // its page opens from there
        val go = goPage
        if (go != null) { a.pop(); go(it.page) } else openSource(a, entry, it.page)
    }
}

/** Questions without an answer, oldest first; all of them, or the ones just asked. */
class QuestionsScreen(a: MainActivity, private val only: Set<String>? = null, private val note: String? = null) : DocScreen(a) {
    override val title = if (only != null) "Answer what you asked" else "Unanswered"
    override val kicker = "Questions"
    private var open: List<Pair<Source, Item>> = emptyList()

    override fun build(doc: Doc) {
        open = Study.all(tree).flatMap { s -> s.open.map { s to it } }
            .filter { only == null || it.second.id in only }.sortedBy { it.second.created }
        val maxH = a.resources.displayMetrics.heightPixels / 4
        note?.let { doc.italic(it); doc.gap() }
        if (open.isEmpty()) doc.italic(if (only != null) "All answered. Back to continue." else "Every question has an answer.")
        for ((s, q) in open) {
            doc.row(gist(q.body, "question"), whereFrom(s, q), "q:${q.id}")
            if (q.body.ink.isNotBlank()) doc.image(loadBitmap(tree, q.body.ink, doc.width), "question", maxH)
        }
    }

    override fun link(target: String) {
        val id = target.removePrefix("q:")
        val (s, q) = open.firstOrNull { it.second.id == id } ?: return
        answer(a, s.entry, q)
    }
}

/**
 * Review: a question, an answer from memory (on a scratch page, not kept), then your saved
 * answer and the passage to check against, and your grade. Missed questions come back in
 * the same session until you recall them once.
 */
class ReviewScreen(a: MainActivity) : Screen(a) {
    private val review = Review(tree)
    private val queue = ArrayList(review.due(Study.all(tree)))
    private val total = queue.size
    private val firstGrade = HashMap<String, String>()
    private var shown = false
    private var scratch: List<Stroke> = emptyList()
    private var attempt: Bitmap? = null

    override fun view(): View {
        if (queue.isEmpty()) return summary()
        val (s, q) = queue[0]
        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(a, 20f)
            setPadding(p, Ui.dp(a, 14f), p, 0)
        }
        val maxH = a.resources.displayMetrics.heightPixels / 5
        col.addView(Ui.label(a, whereFrom(s, q)))
        col.addView(contentView(a, q.body, 24f, maxH).apply { setPadding(0, Ui.dp(a, 6f), 0, Ui.dp(a, 10f)) })
        val bottom: View
        if (!shown) {
            col.addView(Ui.meta(a, "Answer from memory here (not kept), then show your answer.", 12.5f).apply {
                setPadding(0, 0, 0, Ui.dp(a, 6f)) })
            col.addView(Ui.rule(a, thick = true))
            val iv = InkView(a, Ui.dp(a, 1.4f).toFloat())
            iv.scrollable = true
            iv.setStrokes(scratch)
            iv.onStroke = { scratch = ArrayList(iv.strokes) }
            iv.onScroll = { moving -> a.pen.scrolling(iv, moving) }
            col.addView(iv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            a.pen.attach(iv)
            bottom = Ui.padded(a, Ui.btn(a, "Show my answer", primary = true) {
                a.pen.release()
                attempt = if (scratch.isNotEmpty()) iv.png()?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) } else null
                a.pen.detach()
                shown = true
                a.refresh()
            }, 20f, 10f)
        } else {
            col.addView(Ui.rule(a, thick = true))
            val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(0, Ui.dp(a, 8f), 0, 0) }
            attempt?.let { bmp ->
                body.addView(Ui.label(a, "From memory"))
                body.addView(inkPicture(a, bmp, Int.MAX_VALUE))
            }
            body.addView(Ui.label(a, "Your saved answer").apply { setPadding(0, Ui.dp(a, 12f), 0, 0) })
            q.answer?.let { body.addView(contentView(a, it, 21f)) }     // whole: it is what you check against
            if (q.passage.isNotBlank() || q.passageImg.isNotBlank()) {
                body.addView(Ui.label(a, "The passage").apply { setPadding(0, Ui.dp(a, 12f), 0, 0) })
                if (q.passageImg.isNotBlank()) body.addView(contentView(a, Content(ink = q.passageImg), maxH = maxH))
                else body.addView(Ui.text(a, "“${q.passage.take(500)}”", 18f, Type.serifItalic))
            }
            col.addView(ScrollView(a).apply { addView(body); a.pen.watchScroll(this) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            bottom = Ui.padded(a, Ui.seg(a, listOf("Missed", "Partly", "Recalled"), -1) { i ->
                grade(listOf(Review.MISSED, Review.PARTLY, Review.RECALLED)[i])
            }, 20f, 10f)
        }
        // reviewing needs no PDF; opening the page does
        val open = if (s.entry.onShelf) listOf(Ui.icon(a, R.drawable.ic_open, "Open the page") { openSource(a, s.entry, q.page) }) else emptyList()
        return Ui.screen(a, Ui.topBar(a, "${firstGrade.size + 1} of $total", "Review", { a.onBackPressed() }, *open.toTypedArray()), col, bottom)
    }

    private fun grade(g: String) {
        val (s, q) = queue.removeAt(0)
        review.record(q, s.slug, g)
        firstGrade.putIfAbsent(q.id, g)
        if (g != Review.RECALLED) queue.add(minOf(3, queue.size), s to q)   // again, until recalled once
        shown = false
        scratch = emptyList()
        attempt = null
        a.refresh()
    }

    private fun summary(): View {
        val recalled = firstGrade.values.count { it == Review.RECALLED }
        val next = Review(tree).nextDue(Study.all(tree))
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        col.addView(Ui.hero(a, "Review", if (total == 0) "Nothing due today" else "Done",
            if (total > 0) "recalled on the first try" else next?.let { "next on $it" } ?: "answer a question to start",
            if (total > 0) "$recalled/$total" else null, if (total > 0) "first try" else null, null))
        if (total > 0 && next != null) col.addView(Ui.meta(a, "Next review: $next").apply { setPadding(0, Ui.dp(a, 14f), 0, 0) })
        return Ui.screen(a, Ui.topBar(a, "Review", Study.today(), null), Ui.padded(a, col), Ui.tabBar(a, "review"))
    }

    override fun pause() { a.pen.detach() }
}
