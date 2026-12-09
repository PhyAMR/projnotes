import QtQuick
import QtQuick.Controls
import QtQuick.Controls.Material
import QtQuick.Layouts
import QtQuick.Pdf

// One source as you read it: the PDF with your highlights and ink on it, and
// beside it everything written on it in reading order (notes-boox source):
// what you typed in plain text, what was read from your handwriting in italic
// (its picture one key away), questions in bold with their state. Choosing a
// note scrolls the PDF to its passage; scrolling the PDF brings its notes up.
// Under the notes, LearnPanel: what your other notes say about the chosen one,
// answering your questions, and making notes of your own.
Item {
    id: page
    objectName: "readingPage"

    readonly property var sources: backend.boox.sources || []
    property string slug: ""
    readonly property var src: backend.source.slug === slug ? backend.source : ({})
    readonly property var items: src.items || []
    property int current: -1
    property int pageNo: 1
    property bool showInk: true
    property string pictureShown: ""
    property var found: null              // {page, block}: a passage the search found, outlined on the PDF
    readonly property var sel: current >= 0 && current < items.length ? items[current] : null
    readonly property var counts: {
        const qs = items.filter(i => i.kind === "question")
        return { open: qs.filter(i => i.status === "open" && !i.answered_here).length, due: qs.filter(i => i.due).length,
                 read: items.filter(i => i.style === "read").length, unread: items.filter(i => i.style === "unread").length }
    }

    function open(s) { slug = s; current = -1; backend.loadSource(s) }
    // Open a source at one of its entries (from Today's questions), once it has loaded.
    property string pending: ""
    function openAt(s, id) {
        pending = id
        if (s === slug && items.length) jumpPending()
        else open(s)
    }
    function jumpPending() {
        if (!pending || src.slug !== slug || !items.length) return    // not loaded yet: keep waiting
        const i = items.findIndex(x => x.id === pending)
        pending = ""
        if (i >= 0) Qt.callLater(choose, i)
    }
    onItemsChanged: jumpPending()
    function choose(i) {
        if (i < 0 || i >= items.length) return
        current = i
        notes.positionViewAtIndex(i, ListView.Contain)
        const it = items[i]
        if (it.page > 0) pdf.show(it.page, it.y)
    }
    function step(d, test) {
        for (let i = current + d; i >= 0 && i < items.length; i += d)
            if (!test || test(items[i])) { choose(i); return }
    }
    // Scroll to a passage of the source, outlined (the layout's block box).
    function showFound(n, block) {
        found = { page: n, block: block }
        const box = ((src.boxes || {})[String(n)] || {})[String(block)]
        pdf.show(n, box ? box[1] : 0)
    }
    function pageStep(d) {
        const pages = [...new Set(items.filter(i => i.page > 0).map(i => i.page))].sort((a, b) => a - b)
        const next = d > 0 ? pages.find(p => p > pageNo) : pages.reverse().find(p => p < pageNo)
        if (next !== undefined) choose(items.findIndex(i => i.page === next))
    }

    Connections {
        target: backend
        function onBooxChanged() {
            if (page.slug === "" && page.sources.length)
                page.open(backend.boox.last || page.sources[0].slug)
        }
    }
    Component.onCompleted: if (sources.length) open(backend.boox.last || sources[0].slug)

    readonly property bool keys: page.visible && !win.typing
    Shortcut { sequences: ["J", "Down"]; enabled: page.keys; onActivated: page.step(1) }
    Shortcut { sequences: ["K", "Up"]; enabled: page.keys; onActivated: page.step(-1) }
    Shortcut { sequence: "]"; enabled: page.keys; onActivated: page.pageStep(1) }
    Shortcut { sequence: "["; enabled: page.keys; onActivated: page.pageStep(-1) }
    Shortcut { sequence: "O"; enabled: page.keys; onActivated: page.step(1, i => i.kind === "question" && i.status === "open") }
    Shortcut { sequence: "Shift+O"; enabled: page.keys; onActivated: page.step(-1, i => i.kind === "question" && i.status === "open") }
    Shortcut { sequence: "I"; enabled: page.keys; onActivated: page.showInk = !page.showInk }
    Shortcut { sequence: "P"; enabled: page.keys && page.sel !== null && (page.sel.picture || page.sel.crop)
               onActivated: page.pictureShown = page.pictureShown ? "" : (page.sel.picture || page.sel.crop) }
    Shortcut { sequence: "V"; enabled: page.keys && (page.src.pdf || "") !== ""; onActivated: backend.open(page.src.pdf, 0, page.pageNo) }
    Shortcut { sequence: "E"; enabled: page.keys && (page.src.sheet || "") !== ""; onActivated: backend.open(page.src.sheet) }
    Shortcut { sequence: "A"; enabled: page.keys && learn.isQuestion; onActivated: learn.startAnswer() }
    Shortcut { sequence: "M"; enabled: page.keys && page.sel !== null; onActivated: learn.startNote() }
    Shortcut { sequence: "N"; enabled: page.keys && !!page.src.slug; onActivated: learn.startAsk() }
    Shortcut { sequence: "W"; enabled: page.keys && page.items.length > 0; onActivated: learn.startWalk() }
    Shortcut { sequence: "L"; enabled: page.keys; onActivated: learn.elsewhere = !learn.elsewhere }
    Shortcut { sequence: "Escape"; enabled: page.keys && (page.pictureShown !== "" || learn.mode !== "")
               onActivated: page.pictureShown !== "" ? page.pictureShown = "" : learn.close() }

    Label {
        anchors.centerIn: parent
        visible: page.sources.length === 0
        text: qsTr("Nothing on the Boox yet: notes-shelf add PDF puts a source on its shelf.")
        color: theme.muted
        font.pixelSize: 16
    }

    ColumnLayout {
        anchors.fill: parent
        spacing: 0
        visible: page.sources.length > 0

        // Which source, where you are, what waits on it.
        Rectangle {
            Layout.fillWidth: true
            Layout.preferredHeight: 48
            color: theme.background
            RowLayout {
                anchors.fill: parent
                anchors.leftMargin: 14
                anchors.rightMargin: 14
                spacing: 12
                ComboBox {
                    id: picker
                    Layout.preferredWidth: Math.min(520, page.width * 0.4)
                    model: page.sources.map(s => s.community.toUpperCase() + " · " + s.title)
                    currentIndex: page.sources.findIndex(s => s.slug === page.slug)
                    onActivated: i => page.open(page.sources[i].slug)
                }
                Label {
                    text: page.src.pages ? qsTr("p. %1 of %2").arg(page.pageNo).arg(page.src.pages) : ""
                    color: theme.muted
                }
                Label {
                    text: [qsTr("%n open questions", "", page.counts.open),
                           page.counts.due ? qsTr("%1 due").arg(page.counts.due) : "",
                           page.counts.unread ? qsTr("%1 handwritten, not read yet").arg(page.counts.unread) : ""]
                          .filter(x => x).join(" · ")
                    color: theme.muted
                    font.pixelSize: 12
                    elide: Text.ElideRight
                    Layout.fillWidth: true
                }
                Button {
                    text: page.showInk ? qsTr("Ink: on") : qsTr("Ink: off")
                    flat: true
                    onClicked: page.showInk = !page.showInk
                }
                Button {
                    text: qsTr("Open in viewer")
                    flat: true
                    enabled: (page.src.pdf || "") !== ""
                    onClicked: backend.open(page.src.pdf, 0, page.pageNo)
                }
            }
        }

        SplitView {
            Layout.fillWidth: true
            Layout.fillHeight: true

            // The PDF, page under page, your highlights and ink on it.
            Rectangle {
                SplitView.fillWidth: true
                SplitView.minimumWidth: 320
                color: Qt.darker(theme.surface, 1.05)
                PdfDocument {
                    id: doc
                }
                // Set only once there is a PDF: an empty source makes QtPdf complain.
                Binding {
                    target: doc
                    property: "source"
                    when: (page.src.pdf || "") !== ""
                    value: backend.fileUrl(page.src.pdf || "")
                    restoreMode: Binding.RestoreNone      // keep the last PDF while the next source loads
                }
                ListView {
                    id: pdf
                    anchors.fill: parent
                    anchors.margins: 10
                    clip: true
                    spacing: 10
                    // Pages only once the list has a width: behind another tab the page is 0 wide, and
                    // pages of negative height make the ListView build every page, again and again.
                    model: doc.status === PdfDocument.Ready && width > 0 ? doc.pageCount : 0
                    cacheBuffer: 1200
                    ScrollBar.vertical: ScrollBar {}
                    readonly property real pageW: Math.max(width, 1)
                    function heightOf(i) {
                        const s = doc.pagePointSize(i)
                        return s.width > 0 ? pageW * s.height / s.width : pageW * 1.3
                    }
                    // Scroll so that a point of a page (y as a fraction) sits a third down the view.
                    function show(n, y) {
                        positionViewAtIndex(n - 1, ListView.Beginning)
                        contentY = Math.max(0, contentY + (y || 0) * heightOf(n - 1) - height / 3)
                    }
                    // The PDF loads after the notes: show the chosen entry once its pages exist.
                    onCountChanged: if (count > 0 && page.sel && page.sel.page > 0) Qt.callLater(show, page.sel.page, page.sel.y)
                    onContentYChanged: {
                        const i = indexAt(width / 2, contentY + height / 3)
                        if (i >= 0) page.pageNo = i + 1
                    }
                    delegate: Item {
                        id: pg
                        required property int index
                        width: pdf.pageW
                        height: pdf.heightOf(index)
                        readonly property int n: index + 1
                        Rectangle { anchors.fill: parent; color: "white" }
                        PdfPageImage {
                            anchors.fill: parent
                            document: doc
                            currentFrame: pg.index
                            sourceSize.width: pg.width * Screen.devicePixelRatio
                            asynchronous: true
                            fillMode: Image.PreserveAspectFit
                        }
                        // Highlights (and what the ink reader found), the chosen one stronger.
                        Repeater {
                            model: page.items.filter(it => it.page === pg.n && it.rects.length)
                            delegate: Repeater {
                                id: rectsOf
                                required property var modelData
                                model: modelData.rects
                                delegate: Rectangle {
                                    required property var modelData
                                    readonly property bool chosen: page.sel !== null && page.sel.id === rectsOf.modelData.id
                                    readonly property bool inkMark: rectsOf.modelData.kind.startsWith("ink-")
                                    visible: !inkMark || page.showInk
                                    x: modelData[0] * pg.width
                                    y: modelData[1] * pg.height
                                    width: (modelData[2] - modelData[0]) * pg.width
                                    height: (modelData[3] - modelData[1]) * pg.height
                                    color: inkMark ? "transparent" : Qt.alpha(theme.accent, chosen ? 0.42 : 0.2)
                                    border.width: inkMark && chosen ? 2 : 0
                                    border.color: theme.accent
                                }
                            }
                        }
                        // The passage the search found, to compare with your answer.
                        Rectangle {
                            readonly property var box: page.found && page.found.page === pg.n
                                                       ? ((page.src.boxes || {})[String(pg.n)] || {})[String(page.found.block)] : null
                            visible: !!box
                            x: box ? box[0] * pg.width - 4 : 0
                            y: box ? box[1] * pg.height - 4 : 0
                            width: box ? (box[2] - box[0]) * pg.width + 8 : 0
                            height: box ? (box[3] - box[1]) * pg.height + 8 : 0
                            color: "transparent"
                            border.width: 2
                            border.color: theme.accent
                            radius: Math.min(4, theme.radius)
                        }
                        // Your ink on this page.
                        Canvas {
                            anchors.fill: parent
                            visible: page.showInk
                            readonly property var strokes: (page.src.strokes || {})[String(pg.n)] || []
                            onStrokesChanged: requestPaint()
                            onWidthChanged: requestPaint()
                            onPaint: {
                                const ctx = getContext("2d")
                                ctx.reset()
                                ctx.strokeStyle = "#c8372d"
                                ctx.lineWidth = Math.max(1.2, width / 500)
                                ctx.lineCap = "round"
                                ctx.lineJoin = "round"
                                for (const s of strokes) {
                                    ctx.beginPath()
                                    ctx.moveTo(s[0] * width, s[1] * height)
                                    for (let i = 2; i < s.length; i += 2) ctx.lineTo(s[i] * width, s[i + 1] * height)
                                    ctx.stroke()
                                }
                            }
                        }
                        Label {
                            anchors.right: parent.right
                            anchors.bottom: parent.bottom
                            anchors.margins: 6
                            text: pg.n
                            color: "#888"
                            font.pixelSize: 11
                        }
                    }
                }
                Label {
                    anchors.centerIn: parent
                    visible: doc.status === PdfDocument.Error || (!!page.src.slug && !page.src.pdf)
                    text: qsTr("The PDF can't be shown (Qt's PDF module, from qt6-webengine, may be missing)")
                    color: theme.muted
                }
            }

            // Everything written on it, in reading order; under it, what to do with the chosen one.
            Rectangle {
                id: side
                SplitView.preferredWidth: Math.max(380, page.width * 0.36)
                SplitView.minimumWidth: 300
                color: theme.surface
                ColumnLayout {
                    anchors.fill: parent
                    anchors.margins: 12
                    spacing: 8
                    ListView {
                        id: notes
                        Layout.fillWidth: true
                        Layout.fillHeight: true
                        Layout.minimumHeight: 120
                        clip: true
                        spacing: 6
                        model: page.items
                        ScrollBar.vertical: ScrollBar {}
                        section.property: "heading"
                        section.criteria: ViewSection.FullString
                        section.delegate: Label {
                            required property string section
                            text: section
                            width: ListView.view.width
                            topPadding: 12
                            bottomPadding: 2
                            font.pixelSize: 11
                            font.weight: Font.DemiBold
                            font.capitalization: Font.AllUppercase
                            color: theme.accent
                            elide: Text.ElideRight
                        }
                        delegate: NoteRow {
                            required property var modelData
                            required property int index
                            width: ListView.view.width
                            item: modelData
                            chosen: page.current === index
                            onPage: modelData.page === page.pageNo
                            onClicked: page.choose(index)
                            onPicture: path => page.pictureShown = path
                        }
                        footer: Label {
                            width: ListView.view.width
                            visible: page.items.length === 0 && !!page.src.slug
                            text: qsTr("Nothing written on this source yet.")
                            color: theme.muted
                            topPadding: 20
                        }
                    }
                    Rectangle {
                        Layout.fillWidth: true
                        Layout.preferredHeight: 1
                        color: theme.selection
                        visible: learn.visible
                    }
                    LearnPanel {
                        id: learn
                        reading: page
                        Layout.fillWidth: true
                        Layout.preferredHeight: Math.min(contentHeight, side.height * (mode !== "" ? 0.68 : 0.42))
                        visible: page.sel !== null || mode !== "" || doneNote !== ""
                        // Opening it shrinks the list: keep the chosen entry in sight.
                        onHeightChanged: if (page.current >= 0) Qt.callLater(notes.positionViewAtIndex, page.current, ListView.Contain)
                    }
                }
            }
        }
    }

    // The picture of your ink (from the backup), or the printed part you circled.
    Rectangle {
        anchors.fill: parent
        visible: page.pictureShown !== ""
        color: Qt.alpha(theme.background, 0.85)
        MouseArea { anchors.fill: parent; onClicked: page.pictureShown = "" }
        Rectangle {
            anchors.centerIn: parent
            width: Math.min(parent.width - 60, shown.implicitWidth + 32)
            height: Math.min(parent.height - 60, shown.implicitHeight + 32)
            color: "white"
            radius: Math.min(6, theme.radius)
            Image {
                id: shown
                anchors.fill: parent
                anchors.margins: 16
                fillMode: Image.PreserveAspectFit
                source: page.pictureShown ? backend.fileUrl(page.pictureShown) : ""
            }
        }
        Label {
            anchors.bottom: parent.bottom
            anchors.horizontalCenter: parent.horizontalCenter
            anchors.bottomMargin: 18
            text: qsTr("your ink, as written on the Boox · P or Escape closes")
            color: theme.muted
        }
    }
}
