"""Phone captures: turn what lands in ~/notes/inbox/phone into inbox notes.

Text (.txt, .md, .norg) becomes ``inbox/<time>.norg`` with ``via: phone``;
Markdown headings, bullets, tasks and links are turned into Norg. A .norg
capture keeps its own meta block, so a capture that names what it is about
(``source:`` the PDF, ``page:``, ``reading:`` its card) keeps it, and filing
offers that source's community first. Captures from the Boox app are named
``boox-…`` and get ``via: boox``; a Boox pen page is titled by its time, not by
OCR, which misreads handwriting. A photo is
stored as ``inbox/media/<time>.jpg`` (turned upright, at most 2400 px, EXIF
location and camera data stripped) and gets a note with the image and,
when OCR reads it with enough confidence, a "Machine transcription"
section. Below the bar the note says so and keeps no text, because the
photo is the source.

OCR is OCRia-nano-1 (LlamaIndex, 8 M parameters, CPU, through liteparse in
``~/.local/share/notes-ocr``; ``notes-phone ocr-setup`` installs it), or
Tesseract when that isn't installed. ``NOTES_OCR_ENGINE=tesseract`` forces
Tesseract. PDFs and other files stay in inbox/phone for the filing window.
No LLM is involved anywhere.
"""
from __future__ import annotations

import json
import os
import re
import shutil
import subprocess
import tempfile
import time
from dataclasses import dataclass
from pathlib import Path

import notesys as ns

PHONE = ns.NOTES / "inbox" / "phone"
INBOX = ns.NOTES / "inbox"
MEDIA = INBOX / "media"
TEXT = ns.PHONE_TEXT
SETTLE_TEXT = 180       # seconds a text capture must sit unchanged (Markor autosaves while you type)
# The bar, per engine: OCRia's line confidences run higher than Tesseract's
# word confidences (its worst readable test photo, a dim page from afar, was 80).
MIN_CONF = {"ocria": 70.0, "tesseract": 60.0}
MIN_WORDS = 4
WANT_LANGS = os.environ.get("NOTES_OCR_LANGS", "eng+ita+spa")   # Tesseract only; OCRia detects the script
OCR_HOME = Path(os.environ.get("NOTES_OCR_HOME") or ns.HOME / ".local/share/notes-ocr")
LIT = OCR_HOME / "venv" / "bin" / "lit"   # liteparse's CLI, by full path: /usr/bin/lit is LLVM's
OCR_MODELS = OCR_HOME / "models"
IMAGE_RE = re.compile(r"^\s*\.image\s+(media/\S+)\s*$", re.M)


@dataclass
class Ocr:
    """What OCR made of a photo.

    Attributes
    ----------
    text : str
        The lines read; empty when nothing was read.
    conf : float
        Mean confidence, 0-100 (OCRia: per line, weighted by length;
        Tesseract: per word).
    words : int
        Words read.
    engine : str
        How it was read, e.g. ``OCRia-nano-1`` or ``tesseract eng+ita+spa``.
    bar : float
        The confidence this engine needs, see ``MIN_CONF``.
    """
    text: str
    conf: float
    words: int
    engine: str
    bar: float = MIN_CONF["tesseract"]

    @property
    def usable(self) -> bool:
        """Whether the text is worth keeping.

        Returns
        -------
        bool
            True when the mean confidence and the word count clear the bar.
        """
        return self.conf >= self.bar and self.words >= MIN_WORDS


def kind_of(p: Path) -> str:
    """Classify a file in the phone inbox.

    Parameters
    ----------
    p : Path
        The file.

    Returns
    -------
    str
        photo, pdf, text or other.
    """
    s = p.suffix.lower()
    if s in ns.PHOTO:
        return "photo"
    if s == ".pdf":
        return "pdf"
    return "text" if s in TEXT else "other"


def pending() -> list[Path]:
    """List the phone captures waiting to be turned into notes.

    Returns
    -------
    list of Path
        Text files and photos in inbox/phone, oldest first. Syncthing's
        temporary and hidden files are left out.
    """
    if not PHONE.is_dir():
        return []
    files = [p for p in PHONE.iterdir() if p.is_file() and not p.name.startswith((".", "~"))
             and kind_of(p) in ("photo", "text")]
    return sorted(files, key=lambda p: p.stat().st_mtime)


def settled(p: Path, now: float | None = None) -> bool:
    """Tell whether a capture has stopped changing.

    Parameters
    ----------
    p : Path
        The capture.
    now : float, optional
        The current time (tests).

    Returns
    -------
    bool
        Photos always; text once unchanged for ``SETTLE_TEXT`` seconds.
    """
    if kind_of(p) != "text":
        return True
    return (now or time.time()) - p.stat().st_mtime >= SETTLE_TEXT


# ------------------------------------------------------------ OCR
def languages() -> str:
    """Pick the OCR languages that are installed.

    Returns
    -------
    str
        The wanted languages (``NOTES_OCR_LANGS``, default eng+ita+spa) that
        Tesseract has, joined with ``+``; ``eng`` when none of them is there.
    """
    r = subprocess.run(["tesseract", "--list-langs"], capture_output=True, text=True)
    have = set(r.stdout.split()[1:] if r.returncode == 0 else [])
    langs = [l for l in WANT_LANGS.split("+") if l in have]
    return "+".join(langs) or "eng"


def parse_tsv(tsv: str) -> tuple[str, float, int]:
    """Turn Tesseract's TSV output into text and a confidence.

    Parameters
    ----------
    tsv : str
        ``tesseract IMG stdout tsv`` output.

    Returns
    -------
    tuple of (str, float, int)
        The text (lines as read, a blank line between paragraphs), the mean
        word confidence and the number of words.
    """
    paras: dict[tuple, dict[int, list[str]]] = {}
    confs: list[float] = []
    for row in tsv.splitlines()[1:]:
        f = row.split("\t")
        if len(f) < 12 or f[0] != "5":
            continue
        word, conf = f[11].strip(), float(f[10])
        if not word or conf < 0:
            continue
        confs.append(conf)
        paras.setdefault((int(f[1]), int(f[2]), int(f[3])), {}).setdefault(int(f[4]), []).append(word)
    text = "\n\n".join("\n".join(" ".join(ws) for _, ws in sorted(lines.items()))
                       for _, lines in sorted(paras.items()))
    return text, (sum(confs) / len(confs) if confs else 0.0), len(confs)


def parse_lit(out: str) -> tuple[str, float, int]:
    """Turn liteparse's JSON output into text and a confidence.

    Parameters
    ----------
    out : str
        ``lit parse IMG --format json`` output.

    Returns
    -------
    tuple of (str, float, int)
        The text (liteparse's reading order, so table rows stay on one
        line), the mean line confidence weighted by line length (0-100) and
        the number of words.
    """
    pages = json.loads(out).get("pages", [])
    items = [t for p in pages for t in p.get("text_items", []) if t.get("text", "").strip()]
    text = "\n\n".join("\n".join(l.strip() for l in p.get("text", "").splitlines() if l.strip())
                       for p in pages).strip()
    n = sum(len(t["text"].strip()) for t in items)
    conf = 100 * sum(float(t.get("confidence", 0)) * len(t["text"].strip()) for t in items) / n if n else 0.0
    return text, conf, len(text.split())


def engine() -> str:
    """Pick the OCR engine.

    Returns
    -------
    str
        ``ocria`` when liteparse and the OCRia-nano model are in ``OCR_HOME``
        (and ``NOTES_OCR_ENGINE`` isn't ``tesseract``); else ``tesseract``.
    """
    if os.environ.get("NOTES_OCR_ENGINE", "").lower() == "tesseract":
        return "tesseract"
    ready = os.access(LIT, os.X_OK) and (OCR_MODELS / "ocria-nano" / "manifest.json").is_file()
    return "ocria" if ready else "tesseract"


def upright(img: Path, dest: Path, gray: bool) -> Path:
    """Prepare a photo for OCR: turned upright from its EXIF data, at most 3600 px.

    Parameters
    ----------
    img : Path
        The photo.
    dest : Path
        Where the prepared copy goes.
    gray : bool
        Also turn it to grayscale (helps Tesseract).

    Returns
    -------
    Path
        ``dest``; ``img`` itself when ImageMagick isn't there or fails.
    """
    if shutil.which("magick"):
        subprocess.run(["magick", f"{img}[0]", "-auto-orient", *(["-colorspace", "Gray"] if gray else []),
                        "-resize", "3600x3600>", "-quality", "95", str(dest)], capture_output=True)
    return dest if dest.exists() else img


def ocr_ocria(src: Path) -> Ocr | None:
    """Read a prepared photo with OCRia-nano-1 (liteparse).

    Parameters
    ----------
    src : Path
        The upright photo.

    Returns
    -------
    Ocr or None
        The result; None when liteparse fails (then Tesseract reads it).
    """
    env = dict(os.environ, LITEPARSE_MODEL_DIR=str(OCR_MODELS))
    try:
        r = subprocess.run([str(LIT), "parse", str(src), "--format", "json", "--ocr-backend", "ocria-nano", "-q"],
                           capture_output=True, text=True, errors="replace", env=env, timeout=300)
        if r.returncode != 0:
            return None
        text, conf, words = parse_lit(r.stdout)
    except (OSError, subprocess.TimeoutExpired, ValueError, AttributeError, TypeError):
        return None
    return Ocr(text, conf, words, "OCRia-nano-1", MIN_CONF["ocria"])


def ocr_tesseract(src: Path) -> Ocr:
    """Read a prepared photo with Tesseract.

    Parameters
    ----------
    src : Path
        The upright, grayscale photo.

    Returns
    -------
    Ocr
        The result; empty with confidence 0 when Tesseract can't run.
    """
    if not shutil.which("tesseract"):
        return Ocr("", 0.0, 0, "tesseract (not installed)")
    langs = languages()
    r = subprocess.run(["tesseract", str(src), "stdout", "-l", langs, "--dpi", "300", "tsv"],
                       capture_output=True, text=True, errors="replace")
    text, conf, words = parse_tsv(r.stdout) if r.returncode == 0 else ("", 0.0, 0)
    return Ocr(text, conf, words, f"tesseract {langs}", MIN_CONF["tesseract"])


def ocr(img: Path) -> Ocr:
    """Read the text in a photo, with OCRia-nano-1 or else Tesseract.

    The photo is turned upright from its EXIF data first. With OCRia, a
    photo that gives nothing usable is also read turned a quarter, three
    quarters and half round (a phone sometimes saves no orientation), and
    the best reading wins.

    Parameters
    ----------
    img : Path
        The photo.

    Returns
    -------
    Ocr
        The result; empty with confidence 0 when no engine can run.
    """
    with tempfile.TemporaryDirectory() as tmp:
        failed = ""
        if engine() == "ocria":
            src = upright(img, Path(tmp) / "page.jpg", gray=False)
            best = ocr_ocria(src)
            if best is not None:
                for turn in (90, 270, 180):
                    if best.usable or not shutil.which("magick"):
                        break
                    rot = Path(tmp) / f"turn{turn}.jpg"
                    subprocess.run(["magick", str(src), "-rotate", str(turn), "-quality", "95", str(rot)],
                                   capture_output=True)
                    r = ocr_ocria(rot) if rot.exists() else None
                    if r and (r.usable, r.conf * r.words) > (best.usable, best.conf * best.words):
                        best = r
                return best
            failed = " (OCRia-nano-1 failed)"
        result = ocr_tesseract(upright(img, Path(tmp) / "page.png", gray=True))
        result.engine += failed
        return result


# ------------------------------------------------------------ Markdown → Norg
def md_to_norg(text: str) -> str:
    """Turn the Markdown Markor writes into Norg.

    Headings, bullets (nesting by indentation), tasks and links are
    converted; everything else is kept as written.

    Parameters
    ----------
    text : str
        Markdown.

    Returns
    -------
    str
        Norg.
    """
    item = re.compile(r"^(\s*)[-*+]\s+(.*)")
    indents = [len(m.group(1).expandtabs(4)) for l in text.splitlines() if (m := item.match(l))]
    unit = min((i for i in indents if i), default=2)
    out = []
    for l in text.splitlines():
        if m := re.match(r"^(#{1,6})\s+(.*)", l):
            out.append("*" * len(m.group(1)) + " " + m.group(2))
            continue
        if m := item.match(l):
            depth = 1 + len(m.group(1).expandtabs(4)) // unit
            rest = m.group(2)
            if t := re.match(r"\[( |x|X)\]\s+(.*)", rest):
                rest = f"({'x' if t.group(1).lower() == 'x' else ' '}) {t.group(2)}"
            l = "-" * min(depth, 6) + " " + rest
        l = re.sub(r"\[([^\]]+)\]\((\S+?)\)", r"{\2}[\1]", l)
        out.append(re.sub(r"\*\*(\S(?:.*?\S)?)\*\*", r"*\1*", l))  # **bold** → *bold*
    return "\n".join(out)


# ------------------------------------------------------------ conversion
def stamp_of(p: Path) -> str:
    """Name a capture after the time it was made on the phone.

    Parameters
    ----------
    p : Path
        The capture (Syncthing keeps the phone's modification time).

    Returns
    -------
    str
        ``YYYYmmdd-HHMMSS``.
    """
    return time.strftime("%Y%m%d-%H%M%S", time.localtime(p.stat().st_mtime))


def via_of(p: Path) -> str:
    """Tell which device a capture came from.

    Parameters
    ----------
    p : Path
        A file in inbox/phone.

    Returns
    -------
    str
        ``boox`` for the Boox app's captures (named ``boox-…``), else ``phone``.
    """
    return "boox" if p.name.lower().startswith("boox-") else "phone"


def meta(title: str, day: str, via: str = "phone", **extra: str) -> str:
    """Write the meta block of a phone capture.

    Parameters
    ----------
    title : str
        The note title.
    day : str
        The capture day, ``YYYY-mm-dd``.
    via : str, optional
        The device it came from: ``phone`` or ``boox``.
    **extra : str
        More fields, in order.

    Returns
    -------
    str
        ``@document.meta`` … ``@end`` and a blank line.
    """
    fields = dict(title=title, type="capture", author="me", via=via, **extra,
                  categories="[]", created=day, updated=ns.today())
    return "@document.meta\n" + "\n".join(f"{k}: {v}" for k, v in fields.items()) + "\n@end\n\n"


def convert_text(p: Path) -> Path:
    """Turn a text capture into an inbox note and remove the original.

    Parameters
    ----------
    p : Path
        A .txt, .md or .norg file in inbox/phone.

    Returns
    -------
    Path
        The new ``inbox/<time>.norg``.
    """
    stamp = stamp_of(p)
    day = f"{stamp[:4]}-{stamp[4:6]}-{stamp[6:8]}"
    body = p.read_text(errors="replace").strip()
    if p.suffix.lower() == ".norg" and ns.META_RE.search(body):
        have = ns.read_meta(p)  # its own fields (source:, page:, reading: …) stay as written
        extra = {k: v for k, v in dict(categories="[]", created=day).items() if k not in have}
        text = ns.set_meta(body, type="capture", author="me", via=via_of(p), **extra) + "\n"
    else:
        if p.suffix.lower() in (".md", ".markdown"):
            body = md_to_norg(body)
        first = next((l.strip(" *-#\t") for l in body.splitlines() if l.strip(" *-#\t")), "")
        text = meta(first[:70] or stamp, day, via_of(p)) + body + "\n"
    note = ns.unique(INBOX / f"{stamp}.norg")
    note.write_text(text)
    p.unlink()
    return note


def store_photo(p: Path, dest: Path) -> bool:
    """Keep a smaller, upright copy of a photo without its EXIF data.

    Parameters
    ----------
    p : Path
        The photo from the phone.
    dest : Path
        Where the .jpg goes.

    Returns
    -------
    bool
        True when ImageMagick wrote it.
    """
    if not shutil.which("magick"):
        return False
    r = subprocess.run(["magick", f"{p}[0]", "-auto-orient", "-resize", "2400x2400>", "-strip",
                        "-quality", "85", str(dest)], capture_output=True)
    return r.returncode == 0 and dest.exists()


def convert_photo(p: Path) -> Path:
    """Turn a photo into an inbox note with its OCR text.

    Parameters
    ----------
    p : Path
        A photo in inbox/phone.

    Returns
    -------
    Path
        The new ``inbox/<time>.norg``; the photo moves to inbox/media.
    """
    stamp = stamp_of(p)
    day = f"{stamp[:4]}-{stamp[4:6]}-{stamp[6:8]}"
    MEDIA.mkdir(parents=True, exist_ok=True)
    result = ocr(p)
    img = ns.unique(MEDIA / f"{stamp}.jpg")
    if store_photo(p, img):
        ns.trash(p)  # the phone keeps its own copy; this one is recoverable from the Trash
    else:
        img = ns.unique(MEDIA / f"{stamp}{p.suffix.lower()}")
        shutil.move(str(p), img)
    how = f"{result.engine}, {result.conf:.0f}% confidence, {result.words} words"
    via = via_of(p)
    what = "pen page" if via == "boox" else "photo"
    fallback = f"pen note {day} {stamp[9:11]}:{stamp[11:13]}" if via == "boox" else f"photo {day}"
    if result.usable:
        first = next((l for l in result.text.splitlines() if len(l.strip()) > 3), "")
        # handwriting is often misread, so a pen page is titled by its time
        title = fallback if via == "boox" else first.strip()[:70] or fallback
        block = result.text.replace("\n@end", "\n @end")
        section = (f"* Machine transcription\n  Read by {how}; not checked. The {what} is the source.\n"
                   f"@code text\n{block}\n@end\n")
    else:
        title = fallback
        why = "no text found" if not result.words else "too unsure to keep (handwriting or a blurry photo?)"
        section = f"* Machine transcription\n  None kept: {why} ({how}).\n"
    note = ns.unique(INBOX / f"{stamp}.norg")
    note.write_text(meta(title, day, via, ocr=f"{result.conf:.0f}" if result.words else "0")
                    + f".image media/{img.name}\n\n" + section)
    return note


def convert(p: Path) -> Path | None:
    """Turn one phone capture into an inbox note.

    The watcher and the filing window may reach the same capture at once,
    so conversion holds a lock and skips a capture that is already gone.

    Parameters
    ----------
    p : Path
        A photo or text file in inbox/phone.

    Returns
    -------
    Path or None
        The inbox note; None when another run converted it first.
    """
    import fcntl
    ns.STATE.mkdir(parents=True, exist_ok=True)
    with open(ns.STATE / "capture.lock", "w") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        if not p.exists():
            return None
        return convert_photo(p) if kind_of(p) == "photo" else convert_text(p)


def attachments(note: Path) -> list[Path]:
    """Find the images an inbox note shows from inbox/media.

    Parameters
    ----------
    note : Path
        The note.

    Returns
    -------
    list of Path
        The ``.image media/…`` files that exist next to the note.
    """
    try:
        text = note.read_text(errors="replace")
    except OSError:
        return []
    return [note.parent / m for m in IMAGE_RE.findall(text) if (note.parent / m).is_file()]
