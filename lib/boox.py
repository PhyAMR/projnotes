"""What the Boox wrote, read on the laptop: shelf, sheets, questions, review.

Each shelved PDF lives in its project's ``boox/`` folder, with what the Boox
wrote on it beside it. The laptop writes the PDFs and the shelf list, the Boox
everything else; each file has one writer. Handwriting stays on the Boox: the
laptop gets text only (``ink`` paths in the data point at files on the Boox).

- ``_boox/shelf.tsv``: the shelf, written by ``notes-shelf``.
- ``<community>/boox/<slug>.pdf``: the shelf copy, written by ``notes-shelf``.
- ``<community>/boox/<slug>.json``: the source as the app keeps it (pages,
  items, highlights, Before and After pages).
- ``<community>/boox/<slug>.norg``: the same as a Norg sheet, for search and Neovim.
- ``_boox/review.tsv``: one line per review attempt (date, question id,
  source, grade); the schedule is worked out from it.

Before 2026-12-08 the shelf was ``_shelf/`` and the Boox's files
``_boox/{data,sources}/``; those are still read until the app has moved them.

``Plan`` and ``plan()`` follow the app's ``Review.plan`` (Study.kt) step for step,
so the laptop and the tablet agree on what is due.
"""
from __future__ import annotations

import datetime as dt
import json
from dataclasses import dataclass, field
from pathlib import Path

import notesys as ns

BOOX = ns.NOTES / "_boox"
SHELF_TSV = BOOX / "shelf.tsv"
OLD_SHELF_TSV = ns.NOTES / "_shelf" / "shelf.tsv"
REVIEW_TSV = BOOX / "review.tsv"
# handwriting that must not be on the laptop (the Boox keeps it)
INK_GLOBS = ("_ink", "*/boox/ink", "_boox/ink", "inbox/phone/boox-*.png")
SHELF_FIELDS = ["shelf", "original", "community", "card", "title", "added", "label"]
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
        """Give the path of its Norg sheet.

        Returns
        -------
        Path
            Next to its data, else ``~/notes/<community>/boox/<slug>.norg`` (it
            may not exist yet).
        """
        if self.data and self.data.parent.name == "data" and self.data.parent.parent == BOOX:
            return BOOX / "sources" / f"{self.slug}.norg"  # the old layout
        return self.data.with_suffix(".norg") if self.data else ns.NOTES / self.community / "boox" / f"{self.slug}.norg"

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
    boox_json = [f for f in ns.NOTES.glob("*/boox/*.json") if not f.name.endswith(".layout.json")]  # notes-ocr's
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
        if s.synced and not s.sheet.exists():
            out.append(f"boox: {s.slug} has data but no sheet ({ns.tilde(s.sheet)})")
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
