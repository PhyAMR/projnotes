package org.phuniverse.projnotes.boox

import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONObject

/**
 * What the laptop read of your handwriting: `<slug>.ink.json` next to the source's data,
 * written by `notes-ocr` (`lib/inkread.py`: TrOCR for writing, TexTeller for lines of
 * maths) from the ink backup. The app only reads it, to offer a reading as the text of
 * the note, answer, question or Before part it was read from ([KeepTextScreen]).
 *
 * Readings are found by the picture they were read from: every pen page has a file name
 * of its own. A reading counts only while the Boox still has that picture and it is no
 * newer than the reading (an answer written again keeps its file name).
 */
class Readings private constructor(private val byPicture: Map<String, Reading>, private val made: Long) {
    /**
     * The text, a line per line or run of lines read (maths as `$…$`), the lines the reader
     * was unsure of, and what it found that isn't text ("a sketch"). With [marks] the reading
     * is shown but not kept: keeping the text deletes the picture, and the drawing with it.
     */
    class Reading(val text: String, val unsure: List<String>, val marks: List<String> = emptyList()) {
        val keepable get() = marks.isEmpty()
    }

    /** The reading of [c]'s handwriting, when [c] is handwriting only and the reading is of its picture as it is. */
    fun of(tree: Tree, c: Content?): Reading? {
        if (c == null || c.ink.isBlank() || c.text.isNotBlank()) return null
        val r = byPicture[Tree.name(c.ink)] ?: return null
        val m = tree.modified(c.ink)
        return if (m == 0L || m > made) null else r
    }

    companion object {
        private val NONE = Readings(emptyMap(), 0)

        fun load(tree: Tree, e: ShelfEntry): Readings {
            val path = "${e.box}/${e.slug}.ink.json"
            val o = tree.readText(path)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return NONE
            val m = HashMap<String, Reading>()
            for (list in listOf("entries", "before")) o.optJSONArray(list)?.let { a ->
                for (i in 0 until a.length()) {
                    val x = a.optJSONObject(i) ?: continue
                    val pic = Tree.name(x.optString("picture"))     // empty for writing on the page itself
                    if (pic.isBlank() || x.optString("by") == "boox") continue
                    reading(x)?.let { m[pic] = it }
                }
            }
            return Readings(m, tree.modified(path))
        }

        private fun reading(x: JSONObject): Reading? {
            val a = x.optJSONArray("read") ?: return null
            val lines = ArrayList<String>()
            val unsure = ArrayList<String>()
            val marks = ArrayList<String>()
            for (i in 0 until a.length()) {
                val r = a.optJSONObject(i) ?: continue
                val t = r.optString("text").trim()
                // marks ("a sketch", "a squiggle, not read") are not text: noted, not kept
                val line = when (r.optString("kind")) { "text" -> t; "math" -> "\$$t\$"; else -> { if (t.isNotBlank()) marks.add(t); "" } }
                if (t.isBlank() || line.isBlank()) continue
                lines.add(line)
                if (r.optBoolean("unsure")) unsure.add(line)
            }
            return if (lines.isEmpty()) null else Reading(lines.joinToString("\n"), unsure, marks)
        }
    }
}

/**
 * Keep what the laptop read as the text, and let the handwriting go: your writing above,
 * the reading below to correct, and Keep text. [item] is an item's id ([part] "body" or
 * "answer"), or "before" for a part of the Before page. The picture is deleted on the
 * Boox; the laptop's backup keeps it in its Syncthing trash (`.stversions`).
 */
class KeepTextScreen(a: MainActivity, private val entry: ShelfEntry, private val item: String, private val part: String) : Screen(a) {
    private var typed: String? = null

    private fun contentOf(s: Source): Content? =
        if (item == "before") s.before?.parts?.get(part)
        else s.items.firstOrNull { it.id == item }?.let { if (part == "answer") it.answer else it.body }

    override fun view(): View {
        val c = contentOf(Study.load(tree, entry))
        val r = Readings.load(tree, entry).of(tree, c)
        val title = if (item == "before") Reflection.BEFORE[part] ?: "Before reading" else entry.title
        if (r != null && !r.keepable) {
            val top = Ui.topBar(a, title, "Keep as text", { a.onBackPressed() })
            return Ui.screen(a, top, Ui.padded(a, Ui.text(a, "This page also has ${r.marks.joinToString(", ")}, which text " +
                "can't hold: it stays handwriting.", 19f, Type.serifItalic), 20f, 20f))
        }
        if (c == null || r == null) {
            val top = Ui.topBar(a, title, "Keep as text", { a.onBackPressed() })
            return Ui.screen(a, top, Ui.padded(a, Ui.text(a, "Nothing to keep here: it is text already, " +
                "or the laptop hasn't read this handwriting.", 19f, Type.serifItalic), 20f, 20f))
        }
        val top = Ui.topBar(a, title, "Keep as text", { a.onBackPressed() },
            Ui.btn(a, "Keep text", primary = true, small = true) { keep() })
        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(a, 20f)
            setPadding(p, Ui.dp(a, 14f), p, p)
        }
        col.addView(Ui.label(a, "Your handwriting"))
        col.addView(inkPicture(a, loadBitmap(tree, c.ink, a.resources.displayMetrics.widthPixels), Int.MAX_VALUE)
            .apply { setPadding(0, Ui.dp(a, 6f), 0, Ui.dp(a, 14f)) })
        col.addView(Ui.rule(a))
        col.addView(Ui.label(a, "Read on the laptop · correct it here").apply { setPadding(0, Ui.dp(a, 12f), 0, 0) })
        col.addView(EditText(a).apply {
            setText(typed ?: r.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            typeface = Type.serif
            gravity = Gravity.TOP or Gravity.START
            setBackgroundColor(Ui.PAPER)
            setTextColor(Ui.INK)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { typed = s?.toString() ?: "" }
            })
        })
        if (r.unsure.isNotEmpty())
            col.addView(Ui.meta(a, "The reader was unsure of: " + r.unsure.joinToString(" · "), 12.5f)
                .apply { setPadding(0, Ui.dp(a, 8f), 0, 0) })
        col.addView(Ui.meta(a, "Keep text puts this text in place of the handwriting and deletes its picture here. " +
            "The laptop's backup keeps a copy in its trash.", 12.5f).apply { setPadding(0, Ui.dp(a, 8f), 0, 0) })
        return Ui.screen(a, top, ScrollView(a).apply { addView(col); a.pen.watchScroll(this) })
    }

    private fun keep() {
        val s = Study.load(tree, entry)
        val c = contentOf(s)
        val r = Readings.load(tree, entry).of(tree, c)
        val text = (typed ?: r?.text).orEmpty().trim()
        if (c == null || c.ink.isBlank()) { a.toast("It changed meanwhile: nothing kept"); a.pop(); return }
        if (r != null && !r.keepable) { a.toast("It has a drawing: it stays handwriting"); a.pop(); return }
        if (text.isBlank()) { a.toast("The text is empty: nothing kept"); return }
        val kept = Content(text, "", Content.RECOGNIZED)
        if (item == "before") s.before?.parts?.set(part, kept)
        else s.items.firstOrNull { it.id == item }?.let { if (part == "answer") it.answer = kept else it.body = kept }
        Study.save(tree, s)
        Study.dropInk(tree, c.ink)
        a.toast("Kept as text; its handwriting is gone from the Boox")
        a.pop()
    }
}
