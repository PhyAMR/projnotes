import QtQuick
import QtQuick.Controls
import QtQuick.Layouts

// Every shortcut, by page (? or F1 shows it, Escape or a click closes it).
Rectangle {
    id: overlay
    signal close()
    color: Qt.alpha(theme.background, 0.88)
    focus: visible

    Keys.onEscapePressed: overlay.close()
    MouseArea { anchors.fill: parent; onClicked: overlay.close() }

    readonly property var groups: [
        [qsTr("Everywhere"), [
            ["1 2 3 4 · Ctrl+1…4", qsTr("Today, Reading, Search, Map")],
            ["/ · Ctrl+K", qsTr("Search")],
            ["F5 · Ctrl+R", qsTr("Load the page again")],
            ["? · F1", qsTr("These keys")],
            ["Q · Ctrl+Q", qsTr("Quit")]]],
        [qsTr("Search"), [
            ["↑ ↓", qsTr("Choose a result")],
            ["Enter", qsTr("Open it: a note in Neovim, a PDF (or your chapter's PDF) at its page")],
            ["Ctrl+E", qsTr("Edit the source of a chapter or report")],
            [qsTr("click a passage"), qsTr("Open that passage")],
            ["@pmls  +pdf  +notes  +mine", qsTr("Only one project, only PDFs, only notes, only your writing")],
            ["Escape · Escape", qsTr("Clear the query, then leave the field")]]],
        [qsTr("Map"), [
            ["A", qsTr("Show or hide archived projects")],
            ["Tab · Shift+Tab", qsTr("Next or previous project")],
            ["Enter · double-click", qsTr("The chosen project's own map: its topics and files")],
            ["Backspace · Escape", qsTr("Back to all projects")],
            ["Escape", qsTr("Clear the choice")]]],
        [qsTr("Today"), [
            ["R", qsTr("Carry on reading")],
            ["↑ ↓ · Enter", qsTr("Choose a question · go to its passage")],
            ["← →", qsTr("Open, due, answered, known, all")],
            ["F", qsTr("File what waits (Backspace: back)")]]],
        [qsTr("Filing"), [
            ["↑ ↓", qsTr("Choose an item")],
            ["Ctrl+Enter", qsTr("File it")],
            ["Ctrl+O", qsTr("Open it first")],
            ["Ctrl+L", qsTr("Later: until tomorrow (once)")],
            ["Ctrl+Delete", qsTr("Move it to the Trash")]]],
        [qsTr("Reading"), [
            ["J K · ↓ ↑", qsTr("Next or previous note; the PDF follows")],
            ["] [", qsTr("Next or previous page with notes")],
            ["O · Shift+O", qsTr("Next or previous open question")],
            ["P", qsTr("The picture of your ink for this note")],
            ["I", qsTr("Show or hide your ink on the pages")],
            ["V · E", qsTr("Open the PDF in the viewer · the sheet in Neovim")],
            ["A", qsTr("Answer the chosen question, then compare with the source")],
            ["W", qsTr("After reading: every open question in turn")],
            ["N", qsTr("Ask a question on the chosen passage (or the page)")],
            ["M", qsTr("Make the chosen entry a note of your own")],
            ["L", qsTr("Show or hide Elsewhere in your notes")],
            ["Ctrl+Enter · Ctrl+L · Ctrl+N", qsTr("Save · look in the source · next question")]]]
    ]

    Rectangle {
        anchors.centerIn: parent
        width: Math.min(parent.width - 48, 760)
        height: Math.min(parent.height - 48, grid.implicitHeight + 48)
        color: theme.surface
        radius: theme.radius
        border.color: theme.selection
        MouseArea { anchors.fill: parent }   // a click inside doesn't close it

        Flickable {
            anchors.fill: parent
            anchors.margins: 24
            contentHeight: grid.implicitHeight
            clip: true
            GridLayout {
                id: grid
                width: parent.width
                columns: 2
                columnSpacing: 32
                rowSpacing: 18
                Repeater {
                    model: overlay.groups
                    delegate: ColumnLayout {
                        required property var modelData
                        Layout.alignment: Qt.AlignTop
                        Layout.fillWidth: true
                        spacing: 6
                        Label {
                            text: modelData[0]
                            font.weight: Font.DemiBold
                            color: theme.accent
                        }
                        Repeater {
                            model: modelData[1]
                            delegate: RowLayout {
                                required property var modelData
                                spacing: 12
                                Label {
                                    text: modelData[0]
                                    font.family: "monospace"
                                    font.pixelSize: 12
                                    color: theme.foreground
                                    Layout.preferredWidth: 150
                                }
                                Label {
                                    text: modelData[1]
                                    color: theme.muted
                                    wrapMode: Text.Wrap
                                    Layout.fillWidth: true
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
