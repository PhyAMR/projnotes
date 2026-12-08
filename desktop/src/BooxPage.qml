import QtQuick
import QtQuick.Controls
import QtQuick.Controls.Material
import QtQuick.Layouts

// What you are reading on the Boox (notes-boox --json): each source, how far
// you are, and its questions (open ones first, with the passage they are on).
// Read only: the Boox writes all of it.
Item {
    id: page
    readonly property var b: backend.boox
    readonly property var sources: b.sources || []
    property int chosen: 0
    readonly property var current: chosen >= 0 && chosen < sources.length ? sources[chosen] : null

    Shortcut { sequences: ["Return", "Enter"]; enabled: page.visible && !win.typing && page.current && page.current.sheet !== ""
               onActivated: backend.open(page.current.sheet) }
    Shortcut { sequence: "Ctrl+O"; enabled: page.visible && page.current !== null && page.current.pdf !== ""
               onActivated: backend.open(page.current.pdf, 0, page.current.last_page) }
    Shortcut { sequence: "Down"; enabled: page.visible && !win.typing; onActivated: page.chosen = Math.min(page.sources.length - 1, page.chosen + 1) }
    Shortcut { sequence: "Up"; enabled: page.visible && !win.typing; onActivated: page.chosen = Math.max(0, page.chosen - 1) }

    Label {
        anchors.centerIn: parent
        visible: page.sources.length === 0
        text: backend.busy ? qsTr("reading what the Boox wrote …") : qsTr("Nothing on the Boox yet: notes-shelf add PDF puts a source on its shelf.")
        color: theme.muted
        font.pixelSize: 16
    }

    ColumnLayout {
        anchors.fill: parent
        anchors.margins: 18
        spacing: 12
        visible: page.sources.length > 0

        // The review state, as the Boox schedules it.
        RowLayout {
            spacing: 22
            Repeater {
                model: [[page.b.open || 0, qsTr("open")], [page.b.due || 0, qsTr("due for review")],
                        [page.b.answered || 0, qsTr("answered")], [page.b.known || 0, qsTr("known")]]
                delegate: ColumnLayout {
                    required property var modelData
                    spacing: 0
                    Label { text: modelData[0]; font.pixelSize: 26; font.weight: Font.DemiBold; color: theme.foreground }
                    Label { text: modelData[1]; color: theme.muted; font.pixelSize: 12 }
                }
            }
            Label {
                text: page.b.next_due ? qsTr("next review %1").arg(page.b.next_due) : ""
                color: theme.muted
                Layout.alignment: Qt.AlignBottom
            }
            Item { Layout.fillWidth: true }
        }
        Repeater {
            model: page.b.problems || []
            delegate: Label {
                required property string modelData
                text: "⚠ " + modelData
                color: theme.accent
                wrapMode: Text.Wrap
                Layout.fillWidth: true
            }
        }

        SplitView {
            Layout.fillWidth: true
            Layout.fillHeight: true

            ListView {
                id: list
                SplitView.preferredWidth: 360
                SplitView.minimumWidth: 260
                clip: true
                spacing: 6
                model: page.sources
                delegate: Rectangle {
                    id: src
                    required property var modelData
                    required property int index
                    width: ListView.view.width - 6
                    height: srcCol.implicitHeight + 20
                    radius: Math.min(6, theme.radius)
                    color: page.chosen === index ? theme.selection : theme.surface
                    ColumnLayout {
                        id: srcCol
                        anchors.fill: parent
                        anchors.margins: 10
                        spacing: 4
                        Label {
                            text: src.modelData.title
                            font.weight: Font.DemiBold
                            wrapMode: Text.Wrap
                            color: theme.foreground
                            Layout.fillWidth: true
                        }
                        Label {
                            text: src.modelData.community.toUpperCase() + (src.modelData.on_shelf ? "" : " · " + qsTr("off the shelf"))
                            color: theme.accent
                            font.pixelSize: 11
                        }
                        ProgressBar {
                            Layout.fillWidth: true
                            from: 0
                            to: Math.max(1, src.modelData.pages)
                            value: src.modelData.last_page
                        }
                        Label {
                            text: src.modelData.pages ? qsTr("p. %1 of %2, %3 seen").arg(src.modelData.last_page)
                                                            .arg(src.modelData.pages).arg(src.modelData.visited)
                                                      : qsTr("not opened yet")
                            color: theme.muted
                            font.pixelSize: 12
                        }
                        Label {
                            readonly property var qs: src.modelData.items.filter(i => i.kind === "question")
                            text: qsTr("%n open questions", "", qs.filter(i => i.status === "open").length)
                                  + " · " + (src.modelData.before ? qsTr("before ✓") : qsTr("before –"))
                                  + " · " + (src.modelData.after ? qsTr("after ✓") : qsTr("after –"))
                            color: theme.muted
                            font.pixelSize: 12
                        }
                    }
                    MouseArea { anchors.fill: parent; onClicked: page.chosen = src.index }
                }
            }

            Flickable {
                SplitView.fillWidth: true
                clip: true
                contentHeight: detail.implicitHeight + 20
                ScrollBar.vertical: ScrollBar {}
                ColumnLayout {
                    id: detail
                    x: 18
                    width: parent.width - 36
                    spacing: 10
                    visible: page.current !== null
                    readonly property var items: page.current
                        ? page.current.items.slice().sort((a, b) => (a.kind !== "question") - (b.kind !== "question")
                                                                   || (a.status !== "open") - (b.status !== "open") || a.page - b.page)
                        : []

                    RowLayout {
                        spacing: 8
                        Button {
                            text: qsTr("Open its sheet")
                            highlighted: true
                            enabled: page.current !== null && page.current.sheet !== ""
                            onClicked: backend.open(page.current.sheet)
                        }
                        Button {
                            text: qsTr("PDF at p. %1").arg(page.current ? page.current.last_page : 0)
                            flat: true
                            enabled: page.current !== null && page.current.pdf !== ""
                            onClicked: backend.open(page.current.pdf, 0, page.current.last_page)
                        }
                        Button {
                            text: qsTr("Your ink")
                            flat: true
                            visible: page.current !== null && (page.current.ink || "") !== ""
                            onClicked: backend.open(page.current.ink)
                            ToolTip.visible: hovered
                            ToolTip.text: qsTr("What the laptop read from your handwriting: writing, circles, arrows")
                        }
                        Button {
                            text: qsTr("Reading card")
                            flat: true
                            visible: page.current !== null && page.current.card !== ""
                            onClicked: backend.open(page.current.card)
                        }
                    }
                    Label {
                        visible: detail.items.length === 0
                        text: qsTr("No questions or notes on this source yet.")
                        color: theme.muted
                    }
                    Repeater {
                        model: detail.items
                        delegate: Rectangle {
                            required property var modelData
                            Layout.fillWidth: true
                            implicitHeight: q.implicitHeight + 20
                            color: theme.surface
                            radius: Math.min(6, theme.radius)
                            ColumnLayout {
                                id: q
                                anchors.fill: parent
                                anchors.margins: 10
                                spacing: 4
                                RowLayout {
                                    Layout.fillWidth: true
                                    Label {
                                        text: modelData.kind !== "question" ? "–"
                                              : modelData.status === "open" ? "(?)" : modelData.status === "answered" ? "(x)" : "(–)"
                                        font.family: "monospace"
                                        color: modelData.status === "open" ? theme.accent : theme.muted
                                    }
                                    Label {
                                        text: modelData.text
                                        font.italic: modelData.handwritten
                                        color: modelData.handwritten ? theme.muted : theme.foreground
                                        wrapMode: Text.Wrap
                                        Layout.fillWidth: true
                                    }
                                    Label {
                                        text: [modelData.where,
                                               modelData.answered ? qsTr("answered %1").arg(modelData.answered) : "",
                                               modelData.next_review ? qsTr("next review %1").arg(modelData.next_review) : "",
                                               modelData.due ? qsTr("due") : ""].filter(x => x).join(" · ")
                                        color: theme.muted
                                        font.pixelSize: 12
                                    }
                                }
                                Label {
                                    visible: modelData.passage !== ""
                                    text: "“" + modelData.passage + "”"
                                    color: theme.muted
                                    font.pixelSize: 12
                                    wrapMode: Text.Wrap
                                    Layout.fillWidth: true
                                    Layout.leftMargin: 30
                                }
                            }
                            MouseArea {
                                anchors.fill: parent
                                cursorShape: Qt.PointingHandCursor
                                onClicked: if (page.current.pdf !== "" && modelData.page > 0)
                                               backend.open(page.current.pdf, 0, modelData.page)
                            }
                        }
                    }
                }
            }
        }
    }
}
