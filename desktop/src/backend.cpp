#include "backend.h"

#include <QDir>
#include <QFileInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QLocalSocket>
#include <QProcess>
#include <QRegularExpression>
#include <QStandardPaths>

Backend::Backend(QObject *parent, const QString &binDirectory, const QString &socketPath)
    : QObject(parent), m_bin(binDirectory),
      m_socket(!socketPath.isEmpty() ? socketPath
               : qEnvironmentVariable("XDG_RUNTIME_DIR", "/tmp") + "/notes-search.sock") {
    m_statusTimer.setSingleShot(true);
    m_statusTimer.setInterval(4000);
    connect(&m_statusTimer, &QTimer::timeout, this, [this] { say({}); });
}

QVariantMap Backend::parseQuery(const QString &text) {
    QVariantMap out;
    QStringList words;
    static const QRegularExpression space("\\s+");
    for (const auto &w : text.split(space, Qt::SkipEmptyParts)) {
        if (w.size() > 1 && w.startsWith('@'))
            out["community"] = w.mid(1).toLower();
        else if (w == "+pdf" || w == "+pdfs")
            out["kind"] = "pdf";
        else if (w == "+notes" || w == "+note")
            out["kind"] = "notes";
        else if (w == "+mine")
            out["mine"] = true;
        else if (w == "+material" || w == "+read")
            out["mine"] = false;
        else
            words << w;
    }
    out["q"] = words.join(' ');
    return out;
}

QString Backend::tool(const QString &name) const {
    if (!m_bin.isEmpty()) {
        const QString here = m_bin + "/" + name;
        if (QFileInfo(here).isExecutable())
            return here;
    }
    // Launched from the app launcher, PATH may lack ~/.local/bin, where the
    // notes commands are linked; look there too.
    const QString found = QStandardPaths::findExecutable(name);
    if (!found.isEmpty())
        return found;
    return QStandardPaths::findExecutable(name, {QDir::homePath() + "/.local/bin"});
}

void Backend::setError(const QString &error) {
    if (error == m_error)
        return;
    m_error = error;
    emit errorChanged();
}

void Backend::clearError() { setError({}); }

void Backend::say(const QString &status) {
    m_status = status;
    emit statusChanged();
    if (!status.isEmpty())
        m_statusTimer.start();
}

// Run a notes command; its stdout goes to done, a failure to the error banner.
void Backend::run(const QString &name, const QStringList &args, const std::function<void(const QByteArray &)> &done,
                  bool loading) {
    const QString program = tool(name);
    if (program.isEmpty()) {
        setError(tr("%1 isn't installed: run ~/code/projnotes/install.sh").arg(name));
        return;
    }
    auto *process = new QProcess(this);
    if (loading) {
        ++m_busy;
        emit busyChanged();
    }
    connect(process, &QProcess::finished, this, [=, this](int code, QProcess::ExitStatus status) {
        if (loading) {
            --m_busy;
            emit busyChanged();
        }
        const QByteArray out = process->readAllStandardOutput();
        if (code != 0 || status != QProcess::NormalExit) {
            const auto lines = QString::fromUtf8(process->readAllStandardError()).trimmed().split('\n');
            setError(tr("%1 failed: %2").arg(name, lines.last().isEmpty() ? tr("no message") : lines.last()));
        } else {
            done(out);
        }
        process->deleteLater();
    });
    connect(process, &QProcess::errorOccurred, this, [=, this](QProcess::ProcessError e) {
        if (e == QProcess::FailedToStart) {
            if (loading) {
                --m_busy;
                emit busyChanged();
            }
            setError(tr("%1 couldn't start").arg(name));
            process->deleteLater();
        }
    });
    process->start(program, args);
}

void Backend::runJson(const QString &name, const QStringList &args, const Json &done) {
    run(name, args, [=, this](const QByteArray &out) {
        QJsonParseError err;
        const auto doc = QJsonDocument::fromJson(out, &err);
        if (err.error != QJsonParseError::NoError || !doc.isObject()) {
            setError(tr("%1 gave something that isn't JSON").arg(name));
            return;
        }
        done(doc.object());
    });
}

// A query to notes-search's server: one JSON line each way. Without a server
// (socket activation off, or notes-search not set up), the command answers
// instead, more slowly.
void Backend::ask(const QVariantMap &request, const Json &done) {
    auto *socket = new QLocalSocket(this);
    auto *buffer = new QByteArray;
    connect(socket, &QLocalSocket::connected, socket, [=] {
        socket->write(QJsonDocument(QJsonObject::fromVariantMap(request)).toJson(QJsonDocument::Compact) + "\n");
    });
    connect(socket, &QLocalSocket::readyRead, socket, [=] {
        buffer->append(socket->readAll());
        if (!buffer->endsWith('\n'))
            return;
        const auto doc = QJsonDocument::fromJson(*buffer);
        delete buffer;
        socket->disconnect();
        socket->deleteLater();
        done(doc.object());
    });
    connect(socket, &QLocalSocket::errorOccurred, socket, [=, this](QLocalSocket::LocalSocketError) {
        delete buffer;
        socket->disconnect();
        socket->deleteLater();
        askByCommand(request, done);
    });
    socket->connectToServer(m_socket);
}

void Backend::askByCommand(const QVariantMap &request, const Json &done) {
    QStringList args{"--json", "-n", QString::number(request.value("n", 30).toInt())};
    if (request.contains("community"))
        args << "--in" << request.value("community").toString();
    if (request.value("kind") == "pdf")
        args << "--pdf";
    else if (request.value("kind") == "notes")
        args << "--notes";
    if (request.contains("path"))
        args << "--path" << request.value("path").toString();
    for (const auto &file : request.value("exclude").toStringList())
        args << "--exclude" << file;
    if (request.contains("hits"))
        args << "--hits" << QString::number(request.value("hits").toInt());
    if (request.contains("mine"))
        args << (request.value("mine").toBool() ? "--mine" : "--material");
    args << "--" << request.value("q").toString();
    runJson("notes-search", args, done);
}

void Backend::search(const QString &text) {
    QVariantMap request = parseQuery(text);
    const int sequence = ++m_sequence;
    if (request.value("q").toString().trimmed().isEmpty()) {
        m_results.clear();
        m_searchInfo.clear();
        emit resultsChanged();
        return;
    }
    request["n"] = 30;
    if (!m_searching) {
        m_searching = true;
        emit searchingChanged();
    }
    ask(request, [=, this](const QJsonObject &answer) {
        // A newer query was typed meanwhile: its answer is the one to show.
        if (sequence != m_sequence)
            return;
        m_searching = false;
        emit searchingChanged();
        if (answer.contains("error")) {
            setError(tr("search: %1").arg(answer.value("error").toString()));
            return;
        }
        m_results = answer.value("results").toArray().toVariantList();
        const QString corrected = answer.value("corrected").toString();
        m_searchInfo = corrected.isEmpty() ? tr("%1 ms").arg(answer.value("ms").toInt())
                                           : tr("searched for “%1” · %2 ms").arg(corrected).arg(answer.value("ms").toInt());
        emit resultsChanged();
    });
}

void Backend::open(const QString &path, int line, int page) {
    QStringList args{path};
    if (page > 0)
        args << "--page" << QString::number(page);
    else if (line > 0)
        args << "--line" << QString::number(line);
    run("notes-open", args, [](const QByteArray &) {}, false);
}

void Backend::loadMap() {
    runJson("notes-map", {"--app-json"}, [this](const QJsonObject &o) {
        m_map = o.toVariantMap();
        emit mapChanged();
    });
}

void Backend::loadSource(const QString &slug) {
    if (slug.isEmpty())
        return;
    runJson("notes-boox", {"source", slug}, [this](const QJsonObject &o) {
        m_source = o.toVariantMap();
        emit sourceChanged();
    });
}

// One community's own map: its topics, and its files among them.
void Backend::loadCommunity(const QString &slug) {
    runJson("notes-map", {"--app-json", "--community", slug}, [this](const QJsonObject &o) {
        m_communityMap = o.toVariantMap();
        emit communityMapChanged();
    });
}

void Backend::loadInbox() {
    runJson("notes-file", {"--json"}, [this](const QJsonObject &o) {
        m_inbox = o.toVariantMap();
        emit inboxChanged();
    });
}

void Backend::loadBoox() {
    runJson("notes-boox", {"--json"}, [this](const QJsonObject &o) {
        m_boox = o.toVariantMap();
        emit booxChanged();
    });
}

// Downloads carry no hint of where a PDF belongs, so ask the search: the
// community of the best match for its title and first lines is the guess.
void Backend::guessCommunity(const QString &path, const QString &text) {
    if (text.trimmed().isEmpty())
        return;
    ask({{"q", text.left(300)}, {"n", 5}}, [=, this](const QJsonObject &answer) {
        const auto results = answer.value("results").toArray();
        if (!results.isEmpty())
            emit communityGuessed(path, results.first().toObject().value("community").toString());
    });
}

void Backend::suggest(const QString &path) {
    if (path.isEmpty() || m_suggestions.contains(path))
        return;
    runJson("notes-file", {"--suggest", path}, [=, this](const QJsonObject &o) {
        m_suggestions.insert(path, o.toVariantMap());
        emit suggestionsChanged();
    });
}

// Only the meaning of a long entry matters here, and the words of a short one:
// the first 400 characters say enough.
static QString queryOf(const QString &text) {
    return text.simplified().left(400);
}

// Two asks, your writing and what you read, so the books (most of the index)
// don't crowd out what you wrote yourself.
void Backend::findRelated(const QString &key, const QString &text, const QStringList &exclude) {
    const int sequence = ++m_relatedSequence;
    m_related = {{"key", key}, {"yours", QVariantList()}, {"read", QVariantList()}, {"searching", true}};
    emit relatedChanged();
    if (queryOf(text).isEmpty()) {
        m_related["searching"] = false;
        emit relatedChanged();
        return;
    }
    auto *pending = new int(2);
    for (const bool mine : {true, false}) {
        ask({{"q", queryOf(text)}, {"n", 6}, {"hits", 1}, {"exclude", exclude}, {"mine", mine}},
            [=, this](const QJsonObject &answer) {
                const bool last = --*pending == 0;
                if (last)
                    delete pending;
                if (sequence != m_relatedSequence)
                    return;
                m_related[mine ? "yours" : "read"] = answer.value("results").toArray().toVariantList();
                if (answer.contains("error"))
                    m_related["error"] = answer.value("error").toString();
                if (last)
                    m_related["searching"] = false;
                emit relatedChanged();
            });
    }
}

void Backend::findPassages(const QString &key, const QString &text, const QString &path) {
    const int sequence = ++m_passagesSequence;
    m_passages = {{"key", key}, {"hits", QVariantList()}, {"searching", true}};
    emit passagesChanged();
    if (queryOf(text).isEmpty() || path.isEmpty()) {
        m_passages["searching"] = false;
        emit passagesChanged();
        return;
    }
    ask({{"q", queryOf(text)}, {"n", 1}, {"hits", 4}, {"path", path}}, [=, this](const QJsonObject &answer) {
        if (sequence != m_passagesSequence)
            return;
        const auto results = answer.value("results").toArray();
        m_passages = {{"key", key}, {"searching", false},
                      {"hits", results.isEmpty() ? QVariantList() : results.first().toObject().value("hits").toArray().toVariantList()}};
        if (answer.contains("error"))
            m_passages["error"] = answer.value("error").toString();
        emit passagesChanged();
    });
}

void Backend::askQuestion(const QString &slug, const QString &text, int page, const QString &highlight) {
    QStringList args{"ask"};
    if (!highlight.isEmpty())
        args << "--highlight=" + highlight;
    else if (page > 0)
        args << "--page=" + QString::number(page);
    args << "--" << slug << text;
    run("notes-boox", args, [=, this](const QByteArray &out) {
        say(tr("Question saved; the Boox takes it in at the next sync"));
        emit asked(QString::fromUtf8(out).trimmed());
        loadSource(slug);
    });
}

void Backend::answer(const QString &slug, const QString &id, const QString &text) {
    // "--" and "--option=value": an answer that starts with "-" is still an answer.
    run("notes-boox", {"answer", "--", slug, id, text}, [=, this](const QByteArray &out) {
        say(tr("Answer saved in %1").arg(QString::fromUtf8(out).trimmed().section('/', -2)));
        emit answered(id);
        loadSource(slug);
    });
}

void Backend::makeNote(const QString &slug, const QString &title, const QString &text, const QString &tags, int page,
                       const QString &quote) {
    QStringList args{"note", "--title=" + title, "--tags=" + tags};
    if (page > 0)
        args << "--page=" + QString::number(page);
    if (!quote.isEmpty())
        args << "--quote=" + quote;
    args << "--" << slug << text;
    run("notes-boox", args, [=, this](const QByteArray &out) {
        m_made = QString::fromUtf8(out).trimmed();
        emit madeChanged();
        say(tr("Note made: %1").arg(m_made.section('/', -2)));
    });
}

void Backend::undoAuto(const QString &path) {
    run("notes-file", {"--undo", path}, [=, this](const QByteArray &) {
        say(tr("Back in the inbox: %1").arg(QFileInfo(path).fileName()));
        loadInbox();
    });
}

void Backend::keepAuto(const QString &path) {
    run("notes-file", {"--ok", path}, [=, this](const QByteArray &) { loadInbox(); });
}

void Backend::fileItem(const QString &path, const QString &community, const QString &kind, const QString &tags,
                       const QString &name, bool card, const QString &dest, const QString &append) {
    QStringList args{"--file", path, "--community", community, "--tags", tags};
    if (!append.isEmpty())
        args << "--append" << append;
    else if (!dest.isEmpty())
        args << "--dest" << dest;
    const bool pdf = path.endsWith(".pdf", Qt::CaseInsensitive);
    if (pdf && !kind.isEmpty())
        args << "--kind" << kind;
    if (!name.trimmed().isEmpty())
        args << (pdf ? "--name" : "--title") << name.trimmed();
    if (pdf && card)
        args << "--card";
    run("notes-file", args, [=, this](const QByteArray &out) {
        say(tr("Filed: %1").arg(QString::fromUtf8(out).trimmed().section('/', -2)));
        loadInbox();
    });
}

void Backend::trashItem(const QString &path) {
    run("notes-file", {"--trash", path}, [=, this](const QByteArray &) {
        say(tr("Moved to the Trash: %1").arg(QFileInfo(path).fileName()));
        loadInbox();
    });
}

void Backend::toDocuments(const QString &path) {
    run("notes-file", {"--documents", path}, [=, this](const QByteArray &out) {
        say(tr("Moved to %1").arg(QString::fromUtf8(out).trimmed().section('/', -2)));
        loadInbox();
    });
}

void Backend::laterItem(const QString &path) {
    run("notes-file", {"--later", path}, [=, this](const QByteArray &) {
        say(tr("Until tomorrow: %1").arg(QFileInfo(path).fileName()));
        loadInbox();
    });
}
