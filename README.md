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
  time: PDFs in `~/Downloads`, inbox notes, phone captures in
  `~/notes/inbox/phone`. You pick the community, the kind and at least one tag (the
  tags found in the PDF are offered), and it is moved into place:
  `<path>/sources/<kind>/`, or `~/notes/<community>/` for notes. Papers can get a
  reading card. A new PDF in Downloads opens the window by itself (not during a
  study-pomodoro focus block), `pdf-open` files a Downloads PDF before showing
  it, and a 19:00 round opens the window if anything waits.
- **Phone.** Syncthing carries `~/notes` to an Android phone to read, and
  brings back what you write or photograph in `inbox/phone`. Text becomes an
  inbox note; a photo becomes a note with the photo and, when OCR is sure of
  it, its text marked as a machine transcription. OCR is OCRia-nano-1, a small
  model that runs on the CPU (Tesseract without it). No LLM is involved.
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
  exam-session look), one self-contained file that also works offline on the
  phone. "folders" off leaves only files and the tags that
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

## Phone (Android)

The phone gets all of `~/notes` except the git history: read anything there,
and write captures into `inbox/phone`. Git stays on the laptop.

On the laptop, once:

```bash
sudo pacman -S syncthing
notes-phone ocr-setup  # OCRia-nano-1 for photos, in ~/.local/share/notes-ocr (~95 MB)
notes-phone setup    # start Syncthing, share ~/notes as "notes", show this laptop's ID as a QR code
notes-phone pair     # with the phone in hand: accept it and share the folder with it
notes-phone status   # connected?, % in sync, sync conflicts, captures waiting
```

`setup` writes `~/notes/.stignore` (`.git` and `_map/network` stay on the
laptop) and keeps whatever the phone deletes or overwrites for 30 days in
`~/notes/.stversions`.

On the phone, once:

1. **Syncthing**, one of:
   - the official binary in [Termux](https://termux.dev) (`pkg install syncthing`,
     with Termux:Boot to start it at boot): no third-party app;
   - the Syncthing-Fork app: easier, but its 2026 maintainer handover is
     [disputed](https://www.heise.de/en/news/Key-handover-in-the-dark-Syncthing-fork-community-raises-alarm-11107337.html).

   Add the laptop (scan the code from `setup`), run `notes-phone pair` on the
   laptop, then accept the folder "notes" on the phone and give it a place
   such as `Internal storage/notes`.
2. **[Markor](https://f-droid.org/packages/net.gsantner.markor/)** (F-Droid):
   notebook folder = that folder; `index.norg` is the home page. Check first
   that it opens `.norg` files (as plain text is enough).
3. Optional: Markor's QuickNote file at `notes/inbox/phone/quicknote.md`, so a
   quick note goes straight to the laptop's inbox.

What happens to a capture (`notes-phone.path` watches `inbox/phone`):

- **Text** (`.txt`, `.md`, `.norg`) becomes `~/notes/inbox/<time>.norg`
  (`via: phone`) once it has been left unchanged for 3 minutes, since Markor
  saves while you type. Markdown headings, lists, tasks, links and bold become Norg.
  A `.norg` capture keeps its own meta block: one that names what it is about
  (`source:` the PDF, `page:`, `reading:` its card) keeps it, and the filing
  window offers that source's community first.
- **Photos** become a note that shows the photo, which moves to `inbox/media/`
  turned upright, at most 2400 px wide, with its EXIF data (location, camera)
  stripped; the copy from the phone goes to the laptop's Trash. When OCR is
  confident (4 words or more, at 70 % or more), the note gets a *Machine
  transcription* section, inside a code block; below that bar the note says
  no text was kept. `notes-phone ocr photo.jpg` shows what OCR reads without
  changing anything.

  OCR is [OCRia-nano-1](https://huggingface.co/llamaindex/OCRia-nano-1)
  (LlamaIndex, 8 M parameters, about 0.3 s a photo on the CPU, run through
  [liteparse](https://github.com/run-llama/liteparse)), installed by
  `notes-phone ocr-setup` in its own environment, off PATH, since its `lit`
  command would clash with LLVM's. It finds the script by itself, so Italian
  and Spanish accents come through, and it reads neat handwriting; it is not
  meant for hard cursive, and math comes out partly wrong. A photo saved
  sideways is read turned round too. Without it, or with
  `NOTES_OCR_ENGINE=tesseract`, Tesseract reads the photo (60 % bar;
  `NOTES_OCR_LANGS`, default `eng+ita+spa`, whichever are installed).
- **PDFs and anything else** stay in `inbox/phone` for `notes-file`.
- **From the Boox:** captures named `boox-…` get `via: boox`. A pen page is
  titled by its time (`pen note 2026-12-07 21:00`), not by its OCR, because
  OCR misreads handwriting even when confident (85 % on a Boox page that read
  "obout" for "about"); the transcription is still added, marked as unchecked.

Then the filing window offers it like any inbox note, with the photo open
beside it. Filing a photo note moves its photos to `<community>/media/`.

- **The map on the phone:** open `_map/map.html` from a file manager in Chrome or
  Firefox. The graph library is inside the file, so it works offline; fonts
  come from Google Fonts when online, and otherwise the phone's own serif and
  monospace are used.
- **Sync conflicts:** when a file changes on both sides between two syncs,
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

**Put sources on the tablet.** A PDF you want to read there goes on the shelf, a
copy in its project's `~/notes/<project>/boox/` (a btrfs reflink: no extra space,
and the original is never touched), listed in `~/notes/_boox/shelf.tsv`:

```bash
notes-shelf add ~/Master/3sem/PMLS/books/may-1973.pdf   # its community is found from the path
notes-shelf list
notes-shelf sync                                        # refresh changed copies, drop missing ones
```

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

The Boox app writes `~/notes/_boox` and `inbox/phone`, and nothing on the
laptop writes `_boox`. The laptop reads it:

```bash
notes-boox                  # sources being read: page, open questions, Before/After, reviews due
notes-boox questions pmls   # open questions of a community (or of one source, by its slug)
notes-boox questions --all  # every question, its state and its next review
notes-boox check            # what doesn't match: shelf entries, missing ink, conflicts
```

- **The home page** (`index.norg`) gets an *On the Boox* section (reviews due,
  open questions, the sources being read, each linking its sheet), and each
  community line counts the questions still open on the Boox. A reading card
  without a synthesis links the Boox's After page when you wrote one there: the
  claim, method and what you don't get are the synthesis's first draft.
- **Search** finds the sheets (`_boox/sources/*.norg`, type `reading-notes`).
- **Reviews** follow the app's schedule, worked out from `_boox/review.tsv`
  the same way (1, 3, 7, 16, 35, 75 days; known after three days recalled in a
  row), so both sides agree on what is due.
- Handwritten questions show as *(handwritten)* with the PNG to open; the
  Boox's recognizer gives the text of questions written since 2026-12-07.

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
notes-file [--window]                        file what waits (Downloads PDFs, inbox, phone)
notes-file --one <path> [--then-open]        file one item (pdf-open uses this)
notes-file --count | --daily | --arrived     queue size; the 19:00 round; the watcher
notes-file --file <path> --community <slug> [--kind K] [--tags "a, b"] [--card]
notes-communities [--list | --tags | --for <path>]  write ~/notes/index.norg; communities; tags; owner
notes-map [--open] [--no-scan]               build ~/notes/_map/map.html
notes-shelf add PDF… | rm | list | sync      sources for the Boox, copied into ~/notes/_shelf
pdf-keywords [file.pdf ...]                  keywords written in PDFs (cache, or these files)
notes-tag auto [--dry]                       first pass: tag files that have no tags of yours
notes-tag review [community]                 your pass: keep / edit each file's tags
notes-tag show <path> | set <path> "a, b"    one file's tags (set: yours)
notes-tag stats | export [dir]               coverage and degrees; the network as CSV/GraphML
notes-communities --adopt                    a community file for every corpus folder
notes-phone setup | pair [ID] | status       Syncthing for the phone (see Phone)
notes-phone convert [--wait] | ocr <img>…    phone captures → inbox notes; try OCR on images
notes-phone ocr-setup                        install OCRia-nano-1 for photo OCR (else Tesseract)
notes-boox [questions [WHICH] | check]       what the Boox wrote: reading, questions, reviews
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
personal and research use; liteparse is Apache-2.0.
