"""Read a PDF's layout for the Boox: its regions, their text, equations as LaTeX.

Runs in notes-ocr's own environment (``~/.local/share/notes-ocr/venv``:
PyTorch, DocLayout-YOLO, TexTeller, pypdfium2), started by ``notes-ocr``::

    python -I pdflayout.py PDF OUT.layout.json [--cache DIR] [--pages A-B] [--quiet]
    python -I pdflayout.py --check

1. Each page is rendered at 200 dpi with pypdfium2 (Pdfium, which the Boox
   app reads PDFs with too, so positions agree).
2. DocLayout-YOLO (DocStructBench, 1024 px) finds its regions. Overlapping
   duplicates are dropped; headers, footers and page numbers too.
3. Text comes from the PDF's text layer: every word goes to the smallest
   region around it, so words inside an equation or a figure stay out of the
   text. A page without a text layer (a scan) is read by OCRia-nano-1
   (liteparse), line by line, and its blocks keep those lines and their
   boxes for selecting on the Boox.
4. Displayed equations go to TexTeller. An equation number next to one
   ("(3.12)", its own region) or at its end is kept as ``number``.
5. Blocks are numbered in reading order (``k``): top to bottom, and in two
   columns the left one first, between blocks spanning both.

Every finished page goes to the cache folder, so a stopped run carries on
where it was. OUT is written once, at the end, under a temporary name that
Syncthing skips, then renamed: the Boox never gets half a file.

The network is blocked for the whole run. The models come from the local
cache only, and the YOLO library's usage pings to Google Analytics (on by
default) never leave.

Output (``version`` 1)::

    {"format": "notes-ocr layout", "version": 1, "pdf": "may.pdf", "size": ..., "mtime": ...,
     "sha256": ..., "made": "2026-12-08T10:00:00", "models": {...},
     "box": "x0 y0 x1 y1 as fractions of the page as shown, origin top left",
     "pages": [{"n": 1, "text_layer": true, "blocks": [
         {"k": 1, "kind": "title", "box": [...], "text": "1.2 Stability and complexity"},
         {"k": 2, "kind": "text", "box": [...], "text": "...",
          "lines": [[x0, y0, x1, y1, "a line"], ...]},          # lines: scans only
         {"k": 3, "kind": "equation", "box": [...], "latex": "\\sigma\\sqrt{nC}<1", "number": "3.12"},
         {"k": 4, "kind": "figure", "box": [...], "caption": 5},
         {"k": 5, "kind": "caption", "box": [...], "text": "Figure 3.1 ...", "of": 4},
         {"k": 6, "kind": "table", "box": [...]}]}]}
"""
from __future__ import annotations

import argparse
import ctypes
import datetime as dt
import hashlib
import json
import os
import re
import socket
import subprocess
import sys
import tempfile
import time
import traceback
from pathlib import Path

VERSION = 3   # 2: letter-spaced titles joined, "5-28" read as 5.28; 3: tall equations read line by line, loops caught
# VERSION is the reading's: raising it reads every PDF again. The file's shape is FORMAT, which the
# Boox app checks; give FORMAT a new name only when the shape changes in a way old readers can't take.
FORMAT = "notes-ocr layout"
DPI = 200
LAYOUT_REPO, LAYOUT_FILE = "juliozhao/DocLayout-YOLO-DocStructBench", "doclayout_yolo_docstructbench_imgsz1024.pt"
MATH_REPO = "OleehyO/TexTeller"
MODELS = {  # repo: (revision, files; None = the whole repo), the versions tested 2026-12-08 (notes-ocr setup gets them)
    LAYOUT_REPO: ("8c3299a30b8ff29a1503c4431b035b93220f7b11", [LAYOUT_FILE]),
    MATH_REPO: ("7b96df06b9d81cdb129c3bef68b7250bc3e2b0ea",   # the PyTorch weights only (the repo also has 3.9 GB of ONNX)
                ["config.json", "generation_config.json", "model.safetensors", "added_tokens.json", "merges.txt",
                 "special_tokens_map.json", "tokenizer_config.json", "tokenizer.json", "vocab.json"]),
}
REVISIONS = {repo: rev for repo, (rev, _) in MODELS.items()}
LIT = os.environ.get("NOTES_OCR_LIT", "")
KIND = {"title": "title", "plain text": "text", "figure": "figure", "figure_caption": "caption",
        "table": "table", "table_caption": "caption", "table_footnote": "caption",
        "isolate_formula": "equation", "formula_caption": "number", "abandon": "abandon"}
CAPTION_OF = {"figure_caption": "figure", "table_caption": "table", "table_footnote": "table"}
HAS_TEXT = {"title", "text", "caption", "number"}     # the regions whose words are kept
MIN_LAYER_CHARS = 30                                 # fewer on a page: it is read as a scan
NUMBER = re.compile(r"[(\[]\s*([A-Za-z]?\s*\d+(?:\s*[.\-]\s*\d+)*\s*[a-z]?)\s*[)\]]")   # (3.12) or [3]
LINE_GAP = 18 * DPI // 200     # blank rows between two lines of an equation (inside one: 1-12 at 200 dpi)
MAX_TOKENS = 600               # a line of LaTeX is far shorter; a loop stops here
LATEX_NUMBER = re.compile(r"(?:\\tag\{([^}]*)\}|(?:\\q?quad|\\hfill|~|\\,|\\;|\s)*\(\s*(\d+(?:\.\d+)*[a-z]?)\s*\))\s*$")


def offline() -> None:
    """Refuse every internet connection from this process (local sockets still work)."""
    connect = socket.socket.connect

    def guarded(self, address):
        if self.family in (socket.AF_INET, socket.AF_INET6):
            raise OSError("notes-ocr reads offline")
        return connect(self, address)

    socket.socket.connect = guarded
    socket.socket.connect_ex = guarded


def log(msg: str) -> None:
    """Print a progress line on stderr.

    Parameters
    ----------
    msg : str
        The line.
    """
    print(msg, file=sys.stderr, flush=True)


# ---------------------------------------------------------------- models

class Models:
    """The layout and equation models, loaded on first use."""

    def __init__(self) -> None:
        self._layout = self._math = None

    def layout(self):
        """Give DocLayout-YOLO, loaded once.

        Returns
        -------
        doclayout_yolo.YOLOv10
            The model.
        """
        if self._layout is None:
            from doclayout_yolo import YOLOv10
            from doclayout_yolo.utils import SETTINGS
            from huggingface_hub import hf_hub_download
            if SETTINGS.get("sync") or SETTINGS.get("hub"):
                SETTINGS.update(sync=False, hub=False)   # for the next run; this one is offline anyway
            self._layout = YOLOv10(hf_hub_download(LAYOUT_REPO, LAYOUT_FILE, revision=REVISIONS.get(LAYOUT_REPO)))
        return self._layout

    def math(self):
        """Give TexTeller (model and tokenizer), loaded once.

        Returns
        -------
        tuple
            ``(model, tokenizer)``.
        """
        if self._math is None:
            from transformers import RobertaTokenizerFast, VisionEncoderDecoderModel
            from transformers.utils import logging as hf_logging
            hf_logging.set_verbosity_error()          # it prints the whole model config as a warning
            rev = REVISIONS.get(MATH_REPO)
            model = VisionEncoderDecoderModel.from_pretrained(MATH_REPO, revision=rev).eval()
            self._math = (model, RobertaTokenizerFast.from_pretrained(MATH_REPO, revision=rev))
        return self._math


def detect(models: Models, img) -> list[dict]:
    """Find a page's regions.

    Parameters
    ----------
    models : Models
        The models.
    img : PIL.Image.Image
        The page, rendered.

    Returns
    -------
    list of dict
        ``{"cls", "kind", "box", "conf"}`` per region, boxes as page fractions,
        overlapping duplicates removed (the more confident one stays).
    """
    r = models.layout().predict(img, imgsz=1024, conf=0.25, device="cpu", verbose=False)[0]
    W, H = img.size
    found = []
    for (x0, y0, x1, y1), c, s in zip(r.boxes.xyxy.tolist(), r.boxes.cls.tolist(), r.boxes.conf.tolist()):
        cls = r.names[int(c)]
        found.append(dict(cls=cls, kind=KIND.get(cls, "text"), conf=float(s),
                          box=[max(0.0, x0 / W), max(0.0, y0 / H), min(1.0, x1 / W), min(1.0, y1 / H)]))
    kept: list[dict] = []
    for f in sorted(found, key=lambda f: -f["conf"]):
        if not any(iou(f["box"], k["box"]) > 0.6 or (f["kind"] == k["kind"] and inside(f["box"], k["box"]) > 0.9)
                   for k in kept):
            kept.append(f)
    return kept


def split_lines(crop):
    """Cut a displayed equation into its lines, at the blank bands between them.

    TexTeller sees every equation shrunk to 448 pixels, so a block of five
    lines loses most of its detail (on the toggle-switch paper one looped,
    another lost a line). Lines are told apart by the blank rows between
    them: 24-36 at 200 dpi between lines, at most 12 inside one (sum limits,
    arrow labels, fraction bars).

    Parameters
    ----------
    crop : PIL.Image.Image
        The equation.

    Returns
    -------
    list of PIL.Image.Image
        Its lines, top to bottom; the crop itself when it has one.
    """
    import numpy as np
    ink = (np.array(crop.convert("L")) < 160).any(axis=1)
    rows = np.flatnonzero(ink)
    if len(rows) == 0:
        return [crop]
    cuts, start, last = [], rows[0], rows[0]
    for y in rows[1:]:
        if y - last - 1 >= LINE_GAP:
            cuts.append((start, last))
            start = y
        last = y
    cuts.append((start, last))
    if len(cuts) < 2:
        return [crop]
    pad = 4
    return [crop.crop((0, max(0, a - pad), crop.width, min(crop.height, b + pad + 1))) for a, b in cuts]


def looped(tex: str) -> bool:
    """Tell whether TexTeller got stuck repeating itself.

    Parameters
    ----------
    tex : str
        Its LaTeX.

    Returns
    -------
    bool
        True when one stretch of 12 characters or more comes back four times
        in a row, or the LaTeX is longer than any real line.
    """
    return len(tex) > 1500 or re.search(r"(.{12,120}?)\1{3,}", tex) is not None


def unwrap(tex: str, command: str, args: int) -> str:
    """Replace ``\\command[opt]{a}{b}`` by its last argument (``b``).

    Parameters
    ----------
    tex : str
        LaTeX.
    command : str
        The command, without its backslash.
    args : int
        How many braced arguments it takes.

    Returns
    -------
    str
        The LaTeX with every use of the command replaced.
    """
    out, i = [], 0
    pattern = re.compile(r"\\" + command + r"(?![A-Za-z])\s*(\[[^\]]*\])?\s*")
    while (m := pattern.search(tex, i)):
        out.append(tex[i:m.start()])
        j, last = m.end(), ""
        for _ in range(args):
            if j >= len(tex) or tex[j] != "{":
                break
            depth, k = 0, j
            while k < len(tex):
                depth += {"{": 1, "}": -1}.get(tex[k], 0)
                if depth == 0:
                    break
                k += 1
            last, j = tex[j + 1:k], k + 1
            while j < len(tex) and tex[j] == " ":
                j += 1
        out.append(last.strip().strip("$").strip())
        i = j
    return "".join(out) + tex[i:]


def tidy(tex: str) -> str:
    """Clean what TexTeller writes so the LaTeX renders anywhere (KaTeX, MathJax, Neorg's @math).

    Box commands it copies from its training data (``\\raisebox``,
    ``\\scalebox``, ``\\smash``, ``\\hskip``) go, ``\\mbox{\\boldmath$x$}``
    becomes ``\\boldsymbol{x}``, and ``split`` (which only works inside a
    display environment) becomes ``aligned``.

    Parameters
    ----------
    tex : str
        TexTeller's LaTeX.

    Returns
    -------
    str
        The same maths, cleaner.
    """
    tex = re.sub(r"^\\\[\s*|\s*\\\]$|^\$\$\s*|\s*\$\$$", "", re.sub(r"\s+", " ", tex).strip())
    tex = re.sub(r"\\mbox\{\s*\\boldmath\s*\$([^$]*)\$\s*\}", r"\\boldsymbol{\1}", tex)
    for _ in range(6):                      # boxes come nested inside boxes
        before = tex
        for command, args in (("raisebox", 2), ("scalebox", 2), ("smash", 1)):
            tex = unwrap(tex, command, args)
        if tex == before:
            break
    tex = re.sub(r"\\hskip\s*-?[\d.]+\s*(pt|em|ex|mu)", " ", tex)
    tex = tex.replace("{split}", "{aligned}")
    return re.sub(r"\s+", " ", tex).strip()


def latex_of(models: Models, crops: list) -> list[str]:
    """Read displayed equations (or their lines) with TexTeller.

    A reading that loops is tried once more with repeats forbidden; if it
    still loops it is dropped, and the equation is shown as its picture only.

    Parameters
    ----------
    models : Models
        The models.
    crops : list of PIL.Image.Image
        The equations or lines, cut from the page with a small margin.

    Returns
    -------
    list of str
        LaTeX for each, in order (empty when it couldn't be read).
    """
    import numpy as np
    from texteller import img2latex
    model, tok = models.math()

    def read(images: list, **kw) -> list[str]:
        try:
            return img2latex(model, tok, images, keep_style=True, max_tokens=MAX_TOKENS, **kw)
        except Exception as e:   # one odd crop shouldn't lose the page: read them one by one
            if len(images) == 1:
                log(f"  TexTeller: {e}")
                return [""]
            return [r for im in images for r in read([im], **kw)]

    out: list[str] = []
    for i in range(0, len(crops), 8):
        out += read([np.array(c.convert("RGB")) for c in crops[i:i + 8]])
    for i, tex in enumerate(out):
        if looped(tex):
            again = read([np.array(crops[i].convert("RGB"))], no_repeat_ngram_size=8)[0]
            out[i] = "" if looped(again) else again
    return [tidy(t) for t in out]


# ---------------------------------------------------------------- geometry

def area(b: list[float]) -> float:
    """Give a box's area.

    Parameters
    ----------
    b : list of float
        ``[x0, y0, x1, y1]``.

    Returns
    -------
    float
        Its area (0 for an empty box).
    """
    return max(0.0, b[2] - b[0]) * max(0.0, b[3] - b[1])


def overlap(a: list[float], b: list[float]) -> float:
    """Give the area two boxes share.

    Parameters
    ----------
    a, b : list of float
        Boxes.

    Returns
    -------
    float
        The shared area.
    """
    return area([max(a[0], b[0]), max(a[1], b[1]), min(a[2], b[2]), min(a[3], b[3])])


def iou(a: list[float], b: list[float]) -> float:
    """Give two boxes' intersection over union.

    Parameters
    ----------
    a, b : list of float
        Boxes.

    Returns
    -------
    float
        From 0 (apart) to 1 (the same box).
    """
    o = overlap(a, b)
    return o / (area(a) + area(b) - o) if o else 0.0


def inside(a: list[float], b: list[float]) -> float:
    """Give how much of box ``a`` lies inside box ``b``.

    Parameters
    ----------
    a, b : list of float
        Boxes.

    Returns
    -------
    float
        The share of ``a``'s area inside ``b``.
    """
    return overlap(a, b) / area(a) if area(a) else 0.0


def union(boxes: list[list[float]]) -> list[float]:
    """Give the smallest box around others.

    Parameters
    ----------
    boxes : list of list of float
        Boxes.

    Returns
    -------
    list of float
        Their union.
    """
    return [min(b[0] for b in boxes), min(b[1] for b in boxes), max(b[2] for b in boxes), max(b[3] for b in boxes)]


def rounded(b: list[float]) -> list[float]:
    """Round a box for the output (4 decimals: a tenth of a millimetre on A4).

    Parameters
    ----------
    b : list of float
        A box.

    Returns
    -------
    list of float
        The box, rounded.
    """
    return [round(v, 4) for v in b]


# ---------------------------------------------------------------- text

def page_transform(page) -> tuple[float, float, float, float, float, float]:
    """Find how PDF coordinates map to fractions of the page as shown.

    Pdfium's own ``FPDF_PageToDevice`` gives it, so the crop box and the
    page's rotation are taken into account as the renderer does.

    Parameters
    ----------
    page : pypdfium2.PdfPage
        The page.

    Returns
    -------
    tuple of float
        ``(a, b, c, d, e, f)``: ``fx = a*x + b*y + c`` and ``fy = d*x + e*y + f``.
    """
    import pypdfium2.raw as pdfium_c
    size = 1_000_000

    def dev(x: float, y: float) -> tuple[float, float]:
        dx, dy = ctypes.c_int(), ctypes.c_int()
        pdfium_c.FPDF_PageToDevice(page.raw, 0, 0, size, size, 0, x, y, ctypes.byref(dx), ctypes.byref(dy))
        return dx.value / size, dy.value / size

    (x0, y0), (x1, y1), (x2, y2) = dev(0, 0), dev(1000, 0), dev(0, 1000)
    return ((x1 - x0) / 1000, (x2 - x0) / 1000, x0, (y1 - y0) / 1000, (y2 - y0) / 1000, y0)


def layer_words(page) -> list[dict]:
    """Read the words of a page's text layer, with their boxes.

    Parameters
    ----------
    page : pypdfium2.PdfPage
        The page.

    Returns
    -------
    list of dict
        ``{"t": text, "box": [x0, y0, x1, y1]}`` per word, as page fractions,
        in the layer's order. Code points are read one by one, so letters
        outside the BMP (maths italic, for one) don't shift the rest.
    """
    import pypdfium2.raw as pdfium_c
    a, b, c, d, e, f = page_transform(page)
    tp = page.get_textpage()
    words: list[dict] = []
    chars: list[str] = []
    boxes: list[list[float]] = []

    def flush() -> None:
        if chars and boxes:
            words.append(dict(t="".join(chars), box=union(boxes)))
        chars.clear()
        boxes.clear()

    left, right, bottom, top = (ctypes.c_double() for _ in range(4))
    for i in range(tp.count_chars()):
        u = pdfium_c.FPDFText_GetUnicode(tp.raw, i)
        if u == 2 or u == 0xAD:                       # Pdfium's line-end hyphen, a soft hyphen
            u = ord("-")
        if u <= 32 or u == 0xA0 or u == 0xFFFE or 0xD800 <= u <= 0xDFFF:
            flush()
            continue
        if not pdfium_c.FPDFText_GetCharBox(tp.raw, i, ctypes.byref(left), ctypes.byref(right),
                                            ctypes.byref(bottom), ctypes.byref(top)):
            continue
        pts = [(left.value, bottom.value), (right.value, top.value)]
        xs = [a * x + b * y + c for x, y in pts]
        ys = [d * x + e * y + f for x, y in pts]
        box = [min(xs), min(ys), max(xs), max(ys)]
        if boxes and (box[0] < boxes[-1][0] - 0.002 or abs(box[1] - boxes[-1][1]) > 0.01):
            flush()                                    # the layer moved on without a space
        chars.append(chr(u))
        boxes.append(box)
    flush()
    tp.close()
    return words


def ocr_lines(pdf: Path, n: int) -> list[dict]:
    """Read a page without a text layer with OCRia-nano-1, line by line.

    Parameters
    ----------
    pdf : Path
        The PDF.
    n : int
        The page, from 1.

    Returns
    -------
    list of dict
        ``{"t": text, "box": [...], "conf": 0-1}`` per line, as page fractions;
        empty when liteparse isn't there or fails.
    """
    if not LIT or not os.access(LIT, os.X_OK):
        return []
    try:
        r = subprocess.run([LIT, "parse", str(pdf), "--format", "json", "--ocr-backend", "ocria-nano",
                            "--target-pages", str(n), "-q"], capture_output=True, text=True, errors="replace",
                           timeout=600)
        pages = json.loads(r.stdout).get("pages", []) if r.returncode == 0 else []
    except (OSError, subprocess.TimeoutExpired, ValueError):
        return []
    lines = []
    for p in pages[:1]:
        W, H = float(p.get("width") or 1), float(p.get("height") or 1)
        for t in p.get("text_items", []):
            text = t.get("text", "").strip()
            if text:
                x, y, w, h = (float(t.get(k, 0)) for k in ("x", "y", "width", "height"))
                lines.append(dict(t=text, box=[x / W, y / H, (x + w) / W, (y + h) / H],
                                  conf=float(t.get("confidence", 1))))
    return lines


def has_layer(words: list[dict], regions: list[dict]) -> bool:
    """Decide whether a page's text layer can be used, or the page must be read as a scan.

    Parameters
    ----------
    words : list of dict
        The text layer's words.
    regions : list of dict
        The regions found on the page.

    Returns
    -------
    bool
        True when the layer has some text and words in at least half of the
        text regions (a scan with only a stamped header is read by OCR); also
        True when there is no text region to read.
    """
    texts = [r for r in regions if r["kind"] in ("title", "text")]
    if not texts:
        return True
    if sum(len(w["t"]) for w in words) < MIN_LAYER_CHARS:
        return False
    centres = [((w["box"][0] + w["box"][2]) / 2, (w["box"][1] + w["box"][3]) / 2) for w in words]
    held = sum(any(r["box"][0] <= x <= r["box"][2] and r["box"][1] <= y <= r["box"][3] for x, y in centres)
               for r in texts)
    return held >= 0.5 * len(texts)


def assign(units: list[dict], regions: list[dict]) -> list[dict]:
    """Give each word (or OCR line) to the smallest region around its centre.

    Parameters
    ----------
    units : list of dict
        Words or lines, with ``box``.
    regions : list of dict
        The page's regions; each gets a ``units`` list.

    Returns
    -------
    list of dict
        The units no region holds.
    """
    for r in regions:
        r["units"] = []
    orphans = []
    for u in units:
        cx, cy = (u["box"][0] + u["box"][2]) / 2, (u["box"][1] + u["box"][3]) / 2
        hits = [r for r in regions
                if r["box"][0] - 0.004 <= cx <= r["box"][2] + 0.004 and r["box"][1] - 0.004 <= cy <= r["box"][3] + 0.004]
        if hits:
            min(hits, key=lambda r: area(r["box"]))["units"].append(u)
        else:
            orphans.append(u)
    return orphans


def lines_of(words: list[dict]) -> list[list[dict]]:
    """Group words into lines, top to bottom, each left to right.

    Parameters
    ----------
    words : list of dict
        Words with ``box``.

    Returns
    -------
    list of list of dict
        The lines.
    """
    lines: list[list[dict]] = []
    for w in sorted(words, key=lambda w: (w["box"][1] + w["box"][3]) / 2):
        cy, h = (w["box"][1] + w["box"][3]) / 2, w["box"][3] - w["box"][1]
        if lines:
            last = lines[-1]
            ly = sum((x["box"][1] + x["box"][3]) / 2 for x in last) / len(last)
            lh = max(x["box"][3] - x["box"][1] for x in last)
            if abs(cy - ly) < 0.5 * max(h, lh):
                last.append(w)
                continue
        lines.append([w])
    return [sorted(l, key=lambda w: w["box"][0]) for l in lines]


def unspace(line: list[dict]) -> list[dict]:
    """Join letter-spaced words ("S T A B I L I T Y") back together, by the gaps between letters.

    A run of four or more one-character words is letter-spaced type; inside
    it a gap well over the usual one (1.8 times the median) is a word break.
    A letter with punctuation stuck to it ("Y,") still counts as one character.

    Parameters
    ----------
    line : list of dict
        A line's words, left to right, with ``box``.

    Returns
    -------
    list of dict
        The words, runs joined.
    """
    def merged(ws: list[dict]) -> dict:
        return dict(t="".join(w["t"] for w in ws), box=union([w["box"] for w in ws]))

    out: list[dict] = []
    i = 0
    while i < len(line):
        j = i
        while j < len(line) and len(re.sub(r"\W", "", line[j]["t"])) <= 1 and len(line[j]["t"]) <= 3:
            j += 1
        if j - i < 4:
            out.append(line[i])
            i += 1
            continue
        run = line[i:j]
        gaps = [b["box"][0] - a["box"][2] for a, b in zip(run, run[1:])]
        usual = sorted(gaps)[len(gaps) // 2]
        word = [run[0]]
        for g, w in zip(gaps, run[1:]):
            if g > 1.8 * usual and g > 0.002:
                out.append(merged(word))
                word = [w]
            else:
                word.append(w)
        out.append(merged(word))
        i = j
    return out


def join(lines: list[str]) -> str:
    """Join lines into running text, mending words hyphenated at a line end.

    Parameters
    ----------
    lines : list of str
        The lines.

    Returns
    -------
    str
        One paragraph.
    """
    out = ""
    for line in (l.strip() for l in lines):
        if not line:
            continue
        if out.endswith("-") and len(out) > 1 and out[-2].isalpha() and line[:1].islower():
            out = out[:-1] + line
        else:
            out = f"{out} {line}" if out else line
    return out


# ---------------------------------------------------------------- reading order

def reading_order(blocks: list[dict]) -> list[dict]:
    """Put a page's blocks in reading order.

    A block that crosses the page's middle spans the columns and closes the
    band above it; within a band the left column is read before the right.

    Parameters
    ----------
    blocks : list of dict
        Blocks with ``box``.

    Returns
    -------
    list of dict
        The same blocks, in order.
    """
    def spans(b: dict) -> bool:
        return b["box"][0] < 0.47 and b["box"][2] > 0.53

    order: list[dict] = []
    band: list[dict] = []
    for b in sorted(blocks, key=lambda b: (b["box"][1], b["box"][0])):
        if spans(b):
            order += sorted(band, key=lambda b: ((b["box"][0] + b["box"][2]) / 2 >= 0.5, b["box"][1]))
            band = []
            order.append(b)
        else:
            band.append(b)
    return order + sorted(band, key=lambda b: ((b["box"][0] + b["box"][2]) / 2 >= 0.5, b["box"][1]))


def attach_numbers(numbers: list[dict], equations: list[dict]) -> None:
    """Give each equation number region to the equation on its line.

    Parameters
    ----------
    numbers : list of dict
        ``formula_caption`` regions, with ``text``.
    equations : list of dict
        The page's equations; one that gets a number has ``number`` set.
    """
    for n in numbers:
        m = NUMBER.search(n.get("text", ""))
        if not m:
            continue
        cy = (n["box"][1] + n["box"][3]) / 2
        near = [e for e in equations if e["box"][1] - 0.01 <= cy <= e["box"][3] + 0.01 and not e.get("number")]
        if not near:
            near = [e for e in equations if not e.get("number") and
                    abs((e["box"][1] + e["box"][3]) / 2 - cy) < 0.05]
        if near:
            e = min(near, key=lambda e: abs((e["box"][1] + e["box"][3]) / 2 - cy) + abs(n["box"][0] - e["box"][2]))
            e["number"] = re.sub(r"(?<=\d)-(?=\d)", ".", re.sub(r"\s+", "", m.group(1)))   # OCR reads 5.28 as 5-28


def attach_captions(captions: list[dict], targets: list[dict]) -> None:
    """Pair each figure and table with its caption: the nearest above or below it.

    Parameters
    ----------
    captions : list of dict
        Caption regions (with ``cls``).
    targets : list of dict
        Figures and tables; a paired one gets ``_caption``, its caption ``_of``.
    """
    pairs = []
    for c in captions:
        for t in targets:
            if t["kind"] != CAPTION_OF.get(c["cls"]):
                continue
            w = min(c["box"][2] - c["box"][0], t["box"][2] - t["box"][0])
            shared = min(c["box"][2], t["box"][2]) - max(c["box"][0], t["box"][0])
            if w <= 0 or shared < 0.3 * w:
                continue
            gap = max(0.0, c["box"][1] - t["box"][3], t["box"][1] - c["box"][3])
            if gap < 0.1:
                pairs.append((gap, id(c), id(t), c, t))
    for _, _, _, c, t in sorted(pairs, key=lambda p: p[0]):
        if "_of" not in c and "_caption" not in t:
            c["_of"], t["_caption"] = t, c


# ---------------------------------------------------------------- a page

def read_page(pdf: Path, doc, i: int, models: Models) -> dict:
    """Read one page.

    Parameters
    ----------
    pdf : Path
        The PDF (for OCR, which reads the file itself).
    doc : pypdfium2.PdfDocument
        The open PDF.
    i : int
        The page, from 0.
    models : Models
        The models.

    Returns
    -------
    dict
        ``{"n", "text_layer", "blocks"}``, as in the output.
    """
    page = doc[i]
    img = page.render(scale=DPI / 72).to_pil().convert("RGB")
    W, H = img.size
    regions = detect(models, img)
    words = layer_words(page)
    page.close()
    layer = has_layer(words, regions)
    units = words if layer else ocr_lines(pdf, i + 1)
    assign(units, regions)

    blocks: list[dict] = []
    numbers: list[dict] = []
    for r in regions:
        kind = r["kind"]
        if kind == "abandon":
            continue
        if kind in HAS_TEXT:
            lines = lines_of(r["units"]) if layer else [[u] for u in sorted(r["units"], key=lambda u: u["box"][1])]
            if layer and kind == "title":
                lines = [unspace(l) for l in lines]
            r["text"] = join([" ".join(w["t"] for w in l) for l in lines])
            if not layer:
                r["lines"] = [rounded(l[0]["box"]) + [l[0]["t"]] for l in lines]
            if kind == "number":
                numbers.append(r)
                continue
            if not r["text"]:
                continue
        blocks.append(r)

    equations = [b for b in blocks if b["kind"] == "equation"]
    if equations:
        pad = 4
        crops = [img.crop((max(0, int(e["box"][0] * W) - pad), max(0, int(e["box"][1] * H) - pad),
                           min(W, int(e["box"][2] * W) + pad), min(H, int(e["box"][3] * H) + pad))) for e in equations]
        lines = [split_lines(c) for c in crops]
        flat = iter(latex_of(models, [l for ls in lines for l in ls]))
        for e, ls in zip(equations, lines):
            texs = []
            for tex in (next(flat) for _ in ls):
                m = LATEX_NUMBER.search(tex)
                if m and tex[:m.start()].strip():         # a number at a line's end is the equation's
                    e.setdefault("number", (m.group(1) or m.group(2)).strip())
                    tex = tex[:m.start()].strip()
                texs.append(tex)
            if any(not t for t in texs):
                e["unread"] = True                        # shown as its picture only
                texs = [t for t in texs if t]
            if len(texs) > 1:
                e["latex"] = r"\begin{gathered} " + r" \\ ".join(texs) + r" \end{gathered}"
            elif texs:
                e["latex"] = texs[0]
        attach_numbers(numbers, equations)
    attach_captions([b for b in blocks if b["kind"] == "caption"], [b for b in blocks if b["kind"] in ("figure", "table")])

    ordered = reading_order(blocks)
    for k, b in enumerate(ordered, 1):
        b["k"] = k
    out = []
    for b in ordered:
        o = dict(k=b["k"], kind=b["kind"], box=rounded(b["box"]))
        for key in ("text", "lines", "latex", "number", "unread"):
            if b.get(key):
                o[key] = b[key]
        if "_caption" in b:
            o["caption"] = b["_caption"]["k"]
        if "_of" in b:
            o["of"] = b["_of"]["k"]
        out.append(o)
    return dict(n=i + 1, text_layer=layer, blocks=out)


def renumber(page: dict, keep: list[dict]) -> None:
    """Keep only some of a page's blocks and number them again, captions' links included.

    Parameters
    ----------
    page : dict
        An output page; its ``blocks`` are replaced.
    keep : list of dict
        The blocks that stay, in order.
    """
    new = {b["k"]: k for k, b in enumerate(keep, 1)}
    for b in keep:
        b["k"] = new[b["k"]]
        for ref in ("caption", "of"):
            if ref in b:
                if b[ref] in new:
                    b[ref] = new[b[ref]]
                else:
                    del b[ref]
    page["blocks"] = keep


def drop_running_heads(pages: list[dict]) -> int:
    """Drop running heads and feet that the layout model took for titles or text.

    A short block at the top or bottom edge whose words (digits aside) come
    back at an edge on three pages or more is a running head.

    Parameters
    ----------
    pages : list of dict
        The output pages, changed in place.

    Returns
    -------
    int
        How many blocks were dropped.
    """
    def key(b: dict) -> str:
        return re.sub(r"[\W\d_]+", "", b.get("text", "").lower()) if len(b.get("text", "")) <= 100 else ""

    def edge(b: dict) -> bool:
        return b["kind"] in ("title", "text") and (b["box"][3] < 0.1 or b["box"][1] > 0.9) and bool(key(b))

    seen: dict[str, int] = {}
    for p in pages:
        for k in {key(b) for b in p["blocks"] if edge(b)}:
            seen[k] = seen.get(k, 0) + 1
    heads = {k for k, n in seen.items() if n >= 3}
    dropped = 0
    for p in pages:
        keep = [b for b in p["blocks"] if not (edge(b) and key(b) in heads)]
        if len(keep) < len(p["blocks"]):
            dropped += len(p["blocks"]) - len(keep)
            renumber(p, keep)
    return dropped


# ---------------------------------------------------------------- a PDF

def sha256(p: Path) -> str:
    """Hash a file.

    Parameters
    ----------
    p : Path
        The file.

    Returns
    -------
    str
        Its SHA-256, in hex.
    """
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def write_atomic(dest: Path, data: dict) -> None:
    """Write JSON so that no reader (Syncthing included) ever sees half of it.

    The file is written as ``.syncthing.<name>.tmp`` beside ``dest`` (a name
    Syncthing never sends), then renamed.

    Parameters
    ----------
    dest : Path
        The file.
    data : dict
        What goes in it.
    """
    tmp = dest.parent / f".syncthing.{dest.name}.tmp"
    tmp.write_text(json.dumps(data, ensure_ascii=False, separators=(",", ":")))
    os.replace(tmp, dest)


def write_atomic_text(dest: Path, text: str) -> None:
    """Write a text file so that no reader (Syncthing included) ever sees half of it.

    Parameters
    ----------
    dest : Path
        The file.
    text : str
        What goes in it.
    """
    tmp = dest.parent / f".syncthing.{dest.name}.tmp"
    tmp.write_text(text)
    os.replace(tmp, dest)


def pages_wanted(spec: str | None, total: int) -> list[int]:
    """Turn ``A-B`` (or ``A``) into page indices.

    Parameters
    ----------
    spec : str or None
        The pages, from 1; all when None.
    total : int
        The PDF's page count.

    Returns
    -------
    list of int
        Indices from 0.
    """
    if not spec:
        return list(range(total))
    a, _, b = spec.partition("-")
    lo, hi = int(a), int(b or a)
    return list(range(max(1, lo) - 1, min(total, hi)))


def read_pdf(pdf: Path, out: Path, cache: Path, pages: str | None, quiet: bool) -> None:
    """Read a PDF page by page (finished pages kept in ``cache``), then write ``out``.

    Parameters
    ----------
    pdf : Path
        The PDF.
    out : Path
        The ``.layout.json`` to write.
    cache : Path
        Where finished pages are kept between runs.
    pages : str or None
        Only these pages (``A-B``).
    quiet : bool
        Report every 25 pages instead of every page.
    """
    import pypdfium2 as pdfium
    import torch
    torch.set_num_threads(int(os.environ.get("NOTES_OCR_THREADS") or 4))
    st = pdf.stat()
    digest = sha256(pdf)
    doc = pdfium.PdfDocument(str(pdf))
    total = len(doc)
    cache.mkdir(parents=True, exist_ok=True)
    meta = cache / "meta.json"
    old = json.loads(meta.read_text()) if meta.exists() else {}
    if old.get("sha256") != digest or old.get("version") != VERSION:
        for f in cache.glob("p[0-9]*.json"):
            f.unlink()
    meta.write_text(json.dumps(dict(sha256=digest, version=VERSION, pages=total)))
    models = Models()
    wanted = pages_wanted(pages, total)
    t_start = time.time()
    done_now = 0
    for i in wanted:
        f = cache / f"p{i + 1:04d}.json"
        if f.exists():
            continue
        t0 = time.time()
        page = read_page(pdf, doc, i, models)
        cache.mkdir(parents=True, exist_ok=True)
        f.write_text(json.dumps(page, ensure_ascii=False))
        done_now += 1
        eq = sum(b["kind"] == "equation" for b in page["blocks"])
        if not quiet or (i + 1) % 25 == 0 or i == wanted[-1]:
            how = "" if page["text_layer"] else ", OCR"
            log(f"  p. {i + 1}/{total}: {len(page['blocks'])} blocks, {eq} equation{'s' * (eq != 1)}{how}, "
                f"{time.time() - t0:.1f} s")
    doc.close()
    result = [json.loads((cache / f"p{i + 1:04d}.json").read_text()) for i in wanted]
    heads = drop_running_heads(result)
    if heads:
        log(f"  {heads} running heads dropped")
    models_used = {"layout": f"DocLayout-YOLO DocStructBench imgsz1024 @{REVISIONS.get(LAYOUT_REPO, '?')[:8]}",
                   "math": f"TexTeller 1.0.2 @{REVISIONS.get(MATH_REPO, '?')[:8]}",
                   "ocr": "OCRia-nano-1 (pages without a text layer)", "dpi": DPI}
    write_atomic(out, {"format": FORMAT, "version": VERSION, "pdf": pdf.name, "size": st.st_size,
                       "mtime": st.st_mtime, "sha256": digest, "made": dt.datetime.now().isoformat(timespec="seconds"),
                       "models": models_used,
                       "box": "x0 y0 x1 y1 as fractions of the page as shown, origin top left",
                       "pages": result})
    if not pages:
        for f in cache.glob("p[0-9]*.json"):
            f.unlink()
        meta.unlink(missing_ok=True)
    if done_now:
        log(f"  {done_now} pages in {(time.time() - t_start) / 60:.1f} min")


def check() -> None:
    """Load both models and read a made-up equation: what ``notes-ocr setup`` runs last."""
    from PIL import Image, ImageDraw
    m = Models()
    m.layout()
    img = Image.new("RGB", (400, 80), "white")
    ImageDraw.Draw(img).text((20, 30), "x + y = 2", fill="black")
    tex = latex_of(m, [img])[0]
    log(f"layout model loaded; TexTeller reads a test image as: {tex}")


def main() -> None:
    """Parse the command line and read the PDF (or run the check)."""
    offline()
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("pdf", nargs="?")
    ap.add_argument("out", nargs="?")
    ap.add_argument("--cache")
    ap.add_argument("--pages")
    ap.add_argument("--quiet", action="store_true")
    ap.add_argument("--check", action="store_true")
    args = ap.parse_args()
    if args.check:
        check()
        return
    if not (args.pdf and args.out):
        ap.error("PDF and OUT are needed")
    out = Path(args.out)
    cache = Path(args.cache) if args.cache else Path(tempfile.mkdtemp(prefix="notes-ocr-"))
    try:
        read_pdf(Path(args.pdf), out, cache, args.pages, args.quiet)
    except Exception as e:
        cache.mkdir(parents=True, exist_ok=True)
        (cache / "error.txt").write_text(traceback.format_exc())
        log(f"failed: {type(e).__name__}: {e}")
        sys.exit(1)


if __name__ == "__main__":
    main()
