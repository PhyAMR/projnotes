package org.phuniverse.projnotes.boox

import android.util.Log
import org.json.JSONObject

/**
 * Questions and answers written on the laptop (`notes-boox ask / answer`, folio), in
 * `_boox/laptop.json`. The laptop writes that file (atomically); the app only reads it
 * (Tree refuses to write it).
 *
 * A laptop question joins its source's questions (origin "laptop"), and a laptop note (kind
 * "note": a to-do for a project, say) its notes, never reviewed; a laptop answer answers
 * a question, the Boox's own or a laptop one, and its reviews then start from the answer's
 * date (Review.plan starts from `answered` when there are no attempts). Each is taken in
 * once: the source's data keeps what was taken (`laptopTaken`: "q:<id>" per question,
 * "<id>@<date>" per answer), so a question deleted on the Boox doesn't come back, an answer
 * changed on the Boox isn't overwritten, and a new answer from the laptop (a new date) is
 * taken in again.
 *
 * A laptop highlight marks the passage a question comes from: the app adds it to the
 * source's highlights (origin "laptop", the Boox's data being the app's to write) and moves
 * the questions it names onto it, so they open from the page like questions on your own
 * highlights. A question the Boox already put on a highlight stays there. Taken in once
 * ("h:<id>"), so a highlight deleted on the Boox doesn't come back.
 *
 *     {"version": 1, "written": "…", "sources": {"<slug>": {
 *        "highlights": [ <shaped like Highlight.json(), origin "laptop">, plus
 *                        "questions": ["<question id>", …] ],
 *        "questions": [ <shaped like Item.json(), origin "laptop", kind "question" or "note"> ],
 *        "answers": [ {"id": "<question id>", "text": "…", "date": "2026-12-08"} ] }}}
 */
object Laptop {
    const val PATH = "_boox/laptop.json"
    private const val TAG = "BooxLaptop"

    /** Take one source's part of the file into [s] (in memory); true when something changed. */
    fun takeIn(s: Source, part: JSONObject): Boolean {
        var changed = false
        // highlights first: a question sent with its highlight then finds it
        val hs = part.optJSONArray("highlights")
        if (hs != null) for (i in 0 until hs.length()) {
            val o = hs.optJSONObject(i) ?: continue
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: continue
            val key = "h:$id"
            if (key in s.laptopTaken) continue
            val h = runCatching { Highlight.of(o) }.onFailure { Log.w(TAG, "highlight $id", it) }.getOrNull()
                ?.takeIf { it.rects.isNotEmpty() } ?: continue
            if (s.highlights.none { it.id == id })
                s.highlights.add(Highlight(h.id, h.page, h.rects, h.text, h.created, h.block, h.latex, h.number, "laptop"))
            val names = o.optJSONArray("questions")
            if (names != null) for (j in 0 until names.length()) {
                val k = s.items.indexOfFirst { it.id == names.optString(j) }
                if (k < 0) continue
                val q = s.items[k]
                if (q.highlight.isNotBlank()) continue
                s.items[k] = Item(q.id, q.kind, h.page, h.bounds(), h.text, q.passageImg, q.created, q.body,
                    q.answer, q.answered, q.status, h.id, q.origin)
            }
            s.laptopTaken.add(key)
            changed = true
        }
        val qs = part.optJSONArray("questions")
        if (qs != null) for (i in 0 until qs.length()) {
            val o = qs.optJSONObject(i) ?: continue
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: continue
            val key = "q:$id"
            if (key in s.laptopTaken) continue
            if (s.items.none { it.id == id }) {
                val q = runCatching { Item.of(o) }.onFailure { Log.w(TAG, "question $id", it) }.getOrNull() ?: continue
                // its passage's highlight may have gone on the Boox: then it is a question of its page and passage
                val hl = q.highlight.takeIf { h -> h.isNotBlank() && s.highlights.any { it.id == h } } ?: ""
                val note = q.kind == "note"
                s.items.add(Item(q.id, if (note) "note" else "question", q.page, q.rect, q.passage, q.passageImg,
                    q.created, q.body, if (note) null else q.answer, if (note) "" else q.answered,
                    if (note) "note" else q.status.ifBlank { "open" }, hl, "laptop"))
            }
            s.laptopTaken.add(key)
            changed = true
        }
        val ans = part.optJSONArray("answers")
        if (ans != null) for (i in 0 until ans.length()) {
            val o = ans.optJSONObject(i) ?: continue
            val id = o.optString("id")
            val text = o.optString("text").trim()
            val date = o.optString("date").take(10)
            if (id.isBlank() || text.isEmpty() || date.isBlank()) continue
            val key = "$id@$date"
            if (key in s.laptopTaken) continue
            // a question deleted on the Boox has nothing to answer
            val q = s.items.firstOrNull { it.id == id && it.isQuestion } ?: continue
            q.answer = Content(text, "", Content.TYPED)
            q.status = "answered"
            q.answered = date
            s.laptopTaken.add(key)
            changed = true
        }
        return changed
    }

    /** Take the whole file into the sources it names; saves those that changed and returns how many. */
    fun take(tree: Tree): Int {
        val text = tree.readText(PATH) ?: return 0
        val o = runCatching { JSONObject(text) }.onFailure { Log.w(TAG, "could not read $PATH", it) }.getOrNull() ?: return 0
        if (o.optInt("version", 1) != 1) { Log.w(TAG, "$PATH: unknown version ${o.optInt("version")}"); return 0 }
        val parts = o.optJSONObject("sources") ?: return 0
        val sources = Study.all(tree, withHidden = true).associateBy { it.slug }  // hidden ones still take them in
        var n = 0
        for (slug in parts.keys()) {
            val part = parts.optJSONObject(slug) ?: continue
            val s = sources[slug] ?: run { Log.i(TAG, "$PATH names $slug, which the Boox doesn't have"); null } ?: continue
            if (takeIn(s, part)) {
                runCatching { Study.save(tree, s) }.onSuccess { n++ }.onFailure { Log.w(TAG, "could not save $slug", it) }
            }
        }
        if (n > 0) Log.i(TAG, "took in what the laptop wrote for ${plural(n, "source")}")
        return n
    }
}
