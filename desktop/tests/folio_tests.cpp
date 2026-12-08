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
