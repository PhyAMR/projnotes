import QtQuick
import QtQuick.Controls
import QtQuick.Controls.Material
import QtQuick.Layouts

// The projects and what connects them: one dot per community (its size, the
// number of files), a line where two share tags (thicker for more). Files
// stay out of the picture; the chosen project lists them on the side.
Item {
    id: page
    objectName: "mapPage"
    signal searchFor(string text)

    property bool showArchived: false
    property string selected: ""
    property string hovered: ""
    property string tag: ""
    property string opened: ""   // a project whose own map is showing
    function openMap(slug) { opened = slug }

    readonly property var all: backend.map.communities || []
    readonly property var coms: all.filter(c => showArchived || c.status !== "archived")
    readonly property var byId: {
        const m = {}
        for (const c of coms) m[c.id] = c
        return m
    }
    readonly property var links: (backend.map.links || []).filter(l => byId[l.a] && byId[l.b])
    readonly property real maxSize: Math.max(1, ...coms.map(c => c.size))
    readonly property real maxWeight: Math.max(1, ...links.map(l => l.w))
    readonly property var sel: byId[selected] || null
    readonly property int hiddenCount: all.length - coms.length

    function colourOf(c) {
        if (c.status === "archived") return theme.muted
        if (c.colour >= 0) return theme.palette[c.colour % theme.palette.length]
        return c.status === "active" ? theme.foreground : theme.muted
    }
    function sizeOf(c) { return 14 + 34 * Math.sqrt(c.size / maxSize) }
    function hasTag(c, t) { return c.tags.some(x => x[0] === t) }
    function partners(id) {
        return links.filter(l => l.a === id || l.b === id)
                    .map(l => ({ other: byId[l.a === id ? l.b : l.a], w: l.w, tags: l.tags }))
                    .sort((x, y) => y.w - x.w)
    }
    // What stays bright: the chosen project and its partners, or the projects with the chosen tag.
    function lit(c) {
        if (tag !== "") return hasTag(c, tag)
        const focus = selected || hovered
        if (focus === "") return true
        return c.id === focus || links.some(l => (l.a === focus && l.b === c.id) || (l.b === focus && l.a === c.id))
    }
    function step(d) {
        const order = coms.slice().sort((x, y) => x.label.localeCompare(y.label))
        if (!order.length) return
        const i = order.findIndex(c => c.id === selected)
        selected = order[(i + d + order.length) % order.length].id
    }

    onSelectedChanged: { tag = ""; lines.requestPaint() }
    onHoveredChanged: lines.requestPaint()
    onTagChanged: lines.requestPaint()
    onLinksChanged: lines.requestPaint()
    Connections { target: theme; function onChanged() { lines.requestPaint() } }

    readonly property bool overview: page.visible && page.opened === "" && !win.typing
    Shortcut { sequence: "A"; enabled: page.overview; onActivated: page.showArchived = !page.showArchived }
    Shortcut { sequence: "Tab"; enabled: page.overview; onActivated: page.step(1) }
    Shortcut { sequence: "Shift+Tab"; enabled: page.overview; onActivated: page.step(-1) }
    Shortcut { sequences: ["Return", "Enter"]; enabled: page.overview && page.sel !== null
               onActivated: page.openMap(page.sel.slug) }
    Shortcut { sequence: "Escape"; enabled: page.overview; onActivated: { page.selected = ""; page.tag = "" } }

    CommunityMap {
        objectName: "communityMap"
        anchors.fill: parent
        visible: page.opened !== ""
        slug: page.opened
        onBack: page.opened = ""
        onSearchFor: text => page.searchFor(text)
    }

    RowLayout {
        anchors.fill: parent
        spacing: 0
        visible: page.opened === ""

        Item {
            id: area
            Layout.fillWidth: true
            Layout.fillHeight: true
            clip: true

            MouseArea { anchors.fill: parent; onClicked: { page.selected = ""; page.tag = "" } }

            Canvas {
                id: lines
                anchors.fill: parent
                onWidthChanged: requestPaint()
                onHeightChanged: requestPaint()
                onPaint: {
                    const ctx = getContext("2d")
                    ctx.reset()
                    for (const l of page.links) {
                        const a = page.byId[l.a], b = page.byId[l.b]
                        const focus = page.selected || page.hovered
                        const strong = focus !== "" && (l.a === focus || l.b === focus)
                        const dim = (focus !== "" && !strong) || page.tag !== ""
                        // theme.line, not muted: a theme's muted is often too faint to see
                        ctx.strokeStyle = strong ? theme.accent : theme.line
                        ctx.globalAlpha = strong ? 1 : dim ? 0.12 : 1
                        ctx.lineWidth = 1 + 4 * l.w / page.maxWeight
                        ctx.beginPath()
                        ctx.moveTo(a.x * width, a.y * height)
                        ctx.lineTo(b.x * width, b.y * height)
                        ctx.stroke()
                    }
                }
            }

            Repeater {
                model: page.coms
                delegate: Item {
                    id: node
                    required property var modelData
                    readonly property real d: page.sizeOf(modelData)
                    x: modelData.x * area.width - d / 2
                    y: modelData.y * area.height - d / 2
                    width: d
                    height: d
                    opacity: page.lit(modelData) ? (modelData.status === "archived" ? 0.5 : 1) : 0.18
                    Behavior on opacity { NumberAnimation { duration: 120 } }

                    Rectangle {
                        anchors.fill: parent
                        radius: width / 2
                        readonly property color c: page.colourOf(node.modelData)
                        color: node.modelData.status === "active" ? c : Qt.alpha(c, 0.25)
                        border.width: page.selected === node.modelData.id ? 3 : 1.5
                        border.color: page.selected === node.modelData.id ? theme.accent : c
                    }
                    Label {
                        anchors.top: parent.bottom
                        anchors.topMargin: 3
                        anchors.horizontalCenter: parent.horizontalCenter
                        text: node.modelData.label
                        font.pixelSize: page.selected === node.modelData.id ? 13 : 12
                        font.weight: page.selected === node.modelData.id ? Font.DemiBold : Font.Normal
                        color: theme.foreground
                        style: Text.Outline   // the lines pass under the name, not through it
                        styleColor: theme.background
                    }
                    MouseArea {
                        anchors.fill: parent
                        anchors.margins: -4
                        hoverEnabled: true
                        cursorShape: Qt.PointingHandCursor
                        onEntered: page.hovered = node.modelData.id
                        onExited: if (page.hovered === node.modelData.id) page.hovered = ""
                        onClicked: page.selected = page.selected === node.modelData.id ? "" : node.modelData.id
                        onDoubleClicked: page.openMap(node.modelData.slug)
                        ToolTip.visible: containsMouse && page.selected !== node.modelData.id
                        ToolTip.delay: 400
                        ToolTip.text: node.modelData.title + " · " + qsTr("%n files", "", node.modelData.size)
                    }
                }
            }

            Label {
                anchors.left: parent.left
                anchors.bottom: parent.bottom
                anchors.margins: 14
                text: qsTr("dot: files · line: tags two projects share · double-click: its own map")
                      + (page.hiddenCount ? " · " + qsTr("A shows %1 archived").arg(page.hiddenCount)
                                          : page.showArchived ? " · " + qsTr("A hides the archived") : "")
                      + (page.tag ? " · #" + page.tag : "")
                color: theme.muted
                font.pixelSize: 12
            }
            Label {
                anchors.centerIn: parent
                visible: page.all.length === 0
                text: backend.busy ? qsTr("drawing the map …") : qsTr("no projects found (notes-map --app-json)")
                color: theme.muted
            }
        }

        // The chosen project.
        Rectangle {
            Layout.preferredWidth: 360
            Layout.fillHeight: true
            visible: page.sel !== null
            color: theme.surface

            Flickable {
                anchors.fill: parent
                anchors.margins: 18
                contentHeight: side.implicitHeight
                clip: true
                ScrollBar.vertical: ScrollBar {}

                ColumnLayout {
                    id: side
                    width: parent.width
                    spacing: 10
                    readonly property var c: page.sel || ({ label: "", title: "", kind: "", status: "", size: 0, kinds: {}, tags: [], recent: [], slug: "", hub: "", nohub: true })

                    Label {
                        text: side.c.label
                        font.pixelSize: 24
                        font.weight: Font.DemiBold
                        color: theme.foreground
                    }
                    Label {
                        text: side.c.title
                        visible: side.c.title !== side.c.label
                        wrapMode: Text.Wrap
                        color: theme.muted
                        Layout.fillWidth: true
                    }
                    Label {
                        text: [side.c.kind, side.c.status, qsTr("%n files", "", side.c.size)].join(" · ")
                        color: theme.muted
                        font.pixelSize: 12
                    }
                    Label {
                        text: Object.keys(side.c.kinds).sort((a, b) => side.c.kinds[b] - side.c.kinds[a])
                                .map(k => side.c.kinds[k] + " " + k).join(" · ")
                        color: theme.muted
                        font.pixelSize: 12
                        wrapMode: Text.Wrap
                        Layout.fillWidth: true
                    }
                    RowLayout {
                        spacing: 6
                        Button {
                            text: qsTr("Map of it")
                            highlighted: true
                            onClicked: page.openMap(side.c.slug)
                        }
                        Button {
                            text: qsTr("Search in it")
                            flat: true
                            onClicked: page.searchFor("@" + side.c.slug + " ")
                        }
                        Button {
                            text: qsTr("Open its page")
                            flat: true
                            visible: !side.c.nohub && side.c.hub !== ""
                            onClicked: backend.open(side.c.hub)
                        }
                    }

                    SectionTitle { text: qsTr("Tags") }
                    Flow {
                        Layout.fillWidth: true
                        spacing: 6
                        Repeater {
                            model: side.c.tags
                            delegate: Rectangle {
                                required property var modelData
                                readonly property bool on: page.tag === modelData[0]
                                color: on ? theme.accent : theme.selection
                                radius: Math.min(10, theme.radius + 4)
                                width: chip.implicitWidth + 16
                                height: chip.implicitHeight + 8
                                Label {
                                    id: chip
                                    anchors.centerIn: parent
                                    text: "#" + modelData[0] + "  " + modelData[1]
                                    font.pixelSize: 12
                                    color: parent.on ? theme.accentForeground : theme.foreground
                                }
                                MouseArea {
                                    anchors.fill: parent
                                    cursorShape: Qt.PointingHandCursor
                                    onClicked: page.tag = parent.on ? "" : modelData[0]
                                }
                            }
                        }
                    }

                    SectionTitle { text: qsTr("Shares tags with") }
                    Repeater {
                        model: page.sel ? page.partners(page.sel.id) : []
                        delegate: ColumnLayout {
                            required property var modelData
                            Layout.fillWidth: true
                            spacing: 0
                            Label {
                                text: modelData.other.label
                                color: theme.foreground
                                font.weight: Font.DemiBold
                                MouseArea {
                                    anchors.fill: parent
                                    cursorShape: Qt.PointingHandCursor
                                    onClicked: page.selected = modelData.other.id
                                }
                            }
                            Label {
                                text: modelData.tags.map(t => "#" + t).join("  ")
                                color: theme.muted
                                font.pixelSize: 12
                                wrapMode: Text.Wrap
                                Layout.fillWidth: true
                            }
                        }
                    }

                    SectionTitle { text: qsTr("Recently changed") }
                    Repeater {
                        model: side.c.recent
                        delegate: Label {
                            required property var modelData
                            text: modelData.title
                            color: theme.foreground
                            elide: Text.ElideRight
                            Layout.fillWidth: true
                            MouseArea {
                                anchors.fill: parent
                                cursorShape: Qt.PointingHandCursor
                                onClicked: backend.open(modelData.path)
                            }
                        }
                    }
                }
            }
        }
    }
}
