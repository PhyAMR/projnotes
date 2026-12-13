"""One note per source: the reading card, with what the Boox and your ink say in it.

A source you read on the Boox has one Norg file, its reading card
(``<community>/readings/<name>.norg``). Your sections in it are yours: nothing
here touches them. Two sections at its end are written by programs, each from
its heading to the next top-level heading:

- ``* From the Boox``: what you wrote on the Boox (Before and After pages,
  notes, questions, answers), made on the laptop from the app's data
  (``<community>/boox/<slug>.json``) and the PDF's layout, in the format the
  app's sheet had (``Study.sheet`` in Study.kt, ported line by line below),
  except that an open question is always a ``( )`` todo (``OPEN``).
  ``notes-boox sync`` writes it; ``notes-ocr all`` runs that every 15 minutes.
- ``* From your ink``: what ``notes-ocr`` read from your handwriting. The ink
  worker keeps it in ``<slug>.ink.json`` (``norg``), and it is copied here.

A section is rewritten only when what it says changes. Text you wrote in one
by hand since it was last written is kept first in
``~/.local/state/notes-file/rescued/`` (with a notification), never dropped.
The Boox's own sheets (``<slug>.norg`` next to the PDF) and the ink sheets
(``<slug>.ink.norg``) were merged into the cards on 2026-12-13; Syncthing no
longer takes them in (``/*/boox/*.norg`` in ``.stignore``).
"""
from __future__ import annotations

import fcntl
import hashlib
import json
import os
import re
import struct
import time
from pathlib import Path

import notesys as ns

BOOX = "From the Boox"
INK = "From your ink"
NOTE = {
    BOOX: "Rewritten by notes-boox from what you write on the Boox; write in your own sections, not here.",
    INK: "Rewritten by notes-ocr from your handwriting on the Boox (it can misread); write in your own sections, not here.",
}
ORDER = [BOOX, INK]                      # their order at the end of the card
STATE_NAME = "cards.json"                # what was last written in each section (its hash)
RESCUED = ns.STATE / "rescued"
LOCK = ns.STATE / "cards.lock"

# ---------------------------------------------------------------- the Boox's sheet, ported from Study.kt

HANDWRITTEN = "(handwritten, on the Boox)"   # handwriting stays on the Boox: the sheet says where it is
BEFORE = {"kind": "What kind of text", "gist": "What it is about, in one sentence",
          "order": "How it is ordered: its main parts"}
AFTER = {"outline": "The whole, from memory: its parts in order", "claim": "The claim",
         "method": "The method", "unclear": "What I don't get"}
LAYOUT_FORMAT = "notes-ocr layout"
# An open question's mark. The app's sheet wrote "(?)" when the PDF had a layout, "( )" when it
# hadn't; "( )" everywhere keeps every open question in Neovim's todo picker (and in
# ns.open_tasks), as the 119 written without a layout were until 2026-12-13.
OPEN = "( ) "
_JAVA_SPACE = re.compile(r"[ \t\n\x0b\f\r]+")   # Kotlin's \s, which leaves no-break spaces alone


def _f32(x: object) -> float:
    """Round a number as the app's ``Float`` does, so boxes compare the same.

    Parameters
    ----------
    x : object
        A number from the JSON.

    Returns
    -------
    float
        The nearest 32-bit float.
    """
    return struct.unpack("f", struct.pack("f", float(x)))[0]


def _rect(a: object) -> list[float] | None:
    """Read a ``[x0, y0, x1, y1]`` box, as ``RectF``.

    Parameters
    ----------
    a : object
        The JSON value.

    Returns
    -------
    list of float or None
        The box, None when it isn't one.
    """
    if not isinstance(a, list) or len(a) < 4:
        return None
    try:
        return [_f32(v) for v in a[:4]]
    except (TypeError, ValueError):
        return None


def _s(o: dict, key: str) -> str:
    """Read a string as ``optString`` does: missing or null is empty.

    Parameters
    ----------
    o : dict
        A JSON object.
    key : str
        The key.

    Returns
    -------
    str
        The value as text.
    """
    v = o.get(key)
    return "" if v is None else str(v)


def _blank(t: str) -> bool:
    """Tell whether a text is blank, as Kotlin's ``isBlank``.

    Parameters
    ----------
    t : str
        The text.

    Returns
    -------
    bool
        True when it is empty or only whitespace.
    """
    return not t.strip()


def _content(o: object) -> dict | None:
    """Read what you wrote (``Content.of``): text, ink, how.

    Parameters
    ----------
    o : object
        A JSON object, or None.

    Returns
    -------
    dict or None
        ``{"text", "ink", "how"}``, None when there is none.
    """
    if not isinstance(o, dict):
        return None
    return dict(text=_s(o, "text"), ink=_s(o, "ink"), how=_s(o, "how"))


def _empty(c: dict) -> bool:
    return _blank(c["text"]) and _blank(c["ink"])


def _lines(t: str) -> list[str]:
    """Split as Kotlin's ``lines()``: at \\r\\n, \\n and \\r only.

    Parameters
    ----------
    t : str
        The text.

    Returns
    -------
    list of str
        Its lines.
    """
    return re.split(r"\r\n|\n|\r", t)


def _styled(c: dict) -> list[str]:
    """Give a text's lines for the sheet: recognized ones in Norg italic, typed ones plain.

    Parameters
    ----------
    c : dict
        A content.

    Returns
    -------
    list of str
        Its lines, trimmed; ``/…/`` around each when the Boox read it from your
        handwriting, unless the text has a slash of its own.
    """
    lines = [l.strip() for l in _lines(c["text"].strip())]
    if c["how"] == "recognized" and "/" not in c["text"]:
        return [f"/{l}/" if l else l for l in lines]
    return lines


def _one_line(t: str) -> str:
    return _JAVA_SPACE.sub(" ", t).strip()


def _items(data: dict) -> list[dict]:
    """Read the notes and questions (``Item.of``); one without an id, kind or page is skipped, as there.

    Parameters
    ----------
    data : dict
        The app's data for a source.

    Returns
    -------
    list of dict
        Items in the data's order.
    """
    out = []
    for o in data.get("items") or []:
        if not isinstance(o, dict) or not isinstance(o.get("id"), str) or not isinstance(o.get("kind"), str):
            continue
        try:
            page = int(o["page"])
        except (KeyError, TypeError, ValueError):
            continue
        out.append(dict(id=o["id"], kind=o["kind"], page=page, rect=_rect(o.get("rect")),
                        passage=_s(o, "passage"), passage_img=_s(o, "passageImg"), created=_s(o, "created"),
                        body=_content(o.get("body")) or dict(text="", ink="", how=""),
                        answer=_content(o.get("answer")), answered=_s(o, "answered"), status=_s(o, "status"),
                        highlight=_s(o, "highlight"), origin=_s(o, "origin")))
    return out


def _highlights(data: dict) -> list[dict]:
    """Read the highlights (``Highlight.of``).

    Parameters
    ----------
    data : dict
        The app's data for a source.

    Returns
    -------
    list of dict
        Highlights with ``id, page, rects, text, block, latex, number``.
    """
    out = []
    for o in data.get("highlights") or []:
        if not isinstance(o, dict) or not isinstance(o.get("id"), str) or not isinstance(o.get("rects"), list):
            continue
        try:
            page = int(o["page"])
        except (KeyError, TypeError, ValueError):
            continue
        rects = [r for r in (_rect(x) for x in o["rects"]) if r]
        block = o.get("block", -1)
        out.append(dict(id=o["id"], page=page, rects=rects, text=_s(o, "text"),
                        block=block if isinstance(block, int) else -1, latex=_s(o, "latex"), number=_s(o, "number")))
    return out


def _reflection(o: object) -> dict | None:
    """Read a Before or After page (``Reflection.of``).

    Parameters
    ----------
    o : object
        Its JSON, or None.

    Returns
    -------
    dict or None
        ``{"parts": {name: content}, "written"}``, None when there is none.
    """
    if not isinstance(o, dict) or not isinstance(o.get("parts"), dict):
        return None
    parts = {k: c for k, v in o["parts"].items() if (c := _content(v)) is not None}
    return dict(parts=parts, written=_s(o, "written"))


def _bounds(h: dict) -> list[float] | None:
    rs = h["rects"]
    if not rs:
        return None
    return [min(r[0] for r in rs), min(r[1] for r in rs), max(r[2] for r in rs), max(r[3] for r in rs)]


def _intersects(a: list[float], b: list[float]) -> bool:
    return a[0] < b[2] and b[0] < a[2] and a[1] < b[3] and b[1] < a[3]


def _overlap(a: list[float], b: list[float]) -> float:
    w = min(a[2], b[2]) - max(a[0], b[0])
    h = min(a[3], b[3]) - max(a[1], b[1])
    return w * h if w > 0 and h > 0 else 0.0


class Layout:
    """A PDF's layout as the app reads it (Layout.kt): blocks per page, titles, equations.

    Parameters
    ----------
    pages : dict
        Page number (1-based) to its blocks, each ``{"k", "kind", "box", "text", "latex", "number"}``.
    """

    def __init__(self, pages: dict[int, list[dict]]):
        self.pages = pages

    @staticmethod
    def load(pdf: Path) -> Layout | None:
        """Read ``<slug>.layout.json`` next to a shelf copy, as ``Layout.load`` does.

        Parameters
        ----------
        pdf : Path
            The shelf copy.

        Returns
        -------
        Layout or None
            None when there is none, it is not a layout, or it was made from
            another version of the PDF (its ``size`` differs).
        """
        f = pdf.with_suffix(".layout.json")
        try:
            o = json.loads(f.read_text())
        except (OSError, ValueError):
            return None
        if not isinstance(o, dict) or o.get("format") != LAYOUT_FORMAT:
            return None
        size = o.get("size", -1)
        pdf_size = pdf.stat().st_size if pdf.exists() else 0
        if isinstance(size, int) and size > 0 and pdf_size > 0 and size != pdf_size:
            return None
        pages: dict[int, list[dict]] = {}
        for p in o.get("pages") or []:
            if not isinstance(p, dict):
                continue
            blocks = []
            for b in p.get("blocks") or []:
                box = _rect(b.get("box")) if isinstance(b, dict) else None
                if box is None:
                    continue
                k = b.get("k", 0)
                blocks.append(dict(k=k if isinstance(k, int) else 0, kind=_s(b, "kind"), box=box,
                                   text=_s(b, "text"), latex=_s(b, "latex"), number=_s(b, "number")))
            n = p.get("n", 0)
            pages[n if isinstance(n, int) else 0] = blocks
        return Layout(pages)

    def page(self, i: int) -> list[dict] | None:
        """Give the blocks of the page with 0-based index ``i``.

        Parameters
        ----------
        i : int
            The page index.

        Returns
        -------
        list of dict or None
            Its blocks, None when the layout has no such page.
        """
        return self.pages.get(i + 1)

    def block_for(self, i: int, r: list[float]) -> dict | None:
        """Find the block a mark belongs to: the one it overlaps most, else the one holding its centre.

        Parameters
        ----------
        i : int
            The page index.
        r : list of float
            The mark's box.

        Returns
        -------
        dict or None
            The block.
        """
        bs = self.page(i)
        if bs is None:
            return None
        area = (r[2] - r[0]) * (r[3] - r[1])
        hits = [(b, _overlap(b["box"], r)) for b in bs if b["kind"] != "figure" or area > 0]
        hits = [h for h in hits if h[1] > 0]
        if hits:
            return max(hits, key=lambda h: h[1])[0]
        x, y = (r[0] + r[2]) / 2, (r[1] + r[3]) / 2
        return next((b for b in bs if b["box"][0] < b["box"][2] and b["box"][1] < b["box"][3]
                     and b["box"][0] <= x < b["box"][2] and b["box"][1] <= y < b["box"][3]), None)

    def title_before(self, i: int, y: float) -> str | None:
        """Give the heading a passage at height ``y`` sits under: the nearest title above it, here or earlier.

        Parameters
        ----------
        i : int
            The page index.
        y : float
            The passage's top.

        Returns
        -------
        str or None
            The title's text.
        """
        here = [b for b in self.page(i) or [] if b["kind"] == "title" and b["box"][1] <= y]
        if here:
            return max(here, key=lambda b: b["box"][1])["text"]
        for n in sorted((n for n in self.pages if n - 1 < i), reverse=True):
            ts = [b for b in self.pages[n] if b["kind"] == "title"]
            if ts:
                return max(ts, key=lambda b: b["box"][1])["text"]
        return None


def render_boox(data: dict, layout: Layout | None) -> str:
    """Write what the Boox holds for a source as the app's sheet did, without its header.

    With a layout: the Before page (and the questions asked there), the After
    page, then one heading per marked passage in page order, its words (or the
    equation's LaTeX), a link to its block, and what was written on it. Without
    one: Before, After, Highlights, Notes, Questions. Headings are top level;
    the card's section puts them one level down.

    Parameters
    ----------
    data : dict
        The app's data for the source (``<slug>.json``).
    layout : Layout or None
        The PDF's layout.

    Returns
    -------
    str
        Norg text, empty when nothing was written on the source.
    """
    out: list[str] = []
    w = out.append
    items, highlights = _items(data), _highlights(data)
    before, after = _reflection(data.get("before")), _reflection(data.get("after"))
    questions = [i for i in items if i["kind"] == "question"]

    def content(c: dict | None, ind: str) -> None:
        if c is None:
            return
        if not _blank(c["text"]):
            for line in _styled(c):
                w(ind + line + "\n")
        elif not _blank(c["ink"]):
            w(ind + HANDWRITTEN + "\n")

    def passage(it: dict, ind: str) -> None:
        if not _blank(it["passage"]):
            w(ind + "> " + it["passage"].replace("\n", " ").strip() + "\n")
        elif not _blank(it["passage_img"]):
            w(ind + "(a passage marked on the page; its picture is on the Boox)\n")

    def reflection(title: str, r: dict | None, prompts: dict[str, str]) -> None:
        if r is None:
            return
        w(f"* {title} ({r['written']})\n")
        for k, label in prompts.items():
            c = r["parts"].get(k)
            if c is not None and not _empty(c):
                w(f"  ** {label}\n")
                content(c, "     ")
        w("\n")

    if layout is not None:
        _by_passage(data, layout, items, highlights, before, after, questions, w, out, content, reflection)
        return "".join(out)
    reflection("Before reading", before, BEFORE)
    reflection("After reading", after, AFTER)
    hs = sorted(highlights, key=lambda h: (h["page"], h["rects"][0][1] if h["rects"] else 0.0))
    if hs:
        w("* Highlights\n")
        for h in hs:
            w("  > " + h["text"].replace("\n", " ").strip() + f"\n  -- p. {h['page'] + 1}\n\n")
    notes = sorted((i for i in items if i["kind"] != "question"), key=lambda i: (i["page"], i["created"]))
    if notes:
        w("* Notes\n")
        for n in notes:
            w(f"  ** p. {n['page'] + 1}\n")
            content(n["body"], "     ")
            passage(n, "     ")
        w("\n")
    qs = sorted(questions, key=lambda i: (i["page"], i["created"]))
    if qs:
        w("* Questions\n")
        for q in qs:
            lines = [HANDWRITTEN] if _blank(q["body"]["text"]) else _styled(q["body"])
            w("  ** " + lines[0] + (" (before reading)\n" if q["origin"] == "before" else f" (p. {q['page'] + 1})\n"))
            for line in lines[1:]:
                w("     " + line + "\n")
            passage(q, "     ")
            if q["status"] == "open":
                w("     - ( ) not answered yet\n")
            elif q["status"] == "nothere":
                w("     - (_) the text does not answer this\n")
            else:
                w(f"     - (x) answered {q['answered']}\n")
                content(q["answer"], "       ")
    return "".join(out)


def _by_passage(data, layout, items, highlights, before, after, questions, w, out, content, reflection) -> None:
    """The sheet when the PDF has a layout (``sheetByPassage``); see ``render_boox``."""

    def item(it: dict, ind: str = "  ") -> None:
        q = it["kind"] == "question"
        body = it["body"]
        lines = _styled(body) if not _blank(body["text"]) else [HANDWRITTEN if not _blank(body["ink"]) else ""]
        mark = "" if not q else {"open": OPEN, "nothere": "(_) "}.get(it["status"], "(x) ")
        w(ind + "- " + mark + lines[0] + "\n")
        for line in lines[1:]:
            w(ind + "  " + line + "\n")
        if q and it["status"] == "nothere":
            w(ind + "  the text does not answer this\n")
        content(it["answer"], ind + "  ")

    # Before reading: its parts, then the questions asked before reading
    before_qs = sorted((q for q in questions if q["origin"] == "before"), key=lambda q: q["created"])
    if before is not None or before_qs:
        if before is not None:
            reflection("Before reading", before, BEFORE)
            if before_qs:
                text = "".join(out)[:-1]           # its closing blank line: the questions follow
                out[:] = [text]
                w("  ** Questions you expected it to answer\n")
                for q in before_qs:
                    item(q, "     ")
                w("\n")
        else:
            w("* Before reading\n")
            for q in before_qs:
                item(q)
            w("\n")
    reflection("After reading", after, AFTER)
    # the marked passages: highlights with what was written on them, then marks of their own
    units = []
    used: set[str] = set()
    for h in highlights:
        hb = _bounds(h)
        its = [i for i in items if (i["highlight"] == h["id"] or (
            not i["highlight"] and i["page"] == h["page"] and i["rect"] is not None and hb is not None
            and _intersects(i["rect"], hb))) and i["origin"] != "before"]
        used |= {i["id"] for i in its}
        units.append(dict(page=h["page"], rect=hb, h=h, items=its, passage=h["text"], picture=False))
    for i in items:
        if i["id"] not in used and i["origin"] != "before":
            units.append(dict(page=i["page"], rect=i["rect"], h=None, items=[i], passage=i["passage"],
                              picture=not _blank(i["passage_img"])))
    units.sort(key=lambda u: (u["page"], u["rect"][1] if u["rect"] else 2.0))
    for u in units:
        n, h = u["page"] + 1, u["h"]
        blk = layout.block_for(u["page"], u["rect"]) if u["rect"] else None
        eq = None
        if h is not None and h["block"] >= 0 and not _blank(h["latex"]):
            eq = next((b for b in layout.page(u["page"]) or [] if b["k"] == h["block"] and b["kind"] == "equation"), None)
        if eq is None and blk is not None and blk["kind"] == "equation":
            eq = blk
        latex = (eq["latex"] if eq is not None and not _blank(eq["latex"]) else None) \
            or (h["latex"] if h is not None and not _blank(h["latex"]) else None)
        if eq is not None and latex is not None:
            number = eq["number"] if not _blank(eq["number"]) else (h["number"] if h is not None else "")
            w(f"* p. {n} · equation" + (f" ({number})" if not _blank(number) else "") + "\n")
            w("  @math\n")
            for line in _lines(latex):
                w("  " + line + "\n")
            w("  @end\n")
            w(f"  -- p. {n} · " + (f"eq. ({number})" if not _blank(number) else f"block {eq['k']}") + "\n")
        else:
            title = layout.title_before(u["page"], u["rect"][1] if u["rect"] else 1.0)
            title = _one_line(title) if title is not None else ""
            w(f"* p. {n}" + (f" · {title}" if title else "") + "\n")
            if not _blank(u["passage"]):
                w("  > " + _one_line(u["passage"]) + "\n")
            elif u["picture"]:
                w("  (a passage marked on the page; its picture is on the Boox)\n")
            w(f"  -- p. {n}" + (f" · block {blk['k']}" if blk is not None else "") + "\n")
        for it in sorted(u["items"], key=lambda i: i["created"]):
            item(it)
        w("\n")


def boox_text(data_file: Path | None, pdf: Path) -> str:
    """Render a source's Boox section from its data file and its PDF's layout.

    Parameters
    ----------
    data_file : Path or None
        ``<community>/boox/<slug>.json``.
    pdf : Path
        The shelf copy; its layout is next to it.

    Returns
    -------
    str
        The section's text (top-level headings), empty when there is nothing.
    """
    try:
        data = json.loads(data_file.read_text()) if data_file else {}
    except (OSError, ValueError):
        return ""
    return render_boox(data, Layout.load(pdf)) if isinstance(data, dict) else ""


def ink_text(pdf: Path) -> str | None:
    """Read the ink section's text that ``notes-ocr`` left in ``<slug>.ink.json``.

    Parameters
    ----------
    pdf : Path
        The shelf copy.

    Returns
    -------
    str or None
        The text (top-level headings, pictures relative to the PDF's folder);
        None when there is no reading, or one from before the card held it.
    """
    try:
        o = json.loads(pdf.with_suffix(".ink.json").read_text())
    except (OSError, ValueError):
        return None
    v = o.get("norg") if isinstance(o, dict) else None
    return v if isinstance(v, str) else None


# ---------------------------------------------------------------- the card's sections

def _demote(text: str) -> list[str]:
    """Put a text's headings one level down, leaving ranged tags (``@math`` … ``@end``) alone.

    Parameters
    ----------
    text : str
        Norg text.

    Returns
    -------
    list of str
        Its lines.
    """
    out, ranged = [], False
    for line in text.rstrip("\n").splitlines():
        s = line.strip()
        if ranged:
            ranged = s != "@end"
        elif s.startswith("@") and s != "@end":
            ranged = True
        else:
            line = re.sub(r"^(\s*)(\*+)(\s)", r"\1*\2\3", line)
        out.append(line)
    return out


def _repoint_images(lines: list[str], frm: Path, to: Path) -> list[str]:
    """Make ``.image`` paths written for one folder right from another.

    Parameters
    ----------
    lines : list of str
        Norg lines.
    frm : Path
        The folder the paths are relative to.
    to : Path
        The card's folder.

    Returns
    -------
    list of str
        The lines.
    """
    def fix(m: re.Match) -> str:
        p = m.group(2)
        if p.startswith(("/", "~")) or frm == to:
            return m.group(0)
        return m.group(1) + os.path.relpath(os.path.normpath(frm / p), to)
    return [re.sub(r"^(\s*\.image\s+)(\S+)", fix, line) for line in lines]


def block(heading: str, text: str, frm: Path | None = None, to: Path | None = None) -> list[str]:
    """Give a machine section's lines: its heading, its one-line note, the text a level down.

    Parameters
    ----------
    heading : str
        ``BOOX`` or ``INK``.
    text : str
        The text, with top-level headings.
    frm, to : Path, optional
        Folders to make ``.image`` paths relative from and to.

    Returns
    -------
    list of str
        The section, empty when the text is.
    """
    if not text.strip():
        return []
    lines = _demote(text)
    if frm is not None and to is not None:
        lines = _repoint_images(lines, frm, to)
    return [f"* {heading}", f"  {NOTE[heading]}", ""] + lines


def find(lines: list[str], heading: str) -> tuple[int, int] | None:
    """Find a top-level section: from its heading to the next top-level heading.

    Parameters
    ----------
    lines : list of str
        The card's lines.
    heading : str
        The section's title.

    Returns
    -------
    tuple of (int, int) or None
        Its first line and the line after it (trailing blank lines left out).
    """
    i = next((k for k, l in enumerate(lines) if l.rstrip() == f"* {heading}"), None)
    if i is None:
        return None
    j = next((k for k in range(i + 1, len(lines)) if re.match(r"^\* ", lines[k])), len(lines))
    while j > i + 1 and not lines[j - 1].strip():
        j -= 1
    return i, j


def put(text: str, heading: str, new: list[str]) -> str:
    """Put a machine section into a card's text, touching nothing else.

    An existing section is replaced where it is; a new one goes at the end,
    before the machine sections that come after it in ``ORDER``. An empty
    ``new`` takes the section out.

    Parameters
    ----------
    text : str
        The card.
    heading : str
        ``BOOX`` or ``INK``.
    new : list of str
        The section's lines (``block``).

    Returns
    -------
    str
        The card with the section.
    """
    lines = text.rstrip("\n").splitlines()
    at = find(lines, heading)
    if at is not None:
        i, j = at
        if not new:   # out, with the blank lines before it
            while i > 0 and not lines[i - 1].strip():
                i -= 1
        lines[i:j] = new
    elif new:
        later = [f[0] for h in ORDER[ORDER.index(heading) + 1:] if (f := find(lines, h))]
        k = min(later) if later else len(lines)
        while k > 0 and not lines[k - 1].strip():
            k -= 1
        lines[k:k] = [""] + new + ([""] if k < len(lines) else [])
    out = "\n".join(lines).rstrip("\n") + "\n"
    return re.sub(r"\n{3,}(?=\* )", "\n\n", out)    # one blank line before a section is enough


def current(text: str, heading: str) -> list[str]:
    """Give a machine section's lines as the card has them now.

    Parameters
    ----------
    text : str
        The card.
    heading : str
        The section.

    Returns
    -------
    list of str
        Its lines, empty when it isn't there.
    """
    lines = text.splitlines()
    at = find(lines, heading)
    return lines[at[0]:at[1]] if at else []


def _hash(lines: list[str]) -> str:
    return hashlib.sha1("\n".join(l.rstrip() for l in lines).encode()).hexdigest()[:16]


def _rescue(card: Path, heading: str, lines: list[str]) -> Path:
    """Keep a section that was edited by hand before it is rewritten.

    Parameters
    ----------
    card : Path
        The card.
    heading : str
        The section.
    lines : list of str
        The section as it was.

    Returns
    -------
    Path
        Where it is kept.
    """
    RESCUED.mkdir(parents=True, exist_ok=True)
    f = RESCUED / f"{card.parent.parent.name}-{card.stem}-{ns.slugify(heading)}-{time.strftime('%Y%m%d-%H%M%S')}.norg"
    f.write_text(f"Your edits in “{heading}” of {ns.tilde(card)}, kept before it was rewritten:\n\n"
                 + "\n".join(lines) + "\n")
    ns.notify("Edits kept", f"You had written in “{heading}” of {card.name}; it was rewritten, "
                            f"and your version is in {ns.tilde(f)}")
    return f


def write(card: Path, heading: str, new: list[str], dry: bool = False) -> str:
    """Write one machine section of a card in place, when what it says changed.

    Under a lock, so two programs never write the card at once. The card is
    read just before and replaced atomically. If the section was edited by
    hand since it was last written here, that version is kept first
    (``_rescue``). When what it would say hasn't changed since it was last
    written, a section you edited is left as it is.

    Parameters
    ----------
    card : Path
        The card.
    heading : str
        ``BOOX`` or ``INK``.
    new : list of str
        The section (``block``); empty takes it out.
    dry : bool
        Say what would happen, change nothing.

    Returns
    -------
    str
        ``""`` when nothing changed, else ``written``, ``added``, ``removed``
        or ``written (your edits kept in …)``.
    """
    ns.STATE.mkdir(parents=True, exist_ok=True)
    with open(LOCK, "w") as lk:
        fcntl.flock(lk, fcntl.LOCK_EX)
        text = card.read_text()
        now = current(text, heading)
        state = ns._state(STATE_NAME)
        key = f"{card.relative_to(ns.NOTES) if card.is_relative_to(ns.NOTES) else card}#{heading}"
        last = state.get(key)
        if _hash(now) == _hash(new):
            if last != _hash(new) and new and not dry:
                state[key] = _hash(new)
                ns._save_state(STATE_NAME, state)
            return ""
        if now and last == _hash(new):
            return ""          # nothing new to say: your edits in it stay until there is
        what = "added" if not now else "removed" if not new else "written"
        kept = None
        if now and _hash(now) != last and not dry:   # not what was written here last (or no record of it)
            kept = _rescue(card, heading, now)
        if dry:
            return what
        out = put(text, heading, new)
        tmp = card.with_name(f".{card.name}.tmp")
        tmp.write_text(out)
        os.replace(tmp, card)
        state[key] = _hash(new)
        ns._save_state(STATE_NAME, state)
        return what + (f" (your edits kept in {ns.tilde(kept)})" if kept else "")
