"""Automatic tags for reading PDFs, offline (poppler's pdfinfo/pdftotext only).

Tags come from, in order of trust:
  manual   your tags in ~/notes/_tags/tags.tsv (source me)   always win
  meta     the PDF's own Keywords / Subject fields
  page     a "Keywords:" / "Index Terms" / "Subject Areas:" line on pages 1-2
  arxiv    the arXiv margin stamp, e.g. [cond-mat.stat-mech]
Slides and books rarely carry any of these: they get their tags while filing.

scan() caches results by path + mtime in ~/.cache/notes-map/pdf-tags.json.
"""
import json, os, re, subprocess, sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

HOME = Path.home()
READING_DIRS = {"sources", "books", "papers", "readings", "reading", "literature", "references"}
SKIP = re.compile(r"_freeze|figure-pdf|\.tinytex|/runs/|/figures?/|/images?/|/\.git/|/_site/|/_book/")
KINDS = ["slides", "books", "papers", "readings", "exams", "moodle", "lab", "transcripts"]

ARXIV = {
    "cond-mat.stat-mech": "statistical mechanics", "cond-mat.dis-nn": "disordered systems",
    "cond-mat.soft": "soft matter", "cond-mat.quant-gas": "quantum gases",
    "q-bio.PE": "population dynamics", "q-bio.MN": "molecular networks", "q-bio.QM": "quantitative biology",
    "q-bio.NC": "neuroscience", "q-bio.BM": "biomolecules", "q-bio.CB": "cell biology",
    "physics.bio-ph": "biological physics", "physics.soc-ph": "physics and society",
    "physics.data-an": "data analysis", "physics.comp-ph": "computational physics",
    "nlin.AO": "self-organization", "nlin.CD": "chaos", "quant-ph": "quantum information",
    "cs.LG": "machine learning", "stat.ML": "machine learning", "cs.IT": "information theory",
    "math.IT": "information theory", "math.PR": "probability", "math.NA": "numerical analysis",
    "cs.NA": "numerical analysis", "math.OC": "optimization", "cs.GT": "game theory",
    "econ.TH": "economic theory", "astro-ph.CO": "cosmology", "gr-qc": "general relativity",
    "hep-th": "high energy theory", "hep-ph": "high energy phenomenology",
    "physics.optics": "optics", "cs.SI": "social networks", "stat.ME": "statistical methods",
}
ARXIV.update({
    "hep-ex": "particle physics", "cs.NE": "neural computing", "cond-mat.mes-hall": "mesoscopic physics",
    "physics.ins-det": "instrumentation", "nucl-ex": "nuclear physics", "q-fin.MF": "mathematical finance",
    "q-fin.PR": "pricing of securities", "q-fin.ST": "statistical finance", "cs.AI": "artificial intelligence",
    "physics.class-ph": "classical physics", "math.DS": "dynamical systems", "stat.TH": "statistics theory",
})
JUNK = re.compile(
    r"^(latex|pdftex|tex|microsoft|word|adobe|untitled|none|keywords?|notebook|usa|author|title|subject|"
    r"physics|science|research|article|paper|review|chapter)$"
    r"|[:@\[\]/]|\d{2,}|isbn|doi|press|university|wiley|springer|elsevier|creator|powerpoint|team\b", re.I)
NAME = re.compile(r"^[A-Z][a-zà-ÿ\-]+(?: [A-Z]\.?)*(?: [A-Z][a-zà-ÿ\-']+)+$")


def run(cmd):
    """Run a command and return its output, never failing.

    Parameters
    ----------
    cmd : list of str
        The command.

    Returns
    -------
    str
        Its stdout; empty on any error or after 30 s.
    """
    try:
        return subprocess.run(cmd, capture_output=True, text=True, timeout=30, errors="replace").stdout
    except Exception:
        return ""


def split_terms(s, drop_names=False):
    """Split a keyword field into clean tags.

    Parameters
    ----------
    s : str
        A Keywords / Subject value or a "Keywords:" line.
    drop_names : bool, optional
        Drop everything when most items look like person names (an author
        list in the wrong field). Default False.

    Returns
    -------
    list of str
        At most ten lowercase terms, junk (IDs, ISBNs, tool names) removed.
    """
    s = re.sub(r"\s+", " ", s).strip(" .;:")
    parts = re.split(r"\s*[;,·•|]\s*|\s+[-–—]\s+", s)
    # a Keywords field that is really an author list: drop it all
    if drop_names and parts and sum(bool(NAME.match(p.strip())) for p in parts) * 2 >= len(parts):
        return []
    out = []
    for p in parts:
        p = p.strip(" .;:*")
        if " " not in p and re.search(r"[a-z][A-Z]", p) and re.search(r"[A-Z].*[A-Z]", p[1:]):
            continue  # Canva/app IDs such as DAHcoPiLvZ0
        p = re.sub(r"[–—]|--", "-", p.lower())
        p = re.sub(r"^\d+[.)]\s*", "", p)
        if 3 <= len(p) <= 50 and not JUNK.search(p) and len(p.split()) <= 5:
            out.append(p)
    return out[:10]


def course_of(path):
    """Name the course or project folder a PDF is in.

    Parameters
    ----------
    path : Path
        The PDF.

    Returns
    -------
    str
        Course code under ~/Master, project name under ~/Work, else the
        first folder (or the parent folder outside $HOME).
    """
    if not path.is_relative_to(HOME):
        return path.parent.name
    rel = path.relative_to(HOME).parts
    if rel[0] == "Master" and len(rel) > 2:
        return rel[2]
    if rel[0] == "Work" and len(rel) > 1:
        return rel[1]
    return rel[0]


def kind_of(path):
    """Name the kind of reading a PDF is from its folders.

    Parameters
    ----------
    path : Path
        The PDF.

    Returns
    -------
    str
        slides, books, papers, readings, exams, moodle, lab, transcripts,
        or sources when none of these folders is in its path.
    """
    parts = set(path.parts)
    for k in KINDS:
        if k in parts:
            return k
    return "sources"


def nice_title(path, meta_title):
    """Find a readable title for a PDF.

    Parameters
    ----------
    path : Path
        The PDF (Anna's Archive names carry title and author).
    meta_title : str or None
        Its Title field, often empty or a tool name.

    Returns
    -------
    tuple of (str, str)
        Title and author (author may be empty).
    """
    stem = path.stem
    # Anna's Archive names: "Title -- Author -- ... -- isbn13 ... -- hash -- Anna's Archive"
    if " -- " in stem:
        bits = [b.strip() for b in stem.split(" -- ")]
        return bits[0].replace("_", ":"), (bits[1] if len(bits) > 1 else "")
    t = (meta_title or "").strip()
    if len(t) > 6 and not re.match(r"^(untitled|microsoft|slide|presentazione|\S+\.(docx?|pptx?|tex|dvi))", t, re.I):
        return t, ""
    return stem.replace("_", " "), ""


def tag_one(path):
    """Read the keywords a PDF carries itself.

    From its Keywords and Subject fields, a "Keywords:" / "Index Terms" /
    "Subject Areas:" line on the first two pages, and the arXiv category in
    the margin. Also finds title, author, year, pages, arXiv id and DOI.

    Parameters
    ----------
    path : Path
        The PDF.

    Returns
    -------
    dict
        ``title``, ``author``, ``year``, ``pages``, ``kind``, ``course``,
        ``tags``, ``tag_src`` (tag to meta, page or arxiv), ``arxiv`` and
        ``doi``.
    """
    info = run(["pdfinfo", str(path)])
    meta = {}
    for line in info.splitlines():  # empty fields must stay empty (no \s+ across lines)
        k, sep, v = line.partition(":")
        if sep and k and not k.startswith(" "):
            meta.setdefault(k.strip(), v.strip())
    if meta.get("Keywords", "").strip().lower() == meta.get("Author", "").strip().lower():
        meta["Keywords"] = ""
    text = run(["pdftotext", "-f", "1", "-l", "2", str(path), "-"])
    tags, src = [], {}

    def add(terms, origin):
        for t in terms:
            if t not in tags:
                tags.append(t)
                src[t] = origin

    add(split_terms(meta.get("Keywords", ""), drop_names=True), "meta")
    subj = meta.get("Subject", "")
    if subj and len(subj) < 120 and not re.search(r"doi|journal|vol\.|http|\d{4}", subj, re.I):
        add(split_terms(subj, drop_names=True), "meta")
    m = re.search(r"(?ims)^\s*(?:key\s*-?\s*words?(?:\s+and\s+phrases)?|index\s+terms)\s*[:.—–-]?\s*(.{3,400}?)(?:\n\s*\n|\n\s*(?:\d+\.?\s+)?(?:introduction|abstract|ams\b|msc\b)|\Z)", text)
    if m:
        add(split_terms(m.group(1)), "page")
    m = re.search(r"(?im)^\s*subject\s+areas?\s*:\s*(.{3,200})$", text)
    if m:
        add(split_terms(m.group(1)), "page")
    ax = re.search(r"arXiv:(\d{4}\.\d{4,5}|[a-z\-]+/\d{7})(v\d+)?\s*\[([A-Za-z\-]+(?:\.[A-Za-z\-]+)?)\]", text)
    if ax:
        cat = ax.group(3)
        add([ARXIV.get(cat, cat)], "arxiv")
    doi = re.search(r"\b(10\.\d{4,9}/[^\s\"<>]+[^\s\"<>.,;])", text)
    title, author = nice_title(path, meta.get("Title"))
    year = ""
    if ax and re.match(r"\d{4}\.", ax.group(1)):
        year = "20" + ax.group(1)[:2]
    else:
        m = re.search(r"(19|20)\d\d", meta.get("CreationDate", ""))
        year = m.group(0) if m else ""
    return {
        "year": year,
        "title": title,
        "author": author or meta.get("Author", "").strip(),
        "pages": int(meta.get("Pages", "0") or 0),
        "kind": kind_of(path),
        "course": course_of(path),
        "tags": tags,
        "tag_src": src,
        "arxiv": ax.group(1) if ax else "",
        "doi": doi.group(1) if doi else "",
    }


def find_pdfs(roots):
    """Yield the PDFs in reading folders under some roots.

    Parameters
    ----------
    roots : list of Path
        Folders to walk.

    Yields
    ------
    Path
        Every PDF in a sources/, books/, papers/ ... folder, skipping
        rendered output and hidden folders.
    """
    for root in roots:
        for dirpath, dirnames, files in os.walk(root):
            dirnames[:] = [d for d in dirnames if not d.startswith(".") and d not in {"_freeze", "_site", "_book", "runs"}]
            if SKIP.search(dirpath + "/"):
                continue
            if not READING_DIRS & set(Path(dirpath).parts):
                continue
            for f in files:
                if f.lower().endswith(".pdf"):
                    yield Path(dirpath) / f


def scan(roots=None, out=None, quiet=True):
    """Read the keywords of every reading PDF and cache them.

    Results are cached by path and modification time in
    ~/.cache/notes-map/pdf-tags.json; your own tags (source me) replace
    what a file carries.

    Parameters
    ----------
    roots : list of Path, optional
        Folders to scan (default ~/Master, ~/Work, ~/notes).
    out : Path, optional
        Cache file (default ~/.cache/notes-map/pdf-tags.json).
    quiet : bool, optional
        Print a coverage summary when False (default True).

    Returns
    -------
    list of dict
        One row per PDF, as returned by tag_one plus ``path`` and ``mtime``.
    """
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    import notesys
    roots = roots or [HOME / "Master", HOME / "Work", notesys.NOTES]
    out = Path(out or notesys.CACHE / "pdf-tags.json")
    cache = {}
    if out.exists():
        try:
            cache = {r["path"]: r for r in json.loads(out.read_text())}
        except ValueError:
            cache = {}
    pdfs, seen = [], set()
    for p in find_pdfs([r for r in roots if r.is_dir()]):
        key = (p.name, p.stat().st_size)  # same file downloaded twice (PMLS 2025 / 2026)
        if key not in seen:
            seen.add(key)
            pdfs.append(p)

    def work(p):
        mt = p.stat().st_mtime
        c = cache.get(str(p))
        if c and c.get("mtime") == mt and "year" in c:
            return dict(c)
        r = tag_one(p)
        r.update(path=str(p), mtime=mt)
        return r

    with ThreadPoolExecutor(8) as ex:
        rows = list(ex.map(work, pdfs))
    manual = notesys.manual_pdf_tags()
    for r in rows:
        if r["path"] in manual:
            r["tags"] = manual[r["path"]]
            r["tag_src"] = {t: "manual" for t in r["tags"]}
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(rows, indent=1, ensure_ascii=False))
    if not quiet:
        n, tagged = len(rows), sum(bool(r["tags"]) for r in rows)
        by = {}
        for r in rows:
            for o in set(r["tag_src"].values()):
                by[o] = by.get(o, 0) + 1
        print(f"{n} PDFs, {tagged} tagged ({100 * tagged // max(n, 1)}%); by source: {by}", file=sys.stderr)
    return rows
