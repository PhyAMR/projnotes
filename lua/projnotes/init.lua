-- projnotes: project-based .norg notes.
--
-- A project is any folder with a `.projnotes` marker. Layout:
--   <sources>/X.pdf  ->  notes/sources/X.norg   (one note per PDF)
--   notes/index.norg                            (project notes: overview, TODO, log)
-- PDFs outside every project get reading notes in ~/notes/reading/.
-- Note creation, the PDF->note mapping and the index sections live in
-- bin/projnotes-capture so the PDF viewer and nvim share one implementation;
-- `project adopt` (bin/project) turns an existing folder into a project.

local M = {}

--- ~/.config/projnotes/config, shared with the CLI: `key = value` lines, `#` comments.
local function read_config()
  local base = vim.env.XDG_CONFIG_HOME or vim.fn.expand("~/.config")
  local cfg, f = {}, io.open(base .. "/projnotes/config", "r")
  if not f then return cfg end
  for line in f:lines() do
    local key, value = line:match("^%s*([%w_]+)%s*=%s*(.-)%s*$")
    if key and not line:match("^%s*#") then
      value = value:gsub("^[\"']", ""):gsub("[\"']$", "")
      cfg[key] = vim.fn.expand((value:gsub("%$(%w+)", function(v) return vim.env[v] or "" end)))
    end
  end
  f:close()
  return cfg
end

--- A command from bin/: on PATH if installed, else next to this plugin.
local function bin(name)
  local found = vim.fn.exepath(name)
  if found ~= "" then return vim.fn.simplify(found) end
  local here = debug.getinfo(1, "S").source:sub(2)
  return vim.fs.normalize(vim.fs.dirname(here) .. "/../../bin/" .. name)
end

local cfg = read_config()
local notes = cfg.notes or vim.fn.expand("~/notes")

M.config = {
  capture       = bin("projnotes-capture"),
  project_cli   = bin("project"),
  pdf_open      = bin("pdf-open"),
  reading       = notes .. "/reading",
  projects_root = cfg.projects or vim.fn.expand("~/projects"),
  stages        = { "_active", "_incubation", "_archive" },
  -- Notes outside projects that global search also covers.
  extra_dirs    = { notes },
  -- Cross-format structure/metadata index (norg, qmd, md, tex) behind search().
  index         = bin("notes-index"),
  -- Search by meaning and words, typos forgiven (notes-search): search()'s first mode.
  search        = bin("notes-search"),
  notes         = notes,
  -- Markdown is only searched in these folders, as in notes-index.
  guides        = vim.split(cfg.guides or "", ":", { trimempty = true }),
  note_types    = { "concept", "hub", "project", "reading", "research", "journal" },
}

-- ------------------------------------------------------------------ paths
function M.root(path)
  path = path or vim.api.nvim_buf_get_name(0)
  local dir = path == "" and vim.fn.getcwd() or vim.fs.dirname(vim.fs.normalize(path))
  local marker = vim.fs.find(".projnotes", { upward = true, type = "file", path = dir })[1]
  return marker and vim.fs.dirname(marker) or nil
end

local function need_root()
  local root = M.root()
  if not root then
    vim.notify("projnotes: not inside a project (no .projnotes found)", vim.log.levels.WARN)
  end
  return root
end

--- Every project folder, newest stage first.
function M.projects()
  local out = {}
  for _, stage in ipairs(M.config.stages) do
    local dir = M.config.projects_root .. "/" .. stage
    for name in vim.fs.dir(dir) do
      local path = dir .. "/" .. name
      if vim.uv.fs_stat(path .. "/.projnotes") then
        table.insert(out, { name = name, stage = stage:sub(2), path = path })
      end
    end
  end
  return out
end

--- Every notes directory: each project's notes/ plus the extra dirs.
function M.note_dirs()
  local dirs = {}
  for _, p in ipairs(M.projects()) do
    if vim.uv.fs_stat(p.path .. "/notes") then table.insert(dirs, p.path .. "/notes") end
  end
  for _, d in ipairs(M.config.extra_dirs) do
    if vim.uv.fs_stat(d) then table.insert(dirs, vim.uv.fs_realpath(d) or d) end
  end
  return dirs
end

--- Run projnotes-capture; returns its output lines, or nil on failure.
local function capture(args)
  local out = vim.fn.systemlist(vim.list_extend({ M.config.capture }, args))
  if vim.v.shell_error ~= 0 then
    vim.notify("projnotes-capture: " .. table.concat(out, "\n"), vim.log.levels.ERROR)
    return nil
  end
  return out
end

-- ------------------------------------------------------------------ pdf
--- Open a PDF (at a 1-based page) in the configured viewer: see pdf-open.
function M.open_pdf(pdf, page)
  local cmd = { M.config.pdf_open }
  if page then vim.list_extend(cmd, { "--page", tostring(page) }) end
  table.insert(cmd, pdf)
  vim.fn.jobstart(cmd, { detach = true })
end

--- From a note: open the PDF linked on this line (or the note's own PDF)
--- at the page of the nearest `-- p. N` line.
function M.goto_pdf()
  local buf  = vim.api.nvim_get_current_buf()
  local dir  = vim.fs.dirname(vim.api.nvim_buf_get_name(buf))
  local row  = vim.api.nvim_win_get_cursor(0)[1]
  local lines = vim.api.nvim_buf_get_lines(buf, 0, -1, false)

  local function pdf_in(line)
    local link = line and line:match("{/%s*([^}]-%.pdf)}")
    if not link then return nil end
    if link:match("^[~/]") then return vim.fs.normalize(link) end
    return vim.fs.normalize(vim.fs.joinpath(dir, link))
  end

  local pdf = pdf_in(lines[row])
  if not pdf then
    for _, l in ipairs(lines) do
      pdf = pdf_in(l)
      if pdf then break end
    end
  end
  if not pdf then
    vim.notify("projnotes: no {/ ….pdf} link in this note", vim.log.levels.WARN)
    return
  end

  -- page: this line, else the next `-- p. N` below (end of the quote block)
  local page
  for i = row, math.min(row + 8, #lines) do
    page = lines[i]:match("%-%-%s*p%.%s*(%d+)")
    if page or (i > row and lines[i]:match("^%s*$")) then break end
  end
  M.open_pdf(pdf, page)
end

-- ------------------------------------------------------------------ index
local function reload(file)
  local b = vim.fn.bufnr(file)
  if b ~= -1 and not vim.bo[b].modified then
    vim.api.nvim_buf_call(b, function() vim.cmd("checktime") end)
  end
end

--- Rebuild the index for `path` (a file or folder): its project's `* Sources`,
--- or `* Reading` in ~/notes/reading/index.norg for a reading note.
function M.sync(path)
  path = path or vim.api.nvim_buf_get_name(0)
  if path == "" then path = vim.fn.getcwd() end
  local out = capture({ "sync", path })
  if out then reload(out[#out]) end
end

function M.open_index(root)
  root = root or need_root()
  if root then vim.cmd.edit(vim.fn.fnameescape(root .. "/notes/index.norg")) end
end

function M.open_reading()
  local index = M.config.reading .. "/index.norg"
  if not vim.uv.fs_stat(index) then capture({ "sync", M.config.reading }) end
  vim.cmd.edit(vim.fn.fnameescape(index))
end

--- Make a folder a project in place (`project adopt`). Defaults to cwd.
function M.adopt(folder)
  local function run(dir, name)
    local cmd = { M.config.project_cli, "adopt", dir }
    if name and name ~= "" and name ~= vim.fs.basename(dir) then
      vim.list_extend(cmd, { "--name", name })
    end
    vim.system(cmd, { text = true }, vim.schedule_wrap(function(r)
      local msg = vim.trim((r.stdout or "") .. "\n" .. (r.stderr or ""))
      vim.notify(msg, r.code == 0 and vim.log.levels.INFO or vim.log.levels.ERROR,
        { title = "project adopt" })
      if r.code == 0 then M.open_index(dir) end
    end))
  end
  if folder then return run(folder) end
  vim.ui.input({ prompt = "Adopt folder: ", default = vim.fn.getcwd(), completion = "dir" },
    function(dir)
      if not dir or dir == "" then return end
      dir = vim.fs.normalize(vim.fn.fnamemodify(vim.fn.expand(dir), ":p")):gsub("/$", "")
      vim.ui.input({ prompt = "Project name: ", default = vim.fs.basename(dir) },
        function(name) if name then run(dir, name) end end)
    end)
end

-- ------------------------------------------------------------------ pickers
function M.pick_project()
  local items = {}
  for _, p in ipairs(M.projects()) do
    table.insert(items, {
      text = p.name .. " " .. p.stage,
      file = p.path .. "/notes/index.norg",
      name = p.name, stage = p.stage, root = p.path,
    })
  end
  table.insert(items, {
    text = "reading", file = M.config.reading .. "/index.norg",
    name = "Reading", stage = "PDFs outside projects",
  })
  Snacks.picker.pick({
    title  = "Projects",
    items  = items,
    format = function(item)
      return { { item.name, item.root and "SnacksPickerFile" or "Special" },
               { "  " .. item.stage, "Comment" } }
    end,
    confirm = function(picker, item)
      picker:close()
      if not item then return end
      if item.root then M.open_index(item.root) else M.open_reading() end
    end,
  })
end

local function reading_items()
  local items = {}
  for name in vim.fs.dir(M.config.reading) do
    local note = M.config.reading .. "/" .. name
    if name:match("%.norg$") and name ~= "index.norg" then
      local src = ""
      for _, l in ipairs(vim.fn.readfile(note, "", 15)) do
        src = l:match("^source:%s*(.+)$") or src
      end
      table.insert(items, { text = src ~= "" and src or name, file = note, note = note,
                            pdf = vim.fs.normalize(src), has = true })
    end
  end
  return items
end

--- The project's PDFs (<CR> opens or creates the note, <C-o> opens the PDF).
--- Outside a project it lists your reading notes instead.
function M.pick_sources()
  local root = M.root()
  local items = {}
  if root then
    for _, line in ipairs(capture({ "list", root }) or {}) do
      local e = vim.json.decode(line)
      table.insert(items, { text = e.rel, file = e.exists and e.note or nil,
                            pdf = e.pdf, note = e.note, has = e.exists })
    end
  else
    items = reading_items()
  end
  Snacks.picker.pick({
    title   = (root and "Sources" or "Reading") .. "  (<CR> note · <C-o> pdf)",
    items   = items,
    preview = function(ctx)
      if ctx.item.has then return Snacks.picker.preview.file(ctx) end
      ctx.preview:reset()
      ctx.preview:set_lines({ "", "  no notes yet: <CR> creates them" })
    end,
    format = function(item)
      return { { item.has and "● " or "○ ", item.has and "DiagnosticOk" or "Comment" },
               { item.text, "SnacksPickerFile" } }
    end,
    confirm = function(picker, item)
      picker:close()
      if not item then return end
      local note = item.has and item.note or (capture({ "note", item.pdf }) or {})[1]
      if note then vim.cmd.edit(vim.fn.fnameescape(note)) end
    end,
    actions = {
      open_pdf = function(picker, item)
        picker:close()
        if item then M.open_pdf(item.pdf) end
      end,
    },
    win = { input = { keys = { ["<C-o>"] = { "open_pdf", mode = { "n", "i" } } } } },
  })
end

--- Open TODOs in the project's notes (index + every source note).
function M.pick_todos()
  local root = need_root()
  if not root then return end
  Snacks.picker.grep({
    title  = "Project TODOs",
    dirs   = { root .. "/notes" },
    search = [[^\s*-+ \([ \-!=?]\) ]],
    regex  = true,
    live   = false,
    glob   = "*.norg",
  })
end

function M.grep_project()
  local root = need_root()
  if root then Snacks.picker.grep({ title = "Project notes", dirs = { root .. "/notes" }, glob = "*.norg" }) end
end

--- Run notes-index; returns its stdout, or nil on failure.
local function index(args)
  local r = vim.system(vim.list_extend({ M.config.index }, args), { text = true }):wait()
  if r.code ~= 0 then
    vim.notify("notes-index: " .. (r.stderr or ""), vim.log.levels.ERROR)
    return nil
  end
  return r.stdout
end

local KIND_ICON = { file = "󰈙 ", heading = "  ", ref = "󰌹 " }
local EXT_HL    = { norg = "Special", qmd = "Function", md = "String", tex = "Type" }

--- Index entries as picker items. The filter tokens (#tag @area +type .ext)
--- are part of the matched text, so typing them narrows the list; the same
--- values are also item fields, for Snacks' exact `type:concept area:ML` form.
local function index_items()
  local out = index({ "query", "--json" })
  if not out then return {} end
  local items = {}
  for _, e in ipairs(vim.json.decode(out)) do
    local tokens = { "." .. e.x, "+" .. e.ty }
    if e.a ~= "" then table.insert(tokens, "@" .. e.a) end
    for _, t in ipairs(e.tg) do table.insert(tokens, "#" .. t) end
    table.insert(items, {
      text  = table.concat({ e.t, e.k ~= "file" and e.ti or "", table.concat(tokens, " ") }, " "),
      file  = e.p, pos = { e.l, 0 },
      entry = e, tokens = table.concat(tokens, " "),
      type = e.ty, area = e.a, ext = e.x, tag = table.concat(e.tg, " "),
    })
  end
  return items
end

local function format_entry(item)
  local e = item.entry
  local ret = {
    { KIND_ICON[e.k] or "  ", EXT_HL[e.x] or "Comment" },
    { e.t, e.k == "file" and "SnacksPickerFile" or "Normal" },
  }
  if e.k ~= "file" then table.insert(ret, { "  " .. e.ti, "Comment" }) end
  table.insert(ret, { "  " .. item.tokens, "NonText" })
  return ret
end

--- notes-search results as picker items: one per passage, best files first.
local function meaning_finder(_, ctx)
  local q = ctx.filter.search
  if q == "" then return function() end end
  return require("snacks.picker.source.proc").proc(ctx:opts({
    notify = false, cmd = M.config.search, args = { "--jsonl", "-n", "25", q },
    transform = function(item)
      local ok, r = pcall(vim.json.decode, item.text)
      if not ok or type(r) ~= "table" or not r.path then return false end
      item.text, item.file, item.hit = r.title .. " " .. r.snippet, r.path, r
      item.pos = r.line ~= vim.NIL and r.line and { r.line, 0 } or nil
      return item
    end,
  }), ctx)
end

local function format_meaning(item)
  local r = item.hit
  local ret = {
    { r.kind == "pdf" and "󰈦 " or "󰈙 ", r.kind == "pdf" and "Constant" or "Special" },
    { r.title, "SnacksPickerFile" },
    { "  " .. r.label, "Comment" },
  }
  local head = (r.heading ~= vim.NIL and r.heading or ""):gsub("^p%. %d+$", "")
  if head ~= "" then table.insert(ret, { "  " .. head, "Title" }) end
  if r.where ~= "" then table.insert(ret, { "  " .. r.where, "NonText" }) end
  table.insert(ret, { "  " .. r.snippet:gsub("%s+", " "), "Normal" })
  return ret
end

--- Preview a passage: the file at its line, or, for a PDF, the passage itself.
local function preview_meaning(ctx)
  local r = ctx.item.hit
  if r.kind ~= "pdf" and r.kind ~= "notebook" then return Snacks.picker.preview.file(ctx) end
  ctx.preview:reset()
  ctx.preview:set_title(r.title)
  local lines = { "# " .. r.title, "", r.label .. " · " .. r.where, "", }
  vim.list_extend(lines, vim.split(r.snippet, "\n"))
  vim.list_extend(lines, { "", "`" .. vim.fn.fnamemodify(r.path, ":~") .. "`" })
  ctx.preview:set_lines(lines)
  ctx.preview:highlight({ ft = "markdown" })
end

--- Search everything. Three modes, the query carried between them:
--- by meaning and words, typos forgiven (notes-search; a PDF hit opens at its
--- page), <C-t> titles and headings (notes-index: filter with #tag @area +type
--- .ext, prefix ' for an exact match), <C-g> full-text grep; <C-s> goes back
--- to meaning. With opts.quit_on_cancel (used by the system-wide launcher),
--- closing without a pick quits nvim.
function M.search(opts)
  opts = opts or {}
  local chosen = false
  local dirs = vim.split(vim.trim(index({ "roots" }) or ""), "\n", { trimempty = true })

  local function on_close()
    if opts.quit_on_cancel then
      vim.schedule(function() if not chosen then vim.cmd("qa!") end end)
    end
  end
  local function confirm(picker, item)
    chosen = item ~= nil
    picker:action("jump")
  end

  local grep_mode, index_mode
  local function switch(to, field)
    return function(p)
      local q = p.input.filter[field]
      chosen = true -- switching modes is not a cancel
      p:close()
      vim.schedule(function() chosen = false; to(q) end)
    end
  end
  local function meaning_mode(query)
    Snacks.picker.pick({
      title = "Notes by meaning  (<C-t> titles · <C-g> text)",
      finder = meaning_finder, format = format_meaning, preview = preview_meaning,
      live = true, supports_live = true, search = query, matcher = { sort_empty = false },
      sort = { fields = { "idx" } },
      confirm = function(picker, item)
        chosen = item ~= nil
        if item and item.hit.kind == "pdf" then
          picker:close()
          M.open_pdf(item.file, item.hit.page ~= vim.NIL and item.hit.page or nil)
          if opts.quit_on_cancel then vim.schedule(function() vim.cmd("qa!") end) end
        else
          picker:action("jump")
        end
      end,
      on_close = on_close,
      actions = { to_index = switch(function(q) index_mode(q) end, "search"),
                  to_grep = switch(function(q) grep_mode(q) end, "search") },
      win = { input = { keys = { ["<C-t>"] = { "to_index", mode = { "n", "i" } },
                                 ["<C-g>"] = { "to_grep", mode = { "n", "i" } } } } },
    })
  end
  index_mode = function(query)
    Snacks.picker.pick({
      title = "Notes  (#tag @area +type .ext · <C-g> text · <C-s> meaning)",
      items = index_items(), format = format_entry, preview = "file",
      pattern = query, confirm = confirm, on_close = on_close,
      actions = { to_grep = switch(function(q) grep_mode(q) end, "pattern"),
                  to_meaning = switch(meaning_mode, "pattern") },
      win = { input = { keys = { ["<C-g>"] = { "to_grep", mode = { "n", "i" } },
                                 ["<C-s>"] = { "to_meaning", mode = { "n", "i" } } } } },
    })
  end
  grep_mode = function(query)
    Snacks.picker.grep({
      title = "Notes (text)  (<C-t> titles · <C-s> meaning)", dirs = dirs, search = query,
      glob = vim.list_extend({ "*.norg", "*.qmd", "*.tex" }, vim.tbl_map(function(g)
        -- markdown only in the guides folders, as in notes-index
        return "**/" .. vim.fs.normalize(g):gsub("^" .. vim.pesc(vim.fs.normalize("~")) .. "/", "") .. "/**/*.md"
      end, M.config.guides)),
      confirm = confirm, on_close = on_close,
      actions = { to_index = switch(function(q) index_mode(q) end, "search"),
                  to_meaning = switch(meaning_mode, "search") },
      win = { input = { keys = { ["<C-g>"] = { "to_index", mode = { "n", "i" } },
                                 ["<C-t>"] = { "to_index", mode = { "n", "i" } },
                                 ["<C-s>"] = { "to_meaning", mode = { "n", "i" } } } } },
    })
  end
  -- a query that starts with a filter (#tag @area +type .ext 'exact) is for titles
  local filter = opts.query and opts.query:match("^%s*[#@+.']") ~= nil
  if opts.mode == "titles" or filter or vim.fn.executable(M.config.search) == 0 then
    index_mode(opts.query)
  else
    meaning_mode(opts.query)
  end
end

-- ------------------------------------------------------------------ promote
--- @document.meta of a norg buffer: { fields = {key = raw value}, last = line of @end }
local function read_meta(buf)
  local lines = vim.api.nvim_buf_get_lines(buf, 0, 40, false)
  if lines[1] ~= "@document.meta" then return nil end
  local meta = { fields = {} }
  for i = 2, #lines do
    if vim.trim(lines[i]) == "@end" then meta.last = i; return meta end
    local k, v = lines[i]:match("^%s*([%w_-]+):%s*(.-)%s*$")
    if k then meta.fields[k] = v end
  end
end

--- Set (or add before @end) `key: value` in the buffer's @document.meta.
local function set_meta(buf, key, value)
  local meta = read_meta(buf)
  if not meta then return end
  local lines = vim.api.nvim_buf_get_lines(buf, 0, meta.last, false)
  for i, l in ipairs(lines) do
    if l:match("^%s*" .. vim.pesc(key) .. ":") then
      vim.api.nvim_buf_set_lines(buf, i - 1, i, false, { key .. ": " .. value })
      return
    end
  end
  vim.api.nvim_buf_set_lines(buf, meta.last - 1, meta.last - 1, false, { key .. ": " .. value })
end

local function slug(title)
  local ascii = vim.fn.iconv(title, "utf-8", "ascii//TRANSLIT")
  ascii = (ascii ~= "" and ascii or title):lower():gsub("[^%w]+", "-"):gsub("^-+", ""):gsub("-+$", "")
  return ascii ~= "" and ascii or os.date("%Y%m%d-%H%M%S")
end

--- Promote a note: ask title, type, area and tags, write them to its
--- @document.meta, and move an inbox note to ~/notes/notes/<slug>.norg
--- (~/notes/hubs/ for type hub). Notes outside the inbox are updated in place.
function M.promote()
  local buf, file = vim.api.nvim_get_current_buf(), vim.api.nvim_buf_get_name(0)
  local meta = read_meta(buf)
  if vim.bo.filetype ~= "norg" or not meta then
    vim.notify("promote: not a norg note with @document.meta", vim.log.levels.WARN)
    return
  end
  local f = meta.fields
  local title = f.title or ""
  if title == "" or title:match("^%d+%-%d+") then   -- inbox timestamp: use the first heading
    for _, l in ipairs(vim.api.nvim_buf_get_lines(buf, meta.last, -1, false)) do
      local h = l:match("^%s*%*+%s+(.-)%s*$")
      if h and h ~= "" then title = h; break end
    end
  end
  local tags = (f.categories or ""):gsub("^%[", ""):gsub("%]$", "")

  vim.ui.input({ prompt = "Title: ", default = title }, function(new_title)
    if not new_title or vim.trim(new_title) == "" then return end
    new_title = vim.trim(new_title)
    local types = vim.deepcopy(M.config.note_types)
    if f.type and f.type ~= "fleeting" and not vim.tbl_contains(types, f.type) then
      table.insert(types, 1, f.type)
    end
    vim.ui.select(types, { prompt = "Type" }, function(typ)
      if not typ then return end
      vim.ui.input({ prompt = "Area (course/project, empty for none): ", default = f.area or "" }, function(area)
        if not area then return end
        vim.ui.input({ prompt = "Tags (comma separated): ", default = tags }, function(new_tags)
          if not new_tags then return end
          local list = vim.tbl_filter(function(t) return t ~= "" end,
            vim.tbl_map(vim.trim, vim.split(new_tags, ",")))
          set_meta(buf, "title", new_title)
          set_meta(buf, "categories", "[" .. table.concat(list, ", ") .. "]")
          set_meta(buf, "type", typ)
          if vim.trim(area) ~= "" or f.area then set_meta(buf, "area", vim.trim(area)) end

          local inbox = M.config.notes .. "/inbox/"
          if file:sub(1, #inbox) ~= inbox then
            vim.cmd.write()
            vim.notify("promote: updated " .. vim.fs.basename(file))
            return
          end
          local dir = M.config.notes .. (typ == "hub" and "/hubs" or "/notes")
          vim.fn.mkdir(dir, "p")
          local base, dest, n = slug(new_title), nil, 1
          dest = dir .. "/" .. base .. ".norg"
          while vim.uv.fs_stat(dest) do
            n = n + 1
            dest = dir .. "/" .. base .. "-" .. n .. ".norg"
          end
          vim.cmd("saveas " .. vim.fn.fnameescape(dest))
          vim.fn.delete(file)
          local old = vim.fn.bufnr(file)
          if old ~= -1 and old ~= buf then vim.api.nvim_buf_delete(old, { force = true }) end
          vim.notify("promote: → " .. dest:gsub("^" .. vim.pesc(vim.env.HOME), "~"))
        end)
      end)
    end)
  end)
end

-- ------------------------------------------------------------------ setup
function M.setup(opts)
  M.config = vim.tbl_deep_extend("force", M.config, opts or {})

  local map = function(lhs, rhs, desc) vim.keymap.set("n", lhs, rhs, { desc = desc }) end
  map("<leader>Pp", M.pick_project, "Pick project")
  map("<leader>Pi", M.open_index,   "Project index")
  map("<leader>Ps", M.pick_sources, "Project sources (PDFs)")
  map("<leader>Pt", M.pick_todos,   "Project TODOs")
  map("<leader>Pg", M.grep_project, "Grep project notes")
  map("<leader>Pn", function() M.search() end, "Search all notes")
  map("<leader>Pm", M.promote,      "Promote note (inbox → notes)")
  map("<leader>PG", function() M.search({ query = "+guide " }) end, "Guides")
  map("<leader>Pu", function() M.sync() end, "Update index")
  map("<leader>Pr", M.open_reading, "Reading notes (outside projects)")
  map("<leader>Pa", function() M.adopt() end, "Adopt folder as project")

  local group = vim.api.nvim_create_augroup("projnotes", { clear = true })
  vim.api.nvim_create_autocmd("FileType", {
    group = group, pattern = "norg",
    callback = function(ev)
      vim.keymap.set("n", "gp", M.goto_pdf, { buffer = ev.buf, desc = "Open PDF at quoted page" })
    end,
  })
  -- Saving a PDF note refreshes its line (title/status) in its index.
  vim.api.nvim_create_autocmd("BufWritePost", {
    group = group, pattern = { "*/notes/sources/*.norg", "*/notes/reading/*.norg" },
    callback = function(ev)
      if vim.fs.basename(ev.file) ~= "index.norg" then M.sync(ev.file) end
    end,
  })

  vim.api.nvim_create_user_command("Projnotes", function(a)
    local fn = ({ project = M.pick_project, index = M.open_index, sources = M.pick_sources,
                  todos = M.pick_todos, grep = M.grep_project, search = M.search,
                  promote = M.promote,
                  sync = function() M.sync() end, reading = M.open_reading,
                  adopt = function() M.adopt() end })[a.args]
    if fn then fn() else vim.notify("Projnotes: unknown subcommand " .. a.args, vim.log.levels.ERROR) end
  end, { nargs = 1, complete = function()
    return { "project", "index", "sources", "todos", "grep", "search", "promote", "sync", "reading", "adopt" }
  end })
end

return M
