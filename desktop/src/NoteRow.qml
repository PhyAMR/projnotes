import QtQuick
import QtQuick.Controls
import QtQuick.Layouts

// One entry of a source's notes. The style says how its text came to be:
// plain is what you typed, italic was read from your handwriting (its picture
// one click away, a dotted line under an unsure reading), questions are bold
// with their state (and your answer under them, when you wrote one in folio),
// a passage you marked is a quote with a bar.
Rectangle {
    id: row
    property var item: ({})
    property bool chosen: false
    property bool onPage: false
    signal clicked()
    signal picture(string path)

    readonly property string kind: item.kind || ""
    readonly property bool question: kind === "question"
    readonly property bool passage: kind === "highlight"
    readonly property bool done: question && (item.known || item.status === "answered" || item.status === "nothere"
                                              || !!item.answered_here)

    implicitHeight: body.implicitHeight + 14
    radius: Math.min(5, theme.radius)
    color: chosen ? theme.selection : onPage ? Qt.alpha(theme.selection, 0.4) : "transparent"

    RowLayout {
        id: body
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.verticalCenter: parent.verticalCenter
        anchors.leftMargin: row.passage ? 4 : 10
        anchors.rightMargin: 8
        spacing: 8

        // What kind of entry: a quote bar, a question's state, a dash for a note, a pen for ink.
        Item {
            Layout.preferredWidth: row.passage ? 3 : 26
            Layout.fillHeight: true
            Rectangle {
                visible: row.passage
                width: 3
                height: parent.height
                color: theme.accent
                opacity: 0.6
            }
            Label {
                visible: !row.passage
                anchors.top: parent.top
                text: row.question ? (row.item.known ? "✓" : row.item.status === "answered" || row.item.answered_here ? "(x)"
                                      : row.item.status === "nothere" ? "(–)" : "(?)")
                      : row.kind === "note" ? "–" : row.kind === "before" ? "·"
                      : row.kind.startsWith("ink-") ? "✎" : "·"
                font.family: "monospace"
                font.pixelSize: 12
                color: row.question && !row.done ? theme.accent : theme.muted
            }
        }

        ColumnLayout {
            Layout.fillWidth: true
            spacing: 2
            Label {
                Layout.fillWidth: true
                visible: row.kind.startsWith("ink-")
                text: row.item.parent + (row.item.heading && row.item.parent === "circled" ? ": " + row.item.heading : "")
                color: theme.muted
                font.pixelSize: 11
            }
            Image {
                visible: (row.item.crop || "") !== ""
                source: visible ? backend.fileUrl(row.item.crop) : ""
                Layout.preferredWidth: Math.min(220, implicitWidth)
                Layout.preferredHeight: Math.min(220, implicitWidth) * (implicitWidth ? implicitHeight / implicitWidth : 0)
                fillMode: Image.PreserveAspectFit
                MouseArea { anchors.fill: parent; onClicked: row.picture(row.item.crop) }
            }
            Label {
                Layout.fillWidth: true
                text: row.item.style === "unread" ? (row.item.text || qsTr("handwritten, not read yet"))
                      : row.passage ? "“" + row.item.text + "”" : row.item.text
                textFormat: Text.PlainText
                wrapMode: Text.Wrap
                maximumLineCount: row.passage && !row.chosen ? 3 : 40
                elide: Text.ElideRight
                font.italic: row.item.style === "read" || row.item.style === "unread"
                font.weight: row.question ? Font.DemiBold : Font.Normal
                font.pixelSize: row.passage ? 13 : 14
                font.underline: row.item.unsure
                color: row.item.style === "unread" || row.done || row.passage ? theme.muted : theme.foreground
                lineHeight: 1.1
            }
            // Your answer (in folio, or typed or read on the Boox), styled like the rest.
            Label {
                Layout.fillWidth: true
                visible: row.question && (row.item.answer || "") !== ""
                text: "↳ " + (row.item.answer || "")
                textFormat: Text.PlainText
                wrapMode: Text.Wrap
                maximumLineCount: row.chosen ? 30 : 2
                elide: Text.ElideRight
                font.italic: row.item.answer_style === "read"
                font.pixelSize: 13
                color: theme.foreground
                opacity: 0.85
            }
            Label {
                Layout.fillWidth: true
                readonly property var bits: [
                    row.item.page > 0 ? qsTr("p. %1").arg(row.item.page) : "",
                    row.item.unsure ? qsTr("unsure reading") : "",
                    row.question && row.item.known ? qsTr("known") : "",
                    row.question && row.item.answered_here ? qsTr("answered %1").arg(row.item.answered_here) : "",
                    row.item.origin === "laptop" ? qsTr("asked here") : "",
                    row.question && row.item.next_review ? qsTr("next review %1").arg(row.item.next_review) : "",
                    row.item.due ? qsTr("due") : ""
                ].filter(x => x)
                visible: bits.length > 0 || (row.item.picture || "") !== ""
                text: bits.join(" · ")
                color: theme.muted
                font.pixelSize: 11
                Label {
                    anchors.left: parent.left
                    anchors.leftMargin: parent.contentWidth + (parent.bits.length ? 10 : 0)
                    visible: (row.item.picture || "") !== ""
                    text: qsTr("see the ink")
                    color: theme.accent
                    font.pixelSize: 11
                    font.underline: true
                    MouseArea {
                        anchors.fill: parent
                        cursorShape: Qt.PointingHandCursor
                        onClicked: row.picture(row.item.picture)
                    }
                }
            }
        }
    }
    MouseArea {
        anchors.fill: parent
        z: -1
        onClicked: row.clicked()
    }
}
