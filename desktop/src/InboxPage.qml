import QtQuick
import QtQuick.Controls
import QtQuick.Controls.Material
import QtQuick.Layouts

// What waits to be filed (notes-file --json): Downloads PDFs, inbox notes, Boox
// captures. Each gets a project, a kind (PDFs), tags and a name, and notes-file
// moves it; or it goes to the Trash, or waits until tomorrow (once).
Item {
    id: page
    readonly property var items: backend.inbox.items || []
    readonly property var communities: (backend.inbox.communities || []).slice()
        .sort((a, b) => (a.status !== "active") - (b.status !== "active") || a.label.localeCompare(b.label))
    readonly property var current: list.currentIndex >= 0 && list.currentIndex < items.length ? items[list.currentIndex] : null
    readonly property bool isPdf: current !== null && current.kind === "pdf"
    property string guessed: ""
    property bool confirmTrash: false
    property bool appending: false        // add it to an existing note instead of making a new one
    // What notes-file --suggest found for the current item (projects, tags, folders, notes it could join).
    readonly property var sug: current ? (backend.suggestions[current.path] || null) : null
    readonly property string chosenSlug: community.currentIndex >= 0 ? communities[community.currentIndex].slug : ""
    // Folders for the chosen project: the usual place first (empty: notes-file decides), then the suggestions.
    readonly property var folderChoices: [""].concat(sug && sug.folders && sug.folders[chosenSlug] ? sug.folders[chosenSlug] : [])
    readonly property var noteChoices: sug && sug.notes ? sug.notes : []

    function tagList() {
        return tags.text.split(",").map(t => t.trim().toLowerCase()).filter(t => t !== "")
    }
    readonly property string problem: {
        if (!current) return ""
        if (community.currentIndex < 0) return qsTr("Choose a project")
        const com = communities[community.currentIndex]
        const own = [com.slug.toLowerCase(), com.label.toLowerCase()]
        if (!tagList().some(t => own.indexOf(t) < 0)) return qsTr("At least one tag that isn't the project's name: tags connect projects")
        return ""
    }
    function fill() {
        confirmTrash = false
        guessed = ""
        appending = false
        folder.currentIndex = 0
        if (!current) return
        // From the item itself: isPdf may still hold the previous item's value in this handler.
        const pdf = current.kind === "pdf"
        tags.text = current.tags.join(", ")
        name.text = pdf ? current.file_name : current.title
        kind.currentIndex = Math.max(0, (backend.inbox.pdf_kinds || []).indexOf(current.pdf_kind))
        card.checked = pdf && current.pdf_kind === "papers"
        community.currentIndex = communities.findIndex(c => c.slug === current.guess)
        backend.suggest(current.path)
        applySuggestion()
    }
    // Take what the search suggests where nothing was chosen yet: the project, the tags.
    function applySuggestion() {
        if (!current || !sug) return
        const top = (sug.communities || [])[0]
        if (top && community.currentIndex < 0) {
            community.currentIndex = communities.findIndex(c => c.slug === top.slug)
            guessed = top.slug
        }
        // Tags only when the guess is sure: plausible wrong tags would slip through unread.
        if (sug.confident && tagList().length === 0 && (sug.tags || []).length)
            tags.text = sug.tags.slice(0, 3).join(", ")
    }
    function fileIt() {
        if (!current || problem !== "") return
        const append = appending && noteChoices.length ? noteChoices[Math.max(0, joinNote.currentIndex)].path : ""
        backend.fileItem(current.path, communities[community.currentIndex].slug, isPdf ? kind.currentText : "",
                         tagList().join(", "), name.text, card.checked, append ? "" : folderChoices[folder.currentIndex] || "",
                         append)
    }

    onCurrentChanged: fill()
    Connections {
        target: backend
        function onCommunityGuessed(path, slug) {
            if (page.current && page.current.path === path && community.currentIndex < 0) {
                community.currentIndex = page.communities.findIndex(c => c.slug === slug)
                page.guessed = slug
            }
        }
        function onSuggestionsChanged() { page.applySuggestion() }
        function onInboxChanged() {
            if (list.currentIndex >= page.items.length) list.currentIndex = page.items.length - 1
            if (list.currentIndex < 0 && page.items.length) list.currentIndex = 0
            page.fill()
        }
    }

    Shortcut { sequences: ["Ctrl+Return", "Ctrl+Enter"]; enabled: page.visible; onActivated: page.fileIt() }
    Shortcut { sequence: "Ctrl+O"; enabled: page.visible && page.current !== null; onActivated: backend.open(page.current.path) }
    Shortcut { sequence: "Ctrl+L"; enabled: page.visible && page.current !== null && page.current.can_later
               onActivated: backend.laterItem(page.current.path) }
    Shortcut { sequence: "Ctrl+Delete"; enabled: page.visible && page.current !== null
               onActivated: page.confirmTrash ? backend.trashItem(page.current.path) : page.confirmTrash = true }
    Shortcut { sequence: "Down"; enabled: page.visible && !win.typing; onActivated: list.incrementCurrentIndex() }
    Shortcut { sequence: "Up"; enabled: page.visible && !win.typing; onActivated: list.decrementCurrentIndex() }

    Label {
        anchors.centerIn: parent
        visible: page.items.length === 0
        text: backend.busy ? qsTr("reading the inbox …") : qsTr("Nothing waits to be filed.")
        color: theme.muted
        font.pixelSize: 16
    }

    SplitView {
        anchors.fill: parent
        visible: page.items.length > 0

        ListView {
            id: list
            SplitView.preferredWidth: 380
            SplitView.minimumWidth: 260
            clip: true
            model: page.items
            currentIndex: 0
            highlightMoveDuration: 0
            ScrollBar.vertical: ScrollBar {}
            header: Label {
                text: qsTr("%n items waiting", "", page.items.length)
                color: theme.muted
                font.pixelSize: 12
                padding: 14
            }
            delegate: Rectangle {
                id: row
                required property var modelData
                required property int index
                width: ListView.view.width
                height: rowCol.implicitHeight + 16
                color: ListView.isCurrentItem ? theme.selection : "transparent"
                ColumnLayout {
                    id: rowCol
                    anchors.left: parent.left
                    anchors.right: parent.right
                    anchors.verticalCenter: parent.verticalCenter
                    anchors.leftMargin: 14
                    anchors.rightMargin: 10
                    spacing: 2
                    RowLayout {
                        Layout.fillWidth: true
                        Label {
                            text: row.modelData.kind === "pdf" ? "PDF" : row.modelData.kind
                            font.pixelSize: 10
                            color: theme.accent
                            Layout.preferredWidth: 34
                        }
                        Label {
                            text: row.modelData.title
                            elide: Text.ElideRight
                            color: theme.foreground
                            font.weight: Font.DemiBold
                            Layout.fillWidth: true
                        }
                    }
                    Label {
                        text: row.modelData.name
                        elide: Text.ElideMiddle
                        color: theme.muted
                        font.pixelSize: 11
                        Layout.fillWidth: true
                        Layout.leftMargin: 38
                    }
                }
                MouseArea { anchors.fill: parent; onClicked: list.currentIndex = row.index }
            }
        }

        Flickable {
            SplitView.fillWidth: true
            clip: true
            contentHeight: form.implicitHeight + 36
            ScrollBar.vertical: ScrollBar {}

            ColumnLayout {
                id: form
                x: 22
                y: 18
                width: parent.width - 44
                spacing: 10
                visible: page.current !== null

                Label {
                    text: page.current ? page.current.title : ""
                    font.pixelSize: 20
                    font.weight: Font.DemiBold
                    wrapMode: Text.Wrap
                    color: theme.foreground
                    Layout.fillWidth: true
                }
                Label {
                    text: page.current ? page.current.meta : ""
                    visible: text !== ""
                    color: theme.muted
                    wrapMode: Text.Wrap
                    Layout.fillWidth: true
                }
                Rectangle {
                    Layout.fillWidth: true
                    Layout.preferredHeight: Math.min(220, preview.implicitHeight + 20)
                    color: theme.surface
                    radius: Math.min(6, theme.radius)
                    ScrollView {
                        anchors.fill: parent
                        anchors.margins: 10
                        clip: true
                        Label {
                            id: preview
                            width: form.width - 20
                            text: page.current ? (page.current.preview || qsTr("(empty)")) : ""
                            textFormat: Text.PlainText
                            wrapMode: Text.Wrap
                            font.family: "monospace"
                            font.pixelSize: 12
                            color: theme.foreground
                            opacity: 0.85
                        }
                    }
                }

                GridLayout {
                    columns: 2
                    columnSpacing: 14
                    rowSpacing: 4
                    Layout.fillWidth: true

                    Label { text: qsTr("Project"); color: theme.muted }
                    ComboBox {
                        id: community
                        Layout.fillWidth: true
                        model: page.communities.map(c => (c.title && c.title.startsWith(c.label) ? c.title
                                                          : c.label + (c.title && c.title !== c.label ? " — " + c.title : ""))
                                                         + (c.status !== "active" ? " (" + c.status + ")" : ""))
                        currentIndex: -1
                        displayText: currentIndex < 0 ? qsTr("choose …") : currentText
                    }
                    Item { width: 1; visible: page.guessed !== "" }
                    Label {
                        visible: page.guessed !== ""
                        text: (page.sug && page.sug.confident ? qsTr("guessed from what your notes say about it")
                                                               : qsTr("a guess, not sure: check it"))
                              + (page.sug && page.sug.communities.length > 1
                                 ? " · " + qsTr("also: %1").arg(page.sug.communities.slice(1, 3).map(c => c.label).join(", ")) : "")
                        color: page.sug && !page.sug.confident ? theme.accent : theme.muted
                        font.pixelSize: 11
                        wrapMode: Text.Wrap
                        Layout.fillWidth: true
                    }

                    Label { text: qsTr("Kind"); color: theme.muted; visible: page.isPdf }
                    ComboBox {
                        id: kind
                        visible: page.isPdf
                        Layout.fillWidth: true
                        model: backend.inbox.pdf_kinds || []
                        onActivated: card.checked = currentText === "papers"
                    }

                    Label { text: qsTr("Tags"); color: theme.muted }
                    TextField {
                        id: tags
                        Layout.fillWidth: true
                        placeholderText: qsTr("comma separated: bayesian inference, mcmc")
                    }
                    Item { width: 1 }
                    Flow {
                        Layout.fillWidth: true
                        spacing: 6
                        Repeater {
                            // The vocabulary's tags that start like the word being typed.
                            model: {
                                const parts = tags.text.split(",")
                                const word = parts[parts.length - 1].trim().toLowerCase()
                                const have = page.tagList()
                                return word.length < 2 ? [] : (backend.inbox.vocabulary || [])
                                    .filter(t => t.indexOf(word) >= 0 && have.indexOf(t) < 0)
                                    .sort((a, b) => !a.startsWith(word) - !b.startsWith(word)).slice(0, 8)
                            }
                            delegate: Rectangle {
                                required property string modelData
                                color: theme.selection
                                radius: Math.min(10, theme.radius + 4)
                                width: sug.implicitWidth + 14
                                height: sug.implicitHeight + 6
                                Label { id: sug; anchors.centerIn: parent; text: "+ " + modelData; font.pixelSize: 12; color: theme.foreground }
                                MouseArea {
                                    anchors.fill: parent
                                    cursorShape: Qt.PointingHandCursor
                                    onClicked: {
                                        const parts = tags.text.split(",")
                                        parts[parts.length - 1] = " " + modelData
                                        tags.text = parts.join(",").replace(/^ /, "") + ", "
                                        tags.forceActiveFocus()
                                    }
                                }
                            }
                        }
                    }

                    Label { text: page.isPdf ? qsTr("File name") : qsTr("Title"); color: theme.muted; visible: !page.appending }
                    TextField { id: name; Layout.fillWidth: true; visible: !page.appending }

                    // Where it goes: a folder of the project, or (a note) into a note you already have.
                    Label { text: qsTr("Where"); color: theme.muted }
                    RowLayout {
                        Layout.fillWidth: true
                        spacing: 6
                        RadioButton {
                            visible: !page.isPdf && page.noteChoices.length > 0
                            text: qsTr("new note in")
                            checked: !page.appending
                            onClicked: page.appending = false
                        }
                        ComboBox {
                            id: folder
                            visible: !page.appending
                            Layout.fillWidth: true
                            model: page.folderChoices.map(f => f === "" ? (page.isPdf ? qsTr("the usual place (sources/%1)").arg(kind.currentText)
                                                                                     : qsTr("the project's folder"))
                                                                         : f)
                        }
                        RadioButton {
                            visible: !page.isPdf && page.noteChoices.length > 0
                            text: qsTr("add to")
                            checked: page.appending
                            onClicked: page.appending = true
                        }
                        ComboBox {
                            id: joinNote
                            visible: page.appending
                            Layout.fillWidth: true
                            model: page.noteChoices.map(n => n.title)
                        }
                    }

                    Item { width: 1; visible: page.isPdf }
                    CheckBox {
                        id: card
                        visible: page.isPdf
                        text: qsTr("Make a reading card")
                    }
                }

                Label {
                    text: page.problem
                    visible: text !== ""
                    color: theme.accent
                    wrapMode: Text.Wrap
                    Layout.fillWidth: true
                }
                RowLayout {
                    spacing: 8
                    Button {
                        text: qsTr("File it")
                        highlighted: true
                        enabled: page.problem === ""
                        onClicked: page.fileIt()
                    }
                    Button { text: qsTr("Open"); flat: true; onClicked: backend.open(page.current.path) }
                    Button {
                        text: qsTr("To Documents")
                        flat: true
                        visible: page.isPdf
                        onClicked: backend.toDocuments(page.current.path)
                        ToolTip.visible: hovered
                        ToolTip.text: qsTr("Not notes material (a certificate, a form): moved to ~/Documents")
                    }
                    Button {
                        text: qsTr("Later")
                        flat: true
                        enabled: page.current !== null && page.current.can_later
                        onClicked: backend.laterItem(page.current.path)
                    }
                    Button {
                        text: page.confirmTrash ? qsTr("Really trash it?") : qsTr("Trash")
                        flat: true
                        Material.foreground: page.confirmTrash ? theme.accent : theme.foreground
                        onClicked: page.confirmTrash ? backend.trashItem(page.current.path) : page.confirmTrash = true
                    }
                }
                Label {
                    text: page.isPdf ? qsTr("Goes to the project's sources/%1/ with its tags").arg(kind.currentText)
                                     : qsTr("Goes to ~/notes/<project>/ with its tags")
                    color: theme.muted
                    font.pixelSize: 11
                }
            }
        }
    }
}
