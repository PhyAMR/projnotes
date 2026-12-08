import QtQuick
import QtQuick.Controls
import QtQuick.Controls.Material
import QtQuick.Layouts

ApplicationWindow {
    id: win
    width: 1200
    height: 780
    minimumWidth: 760
    minimumHeight: 480
    visible: true
    title: "Folio"
    color: theme.background

    Material.theme: theme.dark ? Material.Dark : Material.Light
    Material.accent: theme.accent
    Material.foreground: theme.foreground
    Material.background: theme.surface
    Material.roundedScale: theme.radius

    property int page: firstPage
    property bool helpVisible: false
    // While a text field has the focus, plain keys are typing, not shortcuts.
    readonly property bool typing: activeFocusItem !== null && activeFocusItem.cursorPosition !== undefined
                                   && activeFocusItem.readOnly !== true
    readonly property var loaded: ({})

    function show(i) {
        page = i
        if (i === 0) search.focusField()
        load(i, false)
    }
    // Each page loads its data the first time it is shown, and again on F5.
    function load(i, again) {
        if (!again && loaded[i]) return
        loaded[i] = true
        if (i === 1) backend.loadMap()
        else if (i === 2) backend.loadInbox()
        else if (i === 3) backend.loadBoox()
    }
    function searchFor(text) {
        show(0)
        search.setQuery(text)
    }

    Component.onCompleted: {
        show(page)
        backend.loadInbox()   // its count is on the tab
        backend.loadBoox()
        loaded[2] = loaded[3] = true
    }

    Shortcut { sequences: ["Ctrl+1", "Alt+1"]; context: Qt.ApplicationShortcut; onActivated: win.show(0) }
    Shortcut { sequences: ["Ctrl+2", "Alt+2"]; context: Qt.ApplicationShortcut; onActivated: win.show(1) }
    Shortcut { sequences: ["Ctrl+3", "Alt+3"]; context: Qt.ApplicationShortcut; onActivated: win.show(2) }
    Shortcut { sequences: ["Ctrl+4", "Alt+4"]; context: Qt.ApplicationShortcut; onActivated: win.show(3) }
    Shortcut { sequence: "1"; enabled: !win.typing; context: Qt.ApplicationShortcut; onActivated: win.show(0) }
    Shortcut { sequence: "2"; enabled: !win.typing; context: Qt.ApplicationShortcut; onActivated: win.show(1) }
    Shortcut { sequence: "3"; enabled: !win.typing; context: Qt.ApplicationShortcut; onActivated: win.show(2) }
    Shortcut { sequence: "4"; enabled: !win.typing; context: Qt.ApplicationShortcut; onActivated: win.show(3) }
    Shortcut { sequences: ["Ctrl+K", "Ctrl+F"]; context: Qt.ApplicationShortcut; onActivated: win.show(0) }
    Shortcut { sequence: "/"; enabled: !win.typing; context: Qt.ApplicationShortcut; onActivated: win.show(0) }
    Shortcut { sequences: ["F5", "Ctrl+R"]; context: Qt.ApplicationShortcut; onActivated: win.load(win.page, true) }
    Shortcut { sequence: "F1"; context: Qt.ApplicationShortcut; onActivated: win.helpVisible = !win.helpVisible }
    Shortcut { sequence: "?"; enabled: !win.typing; context: Qt.ApplicationShortcut; onActivated: win.helpVisible = !win.helpVisible }
    Shortcut { sequence: "Ctrl+Q"; context: Qt.ApplicationShortcut; onActivated: Qt.quit() }
    Shortcut { sequence: "Q"; enabled: !win.typing; context: Qt.ApplicationShortcut; onActivated: Qt.quit() }

    // Right-to-left languages mirror the window; the Translator sets the
    // application's layout direction.
    Item {
        anchors.fill: parent
        LayoutMirroring.enabled: Qt.application.layoutDirection === Qt.RightToLeft
        LayoutMirroring.childrenInherit: true

        ColumnLayout {
            anchors.fill: parent
            spacing: 0

            // The page tabs, with what waits on each.
            Rectangle {
                Layout.fillWidth: true
                Layout.preferredHeight: 52
                color: theme.surface
                RowLayout {
                    anchors.fill: parent
                    anchors.leftMargin: 18
                    anchors.rightMargin: 18
                    spacing: 6
                    Label {
                        text: "folio"
                        font.pixelSize: 20
                        font.weight: Font.DemiBold
                        color: theme.accent
                        Layout.rightMargin: 18
                    }
                    Repeater {
                        model: [qsTr("Search"), qsTr("Map"), qsTr("Inbox"), qsTr("Boox")]
                        delegate: TabLabel {
                            required property int index
                            required property string modelData
                            text: modelData
                            key: String(index + 1)
                            count: index === 2 ? (backend.inbox.items ? backend.inbox.items.length : 0)
                                 : index === 3 ? (backend.boox.open || 0) : 0
                            current: win.page === index
                            onClicked: win.show(index)
                        }
                    }
                    Item { Layout.fillWidth: true }
                    BusyIndicator {
                        running: backend.busy || backend.searching
                        visible: running
                        Layout.preferredWidth: 26
                        Layout.preferredHeight: 26
                    }
                    Label {
                        text: qsTr("? keys")
                        color: theme.muted
                        font.pixelSize: 12
                    }
                }
            }

            // Something went wrong: say what, until it is dismissed.
            Rectangle {
                Layout.fillWidth: true
                Layout.preferredHeight: errorText.implicitHeight + 20
                visible: backend.error !== ""
                color: Qt.alpha(theme.accent, 0.18)
                RowLayout {
                    anchors.fill: parent
                    anchors.leftMargin: 18
                    anchors.rightMargin: 8
                    Label {
                        id: errorText
                        text: backend.error
                        wrapMode: Text.Wrap
                        color: theme.foreground
                        Layout.fillWidth: true
                    }
                    ToolButton { text: "✕"; onClicked: backend.clearError() }
                }
            }

            StackLayout {
                Layout.fillWidth: true
                Layout.fillHeight: true
                currentIndex: win.page
                SearchPage { id: search; onShowMap: win.show(1) }
                MapPage { onSearchFor: text => win.searchFor(text) }
                InboxPage {}
                BooxPage {}
            }
        }

        // What just happened (filed, trashed …), for a few seconds.
        Rectangle {
            anchors.horizontalCenter: parent.horizontalCenter
            anchors.bottom: parent.bottom
            anchors.bottomMargin: 18
            visible: backend.status !== ""
            color: theme.selection
            radius: Math.min(6, theme.radius)
            width: statusText.implicitWidth + 32
            height: statusText.implicitHeight + 16
            Label {
                id: statusText
                anchors.centerIn: parent
                text: backend.status
                color: theme.foreground
            }
        }

        HelpOverlay {
            anchors.fill: parent
            visible: win.helpVisible
            onClose: win.helpVisible = false
        }
    }
}
