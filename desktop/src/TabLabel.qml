import QtQuick
import QtQuick.Controls
import QtQuick.Layouts

// A page tab: its name, its key, what waits there, and a line under the current one.
Item {
    id: tab
    property string text
    property string key
    property int count: 0
    property bool current: false
    signal clicked()

    implicitWidth: row.implicitWidth + 24
    implicitHeight: 52

    RowLayout {
        id: row
        anchors.centerIn: parent
        spacing: 6
        Label {
            text: tab.text
            font.pixelSize: 15
            font.weight: tab.current ? Font.DemiBold : Font.Normal
            color: tab.current ? theme.foreground : theme.muted
        }
        Rectangle {
            visible: tab.count > 0
            color: tab.current ? theme.accent : theme.selection
            radius: Math.min(9, theme.radius + 4)
            implicitWidth: Math.max(20, badge.implicitWidth + 10)
            implicitHeight: 18
            Label {
                id: badge
                anchors.centerIn: parent
                text: tab.count
                font.pixelSize: 11
                color: tab.current ? theme.accentForeground : theme.foreground
            }
        }
        Label {
            text: tab.key
            font.pixelSize: 11
            color: theme.muted
            opacity: 0.7
        }
    }
    Rectangle {
        anchors.bottom: parent.bottom
        anchors.horizontalCenter: parent.horizontalCenter
        width: parent.width - 16
        height: 2
        color: theme.accent
        visible: tab.current
    }
    MouseArea {
        anchors.fill: parent
        cursorShape: Qt.PointingHandCursor
        onClicked: tab.clicked()
    }
}
