import QtQuick
import QtQuick.Controls
import QtQuick.Controls.Material
import QtQuick.Layouts

// What to do now: carry on reading, the reviews that are due, what waits to be
// filed; and every question you asked, open ones first, each a key away from
// its passage on the Reading page.
Item {
    id: today
    objectName: "todayPage"
    signal read(string slug, string id)

    property bool filing: false
    property string filter: "open"
    readonly property var b: backend.boox
    readonly property var qs: b.questions || []
    readonly property var last: (b.sources || []).find(s => s.slug === b.last) || (b.sources || [])[0] || null
    readonly property var inboxItems: backend.inbox.items || []
    readonly property var autoFiled: backend.inbox.auto || []
    readonly property var filters: [
        ["open", qsTr("Open")], ["due", qsTr("Due")], ["answered", qsTr("Answered")], ["known", qsTr("Known")],
        ["all", qsTr("All")]]
    function matches(q, f) {
        // Answered in folio counts as answered, though the Boox still has it open.
        return f === "all" || (f === "due" ? q.due : f === "known" ? q.known
                : f === "answered" ? (q.status === "answered" || !!q.answered_here) && !q.known
                : q.status === "open" && !q.answered_here)
    }
    readonly property var shown: qs.filter(q => matches(q, filter))
        .sort((x, y) => x.title.localeCompare(y.title) || x.page - y.page)

    readonly property bool keys: today.visible && !today.filing && !win.typing
    Shortcut { sequence: "Down"; enabled: today.keys; onActivated: questions.incrementCurrentIndex() }
    Shortcut { sequence: "Up"; enabled: today.keys; onActivated: questions.decrementCurrentIndex() }
    Shortcut { sequences: ["Return", "Enter"]; enabled: today.keys && questions.currentIndex >= 0 && questions.currentIndex < today.shown.length
               onActivated: { const q = today.shown[questions.currentIndex]; today.read(q.source, q.id) } }
    Shortcut { sequence: "Right"; enabled: today.keys; onActivated: today.step(1) }
    Shortcut { sequence: "Left"; enabled: today.keys; onActivated: today.step(-1) }
    Shortcut { sequence: "F"; enabled: today.keys && today.inboxItems.length > 0; onActivated: today.filing = true }
    Shortcut { sequence: "R"; enabled: today.keys && today.last !== null; onActivated: today.read(today.last.slug, "") }
    Shortcut { sequences: ["Backspace", "Escape"]; enabled: today.visible && today.filing && !win.typing
               onActivated: today.filing = false }
    function step(d) {
        const i = filters.findIndex(f => f[0] === filter)
        filter = filters[(i + d + filters.length) % filters.length][0]
    }

    StackLayout {
        anchors.fill: parent
        currentIndex: today.filing ? 1 : 0

        RowLayout {
            spacing: 0

            // What to do now.
            Flickable {
                Layout.preferredWidth: 400
                Layout.fillHeight: true
                contentHeight: cards.implicitHeight + 36
                clip: true
                ColumnLayout {
                    id: cards
                    x: 18
                    y: 18
                    width: parent.width - 36
                    spacing: 14

                    Card {
                        title: qsTr("Carry on reading")
                        visible: today.last !== null
                        Label {
                            text: today.last ? today.last.title : ""
                            font.pixelSize: 16
                            font.weight: Font.DemiBold
                            wrapMode: Text.Wrap
                            color: theme.foreground
                            Layout.fillWidth: true
                        }
                        Label {
                            text: today.last ? [today.last.community.toUpperCase(),
                                                today.last.pages ? qsTr("p. %1 of %2").arg(today.last.last_page).arg(today.last.pages) : "",
                                                qsTr("%n open questions", "", today.qs.filter(q => q.source === today.last.slug && q.status === "open" && !q.answered_here).length)]
                                               .filter(x => x).join(" · ") : ""
                            color: theme.muted
                            font.pixelSize: 12
                        }
                        Button {
                            text: qsTr("Read (R)")
                            highlighted: true
                            onClicked: today.read(today.last.slug, "")
                        }
                    }

                    Card {
                        title: qsTr("Reviews")
                        Label {
                            text: (today.b.due || 0) > 0 ? qsTr("%1 due: the Boox asks them, at most %2 a day").arg(today.b.due).arg(today.b.per_day || 20)
                                  : today.b.next_due ? qsTr("Nothing due; next on %1").arg(today.b.next_due)
                                  : qsTr("Nothing to review yet: answer a question and it comes back on a schedule.")
                            wrapMode: Text.Wrap
                            color: theme.foreground
                            Layout.fillWidth: true
                        }
                        Label {
                            text: qsTr("%1 open · %2 answered · %3 known").arg(today.b.open || 0).arg(today.b.answered || 0).arg(today.b.known || 0)
                            color: theme.muted
                            font.pixelSize: 12
                        }
                    }

                    Card {
                        title: qsTr("To file")
                        Label {
                            text: today.inboxItems.length ? qsTr("%n items waiting", "", today.inboxItems.length) : qsTr("Nothing waits.")
                            color: theme.foreground
                        }
                        Repeater {
                            model: today.inboxItems.slice(0, 4)
                            delegate: Label {
                                required property var modelData
                                text: "· " + modelData.title
                                elide: Text.ElideRight
                                color: theme.muted
                                font.pixelSize: 12
                                Layout.fillWidth: true
                            }
                        }
                        Button {
                            visible: today.inboxItems.length > 0
                            text: qsTr("File them (F)")
                            onClicked: today.filing = true
                        }
                    }

                    // Free notes from the Boox that were filed without asking: check each once.
                    Card {
                        title: qsTr("Filed by itself")
                        visible: today.autoFiled.length > 0
                        Label {
                            text: qsTr("Free notes from the Boox whose place was clear. Keep them, or put one back in the inbox.")
                            wrapMode: Text.Wrap
                            color: theme.muted
                            font.pixelSize: 12
                            Layout.fillWidth: true
                        }
                        Repeater {
                            model: today.autoFiled
                            delegate: ColumnLayout {
                                required property var modelData
                                Layout.fillWidth: true
                                spacing: 2
                                Label {
                                    text: modelData.title
                                    font.weight: Font.DemiBold
                                    wrapMode: Text.Wrap
                                    color: theme.foreground
                                    Layout.fillWidth: true
                                    MouseArea { anchors.fill: parent; cursorShape: Qt.PointingHandCursor; onClicked: backend.open(modelData.path) }
                                }
                                Label {
                                    text: "→ " + modelData.community.toUpperCase() + " · " + modelData.tags.map(t => "#" + t).join(" ")
                                    color: theme.muted
                                    font.pixelSize: 12
                                    wrapMode: Text.Wrap
                                    Layout.fillWidth: true
                                }
                                RowLayout {
                                    spacing: 4
                                    Button { text: qsTr("Keep"); flat: true; onClicked: backend.keepAuto(modelData.path) }
                                    Button { text: qsTr("Back to the inbox"); flat: true; onClicked: backend.undoAuto(modelData.path) }
                                }
                            }
                        }
                    }
                }
            }

            Rectangle { Layout.preferredWidth: 1; Layout.fillHeight: true; color: theme.selection }

            // Every question you asked.
            ColumnLayout {
                Layout.fillWidth: true
                Layout.fillHeight: true
                Layout.margins: 18
                spacing: 8
                RowLayout {
                    spacing: 4
                    Label {
                        text: qsTr("Your questions")
                        font.pixelSize: 18
                        font.weight: Font.DemiBold
                        color: theme.foreground
                        Layout.rightMargin: 14
                    }
                    Repeater {
                        model: today.filters
                        delegate: Button {
                            required property var modelData
                            readonly property int n: today.qs.filter(q => today.matches(q, modelData[0])).length
                            text: modelData[1] + " " + n
                            flat: today.filter !== modelData[0]
                            highlighted: today.filter === modelData[0]
                            onClicked: today.filter = modelData[0]
                        }
                    }
                    Item { Layout.fillWidth: true }
                    Label { text: qsTr("← → filter · Enter: to its passage"); color: theme.muted; font.pixelSize: 11 }
                }
                ListView {
                    id: questions
                    Layout.fillWidth: true
                    Layout.fillHeight: true
                    clip: true
                    spacing: 4
                    model: today.shown
                    currentIndex: 0
                    highlightMoveDuration: 0
                    ScrollBar.vertical: ScrollBar {}
                    section.property: "title"
                    section.delegate: Label {
                        required property string section
                        text: section
                        width: ListView.view.width
                        topPadding: 12
                        bottomPadding: 4
                        font.pixelSize: 11
                        font.weight: Font.DemiBold
                        font.capitalization: Font.AllUppercase
                        color: theme.accent
                        elide: Text.ElideRight
                    }
                    delegate: ColumnLayout {
                        id: qrow
                        required property var modelData
                        required property int index
                        width: ListView.view.width
                        spacing: 0
                        NoteRow {
                            Layout.fillWidth: true
                            item: qrow.modelData
                            chosen: questions.currentIndex === qrow.index
                            onClicked: questions.currentIndex = qrow.index
                            onPicture: path => today.read(qrow.modelData.source, qrow.modelData.id)
                            MouseArea {
                                anchors.fill: parent
                                z: -2
                                onDoubleClicked: today.read(qrow.modelData.source, qrow.modelData.id)
                            }
                        }
                        Label {
                            visible: qrow.modelData.passage !== ""
                            text: "“" + qrow.modelData.passage + "”"
                            color: theme.muted
                            font.pixelSize: 12
                            elide: Text.ElideRight
                            maximumLineCount: 2
                            wrapMode: Text.Wrap
                            Layout.fillWidth: true
                            Layout.leftMargin: 44
                            Layout.bottomMargin: 4
                        }
                    }
                    footer: Label {
                        width: ListView.view.width
                        visible: today.shown.length === 0
                        text: today.filter === "due" ? qsTr("Nothing due.") : qsTr("No questions here yet.")
                        color: theme.muted
                        topPadding: 20
                    }
                }
            }
        }

        // Filing, inside Today; Backspace goes back.
        ColumnLayout {
            spacing: 0
            Label {
                text: "← " + qsTr("Today")
                color: theme.muted
                padding: 12
                MouseArea { anchors.fill: parent; cursorShape: Qt.PointingHandCursor; onClicked: today.filing = false }
            }
            InboxPage {
                Layout.fillWidth: true
                Layout.fillHeight: true
            }
        }
    }
}
