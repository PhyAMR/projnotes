# Folio

![Folio searching made-up notes by meaning](docs/search.png)

Your notes in one window. **Search** them by meaning and by words as you type,
see how your **projects** connect, **file** what arrives in the inbox, and
follow what you are reading on the **Boox**. Notes still open in Neovim and
PDFs in your viewer, at the line or page a result points to.

![The projects map, with one project chosen](docs/map.png)

## Install

```sh
~/code/projnotes/desktop/bin/install    # builds, then makepkg -fsi (asks for sudo)
```

It then appears in the app launcher (`Super + Space`). `folio map`,
`folio inbox` or `folio boox` open on that page, for a key binding.

Folio is a front end: the notes system's commands do the work, so they must
be installed (`~/code/projnotes/install.sh`) and the search set up
(`notes-search setup`). A missing command is reported at the top of the window.

| Page | Asks | What it shows |
|---|---|---|
| Search | `notes-search` (its socket, else the command) | files by meaning and words, each with its best passages |
| Map | `notes-map --app-json` | one dot per project, sized by its files; a line where two projects share tags |
| a project's map | `notes-map --app-json --community SLUG` | its topics, laid out by how often they share a file, and each file among its topics |
| Inbox | `notes-file --json`, then `--file`, `--trash`, `--later` | Downloads PDFs, inbox notes, Boox captures |
| Boox | `notes-boox --json` | sources, progress, questions and the review state |

## Keys

| Key | Where | Does |
|---|---|---|
| `1` `2` `3` `4`, `Ctrl+1`…`4` | everywhere | Search, Map, Inbox, Boox |
| `/`, `Ctrl+K` | everywhere | search |
| `F5`, `Ctrl+R` | everywhere | load the page again |
| `?`, `F1` | everywhere | every key |
| `Q`, `Ctrl+Q` | everywhere | quit |
| `↑` `↓`, `Enter` | Search | choose a result, open it (a PDF at its page) |
| `@pmls` `+pdf` `+notes` | Search | only one project, only PDFs, only notes |
| `Escape`, `Escape` | Search | clear the query, then leave the field |
| `A` | Map | show or hide archived projects |
| `Tab`, `Shift+Tab` | Map | next or previous project |
| `Enter`, double-click | Map | the chosen project's own map |
| `Backspace`, `Escape` | a project's map | back to all projects (`Escape` first clears a choice) |
| `Enter`, double-click | a project's map | open the chosen file |
| `Ctrl+Enter`, `Ctrl+O`, `Ctrl+L`, `Ctrl+Delete` | Inbox | file it, open it, later, trash it (asks first) |
| `Enter`, `Ctrl+O` | Boox | open the sheet, the PDF where you stopped |

Plain keys (`1`, `?`, `Q`) are typing while a text field has the cursor.

## Notes

- The search field's placeholder and the Inbox's rules come from the notes
  system: filing needs a project and at least one tag that isn't the
  project's name (tags are what connect projects on the map).
- A Downloads PDF has nothing in its path that says where it belongs, so the
  Inbox guesses the project by searching your notes for its title and first
  lines.
- The map's layout is computed by `notes-map` and stays the same between
  runs while the links don't change; each project keeps its three strongest
  links.
- A project's own map puts its 24 most used tags on the page as topics, and
  each file in the middle of the topics it carries, so files on one subject
  gather. Choosing a file draws lines to its closest files (most tags in
  common, and its links); choosing a topic lights its files. Files without
  any of those tags wait on the outer ring.
- The window follows the Omarchy theme live, its background and text colours
  as well as its accent, and Hyprland's rounding.

## Development

```sh
bin/build && build/folio    # run it from the tree
bin/test                    # the backend against a fake search server and fake commands
```

C++ (`src/backend.cpp`) runs the commands and the search socket; QML lays
out the pages. MIT, see [LICENSE](LICENSE).
