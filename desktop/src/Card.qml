import QtQuick
import QtQuick.Controls
import QtQuick.Layouts

// A box on the Today page: a small heading, then what it holds.
Rectangle {
    id: card
    property string title
    default property alias content: inner.data

    Layout.fillWidth: true
    implicitHeight: inner.implicitHeight + 28
    color: theme.surface
    radius: Math.min(8, theme.radius)

    ColumnLayout {
        id: inner
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.top: parent.top
        anchors.margins: 14
        spacing: 6
        SectionTitle {
            text: card.title
            Layout.topMargin: 0
        }
    }
}
