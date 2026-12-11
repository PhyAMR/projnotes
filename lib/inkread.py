"""Read what you wrote on the Boox: words, and what you circled, underlined or pointed at.

Runs in notes-ocr's environment (it needs TrOCR, TexTeller, OCRia and the
page's layout), started by ``notes-ocr`` for each shelf source whose ink
changed::

    python -I inkread.py SHELF_PDF INK_DIR OUT.ink.norg [--media DIR]

The ink comes from the Boox's one-way backup (``~/.local/share/boox-ink/
<project>/<slug>/``): ``p<N>.json`` holds the strokes drawn on page N in
writing mode, as page fractions with pressure and time; ``<id>.png`` are pen
notes and answers, attached in the source's data (``<slug>.json``) to the
passage they were written on; ``before-*.png`` are the Before page.

Page writing is taken apart stroke by stroke:

- **Circles** (a long stroke whose ends meet) are matched with what they
  enclose on the page: part of a figure (its panel letter when the OCR finds
  one inside), an equation (its LaTeX), lines of text (quoted).
- **Arrows** (a straight stroke with a small head drawn at one end just
  after it) link whatever is at their two ends: a circle, your writing, a
  block of the page.
- **Underlines** (a straight, flat stroke just under printed text) quote the
  text above them.
- **Writing** (letter-sized strokes, drawn close in time and place) is read
  line by line with TrOCR (handwritten English, MIT). On your own pen notes it
  read 6 lines of 7 word for word; OCRia, the photo OCR, got 86% of the words
  wrong. A line that reads like maths rather than words also goes to
  TexTeller. Writing turned sideways (along a margin) is turned upright
  first: the order its strokes were drawn in shows which way it runs; its
  pieces, which slow writing leaves more than 3 s apart, are joined; and its
  lines are split where the pen goes back to start a new one.

What it read goes to OUT, next to the Boox's sheet (which stays the Boox's),
in the same format: a heading per place, the text or the mark, and the
``-- p. N · block K`` link. A circled region's printed part is saved as an
image in DIR, so the sheet shows what you circled; handwriting is never
saved there.
"""
from __future__ import annotations

import argparse
import datetime as dt
import itertools
import json
import math
import os
import re
import sqlite3
import subprocess
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import pdflayout  # noqa: E402  (stdlib only at import)

VERSION = 3   # 3: also <slug>.ink.json for folio; 2: squiggles and dots aren't read, unsure readings say so, Before questions once
TROCR_REPO, TROCR_REV = "microsoft/trocr-base-handwritten", "eaacaf452b06415df8f10bb6fad3a4c11e609406"
MODELS = {TROCR_REPO: (TROCR_REV, ["config.json", "generation_config.json", "merges.txt", "model.safetensors",
                                   "preprocessor_config.json", "special_tokens_map.json", "tokenizer_config.json",
                                   "vocab.json"])}
SCALE = 2600          # pixels per page width when writing is drawn for TrOCR (letters come out ~50 px tall)
LETTER = 0.06         # a stroke bigger than this (page fraction) isn't part of a letter
UNSURE = -0.3         # TrOCR's sequence score below this: shown as "(unsure)" (good lines: 0 to -0.17)
SEARCH_DB = Path(os.environ.get("XDG_CACHE_HOME") or Path.home() / ".cache") / "notes-search" / "index.sqlite"
log = pdflayout.log


# ---------------------------------------------------------------- strokes

class Stroke:
    """A pen stroke: its points (page fractions), when it was drawn, its shape numbers."""

    def __init__(self, o: dict) -> None:
        p = o["p"]
        self.pts = [(p[i], p[i + 1]) for i in range(0, len(p) - 2, 3)]
        self.t = o.get("t", 0) / 1000.0
        self.w = o.get("w", 0.002)
        xs, ys = [q[0] for q in self.pts], [q[1] for q in self.pts]
        self.box = [min(xs), min(ys), max(xs), max(ys)]
        self.length = sum(math.dist(a, b) for a, b in zip(self.pts, self.pts[1:]))
        self.ends = math.dist(self.pts[0], self.pts[-1]) if len(self.pts) > 1 else 0.0
        self.size = max(self.box[2] - self.box[0], self.box[3] - self.box[1])

    @property
    def closed(self) -> bool:
        """A loop: long, with its two ends close together (a circle, a box)."""
        return self.size >= 0.05 and self.length >= 0.15 and self.ends <= 0.1 * self.length

    @property
    def straight(self) -> bool:
        """A line: long and close to straight (an arrow's shaft, an underline)."""
        return self.size >= 0.035 and self.ends >= 0.75 * self.length


def centre(box: list[float]) -> tuple[float, float]:
    """Give a box's centre.

    Parameters
    ----------
    box : list of float
        ``[x0, y0, x1, y1]``.

    Returns
    -------
    tuple of float
        ``(x, y)``.
    """
    return (box[0] + box[2]) / 2, (box[1] + box[3]) / 2


def gap(a: list[float], b: list[float]) -> float:
    """Give the distance between two boxes (0 when they touch or overlap).

    Parameters
    ----------
    a, b : list of float
        Boxes.

    Returns
    -------
    float
        The shortest distance.
    """
    dx = max(0.0, max(a[0], b[0]) - min(a[2], b[2]))
    dy = max(0.0, max(a[1], b[1]) - min(a[3], b[3]))
    return math.hypot(dx, dy)


def point_box_gap(p: tuple[float, float], b: list[float]) -> float:
    """Give the distance from a point to a box (0 inside it).

    Parameters
    ----------
    p : tuple of float
        The point.
    b : list of float
        The box.

    Returns
    -------
    float
        The distance.
    """
    return gap([p[0], p[1], p[0], p[1]], b)


def marks(strokes: list[Stroke]) -> dict:
    """Sort a page's strokes into circles, arrows, underlines and writing.

    Parameters
    ----------
    strokes : list of Stroke
        In the order drawn.

    Returns
    -------
    dict
        ``{"circles": [Stroke], "arrows": [{"shaft", "head", "tail"}],
        "lines": [Stroke], "writing": [[Stroke]], "other": [Stroke]}``;
        ``head`` and ``tail`` are points, writing comes in groups (one
        piece of writing each).
    """
    circles = [s for s in strokes if s.closed]
    shafts = [s for s in strokes if s.straight and not s.closed]
    used = {id(s) for s in circles + shafts}
    arrows, lines = [], []
    for sh in shafts:
        # A head: small strokes drawn within 3 s after (or before) the shaft, at one of its ends.
        heads = [s for s in strokes if id(s) not in used and s.size < 0.035 and abs(s.t - sh.t) < 3
                 and min(point_box_gap(sh.pts[0], s.box), point_box_gap(sh.pts[-1], s.box)) < 0.015]
        if heads:
            hb = [min(h.box[0] for h in heads), min(h.box[1] for h in heads),
                  max(h.box[2] for h in heads), max(h.box[3] for h in heads)]
            near_end = point_box_gap(sh.pts[-1], hb) <= point_box_gap(sh.pts[0], hb)
            head, tail = (sh.pts[-1], sh.pts[0]) if near_end else (sh.pts[0], sh.pts[-1])
            arrows.append(dict(shaft=sh, head=head, tail=tail))
            used.update(id(h) for h in heads)
        else:
            lines.append(sh)
    rest = [s for s in strokes if id(s) not in used]
    small = [s for s in rest if s.size < LETTER]
    other = [s for s in rest if s.size >= LETTER]
    # Writing: letter strokes drawn close together in time and in place.
    groups: list[list[Stroke]] = []
    for s in sorted(small, key=lambda s: s.t):
        if groups:
            g = groups[-1]
            box = [min(x.box[0] for x in g), min(x.box[1] for x in g), max(x.box[2] for x in g), max(x.box[3] for x in g)]
            if s.t - g[-1].t < 3.0 and gap(box, s.box) < 0.05:
                g.append(s)
                continue
        groups.append([s])
    return dict(circles=circles, arrows=arrows, lines=lines, writing=groups, other=other)


def box_of(strokes: list[Stroke]) -> list[float]:
    """Give the box around strokes.

    Parameters
    ----------
    strokes : list of Stroke
        Strokes.

    Returns
    -------
    list of float
        ``[x0, y0, x1, y1]``.
    """
    return [min(s.box[0] for s in strokes), min(s.box[1] for s in strokes),
            max(s.box[2] for s in strokes), max(s.box[3] for s in strokes)]


def writing_lines(group: list[Stroke]) -> list[list[Stroke]]:
    """Split a piece of writing into its lines (by where the strokes sit, top to bottom).

    Parameters
    ----------
    group : list of Stroke
        One piece of writing.

    Returns
    -------
    list of list of Stroke
        Its lines.
    """
    tall = sorted(s.box[3] - s.box[1] for s in group)
    h = max(0.012, tall[len(tall) // 2])
    lines: list[list[Stroke]] = []
    for s in sorted(group, key=lambda s: centre(s.box)[1]):
        cy = centre(s.box)[1]
        if lines and abs(cy - sum(centre(x.box)[1] for x in lines[-1]) / len(lines[-1])) < 1.2 * h:
            lines[-1].append(s)
        else:
            lines.append([s])
    return lines


def draw(strokes: list[Stroke]):
    """Draw strokes black on white, at TrOCR's scale, cropped to them.

    Parameters
    ----------
    strokes : list of Stroke
        One line of writing.

    Returns
    -------
    PIL.Image.Image
        The picture.
    """
    from PIL import Image, ImageDraw
    b = box_of(strokes)
    pad = 24
    im = Image.new("L", (int((b[2] - b[0]) * SCALE) + 2 * pad, int((b[3] - b[1]) * SCALE) + 2 * pad), 255)
    d = ImageDraw.Draw(im)
    for s in strokes:
        pts = [((x - b[0]) * SCALE + pad, (y - b[1]) * SCALE + pad) for x, y in s.pts]
        if len(pts) > 1:
            d.line(pts, fill=0, width=5, joint="curve")
        else:
            d.point(pts, fill=0)
    return im.convert("RGB")


def image_lines(img) -> list:
    """Cut a pen page (a picture of handwriting) into its lines, each cropped to its own writing.

    Lines are split at the faintest rows, not only blank ones: a descender
    often reaches into the line below.

    Parameters
    ----------
    img : PIL.Image.Image
        The pen page.

    Returns
    -------
    list of PIL.Image.Image
        Its lines, top to bottom.
    """
    import numpy as np
    from PIL import Image
    if img.mode in ("RGBA", "LA", "P"):
        bg = Image.new("RGBA", img.size, "white")
        bg.alpha_composite(img.convert("RGBA"))
        img = bg
    gray = img.convert("L")
    ink = np.array(gray) < 160
    if not ink.any():
        return []
    prof = np.convolve(ink.sum(axis=1), np.ones(9) / 9, mode="same")
    low = prof < 0.06 * prof.max()
    spans, start = [], None
    for y, quiet in enumerate(low):
        if not quiet and start is None:
            start = y
        elif quiet and start is not None:
            if y - start > 12:
                spans.append((start, y))
            start = None
    if start is not None:
        spans.append((start, len(low)))
    out = []
    for a, b in spans:
        cols = np.flatnonzero(ink[a:b].any(axis=0))
        if len(cols):
            out.append(gray.crop((max(0, cols[0] - 15), max(0, a - 12), min(gray.width, cols[-1] + 15),
                                  min(gray.height, b + 12))).convert("RGB"))
    return out


# ---------------------------------------------------------------- reading

class Readers:
    """TrOCR for handwritten words, TexTeller for handwritten maths; loaded on first use."""

    def __init__(self) -> None:
        self._trocr = None
        self.math = pdflayout.Models()
        self.vocab = self._vocab()

    @staticmethod
    def _vocab() -> set[str]:
        """Read the words your notes use, to tell writing from maths.

        Returns
        -------
        set of str
            Words found in at least two passages of the search index
            (notes-search); empty when there is no index yet.
        """
        try:
            db = sqlite3.connect(f"file:{SEARCH_DB}?mode=ro", uri=True)
            return {w for (w,) in db.execute("SELECT w FROM words WHERE df >= 2")}
        except sqlite3.Error:
            return set()

    def words(self, img) -> tuple[str, float]:
        """Read a line of handwriting as text.

        Parameters
        ----------
        img : PIL.Image.Image
            The line.

        Returns
        -------
        tuple of (str, float)
            What it says, and TrOCR's score for it (0 is sure; on your notes
            good lines scored 0 to -0.17, a misread word -0.38).
        """
        import torch
        if self._trocr is None:
            from transformers import TrOCRProcessor, VisionEncoderDecoderModel
            from transformers.utils import logging as hf_logging
            hf_logging.set_verbosity_error()
            self._trocr = (TrOCRProcessor.from_pretrained(TROCR_REPO, revision=TROCR_REV),
                           VisionEncoderDecoderModel.from_pretrained(TROCR_REPO, revision=TROCR_REV).eval())
        proc, model = self._trocr
        with torch.no_grad():
            out = model.generate(proc(images=img, return_tensors="pt").pixel_values, max_new_tokens=64, num_beams=4,
                                 return_dict_in_generate=True, output_scores=True)
        text = proc.batch_decode(out.sequences, skip_special_tokens=True)[0]
        return re.sub(r"\s+([.,;:!?)])", r"\1", re.sub(r"\(\s+", "(", text)).strip(), float(out.sequences_scores[0])

    def maths_like(self, text: str) -> bool:
        """Tell whether what TrOCR read is probably maths, not words.

        Parameters
        ----------
        text : str
            TrOCR's reading.

        Returns
        -------
        bool
            True when it has maths signs and few words your notes use.
        """
        if not re.search(r"[=+^_/<>]|\d", text):
            return False
        words = re.findall(r"[A-Za-z]{3,}", text)
        known = sum(w.lower() in self.vocab for w in words) if self.vocab else len(words)
        return known < max(1, len(words)) * 0.5

    def line(self, img) -> tuple[str, str]:
        """Read one line: as words, or as maths when it looks like maths.

        Parameters
        ----------
        img : PIL.Image.Image
            The line.

        Returns
        -------
        tuple of (str, str)
            ``("text", words)``, ``("math", latex)``, or ``("mark", what)``
            for a squiggle, which isn't writing.
        """
        if squiggle(img):
            return "mark", "a squiggle, not read"
        text, score = self.words(img)
        if self.maths_like(text):
            tex = pdflayout.latex_of(self.math, [img])[0]
            if tex:
                return "math", tex
        return "text", text + (" (unsure)" if score < UNSURE and text else "")


def squiggle(img) -> bool:
    """Tell a squiggle or a crossed-out line from writing.

    Writing breaks into many pieces (letters, words); a squiggle is one or two
    connected lines across most of the width.

    Parameters
    ----------
    img : PIL.Image.Image
        A line of ink.

    Returns
    -------
    bool
        True for a squiggle.
    """
    import numpy as np
    from scipy import ndimage
    ink = np.array(img.convert("L")) < 160
    if not ink.any():
        return False
    lab, n = ndimage.label(ndimage.binary_dilation(ink, iterations=2))
    widest = max(s[1].stop - s[1].start for s in ndimage.find_objects(lab))
    return n <= 2 and widest >= 0.7 * img.width


def said(read: list[tuple[str, str]]) -> str:
    """Write what was read, the way the sheet shows it.

    Parameters
    ----------
    read : list of tuple
        ``(kind, content)`` per line or run of lines.

    Returns
    -------
    str
        Quoted text, ``$maths$``, and marks in words.
    """
    return " / ".join(f"“{c}”" if k == "text" else f"${c}$" if k == "math" else f"({c})" for k, c in read)


def read_lines(readers: Readers, images: list) -> list[tuple[str, str]]:
    """Read several lines, keeping maths lines apart.

    Parameters
    ----------
    readers : Readers
        The models.
    images : list of PIL.Image.Image
        The lines.

    Returns
    -------
    list of tuple
        ``(kind, content)`` per line; consecutive text lines are joined.
    """
    out: list[tuple[str, str]] = []
    for img in images:
        kind, content = readers.line(img)
        if not content:
            continue
        if kind == "text" and out and out[-1][0] == "text":
            prev = out[-1][1]
            out[-1] = ("text", prev[:-1] + content if prev.endswith("-") else f"{prev} {content}")
        elif kind == "mark" and out and out[-1] == (kind, content):
            continue
        else:
            out.append((kind, content))
    return out


# ---------------------------------------------------------------- the page

def blocks_of(layout: dict, n: int) -> list[dict]:
    """Give a page's layout blocks.

    Parameters
    ----------
    layout : dict
        The source's layout (may be empty).
    n : int
        The page, from 1.

    Returns
    -------
    list of dict
        Its blocks (none when the layout lacks the page).
    """
    return next((p["blocks"] for p in layout.get("pages", []) if p["n"] == n), [])


def describe(block: dict, blocks: list[dict]) -> str:
    """Name a block the way the sheet does: "Fig. 2", "equation (3.1)", or its first words.

    Parameters
    ----------
    block : dict
        A layout block.
    blocks : list of dict
        The page's blocks (for a figure's caption).

    Returns
    -------
    str
        A short name.
    """
    if block["kind"] in ("figure", "table"):
        cap = next((b for b in blocks if b["k"] == block.get("caption")), None)
        m = re.match(r"\s*(Fig(?:ure)?|Table)\.?\s*([A-Z]?\d+[a-z]?)", cap["text"]) if cap else None
        return f"{'Fig.' if m and m.group(1).startswith('Fig') else 'Table'} {m.group(2)}" if m else block["kind"]
    if block["kind"] == "equation":
        return f"equation ({block['number']})" if block.get("number") else "equation"
    words = (block.get("text") or "").split()
    return " ".join(words[:8]) + ("…" if len(words) > 8 else "")


def text_inside(page, layout_blocks: list[dict], box: list[float]) -> str:
    """Give the printed text inside a box: from the PDF's text layer, or from the OCR lines.

    Parameters
    ----------
    page : pypdfium2.PdfPage
        The page.
    layout_blocks : list of dict
        Its layout blocks (OCR lines on scans).
    box : list of float
        The area.

    Returns
    -------
    str
        The words whose middles are inside it, in reading order.
    """
    words = pdflayout.layer_words(page)
    if sum(len(w["t"]) for w in words) >= pdflayout.MIN_LAYER_CHARS:
        inside = [w for w in words if point_box_gap(centre(w["box"]), box) == 0]
        return pdflayout.join([" ".join(w["t"] for w in l) for l in pdflayout.lines_of(inside)])
    lines = [l for b in layout_blocks for l in b.get("lines", []) if point_box_gap(centre(l[:4]), box) == 0]
    return pdflayout.join([l[4] for l in sorted(lines, key=lambda l: l[1])])


def panel_letter(crop) -> str:
    """Find a figure panel's letter (A, B …) in a circled part of a figure.

    Tesseract's sparse-text mode (``--psm 11``) finds lone letters that
    line-based OCR skips. A panel label is a capital A-H, larger than the
    axis text around it, toward the top left.

    Parameters
    ----------
    crop : PIL.Image.Image
        The circled part of the page.

    Returns
    -------
    str
        The letter, or empty.
    """
    with tempfile.NamedTemporaryFile(suffix=".png") as f:
        crop.save(f.name)
        try:
            r = subprocess.run(["tesseract", f.name, "stdout", "--psm", "11", "tsv"], capture_output=True,
                               text=True, timeout=60)
        except (OSError, subprocess.TimeoutExpired):
            return ""
    rows = [l.split("\t") for l in r.stdout.splitlines()[1:]]
    words = [dict(t=c[11].strip(), x=int(c[6]), y=int(c[7]), h=int(c[9]), conf=float(c[10]))
             for c in rows if len(c) >= 12 and c[11].strip() and float(c[10]) > 30]
    if not words:
        return ""
    tall = sorted(w["h"] for w in words)[len(words) // 2]
    labels = [w for w in words if re.fullmatch(r"[A-H]", w["t"]) and w["conf"] >= 50 and w["h"] >= 1.3 * tall
              and w["x"] < 0.4 * crop.width and w["y"] < 0.5 * crop.height]
    return min(labels, key=lambda w: w["x"] + w["y"])["t"] if labels else ""


def where_in(box: list[float], whole: list[float]) -> str:
    """Say where a part sits inside a whole: "top left", "bottom" …

    Parameters
    ----------
    box : list of float
        The part.
    whole : list of float
        The whole.

    Returns
    -------
    str
        A position in words.
    """
    cx, cy = centre(box)
    fx = (cx - whole[0]) / max(1e-6, whole[2] - whole[0])
    fy = (cy - whole[1]) / max(1e-6, whole[3] - whole[1])
    v = "top" if fy < 0.4 else "bottom" if fy > 0.6 else ""
    h = "left" if fx < 0.4 else "right" if fx > 0.6 else ""
    return " ".join(x for x in (v, h) if x) or "middle"


# ---------------------------------------------------------------- writing turned sideways

SIDEWAYS_GAP = 0.03   # pieces of sideways writing closer than this (page widths) are one note


def direction(group: list[Stroke], aspect: float) -> str:
    """Tell which way a piece of writing runs, from the order its strokes were drawn.

    Writing moves on letter by letter: across the page for ordinary lines, up
    or down it for writing turned sideways (along a margin). Single letters
    wobble, dots and crossings go back, so only the overall drift counts, and
    jumps to the next line are left out.

    Parameters
    ----------
    group : list of Stroke
        One piece of writing.
    aspect : float
        The page's height over its width (page fractions to the same unit).

    Returns
    -------
    str
        ``"up"`` (read bottom to top), ``"down"`` (top to bottom), or ``""``
        for ordinary writing or too little to tell.
    """
    c = [centre(s.box) for s in sorted(group, key=lambda s: s.t)]
    sx = sy = 0.0
    for (x0, y0), (x1, y1) in itertools.pairwise(c):
        dx, dy = x1 - x0, (y1 - y0) * aspect
        if math.hypot(dx, dy) <= 0.03:      # the next letter, not the next line
            sx, sy = sx + dx, sy + dy
    if abs(sy) >= 0.03 and abs(sy) > 2 * abs(sx):
        return "up" if sy < 0 else "down"
    return ""


def join_sideways(groups: list[list[Stroke]], aspect: float) -> list[list[Stroke]]:
    """Join the pieces of a sideways note that pauses split apart.

    Writing sideways is slow: the pauses between its words are longer than
    the 3 s that separate notes (``marks``). Pieces that run the same way, or
    are too short to tell, and lie within ``SIDEWAYS_GAP`` of each other are one
    note when at least one of them is sideways. Ordinary writing is left as it is.

    Parameters
    ----------
    groups : list of list of Stroke
        The page's pieces of writing.
    aspect : float
        The page's height over its width.

    Returns
    -------
    list of list of Stroke
        The pieces, sideways notes joined.
    """
    def far(a: list[Stroke], b: list[Stroke]) -> float:
        p, q = box_of(a), box_of(b)
        return gap([p[0], p[1] * aspect, p[2], p[3] * aspect], [q[0], q[1] * aspect, q[2], q[3] * aspect])

    groups = [list(g) for g in groups]
    joined = True
    while joined:
        joined = False
        ways = [direction(g, aspect) for g in groups]
        for i in range(len(groups)):
            for j in range(i + 1, len(groups)):
                a, b = ways[i], ways[j]
                if (a or b) and (not a or not b or a == b) and far(groups[i], groups[j]) < SIDEWAYS_GAP:
                    # a piece of ordinary writing stays apart: "too short to tell" means few strokes
                    if (not a and len(groups[i]) >= 6) or (not b and len(groups[j]) >= 6):
                        continue
                    groups[i] = sorted(groups[i] + groups[j], key=lambda s: s.t)
                    del groups[j]
                    joined = True
                    break
            if joined:
                break
    return groups


def lines_in_order(group: list[Stroke]) -> list[list[Stroke]]:
    """Split upright writing into lines in the order it was written.

    A new line starts where the pen goes back left and down, so lines that
    slope (as sideways writing in a margin does) stay whole; a stroke added
    later to an earlier line (a dot, a crossing) joins the line it sits on.

    Parameters
    ----------
    group : list of Stroke
        The writing, upright (``upright``).

    Returns
    -------
    list of list of Stroke
        Its lines, top to bottom.
    """
    tall = sorted(s.box[3] - s.box[1] for s in group)
    h = max(0.012, tall[len(tall) // 2])
    lines: list[list[Stroke]] = []
    for s in sorted(group, key=lambda s: s.t):
        cx, cy = centre(s.box)
        if lines:
            cur = lines[-1]
            right = max(x.box[2] for x in cur)
            mid = sum(centre(x.box)[1] for x in cur) / len(cur)
            if not (cx < right - 6 * h and cy > mid + 0.5 * h):
                # the same line, unless it sits clearly on an earlier one
                near = min(lines, key=lambda l: abs(cy - sum(centre(x.box)[1] for x in l) / len(l)))
                (near if abs(cy - mid) > 1.5 * h else cur).append(s)
                continue
        lines.append([s])
    return sorted(lines, key=lambda l: sum(centre(x.box)[1] for x in l) / len(l))


def upright(group: list[Stroke], way: str, aspect: float) -> list[Stroke]:
    """Turn sideways writing upright, so it is read along its own lines.

    Parameters
    ----------
    group : list of Stroke
        The writing.
    way : str
        ``"up"`` or ``"down"``, from ``direction``.
    aspect : float
        The page's height over its width.

    Returns
    -------
    list of Stroke
        The same strokes turned a quarter (page widths on both axes): its lines
        run left to right and follow each other downwards.
    """
    out = []
    for s in group:
        flat: list[float] = []
        for x, y in s.pts:
            X, Y = x, y * aspect
            flat += [-Y, X, 0.0] if way == "up" else [Y, -X, 0.0]
        out.append(Stroke({"p": flat, "t": s.t * 1000.0, "w": s.w}))
    return out


def page_entries(n: int, strokes: list[Stroke], doc, layout: dict, readers: Readers, media: Path | None,
                 stem: str) -> list[dict]:
    """Read one page's writing and marks.

    Parameters
    ----------
    n : int
        The page, from 1.
    strokes : list of Stroke
        Its strokes.
    doc : pypdfium2.PdfDocument
        The PDF.
    layout : dict
        The source's layout.
    readers : Readers
        The models.
    media : Path or None
        Where to save the printed part of what was circled.
    stem : str
        The source's slug (names the saved pictures).

    Returns
    -------
    list of dict
        Entries: ``{"page", "y", "heading", "block", "items": [str], "image"}``.
    """
    from PIL import Image  # noqa: F401
    m = marks(strokes)
    blocks = blocks_of(layout, n)
    page = doc[n - 1]
    render = None
    entries: list[dict] = []

    def nearest_block(box: list[float]) -> dict | None:
        return min(blocks, key=lambda b: gap(b["box"], box), default=None)

    # Each piece of writing, read (writing turned sideways along a margin, turned upright first).
    w_pt, h_pt = page.get_size()
    aspect = h_pt / w_pt if w_pt else 1.0
    writings = []
    for g in join_sideways(m["writing"], aspect):
        if sum(s.length for s in g) < 0.012:
            continue                                   # a dot or a speck, not writing
        way = direction(g, aspect)
        lines = lines_in_order(upright(g, way, aspect)) if way else writing_lines(g)
        read = read_lines(readers, [draw(l) for l in lines])
        writings.append(dict(box=box_of(g), read=read, linked=None))

    # Circles: what they enclose.
    circled = []
    for c in m["circles"]:
        inside = [b for b in blocks if pdflayout.overlap(b["box"], c.box) > 0.25 * pdflayout.area(b["box"])
                  or pdflayout.overlap(b["box"], c.box) > 0.3 * pdflayout.area(c.box)]
        target = max(inside, key=lambda b: pdflayout.overlap(b["box"], c.box), default=nearest_block(c.box))
        what, image = "", ""
        if target and target["kind"] in ("figure", "table"):
            name = describe(target, blocks)
            whole = pdflayout.overlap(target["box"], c.box) > 0.7 * pdflayout.area(target["box"])
            if render is None:
                render = page.render(scale=pdflayout.DPI / 72).to_pil().convert("RGB")
            W, H = render.size
            box = [max(0, c.box[0]), max(0, c.box[1]), min(1, c.box[2]), min(1, c.box[3])]
            crop = render.crop((int(box[0] * W), int(box[1] * H), int(box[2] * W), int(box[3] * H)))
            letter = "" if whole else panel_letter(crop)
            what = name if whole else f"{name}, panel {letter}" if letter else f"{name}, {where_in(c.box, target['box'])}"
            if media is not None:
                media.mkdir(parents=True, exist_ok=True)
                f = media / f"{stem}-p{n}-{len(circled) + 1}.png"
                crop.save(f)
                image = f.name
        elif target and target["kind"] == "equation":
            what = describe(target, blocks) + (f": ${target['latex']}$" if target.get("latex") else "")
        elif target:
            quoted = text_inside(page, blocks, c.box)
            what = f"“{quoted}”" if quoted else describe(target, blocks)
        circled.append(dict(stroke=c, target=target, what=what, image=image, linked=[]))

    # Arrows: link what is at their two ends.
    def thing_at(p: tuple[float, float]):
        near = [(point_box_gap(p, w["box"]), "writing", w) for w in writings]
        near += [(min(math.dist(p, q) for q in c["stroke"].pts), "circle", c) for c in circled]
        near = [x for x in near if x[0] < 0.04]
        if near:
            return min(near, key=lambda x: x[0])[1:]
        b = min(blocks, key=lambda b: point_box_gap(p, b["box"]), default=None)
        return ("block", b) if b is not None and point_box_gap(p, b["box"]) < 0.04 else (None, None)

    for a in m["arrows"]:
        ends = [thing_at(a["tail"]), thing_at(a["head"])]
        kinds = [e[0] for e in ends]
        if "writing" in kinds:
            w = ends[kinds.index("writing")][1]
            other = ends[1 - kinds.index("writing")]
            if other[0] == "circle":
                other[1]["linked"].append(w)
                w["linked"] = other[1]
            elif other[0] == "block":
                w["linked"] = dict(target=other[1], what=describe(other[1], blocks), image="")

    # Underlines: the printed text just above.
    for l in m["lines"]:
        flat = (l.box[3] - l.box[1]) < 0.25 * (l.box[2] - l.box[0])
        if not flat:
            continue
        above = [l.box[0], l.box[1] - 0.02, l.box[2], l.box[1]]
        quoted = text_inside(page, blocks, above)
        if quoted:
            b = nearest_block(above)
            entries.append(dict(page=n, y=l.box[1], heading=describe(b, blocks) if b else "", block=b["k"] if b else 0,
                                items=[f"underlined: “{quoted}”"], image="",
                                kind="underline", box=l.box, read=[("text", quoted)]))

    for c in circled:
        b = c["target"]
        notes = [said(w["read"]) for w in c["linked"]]
        items = [f"circled{' · ' + c['what'] if c['what'] else ''}"] + [f"note on it: {x}" for x in notes]
        entries.append(dict(page=n, y=c["stroke"].box[1], heading=c["what"] or (describe(b, blocks) if b else ""),
                            block=b["k"] if b else 0, items=items, image=c["image"],
                            kind="circle", box=c["stroke"].box, what=c["what"],
                            read=[r for w in c["linked"] for r in w["read"]]))
    for w in writings:
        if not w["read"] or (w["linked"] and "stroke" in w["linked"]):
            continue                                   # empty, or already under its circle
        if w["linked"]:
            b = w["linked"]["target"]
            items = [f"{said(w['read'])} → {w['linked']['what']}"]
        else:
            b = nearest_block(w["box"])
            items = [said(w["read"]) + ("  (in the margin)" if w["box"][0] > 0.9 or w["box"][2] < 0.1 else "")]
        entries.append(dict(page=n, y=w["box"][1], heading=describe(b, blocks) if b else "", block=b["k"] if b else 0,
                            items=items, image="", kind="writing", box=w["box"], read=w["read"],
                            what=w["linked"]["what"] if w["linked"] else ""))
    for s in m["other"]:
        b = nearest_block(s.box)
        entries.append(dict(page=n, y=s.box[1], heading=describe(b, blocks) if b else "", block=b["k"] if b else 0,
                            items=["a mark (not read)"], image="", kind="mark", box=s.box, read=[]))
    page.close()
    return entries


# ---------------------------------------------------------------- pen pages

def pen_entries(data: dict, ink: Path, readers: Readers) -> tuple[list[dict], list[str]]:
    """Read the pen notes and answers attached to passages, and the Before page.

    Parameters
    ----------
    data : dict
        The source's data (``<slug>.json``, the Boox's).
    ink : Path
        The source's ink folder in the backup.
    readers : Readers
        The models.

    Returns
    -------
    tuple
        Entries as in ``page_entries``, and the Before page's lines.
    """
    from PIL import Image
    entries = []
    for it in data.get("items", []):
        if it.get("origin") == "before":
            continue                                   # the Before page's questions: under "Before reading"
        for part, label in (("body", "note" if it.get("kind") == "note" else "question"), ("answer", "answer")):
            o = it.get(part)
            path = o.get("ink", "") if isinstance(o, dict) else ""
            if not path or (isinstance(o, dict) and o.get("text")):
                continue                               # typed or already read on the Boox
            f = ink / Path(path).name
            if not f.exists():
                continue
            read = read_lines(readers, image_lines(Image.open(f)))
            if not read:
                continue
            n = int(it.get("page", 0)) + 1
            passage = (it.get("passage") or "").strip()
            rect = it.get("rect") or [0, 0, 0, 0]
            text = said(read)
            entries.append(dict(page=n, y=rect[1], heading=f"{label} on “{' '.join(passage.split()[:8])}…”" if passage
                                else label, block=0, items=[f"{label}: {text}"], image="", rect=rect,
                                kind=label, box=rect, read=read, item=it.get("id", ""), part=part, picture=str(f)))
    before = []
    latest: dict[str, Path] = {}
    # Only the pictures the data still points at: a part kept as text on the Boox has none, and
    # writing the page again leaves the older pictures in the backup. Without data, the newest.
    parts = (data.get("before") or {}).get("parts") or {}
    named = {Path((c or {}).get("ink") or "").name for c in parts.values() if isinstance(c, dict)}
    named |= {Path((it.get("body") or {}).get("ink") or "").name for it in data.get("items", [])
              if it.get("origin") == "before"}
    named.discard("")
    for f in sorted(ink.glob("before-*.png")):          # before-<part>-<time>.png: the newest of each part counts
        if parts and f.name not in named:
            continue
        latest[f.stem.split("-")[1]] = f
    names = {"kind": "What kind of text", "gist": "What it is about", "order": "How it is ordered",
             "q1": "Question 1", "q2": "Question 2", "q3": "Question 3"}
    # A question the Boox's recognizer already read keeps its text.
    typed = {Path((it.get("body") or {}).get("ink", "")).name: (it.get("body") or {}).get("text", "")
             for it in data.get("items", []) if it.get("origin") == "before"}
    data_before = []
    for part in sorted(latest, key=lambda p: list(names).index(p) if p in names else 99):
        f = latest[part]
        by_boox = bool(typed.get(f.name))
        read = [("text", typed[f.name])] if by_boox else read_lines(readers, image_lines(Image.open(f)))
        if read:
            before.append(f"{names.get(part, part)}: " + said(read))
            data_before.append(dict(part=part, label=names.get(part, part), read=read, picture=str(f),
                                    by="boox" if by_boox else "laptop"))
    return entries, before, data_before


# ---------------------------------------------------------------- the sheet

def sheet(title: str, slug: str, community: str, source: str, signature: str, before: list[str],
          entries: list[dict], layout: dict, media_rel: str) -> str:
    """Write the ink sheet (Norg), in the Boox sheet's format.

    Parameters
    ----------
    title, slug, community, source : str
        The source.
    signature : str
        What the ink was when it was read (to know when to read it again).
    before : list of str
        The Before page's lines.
    entries : list of dict
        Everything read, any order.
    layout : dict
        The source's layout (to link blocks to rects of pen notes).
    media_rel : str
        The pictures' folder, relative to the sheet.

    Returns
    -------
    str
        The sheet.
    """
    today = dt.date.today().isoformat()
    out = ["@document.meta", f"title: {title} (your ink)", "type: reading-notes", "author: me",
           f"community: {community}", f"source: {source}", f"sheet: {community}/boox/{slug}.norg",
           "written-on: laptop (notes-ocr, from the Boox's ink backup)", f"ink: {signature}",
           f"created: {today}", f"updated: {today}", "@end", "",
           "Read on the laptop from your handwriting on the Boox: words with TrOCR, maths with TexTeller,",
           "and what you circled, underlined or pointed at on the page. What it read can be wrong, so",
           "every entry says where the ink is. Made again whenever the ink changes: edits here are lost.", ""]
    if before:
        out += ["* Before reading"] + [f"  - {b}" for b in before] + [""]
    for e in entries:
        if not e["block"] and e.get("rect"):    # a pen note: the block its passage is in
            r = e["rect"]
            hit = [b for b in blocks_of(layout, e["page"]) if pdflayout.overlap(b["box"], r) > 0]
            e["block"] = max(hit, key=lambda b: pdflayout.overlap(b["box"], r))["k"] if hit else 0
    # In reading order: page, then block (two columns read left first), then height.
    for e in sorted(entries, key=lambda e: (e["page"], e["block"] or 999, e["y"])):
        block = e["block"]
        out.append(f"* p. {e['page']}" + (f" · {e['heading']}" if e["heading"] else ""))
        if e["image"]:
            out.append(f"  .image {media_rel}/{e['image']}")
        out += [f"  - {i}" for i in e["items"]]
        out.append(f"  -- p. {e['page']}" + (f" · block {block}" if block else ""))
        out.append("")
    return "\n".join(out).rstrip() + "\n"


def signature_of(ink: Path) -> str:
    """Sum up an ink folder: its files and when they changed.

    Parameters
    ----------
    ink : Path
        The folder.

    Returns
    -------
    str
        A short hash; it changes when any file is added, removed or rewritten.
    """
    import hashlib
    h = hashlib.sha256(f"v{VERSION}".encode())
    for f in sorted(ink.glob("*")):
        if f.is_file():
            h.update(f"{f.name}:{f.stat().st_size}:{int(f.stat().st_mtime)}".encode())
    return h.hexdigest()[:16]


def read_source(pdf: Path, ink: Path, out: Path, media: Path | None) -> int:
    """Read all the ink of one source and write its ink sheet.

    Parameters
    ----------
    pdf : Path
        The shelf copy (``<project>/boox/<slug>.pdf``); its data, sheet and
        layout are next to it.
    ink : Path
        Its folder in the ink backup.
    out : Path
        The ink sheet to write.
    media : Path or None
        Where pictures of circled parts go.

    Returns
    -------
    int
        How many entries were written.
    """
    import pypdfium2 as pdfium
    slug, community = pdf.stem, pdf.parent.parent.name
    data_f, layout_f = pdf.with_suffix(".json"), pdf.with_suffix(".layout.json")
    data = json.loads(data_f.read_text()) if data_f.exists() else {}
    layout = json.loads(layout_f.read_text()) if layout_f.exists() else {}
    readers = Readers()
    doc = pdfium.PdfDocument(str(pdf))
    entries: list[dict] = []
    for f in sorted(ink.glob("p*.json"), key=lambda f: int(re.sub(r"\D", "", f.stem) or 0)):
        try:
            o = json.loads(f.read_text())
        except ValueError:
            continue
        n = int(o.get("page") or re.sub(r"\D", "", f.stem) or 0)
        strokes = [Stroke(s) for s in o.get("strokes", []) if len(s.get("p", [])) >= 3]
        if strokes and 1 <= n <= len(doc):
            log(f"  p. {n}: {len(strokes)} strokes")
            entries += page_entries(n, strokes, doc, layout, readers, media, slug)
    pens, before, data_before = pen_entries(data, ink, readers)
    entries += pens
    doc.close()
    rel = os.path.relpath(media, out.parent) if media else ""
    pdflayout.write_atomic_text(out, sheet(data.get("title") or slug, slug, community, data.get("original", ""),
                                           signature_of(ink), before, entries, layout, rel))
    # The same, for programs (folio): positions, the Boox item each reading belongs to, the ink's picture.
    def plain(read):
        return [dict(kind=k, text=c.removesuffix(" (unsure)"), unsure=c.endswith(" (unsure)")) for k, c in read]
    pdflayout.write_atomic_text(out.with_suffix("").with_suffix(".ink.json"), json.dumps(dict(
        version=VERSION, slug=slug, ink=signature_of(ink),
        before=[dict(b, read=plain(b["read"])) for b in data_before],
        entries=[dict(kind=e.get("kind", ""), page=e["page"], block=e["block"], heading=e["heading"],
                      box=[round(v, 4) for v in e.get("box", [])], read=plain(e.get("read", [])),
                      what=e.get("what", ""), item=e.get("item", ""), part=e.get("part", ""),
                      picture=e.get("picture", ""), crop=str(media / e["image"]) if media and e.get("image") else "")
                 for e in entries]), ensure_ascii=False))
    return len(entries)


def main() -> None:
    """Parse the command line and read the source's ink."""
    pdflayout.offline()
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("pdf")
    ap.add_argument("ink")
    ap.add_argument("out")
    ap.add_argument("--media")
    a = ap.parse_args()
    import torch
    torch.set_num_threads(int(os.environ.get("NOTES_OCR_THREADS") or 4))
    n = read_source(Path(a.pdf), Path(a.ink), Path(a.out), Path(a.media) if a.media else None)
    log(f"  {n} entries → {a.out}")


if __name__ == "__main__":
    main()
