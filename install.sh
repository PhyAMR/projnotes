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
mkdir -p "$notes"/{inbox,inbox/phone,_templates,_tags}
for t in templates/notes/*.norg; do   # community / note / reading templates, yours to edit
  [[ -e $notes/_templates/$(basename "$t") ]] || cp "$t" "$notes/_templates/"
done
echo "Notes in $notes (communities: $notes/<community>/index.norg, templates: $notes/_templates)"

# Filing: notes-file opens when a PDF lands in ~/Downloads (or the phone inbox)
# and every day at 19:00 if anything waits. What's already there doesn't pop up.
UNITS="${XDG_CONFIG_HOME:-$HOME/.config}/systemd/user"
mkdir -p "$UNITS"
cp share/systemd/notes-file-* share/systemd/notes-phone.* share/systemd/notes-ocr.* share/systemd/notes-search* "$UNITS/"
"$BIN/notes-file" --mark-seen
systemctl --user daemon-reload
systemctl --user enable --now notes-file-arrived.path notes-file-daily.timer notes-phone.path \
    notes-ocr.path notes-ocr.timer
echo "Filing watcher, phone-capture watcher and the 19:00 round are on (systemctl --user list-timers)"
echo "Phone sync (Syncthing): notes-phone setup, then notes-phone pair with the phone in hand"
echo "Photo OCR: notes-phone ocr-setup installs OCRia-nano-1 (else Tesseract reads phone photos)"
echo "PDF layout for the Boox (equations as LaTeX): notes-ocr setup (~3 GB), then it runs by itself"
echo "Search by meaning, typos forgiven: notes-search setup (~150 MB), then notes-search WORDS or Super+Alt+N"
echo "The desktop app, Folio (notes-folio): desktop/bin/install (builds the package; pacman asks for sudo)"

cat <<MSG

Neovim (lazy.nvim): add the plugin spec, e.g. lua/plugins/projnotes.lua:
  return { { "PhyAMR/projnotes", dev = true, lazy = false,
             config = function() require("projnotes").setup() end } }
with  dev = { path = "~/code", patterns = { "PhyAMR" }, fallback = true }  in lazy's setup,
so this checkout is used when present.
MSG
