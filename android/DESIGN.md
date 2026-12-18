# Boox study reader: design

Draft 2, 2026-12-07. Phase 1 (section 11) is built and runs on the Max Lumi; the decisions are in
section 12.

**Look.** The Exam Session page's style made black and white for e-ink: EB Garamond to
read, IBM Plex Mono small capitals for labels and figures, a 1.5 px rule under each
section heading and hairlines between rows, square corners, drafting corners on the lead
box, small line icons, a tab bar (Today, Shelf, Notes, Review, Write). What the page
shows in colour or grey is set in mono or italic here; the only grey is a highlight band.

**Decided so far**

- The sources you read on the Boox go on a **shelf inside `~/notes`**: each PDF in its
  project's `boox/` folder (`~/notes/<project>/boox/`), listed in `_boox/shelf.tsv`.
- **The Boox has only its PDFs** (decided 2026-12-07). The laptop's notes, project pages
  and map stay on the laptop; the Boox needs nothing else, and is the only device.
- The Boox writes **next to its PDFs** (each source's data, sheet and ink, never the PDF),
  **`_boox/`** (review log, state; the shelf list is the laptop's) and **`inbox/phone/`**
  (fleeting notes), and nothing else.
- **Handwriting lives on the Boox** (decided 2026-12-07). Ink, pen pages and passage
  pictures (since 2026-12-10 only where words can't stand in, see 5.4) stay in
  `_ink/<project>/<slug>/` on the Boox; the notes folder ignores them, so
  they are never in `~/notes`. Their one other copy is a backup: `_ink` is a Syncthing
  folder of its own, sent one way (send-only on the Boox, receive-only on the laptop) to
  `~/.local/share/boox-ink`, outside `~/notes`, not searched and not in git. The laptop's
  notes get text: each source's data and sheet, questions, typed or recognised fleeting
  notes.
- The app is **its own PDF reader**. It takes what is useful in NeoReader and goes
  further: what you write while reading becomes notes and questions that file and
  track themselves.
- The tools **carry the routine, so it doesn't hinge on remembering**: where a note
  goes, which page it belongs to, which questions are still unanswered, and what to
  review today are the app's job. The thinking stays yours: every word of every note,
  question and answer.
- **No LLM anywhere.** The only machine reading is handwriting recognition, the Boox's
  own, for questions and fleeting notes; what it reads is shown to you to correct.

## 1. What the app is for

A study desk for the Boox. You open a source from the shelf, read it in the app, and
mark and write on it with the pen. Each note and question you write keeps the page
and passage it came from, without you filing anything. Questions stay open until you
answer them, then come back for review on a schedule until you know them. Your
`~/notes` (home, communities, reading cards, tags, inbox) is readable in the same app,
and everything you write reaches the laptop through Syncthing.

Both books and the research agree on the core: you learn from what you produce
(questions, recall, paraphrase), not from what you read again or collect. The app
makes producing easy and makes sure nothing you produced is lost or forgotten. It never
produces anything for you.

## 2. What the research says

Rated by how solid the evidence is, with what each result means for the app.

| Finding | Evidence | Strength | For the app |
|---|---|---|---|
| Testing yourself beats rereading, and also beats concept mapping, even on a concept-map test | Dunlosky et al. 2013; Adesope et al. 2017 (meta-analysis); Karpicke & Blunt 2011 | strong | Review and Recall are the core tools |
| Writing your own questions about a text did as well as being tested, and both beat restudying a week later; it works while the text is at hand | Ebersbach, Feierabend & Nazari 2020 | moderate (one experiment, 82 students) | Ask questions on the page while reading |
| Generating and answering *conceptual* questions helped; detail questions didn't | Bugg & McDaniel 2012 | moderate | The question card nudges "why / how", not "what" |
| Teaching people to generate questions improves comprehension (median effect 0.36 on standardized tests) | Rosenshine, Meister & Chapman 1996 (review) | moderate | Question-asking is a skill the app trains by repetition |
| Showing the correct answer after each attempt keeps errors from sticking | Butler & Roediger 2008 | strong | Every review shows your saved answer and the source page |
| Overconfident self-grading makes people stop studying too early | Dunlosky & Rawson 2012 | moderate | You grade against your saved answer; the app shows your calibration |
| Spaced study beats massed study; the best gap is a fraction of how long you need to remember (about 20-40 % of a 1-week horizon, 5-10 % of a 1-year one) | Cepeda et al. 2006 (meta-analysis), 2008 | strong | Review intervals sized to the exam date |
| Recalling until correct, again in several later sessions (successive relearning), improves long-term retention | Rawson & Dunlosky 2011, 2022; Rawson, Dunlosky & Sciartelli 2013 | strong (lab and classroom) | A question retires only after several sessions recalled |
| Read a section, put it away, recite what you remember, then check (3R): better than rereading, right away and a week later | McDaniel, Howard & Einstein 2009 | moderate (2 experiments) | Recall offered at the end of each section |
| Questions asked before reading help, if you then read the answers | Pan & Carpenter 2023 (review) | moderate | Before-reading questions, closed at the end |
| What you generate is remembered better than what you read (about 0.4 SD); explaining to yourself helps | Bertsch et al. 2007; Bisra et al. 2018 (meta-analyses); Fiorella & Mayer 2016 | strong | Your words only; no generated text |
| Your own highlighting helps memory a little (0.36) and comprehension not reliably (0.20) | Ponce, Mayer & Méndez 2022 (meta-analysis); Dunlosky et al. 2013 rate it low | strong | Marks are pointers; there is no "review my highlights" screen |
| Rereading feels like knowing; people misjudge what they have learned | Bjork, Dunlosky & Kornell 2013 | strong | Show what you recalled, never time spent or pages read |
| Taking notes helps by itself (modestly); taking them and reviewing them later helps most | Kiewra 1989; Kobayashi 2005 | moderate | Notes feed review instead of sitting in a file |
| Handwritten lecture notes: small edge over typed (g = 0.25), larger when reviewed; typing gives far more words | Flanigan et al. 2024 (meta-analysis) | moderate | Pen first; the authors attribute the edge to paraphrasing |
| The laptop-vs-longhand result (Mueller & Oppenheimer 2014) replicated only weakly: longhand, laptop and eWriter groups did not consistently differ | Morehead, Dunlosky & Rawson 2019 | moderate | Don't oversell the pen |
| Comprehension is better on paper than on screens, more so under time pressure | Delgado et al. 2018 (meta-analysis, 54 experiments) | strong | No timers; keep the page as paper-like as possible |
| E-reader readers did as well as print except in placing events in order | Mangen, Olivier & Velay 2019 | one study | Always show where you are in the source |
| A paper notebook beat a tablet and a phone for recalling what was written in it | Umejima et al. 2021 | small fMRI study | Stable page layout; ink stays where you put it |
| Free pen annotation on a tablet supports active reading; annotations gathered into a notebook | Schilit, Golovchinsky & Price 1998 (XLibris) | design precedent | Marks and notes gathered per source automatically |
| An AI tutor without guardrails raised practice scores 48 % and lowered exam scores 17 % | Bastani et al. 2025 (PNAS, ~1,000 students) | one large field experiment | No LLM |
| Writing with an LLM lowered engagement and sense of ownership | Kosmyna et al. 2025 | preprint, 54 people | Same direction, weaker evidence |

Two results Ahrens builds on did not hold up: ego depletion (a 23-lab replication
found d = 0.04; Hagger et al. 2016) and better memory for unfinished tasks (no memory
advantage; Ghibellini & Meier 2025). That meta-analysis did find that people tend to go
back to interrupted tasks, which the app uses: it always offers to resume where you
stopped. His practical advice survives, because it rests on writing in your own words
and on retrieval, which are well supported.

## 3. The two books

### How to Read a Book (Adler & Van Doren 1972)

- **Levels.** Elementary, inspectional (systematic skimming, then one fast read without
  stopping), analytical (the book read thoroughly, by rules) and syntopical (several
  books on one subject, compared).
- **Four questions of an active reader.** What is it about as a whole? What is said in
  detail, and how? Is it true, in whole or part? What of it? The one prescription for
  active reading is to ask questions while you read and try to answer them yourself,
  with a pencil in hand.
- **Analytical reading, three stages.** Structure (kind of book, its unity in a sentence,
  its major parts, its problems); interpretation (key terms, key propositions,
  arguments, which problems it solved); criticism (only after you can say you
  understand, without arguing for its own sake, with reasons).
- **Making a book your own.** Marks in the book (underlines, margin lines, stars for
  the dozen most important passages, numbered steps of an argument, cross-page
  references, circled terms, margin questions); a personal index of the author's points
  on the back endpapers; and, after finishing, an outline of the whole on the front
  endpapers, which measures your understanding.
- **Three kinds of note-making.** Structural (during inspection: what kind of book,
  what it is about, how it is ordered; on the contents page), conceptual (during
  analysis: the author's concepts and yours, their truth and significance) and
  dialectical (across books: the shape of the discussion, on separate sheets).
- **Syntopical reading.** Find the relevant passages, translate the authors into your
  own terms, frame the questions, define the issues, analyze the discussion.
- **Science and maths (chapter 17).** State the problem the author is trying to solve;
  separate what is assumed from what is established. A mathematical text is read from
  start to finish with a pencil, writing in the margins and on scratch paper more than
  for any other kind of book. When maths only serves a scientific argument, read the
  statements of propositions, lemmas and corollaries, glance at the proofs, and find
  the passages where the main points are made. Adler writes about classics and
  popular science, not specialist textbooks, so this is a guide, not a method for a
  physics master's.

### How to Take Smart Notes (Ahrens 2017, after Luhmann)

- **Three kinds of note.** Fleeting (reminders, thrown away within a day or two),
  literature (short, in your own words, with the source: "on page x it says y") and
  permanent (one idea, full sentences, understandable without context). Project notes
  are kept apart.
- **Process.** Capture, then within a day or two turn captures into permanent notes;
  link each one to related notes and to an entry point (a hub or the index); let
  topics grow bottom up.
- **Marks are fleeting notes.** Underlines and margin comments do nothing unless you
  turn them into notes soon; Luhmann never marked his books.
- **Fewer decisions.** One standard way to take every note, so the mechanics become
  automatic and attention goes to the content.
- **Restriction.** One idea per note, short enough to read without scrolling (Luhmann
  used A6 cards).

### Where they meet and where the app stands

They agree that reading means producing something: Adler's answers to the four
questions, Ahrens' notes in your own words. They differ on marks: Adler marks the book
itself, Luhmann kept notes on separate slips. The app does both at once: you mark and
write on the page (Adler), and each note is also kept as a separate slip with its page
(Luhmann), gathered per source in page order, which is Adler's back-endpaper index
built for you. Ahrens' "fewer decisions" is the design rule for everything below:
capturing never asks where something goes.

## 4. NeoReader, and where the app goes further

| NeoReader does | The app | Going further |
|---|---|---|
| Renders PDFs, crops margins, fits width, zooms | Same: Pdfium rendering, automatic margin crop, fit width, zoom for small print | Remembers crop and zoom per source |
| Table of contents, bookmarks, page jump | Same, from the PDF outline | "§2.3, page 34 of 210" always on screen; the outline also marks where Recall is offered |
| Search, text highlights | Search; marks drawn with the pen snap to the text under them | A mark can become a note or a question with one tap |
| Handwriting on the page | Ink on a layer above the page; the PDF itself is never changed | Each note keeps its page and passage, and lands on the source's sheet without filing |
| Split view (document + notes) | Source on one side, its sheet (notes, questions) on the other; the 13.3" screen fits both | The sheet is live: questions can be answered and checked there |
| Export of annotations (manual, page numbers often missing) | Nothing to export: notes sync to the laptop by themselves, with pages | Notes appear in `~/notes`, searchable on the laptop |
| — | Questions with open / answered / known states | Spaced review with your saved answer as the check |
| — | Today screen | What to review, what's unanswered, where you stopped |
| Follows a PDF's links (jumps away) | Tap a reference: a card shows its target, as in sioyek | Found by the text, so it works without links and on scans with a text layer; "Go to" keeps a way back |

What it won't copy from NeoReader: EPUB and other formats (NeoReader stays for those),
reflow, text-to-speech, dictionaries.

## 5. The parts of the app

Each part says what the app does by itself, what you do, and its limits.

### 5.1 Today (the first screen)

**By itself:** shows due reviews (count and an estimate in minutes), questions still
without an answer (oldest first), the source and page you stopped at (resume in one
tap). **You:** pick one. (The line about captures waiting on the laptop went with the
notes, 2026-12-07: the Boox no longer has the laptop's inbox.)

### 5.2 Shelf

**By itself:** lists the sources on the shelf by project, under the title the laptop
gives it (`label` in `shelf.tsv`, such as "PMLS: Physical Models of Living Systems"), with
progress (pages visited), open questions and due reviews for each. **You:** choose what to
read. A source whose PDF has left the shelf keeps what was written on it: its data stays
next to where the PDF was, its questions still come up in Today and Review (marked *not on
the shelf*), and the shelf lists it under *No longer on the shelf*, opening its sheet.
A source hidden on the laptop (`notes-shelf hide PROJECT|PDF`, built 2026-12-15) is left out
of the shelf, Today and Review, though its PDF, data and ink stay on the Boox and the laptop
still sees it; questions the laptop asks on it are still taken in. `notes-shelf unhide`
brings it back as it was. LCPB was the first project hidden this way.
**Limits:** only shelved sources open in the reader. The notes reader (home, project
pages, reading cards, inbox) and the planned tag view were dropped on 2026-12-07: the Boox
has only its PDFs, and notes are read and written on the laptop.

### 5.3 Reader

**By itself:** pages, never scrolling, with tap zones and volume keys; no animations;
margin crop; position always visible; page breaks stable between sessions; resumes
where you stopped; records which pages you visited. **You:** read. **Limits:** a scanned
PDF without a text layer has nothing to select or search until the laptop has read its
layout (see *The PDF's layout*, below); ink always works. EPUB stays in NeoReader.

**References (built 2026-12-07), as in sioyek.** Following a reference costs the
thread you were reading: jump to the figure or the bibliography, then find your way
back. In the reader, tap a reference and a card shows its target on the half of the page
away from it, the target marked with a bar, scrollable; the page stays where it is.
What it recognises: "Figure 4.4" / "Fig. 3" (shows the figure above its caption),
"Table 2", "Eq. (3.12)" and a bare "(3.12)", "Theorem / Lemma / Definition … 2.1",
"Chapter 5" (the PDF's contents first, then a heading, "CHAPTER FIVE" included),
"Section 3.2" and "§ 3.2", "Appendix IV", "[12]" and "[Smi19]" (numbered or keyed
bibliographies), and author-year citations: "Levins (1970a)", "(MacArthur and Wilson,
1967)", "den Boer (1968)", matched to the entry by first author, year and letter. Like
sioyek's smart jump it finds targets by the text (`Refs.kt`): a caption starts its line, an
equation's number ends its line, a heading is followed by a title, an entry starts
"Surname, I." with the year inside it; the nearest match wins. Where the PDF has a link,
its target page is searched first, and a link with nothing recognisable around it shows
its page. "Go to p. N" jumps there and leaves a "Back to p. M" button (the back key does
the same). Every page's text is read in the background after opening, so a tap finds its
target at once. Tested on the Boox with the May book (an OCR'd scan: figures, equations,
chapters, appendices and author-year citations) and with `android/testdata/reference-test.tex`,
a 20-page test book that has every kind twice, once as PDF links and once as plain words,
each with what the card should show: all 24 tests pass. (pdfiumandroid 1.0.32's
`getPageLinks` returns no links at all, an inverted check in the library, so the app calls
its native functions directly.) *Limits:* a bare "(2)" that matches no equation is an
ordinary tap. Web links only show their address (no network). Chapter references need the
PDF's contents list or a "Chapter N" heading.

### 5.4 Marks and notes on the page

**By itself:** every mark and note is stored with its source, page and position; a
note made from a mark also keeps the passage: its words, or a picture of it where there
are none, and for an equation (see *Pictures that text replaces*).
Notes gather on the source's **sheet** in page order. Nothing asks where to file it.
**You:** write the note, in your words: a mark alone stays a mark. Notes are pen by
default (text if you prefer). **Limits:** pen notes stay images (see *Reading
handwriting*, below).

**Highlights and the two modes, as in NeoReader (built 2026-12-07).** The reader has a
reading mode (the default) and a writing mode (the pen icon at the top). Reading: hold a
word with a finger or the pen and drag; the selection snaps to whole words, across lines,
from the PDF's text layer. On release a toolbar offers **Highlight**, **Question** and
**Note** (the last two also keep the highlight and open a pen page on it). A highlight is a
light grey band; tap it and a card opens on the half of the page away from it: the words, a
**Questions | Notes** switch showing what was written on that highlight as you wrote it
(handwriting as pictures), and Question, Note and Delete. Writing: the pen draws on the
page with Onyx's fast ink, for margin notes; tap the check to go back to reading. A first
try turned pen underlines into highlights; it was dropped because the fast pen kept the
grey from showing and took the finger taps that open the card. The sheet lists highlights
in the reading card's quote format (`> words` then `-- p. N`), or, once the PDF has a
layout, one heading per passage linked to its block (see 7). *Limits:* only on PDFs with a
text layer, or scans whose layout has arrived; the band is the one grey in the app.

**The PDF's layout (built 2026-12-08).** On the laptop, `notes-ocr` reads each shelf PDF
(DocLayout-YOLO for its regions, the text layer or OCRia-nano-1 on scans, TexTeller for
displayed equations) and writes `<slug>.layout.json` next to it, which syncs to the Boox.
The app only reads it, and reads it again whenever it changes, so it can arrive after you
started reading; a layout made from another version of the PDF (its size differs) is
ignored. The app checks the file's `format` ("notes-ocr layout"), not its `version`: the
version is the reading's (the laptop raises it to read every PDF again with better models)
and says nothing about the file's shape. Checking it hid every layout from the app from
2026-12-08, when the laptop moved to version 3, to 12-10: scans had no words to select,
and equation blocks and block links were gone. With it:

- **Scans select like text pages.** On a page without a text layer the words come from
  the OCR lines; a line is split into words by character count (OCRia gives line boxes
  only), so a selection snaps close to, not exactly on, the printed words. Highlight,
  Question and Note work as on text pages, and the passage is the selected words.
  References on scans are found in the OCR text too.
- **Equations are selected whole.** Holding inside a displayed equation selects its
  block, and the mark keeps the block, its LaTeX and its number. On the Boox the equation
  shows as its picture (the crop of the page), never as rendered LaTeX: TexTeller is good
  but not exact (2.9 % notation errors on the INFINF notes, the font's curly v read as
  fraktur), so the picture is what you check against. The LaTeX goes to the sheet. A tap
  inside an equation still turns the page, like any tap on text.
- **Equation numbers are exact targets** for references: "(3.12)" or "Eq. (3.12)" opens
  the numbered equation block, on scans too, before any search by text.
- **The sheet links each passage to its block** (format in 7), worked out when the sheet
  is written, so marks made before the layout arrived get links too; on start the app
  rewrites sheets older than their layout.

*Limits:* split words on scans are approximate; an equation's number is not text on a
scan, so tapping the number beside an equation does nothing; figures and tables are
blocks but not yet selectable as a whole; tested on a two-page scan (a May page and an
INFINF page) and the May book.

**Ghosting.** After any change on screen (a page, a selection, the card, a mode switch, a
scroll) the app asks for one full refresh of the whole screen, about a third of a second
after the last change, so it comes once, after things settle, never in the middle of a drag.
On this firmware only Onyx's whole-screen repaint (`EpdController.repaintEveryThing`, what
the system's refresh button does) removes the ghosts; asking a view to redraw in GC mode
does not.

**Erasing (built 2026-12-07).** Every pen surface (a note or question page, the
Before and After pages, the page in writing mode) has an eraser toggle next to the pen
tools; with it on, the pen removes whole strokes it touches. The pen's eraser end does
the same where the pen has one.

**Questions are read when you press Read (built 2026-12-07, a button since 2026-12-08).**
A question is short and is used later as a prompt (in review, in the panel, on the sheet),
so text pays off there and is cheap to get right. The app uses the Boox's own handwriting
recognizer, the one its keyboard uses (MyScript, run by Onyx's `ksync` app as
`KCommonHwrService`), without opening the keyboard: **Read** (in the top bar, by the pen
tools) sends the strokes, and the "Reads as" line above the page shows the text. It used
to read by itself after a pause in the writing, which made the page move while you wrote;
now nothing on the page appears, grows or moves while you write: the "Reads as" line has
its size from the start (two lines, empty until Read), and Read and Save change words in
place. **A question is kept as text only** (decided 2026-12-07): the ink is not saved, so
what the recognizer read is checked first. Save without Read reads the handwriting, shows
the text in the line and asks for Save again, so nothing is kept unseen. "Correct" opens
the read text for typing; when nothing could be read, the page says so, nothing is saved,
and the question can be written again or typed (a second back leaves without saving). Without the
recognizer a question is typed. The Before page's three questions are read when the page
is saved and shown on a "Your questions" step to correct, or to leave empty and drop.
The strokes go to that app on the tablet over a binder and the text comes back, so this
app still has no network. Questions saved earlier with ink only still show their ink.
A question that isn't one can be deleted from its answer page ("Delete question", tap
twice), which Today, the sheet and the highlight card all open. *Limits:* the interface
is undocumented (reconstructed from the keyboard's code: `IHWRService` calls 1 `init`
and 6 `batchRecognize`, strokes as a protobuf in a memory file, JSON back), so a firmware
update can break it; then questions are typed. The language is fixed to `en_US`, the
keyboard's default.

**Notes, answers and Before/After pages are written as handwriting.** Notes are long,
and the recognizer above reads lines of text, not maths or drawings. OCRia-nano-1 and
Tesseract misread neat handwriting ("why only four?" became "why onlg Lour!", at 66-83 %
confidence). Since 2026-12-08 the laptop reads them from the ink backup instead
(`notes-ocr`, `lib/inkread.py`: lines cut from the pen page, TrOCR for writing, TexTeller
for a line of maths) into `<slug>.ink.norg` and `<slug>.ink.json`; the sheet the Boox
writes says *(handwritten, on the Boox)* in their place. Once a reading is right it can
replace the handwriting (*Keep as text*, below). What is still missing is the layout of a
pen page: a note that mixes sentences, a displayed equation and a sketch is read line by
line, so the equation's lines may come out as text and a sketch as nonsense. A layout
detector sorting a pen page's regions, each to its own reader, is the next step for notes.

**Pages without end (built 2026-12-10).** The pen page for a note, an answer, a question
and a fleeting note, and Review's scratch page, has no end. The page stays put while you
write; a finger dragged up or down moves it (fingers never draw, so there is no clash
with the pen), as far as three quarters of a screen below the lowest writing, so there is
always empty page under it to go on. The page keys move it by three quarters of the
screen. Once the page has moved, a thin bar on the right edge says where you are. Behind
this, the view never moves or changes size: the strokes are kept in page coordinates and
drawn shifted, so Onyx's fast pen keeps its region; it is paused while a finger moves the
page and refreshed once when it lets go. Saved, the page is one picture as tall as the
writing (RGB without alpha, half the memory). Where it is shown: the sheet cuts a long
picture into strips at the emptiest rows between lines and sets them without gaps, so it
reads at full width and goes on over the page break; the highlight card shows its top at
full width with "continues: the whole page is on the sheet"; Review's saved answer and
your answer from memory show whole. Tested on the Boox with pen strokes written to the
digitizer (`/dev/input/event1`) through the fast pen: 17 lines over three screens, saved
as a 1262 × 4230 picture, four pages of the sheet. *Limits:* no fling, the page follows the
finger and stops; nothing reflows, so a page is as wide as the screen it was written on.

**Pictures that text replaces (built 2026-12-10).** A picture is kept only where text
can't stand in for it.

- *Passages.* A note or question made on a passage used to keep a picture of it (the crop
  of the page, band and marks included), shown above the pen page, on the answer page and
  in review instead of its words. Now the picture is made only for an equation (shown as
  itself, as on the highlight card) or a mark with no words under it; otherwise the
  words are shown, from the text layer or the laptop's OCR of a scan.
- *Questions.* A question is text only since 2026-12-07; older ones kept their ink beside
  the text, and now lose it.
- Once, on the first start of this version, the app took these pictures away
  (`Study.tidy`: six passage pictures on the two scanned PMLS PDFs, one question's ink);
  the deleted files stay in the laptop's backup trash
  (`~/.local/share/boox-ink/.stversions`, kept for good).
- *Keep as text.* `<slug>.ink.json`, the laptop's readings, now syncs to the Boox (the ink
  sheet `<slug>.ink.norg` stays on the laptop). On the sheet, under a note, an answer, a
  question or a Before part that is handwriting only, *Read on the laptop* shows what was
  read and a *Keep as text* row opens your handwriting above the reading, to correct; *Keep
  text* puts the text in its place (`"how": "recognized"`, so it shows in italic like the
  recognizer's) and deletes the picture on the Boox (the backup's trash keeps it). A
  reading is found by the picture it was read from and counts only while that picture is
  no newer than the reading (an answer written again keeps its file name). A reading that
  found something text can't hold (a sketch, a squiggle) is shown but not offered: keeping
  the text would delete the picture, and the drawing with it. The laptop then
  reads only the Before pictures the data points to, so an older picture of a part doesn't
  come back in the ink sheet. *Limits:* only what `notes-ocr` has read (writing and lines
  of maths, not marks or sketches), and it is your check that makes it right: nothing is
  replaced without Keep text.

### 5.5 Questions: ask, answer, check

A question has three states, and the app keeps track of each one.

1. **Open.** You write a question on a passage (or before reading, see 5.7). The card
   reminds you to ask *why* or *how*. The app records the page.
2. **Answered.** You write the answer in your own words (pen or text), usually after
   reading the part it is about. When you leave a source, the app lists the questions
   from that session that still have no answer: answer now, later, or mark "the text
   doesn't answer this" (which keeps it as an open question in the community).
3. **Known.** After review sessions on separate days in which you recalled it (5.6).

**Checking that you answered:** open questions show on Today, on the source's sheet
and in its community; nothing is closed without an answer or your explicit "not
answered here".

**Changing a question or its answer (built 2026-12-10).** Every question opens its answer
page from the sheet and the highlight card, answered or not ("tap to change"):

- **The answer opens as you left it.** Typed text is in the typing field. A pen answer
  opens as its strokes, so any of them can be erased and the page written on further.
  For that, every pen page is now saved with its strokes beside the picture
  (`<id>-answer.strokes.json` in `_ink`).
- **Answers saved before 2026-12-10 have only a picture.** It sits at the top of the page
  without end, with "Your answer so far is the picture at the top: write under or beside
  it" and **Start again** to drop it. Saved, the picture and the new strokes become one
  picture. Such a page keeps no strokes file, since the old part has none. The old picture
  doesn't remember where on the page it was written, so it sits against the top-left
  corner.
- **Edit question** corrects the question's text in place, with the Boox's keyboard (its
  handwriting pad included). A question kept as handwriting shows its ink there, to type
  it from, and loses the ink once it has text.
- **The page button opens the PDF** at the question's page. Back returns to the answer as
  you left it.
- **Saving:**
  - A changed answer keeps its date and its reviews.
  - A question closed as "not in the text" that now gets an answer becomes answered today.
  - Leaving a page you didn't change saves nothing.

Tested on the Boox: a test question answered with the pen, opened again, one word erased
(9 of 10 strokes kept), its text corrected, then opened as a picture-only answer with a
line added below it (one 1374 × 715 picture, no strokes file). Leaving it unchanged
touched nothing. *Limits:* notes can't be opened again yet (the sheet opens their page). **Limits:** the app can't judge whether an answer is right, only that
one exists; correctness is checked in review against the source.

### 5.6 Review

**By itself:** builds today's queue from due questions, mixed across sources and
communities, at most about 20 a day. For each: shows the question; you write the
answer from memory on a scratch page; then it shows your saved answer and the source
passage side by side. Missed questions come back later in the same session until you
recall them once. After a session where you recalled it on the first try, the next
review comes later (about 1, 3, 7, 16, 35 days); a miss brings it back to 1 day. With
an exam date set for the community, intervals are capped so several reviews fall
before the exam (Cepeda's gap of 10-20 % of the time left). After three separate
sessions recalled on the first try, a question is *known* and comes back rarely.
Questions you wrote on the laptop (in a `* Questions` section of any note) join the
same queue.

**Questions and answers from the laptop (built 2026-12-08).** On the laptop, folio and
`notes-boox ask / answer` write `_boox/laptop.json`: questions asked while reading there
(shaped like the app's own, `origin: laptop`) and answers to any question of a source.
The app only reads that file, when it starts and whenever a sync changes it. A laptop
question joins its source's questions (on its highlight, or on its page when that
highlight is gone), marked *from the laptop*; a laptop answer answers its question, and
the reviews then start from the answer's date. Each is taken in once: the source's data
keeps what was taken (`laptopTaken`), so a laptop question you delete on the Boox doesn't
come back, an answer you change on the Boox isn't overwritten by the same laptop answer,
and a new laptop answer (a new date) is taken in again. *Limits:* a laptop question
edited on the laptop after the Boox took it in stays as it was taken.

**Highlights from the laptop (built 2026-12-09).** `laptop.json` can also carry the
passage a question comes from, as a highlight (`write_highlight` in `lib/boox.py`: the
lines' rectangles, its words, and the questions it is for). The app adds it to the
source's highlights (`origin: laptop`; it looks and works like your own) and moves the
questions it names onto it, so they open from the page with a tap, like questions on
your own highlights. A question already on a highlight of yours stays there; a highlight
deleted on the Boox doesn't come back (`h:<id>` in `laptopTaken`). First used for the
toggle-switch presentation's questions, each on the sentence it comes from.

**Notes from the laptop (built 2026-12-11).** A laptop item can also be a note (`kind:
note`, `notes-boox ask … --note`): it joins the source's notes, on its highlight, marked
*from the laptop*, and is never reviewed. It is for what you have to do rather than
what you have to know: first used for the PCN project's to-dos, each on the passage of
the course notes, the labs or the PRL it needs, and starting with its project's number
(`P24 · Step 21 · …`, `P45 · …`). What to understand stays a question, so it is
reviewed. *Limits:* an app older than this takes a laptop note in as a question.

**Calibration:** the app counts how often a question you graded *recalled* is missed
next time, and shows that rate weekly: it tells you whether your grading is too kind.

**You:** answer honestly from memory and grade yourself: recalled, partly, missed.
**Limits:** grading is yours (no machine checks answers); the schedule is a simple
fixed ladder, not a fitted model; questions written on the laptop are reviewable only
after sync.

### 5.7 Before, Recall, After (Adler and 3R)

- **Before** (built 2026-12-07): offered on opening a source that has no Before page,
  once per visit, with Write it, Later and Skip. One pen page with a zone per prompt:
  what kind of text it is, what it is about in one sentence, how it is ordered, and up
  to three questions you expect it to answer (each zone saved as its own picture, or typed;
  the questions as text only, see 5.4). The questions become open questions marked
  *before reading*. Writing the page again merges part by part: a part left empty keeps
  what was written before (a rewrite used to replace the whole page).
- **Recall** (later; offered at the end of each outline section, one tap to skip): a
  blank page with the source hidden. Write what you remember (or re-derive the result),
  then **Check** shows the section beside your page. Anything you missed can become a
  question in one tap.
- **After** (built 2026-12-07): offered on reaching the last page. Outline the whole from
  memory, then the reading card's prompt (the claim, the method, what I don't get) on one
  page; then a check: your outline beside the PDF's own contents (kept by the reader), and
  the before-reading questions to answer or close. What the outline missed can become a
  question there.

Both are also on the source's sheet (to read, or to write again) and in the Norg sheet
(*Before reading*, *After reading*). **Limits:** Recall waits; the After check needs the
PDF's own contents list (scans often have none); filling the reading card's *My synthesis*
from the After page is a laptop step not built yet.

### 5.8 Fleeting notes

A pen or text page one tap away (the Write tab), sent to the laptop's inbox as text only:
`inbox/phone/boox-<time>.md`, which the laptop turns into an inbox note (`via: boox`).
Handwriting is read by the Boox's recognizer when you press Read, as for questions, with
"Correct" to fix it before sending (Save without Read reads it and asks for Save again);
when nothing could be read, nothing is sent and the page offers typing. No pen page (PNG) is written: the laptop would ignore it and it would
sit on the Boox forever. **Limit:** a note the recognizer can't read has to be typed.

## 6. What depends on you and what doesn't

| The app does | You do |
|---|---|
| Records page, passage and source for every note and question | Write every note, question and answer |
| Gathers notes per source in page order | Decide what is worth a note |
| Tracks which questions have no answer, and asks when you leave a source | Answer them |
| Schedules reviews, mixes sources, sizes intervals to exam dates | Review on the days it asks |
| Shows your saved answer and the source after each attempt | Grade yourself honestly |
| Shows how often your *recalled* turns out wrong | Adjust how you grade |
| Offers Recall at section ends and Before/After at start and end | Do them (or skip) |
| Syncs its text to `~/notes` (data, sheets, fleeting notes); keeps handwriting on the Boox | File inbox captures and write permanent notes on the laptop |

## 7. Data and sync

**Write rules (decided 2026-12-07, revised the same evening).** Each file has one writer,
so Syncthing never has to choose. The Boox writes, and nothing else writes there:

- `<project>/boox/`, next to each PDF: the source's data and sheet (never the PDF);
- `_ink/`: handwriting, per project and source (its own Syncthing folder, a one-way backup);
- `_boox/`: the review log and the app's state (`shelf.tsv` there is the laptop's);
- `inbox/phone/`: fleeting notes, as text.

The laptop writes the shelf list and the PDFs. The app never changes a PDF: shelved PDFs
are copies of the originals in `~/Master`, made as btrfs reflinks (`cp --reflink`), so they
take no extra space until one side changes.

**Layout.**

```text
~/notes/_boox/shelf.tsv                     laptop: shelf path, original, project, card, title, date, label, hidden
~/notes/<project>/boox/<slug>.pdf           laptop: a reflink copy of the source
~/notes/<project>/boox/<slug>.json          Boox: the source's data (highlights, notes, questions, pages)
~/notes/<project>/boox/<slug>.norg          Boox: its sheet, text only (notes, questions, answers, by page)
~/notes/<project>/boox/<slug>.layout.json   laptop (notes-ocr): regions, text, OCR lines of scans, equations as LaTeX
~/notes/<project>/boox/<slug>.ink.json      laptop (notes-ocr): what it read of the ink backup; the Boox offers it as text
Boox: notes/_ink/<project>/<slug>/…         Boox: pen strokes per page, pen pages (picture + .strokes.json), pictures of equations and wordless marks
                                            (backed up one way to the laptop's ~/.local/share/boox-ink)
~/notes/_boox/review.tsv                    Boox: one line per review (question, date, grade)
~/notes/_boox/state.json                    Boox: the source you read last
~/notes/_boox/laptop.json                   laptop (folio, notes-boox): questions, notes, answers and their passages written there
~/notes/inbox/phone/boox-<time>.md          Boox: fleeting notes as text (the laptop marks them via: boox)
```

**What syncs.** The laptop's Syncthing ignore list (`~/notes/.stignore`, written by
`notes-phone`) shares only `*/boox`, `_boox` and `inbox/phone`, and leaves out
`*/boox/ink`, `*/boox/*.ink.norg` (the laptop's ink sheet), `_boox/ink` and
`inbox/phone/*.png`; everything else, `_ink` included, is
ignored by its last line (`*`). So the Boox receives only its shelf, and the notes folder
never takes in handwriting. The handwriting's own folder, `_ink`, goes one way to the
laptop's backup (`boox-ink`), and only there. When the app started with this layout it
moved each source's data and sheet from the old `_boox/data` and `_boox/sources` next to its
PDF, and its ink from `_boox/ink` (and, briefly, `<project>/boox/ink`) to `_ink`, once.

A sheet is ordinary Norg with a meta block (`type: reading-notes`, `source:`,
`reading:` pointing to the reading card), so `notes-index` searches it and Neovim opens
it. Handwriting appears in it as *(handwritten, on the Boox)*. Text the recognizer read
from your handwriting (a question, a fleeting note, a Before question; even when you
corrected it) is in Norg italic, `/like this/`, and typed text plain, as folio shows them;
a text with a slash of its own stays plain. The data records this as `"how":
"recognized"` or `"typed"` on each text (missing: typed). Review state stays in
`review.tsv`, not in the notes, so the notes don't churn.

**The sheet once the PDF has a layout** (the format approved 2026-12-08): Before and
After first (the questions asked before reading under *Before reading*), then one
heading per marked passage in page order, titled by the nearest title block above it
(same page, else earlier pages), its words, a link to its block, and what was written on
it; an equation shows its LaTeX and links by its number. `gp` in Neovim opens the PDF at
the `-- p. N` line, so `-- p. N` comes first on it. Questions are `(?)` open, `(x)`
answered (the answer under it), `(_)` not answered by the text; notes are plain items.

```norg
* p. 38 · 1.2 Stability and complexity
  > quoted text
  -- p. 38 · block 4
  - (?) open question
  - (x) answered question
    answer
  - note
* p. 64 · equation (3.12)
  @math
  \sigma \sqrt{nC} < 1
  @end
  -- p. 64 · eq. (3.12)
```

An equation without a number links `-- p. 64 · block 7`. Without a layout the sheet
keeps the earlier form (Before, After, Highlights, Notes, Questions).

The app never writes, moves or deletes a `*.layout.json` (the laptop's), and its search
for sources' data in the `boox/` folders skips them.

## 8. What the app will not do

- **No LLM and no generated text:** no summaries, questions, answers, tags or links.
- **No machine grading:** you check your answer against your own saved answer and the
  source.
- **No highlight review screen:** it would build fluency, not memory.
- **No streaks, timers or reading-time stats:** time pressure widens the screen
  disadvantage, and time spent says nothing about learning.
- **No note made only of copied text:** a quote can anchor a note, but the note needs
  your words.
- **No changes to files the laptop owns:** notes, reading cards and PDFs are read only.
- **No animations:** e-ink ghosting.

## 9. Limits

1. **The Max Lumi** (checked over adb): Android 10 (API 29), Onyx firmware 3.5 of
   December 2023, 1650 x 2200 at 212 dpi, Snapdragon 636 (2020). Onyx's pen SDK
   (`onyxsdk-pen` 1.4.12) works on it: ink is fast and smooth. Found on the device:
   its drawing region and its points are both in the view's own coordinates (not
   the screen's, as third-party notes claim), and pressure arrives raw (0 to 4095).
   The panel ghosts unless refreshed: the app does a full refresh on every screen
   change and PDF page turn, and keeps the window in the high-quality waveform.
   Android's folder picker on this firmware ignores scripted taps on folders, so
   choosing the notes folder is always done by hand.
2. **PDF text** comes from Pdfium (`io.legere:pdfiumandroid`, Apache-2.0). Scans have
   no text layer: no search or snapping until the laptop's layout (with its OCR lines)
   arrives; ink always works.
3. **Handwritten notes and maths stay handwriting, on the Boox**: the laptop's notes say
   *(handwritten, on the Boox)*; the only other copy is the one-way `boox-ink` backup,
   which keeps pictures, not text. Questions and fleeting notes are read by the Boox's
   recognizer through an undocumented interface (5.4), which a firmware update can break.
4. **The evidence is thinner for derivations.** Most retrieval and spacing studies use
   prose, facts and concepts. Re-deriving a result from a blank page is the obvious
   analogue, plausible but less tested.
5. **Self-grading** is the weak point of any review without a machine checker; the
   saved answer, the source passage and the calibration rate are the countermeasures.
6. **Tags:** today 2 of about 2,400 tag links are yours; 2,319 come from the first
   pass, whose vocabulary rules Claude wrote.
7. **Sync stops when the Boox sleeps.** Syncthing runs on the laptop (user service) and
   as Syncthing-Fork on the Boox, folder `notes`. The Boox stops Syncthing-Fork when it is
   idle, even with battery optimisation off for it (seen 2026-12-07: offline from 18:34
   until opened by hand), so work done on the tablet reaches the laptop only while
   Syncthing-Fork runs. Opening it before and after reading is the reliable way for now.

## 10. Laptop changes this implies (outside the app)

- **The shelf:** a command (for example `notes-shelf add <pdf> | rm | list`) and a
  "put on the tablet" choice in the filing window. It copies the PDF (a reflink) into
  `~/notes/<project>/boox/` and records it in `_boox/shelf.tsv`, with the project's title.
- **Sheets on the laptop:** reading cards link to their sheet in `<project>/boox/`. No
  OCR of pen notes: handwriting stays on the Boox.
- **Captures that know their source:** `notes-phone convert` keeps a capture's
  `source:` and `page:` fields.
- **Questions from notes:** a `* Questions` convention in any note, read by the app.
- **Optional:** `notes-map` writes `_map/graph.json`; open questions per community on
  the home page.

## 11. Build order

1. **Core loop:** shelf (laptop), reader (render, crop, outline, pages), ink and notes on
   the page, sheets, questions (ask, answer, check), review, Today, fleeting notes,
   notes reader (home, community, note; dropped 2026-12-07). Installed and tested on the
   Max Lumi.
2. **Reading method:** Before, Recall at section ends, After; search and text snapping;
   split view; calibration.
3. **Around it:** laptop integrations (filing aware of sources, questions on the map),
   syntopical view on the laptop (questions and notes across sources on one tag). The
   tag view, inbox view and OCR of pen notes were dropped on 2026-12-07 (the Boox has
   only its PDFs; handwriting stays on it).

## 12. Decisions for you

All decided on 2026-12-07:

1. **Write rule:** the Boox writes `inbox/phone/` and `_boox/`, nothing else (revised the
   same evening: next to its PDFs in `<project>/boox/`, `_ink/`, `_boox/` and `inbox/phone/`).
2. **Default input:** pen; text is one tap away on every page.
3. **Prompts:** Before uses Adler's questions (kind, gist in a sentence, order of parts,
   questions you expect answered); After uses the reading card's prompt (the claim, the
   method, what I don't get), after the outline from memory.
4. **Tags:** the tag view shows all tags, each marked by who set it (dropped the same
   evening: tags are browsed on the laptop).
5. **Build order:** phase 1 as in section 11.

## 13. Compared with The Effortless Academic's Obsidian system

Source: Ilya Shabanov, *Obsidian Note-Taking System for Academics & Students*, The
Effortless Academic (YouTube, 2026-07-18, 54 min), read from its English captions.

**Its method.** Wikipedia is the model: knowledge is not filed in folders but kept as
linked concept pages, and every claim points to its source. Three kinds of note:
*source notes* (what others say: properties, a link to the PDF, a screenshot of the
key figure; written once, then left), *topic notes* (short "atomic" claim sentences
gathered by concept, each linked to its source note and to the exact place in the PDF;
interpretation, not speculation) and *argument notes* (your own questions, ideas,
outlines, even an email thread). The shift it asks for: stop taking notes paper by paper
(summaries, highlights) and take them topic by topic, because the abstract already
summarizes. Obsidian's Bases (tables over note properties: reading list with the reason to
read, papers by rating or year) replace Zotero; backlinks show which topics a source
touches and which sources a topic rests on; the graph shows the network; ideas come from
walking it. A topic note that turns into a dump is split. A claim that a paper only
cites from others is a red flag: cite the original. AI writes summaries (kept apart) and
stitches claims into draft paragraphs.

**Where the systems agree.** Local plain-text files you own. Separating what the source
says, what you understood, and what you think: the reading card's Quotes, My synthesis and
Open questions; machine-made text marked as such. Every claim tied to its exact place: the
laptop's quotes keep their page (`gp` opens the PDF there), and the Boox keeps the page,
the rectangle and the words of every highlight, note and question. Hubs as entry points:
the community pages and `index.norg`. A network view: the map.

**Where they differ.**

| | The Effortless Academic | This system |
|---|---|---|
| Organizing unit | Topic notes: claims from many sources gathered by concept | Communities (course or project folders) and tags; notes per source (reading cards, Boox sheets) |
| Links | Note-to-note links are the structure | Tags are the structure (mostly from the first pass); few links between notes |
| Purpose | Writing papers: claims reused as paragraphs | Learning: questions, recall and spaced review, built on the research in section 2 |
| Reading | PDF beside the note on a computer | On the Boox: select, highlight, ask and answer on the page |
| AI | Summaries and draft paragraphs | None: every word yours (section 2: generation effect; Bastani et al. 2025) |
| Reading list | Bases with the reason to read and a rating | The shelf (what is on the tablet), without reasons or ratings |
| Citations | A flag for claims a paper only cites | Not tracked |
| Writing from notes | Topic notes become a literature review | No step from claims to text yet |

**What it suggests for here** (decided in section 14): topic notes fed from
highlights (claims in your own words, each with its source and page); a flag on claims a
paper cites rather than shows; a reason-to-read on the shelf; links between notes next to
tags. What it suggests against: summaries of whole papers and AI drafts, which the
evidence in section 2 and your own rule both rule out.

## 14. Decisions after the comparison (2026-12-07)

1. **Learning first.** The next features serve learning; writing from claims comes after.
2. **Topic notes, one per tag, shared:** `~/notes/topics/<tag>.norg`, across courses and
   projects, so a tag's page holds claims in your own words, each with its source and page.
   They are fed from the Boox: a highlight can be sent to a topic as a claim you write;
   the laptop files it into the topic note (the Boox still writes only next to its PDFs,
   `inbox/phone` and `_boox`, so the topic notes keep one writer).
3. **A "cited, not shown here" mark** on highlights, for claims a paper only cites; the
   sheet and topic notes show it, so the original gets cited.
4. **The shelf keeps a reason to read and a status** (to read, reading, done): the reason
   given at `notes-shelf add` or on the Boox.
5. **Figures and equations** wait for the layout model (YOLO-style, section 5.4): it will
   find them; no manual clipping in the meantime.

**Next, in order:** Before and After pages (5.7; built 2026-12-07); then topic notes from
highlights with the cited mark; then the shelf's reason and status.
Recall at section ends, exam dates in review and claims as review cards stay in the plan
for later.

## References

- Adesope, O. O., Trevisan, D. A., & Sundararajan, N. (2017). Rethinking the use of tests: A meta-analysis of practice testing. *Review of Educational Research, 87*(3), 659-701. https://doi.org/10.3102/0034654316689306
- Adler, M. J., & Van Doren, C. (1972). *How to read a book* (rev. ed.). Simon & Schuster.
- Ahrens, S. (2017). *How to take smart notes*. CreateSpace.
- Bastani, H., et al. (2025). Generative AI without guardrails can harm learning: Evidence from high school mathematics. *PNAS, 122*(26), e2422633122. https://doi.org/10.1073/pnas.2422633122
- Bertsch, S., Pesta, B. J., Wiscott, R., & McDaniel, M. A. (2007). The generation effect: A meta-analytic review. *Memory & Cognition, 35*(2), 201-210.
- Bisra, K., Liu, Q., Nesbit, J. C., Salimi, F., & Winne, P. H. (2018). Inducing self-explanation: A meta-analysis. *Educational Psychology Review, 30*(3), 703-725. https://doi.org/10.1007/s10648-018-9434-x
- Bjork, R. A., Dunlosky, J., & Kornell, N. (2013). Self-regulated learning: Beliefs, techniques, and illusions. *Annual Review of Psychology, 64*, 417-444. https://doi.org/10.1146/annurev-psych-113011-143823
- Bugg, J. M., & McDaniel, M. A. (2012). Selective benefits of question self-generation and answering for remembering expository text. *Journal of Educational Psychology, 104*(4), 922-931.
- Butler, A. C., & Roediger, H. L. (2008). Feedback enhances the positive effects and reduces the negative effects of multiple-choice testing. *Memory & Cognition, 36*(3), 604-616.
- Cepeda, N. J., Pashler, H., Vul, E., Wixted, J. T., & Rohrer, D. (2006). Distributed practice in verbal recall tasks: A review and quantitative synthesis. *Psychological Bulletin, 132*(3), 354-380.
- Cepeda, N. J., Vul, E., Rohrer, D., Wixted, J. T., & Pashler, H. (2008). Spacing effects in learning: A temporal ridgeline of optimal retention. *Psychological Science, 19*(11), 1095-1102.
- Delgado, P., Vargas, C., Ackerman, R., & Salmerón, L. (2018). Don't throw away your printed books: A meta-analysis on the effects of reading media on reading comprehension. *Educational Research Review, 25*, 23-38. https://doi.org/10.1016/j.edurev.2018.09.003
- Dunlosky, J., & Rawson, K. A. (2012). Overconfidence produced underachievement: Inaccurate self evaluations undermine students' learning and retention. *Learning and Instruction, 22*, 271-280.
- Dunlosky, J., Rawson, K. A., Marsh, E. J., Nathan, M. J., & Willingham, D. T. (2013). Improving students' learning with effective learning techniques. *Psychological Science in the Public Interest, 14*(1), 4-58. https://doi.org/10.1177/1529100612453266
- Ebersbach, M., Feierabend, M., & Nazari, K. B. B. (2020). Comparing the effects of generating questions, testing, and restudying on students' long-term recall in university learning. *Applied Cognitive Psychology, 34*(3), 724-736. https://doi.org/10.1002/acp.3639
- Fiorella, L., & Mayer, R. E. (2016). Eight ways to promote generative learning. *Educational Psychology Review, 28*(4), 717-741. https://doi.org/10.1007/s10648-015-9348-9
- Flanigan, A. E., Wheeler, J., Colliot, T., Lu, J., & Kiewra, K. A. (2024). Typed versus handwritten lecture notes and college student achievement: A meta-analysis. *Educational Psychology Review, 36*, 78. https://doi.org/10.1007/s10648-024-09914-w
- Ghibellini, R., & Meier, B. (2025). Interruption, recall and resumption: A meta-analysis of the Zeigarnik and Ovsiankina effects. *Humanities and Social Sciences Communications, 12*, 962. https://doi.org/10.1057/s41599-025-05000-w
- Hagger, M. S., Chatzisarantis, N. L. D., et al. (2016). A multilab preregistered replication of the ego-depletion effect. *Perspectives on Psychological Science, 11*(4), 546-573.
- Karpicke, J. D., & Blunt, J. R. (2011). Retrieval practice produces more learning than elaborative studying with concept mapping. *Science, 331*, 772-775.
- Kiewra, K. A. (1989). A review of note-taking: The encoding-storage paradigm and beyond. *Educational Psychology Review, 1*, 147-172.
- Kobayashi, K. (2005). What limits the encoding effect of note-taking? A meta-analytic examination. *Contemporary Educational Psychology, 30*, 242-262.
- Kosmyna, N., et al. (2025). Your brain on ChatGPT: Accumulation of cognitive debt when using an AI assistant for essay writing task. arXiv:2506.08872 (preprint).
- Mangen, A., Olivier, G., & Velay, J.-L. (2019). Comparing comprehension of a long text read in print book and on Kindle. *Frontiers in Psychology, 10*, 38. https://doi.org/10.3389/fpsyg.2019.00038
- McDaniel, M. A., Howard, D. C., & Einstein, G. O. (2009). The read-recite-review study strategy: Effective and portable. *Psychological Science, 20*(4), 516-522. https://doi.org/10.1111/j.1467-9280.2009.02325.x
- Morehead, K., Dunlosky, J., & Rawson, K. A. (2019). How much mightier is the pen than the keyboard for note-taking? *Educational Psychology Review, 31*, 753-780. https://doi.org/10.1007/s10648-019-09468-2
- Mueller, P. A., & Oppenheimer, D. M. (2014). The pen is mightier than the keyboard: Advantages of longhand over laptop note taking. *Psychological Science, 25*(6), 1159-1168.
- Pan, S. C., & Carpenter, S. K. (2023). Prequestioning and pretesting effects. *Educational Psychology Review, 35*, 97. https://doi.org/10.1007/s10648-023-09814-5
- Ponce, H. R., Mayer, R. E., & Méndez, E. E. (2022). Effects of learner-generated highlighting and instructor-provided highlighting on learning from text: A meta-analysis. *Educational Psychology Review, 34*(2), 989-1024. https://doi.org/10.1007/s10648-021-09654-1
- Rawson, K. A., & Dunlosky, J. (2011). Optimizing schedules of retrieval practice for durable and efficient learning: How much is enough? *Journal of Experimental Psychology: General, 140*(3), 283-302. https://doi.org/10.1037/a0023956
- Rawson, K. A., & Dunlosky, J. (2022). Successive relearning: An underexplored but potent technique for obtaining and maintaining knowledge. *Current Directions in Psychological Science, 31*(4), 362-368. https://doi.org/10.1177/09637214221100484
- Rawson, K. A., Dunlosky, J., & Sciartelli, S. M. (2013). The power of successive relearning. *Educational Psychology Review, 25*(4), 523-548.
- Rosenshine, B., Meister, C., & Chapman, S. (1996). Teaching students to generate questions: A review of the intervention studies. *Review of Educational Research, 66*(2), 181-221.
- Schilit, B. N., Golovchinsky, G., & Price, M. N. (1998). Beyond paper: Supporting active reading with free form digital ink annotations. *CHI '98*, 249-256. https://doi.org/10.1145/274644.274680
- Schmidt, J. F. K. (2016). Niklas Luhmann's card index: Thinking tool, communication partner, publication machine. In A. Cevolini (Ed.), *Forgetting machines* (pp. 289-311). Brill.
- Umejima, K., Ibaraki, T., Yamazaki, T., & Sakai, K. L. (2021). Paper notebooks vs. mobile devices: Brain activation differences during memory retrieval. *Frontiers in Behavioral Neuroscience, 15*, 634158. https://doi.org/10.3389/fnbeh.2021.634158
