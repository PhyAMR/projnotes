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
- **Project lifecycle.** `project new | adopt | promote | archive` moves
  projects between `_incubation`, `_active` and `_archive` and keeps
  `notes/projects/index.norg` in sync.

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
project new | adopt | delete | promote | validate | archive | dormant
journal-today                                today's Neorg journal in the floating nvim
pdf-open <pdf>                               open a PDF in the configured viewer
```

Logs: `~/.local/state/projnotes/`. Index cache: `~/.cache/notes-index/index.json`
(delete it to rebuild).

## License

MIT, see [LICENSE](LICENSE).
