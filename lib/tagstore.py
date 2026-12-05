"""Tags: the edges between files and stimuli, with who set them.

~/notes/_tags/tags.tsv   one edge per line: path<TAB>tag<TAB>source<TAB>date
    source  me       you (filing, `notes-tag set`, `notes-tag review`)
            claude   the first pass (vocabulary rules written by Claude)
            machine  read from the file itself (PDF Keywords field, arXiv category)
    A file's own metadata (norg `categories:`, Quarto `categories:`, a tex
    `% categories:` line) also counts as `me`; it is read live, not copied here.
    Once a file has `me` tags, the other sources are ignored for it.

~/notes/_tags/vocabulary.tsv   tag<TAB>kind<TAB>aliases: the shared tags, which
    of them are methods, and the synonyms merged into each. Unlisted tags are
    fine (free tags).

The community a file lives in is metadata, never a tag (B, the files x tags
matrix, has no folder edges), so the network can be compared with the folders.
"""
from __future__ import annotations

import datetime as dt
import json
import os
import re
from collections import defaultdict
from dataclasses import dataclass, field
from pathlib import Path

HOME = Path.home()
NOTES = Path(os.environ.get("NOTES_DIR") or HOME / "notes")
TAGS = NOTES / "_tags" / "tags.tsv"
VOCAB = NOTES / "_tags" / "vocabulary.tsv"
SOURCES = ("me", "claude", "machine")
MAX_AUTO = 8           # at most this many claude tags per file
THRESHOLD = 3          # score needed: title hit 3, heading hit 2, each body mention 1 (max 3)
HEADER = "# path\ttag\tsource\tdate   (see projnotes lib/tagstore.py)\n"


def tilde(p) -> str:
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


def expand(p: str) -> str:
    """Expand ~ in a stored path.

    Parameters
    ----------
    p : str
        A path, possibly starting with ``~``.

    Returns
    -------
    str
        The absolute path.
    """
    return str(Path(os.path.expanduser(p)))


# ------------------------------------------------------------ vocabulary
@dataclass
class Tag:
    """A vocabulary entry.

    Attributes
    ----------
    name : str
        The tag.
    kind : str
        ``method`` or empty (a free tag).
    pattern : re.Pattern or None
        Matches the tag and its synonyms as whole words.
    aliases : list of str
        The synonyms as written in vocabulary.tsv.
    """
    name: str
    kind: str = ""
    pattern: re.Pattern | None = None
    aliases: list[str] = field(default_factory=list)


def _alt(a: str) -> str:
    a = a.strip()
    return a.replace(" ", r"[\s\-_]+") if a else ""


def vocabulary() -> dict[str, Tag]:
    """Read ~/notes/_tags/vocabulary.tsv.

    Returns
    -------
    dict of str to Tag
        Tag name to entry; empty when there is no vocabulary file.
    """
    out: dict[str, Tag] = {}
    if not VOCAB.exists():
        return out
    for line in VOCAB.read_text().splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        parts = line.split("\t") + ["", ""]
        name, kind, aliases = parts[0].strip().lower(), parts[1].strip(), parts[2]
        alts = [_alt(re.escape(name).replace(r"\ ", " ").replace(r"\-", "-"))] + \
               [_alt(a) for a in aliases.split(" | ") if a.strip()]
        rx = re.compile(r"(?<![a-z0-9])(?:" + "|".join(x for x in alts if x) + r")(?![a-z0-9])", re.I)
        out[name] = Tag(name, kind, rx, [a.strip() for a in aliases.split(" | ") if a.strip()])
    return out


def normalize(tag: str, vocab: dict[str, Tag] | None = None) -> str:
    """Bring a tag to its canonical form.

    Parameters
    ----------
    tag : str
        A tag as typed or found.
    vocab : dict of str to Tag, optional
        The vocabulary (default: read it).

    Returns
    -------
    str
        Lowercase and trimmed, replaced by the vocabulary tag it is a
        synonym of, if any.
    """
    t = re.sub(r"\s+", " ", tag.strip().lower().replace("–", "-"))
    vocab = vocab if vocab is not None else vocabulary()
    if t in vocab:
        return t
    for name, v in vocab.items():
        if v.pattern and v.pattern.fullmatch(t):
            return name
    return t


def kind_of(tag: str, vocab: dict[str, Tag] | None = None) -> str:
    """Tell whether a tag is a method.

    Parameters
    ----------
    tag : str
        The tag.
    vocab : dict of str to Tag, optional
        The vocabulary (default: read it).

    Returns
    -------
    str
        ``method``, or empty for a free tag.
    """
    v = (vocab if vocab is not None else vocabulary()).get(tag)
    return v.kind if v else ""


# ------------------------------------------------------------ the edge list
def load() -> dict[str, dict[str, tuple[str, str]]]:
    """Read the edge list ~/notes/_tags/tags.tsv.

    Returns
    -------
    dict
        Absolute path to ``{tag: (source, date)}``.
    """
    out: dict[str, dict[str, tuple[str, str]]] = defaultdict(dict)
    if TAGS.exists():
        for line in TAGS.read_text().splitlines():
            if not line or line.startswith("#"):
                continue
            p, t, s, d = (line.split("\t") + ["", "", "", ""])[:4]
            if p and t:
                out[expand(p)][t] = (s or "me", d)
    return out


def save(rows: dict[str, dict[str, tuple[str, str]]]) -> None:
    """Write the edge list back to ~/notes/_tags/tags.tsv (atomically).

    Parameters
    ----------
    rows : dict
        Absolute path to ``{tag: (source, date)}``.
    """
    TAGS.parent.mkdir(parents=True, exist_ok=True)
    lines = [f"{tilde(p)}\t{t}\t{s}\t{d}" for p in sorted(rows) for t, (s, d) in sorted(rows[p].items())]
    tmp = TAGS.with_suffix(".tmp")
    tmp.write_text(HEADER + "\n".join(lines) + ("\n" if lines else ""))
    tmp.replace(TAGS)


def set_tags(path, tags: list[str], source: str = "me", rows=None, vocab=None) -> None:
    """Replace one source's tags of a file.

    Setting ``me`` tags drops the file's claude and machine tags: once
    you tag a file, your tags are its tags.

    Parameters
    ----------
    path : str or Path
        The file.
    tags : list of str
        Its tags (normalized through the vocabulary).
    source : str, optional
        me, claude or machine (default me).
    rows : dict, optional
        An edge list loaded with load() to update in memory; when omitted
        the file is read and written here.
    vocab : dict of str to Tag, optional
        The vocabulary (default: read it).
    """
    own = rows is None
    rows = load() if rows is None else rows
    vocab = vocabulary() if vocab is None else vocab
    p = str(Path(path).expanduser())
    today = dt.date.today().isoformat()
    cur = rows.get(p, {})
    keep = {} if source == "me" else {t: v for t, v in cur.items() if v[0] != source}
    for t in tags:
        t = normalize(t, vocab)
        if t:
            keep.setdefault(t, (source, cur.get(t, (source, today))[1] if cur.get(t, ("",))[0] == source else today))
    if keep:
        rows[p] = keep
    else:
        rows.pop(p, None)
    if own:
        save(rows)


def move(old, new) -> None:
    """Carry a file's tags over to its new path.

    Parameters
    ----------
    old : str or Path
        Where it was.
    new : str or Path
        Where it is now.
    """
    rows = load()
    o, n = str(Path(old).expanduser()), str(Path(new).expanduser())
    if o in rows:
        rows[n] = rows.pop(o)
        save(rows)


def meta_tags() -> dict[str, list[str]]:
    """Read the tags files carry in their own metadata.

    Norg ``categories:``, Quarto ``categories:`` and tex ``% categories:``
    lines, from the notes-index cache.

    Returns
    -------
    dict of str to list of str
        Absolute path to its tags (journal and index left out).
    """
    f = HOME / ".cache/notes-index/index.json"
    out = {}
    try:
        idx = json.loads(f.read_text())["files"]
    except (OSError, ValueError, KeyError):
        return out
    for p, v in idx.items():
        e = next((x for x in v.get("e", []) if x.get("k") == "file"), None)
        tg = [t for t in (e or {}).get("tg", []) if t and t.lower() not in ("journal", "index")]
        if tg:
            out[p] = tg
    return out


def effective(rows=None, meta=None, vocab=None) -> dict[str, dict[str, str]]:
    """Work out the tags each file has now.

    Your tags (tags.tsv source me, or the file's own metadata) win;
    otherwise the claude and machine tags count.

    Parameters
    ----------
    rows : dict, optional
        Edge list from load() (default: read it).
    meta : dict, optional
        Metadata tags from meta_tags() (default: read them).
    vocab : dict of str to Tag, optional
        The vocabulary (default: read it).

    Returns
    -------
    dict of str to dict of str to str
        Absolute path to ``{tag: source}``, only for files with tags.
    """
    rows = load() if rows is None else rows
    meta = meta_tags() if meta is None else meta
    vocab = vocabulary() if vocab is None else vocab
    out: dict[str, dict[str, str]] = {}
    for p in set(rows) | set(meta):
        mine = {normalize(t, vocab): "me" for t in meta.get(p, [])}
        mine.update({t: "me" for t, (s, _) in rows.get(p, {}).items() if s == "me"})
        out[p] = mine or {t: s for t, (s, _) in rows.get(p, {}).items()}
    return {p: t for p, t in out.items() if t}


# ------------------------------------------------------------ the claude pass
def score(d: dict, vocab: dict[str, Tag]) -> dict[str, int]:
    """Score every vocabulary tag against a file's digest.

    A title match counts 3, each heading match 2 (at most two), each body
    mention 1 (at most three); underscores count as spaces.

    Parameters
    ----------
    d : dict
        A corpus digest (``title``, ``heads``, ``body``).
    vocab : dict of str to Tag
        The vocabulary.

    Returns
    -------
    dict of str to int
        Tag to score, only tags that matched.
    """
    plain = lambda t: (t or "").replace("_", " ")  # monte_carlo, cnn_model
    title = plain(d.get("title", ""))
    heads = plain("\n".join(d.get("heads", [])))
    body = plain(d.get("body", ""))
    out = {}
    for name, v in vocab.items():
        rx = v.pattern
        s = 3 * bool(rx.search(title)) + 2 * min(2, len(rx.findall(heads))) + min(3, len(rx.findall(body)))
        if s:
            out[name] = s
    return out


def auto_tags(d: dict, vocab: dict[str, Tag]) -> list[str]:
    """Choose the first-pass tags of a file.

    Parameters
    ----------
    d : dict
        A corpus digest with its ``kind``.
    vocab : dict of str to Tag
        The vocabulary.

    Returns
    -------
    list of str
        Up to MAX_AUTO tags scoring at least THRESHOLD (one less for code,
        where an import alone is a strong signal), best first.
    """
    sc = score(d, vocab)
    need = THRESHOLD - 1 if d.get("kind") == "code" else THRESHOLD  # an import alone is a strong signal
    best = sorted((t for t, s in sc.items() if s >= need), key=lambda t: (-sc[t], t))
    return best[:MAX_AUTO]


def journal_days() -> list[tuple[str, list[str]]]:
    """Read the tag list of every journal day.

    Returns
    -------
    list of tuple of (str, list of str)
        ISO date and the tags in that entry's ``categories:`` line.
    """
    out = []
    for f in sorted((HOME / "journal").glob("*/*/*.norg")):
        m = re.search(r"(?m)^categories:\s*\[(.*)\]", f.read_text(errors="replace")[:2000])
        tags = [t.strip().lower() for t in (m.group(1) if m else "").split(",") if t.strip()]
        y, mo, d = f.parts[-3], f.parts[-2], f.stem
        out.append((f"{y}-{mo}-{d}", [t for t in tags if t != "journal"]))
    return out
