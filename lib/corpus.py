"""The corpus: every file that holds knowledge, grouped into communities.

Communities are folders: ~/Master/<N>sem/<COURSE>, ~/Master/Notes, ~/Work/<project>,
~/code/<repo>, minus the folders listed in ~/notes/_tags/exclude.txt. A file belongs to the community whose folder contains it; the
community is metadata of the file, never a tag.

What counts: notes and documents (.norg .qmd .Rmd .md .tex .ipynb), code, and
PDFs in reading folders (sources/, books/, papers/, readings/ ...); of a file
and what is made from it (.qmd and its .tex, a notebook and its PDF, a PDF and
its Markdown conversion) only the first counts (PAIR_RANK). Each git
repo decides for itself through its .gitignore (`git ls-files -co
--exclude-standard`, nested repos read separately), so e.g. only the two PCN
projects that git keeps are in. Reading PDFs count even when git ignores them:
they are the sources. Other PDFs are rendered outputs and never count.

digest(path) gives the text the tagger reads: title, headings, the start of the
prose (or a code file's docstring, comments and names). Cached by mtime.
"""
from __future__ import annotations

import json
import os
import re
import subprocess
from dataclasses import dataclass
from pathlib import Path

HOME = Path.home()
DOCS = {".norg", ".qmd", ".rmd", ".md", ".tex", ".ipynb"}
CODE = {".py", ".r", ".jl", ".rs", ".go", ".c", ".cc", ".cpp", ".h", ".hpp", ".lua", ".sh",
        ".f90", ".m", ".js", ".ts", ".qml", ".sql"}
READING_DIRS = {"sources", "books", "papers", "readings", "reading", "literature", "references"}
SKIP_DIRS = {".git", ".venv", "venv", "env", "node_modules", "__pycache__", "_freeze", ".quarto", "_site",
             "_book", "build", "dist", "target", ".tinytex", "runs", "site", "docs", "_extensions",
             ".ipynb_checkpoints", ".pytest_cache", ".mypy_cache", "vendor", "renv"}
SKIP_PARTS = re.compile(r"(^|/)(figures?[^/]*|grafiche|immagini|tabelle|images?|img|plots?|[^/]*_files|_freeze|"
                        r"\.quarto|_extensions|\.tinytex|site_libs|node_modules|\.venv|venv|__pycache__|runs|"
                        r"_site|_book|docs|old_[^/]*|backups?|tests?/(work|fixtures))(/|$)", re.I)
# A document and the file made from it (same folder, same name) count once: the one it is made from.
# .qmd/.Rmd render to .tex, .pdf or .ipynb; .tex to .pdf; a notebook exports .pdf or .md; a PDF is
# converted to .md (slides, books). Code is never part of a pair (a .py next to a notebook differs).
PAIR_RANK = {".qmd": 0, ".rmd": 0, ".tex": 1, ".ipynb": 2, ".pdf": 3, ".md": 4}
SKIP_NAMES = re.compile(r"^(LICENSE|CHANGELOG|CODE_OF_CONDUCT|CONTRIBUTING)(\.md)?$|^_quarto|^\.|"
                        r".*\.sync-conflict-", re.I)  # Syncthing's conflict copies: notes-phone status lists them
KIND = {".norg": "note", ".qmd": "chapter", ".rmd": "chapter", ".md": "markdown", ".tex": "latex",
        ".ipynb": "notebook", ".pdf": "pdf"}
CACHE = Path(os.environ.get("XDG_CACHE_HOME") or HOME / ".cache") / "notes-map" / "corpus.json"


@dataclass
class Community:
    """A folder of the corpus: a course, a project or an area.

    Attributes
    ----------
    slug : str
        Folder name as an id (``pmls``, ``numerical-analysis``); also the
        name of its community file folder in ~/notes.
    label : str
        The folder name as written (``PMLS``, ``Numerical_analysis``).
    root : Path
        The folder.
    kind : str
        ``course`` or ``project`` (``area`` for notes-only communities).
    sem : str
        ``1sem`` .. ``4sem`` for courses, empty otherwise.
    """
    slug: str          # pmls, numerical-analysis, bookokrat ...
    label: str         # PMLS, Numerical_analysis, bookokrat
    root: Path
    kind: str          # course | project
    sem: str = ""


def excluded() -> list[Path]:
    """Read the folders left out of the corpus.

    They are listed in ~/notes/_tags/exclude.txt, one per line (``#``
    starts a comment, ``~`` expands).

    Returns
    -------
    list of Path
        The excluded folders, resolved.
    """
    notes = Path(os.environ.get("NOTES_DIR") or HOME / "notes")
    f = notes / "_tags" / "exclude.txt"
    if not f.exists():
        return []
    out = []
    for line in f.read_text().splitlines():
        line = line.split("#", 1)[0].strip()
        if line:
            out.append(Path(os.path.expanduser(line)).resolve())
    return out


def is_excluded(p: Path, folders: list[Path] | None = None) -> bool:
    """Tell whether a path is inside an excluded folder.

    Parameters
    ----------
    p : Path
        Any path.
    folders : list of Path, optional
        The excluded folders (default: read exclude.txt).

    Returns
    -------
    bool
        True when the path is one of the folders or below one.
    """
    p = Path(p).resolve()
    return any(p == f or p.is_relative_to(f) for f in (excluded() if folders is None else folders))


def slug_of(name: str) -> str:
    """Turn a folder name into a community id.

    Parameters
    ----------
    name : str
        Folder name, e.g. ``Numerical_analysis``.

    Returns
    -------
    str
        Lowercase, hyphen-separated id, e.g. ``numerical-analysis``.
    """
    return re.sub(r"[^a-z0-9]+", "-", name.lower()).strip("-")


def community_roots() -> list[Community]:
    """List the folders that are communities.

    Courses are ~/Master/<N>sem/<COURSE>; projects are ~/Master/Notes and
    every folder in ~/Work and ~/code.

    Returns
    -------
    list of Community
        One entry per folder, courses first.
    """
    out = []
    for sem in sorted((HOME / "Master").glob("[0-9]sem")):
        for c in sorted(p for p in sem.iterdir() if p.is_dir() and not p.name.startswith((".", "_"))):
            if c.name == "exam-session":
                continue
            out.append(Community(slug_of(c.name), c.name, c, "course", sem.name))
    if (HOME / "Master/Notes").is_dir():
        out.append(Community("course-site", "course site", HOME / "Master/Notes", "project"))
    for base in (HOME / "Work", HOME / "code"):
        for p in sorted(base.iterdir()) if base.is_dir() else []:
            if p.is_dir() and not p.name.startswith("."):
                out.append(Community(slug_of(p.name), p.name, p, "project"))
    skip = excluded()
    return [c for c in out if not is_excluded(c.root, skip)]


def _git_files(repo: Path) -> list[Path]:
    r = subprocess.run(["git", "-C", str(repo), "ls-files", "-co", "--exclude-standard", "-z"],
                       capture_output=True, text=True)
    return [repo / f for f in r.stdout.split("\0") if f and not f.endswith("/")]


def _walk(root: Path) -> list[Path]:
    out = []
    for d, dirs, files in os.walk(root):
        dirs[:] = [x for x in dirs if x not in SKIP_DIRS and not x.startswith(".")
                   and not (Path(d) / x / ".git").exists()]
        out += [Path(d) / f for f in files]
    return out


def _repos(root: Path) -> list[Path]:
    """Find the git repo at root (if any) and every nested repo below it.

    Returns
    -------
    list of Path
        The repo folders; each one's .gitignore rules its own files.
    """
    found = []
    for d, dirs, _ in os.walk(root):
        if ".git" in dirs or (Path(d) / ".git").is_file():
            found.append(Path(d))
        dirs[:] = [x for x in dirs if x not in SKIP_DIRS and not x.startswith(".")]
    return found


def files_of(c: Community) -> list[Path]:
    """List the knowledge files of one community.

    Each git repo inside it decides through its .gitignore; folders that
    are not repos are walked. Figures, rendered output, hidden folders and
    repeat downloads (same name and size) are left out. PDFs count only in
    reading folders, even when git ignores them: they are the sources.

    Parameters
    ----------
    c : Community
        The community whose folder is listed.

    Returns
    -------
    list of Path
        Documents and code first, then the reading PDFs.
    """
    repos = _repos(c.root)
    if c.root not in repos:  # not a repo itself: walk, but let nested repos speak for themselves
        cand = [p for p in _walk(c.root)]
    else:
        cand = []
    for r in repos:
        cand += _git_files(r)
    out, seen, same = [], set(), set()
    for p in sorted(cand):
        rel = str(p.relative_to(c.root))
        ext = p.suffix.lower()
        if p in seen or SKIP_PARTS.search(rel) or SKIP_NAMES.match(p.name) or re.search(r"(^|/)\.[^/]", rel):
            continue  # hidden folders too (.ipynb_checkpoints ...)
        if (ext in DOCS or ext in CODE) and p.is_file():
            size = p.stat().st_size
            if size >= 3_000_000 or (p.name, size) in same:  # the same file twice (two downloads)
                continue
            seen.add(p)
            same.add((p.name, size))
            out.append(p)
    # reading PDFs, even when git ignores them (dedupe identical downloads)
    pdfs = {}
    for d, dirs, files in os.walk(c.root):
        dirs[:] = [x for x in dirs if x not in SKIP_DIRS and not x.startswith(".")]
        rel_d = str(Path(d).relative_to(c.root))
        if not READING_DIRS & set(Path(rel_d).parts) or SKIP_PARTS.search(rel_d):
            continue
        for f in files:
            if f.lower().endswith(".pdf"):
                p = Path(d) / f
                pdfs.setdefault((f, p.stat().st_size), p)
    return one_of_pairs(out + sorted(pdfs.values()))


def one_of_pairs(paths: list[Path]) -> list[Path]:
    """Keep one file of each document pair: the one the other is made from.

    Parameters
    ----------
    paths : list of Path
        Files of one community.

    Returns
    -------
    list of Path
        The same files, in order, without those another file in the same
        folder with the same name renders or converts to (``PAIR_RANK``).

    Examples
    --------
    ``assignment.qmd`` and ``assignment.tex`` keep the ``.qmd``;
    ``lecture7.pdf`` and ``lecture7.md`` (its conversion) keep the ``.pdf``.
    """
    best: dict[tuple[Path, str], int] = {}
    for p in paths:
        r = PAIR_RANK.get(p.suffix.lower())
        if r is not None:
            key = (p.parent, p.stem.lower())
            best[key] = min(r, best.get(key, r))
    return [p for p in paths if (r := PAIR_RANK.get(p.suffix.lower())) is None
            or best[(p.parent, p.stem.lower())] == r]


def kind_of(p: Path) -> str:
    """Name the kind of a knowledge file from its extension.

    Parameters
    ----------
    p : Path
        The file.

    Returns
    -------
    str
        ``note``, ``chapter``, ``markdown``, ``latex``, ``notebook``,
        ``pdf`` or ``code``.
    """
    return KIND.get(p.suffix.lower(), "code")


# ------------------------------------------------------------ digests
def _read(p: Path, n: int = 60_000) -> str:
    try:
        return p.read_text(errors="replace")[:n]
    except OSError:
        return ""


def _notebook(p: Path) -> tuple[str, str]:
    try:
        nb = json.loads(p.read_text(errors="replace"))
    except ValueError:
        return "", ""
    md, code = [], []
    for c in nb.get("cells", []):
        src = "".join(c.get("source", []))
        (md if c.get("cell_type") == "markdown" else code).append(src)
    return "\n".join(md), "\n".join(code)


def _strip_code_blocks(t: str) -> str:
    return re.sub(r"```.*?```", " ", t, flags=re.S)


DIGEST_VERSION = 2    # 2: PDF titles no longer taken from the line after an empty Title
JUNK_TITLE = re.compile(r"(?i)^(untitled|subject:|author:|microsoft (word|powerpoint)|title:?$|document\d*$|"
                        r"presentation\d*$|slide \d|\d+$|.*\.(docx?|pptx?|dvi|tex)$)")


def digest(p: Path) -> dict:
    """Extract the text the tagger reads from a file.

    Documents give their title, headings and the start of their prose;
    notebooks their markdown and code; code its imports, names, docstring
    and comments; PDFs their title and the text of the first pages.

    Parameters
    ----------
    p : Path
        The file.

    Returns
    -------
    dict
        ``title`` (str), ``heads`` (list of str) and ``body`` (str).
    """
    ext = p.suffix.lower()
    title, heads, body = "", [], ""
    if ext == ".pdf":
        info = subprocess.run(["pdfinfo", str(p)], capture_output=True, text=True, errors="replace").stdout
        m = re.search(r"^Title:[ \t]*(.*)$", info, re.M)   # an empty Title must not run into the next line
        title = m.group(1).strip() if m else ""
        if len(title) < 4 or JUNK_TITLE.match(title):
            title = p.stem.replace("_", " ")
        if " -- " in p.stem:
            title = p.stem.split(" -- ")[0].replace("_", ":")
        body = subprocess.run(["pdftotext", "-l", "3", str(p), "-"], capture_output=True, text=True,
                              errors="replace").stdout[:12_000]
        return dict(title=title, heads=[], body=body)
    if ext == ".ipynb":
        md, code = _notebook(p)
        heads = re.findall(r"(?m)^#{1,4}\s+(.+)$", md)
        title = heads[0] if heads else p.stem
        return dict(title=title, heads=heads[:60], body=(md + "\n" + code)[:12_000])
    text = _read(p)
    if ext in (".qmd", ".md", ".rmd"):
        m = re.search(r"(?m)^title:\s*[\"']?(.+?)[\"']?\s*$", text[:2000])
        title = m.group(1) if m else ""
        body_text = _strip_code_blocks(text)
        heads = re.findall(r"(?m)^#{1,4}\s+(.+?)\s*(?:\{.*\})?$", body_text)
        title = title or (heads[0] if heads else p.stem)
        body = body_text[:12_000]
    elif ext == ".norg":
        m = re.search(r"(?m)^title:\s*(.+)$", text[:2000])
        title = m.group(1) if m else p.stem
        heads = re.findall(r"(?m)^\*+\s+(.+)$", text)
        body = text[:12_000]
    elif ext == ".tex":
        m = re.search(r"\\title\{([^}]*)\}", text)
        heads = re.findall(r"\\(?:chapter|section|subsection|paragraph)\*?\{([^}]*)\}", text)
        title = (m.group(1) if m else "") or (heads[0] if heads else p.stem)
        body = re.sub(r"%.*", "", text)[:12_000]
    else:  # code: docstring / leading comments, names, then the rest
        doc = re.match(r'\s*(?:#![^\n]*\n)?\s*(?:"""(.*?)"""|\'\'\'(.*?)\'\'\')', text, re.S)
        lead = re.match(r"(?:\s*(?:#|//|--|%|;)[^\n]*\n)+", text)
        names = re.findall(r"(?m)^\s*(?:def|class|fn|pub fn|func|function|local function|struct|impl|module)\s+"
                           r"([A-Za-z_][\w.]*)", text)
        names = [re.sub(r"(?<=[a-z])(?=[A-Z])", " ", n) for n in names]  # NavigationPanel -> Navigation Panel
        # what a code file uses says what it does: imports are its strongest signal
        imports = re.findall(r"(?m)^\s*(?:import\s+([\w.]+)|from\s+([\w.]+)\s+import|use\s+([\w:]+)|"
                             r"library\(([\w.]+)\)|require\(?[\"']([\w.\-/]+))", text)
        names = [next(x for x in m if x).replace("::", " ").replace(".", " ") for m in imports] + names
        comments = re.findall(r"(?m)(?:#|//|--)\s?(.{6,})$", text)
        title = p.stem
        heads = [n.replace("_", " ") for n in names][:80]
        body = "\n".join(filter(None, [doc and (doc.group(1) or doc.group(2)), lead and lead.group(0),
                                       "\n".join(comments[:200])]))[:12_000]
    return dict(title=title.strip(), heads=[h.strip() for h in heads][:80], body=body)


def load(refresh: bool = True) -> list[dict]:
    """Collect every corpus file with its community and digest.

    Digests are cached by modification time in
    ~/.cache/notes-map/corpus.json, so only changed files are read again.

    Parameters
    ----------
    refresh : bool, optional
        Write the updated cache back (default True).

    Returns
    -------
    list of dict
        One dict per file: ``path``, ``community``, ``community_label``,
        ``community_root``, ``community_kind``, ``sem``, ``kind``,
        ``title``, ``heads``, ``body`` and ``mtime``.
    """
    cache = {}
    if CACHE.exists():
        try:
            cache = json.loads(CACHE.read_text())
        except ValueError:
            cache = {}
    rows = []
    for c in community_roots():
        for p in files_of(c):
            try:
                mt = p.stat().st_mtime
            except OSError:
                continue
            key = str(p)
            hit = cache.get(key)
            if not hit or hit.get("mtime") != mt or hit.get("v") != DIGEST_VERSION:
                hit = dict(digest(p), mtime=mt, v=DIGEST_VERSION)
                cache[key] = hit
            rows.append(dict(path=key, community=c.slug, community_label=c.label, community_root=str(c.root),
                             community_kind=c.kind, sem=c.sem, kind=kind_of(p), **hit))
    # your own notes in ~/notes/<community>/ belong to that community too
    notes = Path(os.environ.get("NOTES_DIR") or HOME / "notes")
    roots = {c.slug: c for c in community_roots()}
    skip = excluded()
    for d in sorted(x for x in notes.iterdir() if x.is_dir() and (x / "index.norg").exists()):
        m = re.search(r"(?m)^path:\s*(\S.*)$", (d / "index.norg").read_text(errors="replace")[:2000])
        if m and is_excluded(Path(os.path.expanduser(m.group(1).strip())), skip):
            continue  # a community of an excluded folder (e.g. path: ~/dotfiles)
        c = roots.get(d.name, Community(d.name, d.name, d, "area"))
        for p in sorted(d.rglob("*.norg")):
            if p.name == "index.norg" or ".sync-conflict-" in p.name or \
                    any(part.startswith(("_", ".")) for part in p.relative_to(d).parts):
                continue
            mt = p.stat().st_mtime
            hit = cache.get(str(p))
            if not hit or hit.get("mtime") != mt or hit.get("v") != DIGEST_VERSION:
                hit = dict(digest(p), mtime=mt, v=DIGEST_VERSION)
                cache[str(p)] = hit
            rows.append(dict(path=str(p), community=c.slug, community_label=c.label, community_root=str(d),
                             community_kind=c.kind, sem=c.sem, kind="note", **hit))
    if refresh:
        CACHE.parent.mkdir(parents=True, exist_ok=True)
        live = {r["path"] for r in rows}
        CACHE.write_text(json.dumps({k: v for k, v in cache.items() if k in live}))
    return rows
