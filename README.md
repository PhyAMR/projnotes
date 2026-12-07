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
  exam-session look). "folders" off leaves only files and the tags that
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

## Boox reader

`android/` is a reader and study app for an Onyx Boox (tested on a Max Lumi,
Android 10), built on the synced `~/notes`. It reads your notes as the laptop
sees them, and is its own PDF reader: you mark and write on the page with the
pen, and each note or question keeps its page and passage, with no filing. Questions stay open
until you answer them, then come back for review on a schedule (your saved
answer is the check). No LLM, no network: files come and go through Syncthing.
Why each tool is there, and what it can't do, is in
[android/DESIGN.md](android/DESIGN.md).

**Put sources on the tablet.** Only `~/notes` syncs, so a PDF you want to read
there goes on the shelf, a copy in `~/notes/_shelf/<community>/` (a btrfs
reflink: no extra space, and the original is never touched):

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
storage" first): pick the folder Syncthing keeps as `notes`. It reads all of it
and writes only to `inbox/phone/` (fleeting notes, which the laptop turns into
inbox notes) and `_boox/` (its own data), so no file ever has two writers:

```text
_boox/sources/<slug>.norg   a source's sheet: notes and questions by page (Norg, searchable)
_boox/data/<slug>.json      the same for the app, with where you are in the source
_boox/ink/<slug>/           pen strokes per page, and each pen note as a PNG
_boox/review.tsv            one line per review; the schedule is worked out from it
```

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
Questions written with the pen are read by the Boox's own handwriting recognizer
(the keyboard's, in Onyx's `ksync` app) as you write, without opening the keyboard:
a "Reads as" line shows the text, and the question keeps both text and ink. Notes stay
ink. The look follows the
Exam Session page in black and white, with its fonts bundled (EB Garamond and IBM Plex
Mono, SIL Open Font License, in `android/app/src/main/assets/`).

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

MIT, see [LICENSE](LICENSE).
