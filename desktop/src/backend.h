#pragma once

#include <QJsonObject>
#include <QObject>
#include <QTimer>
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
    Q_INVOKABLE void guessCommunity(const QString &path, const QString &text);
    Q_INVOKABLE void fileItem(const QString &path, const QString &community, const QString &kind,
                              const QString &tags, const QString &name, bool card);
    Q_INVOKABLE void trashItem(const QString &path);
    Q_INVOKABLE void laterItem(const QString &path);
    Q_INVOKABLE void clearError();

signals:
    void resultsChanged();
    void searchingChanged();
    void mapChanged();
    void communityMapChanged();
    void inboxChanged();
    void booxChanged();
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
    QVariantMap m_map, m_communityMap, m_inbox, m_boox;
    QString m_error, m_status;
    int m_busy = 0;
    QTimer m_statusTimer;
};
