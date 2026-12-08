#pragma once

#include <QJsonObject>
#include <QObject>
#include <QTimer>
#include <QUrl>
#include <QVariantList>
#include <QVariantMap>
#include <functional>

// folio's work, for QML: searching, the projects map, the filing inbox and the
// Boox overview. The notes system's own commands do the work and answer in
// JSON (notes-search, notes-map --app-json, notes-file --json, notes-boox
// --json), so the rules for filing, tagging and reviews live in one place and
// folio only shows them and passes on what you decide.
class Backend : public QObject {
    Q_OBJECT
    Q_PROPERTY(QVariantList results READ results NOTIFY resultsChanged)
    Q_PROPERTY(QString searchInfo READ searchInfo NOTIFY resultsChanged)
    Q_PROPERTY(bool searching READ searching NOTIFY searchingChanged)
    Q_PROPERTY(QVariantMap map READ map NOTIFY mapChanged)
    Q_PROPERTY(QVariantMap communityMap READ communityMap NOTIFY communityMapChanged)
    Q_PROPERTY(QVariantMap inbox READ inbox NOTIFY inboxChanged)
    Q_PROPERTY(QVariantMap boox READ boox NOTIFY booxChanged)
    Q_PROPERTY(QVariantMap source READ source NOTIFY sourceChanged)
    Q_PROPERTY(QVariantMap suggestions READ suggestions NOTIFY suggestionsChanged)
    Q_PROPERTY(QVariantMap related READ related NOTIFY relatedChanged)
    Q_PROPERTY(QVariantMap passages READ passages NOTIFY passagesChanged)
    Q_PROPERTY(QString made READ made NOTIFY madeChanged)
    Q_PROPERTY(QString error READ error NOTIFY errorChanged)
    Q_PROPERTY(QString status READ status NOTIFY statusChanged)
    Q_PROPERTY(bool busy READ busy NOTIFY busyChanged)

public:
    // binDirectory: where the notes commands are looked for first (tests pass
    // fake ones); socketPath: notes-search's socket.
    explicit Backend(QObject *parent = nullptr, const QString &binDirectory = {}, const QString &socketPath = {});

    QVariantList results() const { return m_results; }
    QString searchInfo() const { return m_searchInfo; }
    bool searching() const { return m_searching; }
    QVariantMap map() const { return m_map; }
    QVariantMap communityMap() const { return m_communityMap; }
    QVariantMap inbox() const { return m_inbox; }
    QVariantMap boox() const { return m_boox; }
    QVariantMap source() const { return m_source; }
    QVariantMap suggestions() const { return m_suggestions; }
    QVariantMap related() const { return m_related; }
    QVariantMap passages() const { return m_passages; }
    QString made() const { return m_made; }
    QString error() const { return m_error; }
    QString status() const { return m_status; }
    bool busy() const { return m_busy > 0; }

    // "@pmls +pdf why do food webs" → {q: "why do food webs", community: "pmls", kind: "pdf"}.
    static QVariantMap parseQuery(const QString &text);
    // Where a command is: the bin directory, then PATH, then ~/.local/bin.
    QString tool(const QString &name) const;

    Q_INVOKABLE void search(const QString &text);
    Q_INVOKABLE void open(const QString &path, int line = 0, int page = 0);
    Q_INVOKABLE void loadMap();
    Q_INVOKABLE void loadCommunity(const QString &slug);
    Q_INVOKABLE void loadInbox();
    Q_INVOKABLE void loadBoox();
    // One source, merged in reading order: the Reading page.
    Q_INVOKABLE void loadSource(const QString &slug);
    // A file's URL for QML (PDFs, pictures of ink).
    Q_INVOKABLE QUrl fileUrl(const QString &path) const { return QUrl::fromLocalFile(path); }
    Q_INVOKABLE void guessCommunity(const QString &path, const QString &text);
    // Where an inbox item probably goes (notes-file --suggest): projects, tags, folders, notes it could join.
    Q_INVOKABLE void suggest(const QString &path);
    // dest: a folder inside the project (empty: the usual place); append: a note to add it to instead.
    Q_INVOKABLE void fileItem(const QString &path, const QString &community, const QString &kind,
                              const QString &tags, const QString &name, bool card,
                              const QString &dest = {}, const QString &append = {});
    // A Boox note filed by itself: back to the inbox, or keep it where it went.
    Q_INVOKABLE void undoAuto(const QString &path);
    Q_INVOKABLE void keepAuto(const QString &path);
    Q_INVOKABLE void trashItem(const QString &path);
    Q_INVOKABLE void laterItem(const QString &path);
    // Not notes material: to ~/Documents.
    Q_INVOKABLE void toDocuments(const QString &path);
    Q_INVOKABLE void clearError();

    // Learning from a source. key names what was asked about (an entry's id),
    // so a late answer for another entry is told apart.
    // What your other notes say about a text, the source's own files left out: {key, results}.
    Q_INVOKABLE void findRelated(const QString &key, const QString &text, const QStringList &exclude);
    // Where one file says most about a text, its best passages: {key, hits}.
    Q_INVOKABLE void findPassages(const QString &key, const QString &text, const QString &path);
    // A question of yours, on a Boox highlight (its id) or else a page; the Boox takes it in.
    Q_INVOKABLE void askQuestion(const QString &slug, const QString &text, int page, const QString &highlight);
    // Your answer to a question, into the source's reading card; the source reloads.
    Q_INVOKABLE void answer(const QString &slug, const QString &id, const QString &text);
    // A note of your own from a source, in its project; made says where it went.
    Q_INVOKABLE void makeNote(const QString &slug, const QString &title, const QString &text, const QString &tags,
                              int page, const QString &quote);

signals:
    void resultsChanged();
    void searchingChanged();
    void mapChanged();
    void communityMapChanged();
    void inboxChanged();
    void booxChanged();
    void sourceChanged();
    void suggestionsChanged();
    void relatedChanged();
    void passagesChanged();
    void madeChanged();
    void answered(const QString &id);
    void asked(const QString &id);
    void errorChanged();
    void statusChanged();
    void busyChanged();
    void communityGuessed(const QString &path, const QString &slug);

private:
    using Json = std::function<void(const QJsonObject &)>;
    void ask(const QVariantMap &request, const Json &done);
    void askByCommand(const QVariantMap &request, const Json &done);
    void run(const QString &name, const QStringList &args, const std::function<void(const QByteArray &)> &done,
             bool loading = true);
    void runJson(const QString &name, const QStringList &args, const Json &done);
    void setError(const QString &error);
    void say(const QString &status);

    QString m_bin, m_socket;
    QVariantList m_results;
    QString m_searchInfo;
    bool m_searching = false;
    int m_sequence = 0;
    QVariantMap m_map, m_communityMap, m_inbox, m_boox, m_source, m_suggestions, m_related, m_passages;
    QString m_made;
    int m_relatedSequence = 0, m_passagesSequence = 0;
    QString m_error, m_status;
    int m_busy = 0;
    QTimer m_statusTimer;
};
