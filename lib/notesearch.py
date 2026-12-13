"""Search the notes, course books and PDFs by meaning and by words, typos forgiven.

Runs in its own small environment (``~/.local/share/notes-search/venv``:
model2vec, rapidfuzz, numpy; no PyTorch), started by ``notes-search``::

    python -I notesearch.py index [--quiet]     update the index (the timer runs it)
    python -I notesearch.py serve               answer queries on a socket (systemd starts it)
    python -I notesearch.py query [--json] [-n N] [--in COMMUNITY] [--kind KIND] WORDS...

What is searched: every corpus file (lib/corpus.py: notes in ~/notes, reading
cards included, course notes and books in ~/Master, ~/Work and ~/code, one
file of each source/output pair, copies left out), text files section by
section, notebooks by their Markdown cells, PDFs page by page (pdftotext). A
PDF on the Boox shelf that notes-ocr has read is searched through its layout
instead: equations as LaTeX, and each hit knows its page and block.

Each file says whose words it holds (``role``: yours, material, transcript),
and a query can ask for yours only. Your chapters and reports are read as
PDFs: a source with a rendered PDF (``read``) is searched in its own text, and
each passage gets the page of its section in that PDF (from the PDF's
outline), so a hit opens the PDF where you read it and the source where you
edit it.

How a query is answered:

1. **Words.** SQLite FTS5 with BM25 (Porter stems, accents ignored; headings
   count double). A query word the index doesn't have is also matched to the
   closest words it does have (edit distance 1, or 2 for long words; the most
   common first), so "teleportaion" finds teleportation.
2. **Meaning.** potion-retrieval-32M (model2vec, MIT): static word vectors
   distilled from a sentence-embedding model and tuned for retrieval. A
   passage's vector is the mean of its words' vectors, so nothing heavier
   than a lookup and a dot product runs, and nothing generates text.
3. The two rankings are fused (reciprocal rank, k = 60). A passage that
   appears in two copies of the same text counts once, in the preferred copy
   (~/notes first, an "old" or "colored" copy last). Results are files, each
   with its best passages.

On 23 paraphrased questions about the course chapters (2026-12-08) this put
the right chapter first 13 times and in the top five 20 times, against 11
and 17 for words alone; a transformer (e5-small) did no better and indexes
4000 times slower on this CPU.
"""
from __future__ import annotations

import argparse
import hashlib
import html
import json
import os
import re
import socket
import sqlite3
import subprocess
import sys
import time
from collections import Counter
from pathlib import Path

LIB = Path(__file__).resolve().parent
sys.path.insert(0, str(LIB))
import corpus  # noqa: E402  (stdlib only)
import notesys as ns  # noqa: E402

VERSION = 2          # 2: roles, the PDF a source is read in, its pages
MODEL_REPO, MODEL_REV = "minishlab/potion-retrieval-32M", "6fc8051fab2a1e0ee76689cf08c853792ac285e7"
HOME = Path(os.environ.get("NOTES_SEARCH_HOME") or ns.HOME / ".local/share/notes-search")
DB = Path(os.environ.get("XDG_CACHE_HOME") or ns.HOME / ".cache") / "notes-search" / "index.sqlite"
SOCK = Path(os.environ.get("XDG_RUNTIME_DIR") or "/tmp") / "notes-search.sock"
TEXT_KINDS = {"note", "chapter", "markdown", "latex", "notebook", "pdf"}
WINDOW, STEP = 160, 140          # words per passage, and how far the next one starts
IDLE = 1800                      # the server exits after this many seconds without a query
WORD = re.compile(r"[^\W\d_]{3,}")


def log(msg: str) -> None:
    """Print a progress line on stderr.

    Parameters
    ----------
    msg : str
        The line.
    """
    print(msg, file=sys.stderr, flush=True)


# ---------------------------------------------------------------- passages

def windows(words: list[tuple[str, int]]) -> list[tuple[int, str]]:
    """Cut a section's words into overlapping passages.

    Parameters
    ----------
    words : list of (str, int)
        Each word with its line (or page) number.

    Returns
    -------
    list of (int, str)
        The line of each passage's first word, and its text.
    """
    out = []
    for i in range(0, len(words), STEP):
        w = words[i:i + WINDOW]
        if len(w) < 8 and out:
            break
        if len(w) >= 3:
            out.append((w[0][1], " ".join(x for x, _ in w)))
    return out


def sections(lines: list[str], ext: str) -> list[tuple[str, list[tuple[str, int]]]]:
    """Split a text file into sections (heading, words with their line numbers).

    Front matter, Norg's meta block and code blocks are left out; maths stays.

    Parameters
    ----------
    lines : list of str
        The file's lines.
    ext : str
        ``.norg``, ``.qmd``, ``.rmd``, ``.md`` or ``.tex``.

    Returns
    -------
    list of (str, list of (str, int))
        Sections in order; the first may have an empty heading.
    """
    out: list[tuple[str, list[tuple[str, int]]]] = [("", [])]
    skip_until = None
    start = 0
    if ext in (".qmd", ".rmd", ".md") and lines and lines[0].strip() == "---":
        start = next((i + 1 for i in range(1, len(lines)) if lines[i].strip() in ("---", "...")), 0)
    if ext == ".tex":
        start = next((i + 1 for i, l in enumerate(lines) if "\\begin{document}" in l), 0)
    for n, line in enumerate(lines[start:], start + 1):
        s = line.strip()
        if skip_until:
            if re.match(skip_until, s):
                skip_until = None
            continue
        head = None
        if ext == ".norg":
            if s.startswith("@document.meta") or s.startswith("@code"):
                skip_until = r"^@end"
                continue
            if s.startswith("@"):
                continue                                  # @math, @end: keep what is inside
            if m := re.match(r"^\*+\s+(.*)$", s):
                head = m.group(1)
        elif ext in (".qmd", ".rmd", ".md"):
            if m := re.match(r"^(```|~~~)", s):
                skip_until = "^" + re.escape(m.group(1)) + r"\s*$"
                continue
            if s.startswith(":::") or s.startswith("<!--"):
                continue
            if m := re.match(r"^#{1,6}\s+(.*?)\s*(\{[^}]*\})?$", s):
                head = m.group(1)
        else:  # .tex
            line = re.sub(r"(?<!\\)%.*", "", line)
            if m := re.search(r"\\(?:part|chapter|section|subsection|subsubsection)\*?\{([^}]*)\}", line):
                head = m.group(1)
            line = re.sub(r"\\(?:label|ref|eqref|cite[pt]?|includegraphics)(\[[^]]*\])?\{[^}]*\}", " ", line)
        if head is not None:
            out.append((head.strip(), []))
            continue
        out[-1][1].extend((w, n) for w in line.split())
    return [(h, ws) for h, ws in out if ws]


def text_passages(path: Path) -> list[dict]:
    """Read a text file's passages.

    Parameters
    ----------
    path : Path
        A ``.norg``, ``.qmd``, ``.rmd``, ``.md``, ``.tex`` or ``.ipynb`` file.

    Returns
    -------
    list of dict
        ``{"line", "heading", "body"}`` per passage (``line`` is None for a
        notebook, whose Markdown cells are what is read).
    """
    ext = path.suffix.lower()
    try:
        if ext == ".ipynb":
            cells = json.loads(path.read_text(errors="replace")).get("cells", [])
            md = "\n".join("".join(c.get("source", [])) for c in cells if c.get("cell_type") == "markdown")
            return [dict(line=None, heading=h, body=b) for h, ws in sections(md.splitlines(), ".md")
                    for _, b in windows(ws)]
        lines = path.read_text(errors="replace").splitlines()
    except (OSError, ValueError):
        return []
    return [dict(line=line, heading=h, body=b) for h, ws in sections(lines, ext) for line, b in windows(ws)]


def pdf_passages(path: Path) -> list[dict]:
    """Read a PDF's passages, page by page, with pdftotext.

    Parameters
    ----------
    path : Path
        The PDF.

    Returns
    -------
    list of dict
        ``{"page", "heading", "body"}`` per passage; empty when the PDF can't be read.
    """
    try:
        r = subprocess.run(["pdftotext", "-enc", "UTF-8", str(path), "-"], capture_output=True, timeout=300)
    except (OSError, subprocess.TimeoutExpired):
        return []
    out = []
    for page, text in enumerate(r.stdout.decode(errors="replace").split("\f"), 1):
        for _, body in windows([(w, page) for w in text.split()]):
            out.append(dict(page=page, heading=f"p. {page}", body=body))
    return out


def layout_passages(layout: Path) -> list[dict]:
    """Read a shelf PDF's passages from its notes-ocr layout: block by block, equations as LaTeX.

    Parameters
    ----------
    layout : Path
        A ``.layout.json``.

    Returns
    -------
    list of dict
        ``{"page", "block", "heading", "body"}`` per passage; the heading is
        the nearest title above it.
    """
    try:
        d = json.loads(layout.read_text())
    except (OSError, ValueError):
        return []
    out, title = [], ""
    for p in d.get("pages", []):
        words: list[tuple[str, int]] = []
        for b in p.get("blocks", []):
            if b["kind"] == "title":
                title = b.get("text", "")
            if b["kind"] == "equation":
                text = f"$${b.get('latex', '')}$$" + (f" ({b['number']})" if b.get("number") else "")
            else:
                text = b.get("text", "")
            words += [(w, b["k"]) for w in text.split()]
        for k, body in windows(words):
            out.append(dict(page=p["n"], block=k, heading=title or f"p. {p['n']}", body=body))
    return out


def outline(pdf: Path) -> list[tuple[int, int, str]]:
    """Read a PDF's outline (its bookmarks: chapters and sections).

    Parameters
    ----------
    pdf : Path
        The PDF.

    Returns
    -------
    list of (int, int, str)
        Depth, page (1-based) and title of each entry, in order; empty when
        it has none.
    """
    try:
        xml = subprocess.run(["pdftohtml", "-xml", "-i", "-stdout", "-f", "1", "-l", "1", str(pdf)],
                             capture_output=True, text=True, errors="replace", timeout=120).stdout
    except (OSError, subprocess.TimeoutExpired):
        return []
    m = re.search(r"<outline>.*</outline>", xml, re.S)
    out, depth = [], 0
    for t in re.finditer(r'<outline>|</outline>|<item page="(\d+)">(.*?)</item>', m.group(0) if m else "", re.S):
        if t.group(0) == "<outline>":
            depth += 1
        elif t.group(0) == "</outline>":
            depth -= 1
        else:
            out.append((depth, int(t.group(1)), html.unescape(re.sub(r"<[^>]+>", "", t.group(2))).strip()))
    return out


def _norm(t: str) -> str:
    """Reduce a heading to its words, so the source's and the PDF's compare.

    Parameters
    ----------
    t : str
        A heading.

    Returns
    -------
    str
        Lower-case words, no maths markup or punctuation.
    """
    t = re.sub(r"\\[a-zA-Z]+|[$\\{}^_]", " ", html.unescape(t))
    return " ".join(re.findall(r"\w+", t.lower()))


def place_on_pages(passages: list[dict], items: list[tuple[int, int, str]], title: str, whole: bool) -> None:
    """Give a source's passages the PDF page where you read them.

    A chapter's range is its entry in the book's outline up to the next
    entry at its depth; each section heading is then found in that range
    (from the last one found on), and its passages take its page. A document
    rendered on its own (``whole``) uses the whole outline.

    Parameters
    ----------
    passages : list of dict
        From ``text_passages``, in reading order; ``page`` is set in place.
    items : list of (int, int, str)
        The PDF's outline.
    title : str
        The source's title, as its chapter is named in the outline.
    whole : bool
        The PDF is this source alone, not a book of chapters.
    """
    from rapidfuzz import fuzz
    want = _norm(title)
    start = next((i for i, (_, _, x) in enumerate(items) if want and fuzz.ratio(_norm(x), want) >= 90), None)
    if start is not None:
        depth = items[start][0]
        end = next((k for k in range(start + 1, len(items)) if items[k][0] <= depth), len(items))
        scope, page = items[start:end], items[start][1]
    elif whole:
        scope, page = items, 1
    else:
        return                       # not found in the book: no page rather than a wrong one
    at = 0
    for c in passages:
        h = _norm(c.get("heading") or "")
        if h:
            found = next((k for k in list(range(at, len(scope))) + list(range(at))
                          if fuzz.ratio(_norm(scope[k][2]), h) >= 90), None)
            if found is not None:
                at, page = found, scope[found][1]
        c["page"] = page


def title_of(f: dict) -> str:
    """Give a file's title, or its name when the title is a PDF's junk metadata.

    Parameters
    ----------
    f : dict
        A corpus file.

    Returns
    -------
    str
        The title.
    """
    t = re.sub(r"(?i)\.(pdf|docx?|tex|dvi|ps|pptx?)$", "", (f.get("title") or "").strip())
    if len(t) < 4 or re.match(r"(?i)^(untitled|subject:|author:|microsoft (word|powerpoint)|title:?$|"
                              r"document\d*$|presentation\d*$|slide \d|\d+$)", t):
        return Path(f["path"]).stem.replace("_", " ")
    return t


def own_notes() -> list[dict]:
    """List every note in ~/notes the corpus leaves out: hub pages, the inbox, loose notes.

    The corpus takes only notes inside a community's folder (for the map);
    search takes them all, except the generated home page, the templates
    and Syncthing's folders.

    Returns
    -------
    list of dict
        Corpus-like entries: ``path``, ``kind`` (note), ``community``,
        ``community_label``, ``title``.
    """
    out = []
    for p in sorted(ns.NOTES.rglob("*.norg")):
        rel = p.relative_to(ns.NOTES)
        if rel == Path("index.norg") or ".sync-conflict-" in p.name or \
                any(part.startswith(("_", ".")) for part in rel.parts[:-1]):
            continue
        com = rel.parts[0] if len(rel.parts) > 1 else "notes"
        title = ns.read_meta(p).get("title", "") if p.stat().st_size < 2_000_000 else ""
        out.append(dict(path=str(p), kind="note", community=com, community_label=com, title=title or p.stem))
    return out


def preference(path: str) -> int:
    """Rank a file among copies of the same text: lower is shown.

    Parameters
    ----------
    path : str
        The file.

    Returns
    -------
    int
        0 for ~/notes, 1 for a ``notes`` folder, 3 for an old, colored or
        backup copy, 2 otherwise.
    """
    if path.startswith(str(ns.NOTES) + "/"):
        return 0
    if re.search(r"(?i)(old|colou?red|backup|copy)", path):
        return 3
    return 1 if "/notes/" in path else 2


def digest(text: str) -> str:
    """Hash a passage's words, so copies of the same text match.

    Parameters
    ----------
    text : str
        The passage.

    Returns
    -------
    str
        A short hex digest of its lower-cased letters and digits.
    """
    return hashlib.blake2b(re.sub(r"\W+", "", text.lower()).encode(), digest_size=12).hexdigest()


# ---------------------------------------------------------------- the index

def connect() -> sqlite3.Connection:
    """Open the index, creating its tables the first time.

    Returns
    -------
    sqlite3.Connection
        The database (``~/.cache/notes-search/index.sqlite``).
    """
    DB.parent.mkdir(parents=True, exist_ok=True)
    db = sqlite3.connect(DB, timeout=60)
    db.executescript("PRAGMA journal_mode=WAL; CREATE TABLE IF NOT EXISTS meta(key TEXT PRIMARY KEY, value TEXT);")
    v = db.execute("SELECT value FROM meta WHERE key='version'").fetchone()
    if v and int(v[0]) != VERSION:   # files and passages read again; the vectors stay (a passage's text is its key)
        db.executescript("DROP TABLE IF EXISTS fts; DROP TABLE IF EXISTS chunks; DROP TABLE IF EXISTS files; "
                         "DROP TABLE IF EXISTS words;")
    db.executescript("""
        CREATE TABLE IF NOT EXISTS files(path TEXT PRIMARY KEY, mtime REAL, size INTEGER, kind TEXT,
            community TEXT, label TEXT, title TEXT, pref INTEGER, source TEXT, role TEXT, read TEXT,
            stale INTEGER);
        CREATE TABLE IF NOT EXISTS chunks(id INTEGER PRIMARY KEY, path TEXT, line INTEGER, page INTEGER,
            block INTEGER, heading TEXT, body TEXT, hash TEXT);
        CREATE INDEX IF NOT EXISTS chunks_path ON chunks(path);
        CREATE INDEX IF NOT EXISTS chunks_hash ON chunks(hash);
        CREATE VIRTUAL TABLE IF NOT EXISTS fts USING fts5(heading, body, content='chunks', content_rowid='id',
            tokenize='porter unicode61 remove_diacritics 2');
        CREATE TRIGGER IF NOT EXISTS chunks_ai AFTER INSERT ON chunks BEGIN
            INSERT INTO fts(rowid, heading, body) VALUES (new.id, new.heading, new.body); END;
        CREATE TRIGGER IF NOT EXISTS chunks_ad AFTER DELETE ON chunks BEGIN
            INSERT INTO fts(fts, rowid, heading, body) VALUES ('delete', old.id, old.heading, old.body); END;
        CREATE TABLE IF NOT EXISTS vecs(hash TEXT PRIMARY KEY, v BLOB);
        CREATE TABLE IF NOT EXISTS words(w TEXT PRIMARY KEY, df INTEGER);
    """)
    db.execute("INSERT OR REPLACE INTO meta VALUES ('version', ?)", (str(VERSION),))
    db.commit()   # never leave a write open: the server's connection would lock the indexer out
    return db


def model():
    """Load potion-retrieval-32M from the local copy (``notes-search setup`` gets it).

    Returns
    -------
    model2vec.StaticModel
        The model.
    """
    from huggingface_hub import snapshot_download
    from model2vec import StaticModel
    os.environ.setdefault("HF_HUB_CACHE", str(HOME / "models"))
    return StaticModel.from_pretrained(snapshot_download(MODEL_REPO, revision=MODEL_REV, local_files_only=True))


def shelf_layouts() -> dict[str, Path]:
    """Map each shelf PDF's original to its notes-ocr layout, where one exists.

    Returns
    -------
    dict
        Original path (expanded) to ``.layout.json``.
    """
    import boox
    out = {}
    for r in boox.shelf():
        lay = (ns.NOTES / r["shelf"]).with_suffix(".layout.json")
        if lay.exists():
            out[str(ns.expand(r["original"]))] = lay
    return out


def index(quiet: bool = False) -> None:
    """Bring the index up to date: changed files read again, their passages embedded.

    Parameters
    ----------
    quiet : bool
        Report only the totals.
    """
    t0 = time.time()
    db = connect()
    known = {p: (m, s, src) for p, m, s, src in db.execute("SELECT path, mtime, size, source FROM files")}
    layouts = shelf_layouts()
    outlines: dict[str, list] = {}
    files = [f for f in corpus.load() if f["kind"] in TEXT_KINDS]
    have = {f["path"] for f in files}
    files += [f for f in own_notes() if f["path"] not in have]
    seen, changed = set(), 0
    words_delta: Counter = Counter()
    for f in sorted(files, key=lambda f: (preference(f["path"]), f["path"])):
        path = f["path"]
        seen.add(path)
        p = Path(path)
        try:
            st = p.stat()
        except OSError:
            continue
        src = str(layouts.get(path, ""))
        src_m = Path(src).stat().st_mtime if src else 0
        read = f.get("read") or ""
        read_m = Path(read).stat().st_mtime if read and Path(read).exists() else 0
        mtime = max(st.st_mtime, src_m, read_m)          # a new render moves the pages
        if known.get(path) == (mtime, st.st_size, src):
            db.execute("UPDATE files SET title=?, role=?, stale=? WHERE path=?",
                       (title_of(f), f.get("role") or "yours", int(bool(f.get("stale"))), path))
            continue
        for (body,) in db.execute("SELECT body FROM chunks WHERE path=?", (path,)):
            words_delta.subtract(set(WORD.findall(body.lower())))
        db.execute("DELETE FROM chunks WHERE path=?", (path,))
        if src:
            passages = layout_passages(Path(src))
        elif f["kind"] == "pdf":
            passages = pdf_passages(p)
        else:
            passages = text_passages(p)
            if read:
                if read not in outlines:
                    outlines[read] = outline(Path(read))
                place_on_pages(passages, outlines[read], f.get("own_title") or f.get("title") or "",
                               whole=Path(read).stem == p.stem)
        for c in passages:
            db.execute("INSERT INTO chunks(path, line, page, block, heading, body, hash) VALUES (?,?,?,?,?,?,?)",
                       (path, c.get("line"), c.get("page"), c.get("block"), c["heading"], c["body"],
                        digest(c["heading"] + " " + c["body"])))
            words_delta.update(set(WORD.findall(c["body"].lower())))
        db.execute("INSERT OR REPLACE INTO files VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
                   (path, mtime, st.st_size, f["kind"], f["community"], f.get("community_label") or f["community"],
                    title_of(f), preference(path), src, f.get("role") or "yours", read, int(bool(f.get("stale")))))
        changed += 1
        if not quiet and changed % 50 == 0:
            log(f"  {changed} files read …")
            db.commit()
    gone = [p for p in known if p not in seen]
    for path in gone:
        for (body,) in db.execute("SELECT body FROM chunks WHERE path=?", (path,)):
            words_delta.subtract(set(WORD.findall(body.lower())))
        db.execute("DELETE FROM chunks WHERE path=?", (path,))
        db.execute("DELETE FROM files WHERE path=?", (path,))
    for w, d in words_delta.items():
        if d:
            db.execute("INSERT INTO words VALUES (?, ?) ON CONFLICT(w) DO UPDATE SET df = df + excluded.df", (w, d))
    db.execute("DELETE FROM words WHERE df <= 0")
    db.execute("DELETE FROM vecs WHERE hash NOT IN (SELECT hash FROM chunks)")
    todo = db.execute("""SELECT c.hash, f.title, c.heading, c.body FROM chunks c JOIN files f ON f.path = c.path
                         WHERE c.hash NOT IN (SELECT hash FROM vecs) GROUP BY c.hash""").fetchall()
    if todo:
        import numpy as np
        m = model()
        for i in range(0, len(todo), 4096):
            part = todo[i:i + 4096]
            v = m.encode([f"{t}. {h}. {b}" for _, t, h, b in part], normalize=True).astype(np.float16)
            db.executemany("INSERT OR REPLACE INTO vecs VALUES (?, ?)", [(h, x.tobytes()) for (h, *_), x in zip(part, v)])
    if changed or gone or todo:
        db.execute("INSERT OR REPLACE INTO meta VALUES ('generation', ?)", (str(time.time()),))
        db.execute("INSERT INTO fts(fts) VALUES ('optimize')")
    db.execute("INSERT OR REPLACE INTO meta VALUES ('indexed', ?)", (time.strftime("%Y-%m-%d %H:%M"),))
    db.commit()
    n_files, n_chunks = db.execute("SELECT (SELECT count(*) FROM files), (SELECT count(*) FROM chunks)").fetchone()
    log(f"{changed} files read again, {len(gone)} gone, {len(todo)} passages embedded; "
        f"{n_files} files, {n_chunks} passages ({time.time() - t0:.0f} s)")


# ---------------------------------------------------------------- queries

class Engine:
    """The index in memory: passage vectors, the vocabulary, the model."""

    def __init__(self) -> None:
        self.db = connect()
        self.model = model()
        self.generation = None
        self.refresh()

    def refresh(self) -> None:
        """Load the vectors and the vocabulary again when the index has changed since."""
        import numpy as np
        g = self.db.execute("SELECT value FROM meta WHERE key='generation'").fetchone()
        if g == self.generation:
            return
        rows = self.db.execute("SELECT c.id, v.v FROM chunks c JOIN vecs v ON v.hash = c.hash ORDER BY c.id").fetchall()
        self.ids = np.array([r[0] for r in rows], dtype=np.int64)
        self.vecs = (np.frombuffer(b"".join(r[1] for r in rows), dtype=np.float16).reshape(len(rows), -1)
                     .astype(np.float32) if rows else np.zeros((0, 1), dtype=np.float32))   # ~130 MB, but fast
        self.vocab = dict(self.db.execute("SELECT w, df FROM words"))
        self.words = list(self.vocab)
        self.generation = g

    def corrections(self, terms: list[str]) -> dict[str, list[str]]:
        """Find, for each query word the index lacks, the closest words it has.

        Parameters
        ----------
        terms : list of str
            The query's words, lower-cased.

        Returns
        -------
        dict
            Each word to itself plus up to three corrections (most common first).
        """
        from rapidfuzz import process
        from rapidfuzz.distance import Levenshtein
        out = {}
        for t in terms:
            alts = []
            if len(t) >= 4 and self.vocab.get(t, 0) <= 1:
                cut = 1 if len(t) < 7 else 2
                hits = process.extract(t, self.words, scorer=Levenshtein.distance, score_cutoff=cut, limit=20)
                alts = [w for w, _, _ in sorted(hits, key=lambda h: (h[1], -self.vocab[h[0]])) if w != t][:3]
            out[t] = [t] + alts
        return out

    def query(self, q: str, n: int = 20, community: str | None = None, kind: str | None = None,
              path: str | None = None, exclude: list[str] | None = None, hits: int = 3,
              mine: bool | None = None) -> dict:
        """Answer a query.

        Parameters
        ----------
        q : str
            The words.
        n : int
            How many files.
        community : str or None
            Only this community (its slug).
        kind : str or None
            Only ``notes`` (text files), ``pdf`` or a corpus kind.
        path : str or None
            Only this file: its best passages, ranked among its own, not the
            whole index's (for "where does this source answer my question?").
        exclude : list of str or None
            Leave these files out (for "what do my other notes say?").
        hits : int
            Up to how many passages per file.
        mine : bool or None
            True: only your own writing; False: only what you read (material,
            transcripts); None: both.

        Returns
        -------
        dict
            ``{"query", "corrected", "results": [{"path", "title", "community",
            "label", "kind", "role", "read", "stale", "score", "sim", "hits":
            [{"line", "page", "block", "heading", "snippet", "sim"}]}], "ms"}``;
            ``read`` is the PDF a source is read in (its hits' pages are
            that PDF's), empty when the file is read as it is.
        """
        import numpy as np
        t0 = time.time()
        self.refresh()
        terms = [t for t in re.findall(r"[^\W_]+", q.lower()) if t]
        fixes = self.corrections(terms)
        corrected = " ".join(fixes[t][1] if self.vocab.get(t, 0) == 0 and len(fixes[t]) > 1 else t for t in terms)
        pool = 1500 if (community or kind or exclude or mine is not None) else 400
        score: dict[int, float] = {}
        cosine: dict[int, float] = {}                  # how close in meaning, for "is this about anything here?"
        # One file: rank its own passages only, so a long book's best page
        # isn't crowded out by the rest of the index.
        own = None
        if path:
            own = np.array([i for (i,) in self.db.execute("SELECT id FROM chunks WHERE path=? ORDER BY id", (path,))],
                           dtype=np.int64)
            pool = max(len(own), 1)
        groups = [" OR ".join('"' + w.replace('"', "") + '"' for w in fixes[t]) for t in terms]
        if groups:
            match = " OR ".join(f"({g})" for g in groups)
            only = " AND rowid IN (SELECT id FROM chunks WHERE path=?)" if path else ""
            try:
                rows = self.db.execute(f"SELECT rowid FROM fts WHERE fts MATCH ?{only} ORDER BY bm25(fts, 2.0, 1.0) LIMIT ?",
                                       (match, *([path] if path else []), pool)).fetchall()
            except sqlite3.OperationalError:
                rows = []
            for r, (i,) in enumerate(rows):
                score[i] = score.get(i, 0.0) + 1 / (60 + r)
        if len(self.ids) and corrected.strip() and (own is None or len(own)):
            qv = self.model.encode([corrected], normalize=True)[0].astype(np.float32)
            rows_of = np.searchsorted(self.ids, own) if own is not None else None
            if rows_of is not None:
                rows_of = rows_of[(rows_of < len(self.ids)) & (self.ids[np.minimum(rows_of, len(self.ids) - 1)] == own)]
            sims = self.vecs[rows_of] @ qv if rows_of is not None else self.vecs @ qv
            top = np.argpartition(-sims, min(pool, len(sims) - 1))[:pool] if len(sims) > 1 else np.arange(len(sims))
            for r, k in enumerate(top[np.argsort(-sims[top])]):
                j = int(rows_of[k]) if rows_of is not None else int(k)
                k = int(k)
                i = int(self.ids[j])
                score[i] = score.get(i, 0.0) + 1 / (60 + r)
                cosine[i] = float(sims[k])
        if not score:
            return dict(query=q, corrected=corrected if corrected != " ".join(terms) else "", results=[],
                        ms=int(1000 * (time.time() - t0)))
        ranked = sorted(score, key=lambda i: -score[i])[:pool]
        marks = ",".join("?" * len(ranked))
        info = {r[0]: r[1:] for r in self.db.execute(
            f"""SELECT c.id, c.path, c.line, c.page, c.block, c.heading, c.body, c.hash, f.title, f.community,
                       f.label, f.kind, f.pref, f.role, f.read, f.stale
                FROM chunks c JOIN files f ON f.path = c.path WHERE c.id IN ({marks})""", ranked)}
        best_of_hash: dict[str, int] = {}
        for i in ranked:
            if i not in info:
                continue
            h, pref = info[i][6], info[i][11]
            j = best_of_hash.get(h)
            if j is None or pref < info[j][11]:
                best_of_hash[h] = i
        words = sorted({w for alts in fixes.values() for w in alts}, key=len, reverse=True)
        skip = set(exclude or [])
        files: dict[str, dict] = {}
        for i in ranked:
            if i not in info or best_of_hash.get(info[i][6]) != i:
                continue
            path_, line, page, block, heading, body, _, title, com, label, k, _, role, read, stale = info[i]
            if (community and com != community) or (path and path != path_) or (exclude and path_ in skip):
                continue
            if mine is not None and (role == "yours") != mine:
                continue
            if kind and not (k == kind or (kind == "notes" and k != "pdf")):
                continue
            f = files.setdefault(path_, dict(path=path_, title=title, community=com, label=label, kind=k,
                                             role=role or "yours", read=read or "", stale=bool(stale),
                                             score=0.0, sim=0.0, hits=[]))
            f["score"] = max(f["score"], score[i])
            f["sim"] = round(max(f["sim"], cosine.get(i, 0.0)), 3)
            if len(f["hits"]) < hits:
                f["hits"].append(dict(line=line, page=page, block=block, heading=heading,
                                      snippet=snippet(body, words), sim=round(cosine.get(i, 0.0), 3)))
        results = sorted(files.values(), key=lambda f: -f["score"])[:n]
        return dict(query=q, corrected=corrected if corrected != " ".join(terms) else "",
                    results=results, ms=int(1000 * (time.time() - t0)))


def snippet(body: str, words: list[str], width: int = 220) -> str:
    """Cut the part of a passage around the first query word it has.

    Parameters
    ----------
    body : str
        The passage.
    words : list of str
        The query's words and their corrections, longest first.
    width : int
        About how many characters.

    Returns
    -------
    str
        The cut, with … where it was cut.
    """
    low = body.lower()
    at = min((i for i in (low.find(w) for w in words if len(w) >= 3) if i >= 0), default=0)
    a = max(0, at - width // 3)
    b = min(len(body), a + width)
    return ("…" if a else "") + body[a:b].strip() + ("…" if b < len(body) else "")


# ---------------------------------------------------------------- the server

def serve() -> None:
    """Answer queries on the socket, one JSON line in, one out, until idle for ``IDLE`` seconds.

    systemd's notes-search.socket passes the listening socket (socket
    activation); started by hand, it makes its own at ``SOCK``.
    """
    if os.environ.get("LISTEN_PID") == str(os.getpid()) and int(os.environ.get("LISTEN_FDS", "0")) >= 1:
        srv = socket.socket(fileno=3)
    else:
        SOCK.unlink(missing_ok=True)
        srv = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        srv.bind(str(SOCK))
        srv.listen()
    engine = Engine()
    srv.settimeout(IDLE)
    while True:
        try:
            conn, _ = srv.accept()
        except socket.timeout:
            break
        with conn:
            conn.settimeout(10)
            data = b""
            try:
                while not data.endswith(b"\n"):
                    part = conn.recv(65536)
                    if not part:
                        break
                    data += part
                req = json.loads(data or b"{}")
                res = engine.query(req.get("q", ""), int(req.get("n", 20)), req.get("community"), req.get("kind"),
                                   req.get("path"), req.get("exclude"), int(req.get("hits", 3)), req.get("mine"))
            except Exception as e:   # one bad request mustn't stop the server
                res = dict(error=f"{type(e).__name__}: {e}")
            try:
                conn.sendall(json.dumps(res, ensure_ascii=False).encode() + b"\n")
            except OSError:
                pass


def main() -> None:
    """Parse the command line and run the command."""
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    sub = ap.add_subparsers(dest="cmd", required=True)
    i = sub.add_parser("index")
    i.add_argument("--quiet", action="store_true")
    sub.add_parser("serve")
    q = sub.add_parser("query")
    q.add_argument("words", nargs="+")
    q.add_argument("-n", type=int, default=20)
    q.add_argument("--in", dest="community")
    q.add_argument("--kind")
    q.add_argument("--path")
    q.add_argument("--exclude", action="append")
    q.add_argument("--hits", type=int, default=3)
    q.add_argument("--mine", action="store_const", const=True, default=None)
    q.add_argument("--material", action="store_const", const=False, dest="mine")
    args = ap.parse_args()
    if args.cmd == "index":
        index(args.quiet)
    elif args.cmd == "serve":
        serve()
    else:
        print(json.dumps(Engine().query(" ".join(args.words), args.n, args.community, args.kind, args.path,
                                        args.exclude, args.hits, args.mine), ensure_ascii=False))


if __name__ == "__main__":
    main()
