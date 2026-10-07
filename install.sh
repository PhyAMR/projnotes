#!/bin/bash
# Install projnotes from this checkout: links bin/* into ~/.local/bin (edits here
# apply at once), registers pdf-open as the PDF handler and creates the folders.
# Re-running is safe.
set -euo pipefail
cd "$(dirname "$(readlink -f "$0")")"
REPO=$(pwd)
BIN="$HOME/.local/bin"
CONFIG="${XDG_CONFIG_HOME:-$HOME/.config}/projnotes/config"
APPS="$HOME/.local/share/applications"

mkdir -p "$BIN" "$APPS" "$(dirname "$CONFIG")"
chmod +x bin/*
for f in bin/*; do ln -sfn "$REPO/$f" "$BIN/$(basename "$f")"; done
echo "Linked $(ls bin | tr '\n' ' ')into $BIN"

[[ -f $CONFIG ]] || { cp config.example "$CONFIG"; echo "Wrote $CONFIG (edit to taste)"; }

sed "s|^Exec=.*|Exec=$BIN/pdf-open %f|" share/applications/pdf-open.desktop > "$APPS/pdf-open.desktop"
xdg-mime default pdf-open.desktop application/pdf 2>/dev/null || true
echo "pdf-open is the default PDF handler"

# Folders from the config (same parsing as the tools, minus lists)
get() { sed -n "s/^[[:space:]]*$1[[:space:]]*=[[:space:]]*//p" "$CONFIG" | tail -1; }
notes=$(eval echo "$(get notes)"); notes=${notes:-$HOME/notes}
projects=$(eval echo "$(get projects)"); projects=${projects:-$HOME/projects}
mkdir -p "$notes"/{inbox,notes,hubs,reading,projects} "$projects"/{_incubation,_active,_archive}
echo "Notes in $notes, projects in $projects"

cat <<MSG

Neovim (lazy.nvim): add the plugin spec, e.g. lua/plugins/projnotes.lua:
  return { { "PhyAMR/projnotes", dev = true, lazy = false,
             config = function() require("projnotes").setup() end } }
with  dev = { path = "~/code", patterns = { "PhyAMR" }, fallback = true }  in lazy's setup,
so this checkout is used when present.
MSG
