// folio — your notes in one window: search them, see how the projects connect,
// file what arrives, and follow what you read on the Boox.

#include <QGuiApplication>
#include <QIcon>
#include <QQmlApplicationEngine>
#include <QQmlContext>
#include <QQuickStyle>
#include <QUrl>

#include "backend.h"
#include "theme.h"
#include "translator.h"

int main(int argc, char *argv[]) {
    QGuiApplication app(argc, argv);
    app.setApplicationName("notes-folio");
    app.setApplicationVersion("0.1.0");

    // Matches the window to notes-folio.desktop, so the compositor (Wayland
    // app_id) and the launcher pick up the installed icon. Not "folio": that
    // is Omarchy's file manager, its icon, and its window rules.
    app.setDesktopFileName("notes-folio");
    app.setWindowIcon(QIcon::fromTheme("notes-folio"));

    QQuickStyle::setStyle("Material");

    // Installed before anything is translated, and every qsTr() binding is
    // re-evaluated when the Omarchy language changes.
    Translator translator;
    app.installTranslator(&translator);

    Theme theme;
    Backend backend;

    // `notes-folio reading` (or search, map) opens on that page, for a key binding;
    // the old names still work (inbox is on Today, the Boox's page is Reading).
    const QStringList pages{"today", "reading", "search", "map"};
    QString first = app.arguments().size() > 1 ? app.arguments().at(1) : QString();
    first = first == "inbox" ? "today" : first == "boox" ? "reading" : first;

    QQmlApplicationEngine engine;
    QObject::connect(&translator, &Translator::changed, &engine, &QQmlEngine::retranslate);
    engine.rootContext()->setContextProperty("translator", &translator);
    engine.rootContext()->setContextProperty("theme", &theme);
    engine.rootContext()->setContextProperty("backend", &backend);
    engine.rootContext()->setContextProperty("firstPage", qMax(0, pages.indexOf(first)));
    engine.load(QUrl("qrc:/Main.qml"));
    if (engine.rootObjects().isEmpty())
        return 1;

    return app.exec();
}
