# Folio

![Folio searching made-up notes by meaning](docs/search.png)

Your notes in one window, in four pages:

- **Today**: carry on reading, the reviews that are due, what waits to be
  filed, and every question you asked (open, due, answered, known), each a
  key away from its passage.
- **Reading**: a source as you read it. The PDF with your highlights and your
  ink drawn on it, and beside it everything written on it in reading order:
  what you typed in plain text, what was read from your handwriting in
  *italic* (its picture a click away), questions in **bold** with their
  state. Choosing a note scrolls the PDF to its passage. Under the notes,
  ways to learn from it: *Elsewhere in your notes* (what your other sources
  and courses say about the chosen entry, found by meaning), your answer to a
  question (written before you look back, then compared with the passages of
  the source that answer it; `W` goes through every open question), a
  question of your own on a passage (`N`), and *Make it a note* (a note of
  your own in the project, with the quote and the page).
- **Search**: by meaning and by words as you type.
- **Map**: how your projects connect, and each project's own map.

Notes still open in Neovim and PDFs in your viewer when you want them.

![The projects map, with one project chosen](docs/map.png)

## Install

```sh
~/code/projnotes/desktop/bin/install    # builds, then makepkg -fsi (asks for sudo)
```

It then appears in the app launcher (`Super + Space`) as Folio. The
command is `notes-folio`, since Omarchy's file manager is `folio`:
`notes-folio reading`, `notes-folio search` or `notes-folio map` open on that
page, for a key binding. The PDF
is drawn by Qt's PDF module (qt6-webengine).

Folio is a front end: the notes system's commands do the work, so they must
be installed (`~/code/projnotes/install.sh`) and the search set up
(`notes-search setup`). A missing command is reported at the top of the window.

| Page | Asks | What it shows |
|---|---|---|
| Today | `notes-boox --json`, `notes-file --json` | the source you read last, reviews, what waits, every question (handwritten ones as the laptop read them) |
| Reading | `notes-boox source SLUG` | one source merged: the Boox's highlights, questions and notes, the laptop's readings of your ink (`notes-ocr`), your strokes |
| learning (Reading) | `notes-search` with `exclude` or `path`, `notes-boox answer`, `notes-boox note` | the closest passages in your other files, the source's own passages for a question; answers go in the reading card, notes in the project |
| Search | `notes-search` (its socket, else the command) | files by meaning and words, each with its best passages |
| Map | `notes-map --app-json` | one dot per project, sized by its files; a line where two projects share tags |
| a project's map | `notes-map --app-json --community SLUG` | its topics, laid out by how often they share a file, a line where two share files, and each file among its topics |
| filing (Today, F) | `notes-file --json`, then `--file`, `--trash`, `--later` | Downloads PDFs, inbox notes, Boox captures |

## Keys

| Key | Where | Does |
|---|---|---|
| `1` `2` `3` `4`, `Ctrl+1`…`4` | everywhere | Today, Reading, Search, Map |
| `/`, `Ctrl+K` | everywhere | search |
| `F5`, `Ctrl+R` | everywhere | load the page again |
| `?`, `F1` | everywhere | every key |
| `Q`, `Ctrl+Q` | everywhere | quit |
| `↑` `↓`, `Enter` | Search | choose a result, open it (a PDF at its page; your chapter in its book's PDF) |
| `Ctrl+E` | Search | edit the source of a chapter or report, at the passage |
| `@pmls` `+pdf` `+notes` `+mine` | Search | only one project, only PDFs, only notes, only your own writing |
| `Escape`, `Escape` | Search | clear the query, then leave the field |
| `A` | Map | show or hide archived projects |
| `Tab`, `Shift+Tab` | Map | next or previous project |
| `Enter`, double-click | Map | the chosen project's own map |
| `Backspace`, `Escape` | a project's map | back to all projects (`Escape` first clears a choice) |
| `Enter`, double-click | a project's map | open the chosen file |
| `R`, `F` | Today | carry on reading, file what waits (`Backspace` back) |
| `↑` `↓`, `Enter`, `←` `→` | Today | choose a question, go to its passage, change the filter |
| `Ctrl+Enter`, `Ctrl+O`, `Ctrl+L`, `Ctrl+Delete` | filing | file it, open it, later, trash it (asks first) |
| `J` `K`, `]` `[` | Reading | next or previous note (the PDF follows), page with notes |
| `O`, `Shift+O` | Reading | next or previous open question |
| `P`, `I` | Reading | the picture of your ink for this note, your ink on the pages |
| `V`, `E` | Reading | the PDF in your viewer, the sheet in Neovim |
| `A`, `W`, `N`, `M`, `L` | Reading | answer the question, after reading (every open question), ask a question, make it a note, Elsewhere on or off |
| `Ctrl+Enter`, `Ctrl+L`, `Ctrl+N`, `Escape` | answering, asking, a note | save, look in the source, next question, close |

Plain keys (`1`, `?`, `Q`) are typing while a text field has the cursor.

## Notes

- The search field's placeholder and the Inbox's rules come from the notes
  system: filing needs a project and at least one tag that isn't the
  project's name (tags are what connect projects on the map).
- Filing guesses the project, the tags and the folder by searching your notes
  for the item's title and first lines (`notes-file --suggest`); a guess it
  isn't sure of says so, and then leaves the tags to you. *Where* offers the
  project's folders (for a PDF, those that already hold its PDFs first), or,
  for a note, adding it to a note you already have. *To Documents* moves what
  isn't notes material (a certificate, a form) out of the way.
- Free notes from the Boox are filed by themselves when the place is clear;
  Today lists them under *Filed by itself*, to keep or put back.
- Answering asks for your own words first and shows the source only after
  you save (or `Ctrl+L`): recalling, then checking, is what makes it stick.
  The answer goes in the source's reading card under `* My answers` (a card
  is made from the template when there is none), so it is yours in Neovim
  too; the question counts as answered in folio. Questions you ask and
  answers you write here also go in `_boox/laptop.json`, which the Boox app
  takes in at the next sync: a question joins its others, an answer starts
  its reviews.
- *Elsewhere* searches with the entry's words and what it was written on
  (the passage, the printed block, else the source's title), leaves out the
  source's own files and its project's page, and shows what is close in
  meaning: what you wrote first (cosine ≥ 0.35), then a few of what you read
  (≥ 0.4), since books and slides are most of the index.
- Search marks each result *yours*, *read* (material) or *said* (a
  transcript). Your chapters open in the PDF you read them in, at the page of
  the passage; `Ctrl+E` opens their source instead.
- The map's layout is computed by `notes-map` and stays the same between
  runs while the links don't change; each project keeps its three strongest
  links.
- A project's own map puts its 24 most used tags on the page as topics, and
  each file in the middle of the topics it carries, so files on one subject
  gather. A line joins two topics that share files, thicker for more (each
  topic keeps its three strongest), and a link written in a file joins it to
  what it links to. Choosing a file draws lines to its closest files (most
  tags in common, and its links); choosing a topic lights its files and its
  lines. Files without any of those tags wait on the outer ring.
- The maps' lines are the text colour faded until it stands 3:1 against the
  background, whatever the theme: a theme's muted colour is often too faint.
- The window follows the Omarchy theme live, its background and text colours
  as well as its accent, and Hyprland's rounding.

## Development

```sh
bin/build && build/notes-folio    # run it from the tree
bin/test                    # the backend against a fake search server and fake commands
```

C++ (`src/backend.cpp`) runs the commands and the search socket; QML lays
out the pages. MIT, see [LICENSE](LICENSE).
