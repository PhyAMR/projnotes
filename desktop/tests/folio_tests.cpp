#include <QDir>
#include <QFile>
#include <QJsonDocument>
#include <QLocalServer>
#include <QLocalSocket>
#include <QSignalSpy>
#include <QTemporaryDir>
#include <QtTest>

#include "backend.h"
#include "theme.h"
#include "translator.h"

// The backend runs against fakes: a local server standing in for
// notes-search's socket, and shell scripts standing in for the notes commands.
class FolioTests : public QObject {
    Q_OBJECT

private slots:
    void parsesFiltersOutOfTheQuery()
    {
        const auto q = Backend::parseQuery("@PMLS  why do +pdf food webs");
        QCOMPARE(q.value("q").toString(), QString("why do food webs"));
        QCOMPARE(q.value("community").toString(), QString("pmls"));
        QCOMPARE(q.value("kind").toString(), QString("pdf"));
        QVERIFY(!Backend::parseQuery("plain words").contains("community"));
        QCOMPARE(Backend::parseQuery("+notes x").value("kind").toString(), QString("notes"));
        QCOMPARE(Backend::parseQuery("+mine x").value("mine").toBool(), true);
        QCOMPARE(Backend::parseQuery("+material x").value("mine").toBool(), false);
        QVERIFY(!Backend::parseQuery("x").contains("mine"));
    }

    void searchesThroughTheSocket()
    {
        QTemporaryDir dir;
        QLocalServer server;
        const QString path = dir.filePath("search.sock");
        QVERIFY(server.listen(path));
        QByteArray request;
        connect(&server, &QLocalServer::newConnection, this, [&] {
            QLocalSocket *s = server.nextPendingConnection();
            connect(s, &QLocalSocket::readyRead, s, [&, s] {
                request += s->readAll();
                if (request.endsWith('\n')) {
                    s->write(R"({"results":[{"path":"/n/a.norg","title":"A","hits":[]}],"corrected":"","ms":3})" "\n");
                    s->flush();
                }
            });
        });

        Backend backend(nullptr, dir.path(), path);
        backend.search("@infinf conditional entropy");
        QTRY_COMPARE(backend.results().size(), 1);
        QCOMPARE(backend.results().first().toMap().value("title").toString(), QString("A"));
        QCOMPARE(backend.searchInfo(), QString("3 ms"));
        const auto sent = QJsonDocument::fromJson(request).object();
        QCOMPARE(sent.value("q").toString(), QString("conditional entropy"));
        QCOMPARE(sent.value("community").toString(), QString("infinf"));
    }

    void searchFallsBackToTheCommand()
    {
        QTemporaryDir dir;
        script(dir, "notes-search", R"(echo '{"results":[{"path":"/x.pdf","title":"X","hits":[]}],"corrected":"teleportation","ms":9}')");
        Backend backend(nullptr, dir.path(), dir.filePath("no-such.sock"));
        backend.search("teleportaion");
        QTRY_COMPARE(backend.results().size(), 1);
        QVERIFY(backend.searchInfo().contains("teleportation"));
    }

    void anEmptyQueryClearsTheResults()
    {
        QTemporaryDir dir;
        script(dir, "notes-search", R"(echo '{"results":[{"path":"/x","title":"X","hits":[]}],"ms":1}')");
        Backend backend(nullptr, dir.path(), dir.filePath("none.sock"));
        backend.search("x");
        QTRY_COMPARE(backend.results().size(), 1);
        backend.search("   @pmls ");
        QCOMPARE(backend.results().size(), 0);
    }

    void loadsTheMapInboxAndBoox()
    {
        QTemporaryDir dir;
        script(dir, "notes-map", R"(echo '{"communities":[{"id":"community:pmls"}],"links":[]}')");
        script(dir, "notes-file", R"(echo '{"items":[{"path":"/d/a.pdf"}],"communities":[]}')");
        script(dir, "notes-boox", R"(echo '{"sources":[],"open":3}')");
        Backend backend(nullptr, dir.path(), dir.filePath("none.sock"));
        backend.loadMap();
        backend.loadInbox();
        backend.loadBoox();
        QTRY_COMPARE(backend.map().value("communities").toList().size(), 1);
        QTRY_COMPARE(backend.inbox().value("items").toList().size(), 1);
        QTRY_COMPARE(backend.boox().value("open").toInt(), 3);
        QCOMPARE(backend.error(), QString());
    }

    void loadsOneSourceForReading()
    {
        QTemporaryDir dir;
        script(dir, "notes-boox", R"(if [ "$1" = source ] && [ "$2" = may ]; then
echo '{"slug":"may","pdf":"/n/may.pdf","items":[{"id":"q1","kind":"question","page":38,"style":"read"}],"strokes":{}}'
else exit 1; fi)");
        Backend backend(nullptr, dir.path(), dir.filePath("none.sock"));
        backend.loadSource("may");
        QTRY_COMPARE(backend.source().value("slug").toString(), QString("may"));
        QCOMPARE(backend.source().value("items").toList().first().toMap().value("style").toString(), QString("read"));
        QCOMPARE(backend.fileUrl("/n/a b.png").toString(), QString("file:///n/a b.png"));
    }

    void saysWhatWentWrong()
    {
        QTemporaryDir dir;
        script(dir, "notes-map", "echo 'map: no corpus' >&2; exit 1");
        script(dir, "notes-boox", "echo not json");
        Backend backend(nullptr, dir.path(), dir.filePath("none.sock"));
        backend.loadMap();
        QTRY_VERIFY(backend.error().contains("no corpus"));
        backend.clearError();
        backend.loadBoox();
        QTRY_VERIFY(backend.error().contains("JSON"));
    }

    void filesWithTheChosenValues()
    {
        QTemporaryDir dir;
        // notes-file records its arguments, one per line, and prints where the file went.
        script(dir, "notes-file", QString(R"(if [ "$1" = --json ]; then echo '{"items":[]}'; exit; fi
printf '%s\n' "$@" > '%1/args'; echo /home/me/notes/pmls/sources/papers/x.pdf)").arg(dir.path()));
        Backend backend(nullptr, dir.path(), dir.filePath("none.sock"));
        QSignalSpy inbox(&backend, &Backend::inboxChanged);
        backend.fileItem("/d/x.pdf", "pmls", "papers", "ecology, food webs", "may-1973.pdf", true);
        QTRY_COMPARE(inbox.count(), 1);
        QFile args(dir.filePath("args"));
        QVERIFY(args.open(QIODevice::ReadOnly));
        QCOMPARE(QString::fromUtf8(args.readAll()).split('\n', Qt::SkipEmptyParts),
                 QStringList({"--file", "/d/x.pdf", "--community", "pmls", "--tags", "ecology, food webs",
                              "--kind", "papers", "--name", "may-1973.pdf", "--card"}));
        QVERIFY(backend.status().startsWith("Filed"));
    }

    void filesIntoAFolderOrANote()
    {
        QTemporaryDir dir;
        script(dir, "notes-file", QString(R"(if [ "$1" = --json ]; then echo '{"items":[]}'; exit; fi
printf '%s\n' "$@" > '%1/args'; echo /n/pmls/x.norg)").arg(dir.path()));
        Backend backend(nullptr, dir.path(), dir.filePath("none.sock"));
        QSignalSpy inbox(&backend, &Backend::inboxChanged);
        backend.fileItem("/n/inbox/1.norg", "pmls", "", "ecology", "A thought", false, "/n/pmls/sub");
        QTRY_COMPARE(inbox.count(), 1);
        auto args = [&] { QFile f(dir.filePath("args")); f.open(QIODevice::ReadOnly); return QString::fromUtf8(f.readAll()).split('\n', Qt::SkipEmptyParts); };
        QVERIFY(args().contains("--dest") && args().contains("/n/pmls/sub") && !args().contains("--append"));
        backend.fileItem("/n/inbox/2.norg", "pmls", "", "ecology", "", false, "/n/pmls/sub", "/n/pmls/card.norg");
        QTRY_COMPARE(inbox.count(), 2);
        QVERIFY(args().contains("--append") && !args().contains("--dest"));
    }

    void suggestsAndUndoes()
    {
        QTemporaryDir dir;
        script(dir, "notes-file", QString(R"(case "$1" in
--suggest) echo '{"communities":[{"slug":"pmls","label":"PMLS","score":2.3}],"confident":true,"tags":["gene regulation"],"notes":[],"folders":{}}';;
--json) echo '{"items":[],"auto":[]}';;
*) printf '%s\n' "$@" > '%1/args';;
esac)").arg(dir.path()));
        Backend backend(nullptr, dir.path(), dir.filePath("none.sock"));
        backend.suggest("/n/inbox/1.norg");
        QTRY_VERIFY(backend.suggestions().contains("/n/inbox/1.norg"));
        QCOMPARE(backend.suggestions().value("/n/inbox/1.norg").toMap().value("tags").toList().first().toString(),
                 QString("gene regulation"));
        QSignalSpy inbox(&backend, &Backend::inboxChanged);
        backend.undoAuto("/n/pmls/x.norg");
        QTRY_COMPARE(inbox.count(), 1);
        QFile f(dir.filePath("args"));
        QVERIFY(f.open(QIODevice::ReadOnly));
        QCOMPARE(QString::fromUtf8(f.readAll()).split('\n', Qt::SkipEmptyParts), QStringList({"--undo", "/n/pmls/x.norg"}));
    }

    void aNoteIsFiledWithItsTitle()
    {
        QTemporaryDir dir;
        script(dir, "notes-file", QString(R"(if [ "$1" = --json ]; then echo '{"items":[]}'; exit; fi
printf '%s\n' "$@" > '%1/args'; echo /n/pmls/x.norg)").arg(dir.path()));
        Backend backend(nullptr, dir.path(), dir.filePath("none.sock"));
        QSignalSpy inbox(&backend, &Backend::inboxChanged);
        backend.fileItem("/n/inbox/1.norg", "pmls", "", "ecology", "A thought", false);
        QTRY_COMPARE(inbox.count(), 1);
        QFile args(dir.filePath("args"));
        QVERIFY(args.open(QIODevice::ReadOnly));
        const auto a = QString::fromUtf8(args.readAll()).split('\n', Qt::SkipEmptyParts);
        QVERIFY(a.contains("--title"));
        QVERIFY(!a.contains("--kind") && !a.contains("--card"));
    }

    // Elsewhere leaves the source's own files out; the source's passages search one file.
    void searchesElsewhereAndWithinASource()
    {
        QTemporaryDir dir;
        QLocalServer server;
        const QString path = dir.filePath("search.sock");
        QVERIFY(server.listen(path));
        QList<QJsonObject> requests;
        connect(&server, &QLocalServer::newConnection, this, [&] {
            QLocalSocket *s = server.nextPendingConnection();
            auto *buffer = new QByteArray;
            connect(s, &QLocalSocket::readyRead, s, [&, s, buffer] {
                *buffer += s->readAll();
                if (!buffer->endsWith('\n'))
                    return;
                requests << QJsonDocument::fromJson(*buffer).object();
                s->write(R"({"results":[{"path":"/n/b.norg","title":"B","sim":0.5,"hits":[{"page":3,"block":2,"snippet":"s"}]}],"ms":1})" "\n");
                s->flush();
                delete buffer;
            });
        });
        Backend backend(nullptr, dir.path(), path);
        // two asks: your writing, then what you read
        backend.findRelated("q1", "why   are large\necosystems unstable", {"/n/may.pdf", "/n/pmls/boox/may.norg"});
        QTRY_VERIFY(!backend.related().value("searching").toBool());
        QCOMPARE(backend.related().value("yours").toList().size(), 1);
        QCOMPARE(backend.related().value("read").toList().size(), 1);
        QCOMPARE(backend.related().value("key").toString(), QString("q1"));
        QCOMPARE(requests.size(), 2);
        QSet<bool> mine;
        for (const auto &r : requests) {
            QCOMPARE(r.value("q").toString(), QString("why are large ecosystems unstable"));
            QCOMPARE(r.value("exclude").toArray().size(), 2);
            QVERIFY(!r.contains("path"));
            mine << r.value("mine").toBool();
        }
        QCOMPARE(mine, QSet<bool>({true, false}));

        backend.findPassages("q1", "why are large ecosystems unstable", "/n/may.pdf");
        QTRY_COMPARE(backend.passages().value("hits").toList().size(), 1);
        QCOMPARE(requests.last().value("path").toString(), QString("/n/may.pdf"));
        QCOMPARE(backend.passages().value("hits").toList().first().toMap().value("page").toInt(), 3);
    }

    // The command takes the same filters when there is no server.
    void searchesWithinASourceByCommand()
    {
        QTemporaryDir dir;
        // Elsewhere asks twice at once: each call keeps its arguments in a file of its own.
        script(dir, "notes-search", QString(R"(printf '%s\n' "$@" > '%1/args.'$$; echo '{"results":[],"ms":1}')").arg(dir.path()));
        Backend backend(nullptr, dir.path(), dir.filePath("none.sock"));
        backend.findRelated("n1", "-dashes first", {"/n/a.pdf"});
        QTRY_VERIFY(!backend.related().value("searching").toBool());
        const auto calls = QDir(dir.path()).entryList({"args.*"}, QDir::Files);
        QCOMPARE(calls.size(), 2);
        QStringList flags;
        for (const auto &name : calls) {
            QFile f(dir.filePath(name));
            QVERIFY(f.open(QIODevice::ReadOnly));
            const auto a = QString::fromUtf8(f.readAll()).split('\n', Qt::SkipEmptyParts);
            QVERIFY(a.contains("--exclude") && a.contains("/n/a.pdf"));
            QCOMPARE(a.mid(a.size() - 2), QStringList({"--", "-dashes first"}));
            flags << (a.contains("--mine") ? "mine" : a.contains("--material") ? "material" : "none");
        }
        flags.sort();
        QCOMPARE(flags, QStringList({"material", "mine"}));
    }

    // Answers and notes go to notes-boox, a leading dash kept as text.
    void answersAndMakesNotes()
    {
        QTemporaryDir dir;
        script(dir, "notes-boox", QString(R"(case "$1" in
source) echo '{"slug":"may","items":[]}';;
answer) printf '%s\n' "$@" > '%1/answer'; echo /n/pmls/readings/may.norg;;
ask) printf '%s\n' "$@" > '%1/ask'; echo 20261208-120000-abc;;
note) printf '%s\n' "$@" > '%1/note'; echo /n/pmls/mays-bound.norg;;
esac)").arg(dir.path()));
        Backend backend(nullptr, dir.path(), dir.filePath("none.sock"));
        QSignalSpy answered(&backend, &Backend::answered);
        backend.answer("may", "q1", "-it depends on the connectance");
        QTRY_COMPARE(answered.count(), 1);
        QTRY_COMPARE(backend.source().value("slug").toString(), QString("may"));   // reloaded
        auto read = [&](const char *name) { QFile f(dir.filePath(name)); f.open(QIODevice::ReadOnly); return QString::fromUtf8(f.readAll()).split('\n', Qt::SkipEmptyParts); };
        QCOMPARE(read("answer"), QStringList({"answer", "--", "may", "q1", "-it depends on the connectance"}));

        QSignalSpy asked(&backend, &Backend::asked);
        backend.askQuestion("may", "-why 4 chapters?", 38, "h1");
        QTRY_COMPARE(asked.count(), 1);
        QCOMPARE(asked.first().first().toString(), QString("20261208-120000-abc"));
        QCOMPARE(read("ask"), QStringList({"ask", "--highlight=h1", "--", "may", "-why 4 chapters?"}));
        backend.askQuestion("may", "on a page", 38, "");
        QTRY_COMPARE(asked.count(), 2);
        QCOMPARE(read("ask"), QStringList({"ask", "--page=38", "--", "may", "on a page"}));

        backend.makeNote("may", "May's bound", "More links, less stability", "stability", 62, "-a quote");
        QTRY_COMPARE(backend.made(), QString("/n/pmls/mays-bound.norg"));
        QCOMPARE(read("note"), QStringList({"note", "--title=May's bound", "--tags=stability", "--page=62",
                                            "--quote=-a quote", "--", "may", "More links, less stability"}));
    }

    void aMissingCommandIsReported()
    {
        QTemporaryDir dir;
        Backend backend(nullptr, dir.path(), dir.filePath("none.sock"));
        if (!backend.tool("notes-open").isEmpty())
            QSKIP("notes-open is installed on this machine");
        backend.open("/n/a.norg", 3);
        QVERIFY(backend.error().contains("notes-open"));
    }

    void themeFallsBack()
    {
        QTemporaryDir dir;
        Theme theme(dir.path());
        QCOMPARE(theme.accent(), QString("#FFD60A"));
        QCOMPARE(theme.accentForeground(), QString("black"));
        QCOMPARE(theme.palette().size(), 6);
    }

    void themeReadsTheWholePalette()
    {
        QTemporaryDir dir;
        QDir(dir.path()).mkpath("theme");
        write(dir.path() + "/theme/colors.toml",
              "accent = \"#112233\"\nbackground = \"#101315\"\nforeground = \"#cacccc\"\nblue = \"#798186\"\n");
        Theme theme(dir.path());
        QCOMPARE(theme.accent(), QString("#112233"));
        QCOMPARE(theme.accentForeground(), QString("white"));
        QCOMPARE(theme.background(), QString("#101315"));
        QCOMPARE(theme.foreground(), QString("#cacccc"));
        QCOMPARE(theme.palette().first(), QString("#798186"));
        QVERIFY(theme.dark());   // no mode line: the dark background decides
        QVERIFY(theme.surface() != theme.background());
        // the maps' lines: between the background and the text, and they show (3:1)
        const QColor line(theme.line()), bg(theme.background()), fg(theme.foreground());
        QVERIFY(line.lightness() > bg.lightness() && line.lightness() < fg.lightness());
        auto lum = [](const QColor &c) {
            auto l = [](double v) { return v <= .04045 ? v / 12.92 : std::pow((v + .055) / 1.055, 2.4); };
            return .2126 * l(c.redF()) + .7152 * l(c.greenF()) + .0722 * l(c.blueF());
        };
        QVERIFY((lum(line) + .05) / (lum(bg) + .05) >= 3);
    }

    void themeFollowsHyprlandRounding()
    {
        QTemporaryDir dir;
        const QString response = dir.filePath("response.json"), command = dir.filePath("hyprctl");
        write(command, "#!/bin/sh\ncat '" + response.toUtf8() + "'\n");
        QVERIFY(QFile::setPermissions(command, QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner));
        write(response, "{\"int\":0}");
        Theme theme(dir.path(), nullptr, command);
        QCOMPARE(theme.radius(), 0);
        write(response, "{\"int\":6}");
        QTRY_COMPARE(theme.radius(), 6);
    }

    void translatorFallsBackToEnglish()
    {
        QTemporaryDir dir;
        Translator translator(dir.path() + "/language", dir.path());
        QCOMPARE(translator.language(), QString("en"));
        QVERIFY(translator.translate("Main", "Search").isNull());
    }

    void translatorPicksPluralForms()
    {
        QTemporaryDir dir;
        write(dir.path() + "/language", "en\n");
        write(dir.path() + "/en.json", R"({"%n results": {"one": "%n result", "other": "%n results"}})");
        Translator translator(dir.path() + "/language", dir.path());
        QCOMPARE(translator.translate("Main", "%n results", nullptr, 1), QString("%n result"));
        QCOMPARE(translator.translate("Main", "%n results", nullptr, 4), QString("%n results"));
    }

private:
    static void write(const QString &path, const QByteArray &contents)
    {
        QFile file(path);
        QVERIFY(file.open(QIODevice::WriteOnly));
        file.write(contents);
    }
    static void script(const QTemporaryDir &dir, const QString &name, const QString &body)
    {
        const QString path = dir.filePath(name);
        write(path, ("#!/bin/sh\n" + body + "\n").toUtf8());
        QVERIFY(QFile::setPermissions(path, QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner));
    }
};

QTEST_MAIN(FolioTests)
#include "folio_tests.moc"
