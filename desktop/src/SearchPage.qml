import QtQuick
import QtQuick.Controls
import QtQuick.Controls.Material
import QtQuick.Layouts

// Search by meaning and by words, as you type (notes-search). Results are
// files; the chosen one shows its best passages, and each opens where it is:
// your chapters and reports in the PDF you read them in, at the page (Enter),
// or in their source to edit (Ctrl+E). +mine keeps to your own writing.
Item {
    id: page
    signal showMap()

    function focusField() { field.forceActiveFocus(); field.selectAll() }
    function setQuery(text) { field.text = text; field.forceActiveFocus(); field.cursorPosition = text.length }
    function openHit(r, h) {
        if (!r) return
        h = h || (r.hits && r.hits.length ? r.hits[0] : {})
        if (r.read) backend.open(r.read, 0, h.page || 1)        // read where you read it
        else backend.open(r.path, h.line || 0, h.page || 0)
    }
    // The source of a chapter or report, at the passage, to edit.
    function editHit(r, h) {
        if (!r) return
        h = h || (r.hits && r.hits.length ? r.hits[0] : {})
        backend.open(r.path, h.line || 0, r.read ? 0 : h.page || 0)
    }
    readonly property var current: list.currentIndex >= 0 && list.currentIndex < backend.results.length
                                   ? backend.results[list.currentIndex] : null

    Timer { id: debounce; interval: 120; onTriggered: backend.search(field.text) }
    Connections {
        target: backend
        function onResultsChanged() { list.currentIndex = backend.results.length ? 0 : -1 }
    }

    ColumnLayout {
        anchors.fill: parent
        anchors.margins: 18
        spacing: 8

        TextField {
            id: field
            Layout.fillWidth: true
            font.pixelSize: 18
            placeholderText: qsTr("Search notes, books and PDFs: a question, a few words, @pmls +pdf +mine")
            onTextChanged: debounce.restart()
            Keys.onDownPressed: list.incrementCurrentIndex()
            Keys.onUpPressed: list.decrementCurrentIndex()
            Keys.onReturnPressed: page.openHit(page.current)
            Keys.onEnterPressed: page.openHit(page.current)
            Keys.onPressed: event => {
                if (event.key === Qt.Key_E && (event.modifiers & Qt.ControlModifier)) {
                    page.editHit(page.current)
                    event.accepted = true
                }
            }
            // Escape clears the query; on an empty field it leaves it, so plain keys (2, ?, Q) work.
            Keys.onEscapePressed: text === "" ? page.forceActiveFocus() : text = ""
        }
        Label {
            text: field.text.trim() === "" ? ""
                  : backend.results.length ? qsTr("%n results", "", backend.results.length) + " · " + backend.searchInfo
                  : backend.searching ? qsTr("searching …") : qsTr("nothing found") + (backend.searchInfo ? " · " + backend.searchInfo : "")
            color: theme.muted
            font.pixelSize: 12
        }

        // Before typing: what it can do.
        ColumnLayout {
            visible: field.text.trim() === ""
            Layout.fillWidth: true
            Layout.fillHeight: true
            Layout.topMargin: 24
            spacing: 10
            Label {
                text: qsTr("Ask in your own words: it finds by meaning as well as by the words, and forgives typos.")
                color: theme.muted
                wrapMode: Text.Wrap
                Layout.fillWidth: true
            }
            Repeater {
                model: ["why are large ecosystems unstable", "+mine birth death master equation",
                        "@qic teleportation with a noisy Bell pair", "condtional entropy chain rule"]
                delegate: Label {
                    required property string modelData
                    text: "→  " + modelData
                    color: theme.foreground
                    font.pixelSize: 15
                    MouseArea {
                        anchors.fill: parent
                        cursorShape: Qt.PointingHandCursor
                        onClicked: page.setQuery(modelData)
                    }
                }
            }
            Item { Layout.fillHeight: true }
        }

        SplitView {
            visible: field.text.trim() !== ""
            Layout.fillWidth: true
            Layout.fillHeight: true
            orientation: Qt.Horizontal

            ListView {
                id: list
                SplitView.preferredWidth: page.width * 0.46
                SplitView.minimumWidth: 300
                clip: true
                model: backend.results
                currentIndex: -1
                keyNavigationWraps: false
                highlightMoveDuration: 0
                ScrollBar.vertical: ScrollBar {}
                delegate: Rectangle {
                    id: row
                    required property var modelData
                    required property int index
                    width: ListView.view.width - 8
                    height: col.implicitHeight + 16
                    radius: Math.min(4, theme.radius)
                    color: ListView.isCurrentItem ? theme.selection : "transparent"
                    ColumnLayout {
                        id: col
                        anchors.left: parent.left
                        anchors.right: parent.right
                        anchors.verticalCenter: parent.verticalCenter
                        anchors.leftMargin: 10
                        anchors.rightMargin: 10
                        spacing: 2
                        RowLayout {
                            Layout.fillWidth: true
                            // Yours or what you read: your writing in the theme's colour, the rest muted.
                            Label {
                                text: row.modelData.role === "material" ? qsTr("read") : row.modelData.role === "transcript"
                                      ? qsTr("said") : qsTr("yours")
                                font.pixelSize: 10
                                font.weight: row.modelData.role === "yours" ? Font.DemiBold : Font.Normal
                                color: row.modelData.role === "yours" ? theme.accent : theme.muted
                                Layout.preferredWidth: 30
                            }
                            Label {
                                text: row.modelData.title
                                font.pixelSize: 14
                                font.weight: Font.DemiBold
                                elide: Text.ElideRight
                                color: theme.foreground
                                Layout.fillWidth: true
                            }
                            Label {
                                text: row.modelData.label
                                font.pixelSize: 12
                                color: theme.accent
                            }
                        }
                        Label {
                            readonly property var h: row.modelData.hits[0]
                            text: (h.heading && !h.heading.match(/^p\. \d+$/) ? h.heading + " · " : "") + where(h)
                            font.pixelSize: 12
                            color: theme.muted
                            elide: Text.ElideRight
                            Layout.fillWidth: true
                            Layout.leftMargin: 34
                        }
                        Label {
                            text: row.modelData.hits[0].snippet
                            font.pixelSize: 12
                            color: theme.foreground
                            opacity: 0.8
                            wrapMode: Text.Wrap
                            maximumLineCount: 2
                            elide: Text.ElideRight
                            Layout.fillWidth: true
                            Layout.leftMargin: 34
                        }
                    }
                    MouseArea {
                        anchors.fill: parent
                        onClicked: { list.currentIndex = row.index; field.forceActiveFocus() }
                        onDoubleClicked: page.openHit(row.modelData)
                    }
                }
            }

            // The chosen file: its passages, each opening where it is.
            Flickable {
                SplitView.fillWidth: true
                clip: true
                contentHeight: detail.implicitHeight + 24
                ScrollBar.vertical: ScrollBar {}
                ColumnLayout {
                    id: detail
                    visible: page.current !== null
                    x: 16
                    width: parent.width - 32
                    spacing: 10
                    Label {
                        text: page.current ? page.current.title : ""
                        font.pixelSize: 20
                        font.weight: Font.DemiBold
                        wrapMode: Text.Wrap
                        color: theme.foreground
                        Layout.fillWidth: true
                        Layout.topMargin: 6
                    }
                    Label {
                        text: !page.current ? "" : (page.current.read || page.current.path).replace(/^\/home\/[^/]+/, "~")
                        font.pixelSize: 11
                        color: theme.muted
                        wrapMode: Text.WrapAnywhere
                        Layout.fillWidth: true
                    }
                    Label {
                        visible: page.current !== null && !!page.current.stale
                        text: qsTr("Edited since this PDF was made: render it to read the new text.")
                        font.pixelSize: 11
                        color: theme.accent
                        wrapMode: Text.Wrap
                        Layout.fillWidth: true
                    }
                    RowLayout {
                        spacing: 8
                        Button {
                            text: page.current && page.current.read ? qsTr("Read (Enter)") : qsTr("Open")
                            highlighted: true
                            onClicked: page.openHit(page.current)
                        }
                        Button {
                            text: qsTr("Edit the source (Ctrl+E)")
                            flat: true
                            visible: page.current !== null && !!page.current.read
                            onClicked: page.editHit(page.current)
                        }
                        Button {
                            text: qsTr("Only in %1").arg(page.current ? page.current.label : "")
                            flat: true
                            visible: page.current !== null && field.text.indexOf("@") < 0
                            onClicked: page.setQuery("@" + page.current.community + " " + field.text.trim())
                        }
                    }
                    Repeater {
                        model: page.current ? page.current.hits : []
                        delegate: Rectangle {
                            required property var modelData
                            Layout.fillWidth: true
                            implicitHeight: hit.implicitHeight + 20
                            color: hitArea.containsMouse ? theme.selection : theme.surface
                            radius: Math.min(6, theme.radius)
                            ColumnLayout {
                                id: hit
                                anchors.fill: parent
                                anchors.margins: 10
                                spacing: 4
                                Label {
                                    text: (modelData.heading && !modelData.heading.match(/^p\. \d+$/) ? modelData.heading + " · " : "") + where(modelData)
                                    color: theme.accent
                                    font.pixelSize: 12
                                    wrapMode: Text.Wrap
                                    Layout.fillWidth: true
                                }
                                Label {
                                    text: modelData.snippet
                                    color: theme.foreground
                                    wrapMode: Text.Wrap
                                    textFormat: Text.PlainText
                                    lineHeight: 1.15
                                    Layout.fillWidth: true
                                }
                            }
                            MouseArea {
                                id: hitArea
                                anchors.fill: parent
                                hoverEnabled: true
                                cursorShape: Qt.PointingHandCursor
                                onClicked: page.openHit(page.current, modelData)
                            }
                        }
                    }
                }
            }
        }
    }

    function where(h) {
        if (!h) return ""
        if (h.page) return qsTr("p. %1").arg(h.page) + (h.block ? " · " + qsTr("block %1").arg(h.block) : "")
        return h.line ? qsTr("line %1").arg(h.line) : ""
    }
}
