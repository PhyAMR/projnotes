package org.phuniverse.projnotes.boox

/**
 * References in a page's text, and what they point to, as in sioyek's smart jump: tap
 * "Figure 4.4", "Table 2", "Eq. (3.12)", "(3.12)", "Theorem 2.1", "§ 3.2", "[12]" or
 * "Levins (1970a)" and the reader finds the caption, the equation's number, the heading or
 * the bibliography entry by its text. So it works on PDFs without links, scans with a text
 * layer included. Where the PDF does have a link, its target page narrows the search.
 *
 * Plain text work, no Android: a page's text in (as Pdfium gives it, one character per
 * index, lines ending in CR LF), a page and a character range out.
 */
object Refs {
    enum class Kind { FIGURE, TABLE, EQUATION, NAMED, CITE, AUTHOR_YEAR }

    /**
     * A reference under a tap; [lo]..[hi] are its characters on the tapped page. [quiet]:
     * when nothing is found the tap is an ordinary tap (a bare "(2)" is often a list item).
     */
    class Ref(
        val kind: Kind, val label: String, val key: String, val lo: Int, val hi: Int,
        val word: String = "", val author: String = "", val coauthor: String = "",
        val year: String = "", val suffix: String = "", val quiet: Boolean = false,
    )

    /** Where a reference points: a page and a character range on it; [score] ranks candidates. */
    class Hit(val page: Int, val lo: Int, val hi: Int, val score: Int = 0)

    // ------------------------------------------------------------------ the tapped reference
    private const val NUM = """\d+(?:\s?[.\-–]\s?\d+)*[a-z]?"""
    private val FIG = Regex("""(?<!\p{L})(Fig(?:ure)?s?\.?|FIG(?:URE)?S?\.?)\s*($NUM)""")
    private val TAB = Regex("""(?<!\p{L})(Tables?|TABLES?)\s*($NUM)""")
    private val EQ = Regex("""(?<!\p{L})(Eqs?\.?|Equations?|EQ\.?)\s*\(?\s*($NUM)\s*\)?""")
    private val NAMED_WORDS = "Theorem|Lemma|Proposition|Corollary|Definition|Example|Exercise|Remark|Conjecture|" +
        "Problem|Algorithm|Assumption|Claim|Hypothesis|Chapter|Section|Appendix|Box"
    private val NAMED = Regex("""(?<!\p{L})($NAMED_WORDS)s?\s+(\d+(?:\s?\.\s?\d+)*|[IVX]{1,5}|[A-Z](?:\.\d+)*)(?![\p{L}\d])""",
        RegexOption.IGNORE_CASE)
    private val SECT = Regex("""§\s*(\d+(?:\s?\.\s?\d+)*)""")
    private val BRACKET = Regex("""\[([^\[\]\r\n]{1,80})]""")
    private val PAREN = Regex("""\(\s*(\d{1,3}(?:\s?\.\s?\d{1,3}){0,2}[a-z]?)\s*\)""")
    private val YEAR = Regex("""(?<![\d\p{L}])(1[5-9]\d\d|20\d\d)(?:([a-z])(?![\p{L}])|\s([a-z])(?=\s?[,;)\]]))?(?![\d\p{L}])""")
    private val TOKEN = Regex("""\p{L}[\p{L}'’\-]*\.?|\d{4}\s?[a-z]?|[(),;&]""")
    private val JOINERS = setOf("and", "et", "al.", "al", "&", "und", "y", "e")
    private val PARTICLES = setOf("de", "den", "der", "van", "von", "la", "le", "du", "da", "di", "del", "st.", "st", "mac", "ten", "ter")
    private val NOT_NAMES = setOf("In", "The", "By", "From", "Since", "Until", "After", "Before", "During", "About", "And",
        "Of", "On", "At", "For", "See", "Also", "As", "To", "A", "An", "This", "That", "These", "Those", "Table", "Figure",
        "Fig.", "Chapter", "Section", "Eq.", "Equation", "Theorem", "Page", "Vol.", "No.", "In:")

    private fun isBreak(c: Char) = c == '\r' || c == '\n'
    fun lineStart(t: String, i: Int): Int { var k = i.coerceIn(0, t.length); while (k > 0 && !isBreak(t[k - 1])) k--; return k }
    fun lineEnd(t: String, i: Int): Int { var k = i.coerceIn(0, t.length); while (k < t.length && !isBreak(t[k])) k++; return k }

    private fun norm(key: String) = key.replace(Regex("""\s"""), "").replace('–', '-')

    /** The reference whose characters include [at] (the line before and after give context), or null. */
    fun parse(text: String, at: Int): Ref? {
        if (at !in text.indices) return null
        var s = lineStart(text, at)
        while (s > 0 && isBreak(text[s - 1])) s--
        s = maxOf(lineStart(text, s), at - 240, 0)
        var e = lineEnd(text, at)
        while (e < text.length && isBreak(text[e])) e++
        e = minOf(lineEnd(text, e), at + 240, text.length)
        val ctx = text.substring(s, e).replace('\r', ' ').replace('\n', ' ')
        val t = at - s
        val found = ArrayList<Ref>()
        fun add(r: Ref) { if (t in (r.lo - s)..(r.hi - s)) found.add(r) }

        for (m in FIG.findAll(ctx)) add(Ref(Kind.FIGURE, "Figure ${norm(m.groupValues[2])}", norm(m.groupValues[2]),
            s + m.range.first, s + m.range.last))
        for (m in TAB.findAll(ctx)) add(Ref(Kind.TABLE, "Table ${norm(m.groupValues[2])}", norm(m.groupValues[2]),
            s + m.range.first, s + m.range.last))
        for (m in EQ.findAll(ctx)) add(Ref(Kind.EQUATION, "(${norm(m.groupValues[2])})", norm(m.groupValues[2]),
            s + m.range.first, s + m.range.last))
        for (m in NAMED.findAll(ctx)) {
            val key = norm(m.groupValues[2])
            if (key[0].isLetter() && !key[0].isUpperCase()) continue
            val w = m.groupValues[1].lowercase().replaceFirstChar { it.uppercase() }
            add(Ref(Kind.NAMED, "$w $key", key, s + m.range.first, s + m.range.last, word = w))
        }
        for (m in SECT.findAll(ctx)) add(Ref(Kind.NAMED, "§ ${norm(m.groupValues[1])}", norm(m.groupValues[1]),
            s + m.range.first, s + m.range.last, word = "Section"))
        for (m in BRACKET.findAll(ctx)) {
            // [3], [3, 7], [3-5], [Smi19]: the item under the tap, or the nearest one
            val inner = m.groupValues[1]
            val base = m.range.first + 1
            val items = Regex("""[^,;]+""").findAll(inner).map { it.range to it.value.trim() }.filter { it.second.isNotEmpty() }.toList()
            if (items.isEmpty()) continue
            if (!items.all { (_, v) -> v.matches(Regex("""\d{1,4}(\s?[-–]\s?\d{1,4})?""")) || v.matches(Regex("""[A-Za-z][A-Za-z+]{0,8}\d{2,4}[a-z]?""")) })
                continue
            if (t !in m.range) continue
            val (_, v) = items.minBy { (r, _) -> minOf(kotlin.math.abs(base + r.first - t), kotlin.math.abs(base + r.last - t)) }
            val parts = v.split(Regex("""\s?[-–]\s?"""))
            // in a range the number nearest the tap; a range's first number otherwise
            val key = if (parts.size == 2) {
                val split = base + inner.indexOf(v) + v.indexOfFirst { it == '-' || it == '–' }
                if (t > split) parts[1] else parts[0]
            } else v
            found.add(Ref(Kind.CITE, "[$key]", key, s + m.range.first, s + m.range.last))
        }
        for (m in PAREN.findAll(ctx)) add(Ref(Kind.EQUATION, "(${norm(m.groupValues[1])})", norm(m.groupValues[1]),
            s + m.range.first, s + m.range.last, quiet = true))
        for (m in YEAR.findAll(ctx)) authorYear(ctx, m)?.let { (from, author, coauthor) ->
            val suffix = m.groupValues[2].ifEmpty { m.groupValues[3] }
            add(Ref(Kind.AUTHOR_YEAR, "$author ${m.groupValues[1]}$suffix", m.groupValues[1] + suffix, s + from, s + m.range.last,
                author = author, coauthor = coauthor, year = m.groupValues[1], suffix = suffix))
        }
        // the tightest reference around the tap; a worded one before a bare number in brackets
        return found.minWithOrNull(compareBy<Ref>({ it.quiet }, { it.hi - it.lo }))
    }

    /** The author of a year in the text ("Levins (1970a)", "(MacArthur and Wilson, 1967)"): start, first author, second author. */
    private fun authorYear(ctx: String, m: MatchResult): Triple<Int, String, String>? {
        val from = maxOf(0, m.range.first - 120)
        val toks = TOKEN.findAll(ctx.substring(from, m.range.first)).toList().asReversed()
        var surname: String? = null
        var start = -1
        var second = ""
        var joined = false
        var seen = 0
        var i = 0
        while (i < toks.size && seen < 12) {
            val tk = toks[i]; val v = tk.value; i++; seen++
            if (v in setOf("(", ",", ";", ")") || v.first().isDigit()) { if (surname != null && v != ",") break; continue }
            if (v.lowercase() in JOINERS) { if (surname != null) joined = true; continue }
            val w = v.removeSuffix("’s").removeSuffix("'s").removeSuffix(".")
            if (!w.first().isUpperCase() || w.length < 2) break
            if (surname == null) {
                if (v in NOT_NAMES) return null
                surname = w; start = from + tk.range.first
                // a particle belongs to the name: "Den Boer", "St. Amant"
                while (i < toks.size && toks[i].value.lowercase() in PARTICLES) {
                    surname = toks[i].value + " " + surname; start = from + toks[i].range.first; i++
                }
            } else if (joined) {
                // "MacArthur and Wilson": the bibliography is ordered by the first author
                second = surname!!; surname = w; start = from + tk.range.first; joined = false
            } else break
        }
        val s = surname ?: return null
        if (s in NOT_NAMES) return null
        return Triple(start, s, second)
    }

    // ------------------------------------------------------------------ its target
    private fun keyPattern(key: String) = key.split(Regex("""[.\-–]""")).joinToString("""\s?[.\-–]\s?""") { Regex.escape(it) }
    private fun namePattern(name: String) = name.split(Regex("""\s+""")).joinToString("""\s+""") { part ->
        part.split("-").joinToString("""-\s?""") { Regex.escape(it) }
    }
    private val BIB_HEAD = Regex("""(?im)^[ \t]*(references|bibliography|literature cited|works cited|sources|notes and references)[ \t]*$""")

    private val NUMBER_WORDS = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen", "twenty")
    private val SMALL = setOf("a", "an", "and", "of", "the", "in", "on", "for", "to", "with", "by", "at", "or", "its", "as", "de", "la")
    private val WORD = Regex("""\p{L}[\p{L}'’\-]*""")

    /** A numbered heading's title ("3.2 Local stability"): a few words, no sentence punctuation. */
    private fun shortHeading(rest: String) = rest.trim().let {
        it.isNotEmpty() && WORD.findAll(it).count() <= 10 && !Regex("""[,;:]|\.\s""").containsMatchIn(it)
    }

    /** The rest of a heading's line reads like a title: no lowercase word but the small ones. */
    private fun titleLike(rest: String) = WORD.findAll(rest).none { it.value[0].isLowerCase() && it.value.lowercase() !in SMALL }

    /**
     * Find what [ref] (on page [page] of [count]) points to. [text] gives a page's text.
     * [dest], from a link, is where the PDF says it points: searched first.
     */
    fun find(ref: Ref, page: Int, count: Int, text: (Int) -> String?, dest: Int? = null): Hit? {
        val pages = (0 until count)
        /** Matches of [re] on [only], scored by [score] (null drops one); a hit runs to the end of its line. */
        fun cands(re: Regex, only: Iterable<Int> = pages, score: (String, MatchResult) -> Int? = { _, _ -> 0 }): List<Hit> = only.flatMap { p ->
            val t = text(p) ?: return@flatMap emptyList()
            re.findAll(t).mapNotNull { m ->
                val lo = m.range.first
                if (p == page && lo <= ref.hi && m.range.last >= ref.lo) return@mapNotNull null   // the reference itself
                val sc = score(t, m) ?: return@mapNotNull null
                Hit(p, lo, lineEnd(t, m.range.last) - 1, sc)
            }.toList()
        }
        fun rest(t: String, m: MatchResult) = t.substring(m.range.last + 1, lineEnd(t, m.range.last + 1))
        // the link's page first, then the best score, then the nearest page; [after] breaks ties towards later pages
        fun nearest(hs: List<Hit>, after: Boolean): Hit? = hs.minWithOrNull(compareBy<Hit>(
            { if (dest != null && it.page == dest) 0 else 1 },
            { -it.score },
            { kotlin.math.abs(it.page - page) },
            { if ((it.page >= page) == after) 0 else 1 }))
        val k = keyPattern(ref.key)
        return when (ref.kind) {
            Kind.FIGURE, Kind.TABLE -> {
                val w = if (ref.kind == Kind.FIGURE) """Fig(?:ure)?\.?|FIG(?:URE)?\.?""" else """Table|TABLE"""
                // a caption starts its line, best followed by a stop: "FIGURE 4.4. Changes in…", "Table 2:"
                nearest(cands(Regex("""(?m)^[ \t]*(?:$w)\s*$k(?![\d])""")) { t, m ->
                    if (rest(t, m).trimStart().let { it.isEmpty() || it[0] in ".:—–-|" }) 2 else 0
                }, after = true)
                    ?: dest?.let { d -> nearest(cands(Regex("""(?<!\p{L})(?:$w)\s*$k(?![\d])"""), listOf(d)), true) }
            }
            Kind.EQUATION -> {
                // an equation's number sits at the end of its line, or alone on it; "of equation (4.9)" is prose
                val re = Regex("""(?m)(\(\s*$k\s*\)[ \t]*$|^[ \t]*\(\s*$k\s*\))""")
                nearest(cands(re) { t, m ->
                    val ls = lineStart(t, m.range.first)
                    val before = t.substring(ls, m.range.first)
                    val after = rest(t, m).trim()
                    when {
                        before.isBlank() && after.isEmpty() -> 3
                        Regex("""\p{Ll}{3,}[ \t]*$""").containsMatchIn(before) -> null
                        after.isEmpty() -> 2
                        else -> 1
                    }
                }.map { h -> text(h.page)!!.let { t -> Hit(h.page, lineStart(t, h.lo), lineEnd(t, h.lo) - 1, h.score) } }, after = false)
            }
            Kind.NAMED -> {
                val w = Regex.escape(ref.word)
                val structural = ref.word in setOf("Chapter", "Section", "Appendix", "Part", "Box")
                // "CHAPTER THREE" as well as "Chapter 3"
                val spelled = NUMBER_WORDS.getOrNull(ref.key.toIntOrNull() ?: -1)?.let { "|$it" } ?: ""
                val heading = Regex("""(?im)^[ \t]*$w\s+(?:$k$spelled)(?![\p{L}\d])""")
                // "Theorem 2.1." or "Theorem 2.1 (Lyapunov)"; "Chapter 5 applies…" is prose; a heading
                // alone on its line ("Chapter 2", then the title) beats one with its title beside it
                val hs = cands(heading) { t, m ->
                    val r = rest(t, m).trimStart()
                    if (structural) { if (r.isBlank()) 2 else if (r.trim() != "." && titleLike(r)) 1 else null }
                    else if (r.isEmpty() || r[0] in ".:(—–") 1 else null
                }
                // "3.2 Local stability", or "3.2" with the title on the next line
                val numbered = if (ref.word == "Section" && ref.key.contains('.'))
                    cands(Regex("""(?m)^[ \t]*$k\.?(?:[ \t]+(?=\p{Lu})|[ \t]*$)""")) { t, m ->
                        val r = rest(t, m)
                        if (r.isNotBlank()) { if (shortHeading(r)) 0 else null }
                        else if (shortHeading(nextLine(t, m.range.last + 1))) 0 else null
                    } else emptyList()
                val all = notRunningHeads(hs + numbered, text)
                // a chapter opens once, before its running heads and mentions: the first one
                if (ref.word == "Chapter") all.minWithOrNull(compareBy<Hit>({ if (dest != null && it.page == dest) 0 else 1 }, { -it.score }, { it.page }))
                else nearest(all, after = false)
            }
            Kind.CITE -> {
                val bracketed = cands(Regex("""(?m)^[ \t]*\[\s*$k\s*]"""))
                if (bracketed.isNotEmpty()) return nearest(bracketed, after = true)
                // "12. Author …" in a numbered reference list, on or after a References heading
                if (!ref.key.all { it.isDigit() }) return null
                val bib = bibPages(count, text)
                if (bib.isEmpty()) null else nearest(cands(Regex("""(?m)^[ \t]*$k\.[ \t]+\p{Lu}"""), bib), after = true)
            }
            Kind.AUTHOR_YEAR -> authorYearEntry(ref, page, count, text, dest)
        }
    }

    /** The next line with something on it, after index [i]. */
    private fun nextLine(t: String, i: Int): String {
        var k = lineEnd(t, i)
        while (k < t.length && (isBreak(t[k]) || t[k] == ' ')) k++
        return t.substring(k, lineEnd(t, k))
    }

    /** Drop lines that repeat on three pages or more: running heads ("CHAPTER 2. MODELS"). */
    private fun notRunningHeads(hs: List<Hit>, text: (Int) -> String?): List<Hit> {
        val line = { h: Hit -> text(h.page)?.let { t -> t.substring(lineStart(t, h.lo), lineEnd(t, h.lo)).trim().lowercase() } ?: "" }
        val pagesOf = hs.groupBy(line).mapValues { (_, v) -> v.map { it.page }.distinct().size }
        return hs.filter { (pagesOf[line(it)] ?: 0) < 3 }
    }

    /** Pages from a References or Bibliography heading on, up to 40 pages. */
    private fun bibPages(count: Int, text: (Int) -> String?): List<Int> {
        val heads = (0 until count).filter { p -> text(p)?.let { BIB_HEAD.containsMatchIn(it) } == true }
        return heads.flatMap { it until minOf(count, it + 40) }.distinct()
    }

    /** A line that starts a bibliography entry: "Gardner , M. R.", "den Boer, P. J.", "St. Amant, J." */
    private val ENTRY = Regex("""^[ \t]*(?:\p{Ll}{1,4}\s+)?\p{Lu}[\p{L}'’.\-]+(?:\s+[\p{L}'’.\-]+){0,2}\s*,\s*\p{Lu}""")

    /** A bibliography entry: a line starting "Surname, I." with the year (and its letter) in the entry. */
    private fun authorYearEntry(ref: Ref, page: Int, count: Int, text: (Int) -> String?, dest: Int?): Hit? {
        val name = namePattern(ref.author)
        val start = Regex("""(?m)^[ \t]*(?iu:$name)\s*(?:,\s*\p{Lu}|\s+\p{Lu}\.)""")
        val yearRe = Regex("""(?<!\d)${ref.year}(?![\d])""")
        val withSuffix = if (ref.suffix.isNotEmpty()) Regex("""(?<!\d)${ref.year}\s?${ref.suffix}(?![\p{L}\d])""") else null
        val cs = ArrayList<Hit>()
        for (p in 0 until count) {
            val t = text(p) ?: continue
            for (m in start.findAll(t)) {
                // the entry: this line and the lines after it, up to the next entry (at most four)
                var e = lineEnd(t, m.range.first)
                for (n in 0 until 4) {
                    var nx = e
                    while (nx < t.length && isBreak(t[nx])) nx++
                    if (nx >= t.length) break
                    val next = t.substring(nx, lineEnd(t, nx))
                    if (next.isBlank() || ENTRY.containsMatchIn(next)) break
                    e = lineEnd(t, nx)
                }
                val entry = t.substring(m.range.first, e)
                if (!yearRe.containsMatchIn(entry)) continue
                var score = 0
                if (withSuffix != null) score += if (withSuffix.containsMatchIn(entry)) 4 else -4
                if (ref.coauthor.isNotEmpty() && entry.contains(ref.coauthor, ignoreCase = true)) score += 2
                if (p == dest) score += 8
                cs.add(Hit(p, m.range.first, e - 1, score))
            }
        }
        return cs.maxWithOrNull(compareBy<Hit>({ it.score }, { if (it.page >= page) 1 else 0 },
            { -kotlin.math.abs(it.page - page) }))
    }
}
