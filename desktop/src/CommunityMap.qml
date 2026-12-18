import QtQuick
import QtQuick.Controls
import QtQuick.Controls.Material
import QtQuick.Layouts

// One project's own map (notes-map --app-json --community): its topics as
// labels, laid out by how often they share a file, a line between two topics
// that share files (thicker for more), and each file among the topics it
// carries. Links written in the files are drawn too. Choosing a file draws
// lines to its closest files (shared tags, links); choosing a topic lights
// its files and its lines.
Item {
    id: cmap
    property string slug: ""
    signal back()
    signal searchFor(string text)

    readonly property var d: backend.communityMap.community === slug ? backend.communityMap : ({})
    readonly property var files: d.files || []
    readonly property var topics: d.topics || []
    readonly property int maxTopic: Math.max(1, ...topics.map(t => t.n))
    readonly property var topicAt: {
        const m = {}
        for (const t of topics) m[t.tag] = t
        return m
    }
    // Topics that share files: each keeps its three strongest, so the map
    // stays readable (notes-map lays them out with all of them).
    readonly property var topicLinks: {
        const all = (d.topic_links || []).filter(l => topicAt[l.a] && topicAt[l.b])
        const keep = new Set()
        for (const t of topics)
            all.filter(l => l.a === t.tag || l.b === t.tag).sort((x, y) => y.w - x.w).slice(0, 3)
               .forEach(l => keep.add(l))
        return all.filter(l => keep.has(l))
    }
    readonly property real maxLink: Math.max(1, ...topicLinks.map(l => l.w))
    // Links written in the files (a hub to its readings, a note to its PDF).
    readonly property var fileLinks: (d.links || []).filter(l => l[0] < files.length && l[1] < files.length)
    property int selected: -1
    property string tag: ""
    readonly property var sel: selected >= 0 && selected < files.length ? files[selected] : null
    // The chosen file's closest files: most tags in common for their number
    // (Jaccard), and the files it links to.
    readonly property var related: {
        if (!sel) return []
        const mine = new Set(sel.tags)
        const linked = new Set((d.links || []).filter(l => l[0] === selected || l[1] === selected)
                                               .map(l => l[0] === selected ? l[1] : l[0]))
        const out = []
        files.forEach((f, i) => {
            if (i === selected) return
            const shared = f.tags.filter(t => mine.has(t)).length
            const score = (shared ? shared / (mine.size + f.tags.length - shared) : 0) + (linked.has(i) ? 1 : 0)
            if (score > 0) out.push({ i: i, score: score, shared: f.tags.filter(t => mine.has(t)) })
        })
        return out.sort((a, b) => b.score - a.score).slice(0, 8)
    }
    readonly property var relatedSet: new Set(related.map(r => r.i))

    function colourOf(f) {
        const p = theme.palette
        return f.kind === "pdf" ? p[2 % p.length] : f.kind === "notebook" ? p[4 % p.length] : p[0]
    }
    function lit(f, i) {
        if (tag !== "") return f.tags.indexOf(tag) >= 0
        if (selected >= 0) return i === selected || relatedSet.has(i)
        return f.placed
    }

    onSlugChanged: { selected = -1; tag = ""; if (slug !== "") backend.loadCommunity(slug) }
    onSelectedChanged: lines.requestPaint()
    onTagChanged: lines.requestPaint()
    onFilesChanged: lines.requestPaint()
    onTopicLinksChanged: lines.requestPaint()
    Connections { target: theme; function onChanged() { lines.requestPaint() } }

    Shortcut { sequences: ["Backspace"]; enabled: cmap.visible && !win.typing; onActivated: cmap.back() }
    Shortcut { sequence: "Escape"; enabled: cmap.visible && !win.typing
               onActivated: cmap.selected >= 0 || cmap.tag !== "" ? (cmap.selected = -1, cmap.tag = "") : cmap.back() }
    Shortcut { sequences: ["Return", "Enter"]; enabled: cmap.visible && !win.typing && cmap.sel !== null
               onActivated: backend.open(cmap.sel.path) }

    RowLayout {
        anchors.fill: parent
        spacing: 0

        Item {
            id: area
            Layout.fillWidth: true
            Layout.fillHeight: true
            clip: true
            MouseArea { anchors.fill: parent; onClicked: { cmap.selected = -1; cmap.tag = "" } }

            Canvas {
                id: lines
                anchors.fill: parent
                onWidthChanged: requestPaint()
                onHeightChanged: requestPaint()
                onPaint: {
                    const ctx = getContext("2d")
                    ctx.reset()
                    const line = (ax, ay, bx, by) => {
                        ctx.beginPath()
                        ctx.moveTo(ax * width, ay * height)
                        ctx.lineTo(bx * width, by * height)
                        ctx.stroke()
                    }
                    // Topics that share files; a chosen topic's in the accent.
                    for (const l of cmap.topicLinks) {
                        const a = cmap.topicAt[l.a], b = cmap.topicAt[l.b]
                        const on = cmap.tag !== "" && (l.a === cmap.tag || l.b === cmap.tag)
                        ctx.strokeStyle = on ? theme.accent : theme.line
                        ctx.globalAlpha = on ? 1 : cmap.selected >= 0 || cmap.tag !== "" ? 0.15 : 1
                        ctx.lineWidth = 1 + 3 * l.w / cmap.maxLink
                        line(a.x, a.y, b.x, b.y)
                    }
                    // Links written in the files.
                    ctx.strokeStyle = theme.line
                    ctx.lineWidth = 1
                    for (const l of cmap.fileLinks) {
                        const a = cmap.files[l[0]], b = cmap.files[l[1]]
                        ctx.globalAlpha = cmap.selected >= 0 || cmap.tag !== "" ? 0.15 : 1
                        line(a.x, a.y, b.x, b.y)
                    }
                    if (!cmap.sel) return
                    ctx.strokeStyle = theme.accent
                    ctx.globalAlpha = 0.9
                    for (const r of cmap.related) {
                        const f = cmap.files[r.i]
                        ctx.lineWidth = 1 + 2 * Math.min(1, r.score)
                        ctx.beginPath()
                        ctx.moveTo(cmap.sel.x * width, cmap.sel.y * height)
                        ctx.lineTo(f.x * width, f.y * height)
                        ctx.stroke()
                    }
                }
            }

            // The files: a dot each, coloured by kind.
            Repeater {
                model: cmap.files
                delegate: Rectangle {
                    id: dot
                    required property var modelData
                    required property int index
                    readonly property bool chosen: cmap.selected === index
                    readonly property real s: chosen ? 14 : modelData.placed ? 9 : 6
                    x: modelData.x * area.width - s / 2
                    y: modelData.y * area.height - s / 2
                    width: s
                    height: s
                    radius: s / 2
                    color: cmap.colourOf(modelData)
                    border.width: chosen ? 2 : 0
                    border.color: theme.accent
                    opacity: cmap.lit(modelData, index) ? 1 : (cmap.selected >= 0 || cmap.tag !== "" ? 0.12 : 0.35)
                    MouseArea {
                        anchors.fill: parent
                        anchors.margins: -3
                        hoverEnabled: true
                        cursorShape: Qt.PointingHandCursor
                        onClicked: cmap.selected = dot.chosen ? -1 : dot.index
                        onDoubleClicked: backend.open(dot.modelData.path)
                        ToolTip.visible: containsMouse
                        ToolTip.delay: 250
                        ToolTip.text: dot.modelData.title + (dot.modelData.folder ? "  ·  " + dot.modelData.folder : "")
                    }
                }
            }

            // The topics, over the dots, sized by how many files carry them.
            Repeater {
                model: cmap.topics
                delegate: Label {
                    required property var modelData
                    readonly property bool on: cmap.tag === modelData.tag
                    x: Math.max(4, Math.min(area.width - width - 4, modelData.x * area.width - width / 2))
                    y: Math.max(4, modelData.y * area.height - height - 8)
                    text: modelData.tag
                    font.pixelSize: 11 + Math.round(7 * Math.sqrt(modelData.n / cmap.maxTopic))
                    font.weight: on ? Font.DemiBold : Font.Medium
                    color: on ? theme.accent : theme.foreground
                    opacity: cmap.selected >= 0 && !on ? 0.35 : 0.9
                    style: Text.Outline
                    styleColor: theme.background
                    MouseArea {
                        anchors.fill: parent
                        cursorShape: Qt.PointingHandCursor
                        onClicked: { cmap.selected = -1; cmap.tag = parent.on ? "" : modelData.tag }
                    }
                }
            }

            RowLayout {
                anchors.left: parent.left
                anchors.bottom: parent.bottom
                anchors.margins: 14
                spacing: 14
                Repeater {
                    model: [[qsTr("notes and chapters"), theme.palette[0]], [qsTr("PDFs"), theme.palette[2]],
                            [qsTr("notebooks"), theme.palette[4]]]
                    delegate: RowLayout {
                        required property var modelData
                        spacing: 5
                        Rectangle { width: 9; height: 9; radius: 4.5; color: modelData[1] }
                        Label { text: modelData[0]; color: theme.muted; font.pixelSize: 12 }
                    }
                }
                Label {
                    text: qsTr("line: topics that share files · outer ring: no topic yet · Backspace: all projects")
                    color: theme.muted
                    font.pixelSize: 12
                }
            }
            Label {
                anchors.centerIn: parent
                visible: cmap.files.length === 0
                text: backend.busy ? qsTr("drawing %1 …").arg(cmap.slug) : qsTr("no files in this project")
                color: theme.muted
            }
        }

        Rectangle {
            Layout.preferredWidth: 360
            Layout.fillHeight: true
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

                    Label {
                        text: "← " + qsTr("all projects")
                        color: theme.muted
                        font.pixelSize: 12
                        MouseArea { anchors.fill: parent; cursorShape: Qt.PointingHandCursor; onClicked: cmap.back() }
                    }
                    Label {
                        text: cmap.d.label || cmap.slug
                        font.pixelSize: 24
                        font.weight: Font.DemiBold
                        color: theme.foreground
                    }
                    Label {
                        text: qsTr("%n files", "", cmap.files.length) + " · " + qsTr("%1 on a topic").arg(cmap.files.filter(f => f.placed).length)
                        color: theme.muted
                        font.pixelSize: 12
                    }

                    // A file is chosen: what it is, its tags, its closest files.
                    ColumnLayout {
                        visible: cmap.sel !== null
                        Layout.fillWidth: true
                        spacing: 8
                        SectionTitle { text: qsTr("File") }
                        Label {
                            text: cmap.sel ? cmap.sel.title : ""
                            font.pixelSize: 16
                            font.weight: Font.DemiBold
                            wrapMode: Text.Wrap
                            color: theme.foreground
                            Layout.fillWidth: true
                        }
                        Label {
                            text: cmap.sel ? cmap.sel.kind + (cmap.sel.folder ? " · " + cmap.sel.folder : "") : ""
                            color: theme.muted
                            font.pixelSize: 12
                        }
                        Button {
                            text: qsTr("Open")
                            highlighted: true
                            onClicked: backend.open(cmap.sel.path)
                        }
                        Flow {
                            Layout.fillWidth: true
                            spacing: 6
                            Repeater {
                                model: cmap.sel ? cmap.sel.tags : []
                                delegate: Rectangle {
                                    required property string modelData
                                    color: theme.selection
                                    radius: Math.min(10, theme.radius + 4)
                                    width: t.implicitWidth + 14
                                    height: t.implicitHeight + 6
                                    Label { id: t; anchors.centerIn: parent; text: "#" + modelData; font.pixelSize: 12; color: theme.foreground }
                                    MouseArea {
                                        anchors.fill: parent
                                        cursorShape: Qt.PointingHandCursor
                                        onClicked: { cmap.selected = -1; cmap.tag = modelData }
                                    }
                                }
                            }
                        }
                        SectionTitle { text: qsTr("Closest files"); visible: cmap.related.length > 0 }
                        Repeater {
                            model: cmap.related
                            delegate: ColumnLayout {
                                required property var modelData
                                Layout.fillWidth: true
                                spacing: 0
                                Label {
                                    text: cmap.files[modelData.i].title
                                    color: theme.foreground
                                    elide: Text.ElideRight
                                    Layout.fillWidth: true
                                    MouseArea {
                                        anchors.fill: parent
                                        cursorShape: Qt.PointingHandCursor
                                        onClicked: cmap.selected = modelData.i
                                        onDoubleClicked: backend.open(cmap.files[modelData.i].path)
                                    }
                                }
                                Label {
                                    text: modelData.shared.map(t => "#" + t).join("  ") || qsTr("linked")
                                    color: theme.muted
                                    font.pixelSize: 11
                                    elide: Text.ElideRight
                                    Layout.fillWidth: true
                                }
                            }
                        }
                    }

                    // Nothing chosen: the topics, as a list.
                    ColumnLayout {
                        visible: cmap.sel === null
                        Layout.fillWidth: true
                        spacing: 4
                        SectionTitle { text: cmap.tag ? "#" + cmap.tag : qsTr("Topics") }
                        Label {
                            visible: cmap.tag !== ""
                            text: qsTr("%n files", "", cmap.files.filter(f => f.tags.indexOf(cmap.tag) >= 0).length)
                                  + " · " + qsTr("search for it")
                            color: theme.accent
                            font.pixelSize: 12
                            MouseArea {
                                anchors.fill: parent
                                cursorShape: Qt.PointingHandCursor
                                onClicked: cmap.searchFor("@" + cmap.slug + " " + cmap.tag)
                            }
                        }
                        Repeater {
                            model: cmap.tag !== "" ? cmap.files.map((f, i) => ({ f: f, i: i })).filter(x => x.f.tags.indexOf(cmap.tag) >= 0)
                                                   : []
                            delegate: Label {
                                required property var modelData
                                text: modelData.f.title
                                color: theme.foreground
                                elide: Text.ElideRight
                                Layout.fillWidth: true
                                MouseArea {
                                    anchors.fill: parent
                                    cursorShape: Qt.PointingHandCursor
                                    onClicked: cmap.selected = modelData.i
                                }
                            }
                        }
                        Repeater {
                            model: cmap.tag === "" ? cmap.topics : []
                            delegate: RowLayout {
                                required property var modelData
                                Layout.fillWidth: true
                                Label {
                                    text: "#" + modelData.tag
                                    color: theme.foreground
                                    Layout.fillWidth: true
                                    MouseArea {
                                        anchors.fill: parent
                                        cursorShape: Qt.PointingHandCursor
                                        onClicked: cmap.tag = modelData.tag
                                    }
                                }
                                Label { text: modelData.n; color: theme.muted; font.pixelSize: 12 }
                            }
                        }
                    }
                }
            }
        }
    }
}
