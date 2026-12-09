import QtQuick
import QtQuick.Controls
import QtQuick.Controls.Material
import QtQuick.Layouts

// Under a source's notes, for learning from the chosen entry rather than only
// keeping it: what your other notes and courses say about it (Elsewhere); your
// answer to a question, written before you look back and then compared with
// the passages of the source that answer it (A, and W for every open question
// in turn); a question of your own on it (N), which the Boox takes into its
// reviews; or a note of your own made from it (M). Answers go in the reading
// card (and to the Boox) and notes in the project, where Neovim, search and
// the map find them.
ScrollView {
    id: panel
    objectName: "learnPanel"
    property Item reading
    readonly property var src: reading.src
    readonly property var sel: reading.sel
    readonly property string selId: sel ? sel.id : ""

    property string mode: ""           // "", "answer", "ask" or "note"
    property var target: ({})          // what a new question is asked on: {page, highlight, passage}
    property bool walking: false
    property var walk: []
    property bool elsewhere: true
    property bool looked: false        // the source's passages are shown
    property string quote: ""
    property string made: ""
    property string doneNote: ""

    readonly property bool isQuestion: sel !== null && sel.kind === "question"
    // Close enough to be worth a look (cosine of the best passage), one per title: what you
    // wrote first, then a few of what you read (most of the index, so it gets a higher bar).
    function closest(list, bar, n) {
        return (list || []).filter((r, k, all) => r.sim >= bar && all.findIndex(x => x.title === r.title) === k).slice(0, n)
    }
    readonly property bool mine: backend.related.key === selId && elsewhere
    readonly property var relatedYours: mine ? closest(backend.related.yours, 0.35, 4) : []
    readonly property var relatedRead: mine ? closest(backend.related.read, 0.4, 3) : []
    readonly property var related: relatedYours.concat(relatedRead)
    readonly property bool relatedLoading: backend.related.key === selId && !!backend.related.searching
    // One row per block: a long block is several passages in the index.
    readonly property var found: backend.passages.key === selId
                                 ? (backend.passages.hits || []).filter((h, k, all) =>
                                       all.findIndex(x => x.page === h.page && x.block === h.block) === k) : []
    readonly property string gist: (reading.items.find(i => i.id === "before-gist") || {}).text || ""

    contentWidth: availableWidth
    clip: true

    // What an entry is about, as words to search with: its own, and what it
    // was written on (the passage, the printed block, the section; for a
    // question asked before reading, the source's title). A few words alone
    // ("how they do it") find anything.
    function queryOf(it) {
        if (!it || it.style === "unread" || !it.text) return ""
        if (it.kind === "highlight") return it.text
        const on = it.passage || it.context || (it.heading && it.heading !== "Before reading" ? it.heading : "")
        const few = (it.text + " " + on).split(/\s+/).filter(x => x).length < 12
        return [it.text, on, few ? src.title : ""].join(" ")
    }
    function firstWords(text, n) {
        const w = (text || "").split(/\s+/).filter(x => x)
        return w.slice(0, n).join(" ") + (w.length > n ? "…" : "")
    }

    Timer {
        id: later
        interval: 350
        onTriggered: if (panel.elsewhere && panel.sel && panel.mode === "")
                         backend.findRelated(panel.selId, panel.queryOf(panel.sel), panel.src.own || [])
    }
    onElsewhereChanged: if (elsewhere) later.restart()
    // Closing the panel hands the keys back to the page (a hidden field would keep them).
    onModeChanged: if (mode === "") {
        later.restart()
        if (holdsFocus()) reading.forceActiveFocus()
    }
    function holdsFocus() {
        for (let it = Window.activeFocusItem; it; it = it.parent)
            if (it === panel) return true
        return false
    }

    onSelIdChanged: {
        looked = false
        made = ""
        doneNote = ""
        reading.found = null
        if (walking && walk.indexOf(selId) >= 0) {
            fill()
        } else {
            walking = false
            mode = ""
        }
        later.restart()
    }

    // Your earlier answer, if any, to change; the cursor after it.
    function fill() {
        answer.text = sel ? (sel.answer || "") : ""
        answer.cursorPosition = answer.text.length
        Qt.callLater(() => answer.forceActiveFocus())
    }
    function startAnswer() {
        if (!isQuestion) return
        walking = false
        mode = "answer"
        looked = false
        fill()
    }
    // Every open question of this source in reading order, Before ones first.
    function startWalk() {
        const ids = reading.items.filter(i => i.kind === "question" && i.status === "open" && !i.known && !i.answered_here)
                                 .map(i => i.id)
        if (!ids.length) {
            mode = ""
            doneNote = qsTr("No open questions on this source.")
            return
        }
        walk = ids
        walking = true
        mode = "answer"
        looked = false
        if (selId === ids[0]) fill()
        else reading.choose(reading.items.findIndex(i => i.id === ids[0]))
    }
    // A question of yours on the chosen passage (or the chosen entry's page, or the page you're on).
    function startAsk() {
        walking = false
        const hid = !sel ? "" : sel.kind === "highlight" ? sel.id
                  : reading.items.some(i => i.kind === "highlight" && i.id === sel.parent) ? sel.parent : ""
        const h = hid ? reading.items.find(i => i.id === hid) : null
        target = { page: sel && sel.page > 0 ? sel.page : reading.pageNo, highlight: hid, passage: h ? h.text : "" }
        asking.text = ""
        mode = "ask"
        Qt.callLater(() => asking.forceActiveFocus())
    }
    function startNote() {
        if (!sel) return
        walking = false
        const own = sel.kind === "note" || sel.kind.startsWith("ink-") || sel.kind === "before"
        title.text = own || isQuestion ? firstWords(sel.text, 8) : ""
        words.text = isQuestion ? (sel.answer || "") : own ? sel.text : ""
        quote = sel.kind === "highlight" ? sel.text : (sel.passage || "")
        tags.text = (src.tags || []).join(", ")      // the reading card's: they connect the note on the map
        mode = "note"
        Qt.callLater(() => (title.text ? words : title).forceActiveFocus())
    }
    // The passages of this source that say most about the question.
    function look() {
        if (!sel) return
        looked = true
        backend.findPassages(selId, queryOf(sel), src.original || "")
    }
    function save() {
        if (mode === "answer" && answer.text.trim() !== "") {
            backend.answer(src.slug, selId, answer.text.trim())
            if (!looked) look()      // now compare what you wrote with what the source says
        } else if (mode === "ask" && asking.text.trim() !== "") {
            backend.askQuestion(src.slug, asking.text.trim(), target.page, target.highlight)
        } else if (mode === "note" && title.text.trim() !== "" && (words.text.trim() !== "" || quote !== "")) {
            backend.makeNote(src.slug, title.text.trim(), words.text.trim(), tags.text.trim(), sel.page || 0, quote)
        }
    }
    // On to the next question of the walk, keeping what you wrote.
    function next() {
        if (!walking) return
        if (answer.text.trim() !== "" && answer.text.trim() !== (sel.answer || "")) {
            backend.answer(src.slug, selId, answer.text.trim())
        }
        const k = walk.indexOf(selId)
        if (k < 0 || k + 1 >= walk.length) {
            walking = false
            mode = ""
            doneNote = qsTr("That was every open question. Your answers are in the reading card.")
            return
        }
        reading.choose(reading.items.findIndex(i => i.id === walk[k + 1]))
    }
    function close() {
        walking = false
        mode = ""
        if (holdsFocus()) reading.forceActiveFocus()
    }

    Connections {
        target: backend
        // The new question is chosen once the source has reloaded with it.
        function onAsked(id) {
            if (panel.mode === "ask") {
                reading.pending = id
                panel.mode = ""
            }
        }
        function onMadeChanged() {
            if (panel.mode === "note") {
                panel.made = backend.made
                panel.mode = ""
            }
        }
    }

    ColumnLayout {
        width: panel.availableWidth
        spacing: 6

        // ------------------------------------------------ Elsewhere
        ColumnLayout {
            visible: panel.mode === ""
            Layout.fillWidth: true
            spacing: 4

            Label {
                visible: panel.made !== ""
                text: qsTr("Made %1 · open it").arg(panel.made.split("/").slice(-2).join("/"))
                color: theme.accent
                font.pixelSize: 12
                font.underline: true
                MouseArea { anchors.fill: parent; cursorShape: Qt.PointingHandCursor; onClicked: backend.open(panel.made) }
            }
            Label {
                visible: panel.doneNote !== ""
                text: panel.doneNote
                color: theme.foreground
                wrapMode: Text.Wrap
                Layout.fillWidth: true
            }
            Label {
                visible: panel.doneNote !== "" && (panel.src.card || "") !== ""
                text: qsTr("Open the reading card")
                color: theme.accent
                font.pixelSize: 12
                font.underline: true
                MouseArea { anchors.fill: parent; cursorShape: Qt.PointingHandCursor; onClicked: backend.open(panel.src.card) }
            }

            SectionTitle {
                visible: panel.elsewhere && panel.sel !== null
                text: qsTr("Elsewhere in your notes")
                Layout.topMargin: 2
            }
            Label {
                visible: panel.elsewhere && panel.sel !== null && panel.related.length === 0
                text: panel.queryOf(panel.sel) === "" ? qsTr("Not read yet, so nothing to search with.")
                      : panel.relatedLoading ? qsTr("Looking…")
                      : backend.related.error ? backend.related.error
                      : qsTr("Nothing close in your other notes.")
                color: theme.muted
                font.pixelSize: 12
                wrapMode: Text.Wrap
                Layout.fillWidth: true
            }
            Label {
                visible: panel.relatedYours.length > 0 && panel.relatedRead.length > 0
                text: qsTr("What you wrote")
                color: theme.muted
                font.pixelSize: 11
            }
            Repeater {
                model: panel.relatedYours
                delegate: related
            }
            Label {
                visible: panel.relatedRead.length > 0
                text: qsTr("What you read")
                color: theme.muted
                font.pixelSize: 11
                Layout.topMargin: 4
            }
            Repeater {
                model: panel.relatedRead
                delegate: related
            }
            Component {
                id: related
                Rectangle {
                    id: hit
                    required property var modelData
                    readonly property var first: modelData.hits[0] || {}
                    Layout.fillWidth: true
                    implicitHeight: col.implicitHeight + 10
                    radius: Math.min(5, theme.radius)
                    color: over.hovered ? Qt.alpha(theme.selection, 0.5) : "transparent"
                    HoverHandler { id: over; cursorShape: Qt.PointingHandCursor }
                    // your chapters in the PDF you read them in, at the page
                    TapHandler { onTapped: hit.modelData.read ? backend.open(hit.modelData.read, 0, hit.first.page || 1)
                                                              : backend.open(hit.modelData.path, hit.first.line || 0, hit.first.page || 0) }
                    ColumnLayout {
                        id: col
                        anchors.left: parent.left
                        anchors.right: parent.right
                        anchors.verticalCenter: parent.verticalCenter
                        anchors.leftMargin: 6
                        anchors.rightMargin: 6
                        spacing: 1
                        Label {
                            text: hit.modelData.title
                            font.pixelSize: 13
                            font.weight: Font.DemiBold
                            color: theme.foreground
                            elide: Text.ElideRight
                            Layout.fillWidth: true
                        }
                        Label {
                            text: [hit.modelData.label, hit.first.page ? qsTr("p. %1").arg(hit.first.page) : "",
                                   hit.first.heading && !String(hit.first.heading).startsWith("p. ") ? hit.first.heading : ""]
                                  .filter(x => x).join(" · ")
                            font.pixelSize: 11
                            color: theme.accent
                            elide: Text.ElideRight
                            Layout.fillWidth: true
                        }
                        Label {
                            text: hit.first.snippet || ""
                            font.pixelSize: 12
                            color: theme.muted
                            wrapMode: Text.Wrap
                            maximumLineCount: 2
                            elide: Text.ElideRight
                            Layout.fillWidth: true
                        }
                    }
                }
            }
            Label {
                text: [panel.isQuestion ? qsTr("A answer") : "", qsTr("N ask"), panel.sel ? qsTr("M make it a note") : "",
                       qsTr("W after reading"), panel.elsewhere ? qsTr("L hide this") : qsTr("L elsewhere")]
                      .filter(x => x).join(" · ")
                color: theme.muted
                font.pixelSize: 11
                Layout.topMargin: 4
            }
        }

        // ------------------------------------------------ Your answer
        ColumnLayout {
            visible: panel.mode === "answer"
            Layout.fillWidth: true
            spacing: 6

            SectionTitle {
                text: panel.walking ? qsTr("After reading · %1 of %2").arg(panel.walk.indexOf(panel.selId) + 1).arg(panel.walk.length)
                                    : qsTr("Your answer")
                Layout.topMargin: 2
            }
            Label {
                visible: panel.walking && panel.gist !== ""
                text: qsTr("Before reading, you thought it was about: %1").arg(panel.gist)
                color: theme.muted
                font.pixelSize: 12
                font.italic: true
                wrapMode: Text.Wrap
                Layout.fillWidth: true
            }
            Label {
                text: panel.sel && panel.sel.text ? panel.sel.text : qsTr("Handwritten, not read yet")
                font.pixelSize: 15
                font.weight: Font.DemiBold
                font.italic: panel.sel !== null && panel.sel.style !== "typed"
                color: theme.foreground
                wrapMode: Text.Wrap
                Layout.fillWidth: true
            }
            Image {
                visible: panel.sel !== null && panel.sel.style === "unread" && (panel.sel.picture || "") !== ""
                source: visible ? backend.fileUrl(panel.sel.picture) : ""
                Layout.preferredWidth: Math.min(panel.availableWidth, 320)
                Layout.preferredHeight: implicitWidth ? Layout.preferredWidth * implicitHeight / implicitWidth : 0
                fillMode: Image.PreserveAspectFit
            }
            Label {
                visible: panel.sel !== null && (panel.sel.passage || "") !== ""
                text: "“" + (panel.sel ? panel.sel.passage : "") + "”"
                color: theme.muted
                font.pixelSize: 12
                wrapMode: Text.Wrap
                maximumLineCount: 3
                elide: Text.ElideRight
                Layout.fillWidth: true
            }
            TextArea {
                id: answer
                Layout.fillWidth: true
                Layout.preferredHeight: Math.max(110, implicitHeight)
                wrapMode: TextEdit.Wrap
                placeholderText: qsTr("In your own words, before you look back")
                Keys.onPressed: event => panel.key(event)
            }
            RowLayout {
                spacing: 4
                Button {
                    text: qsTr("Save (Ctrl+Enter)")
                    highlighted: true
                    enabled: answer.text.trim() !== ""
                    onClicked: panel.save()
                }
                Button {
                    text: qsTr("Look in the source (Ctrl+L)")
                    flat: true
                    visible: !panel.looked
                    onClicked: panel.look()
                }
                Button {
                    text: qsTr("Next (Ctrl+N)")
                    flat: true
                    visible: panel.walking
                    onClicked: panel.next()
                }
                Button {
                    text: qsTr("Close")
                    flat: true
                    onClicked: panel.close()
                }
            }

            // What the source says, to compare with what you wrote.
            SectionTitle {
                visible: panel.looked
                text: qsTr("Where the source answers it")
            }
            Label {
                visible: panel.looked && panel.found.length === 0
                text: backend.passages.searching ? qsTr("Looking…")
                      : (panel.src.original || "") === "" ? qsTr("The original PDF isn't known, so it can't be searched.")
                      : qsTr("Nothing found: is the PDF read yet (notes-ocr)?")
                color: theme.muted
                font.pixelSize: 12
                wrapMode: Text.Wrap
                Layout.fillWidth: true
            }
            Repeater {
                model: panel.looked ? panel.found : []
                delegate: Rectangle {
                    id: passage
                    required property var modelData
                    readonly property bool shown: reading.found !== null && reading.found.page === modelData.page
                                                  && reading.found.block === modelData.block
                    Layout.fillWidth: true
                    implicitHeight: pcol.implicitHeight + 10
                    radius: Math.min(5, theme.radius)
                    color: shown ? theme.selection : over2.hovered ? Qt.alpha(theme.selection, 0.5) : "transparent"
                    HoverHandler { id: over2; cursorShape: Qt.PointingHandCursor }
                    TapHandler { onTapped: reading.showFound(passage.modelData.page, passage.modelData.block) }
                    RowLayout {
                        id: pcol
                        anchors.left: parent.left
                        anchors.right: parent.right
                        anchors.verticalCenter: parent.verticalCenter
                        anchors.leftMargin: 4
                        anchors.rightMargin: 6
                        spacing: 8
                        Rectangle { Layout.preferredWidth: 3; Layout.fillHeight: true; color: theme.accent; opacity: 0.6 }
                        ColumnLayout {
                            Layout.fillWidth: true
                            spacing: 1
                            Label {
                                text: [passage.modelData.page ? qsTr("p. %1").arg(passage.modelData.page) : "",
                                       passage.modelData.heading && !String(passage.modelData.heading).startsWith("p. ")
                                       ? passage.modelData.heading : ""].filter(x => x).join(" · ")
                                font.pixelSize: 11
                                color: theme.accent
                                elide: Text.ElideRight
                                Layout.fillWidth: true
                            }
                            Label {
                                text: passage.modelData.snippet
                                font.pixelSize: 12
                                color: theme.foreground
                                wrapMode: Text.Wrap
                                maximumLineCount: passage.shown ? 12 : 3
                                elide: Text.ElideRight
                                Layout.fillWidth: true
                            }
                        }
                    }
                }
            }
        }

        // ------------------------------------------------ A question of yours
        ColumnLayout {
            visible: panel.mode === "ask"
            Layout.fillWidth: true
            spacing: 6

            SectionTitle {
                text: panel.target.highlight ? qsTr("Your question · on this passage")
                                             : qsTr("Your question · p. %1").arg(panel.target.page || 1)
                Layout.topMargin: 2
            }
            RowLayout {
                visible: (panel.target.passage || "") !== ""
                Layout.fillWidth: true
                spacing: 8
                Rectangle { Layout.preferredWidth: 3; Layout.fillHeight: true; color: theme.accent; opacity: 0.6 }
                Label {
                    text: "“" + (panel.target.passage || "") + "”"
                    color: theme.muted
                    font.pixelSize: 12
                    wrapMode: Text.Wrap
                    maximumLineCount: 4
                    elide: Text.ElideRight
                    Layout.fillWidth: true
                }
            }
            TextArea {
                id: asking
                Layout.fillWidth: true
                Layout.preferredHeight: Math.max(80, implicitHeight)
                wrapMode: TextEdit.Wrap
                placeholderText: qsTr("What do you want to find out?")
                Keys.onPressed: event => panel.key(event)
            }
            Label {
                text: qsTr("It goes to the Boox at the next sync, and into its reviews once answered.")
                color: theme.muted
                font.pixelSize: 11
                wrapMode: Text.Wrap
                Layout.fillWidth: true
            }
            RowLayout {
                spacing: 4
                Button {
                    text: qsTr("Ask (Ctrl+Enter)")
                    highlighted: true
                    enabled: asking.text.trim() !== ""
                    onClicked: panel.save()
                }
                Button {
                    text: qsTr("Cancel")
                    flat: true
                    onClicked: panel.close()
                }
            }
        }

        // ------------------------------------------------ Make it a note
        ColumnLayout {
            visible: panel.mode === "note"
            Layout.fillWidth: true
            spacing: 4

            SectionTitle {
                text: qsTr("Make it a note · into %1").arg((panel.src.community || "").toUpperCase())
                Layout.topMargin: 2
            }
            TextField {
                id: title
                Layout.fillWidth: true
                placeholderText: qsTr("Title")
                Keys.onPressed: event => panel.key(event)
            }
            TextArea {
                id: words
                Layout.fillWidth: true
                Layout.preferredHeight: Math.max(90, implicitHeight)
                wrapMode: TextEdit.Wrap
                placeholderText: qsTr("What it means, in your words")
                Keys.onPressed: event => panel.key(event)
            }
            RowLayout {
                visible: panel.quote !== ""
                Layout.fillWidth: true
                spacing: 8
                Rectangle { Layout.preferredWidth: 3; Layout.fillHeight: true; color: theme.accent; opacity: 0.6 }
                Label {
                    text: "“" + panel.quote + "”" + (panel.sel && panel.sel.page ? "  " + qsTr("p. %1").arg(panel.sel.page) : "")
                    color: theme.muted
                    font.pixelSize: 12
                    wrapMode: Text.Wrap
                    maximumLineCount: 4
                    elide: Text.ElideRight
                    Layout.fillWidth: true
                }
            }
            TextField {
                id: tags
                Layout.fillWidth: true
                placeholderText: qsTr("Tags, separated by commas")
                Keys.onPressed: event => panel.key(event)
            }
            RowLayout {
                spacing: 4
                Button {
                    text: qsTr("Make the note (Ctrl+Enter)")
                    highlighted: true
                    enabled: title.text.trim() !== "" && (words.text.trim() !== "" || panel.quote !== "")
                    onClicked: panel.save()
                }
                Button {
                    text: qsTr("Cancel")
                    flat: true
                    onClicked: panel.close()
                }
            }
        }
    }

    // Keys inside the text fields: Ctrl+Enter saves, Ctrl+L looks, Ctrl+N goes on, Escape closes.
    function key(event) {
        const ctrl = event.modifiers & Qt.ControlModifier
        if (ctrl && (event.key === Qt.Key_Return || event.key === Qt.Key_Enter)) {
            save()
        } else if (ctrl && event.key === Qt.Key_L && mode === "answer") {
            look()
        } else if (ctrl && event.key === Qt.Key_N && walking) {
            next()
        } else if (event.key === Qt.Key_Escape) {
            close()
        } else {
            return
        }
        event.accepted = true
    }
}
