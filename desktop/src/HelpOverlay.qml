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
            ["1 2 3 4 · Ctrl+1…4", qsTr("Search, Map, Inbox, Boox")],
            ["/ · Ctrl+K", qsTr("Search")],
            ["F5 · Ctrl+R", qsTr("Load the page again")],
            ["? · F1", qsTr("These keys")],
            ["Q · Ctrl+Q", qsTr("Quit")]]],
        [qsTr("Search"), [
            ["↑ ↓", qsTr("Choose a result")],
            ["Enter", qsTr("Open it: a note in Neovim, a PDF at its page")],
            [qsTr("click a passage"), qsTr("Open that passage")],
            ["@pmls  +pdf  +notes", qsTr("Only one project, only PDFs, only notes")],
            ["Escape · Escape", qsTr("Clear the query, then leave the field")]]],
        [qsTr("Map"), [
            ["A", qsTr("Show or hide archived projects")],
            ["Tab · Shift+Tab", qsTr("Next or previous project")],
            ["Enter · double-click", qsTr("The chosen project's own map: its topics and files")],
            ["Backspace · Escape", qsTr("Back to all projects")],
            ["Escape", qsTr("Clear the choice")]]],
        [qsTr("Inbox"), [
            ["↑ ↓", qsTr("Choose an item")],
            ["Ctrl+Enter", qsTr("File it")],
            ["Ctrl+O", qsTr("Open it first")],
            ["Ctrl+L", qsTr("Later: until tomorrow (once)")],
            ["Ctrl+Delete", qsTr("Move it to the Trash")]]],
        [qsTr("Boox"), [
            ["Enter", qsTr("Open the source's sheet")],
            ["Ctrl+O", qsTr("Open the PDF where you stopped")]]]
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
