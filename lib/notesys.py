"""Shared helpers for the notes system: communities, meta blocks, templates, tags.

A *community* is ~/notes/<slug>/index.norg with `type: community` in its meta block. Its
`path:` points at the folder the work lives in (a course in ~/Master, a repo in
~/code ...); files under that folder belong to the community. Everything here reads
plain text, never Neorg, so it keeps working if Neorg breaks.

Environment overrides (used by the tests): NOTES_DIR, NOTES_DOWNLOADS.
"""
from __future__ import annotations

import datetime as dt
import os
import re
import shutil
import subprocess
import sys
from dataclasses import dataclass, field
from pathlib import Path

HOME = Path.home()
sys.path.insert(0, str(Path(__file__).resolve().parent))  # tagstore, corpus
NOTES = Path(os.environ.get("NOTES_DIR") or HOME / "notes")
DOWNLOADS = Path(os.environ.get("NOTES_DOWNLOADS") or HOME / "Downloads")
TEMPLATES = NOTES / "_templates"
STATE = Path(os.environ.get("XDG_STATE_HOME") or HOME / ".local/state") / "notes-file"
CACHE = Path(os.environ.get("XDG_CACHE_HOME") or HOME / ".cache") / "notes-map"
TYPES = ["community", "note", "reading", "report", "capture", "journal", "digest"]
KINDS = ["course", "project", "topic", "area"]
STATUSES = ["active", "dormant", "archived"]


def today() -> str:
    """Return today's date.

    Returns
    -------
    str
        ISO date, e.g. ``2026-12-05``.
    """
    return dt.date.today().isoformat()


def tilde(p: Path | str) -> str:
    """Write a path with ~ for the home folder.

    Parameters
    ----------
    p : Path or str
        Any path.

    Returns
    -------
    str
        The path, starting with ``~`` when it is inside $HOME.
    """
    s = str(p)
    return "~" + s[len(str(HOME)):] if s.startswith(str(HOME)) else s


def expand(p: str) -> Path:
    """Expand ~ in a path written in a note.

    Parameters
    ----------
    p : str
        A path, possibly starting with ``~``.

    Returns
    -------
    Path
        The absolute path.
    """
    return Path(os.path.expanduser(p.strip()))


def slugify(text: str, words: int = 6) -> str:
    """Make a file-name slug from a title.

    Parameters
    ----------
    text : str
        Title or name.
    words : int, optional
        Keep at most this many words (default 6).

    Returns
    -------
    str
        Lowercase words joined by hyphens, ``untitled`` when nothing is left.
    """
    s = re.sub(r"[^\w\s-]", "", text.lower(), flags=re.UNICODE)
    s = re.sub(r"[\s_-]+", "-", s).strip("-")
    return "-".join(s.split("-")[:words]) or "untitled"


# ------------------------------------------------------------ meta blocks
META_RE = re.compile(r"^@document\.meta\n(.*?)\n@end", re.S | re.M)


def read_meta(path: Path) -> dict[str, str]:
    """Read the @document.meta block of a norg file.

    Parameters
    ----------
    path : Path
        The .norg file.

    Returns
    -------
    dict of str to str
        Field to raw value; lists stay as written (``[a, b]``). Empty when
        the file has no meta block or cannot be read.
    """
    try:
        head = path.read_text(errors="replace")[:4000]
    except OSError:
        return {}
    m = META_RE.search(head)
    if not m:
        return {}
    out = {}
    for line in m.group(1).splitlines():
        k, sep, v = line.partition(":")
        if sep and k.strip() and not k.startswith(" "):
            out[k.strip()] = v.strip()
    return out


def as_list(v: str) -> list[str]:
    """Split a meta list value.

    Parameters
    ----------
    v : str
        A value such as ``[a, b]`` or ``a, b``.

    Returns
    -------
    list of str
        The items, trimmed, empty ones dropped.
    """
    v = v.strip().strip("[]")
    return [x.strip() for x in v.split(",") if x.strip()]


def set_meta(text: str, **fields: str) -> str:
    """Set (or add) fields in a norg text's meta block.

    Parameters
    ----------
    text : str
        The whole note.
    **fields : str
        Field names and the values to write, verbatim.

    Returns
    -------
    str
        The note with the fields set; a meta block is created when missing.
    """
    m = META_RE.search(text)
    if not m:
        block = "\n".join(f"{k}: {v}" for k, v in fields.items())
        return f"@document.meta\n{block}\n@end\n\n{text}"
    lines = m.group(1).splitlines()
    for k, v in fields.items():
        for i, line in enumerate(lines):
            if line.split(":", 1)[0].strip() == k:
                lines[i] = f"{k}: {v}"
                break
        else:
            lines.append(f"{k}: {v}")
    return text[:m.start(1)] + "\n".join(lines) + text[m.end(1):]


# ------------------------------------------------------------ communities
@dataclass
class Community:
    """A community file: ~/notes/<slug>/index.norg with ``type: community``.

    Attributes
    ----------
    slug : str
        Its folder name in ~/notes.
    file : Path
        The index.norg.
    title : str
        ``CODE: Full name`` for courses.
    kind : str
        course, project, topic or area.
    status : str
        active, dormant or archived.
    path : Path or None
        The folder the work lives in (its ``path:`` field).
    tags : list of str
        Its own ``categories:``.
    """
    slug: str
    file: Path
    title: str
    kind: str = "topic"
    status: str = "active"
    path: Path | None = None
    tags: list[str] = field(default_factory=list)

    @property
    def short(self) -> str:
        """Give the short name used in lists and on the map.

            Returns
            -------
            str
                The part of the title before ``:``, e.g. ``PMLS``.
        """
        return self.title.split(":", 1)[0].strip() or self.slug

    @property
    def folder(self) -> Path:
        """Give the community's folder in ~/notes.

            Returns
            -------
            Path
                The folder holding index.norg, readings/ and notes.
        """
        return self.file.parent

    def owns(self, p: Path) -> bool:
        """Tell whether a path belongs to this community.

            Parameters
            ----------
            p : Path
                Any path.

            Returns
            -------
            bool
                True when it is under the community folder or its ``path:``.
        """
        p = Path(p)
        return p.is_relative_to(self.folder) or bool(self.path and p.is_relative_to(self.path))

    def sources_dir(self, kind: str) -> Path:
        """Give where filed PDFs of one kind go.

            Parameters
            ----------
            kind : str
                papers, books, slides, exams, handouts or other.

            Returns
            -------
            Path
                <path>/sources/<kind>, or ~/notes/<slug>/sources/<kind> when the
                community has no folder of its own.
        """
        base = self.path if self.path and self.path.is_dir() else self.folder
        return base / "sources" / kind


def communities() -> list[Community]:
    """List the community files in ~/notes, but not those of excluded folders.

    Returns
    -------
    list of Community
        Active first, then dormant, then archived; by slug within each.
    """
    import corpus  # here, not at the top: corpus is stdlib only, but notesys must import cheaply
    skip = corpus.excluded()
    out = []
    for f in sorted(NOTES.glob("*/index.norg")):
        m = read_meta(f)
        if m.get("type") != "community":
            continue
        p = expand(m["path"]) if m.get("path") else None
        if p and corpus.is_excluded(p, skip):
            continue   # its folder is left out (~/notes/_tags/exclude.txt): so is the community
        out.append(Community(slug=f.parent.name, file=f, title=m.get("title", f.parent.name),
                       kind=m.get("kind", "topic"), status=m.get("status", "active"),
                       path=p, tags=as_list(m.get("categories", ""))))
    order = {s: i for i, s in enumerate(STATUSES)}
    return sorted(out, key=lambda h: (order.get(h.status, 9), h.slug))


def community_for(p: Path, all_communities: list[Community] | None = None) -> Community | None:
    """Find the community a path belongs to.

    Parameters
    ----------
    p : Path
        Any path.
    all_communities : list of Community, optional
        Communities to search (default: read them from ~/notes).

    Returns
    -------
    Community or None
        The one with the most specific folder or ``path:`` containing it.
    """
    best, depth = None, -1
    for h in all_communities or communities():
        for base in (h.folder, h.path):
            if base and Path(p).is_relative_to(base) and len(base.parts) > depth:
                best, depth = h, len(base.parts)
    return best


def community_by_slug(slug: str) -> Community | None:
    """Find a community by its folder name.

    Parameters
    ----------
    slug : str
        Folder name in ~/notes.

    Returns
    -------
    Community or None
        The community, None when there is none.
    """
    return next((h for h in communities() if h.slug == slug), None)


# ------------------------------------------------------------ templates
def fill(template: str, **values: str) -> str:
    """Fill a template from ~/notes/_templates.

    Parameters
    ----------
    template : str
        Template name: community, note or reading.
    **values : str
        Values for its ``{{placeholders}}``; ``date`` defaults to today.

    Returns
    -------
    str
        The filled text; unknown placeholders become empty.
    """
    text = (TEMPLATES / f"{template}.norg").read_text()
    values.setdefault("date", today())
    return re.sub(r"{{(\w+)}}", lambda m: values.get(m.group(1), ""), text)


def append_to_section(path: Path, heading: str, line: str) -> None:
    """Append a line at the end of a top-level ``* heading`` section.

    The note's ``updated:`` field is set to today.

    Parameters
    ----------
    path : Path
        The .norg file.
    heading : str
        Section title without the star.
    line : str
        The line to add (indented two spaces); the section is created when
        missing.
    """
    lines = path.read_text().splitlines()
    start = next((i for i, l in enumerate(lines) if l.strip() == f"* {heading}"), None)
    if start is None:
        lines += ["", f"* {heading}", f"  {line}"]
    else:
        end = next((i for i in range(start + 1, len(lines)) if re.match(r"^\* ", lines[i])), len(lines))
        while end > start + 1 and not lines[end - 1].strip():
            end -= 1
        lines.insert(end, f"  {line}")
    text = "\n".join(lines) + "\n"
    path.write_text(set_meta(text, updated=today()))


def log(community: Community, what: str) -> None:
    """Add a dated line to a community's ``* Log``.

    Parameters
    ----------
    community : Community
        The community.
    what : str
        What happened.
    """
    append_to_section(community.file, "Log", f"- {today()} {what}")


# ------------------------------------------------------------ tags
def manual_pdf_tags() -> dict[str, list[str]]:
    """Read your own tags (source ``me``) from the tag store.

    Returns
    -------
    dict of str to list of str
        Absolute path to its tags, only for files that have tags of yours.
    """
    import tagstore
    return {p: [t for t, (s, _) in tags.items() if s == "me"]
            for p, tags in tagstore.load().items() if any(s == "me" for s, _ in tags.values())}


def set_pdf_tags(pdf: Path, tags: list[str]) -> None:
    """Set your tags for a PDF (source ``me``) in the tag store.

    Parameters
    ----------
    pdf : Path
        The PDF.
    tags : list of str
        Its tags; they replace any others it had.
    """
    import tagstore
    tagstore.set_tags(pdf, tags, "me")


def move_pdf_tags(old: Path, new: Path) -> None:
    """Carry a file's tags over to its new path.

    Parameters
    ----------
    old : Path
        Where it was.
    new : Path
        Where it is now.
    """
    import tagstore
    tagstore.move(old, new)


def vocabulary() -> list[str]:
    """List the tags to offer when tagging.

    Returns
    -------
    list of str
        The vocabulary and every tag in use (files and journal days), most
        used first.
    """
    import collections
    import tagstore
    vocab = tagstore.vocabulary()
    deg = collections.Counter(t for tags in tagstore.effective(vocab=vocab).values() for t in tags)
    for _, tags in tagstore.journal_days():
        deg.update(tags)
    return sorted(set(vocab) | set(deg), key=lambda t: (-deg[t], t))


# ------------------------------------------------------------ sections
def section(path: Path, heading: str) -> list[str]:
    """Read the lines of a top-level ``* heading`` section.

    Parameters
    ----------
    path : Path
        The .norg file.
    heading : str
        Section title without the star.

    Returns
    -------
    list of str
        The lines between the heading and the next top-level heading;
        empty when there is no such section.
    """
    try:
        lines = path.read_text(errors="replace").splitlines()
    except OSError:
        return []
    try:
        i = next(k for k, l in enumerate(lines) if l.strip() == f"* {heading}")
    except StopIteration:
        return []
    j = next((k for k in range(i + 1, len(lines)) if re.match(r"^\* ", lines[k])), len(lines))
    return lines[i + 1:j]


OPEN_TASK = re.compile(r"^\s*- \(( |!|-|=)\) \S")
SYNTH_PROMPT = "Before asking Claude"


def open_tasks(lines: list[str]) -> int:
    """Count open norg tasks.

    Parameters
    ----------
    lines : list of str
        Lines of a section.

    Returns
    -------
    int
        Tasks marked ``( )``, ``(!)``, ``(-)`` or ``(=)``.
    """
    return sum(bool(OPEN_TASK.match(l)) for l in lines)


def has_synthesis(card: Path) -> bool:
    """Tell whether a reading card has a synthesis written in it.

    Parameters
    ----------
    card : Path
        The reading card.

    Returns
    -------
    bool
        True when ``* My synthesis`` holds more than the template's prompt.
    """
    body = [l.strip() for l in section(card, "My synthesis")]
    return any(l and not l.startswith(SYNTH_PROMPT) for l in body)


# ------------------------------------------------------------ the filing queue
@dataclass
class Item:
    """Something waiting to be filed.

    Attributes
    ----------
    path : Path
        The file.
    kind : str
        pdf, note, photo, text or other.
    snoozed : bool
        True while it is snoozed.
    """
    path: Path
    kind: str          # pdf | note | photo | text | other
    snoozed: bool = False


def _state(name: str) -> dict:
    import json
    f = STATE / name
    try:
        return json.loads(f.read_text())
    except (OSError, ValueError):
        return {}


def _save_state(name: str, data: dict) -> None:
    import json
    STATE.mkdir(parents=True, exist_ok=True)
    (STATE / name).write_text(json.dumps(data, indent=1))


def snoozes() -> dict:
    """Read the snooze state.

    Returns
    -------
    dict
        Path to ``{"until": date, "times": n}``; expired entries keep
        ``times`` so an item is snoozed at most once.
    """
    return _state("snoozed.json")


def snooze(p: Path, days: int = 1) -> None:
    """Hide an item from the queue for some days.

    Parameters
    ----------
    p : Path
        The item.
    days : int, optional
        How long (default 1).
    """
    s = snoozes()
    e = s.get(str(p), {"times": 0})
    e["until"] = (dt.date.today() + dt.timedelta(days=days)).isoformat()
    e["times"] = e.get("times", 0) + 1
    s[str(p)] = e
    _save_state("snoozed.json", s)


def forget_snooze(p: Path) -> None:
    """Drop an item's snooze record (it was filed or trashed).

    Parameters
    ----------
    p : Path
        The item.
    """
    s = snoozes()
    if s.pop(str(p), None) is not None:
        _save_state("snoozed.json", s)


PARTIAL = (".part", ".crdownload", ".download", ".tmp")
PHOTO = (".jpg", ".jpeg", ".png", ".heic", ".webp")
PHONE_TEXT = (".txt", ".md", ".markdown", ".norg")


def queue(include_snoozed: bool = False) -> list[Item]:
    """List what waits to be filed.

    PDFs in ~/Downloads (not half-downloaded), notes in ~/notes/inbox and
    phone captures in ~/notes/inbox/phone, oldest first.

    Parameters
    ----------
    include_snoozed : bool, optional
        Include snoozed items too (default False).

    Returns
    -------
    list of Item
        The items.
    """
    s, now = snoozes(), today()
    items: list[Item] = []
    if DOWNLOADS.is_dir():
        for p in sorted(DOWNLOADS.glob("*"), key=lambda p: p.stat().st_mtime):
            if p.is_file() and p.suffix.lower() == ".pdf" and not p.name.endswith(PARTIAL):
                items.append(Item(p, "pdf"))
    inbox = NOTES / "inbox"
    for p in sorted(inbox.glob("*.norg")):
        items.append(Item(p, "note"))
    for p in sorted((inbox / "phone").glob("*")) if (inbox / "phone").is_dir() else []:
        if p.is_file() and not p.name.startswith((".", "~")):  # Syncthing temp files are hidden
            suf = p.suffix.lower()
            kind = "photo" if suf in PHOTO else "pdf" if suf == ".pdf" else "text" if suf in PHONE_TEXT else "other"
            items.append(Item(p, kind))
    for it in items:
        e = s.get(str(it.path))
        it.snoozed = bool(e and e.get("until", "") > now)
    return items if include_snoozed else [i for i in items if not i.snoozed]


# ------------------------------------------------------------ misc
def trash(p: Path) -> None:
    """Move a file to the desktop Trash, never delete it.

    Parameters
    ----------
    p : Path
        The file.
    """
    if shutil.which("gio") and subprocess.run(["gio", "trash", str(p)]).returncode == 0:
        return
    t = HOME / ".local/share/Trash/files"
    t.mkdir(parents=True, exist_ok=True)
    shutil.move(str(p), t / p.name)


def unique(p: Path) -> Path:
    """Find a free file name next to a path.

    Parameters
    ----------
    p : Path
        The wanted path.

    Returns
    -------
    Path
        ``p`` itself when free, else ``p`` with ``-2``, ``-3`` ... added.
    """
    if not p.exists():
        return p
    for i in range(2, 100):
        q = p.with_name(f"{p.stem}-{i}{p.suffix}")
        if not q.exists():
            return q
    raise FileExistsError(p)


def notify(title: str, body: str = "", urgency: str = "normal") -> None:
    """Show a desktop notification (printed instead under NOTES_FILE_DRY).

    Parameters
    ----------
    title : str
        First line.
    body : str, optional
        The rest.
    urgency : str, optional
        low, normal or critical.
    """
    if os.environ.get("NOTES_FILE_DRY"):
        print(f"[notify] {title}: {body}")
        return
    if shutil.which("notify-send"):
        subprocess.run(["notify-send", "-a", "notes", "-u", urgency, title, body], check=False)
