"""What the Boox wrote, read on the laptop: shelf, notes, questions, review.

Each shelved PDF lives in its project's ``boox/`` folder, with what the Boox
wrote on it beside it. The laptop writes the PDFs and the shelf list, the Boox
everything else; each file has one writer. Handwriting stays on the Boox: the
laptop gets text only (``ink`` paths in the data point at files on the Boox).

- ``_boox/shelf.tsv``: the shelf, written by ``notes-shelf``.
- ``<community>/boox/<slug>.pdf``: the shelf copy, written by ``notes-shelf``.
- ``<community>/boox/<slug>.json``: the source as the app keeps it (pages,
  items, highlights, Before and After pages).
- ``_boox/review.tsv``: one line per review attempt (date, question id,
  source, grade); the schedule is worked out from it.

A source has one Norg file, its reading card (``<community>/readings/``). Its
``* From the Boox`` section is written here from the app's data
(``sync_cards``, lib/cards.py); the app wrote a sheet of its own
(``<slug>.norg``) until 2026-12-13.

What you write about a source on the laptop goes in laptop files: answers in
your own words in its reading card (``* My answers``), and notes of your own
in the project (``write_note``). Questions asked on the laptop, and the answers,
also go in ``_boox/laptop.json`` for the Boox to take into its own data and its
review schedule (its questions are shaped like the app's items). So do the
passages questions come from (``write_highlight``): the app makes them
highlights of its own and moves the questions onto them.

Before 2026-12-08 the shelf was ``_shelf/`` and the Boox's files
``_boox/{data,sources}/``; those are still read until the app has moved them.

``Plan`` and ``plan()`` follow the app's ``Review.plan`` (Study.kt) step for step,
so the laptop and the tablet agree on what is due.
"""
from __future__ import annotations

import datetime as dt
import json
import re
from dataclasses import dataclass, field
from pathlib import Path

import cards
import notesys as ns

BOOX = ns.NOTES / "_boox"
SHELF_TSV = BOOX / "shelf.tsv"
OLD_SHELF_TSV = ns.NOTES / "_shelf" / "shelf.tsv"
REVIEW_TSV = BOOX / "review.tsv"
LAPTOP_JSON = BOOX / "laptop.json"    # questions and answers written on the laptop, for the Boox
# handwriting that must not be on the laptop (the Boox keeps it)
INK_GLOBS = ("_ink", "*/boox/ink", "_boox/ink", "inbox/phone/boox-*.png")
SHELF_FIELDS = ["shelf", "original", "community", "card", "title", "added", "label", "hidden"]
LADDER = (1, 3, 7, 16, 35, 75)   # days, as Review.LADDER in Study.kt
PER_DAY = 20                     # the app's daily review cap


@dataclass
class Item:
    """A note or question written on the Boox.

    Attributes
    ----------
    id : str
        Its id, ``YYYYmmdd-HHMMSS-xyz``; review lines refer to it.
    kind : str
        ``note`` or ``question``.
    page : int
        1-based page it was written on.
    text : str
        What was typed or read by the Boox's handwriting recognizer.
    ink : str
        The pen page (PNG), relative to ~/notes; empty when typed.
    passage : str
        The words it was written on, empty on a scan or without a selection.
    created : str
        ``YYYY-mm-ddTHH:MM``.
    status : str
        Questions: ``open``, ``answered`` or ``nothere``.
    answered : str
        The day it was answered.
    origin : str
        ``before`` for questions asked on the Before page.
    highlight : str
        The id of the highlight it was written on.
    """
    id: str
    kind: str
    page: int
    text: str = ""
    ink: str = ""
    passage: str = ""
    created: str = ""
    status: str = ""
    answered: str = ""
    origin: str = ""
    highlight: str = ""

    @property
    def is_question(self) -> bool:
        """Tell whether it is a question.

        Returns
        -------
        bool
            True for a question.
        """
        return self.kind == "question"

    @property
    def label(self) -> str:
        """Give a one-line label: its first line, or where the handwriting is.

        Returns
        -------
        str
            The first typed or recognised line, else ``(handwritten)``.
        """
        first = next((l.strip() for l in self.text.splitlines() if l.strip()), "")
        return first or "(handwritten, on the Boox)"

    @property
    def where(self) -> str:
        """Give where it was asked.

        Returns
        -------
        str
            ``before reading`` or ``p. N``.
        """
        return "before reading" if self.origin == "before" else f"p. {self.page}"


@dataclass
class Source:
    """A source read on the Boox and everything written on it.

    Attributes
    ----------
    slug : str
        Its id: the shelf file name without ``.pdf``; names its sheet and data.
    title : str
        Its title.
    community : str
        The community slug.
    card : str
        Its reading card, relative to ~/notes (may be empty).
    original : str
        The original PDF (``~/…``).
    on_shelf : bool
        Whether ``shelf.tsv`` still lists it.
    pages : int
        Pages in the PDF (0 until opened on the Boox).
    last_page : int
        1-based page it was left at (0 until opened).
    visited : int
        How many pages were shown.
    items : list of Item
        Notes and questions.
    highlights : int
        How many highlights.
    before : bool
        Whether a Before page was written.
    after : bool
        Whether an After page was written.
    synced : float
        When the Boox last saved it (mtime of its data), 0 when never opened.
    data : Path or None
        Its data file, None until the Boox has saved it.
    """
    slug: str
    title: str
    community: str
    card: str
    original: str
    on_shelf: bool = True
    pages: int = 0
    last_page: int = 0
    visited: int = 0
    items: list[Item] = field(default_factory=list)
    highlights: int = 0
    before: bool = False
    after: bool = False
    synced: float = 0.0
    data: Path | None = None

    @property
    def sheet(self) -> Path:
        """Give its one Norg file: its reading card, which holds what the Boox wrote.

        Returns
        -------
        Path
            The card, else where ``sync_cards`` makes it
            (``<community>/readings/<title-slug>.norg``; it may not exist yet).
        """
        card = card_of(self)
        return card if card else ns.NOTES / self.community / "readings" / f"{ns.slugify(self.title, 8)}.norg"

    @property
    def pdf(self) -> Path:
        """Give its shelf copy (it may be gone when it left the shelf).

        Returns
        -------
        Path
            ``<community>/boox/<slug>.pdf``; its layout and ink readings are next to it.
        """
        return ns.NOTES / self.community / "boox" / f"{self.slug}.pdf"

    @property
    def questions(self) -> list[Item]:
        """Give its questions.

        Returns
        -------
        list of Item
            Questions in page order.
        """
        return sorted((i for i in self.items if i.is_question), key=lambda i: (i.page, i.created))

    @property
    def open(self) -> list[Item]:
        """Give its questions that still wait for an answer.

        Returns
        -------
        list of Item
            Open questions in page order.
        """
        return [q for q in self.questions if q.status == "open"]


@dataclass
class Plan:
    """When a question comes back for review.

    Attributes
    ----------
    due : str
        The day it is due, ``YYYY-mm-dd``.
    level : int
        Its step on the ladder.
    known : bool
        Recalled on the first try on three separate days in a row.
    days : int
        Days it was reviewed on.
    """
    due: str
    level: int
    known: bool
    days: int


def _item(o: dict) -> Item:
    """Build an Item from the app's JSON.

    Parameters
    ----------
    o : dict
        One entry of ``items``.

    Returns
    -------
    Item
        The item, with the page made 1-based.
    """
    body = o.get("body") or {}
    return Item(id=o.get("id", ""), kind=o.get("kind", ""), page=int(o.get("page", 0)) + 1,
                text=body.get("text", "") or "", ink=body.get("ink", "") or "",
                passage=o.get("passage", "") or "", created=o.get("created", "") or "",
                status=o.get("status", "") or "", answered=o.get("answered", "") or "",
                origin=o.get("origin", "") or "", highlight=o.get("highlight", "") or "")


def shelf() -> list[dict[str, str]]:
    """Read the shelf.

    Returns
    -------
    list of dict
        One dict per shelved PDF, keyed by ``SHELF_FIELDS``.
    """
    f = SHELF_TSV if SHELF_TSV.exists() else OLD_SHELF_TSV
    if not f.exists():
        return []
    rows = []
    for line in f.read_text(errors="replace").splitlines():
        if line.strip() and not line.startswith("#"):
            vals = line.split("\t") + [""] * len(SHELF_FIELDS)
            rows.append(dict(zip(SHELF_FIELDS, vals[:len(SHELF_FIELDS)])))
    return rows


def slug_of(shelf_path: str) -> str:
    """Give the id of a shelved PDF, as the app does (``ShelfEntry.slug``).

    Parameters
    ----------
    shelf_path : str
        The ``shelf`` column, e.g. ``pmls/boox/may.pdf``.

    Returns
    -------
    str
        The file name without ``.pdf``.
    """
    name = shelf_path.rsplit("/", 1)[-1]
    return name[:-4] if name.endswith(".pdf") else name


def sources() -> list[Source]:
    """Read every source the Boox knows: the shelf, and sources taken off it.

    A source taken off the shelf keeps its data on the Boox, so its questions are
    listed too (``on_shelf`` False).

    Returns
    -------
    list of Source
        Shelf order first, then the ones off the shelf.
    """
    out: dict[str, Source] = {}
    for r in shelf():
        s = slug_of(r["shelf"])
        out[s] = Source(s, r["title"] or s, r["community"], r["card"], r["original"])
    found: dict[str, Path] = {}
    boox_json = [f for f in ns.NOTES.glob("*/boox/*.json")              # not notes-ocr's layout and ink files
                 if not f.name.endswith((".layout.json", ".ink.json"))]
    for f in sorted((BOOX / "data").glob("*.json")) + sorted(boox_json):
        if ".sync-conflict-" not in f.name:
            found[f.stem] = f  # the new layout wins over the old one
    for f in found.values():
        try:
            o = json.loads(f.read_text(errors="replace"))
        except (OSError, ValueError):
            continue
        s = out.get(f.stem) or Source(f.stem, o.get("title") or f.stem, o.get("community", ""),
                                      o.get("card", ""), o.get("original", ""), on_shelf=False)
        s.pages = int(o.get("pages") or 0)
        s.last_page = int(o.get("lastPage") or 0) + 1 if s.pages else 0
        s.visited = len(o.get("visited") or [])
        s.items = [_item(i) for i in o.get("items") or [] if isinstance(i, dict)]
        s.highlights = len(o.get("highlights") or [])
        s.before, s.after = bool(o.get("before")), bool(o.get("after"))
        s.synced, s.data = f.stat().st_mtime, f
        out[f.stem] = s
    return list(out.values())


def review_log() -> dict[str, list[tuple[str, str]]]:
    """Read the review log.

    Returns
    -------
    dict of str to list of (str, str)
        Question id to its attempts, ``(date, grade)``, in file order.
    """
    log: dict[str, list[tuple[str, str]]] = {}
    if not REVIEW_TSV.exists():
        return log
    for line in REVIEW_TSV.read_text(errors="replace").splitlines():
        f = line.split("\t")
        if line.strip() and not line.startswith("#") and len(f) >= 4:
            log.setdefault(f[1], []).append((f[0], f[3].strip()))
    return log


def plan(q: Item, attempts: list[tuple[str, str]]) -> Plan:
    """Work out when a question is due, as the app does.

    The first grade of each day counts. Recalled moves it one step up the
    ladder (1, 3, 7, 16, 35, 75 days), partly one step down, missed back to the
    start; three days recalled in a row make it known (at least 35 days apart).
    An answered question never reviewed is due the day after it was answered.

    Parameters
    ----------
    q : Item
        An answered question.
    attempts : list of (str, str)
        Its ``(date, grade)`` lines from the review log.

    Returns
    -------
    Plan
        When it is due and how far along it is.
    """
    first: dict[str, str] = {}
    for d, g in attempts:
        first.setdefault(d, g)
    days = sorted(first.items())
    if not days:
        start = (q.answered or q.created[:10] or ns.today())[:10]
        return Plan(str(dt.date.fromisoformat(start) + dt.timedelta(days=1)), 0, False, 0)
    level = streak = 0
    for _, g in days:
        if g == "recalled":
            level, streak = level + 1, streak + 1
        elif g == "partly":
            level, streak = max(level - 1, 0), 0
        else:
            level, streak = 0, 0
    last, g = days[-1]
    step = LADDER[min(level, len(LADDER) - 1)] if g == "recalled" else 1
    known = streak >= 3
    gap = max(step, 35) if known else step
    return Plan(str(dt.date.fromisoformat(last) + dt.timedelta(days=gap)), level, known, len(days))


@dataclass
class Summary:
    """The Boox's state in a few numbers, for the home page and ``notes-boox``.

    Attributes
    ----------
    sources : list of Source
        Every source the Boox knows.
    open : list of tuple of (Source, Item)
        Questions waiting for an answer, oldest first.
    due : list of tuple of (Source, Item, Plan)
        Answered questions due today or earlier, oldest due first.
    answered : int
        Answered questions not known yet.
    known : int
        Questions known.
    next_due : str
        The next day something is due, empty when nothing is answered.
    """
    sources: list[Source]
    open: list[tuple[Source, Item]]
    due: list[tuple[Source, Item, Plan]]
    answered: int
    known: int
    next_due: str


def summary(today: str | None = None) -> Summary:
    """Sum up what waits on the Boox.

    Parameters
    ----------
    today : str, optional
        ``YYYY-mm-dd``; today by default (tests).

    Returns
    -------
    Summary
        Open questions, due reviews, counts.
    """
    today = today or ns.today()
    srcs, log = sources(), review_log()
    opened, due, answered, known, nexts = [], [], 0, 0, []
    for s in srcs:
        for q in s.questions:
            if q.status == "open":
                opened.append((s, q))
            elif q.status == "answered":
                p = plan(q, log.get(q.id, []))
                nexts.append(p.due)
                known += p.known
                answered += not p.known
                if p.due <= today:
                    due.append((s, q, p))
    opened.sort(key=lambda sq: sq[1].created)
    due.sort(key=lambda sqp: sqp[2].due)
    return Summary(srcs, opened, due, answered, known, min(nexts, default=""))


def problems() -> list[str]:
    """Look for what is wrong between the Boox's data and the laptop.

    Returns
    -------
    list of str
        One line per problem, empty when all is well.
    """
    out = []
    coms = {c.slug for c in ns.communities()}
    rows = shelf()
    seen: dict[str, str] = {}
    for r in rows:
        s = slug_of(r["shelf"])
        if s in seen:  # two PDFs would share one sheet and one set of questions
            out.append(f"shelf: {r['shelf']} and {seen[s]} have the same slug '{s}'")
        seen[s] = r["shelf"]
        if not (ns.NOTES / r["shelf"]).exists():
            out.append(f"shelf: {r['shelf']} is listed but its copy is missing (notes-shelf sync)")
        if not ns.expand(r["original"]).exists():
            out.append(f"shelf: the original of {r['shelf']} is gone ({r['original']}); "
                       "notes-shelf sync looks for it by content, and the Boox keeps the copy meanwhile")
        if r["community"] not in coms:
            out.append(f"shelf: {r['shelf']} is in community '{r['community']}', which doesn't exist")
    for s in sources():
        if s.synced and not s.sheet.exists() and cards.boox_text(s.data, s.pdf).strip():
            out.append(f"boox: {s.slug} has notes but no reading card yet ({ns.tilde(s.sheet)}; notes-boox sync makes it)")
    for p in sorted(ns.NOTES.glob("*/boox/*.norg")):
        out.append(f"boox: {ns.tilde(p)} is an old sheet: it belongs in its reading card "
                   "(Syncthing should not take it in: notes-phone ignores)")
    if (BOOX / "data").is_dir() and any((BOOX / "data").glob("*.json")):
        out.append("boox: data in the old place (_boox/data); the app moves it into <project>/boox/ when it starts")
    if OLD_SHELF_TSV.exists():
        out.append("shelf: still in the old place (~/notes/_shelf); any notes-shelf command moves it")
    for g in INK_GLOBS:
        for p in sorted(ns.NOTES.glob(g)):
            out.append(f"handwriting on the laptop: {ns.tilde(p)} (it belongs on the Boox only)")
    for p in sorted(BOOX.rglob("*.sync-conflict-*")) if BOOX.is_dir() else []:
        out.append(f"sync conflict: {ns.tilde(p)} (only the Boox writes _boox: something else did)")
    return out


# ---------------------------------------------------------------- one source, for folio

INK_HOME = Path(__import__("os").environ.get("NOTES_INK_DIR") or ns.HOME / ".local/share/boox-ink")


def _overlap(a: list[float], b: list[float]) -> float:
    """Give the area two boxes share.

    Parameters
    ----------
    a, b : list of float
        Boxes ``[x0, y0, x1, y1]`` in page fractions.

    Returns
    -------
    float
        The area they share, 0 when they don't touch.
    """
    return max(0.0, min(a[2], b[2]) - max(a[0], b[0])) * max(0.0, min(a[3], b[3]) - max(a[1], b[1]))


def _style(body: dict) -> str:
    """Say how a text the Boox has came to be, for folio's styles.

    Parameters
    ----------
    body : dict
        An item's ``body`` (or ``answer``) in the app's JSON.

    Returns
    -------
    str
        ``read`` when the Boox's recognizer read it from your handwriting
        (``"how": "recognized"``), ``typed`` otherwise.
    """
    return "read" if body.get("how") == "recognized" else "typed"


def one_paragraph(text: str) -> str:
    """Join the line breaks the Boox's recognizer keeps (one per handwritten line).

    Parameters
    ----------
    text : str
        A question or note as the Boox saved it.

    Returns
    -------
    str
        The same words as one paragraph.
    """
    import re
    return re.sub(r"\s+([,.;:?!])", r"\1", re.sub(r"\s*\n\s*", " ", text)).strip()


def source_view(slug: str) -> dict:
    """Gather everything about one source for the Reading page, in reading order.

    It merges what the Boox wrote (``<slug>.json``: highlights, questions,
    notes, the Before page), what the laptop read from the ink backup
    (``<slug>.ink.json``) and the PDF's layout (for the section a passage is
    in and the reading order). Every entry says how its text came to be:
    ``typed`` (or read by the Boox's recognizer, which the data doesn't tell
    apart), ``read`` (read on the laptop from your handwriting, with the
    picture of the ink), or ``unread`` (handwriting nobody has read yet).

    Parameters
    ----------
    slug : str
        The source.

    Returns
    -------
    dict
        ``{"slug", "title", "community", "pdf", "original", "own", "pages",
        "last_page", "sheet", "ink_sheet", "card", "items": [...], "strokes":
        {page: [[x, y, …]]}, "boxes": {page: {block: box}}}``; ``sheet`` is the
        card too (its one note; ``ink_sheet`` is empty since 2026-12-13), ``own``
        lists the source's files in the search index (the original, the card,
        the project's page), and
        ``tags`` the card's. Each item has ``id, kind,
        page, y, block, heading, text, style, unsure, picture, crop, rects,
        status, due, next_review, known, parent, origin`` (``laptop`` for a
        question asked there), ``context`` (the printed text of its block,
        when it has no passage), and for a question its ``answer`` and
        ``answer_style`` (the card's answer, else the Boox's in text) and
        ``answered_here`` (the day, when answered in the card). Empty when there
        is no such source.
    """
    src = next((s for s in sources() if s.slug == slug), None)
    if src is None or not src.data or not src.data.exists():
        return {}
    data = json.loads(src.data.read_text())
    pdf = ns.NOTES / src.community / "boox" / f"{slug}.pdf"

    def read_json(p: Path) -> dict:
        try:
            return json.loads(p.read_text())
        except (OSError, ValueError):
            return {}

    layout = read_json(pdf.with_suffix(".layout.json"))
    ink = read_json(pdf.with_suffix(".ink.json"))
    ink_dir = INK_HOME / src.community / slug
    log = review_log()
    pages = {p["n"]: p["blocks"] for p in layout.get("pages", [])}
    titles = [(n, b["k"], b.get("text", "")) for n, bs in sorted(pages.items()) for b in bs if b["kind"] == "title"]

    def place(n: int, rect: list[float]) -> tuple[int, str]:
        """Find the block a rect is in, and the title of the section above it.

        Parameters
        ----------
        n : int
            The page, 1-based.
        rect : list of float
            ``[x0, y0, x1, y1]`` in page fractions; empty for none.

        Returns
        -------
        tuple of (int, str)
            The block's number on its page (0 for none) and the section title.
        """
        bs = pages.get(n, [])
        hit = [b for b in bs if rect and _overlap(b["box"], rect) > 0]
        k = max(hit, key=lambda b: _overlap(b["box"], rect))["k"] if hit else 0
        head = ""
        for tn, tk, text in titles:
            if (tn, tk) <= (n, k or 999):
                head = text
        return k, head

    def picture(path: str) -> str:
        f = ink_dir / Path(path).name if path else None
        return str(f) if f and f.exists() else ""

    def said(read: list[dict]) -> tuple[str, bool]:
        return " / ".join(r["text"] if r["kind"] == "text" else f"${r['text']}$" for r in read), \
            any(r.get("unsure") for r in read)

    read_by_item = {e["item"]: e for e in ink.get("entries", []) if e.get("item")}
    # Questions asked on the laptop that the Boox hasn't taken in yet (then its own copy is the one).
    have = {it.get("id") for it in data.get("items", [])}
    data["items"] = list(data.get("items", [])) + [
        q for q in laptop_file()["sources"].get(slug, {}).get("questions", []) if q.get("id") not in have]
    items: list[dict] = []
    order = 0

    def add(**kw) -> None:
        nonlocal order
        order += 1
        base = dict(id="", kind="", page=0, y=0.0, block=0, heading="", text="", style="typed", unsure=False,
                    picture="", crop="", rects=[], status="", due=False, next_review="", known=False, parent="",
                    passage="", origin="", answer="", answer_style="", order=order)
        base.update(kw)
        items.append(base)

    # Before reading: the Boox's typed text, else the laptop's reading, else the ink alone.
    before_read = {b["part"]: b for b in ink.get("before", [])}
    parts = (data.get("before") or {}).get("parts") or {}
    names = {"kind": "What kind of text", "gist": "What it is about", "order": "How it is ordered"}
    for part, label in names.items():
        o = parts.get(part) or {}
        r = before_read.get(part)
        if o.get("text"):
            add(id=f"before-{part}", kind="before", heading=label, text=one_paragraph(o["text"]), style=_style(o))
        elif r:
            text, unsure = said(r["read"])
            add(id=f"before-{part}", kind="before", heading=label, text=text, style="read", unsure=unsure,
                picture=r.get("picture", ""))
        elif o.get("ink"):
            add(id=f"before-{part}", kind="before", heading=label, style="unread", picture=picture(o["ink"]))

    for it in data.get("items", []):
        if it.get("origin") != "before" or it.get("kind") != "question":
            continue
        q = _item(it)
        body = it.get("body") or {}
        # its reading is under the Before page's part, named in its picture: before-q1-<time>.png
        stem = Path(body.get("ink", "")).stem
        r = before_read.get(stem.split("-")[1]) if stem.startswith("before-") else None
        if r and r.get("picture") and Path(r["picture"]).name != Path(body.get("ink", "")).name:
            r = None                                   # a newer version of that part: not this question's ink
        if body.get("text"):
            text, unsure, style = one_paragraph(body["text"]), False, _style(body)
        elif r and all(x["kind"] == "mark" for x in r["read"]):
            text, unsure, style = r["read"][0]["text"], False, "unread"    # a squiggle, not writing
        elif r:
            text, unsure = said(r["read"])
            style = "read"
        else:
            text, unsure, style = "", False, "unread"
        p = plan(q, log.get(q.id, [])) if q.status == "answered" else None
        ans = it.get("answer") or {}
        add(id=q.id, kind="question", heading="Before reading", text=text, style=style, unsure=unsure,
            picture=picture(body.get("ink", "")), status=q.status, next_review=p.due if p else "",
            known=bool(p and p.known), due=bool(p and p.due <= ns.today()),
            answer=one_paragraph(ans.get("text") or ""), answer_style=_style(ans) if ans.get("text") else "")

    # The passages, each followed by what was written on it.
    children: dict[str, list[dict]] = {}
    loose = []
    marked = {h["id"] for h in data.get("highlights", [])}
    for it in data.get("items", []):
        if it.get("origin") == "before":
            continue
        # A question whose highlight is gone (deleted on the Boox) stands on its own, at its page.
        (children.setdefault(it["highlight"], []) if it.get("highlight") in marked else loose).append(it)
    marks = []
    for h in data.get("highlights", []):
        n = int(h.get("page", 0)) + 1
        rects = h.get("rects") or []
        top = min((r[1] for r in rects), default=0.0)
        k, head = place(n, rects[0] if rects else [])
        marks.append((n, k, top, "h", h, head))
    for it in loose:
        n = int(it.get("page", 0)) + 1
        rect = it.get("rect") or []
        k, head = place(n, rect)
        marks.append((n, k, rect[1] if rect else 0.0, "i", it, head))
    for e in ink.get("entries", []):
        if e.get("item"):
            continue                                   # a pen note's reading: it goes with its item
        box = e.get("box") or []
        k, head = place(e["page"], box) if box else (e.get("block", 0), "")
        marks.append((e["page"], k or e.get("block", 0), box[1] if box else 0.0, "e", e, head))

    def item_row(it: dict, head: str) -> None:
        q = _item(it)
        body = it.get("body") or {}
        ans = it.get("answer") or {}
        r = read_by_item.get(it.get("id"))
        if body.get("text"):
            text, unsure, style = one_paragraph(body["text"]), False, _style(body)
        elif r:
            text, unsure = said(r["read"])
            style = "read"
        else:
            text, unsure, style = "", False, "unread"
        p = plan(q, log.get(q.id, [])) if q.is_question and q.status == "answered" else None
        n = int(it.get("page", 0)) + 1
        rect = it.get("rect") or []
        add(id=q.id, kind=q.kind, page=n, y=rect[1] if rect else 0.0, block=place(n, rect)[0] if rect else 0,
            heading=head, text=text, style=style, unsure=unsure, picture=picture(body.get("ink", "")),
            status=q.status, next_review=p.due if p else "", known=bool(p and p.known),
            due=bool(p and p.due <= ns.today()), parent=it.get("highlight", ""),
            rects=[rect] if rect and it.get("highlight") not in marked else [],   # its passage, when no highlight marks it
            passage=one_paragraph(it.get("passage") or ""), origin=it.get("origin", ""),
            answer=one_paragraph(ans.get("text") or ""), answer_style=_style(ans) if ans.get("text") else "")

    for n, k, y, what, o, head in sorted(marks, key=lambda m: (m[0], m[1] or 999, m[2])):
        if what == "h":
            add(id=o["id"], kind="highlight", page=n, y=y, block=k, heading=head, text=o.get("text", ""),
                rects=o.get("rects") or [])
            for it in sorted(children.get(o["id"], []), key=lambda it: it.get("created", "")):
                item_row(it, head)
        elif what == "i":
            item_row(o, head)
        else:
            text, unsure = said(o.get("read", []))
            label = {"circle": "circled", "underline": "underlined", "writing": "written on the page",
                     "mark": "a mark"}.get(o["kind"], o["kind"])
            add(id=f"ink-{n}-{round(y, 4)}", kind=f"ink-{o['kind']}", page=n, y=y, block=k,
                heading=o.get("what") or head, text=text, style="read" if text else "unread", unsure=unsure,
                crop=o.get("crop", ""), rects=[o["box"]] if o.get("box") else [], parent=label)

    strokes: dict[int, list[list[float]]] = {}
    for f in sorted(ink_dir.glob("p*.json")) if ink_dir.is_dir() else []:
        try:
            o = json.loads(f.read_text())
        except ValueError:
            continue
        n = int(o.get("page") or 0)
        for s in o.get("strokes", []):
            p = s.get("p", [])
            pts = [round(v, 4) for i in range(0, len(p) - 2, 6) for v in (p[i], p[i + 1])]   # every other point
            if len(pts) >= 4:
                strokes.setdefault(n, []).append(pts)
    # The printed text an entry sits on, to search with when its own words are few ("this is important").
    texts = {(n, b["k"]): b.get("text", "") for n, bs in pages.items() for b in bs}
    for i in items:
        if i["page"] and i["block"] and not i.get("passage"):
            i["context"] = one_paragraph(texts.get((i["page"], i["block"]), ""))[:300]
    card = card_of(src)
    said_here = answers(card) if card else {}
    for i in items:
        if i["kind"] == "question" and i["id"] in said_here:
            i["answer"], i["answered_here"] = said_here[i["id"]]["text"], said_here[i["id"]]["date"]
            i["answer_style"] = "typed"
    original = str(ns.expand(src.original)) if src.original else ""
    other = ns.read_meta(card).get("source", "") if card else ""   # a card may name another copy of the PDF
    com = ns.community_by_slug(src.community)
    own = [str(f) for f in (original, card or "", ns.expand(other) if other else "",
                            com.file if com else "") if str(f)]   # the project's page lists it by title
    return dict(slug=slug, title=src.title, community=src.community, pdf=str(pdf) if pdf.exists() else "",
                original=original, own=own, tags=ns.as_list(ns.read_meta(card).get("categories", "")) if card else [],
                pages=src.pages, last_page=src.last_page, sheet=str(card or ""),   # its one note: the card
                ink_sheet="", card=str(card or ""),
                items=items, strokes={str(k): v for k, v in strokes.items()},
                boxes={str(n): {str(b["k"]): b["box"] for b in bs} for n, bs in pages.items()})


def all_questions() -> list[dict]:
    """Gather every question of every source, as the Reading page shows them.

    Returns
    -------
    list of dict
        The question items of ``source_view`` (handwritten ones with what the
        laptop read), each with ``source``, ``title`` and ``community``, and
        ``passage`` (the text it was asked on, when there is one).
    """
    out = []
    for src in sources():
        view = source_view(src.slug)
        texts = {i["id"]: i["text"] for i in view.get("items", []) if i["kind"] == "highlight"}
        for i in view.get("items", []):
            if i["kind"] == "question":
                out.append(dict(i, source=src.slug, title=src.title, community=src.community,
                                passage=i.get("passage") or texts.get(i["parent"], "")))
    return out


# ---------------------------------------------------------------- written on the laptop

ANSWERS = "My answers"


def card_of(src: Source) -> Path | None:
    """Find a source's reading card.

    The shelf names it once ``notes-shelf sync`` has found it; until then (or
    when the card names another copy of the same PDF) it is the project's
    reading card with this source or this title.

    Parameters
    ----------
    src : Source
        The source.

    Returns
    -------
    Path or None
        The card, None when there is none.
    """
    if src.card and (ns.NOTES / src.card).exists():
        return ns.NOTES / src.card
    want = str(ns.expand(src.original)) if src.original else None
    for f in sorted((ns.NOTES / src.community / "readings").glob("*.norg")) if src.community else []:
        meta = ns.read_meta(f)
        if meta.get("type", "reading") != "reading":
            continue
        if (want and meta.get("source") and str(ns.expand(meta["source"])) == want) \
                or meta.get("title", "").strip().lower() == src.title.strip().lower():
            return f
    return None


def make_card(src: Source, why: str = "for an answer") -> Path:
    """Return the source's reading card, making it from the template when it has none.

    A new card is listed under ``Readings`` on the project's page, as
    ``notes-file`` does; ``notes-shelf sync`` then records it on the shelf.

    Parameters
    ----------
    src : Source
        The source.
    why : str
        Why it was made, for the project's log.

    Returns
    -------
    Path
        The card.
    """
    card = card_of(src)
    if card:
        return card
    com = ns.community_by_slug(src.community)
    if com is None:
        raise ValueError(f"no project {src.community!r} for {src.slug}")
    card = ns.unique(com.folder / "readings" / f"{ns.slugify(src.title, 8)}.norg")
    card.parent.mkdir(parents=True, exist_ok=True)
    pdf = ns.tilde(ns.expand(src.original)) if src.original else ""
    _write(card, ns.fill("reading", title=src.title, community=src.community, pdf=pdf, citekey=card.stem))
    ns.append_to_section(com.file, "Readings", f"- {{:readings/{card.stem}:}}[{src.title}]")
    ns.log(com, f"reading card {{:readings/{card.stem}:}}[{src.title}], {why}")
    return card


def answers(card: Path) -> dict[str, dict[str, str]]:
    """Read the answers in a card's ``* My answers``.

    Each is a ``#question ID DAY`` tag, the question as a ``**`` heading, then
    the answer; what you add to it by hand in Neovim is part of it.

    Parameters
    ----------
    card : Path
        The reading card.

    Returns
    -------
    dict
        Question id to ``{"question", "text", "date"}``.
    """
    out: dict[str, dict[str, str]] = {}
    cur = None
    for line in ns.section(card, ANSWERS):
        tag = line.split()
        if tag[:1] == ["#question"] and len(tag) >= 2:
            cur = out[tag[1]] = dict(question="", text="", date=tag[2] if len(tag) > 2 else "")
        elif cur is not None and line.startswith("** ") and not cur["question"]:
            cur["question"] = line[3:].strip()
        elif cur is not None and line.startswith("*"):
            cur = None
        elif cur is not None:
            cur["text"] += line.strip() + "\n"
    for a in out.values():
        a["text"] = a["text"].strip()
    return out


def laptop_file() -> dict:
    """Read ``_boox/laptop.json``: what was asked and answered on the laptop.

    Returns
    -------
    dict
        ``{"version": 1, "written", "sources": {slug: {"questions": [...],
        "answers": [{"id", "text", "date"}]}}}``; each question is shaped
        like the app's items (``page`` 0-based, ``origin`` ``laptop``).
    """
    try:
        d = json.loads(LAPTOP_JSON.read_text())
    except (OSError, ValueError):
        d = {}
    d.setdefault("version", 1)
    d.setdefault("sources", {})
    return d


def _save_laptop(d: dict) -> None:
    """Write ``_boox/laptop.json`` atomically.

    Parameters
    ----------
    d : dict
        As ``laptop_file`` returns it.
    """
    d["written"] = dt.datetime.now().strftime("%Y-%m-%dT%H:%M")
    LAPTOP_JSON.parent.mkdir(parents=True, exist_ok=True)
    _write(LAPTOP_JSON, json.dumps(d, ensure_ascii=False, indent=1) + "\n")


def new_id() -> str:
    """Make an item id the way the app does: ``YYYYmmdd-HHMMSS-xyz``.

    Returns
    -------
    str
        The id.
    """
    import random
    return dt.datetime.now().strftime("%Y%m%d-%H%M%S") + "-" + "".join(random.choices("abcdefghjkmnpqrstuvwxyz", k=3))


def write_question(slug: str, text: str, page: int = 0, highlight: str = "", kind: str = "question") -> str:
    """Ask a question on the laptop, for the Boox to take into its schedule.

    With ``kind`` ``"note"`` it is a note on the page instead (a to-do, say):
    the Boox shows it with the source's notes, and a note is never reviewed.

    Parameters
    ----------
    slug : str
        The source.
    text : str
        The question.
    page : int
        The page it is about (1-based); ignored when ``highlight`` is given.
    highlight : str
        The id of the Boox highlight (passage) it is asked on, empty for none.
    kind : str
        ``"question"`` or ``"note"``.

    Returns
    -------
    str
        The question's (or note's) id.
    """
    src = next((s for s in sources() if s.slug == slug), None)
    if src is None:
        raise ValueError(f"no source {slug!r}")
    text = text.strip()
    if kind not in ("question", "note"):
        raise ValueError(f"a laptop item is a question or a note, not {kind!r}")
    if not text:
        raise ValueError(f"the {kind} is empty")
    try:
        data = json.loads(src.data.read_text()) if src.data else {}
    except (OSError, ValueError):
        data = {}
    h = next((h for h in data.get("highlights", []) if h.get("id") == highlight), None) if highlight else None
    if highlight and h is None:
        raise ValueError(f"no highlight {highlight!r} in {slug}")
    rects = (h.get("rects") or []) if h else []
    rect = [min(r[0] for r in rects), min(r[1] for r in rects), max(r[2] for r in rects),
            max(r[3] for r in rects)] if rects else None
    q = dict(id=new_id(), kind=kind, page=int(h.get("page", 0)) if h else max(page, 1) - 1, rect=rect,
             passage=h.get("text", "") if h else "", passageImg="",
             created=dt.datetime.now().strftime("%Y-%m-%dT%H:%M"), body=dict(text=text, ink="", how="typed"),
             answer=None, answered="", status="open" if kind == "question" else "note", highlight=highlight if h else "",
             origin="laptop")
    d = laptop_file()
    part = d["sources"].setdefault(slug, {"questions": [], "answers": []})
    taken = {x.get("id") for x in part["questions"]} | {x.get("id") for x in data.get("items", [])}
    while q["id"] in taken:   # ids are per second: several questions asked at once must not share one
        q["id"] = new_id()
    part["questions"].append(q)
    _save_laptop(d)
    return q["id"]


def write_highlight(slug: str, page: int, rects: list[list[float]], text: str, questions: list[str],
                    block: int = -1, latex: str = "", number: str = "") -> str:
    """Mark the passage questions come from, for the Boox to highlight.

    The Boox app adds it to the source's highlights (its data is the app's to
    write) and moves the named questions onto it, so they open from the page
    like questions on your own highlights. Laptop questions not taken in yet
    are pointed at it here too.

    Parameters
    ----------
    slug : str
        The source.
    page : int
        The page (1-based).
    rects : list of list of float
        One ``[x0, y0, x1, y1]`` per line, in page fractions (origin top left).
    text : str
        The passage's words (an equation's LaTeX for a whole equation).
    questions : list of str
        The ids of the questions it is for.
    block : int
        For a whole equation: its block on the page in the layout, else -1.
    latex : str
        For a whole equation: its LaTeX.
    number : str
        For a whole equation: its number, if it has one.

    Returns
    -------
    str
        The highlight's id.
    """
    if slug not in {s.slug for s in sources()}:
        raise ValueError(f"no source {slug!r}")
    if not rects or page < 1:
        raise ValueError("a highlight needs a page and at least one rectangle")
    h = dict(id=new_id(), page=page - 1, rects=[[round(float(x), 5) for x in r] for r in rects], text=one_paragraph(text),
             created=int(dt.datetime.now().timestamp() * 1000), origin="laptop", questions=list(questions))
    if block >= 0:
        h.update(block=block, latex=latex, number=number)
    d = laptop_file()
    part = d["sources"].setdefault(slug, {"questions": [], "answers": []})
    while h["id"] in {x.get("id") for x in part.get("highlights", [])}:
        h["id"] = new_id()
    part.setdefault("highlights", []).append(h)
    box = [min(r[0] for r in h["rects"]), min(r[1] for r in h["rects"]), max(r[2] for r in h["rects"]),
           max(r[3] for r in h["rects"])]
    for q in part.get("questions", []):
        if q.get("id") in h["questions"] and not q.get("highlight"):
            q.update(page=h["page"], rect=box, passage=h["text"], highlight=h["id"])
    _save_laptop(d)
    return h["id"]


def write_answer(slug: str, qid: str, text: str) -> Path:
    """Write your answer to a question in the source's reading card.

    Answering again replaces the earlier answer (git keeps the old one).

    Parameters
    ----------
    slug : str
        The source.
    qid : str
        The question's id.
    text : str
        The answer, in your own words.

    Returns
    -------
    Path
        The card.
    """
    src = next((s for s in sources() if s.slug == slug), None)
    if src is None:
        raise ValueError(f"no source {slug!r}")
    q = next((i for i in source_view(slug).get("items", []) if i["id"] == qid and i["kind"] == "question"), None)
    if q is None:
        raise ValueError(f"no question {qid!r} in {slug}")
    if not text.strip():
        raise ValueError("the answer is empty")
    card = make_card(src)
    question = one_paragraph(q["text"]) or "(handwritten question)"
    block = [f"  #question {qid} {ns.today()}", f"** {question}" + (f" (p. {q['page']})" if q.get("page") else "")]
    block += [f"   {line}".rstrip() for line in text.strip().splitlines()]
    lines = card.read_text().splitlines()
    start = next((i for i, line in enumerate(lines) if line.strip() == f"* {ANSWERS}"), None)
    if start is None:   # yours: before the sections programs write (From the Boox, From your ink)
        k = min((f[0] for h in cards.ORDER if (f := cards.find(lines, h))), default=len(lines))
        while k > 0 and not lines[k - 1].strip():
            k -= 1
        lines[k:k] = ["", f"* {ANSWERS}", *block] + ([""] if k < len(lines) else [])
    else:
        end = next((i for i in range(start + 1, len(lines)) if lines[i].startswith("* ")), len(lines))
        at = next((i for i in range(start + 1, end) if lines[i].split()[:2] == ["#question", qid]), None)
        if at is not None:   # the earlier answer, up to the next one or the next section
            stop = next((i for i in range(at + 1, end) if lines[i].split()[:1] == ["#question"]), end)
            while stop > at + 1 and not lines[stop - 1].strip():
                stop -= 1
            lines[at:stop] = block
        else:
            while end > start + 1 and not lines[end - 1].strip():
                end -= 1
            lines[end:end] = ([""] if end > start + 1 else []) + block   # a blank line between answers
    _write(card, ns.set_meta("\n".join(lines) + "\n", updated=ns.today()))
    d = laptop_file()   # and for the Boox: the question counts as answered there, and its reviews begin
    answers = d["sources"].setdefault(slug, {"questions": [], "answers": []})["answers"]
    answers[:] = [a for a in answers if a.get("id") != qid] + [dict(id=qid, text=text.strip(), date=ns.today())]
    _save_laptop(d)
    return card


def write_note(slug: str, title: str, text: str, tags: list[str], page: int = 0, quote: str = "") -> Path:
    """Make a note of your own from what you read, in the source's project.

    It says where it came from (the passage, the page, the card or the PDF),
    so search, the map and Neovim lead back to the source.

    Parameters
    ----------
    slug : str
        The source.
    title : str
        The note's title.
    text : str
        Your words.
    tags : list of str
        Its tags.
    page : int
        The page it is about (1-based), 0 for none.
    quote : str
        The passage it is about, empty for none.

    Returns
    -------
    Path
        The new note.
    """
    src = next((s for s in sources() if s.slug == slug), None)
    if src is None:
        raise ValueError(f"no source {slug!r}")
    com = ns.community_by_slug(src.community)
    if com is None:
        raise ValueError(f"no project {src.community!r} for {slug}")
    title = one_paragraph(title)
    if not title or not (text.strip() or quote.strip()):
        raise ValueError("a note needs a title and some text")
    body = [line.rstrip() for line in text.strip().splitlines()]
    if quote.strip():   # "distri- butions", "self- regulation": broken at a line end; which to join isn't knowable
        body += ([""] if body else []) + [f"> {re.sub(r'(\w)- (?=[a-z])', r'\1-', ' '.join(quote.split()))}"]
    pdf = ns.tilde(ns.expand(src.original)) if src.original else ""
    where = ", ".join(x for x in (src.title, f"p. {page}" if page else "") if x)
    card = card_of(src)
    if card and card.is_relative_to(com.folder):
        link = f"{{:{card.relative_to(com.folder).with_suffix('')}:}}[{where}]"
    else:
        link = f"{{/ {pdf}}}[{where}]" if pdf else where
    body += [f"-- {link}"]
    note = ns.unique(com.folder / f"{ns.slugify(title, 8)}.norg")
    out = ns.fill("note", title=title, community=com.slug, tags=", ".join(tags), body="\n  ".join(body))
    if pdf:   # where it came from; a reading card is ``type: reading``, so this one isn't taken for it
        out = ns.set_meta(out, source=pdf)
    _write(note, "\n".join(line.rstrip() for line in out.splitlines()) + "\n")
    ns.log(com, f"note {{:{note.stem}:}}[{title}] from {src.title}")
    return note


def _write(path: Path, text: str) -> None:
    """Write a file atomically (beside it, then renamed), so Syncthing never sends half of it.

    Parameters
    ----------
    path : Path
        The file.
    text : str
        Its text.
    """
    tmp = path.with_name(f".{path.name}.tmp")
    tmp.write_text(text)
    tmp.replace(path)


# ---------------------------------------------------------------- the reading cards

def sync_cards(slug: str | None = None, dry: bool = False) -> list[tuple[Source, Path, str, str]]:
    """Bring each source's reading card up to date with what the Boox and your ink say.

    A source the Boox has written on gets a card when it has none (the
    template, as ``make_card``). Its ``* From the Boox`` section is made from
    the app's data and the PDF's layout; ``* From your ink`` from what
    ``notes-ocr`` read (``<slug>.ink.json``), when that reading is there. Each
    is written only when it changes (``cards.write``); your sections are never
    touched.

    Parameters
    ----------
    slug : str, optional
        Only this source.
    dry : bool
        Say what would change, change nothing.

    Returns
    -------
    list of tuple of (Source, Path, str, str)
        What changed: the source, its card, the section (``card`` for a new
        card) and what happened.
    """
    out = []
    for src in sources():
        if (slug and src.slug != slug) or not src.data or not src.data.exists():
            continue                         # never opened on the Boox: nothing written on it yet
        if src.pdf.with_suffix(".norg").exists():
            continue                         # its old sheet is still there: not merged (notes-boox check says so)
        boox_text = cards.boox_text(src.data, src.pdf)
        ink = cards.ink_text(src.pdf)
        if not boox_text.strip() and not (ink or "").strip():
            continue
        card = card_of(src)
        if card is None:
            if dry:
                out.append((src, src.sheet, "card", "made"))
                continue
            try:
                card = make_card(src, "for what you wrote on the Boox")
            except ValueError as e:
                out.append((src, src.sheet, "card", f"not made: {e}"))
                continue
            out.append((src, card, "card", "made"))
        what = cards.write(card, cards.BOOX, cards.block(cards.BOOX, boox_text), dry)
        if what:
            out.append((src, card, cards.BOOX, what))
        if ink is not None:   # None: no reading of its own yet; the card keeps what it has
            what = cards.write(card, cards.INK, cards.block(cards.INK, ink, src.pdf.parent, card.parent), dry)
            if what:
                out.append((src, card, cards.INK, what))
    return out

