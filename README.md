# projnotes

Project-based notes in [Neorg](https://github.com/nvim-neorg/neorg) `.norg`,
tied to the PDFs you read, with one search over everything you write (norg,
Quarto, LaTeX and Markdown guides). Built for [Omarchy](https://omarchy.org)
(Hyprland), but the CLI works anywhere.

- **One note per PDF.** A project is any folder with a `.projnotes` marker; the
  PDF `sources/X.pdf` gets its notes at `notes/sources/X.norg`. Quotes sent
  from the PDF viewer land there with their page, and `gp` on a quote jumps back
  to that page. PDFs outside every project get *reading notes* in
  `~/notes/reading/`, which `project adopt` later moves into the project.
- **Capture from anywhere.** A hotkey opens a floating Neovim on a fresh inbox
  note, optionally quoting the selected text and the window it came from.
- **One search.** `notes-index` keeps a structure + metadata index (files,
  headings, labels, tags) over `.norg`, `.qmd`, `.tex` and guide `.md` files.
  It re-reads only changed files on every query: no daemon, never stale.
  Filter with `#tag`, `@area`, `+type`, `.ext`.
- **Communities.** One community per course, project, topic or area:
  `~/notes/<community>/index.norg`, with `type: community`, `status:` (active, dormant,
  archived) and `path:` (the folder the work lives in) in its meta block. Files
  under that folder and under `~/notes/<community>/` belong to the community. Each community has
  *In my words*, *Open questions*, *Next*, *Readings*, *Log* and *Links*.
  `notes-communities` writes `~/notes/index.norg` from them: what each community needs, and
  what waits to be filed. Status is one meta line; folders are never moved.
- **Filing.** Everything that arrives goes through `notes-file`, one item at a
  time: PDFs in `~/Downloads`, inbox notes, captures from the Boox in
  `~/notes/inbox/phone`. You pick the community, the kind and at least one tag (the
  tags found in the PDF are offered), and it is moved into place:
  `<path>/sources/<kind>/`, or `~/notes/<community>/` for notes. Papers can get a
  reading card. A new PDF in Downloads opens the window by itself (not during a
  study-pomodoro focus block), `pdf-open` files a Downloads PDF before showing
  it, and a 19:00 round opens the window if anything waits.
- **The Boox.** Syncthing carries the PDFs you put on its shelf to an Onyx
  Boox and brings back, as text, what you write on them, into each project's
  `boox/` folder; your handwriting stays on the Boox. Its captures become
  inbox notes. No LLM is involved.
- **Tags organize everything.** A file is a node; its tags are the stimuli that
  activate it. The corpus is every knowledge file in `~/Master`, `~/Work`,
  `~/code` and `~/notes` (notes, Quarto, LaTeX, notebooks, code, reading PDFs),
  chosen by each repo's `.gitignore` (`lib/corpus.py`), minus the folders
  listed in `~/notes/_tags/exclude.txt` (the dotfiles, the desktop setup and
  the tools around it are listed there). Tags are edges in
  `~/notes/_tags/tags.tsv` with who set them: `me`, `claude` (the first pass,
  from the vocabulary) or `machine` (keywords written in a PDF). Your tags win;
  a file's own `categories:` count as yours. `~/notes/_tags/vocabulary.tsv`
  names the shared tags, marks the methods (`kind: method`) and lists the
  synonyms merged into each; any other tag is a free tag. The community
  (folder) a file lives in is metadata, never a tag.
- **Journal layer.** Each journal day has its own tag list (`categories:`),
  kept apart from the files: days are a second, time-stamped layer.
- **Map and export.** `notes-map` draws it all in `~/notes/_map/map.html` (the
  exam-session look), one self-contained file that works offline.
  "folders" off leaves only files and the tags that
  activate them. `notes-tag export` writes the network for analysis (CSV and
  GraphML: files and days on one side, tags on the other).

## Install

Requirements: Python 3.11+, Neovim with [lazy.nvim](https://github.com/folke/lazy.nvim),
Neorg and [snacks.nvim](https://github.com/folke/snacks.nvim) (LazyVim has it).
Optional: [papis](https://github.com/papis/papis) for PDF titles/authors, a PDF
viewer that can run a command on a selection ([bookokrat](https://github.com/bugzmanov/bookokrat)
or sioyek).

```bash
git clone https://github.com/PhyAMR/projnotes ~/code/projnotes
~/code/projnotes/install.sh
```

`install.sh` links `bin/*` into `~/.local/bin`, writes `~/.config/projnotes/config`
from `config.example` if you have none, makes `pdf-open` the PDF handler and
creates the notes and project folders. Then add the Neovim plugin:

```lua
-- lua/plugins/projnotes.lua
return {
  { "PhyAMR/projnotes", dev = true, lazy = false,
    config = function() require("projnotes").setup() end },
  { "folke/which-key.nvim", optional = true,
    opts = { spec = { { "<leader>P", group = "projects/notes" } } } },
}
```

With `dev = { path = "~/code", patterns = { "PhyAMR" }, fallback = true }` in
lazy's `setup`, the local checkout is used when present and GitHub otherwise.

## Sync with the Boox

The Boox is the only device. Syncthing shares `~/notes` with it, but the
laptop's ignore list (`~/notes/.stignore`, written by `notes-phone ignores`)
lets through only what the Boox needs, and keeps its handwriting off the laptop:

| What | Written by | On the Boox | On the laptop |
|---|---|---|---|
| `<project>/boox/<slug>.pdf` (the shelf copies) | laptop | yes | yes (not in git) |
| `<project>/boox/<slug>.layout.json` (each PDF's text and equations, `notes-ocr`) | laptop | yes | yes (not in git) |
| `<project>/boox/<slug>.ink.norg` (your handwriting, read by `notes-ocr`) | laptop | no | yes |
| `<project>/boox/<slug>.ink.json` (the same readings, for programs: folio, and the Boox's *Keep as text*) | laptop | yes | yes |
| `<project>/boox/<slug>.norg`, `.json` (what you wrote, as text) | Boox | yes | yes |
| `_ink/` (pen strokes, pen pages) | Boox | yes | only as the backup below |
| `_boox/shelf.tsv` (the shelf list) | laptop | yes | yes |
| `_boox/review.tsv`, `state.json` | Boox | yes | yes |
| `inbox/phone/boox-*.md` (captures) | Boox | yes | yes, then filed |
| notes, home page, map, tags, everything else | laptop | no | yes |

Handwriting is backed up one way: `_ink/` on the Boox is a second Syncthing
folder, "boox-ink", send-only there and receive-only on the laptop, in
`~/.local/share/boox-ink`. That is outside `~/notes`: not searched, not on the
map, not in git, never sent back, and what the Boox deletes is kept there for
good (`.stversions`). Git stays on the laptop. `notes-ocr` reads it into text,
the ink sheets (see *Reading the PDFs*).

On the laptop, once:

```bash
sudo pacman -S syncthing
notes-phone setup    # start Syncthing, share ~/notes as "notes", show this laptop's ID as a QR code
notes-phone pair     # with the Boox at hand: accept it and share the folder with it
notes-phone ignores  # what the Boox gets (setup writes it too; run it again after an update)
notes-phone backup   # the handwriting backup; on the Boox accept "boox-ink" at notes/_ink, Send Only
notes-phone status   # connected?, % in sync, ignore list current?, sync conflicts, captures waiting
```

On the Boox: Syncthing, then add the laptop (scan the code from `setup`), run
`notes-phone pair` on the laptop, and accept the folder "notes". Files the Boox
deletes or overwrites are kept 30 days in `~/notes/.stversions`. The name
`notes-phone` is from when the device was going to be a phone.

What happens to a capture in `inbox/phone` (`notes-phone.path` watches it):

- **Text** (`.txt`, `.md`, `.norg`) becomes `~/notes/inbox/<time>.norg` once it
  has been left unchanged for 3 minutes; `boox-…` files get `via: boox`.
  Markdown headings, lists, tasks, links and bold become Norg. A `.norg`
  capture keeps its own meta block: one that names what it is about (`source:`
  the PDF, `page:`, `reading:` its card) keeps it, and the filing window offers
  that source's community first.
- **Free notes from the Boox** (its Write tab) are then filed by themselves
  when the place is clear: `notes-file --auto` searches your notes for what
  the note says, and files it when it has at least ten words, a passage of
  your notes is close in meaning, one project is well ahead of the others
  and the closest notes give it a tag. Errands ("buy milk, call the bank")
  and anything unclear stay in the inbox with the guesses ready. folio's
  Today lists what was filed this way, with *Keep* and *Back to the inbox*
  (`notes-file --undo PATH`).
- **Photos** you drop there yourself become a note that shows the photo, which
  moves to `inbox/media/` turned upright, at most 2400 px wide, with its EXIF
  data stripped. When OCR is confident (4 words or more, at 70 % or more), the
  note gets a *Machine transcription* section; below that bar it says no text
  was kept. `notes-phone ocr photo.jpg` shows what OCR reads without changing
  anything. OCR is [OCRia-nano-1](https://huggingface.co/llamaindex/OCRia-nano-1)
  (LlamaIndex, 8 M parameters, about 0.3 s a photo on the CPU, through
  [liteparse](https://github.com/run-llama/liteparse)), installed by
  `notes-phone ocr-setup` off PATH, since its `lit` command would clash with
  LLVM's; without it, or with `NOTES_OCR_ENGINE=tesseract`, Tesseract reads the
  photo (60 % bar; `NOTES_OCR_LANGS`, default `eng+ita+spa`). Pen pages from the
  Boox never arrive: the ignore list refuses `inbox/phone/*.png`.
- **PDFs and anything else** stay in `inbox/phone` for `notes-file`.

Then the filing window offers it like any inbox note.

**Sync conflicts:** when a file changes on both sides between two syncs,
Syncthing keeps the other version as `name.sync-conflict-….norg`.
`notes-phone status` and `index.norg` list these copies; they stay out of the
search, the tags and the map until you merge and delete them.

## Boox reader

`android/` is a reader and study app for an Onyx Boox (tested on a Max Lumi,
Android 10). The Boox gets only its PDFs from the laptop, and the app is their
reader: you mark and write on the page with the pen, and each note or question
keeps its page and passage, with no filing. Questions stay open until you answer
them, then come back for review on a schedule (your saved answer is the check).
The laptop's notes get the text of what you write; handwriting stays on the
Boox, with a one-way backup outside `~/notes`. No LLM, no network: files come and go through Syncthing.
Why each tool is there, and what it can't do, is in
[android/DESIGN.md](android/DESIGN.md).

**Put sources on the tablet.** The Boox gets only the PDFs on its shelf: a copy
in the project's `~/notes/<community>/boox/` (a btrfs reflink: no extra space,
and the original is never touched), listed in `~/notes/_boox/shelf.tsv`. What you
write on it comes back next to it as text:

```bash
notes-shelf add ~/Master/3sem/PMLS/books/may-1973.pdf   # its community is found from the path
notes-shelf list
notes-shelf sync                                        # refresh changed copies, follow moved originals
notes-shelf hide lcpb                                   # off the Boox's screens (a project or PDFs); nothing deleted
notes-shelf unhide lcpb                                 # back on the Boox
```

```text
~/notes/pmls/boox/may-1973.pdf    the copy (notes-shelf)
~/notes/pmls/boox/may-1973.layout.json   its layout: blocks, text, equations as LaTeX (notes-ocr)
~/notes/pmls/boox/may-1973.norg   the sheet: highlights, questions, typed notes, by page (the Boox)
~/notes/pmls/boox/may-1973.json   the same for the app (the Boox)
```

A source keeps its slug (the shelf file name) for good: the Boox files its notes
and questions under it, so a slug is never reused, even after `rm`. When you move
or rename an original, `sync` finds it by its content and points the entry and the
reading card at the new path; when it can't, the entry stays and the Boox keeps
the copy. Only `rm` takes a source off the shelf, and what you wrote on it stays.
A shelf in the old place (`~/notes/_shelf`, until 2026-12-07) moves on the first run.

**Build and install** (JDK 17, Android SDK platform 35; no Android Studio):

```bash
mise install java@temurin-17.0.21.1+2
export JAVA_HOME=$(mise where java@temurin-17.0.21.1+2)
echo "sdk.dir=$HOME/Android/Sdk" > ~/code/projnotes/android/local.properties
cd ~/code/projnotes/android && ./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The Android SDK goes to `~/Android/Sdk` with Google's command-line tools
(`sdkmanager "platform-tools" "platforms;android-35" "build-tools;35.0.0"`, which
asks you to accept its license). On the Boox, `adb` needs Developer options:
Settings → More settings → About tablet, tap the build number 7 times, then
turn on USB debugging and allow this laptop.

**Permissions.** The app asks for none. On first start it asks for the notes
folder through Android's folder picker (in the picker's ⋮ menu, "Show internal
storage" first): pick the folder Syncthing keeps as `notes`. The Boox has only
its shelf there. The app writes next to each PDF (never the PDF itself), in
`_ink/` (handwriting), `_boox/` (not `shelf.tsv`, which is the laptop's) and in
`inbox/phone/`, so no file ever has two writers:

```text
<project>/boox/<slug>.norg      a source's sheet: notes and questions by page (Norg, text only, searchable)
<project>/boox/<slug>.json      the same for the app, with where you are in the source
_ink/<project>/<slug>/          pen strokes, pen notes, passage pictures (Boox; backed up one way)
_boox/review.tsv                one line per review; the schedule is worked out from it
inbox/phone/boox-<time>.md      fleeting notes, as text, for the laptop's inbox
```

The notes folder ignores `_ink/`, so handwriting never enters `~/notes`; the sheet
says *(handwritten, on the Boox)* where a note, answer or Before/After part was written
by hand. `_ink/` is its own Syncthing folder, send-only on the Boox and received on the
laptop in `~/.local/share/boox-ink` (a backup, outside `~/notes`, not searched). The app has no notes reader: notes
are read and written on the laptop.

On the Boox the pen uses Onyx's pen SDK (fast ink in the panel's own mode),
falling back to plain Android drawing elsewhere. Volume keys turn pages.
As in NeoReader: hold a word (finger or pen) and drag to select, then Highlight, Question
or Note; tap a highlight to see the questions and notes written on it. The pen icon at
the top switches to writing on the page. Every pen surface has an eraser toggle.
Tap a reference ("Figure 4.4", "(3.12)", "Theorem 2", "[12]", "Levins (1970a)") and a
card shows what it points to without leaving the page, as in sioyek; it finds the target
by the text, so it works on PDFs without links. "Go to" jumps there with a way back.
`android/testdata/reference-test.tex` builds a test book for it (`latexmk -pdf`), with
what each tap should show.
Once `notes-ocr` on the laptop has read a PDF (`<slug>.layout.json` next to it), scans
can be selected like text pages (from their OCR lines), holding a displayed equation
selects it whole (shown as its picture; its LaTeX goes to the sheet), and the sheet
gives each marked passage a heading and a `-- p. N · block K` (or `eq. (n)`) link.
Questions and fleeting notes (the Write tab) written with the pen are read by the
Boox's own handwriting recognizer (the keyboard's, in Onyx's `ksync` app) when you
press Read, without opening the keyboard: a "Reads as" line shows the text, which you
can correct, and only the text is kept or sent. Nothing on the page moves while you
write. Notes and answers stay handwriting, on
the Boox. The look follows the
Exam Session page in black and white, with its fonts bundled (EB Garamond and IBM Plex
Mono, SIL Open Font License, in `android/app/src/main/assets/`).

## The Boox, from the laptop

The Boox app writes its notes next to each shelved PDF (`<project>/boox/`),
`_boox/review.tsv` and `inbox/phone`; nothing on the laptop writes those files.
The laptop reads them:

```bash
notes-boox                  # sources being read: page, open questions, Before/After, reviews due
notes-boox questions pmls   # open questions of a community (or of one source, by its slug)
notes-boox questions --all  # every question, its state and its next review
notes-boox check            # what doesn't match: shelf entries, handwriting on the laptop, conflicts
notes-boox ask SLUG "Why…?" --page 12              # a question, for the Boox to take in (or --highlight ID)
notes-boox ask SLUG "P24 · Step 3 · …" --note      # a note on the page instead (a to-do): never reviewed
notes-boox answer SLUG ID "In my words…"           # an answer, into the source's reading card
notes-boox note SLUG "…" --title T --tags a,b --page 12 --quote "…"   # a note of your own from it
```

What you write about a source on the laptop goes in laptop files: an answer
under `* My answers` in its reading card (made from the template when there is
none), a note in its project with the quote, the page and a link back. Folio's
Reading page writes all three. Questions and answers also go in
`_boox/laptop.json` (laptop-written, like `shelf.tsv`), which the Boox app
takes into its own data: a question joins its others, an answer marks it
answered and starts its reviews, and a passage sent with questions becomes a
highlight there with those questions on it. Each is taken in once (the app keeps a record
in the source's data), so a question deleted on the Boox stays deleted and an
answer changed there isn't overwritten; a new answer from the laptop is.

- **The home page** (`index.norg`) gets an *On the Boox* section (reviews due,
  open questions, the sources being read, each linking its sheet), and each
  community line counts the questions still open on the Boox. A reading card
  without a synthesis links the Boox's After page when you wrote one there: the
  claim, method and what you don't get are the synthesis's first draft.
- **Search, the map and the tags** see the sheets as notes of their project
  (`<project>/boox/*.norg`, type `reading-notes`).
- **Reviews** follow the app's schedule, worked out from `_boox/review.tsv`
  the same way (1, 3, 7, 16, 35, 75 days; known after three days recalled in a
  row), so both sides agree on what is due.
- **Handwriting stays on the Boox; its text comes to the laptop.** Questions
  are the text the Boox's recognizer read, which you correct before saving.
  Handwritten notes, answers, the Before page and what you write on the page
  stay on the Boox (the sheet marks where); the laptop reads them from the
  one-way ink backup into `<project>/boox/<slug>.ink.norg` (see *Reading the
  PDFs*). `notes-boox check` reports any ink inside `~/notes`.

## Folio (the desktop app)

[`desktop/`](desktop/README.md) is a desktop app over all of this, in one
window: Today (carry on reading, reviews, what waits, every question), Reading
(a source's PDF with your highlights and ink, beside everything written on it:
typed in plain text, read from your handwriting in italic, questions in bold),
Search as you type, and a calm Map of the projects and the tags they share. It asks the commands below for their data
(`notes-search`, `notes-map --app-json`, `notes-file --json`, `notes-boox --json`)
and opens notes with `notes-open`, so the rules stay here. Install it with
`desktop/bin/install` (needs sudo, for pacman); it runs as `notes-folio`, as
`folio` is Omarchy's file manager.

## Search (notes-search)

One search for everything: your notes in `~/notes` (Boox sheets included), the
course notes and books in `~/Master`, `~/Work` and `~/code`, and the reading
PDFs page by page, about 60,000 passages. It finds by meaning as well as by
words, and forgives typos:

```bash
notes-search why are large ecosystems unstable    # May's book p. 250, Allesina's papers, the slides
notes-search --mine birth death master equation   # your chapters only: MTP p. 165, PMLS p. 27
notes-search teleportaion protocl                 # searched for: teleportation protocol
notes-search --in infinf --pdf conditional entropy
notes-search --path BOOK.pdf --hits 4 why are large ecosystems unstable   # the book's best passages
notes-search --exclude BOOK.pdf why are large ecosystems unstable         # everything but the book
notes-search status                               # what is indexed, and what to render again
notes-search setup                                # once: ~150 MB in ~/.local/share/notes-search
```

**Yours, and what you read.** Most of what is indexed (about 80% of the
passages) is material: books, slides and papers in `sources/`, `books/`,
`papers/`. Every file says whose words it holds, from its folder: *yours*
(your chapters, projects, code and `~/notes`), *material*, or *transcript*
(`lectures/`, `transcripts/`). `--mine` (folio: `+mine`) keeps to your
writing, `--material` to the rest, and folio's Elsewhere shows what you wrote
first. The results say which is which.

**Your notes are the PDFs you read.** A chapter or report is edited as `.qmd`
or `.tex` and read as the PDF made from it: the book's PDF in
`~/Master/Notes/docs/…` for a course's chapters, the PDF beside a report. Search
reads the source (clean text, its lines) and gives each passage the page of its
section in the PDF, from the PDF's outline; a result opens the PDF at that page,
and its source to edit (folio: `Ctrl+E`; Neovim's picker opens the source).
`notes-search status` lists the sources edited since their PDF was made, whose
pages may have moved.

The notes search (`Super+Alt+N`, or `<leader>Pn` in Neovim) opens on it: type,
and the passages come as you type, best files first. A text hit opens at its
line, a PDF hit in the viewer at its page. `<C-t>` switches to titles and
headings (notes-index, with its `#tag @area` filters), `<C-g>` to grep, `<C-s>`
back. A query that starts with a filter (`Super+Alt+H`'s `+guide `) opens in titles.

- **Words:** SQLite full-text search (BM25). Word forms and accents are folded
  and headings count double. A word your notes don't have also matches the
  closest words they do have, most common first.
- **Meaning:** [potion-retrieval-32M](https://huggingface.co/minishlab/potion-retrieval-32M)
  (model2vec, MIT), static word vectors distilled from a sentence model and
  tuned for retrieval. It is a lookup and a dot product, not a neural network
  running at query time, and nothing generates text.
- The two rankings are fused. A passage in two copies of the same text (a
  `notes` and a `notes-colored` folder) counts once.

On 23 paraphrased questions about your course chapters, the right chapter came
first 13 times and in the top five 20 times; words alone managed 11 and 17. A
transformer model (e5-small) did no better and indexed 4,000 times slower on
this laptop. Spanish and Italian questions rank lower than English ones.

Of a file and what is made from it (a `.qmd` and its `.tex`, a notebook and its
PDF, a PDF and its Markdown conversion) only the source is searched, and only
the source is on the map. Copies stay out too: the `.tex` Quarto keeps next to
a book (`keep-tex`), `old/`, `baseline/`, latexdiff's `diff/`, the chapters
lecture-review keeps in `before-review/`, a coloured copy of a book, a download
saved twice (`x (1).pdf`), an exercise beside its solutions, a bibliography
page with nothing on it, and of material with the same name (last year's
slides and this year's) the newest. Folders inside a project can be left out
in `_tags/exclude.txt` too (other students' homework in a course export).
Titles shared by several files get their project's name, and their folder when
that isn't enough: `ASPA · References`, `ML · code/README`. `notes-search-index.timer` updates the index every 20
minutes, reading only changed files again (the first run took 140 s). Queries go
to a small server (`notes-search.socket`) that systemd starts on the first one,
answers in about 0.1 s, and exits after 30 idle minutes.

## Reading the PDFs (notes-ocr)

Every PDF on the shelf is read once on the laptop, and what was read goes to
the Boox next to it as `<slug>.layout.json`. The app uses it to select on scans
(which have no text to select otherwise), to take a displayed equation as a
whole, with its LaTeX and its number, and to link a note or a question on the
sheet to its block (`-- p. 38 · block 4`, `-- p. 64 · eq. (3.12)`).

1. **Layout:** [DocLayout-YOLO](https://github.com/opendatalab/DocLayout-YOLO)
   (DocStructBench) finds each page's titles, text, displayed equations and
   their numbers, figures, tables and captions. Running heads, footers and page
   numbers are dropped. Blocks are numbered in reading order, and in two
   columns the left column comes first.
2. **Text:** from the PDF's own text layer where a page has one, word by word.
   Words inside an equation or a figure stay out of the text. A page without a
   text layer (a scan) is read by OCRia-nano-1, line by line, and its blocks
   keep the lines with their positions.
3. **Equations:** [TexTeller](https://github.com/OleehyO/TexTeller) writes the
   LaTeX of each displayed equation. On your INFINF notes, checked against
   their sources, it gets 30 equations to within 2.9% of the true notation,
   and 25 of them to within 5%.

```bash
notes-ocr setup                    # once: PyTorch (CPU) and the models, ~3 GB in ~/.local/share/notes-ocr
notes-ocr                          # what has been read, what is waiting
notes-ocr show may-1973 67         # what was read on a page: blocks, text, LaTeX
notes-ocr run may-1973 --pages 60-70   # try a few pages now (the layout isn't written)
```

It runs by itself: `notes-ocr.path` starts `notes-ocr.service` whenever the
shelf changes, and `notes-ocr.timer` 15 minutes after boot, so a run that was
stopped carries on from its last page. It uses only idle CPU and up to ~3 GB of
memory: about 4 s a page with a text layer and 20 s on a scan, more with many
equations; the May book (301 pages, 281 equations) took 19 minutes. While it runs, the network is blocked from
inside the process: the models are read from `~/.local/share/notes-ocr` only,
and the YOLO library's anonymous usage pings to Google Analytics, which are on
by default, never leave.

**Your handwriting.** The Boox keeps your ink and sends it one way to
`~/.local/share/boox-ink` (accept the folder "boox-ink" on the Boox). `notes-ocr`
reads it when it changes (`notes-ocr ink` does it now) and writes
`<project>/boox/<slug>.ink.norg` next to the Boox's sheet, in the same format:

```norg
* p. 4 · Fig. 2, panel A
  .image ../media/stochastic-models-…-p4-1.png
  - circled · Fig. 2, panel A
  - note on it: “This is important”
  -- p. 4 · block 1
```

- **Writing** (on the page, or on a pen page attached to a passage, and the
  Before page) is read line by line with [TrOCR](https://huggingface.co/microsoft/trocr-base-handwritten)
  (handwritten English, MIT). On your own notes it read 6 lines of 7 word for
  word, where OCRia got 86% of the words wrong. A line that looks like maths
  goes to TexTeller. Writing turned sideways along a margin is turned upright
  first: the order you drew the strokes in shows which way it runs, and its
  lines are split where the pen goes back to start a new one, so sloping lines
  stay whole.
- **Circles** are matched with what they enclose: a figure panel (its letter
  found by Tesseract), an equation (its LaTeX), lines of text (quoted). The
  printed part you circled is saved in `<project>/media/`, so the entry shows
  it; your ink isn't.
- **Arrows** link what is at their ends: "This is important" with the panel
  circled at the other end. **Underlines** quote the text above them.
- The ink sheet stays on the laptop (the Boox has the ink), is searched like
  your notes, and is made again when the ink changes: edit the Boox's sheet,
  not this one. Its readings also go to the Boox as `<slug>.ink.json`: on a
  source's sheet there, under a note, answer, question or Before part, *Keep as
  text* shows your writing beside the reading to correct, then puts the text in
  its place and deletes the picture (the backup's trash keeps it). A source takes about a minute (TrOCR is ~10 s a line).

**Limits.** Maths inside a sentence stays in the text as the text layer or the
OCR has it, often garbled. Table cells aren't read: a table is a region with
its caption. TexTeller is close but not exact (on your INFINF notes it reads the
curly *v* of that font as a fraktur 𝔳), so the Boox shows the picture of an
equation and the LaTeX goes on the sheet to check. The PDFs stay: OCR is not
exact, and the Boox reads the PDF.

## Configure

`~/.config/projnotes/config` (see [config.example](config.example)): where
notes and projects live, which folders the search covers (`index_roots`),
which folders hold Markdown guides, the papis library and the author name.
`~/.config/notes-index/ignore` takes globs (relative to `~`) to leave out.
`~/.config/pdf-viewer` names the viewer `pdf-open` uses (`bookokrat` or `sioyek`).

## Keys

Neovim (`setup()`): `<leader>Pp` pick project · `Pi` project index · `Ps` sources ·
`Pt` TODOs · `Pg` grep project · `Pn` search all notes · `PG` guides · `Pm`
promote inbox note · `Pr` reading notes · `Pa` adopt folder · `Pu` update index ·
`gp` (in a note) open the PDF at the quoted page.

Hyprland, for example in `~/.config/hypr/bindings.lua`:

```lua
o.bind("SUPER + N", "New inbox note", "projnotes-capture inbox")
o.bind("SUPER + ALT + SHIFT + N", "Inbox note from selection", "projnotes-capture inbox --selection")
o.bind("SUPER + ALT + N", "Search notes", "projnotes-search")
o.bind("SUPER + ALT + H", "Search guides", "projnotes-search '+guide '")
o.bind("SUPER + ALT + O", "Open note for focused PDF", "projnotes-capture open-active")
o.bind("SUPER + ALT + M", "Notes map", { launch = "notes-folio map" })   -- Folio on its Map page
-- and float the window:
o.window("org.phuniverse.projnotes", { float = true, center = true, size = { 1440, 900 } })
```

## Commands

```text
projnotes-capture quote <pdf> <page> <text>   append a quote to the PDF's note
projnotes-capture open  <pdf>                 open the PDF's note in nvim
projnotes-capture inbox [--selection]        new inbox note in the floating nvim
projnotes-capture open-active                note of the PDF in the focused viewer
projnotes-search [query]                     floating search window
notes-index query [--json] | stats | roots | links
notes-file [--window]                        file what waits (Downloads PDFs, inbox, Boox captures)
notes-file --one <path> [--then-open]        file one item (pdf-open uses this)
notes-file --count | --daily | --arrived     queue size; the 19:00 round; the watcher
notes-file --file <path> --community <slug> [--kind K] [--tags "a, b"] [--card] [--dest DIR | --append NOTE]
notes-file --suggest <path> | --auto | --undo <path> | --documents <path>   guesses, auto-filing, Documents
notes-communities [--list | --tags | --for <path>]  write ~/notes/index.norg; communities; tags; owner
notes-map [--open] [--no-scan]               build ~/notes/_map/map.html
notes-shelf add PDF… | rm | hide | unhide | list | sync   PDFs for the Boox, copied into <project>/boox/
pdf-keywords [file.pdf ...]                  keywords written in PDFs (cache, or these files)
notes-tag auto [--dry]                       first pass: tag files that have no tags of yours
notes-tag review [community]                 your pass: keep / edit each file's tags
notes-tag show <path> | set <path> "a, b"    one file's tags (set: yours)
notes-tag stats | export [dir]               coverage and degrees; the network as CSV/GraphML
notes-communities --adopt                    a community file for every corpus folder
notes-phone setup | pair [ID] | status       Syncthing for the Boox (see Sync with the Boox)
notes-phone ignores | backup                 what the Boox gets; the handwriting backup
notes-phone convert [--wait] | ocr <img>…    captures → inbox notes; try OCR on images
notes-phone ocr-setup                        install OCRia-nano-1 for photo OCR (else Tesseract)
notes-boox [questions [WHICH] | check]       what the Boox wrote: reading, questions, reviews
notes-boox ask | answer | note SLUG …         a question for the Boox, an answer in the card, a note of your own
notes-ocr [setup | all | run PDF | show SLUG [PAGE]]   read shelf PDFs: layout, text, equations
notes-search WORDS… [--in C] [--pdf|--notes] | setup | index | status   search by meaning and words
notes-open FILE [--line N | --page N]        a note in the projnotes Neovim, a PDF in the viewer
notes-folio [map | inbox | boox]             the desktop app, Folio (desktop/)
project new | adopt | delete | promote | validate | archive | dormant   (legacy)
journal-today                                today's journal (unsaved until you write it)
journal-draft [date]                         a day's entry as it starts (template + carried tasks)
pdf-open <pdf>                               open a PDF in the configured viewer
```

Neovim (the nvim config's `plugins/notes`): `:NoteNew community|note|reading`,
`<leader>nf` community of this file, `<leader>ni` index, `<leader>nm` map,
`<leader>nI` filing, `<leader>nN/nC/nR` new note / community / reading card,
`<leader>n#` (`:NoteTags`) add tags to this file's `categories:` (journal days too).
Hyprland: `Super+Alt+I` files, `Super+Alt+M` opens the map. Templates are in
`~/notes/_templates/` (defaults in `templates/notes/`); systemd units in
`share/systemd/` (`install.sh` installs and enables them).

Logs: `~/.local/state/projnotes/`. Index cache: `~/.cache/notes-index/index.json`
(delete it to rebuild).

## License

MIT, see [LICENSE](LICENSE). `share/notes-map/vendor/force-graph.min.js` is
[force-graph](https://github.com/vasturiano/force-graph) 1.52.0, MIT
([its license](share/notes-map/vendor/force-graph.LICENSE)). OCRia-nano-1,
which `notes-phone ocr-setup` downloads and this repository doesn't ship, has
its own license (OCRia-nano-1 Model License, based on Open RAIL-M): free for
personal and research use; liteparse is Apache-2.0. `notes-ocr setup` downloads
DocLayout-YOLO (code AGPL-3.0, weights Apache-2.0) and TexTeller (Apache-2.0);
this repository ships neither. `notes-search setup` downloads potion-retrieval-32M (MIT).
