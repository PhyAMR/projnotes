#pragma once

#include <QFileSystemWatcher>
#include <QHash>
#include <QObject>
#include <QProcess>
#include <QStringList>
#include <QTimer>

// Follows the Omarchy theme live: its accent, its background and text colours
// (folio is mostly text, so it takes the whole palette, not only the accent),
// six colours for the map's projects, and Hyprland's window rounding.
class Theme : public QObject {
    Q_OBJECT
    Q_PROPERTY(QString accent READ accent NOTIFY changed)
    Q_PROPERTY(QString accentForeground READ accentForeground NOTIFY changed)
    Q_PROPERTY(QString background READ background NOTIFY changed)
    Q_PROPERTY(QString surface READ surface NOTIFY changed)
    Q_PROPERTY(QString foreground READ foreground NOTIFY changed)
    Q_PROPERTY(QString muted READ muted NOTIFY changed)
    Q_PROPERTY(QString line READ line NOTIFY changed)
    Q_PROPERTY(QString selection READ selection NOTIFY changed)
    Q_PROPERTY(QStringList palette READ palette NOTIFY changed)
    Q_PROPERTY(int radius READ radius NOTIFY changed)
    Q_PROPERTY(bool dark READ dark NOTIFY changed)

public:
    explicit Theme(const QString &currentDirectory = {}, QObject *parent = nullptr, const QString &hyprctl = {});
    ~Theme() override;

    QString accent() const { return m_colors.value("accent"); }
    QString accentForeground() const;
    QString background() const { return m_colors.value("background"); }
    QString surface() const { return m_colors.value("surface"); }
    QString foreground() const { return m_colors.value("foreground"); }
    QString muted() const { return m_colors.value("muted"); }
    // For the maps' lines: the text colour, faded to 3:1 against the background.
    QString line() const { return m_colors.value("line"); }
    QString selection() const { return m_colors.value("selection"); }
    QStringList palette() const { return m_palette; }
    int radius() const { return m_radius; }
    bool dark() const { return m_dark; }

    static QString readAccent(const QString &path);
    // Every `name = "#rrggbb"` line of a colors.toml.
    static QHash<QString, QString> readColors(const QString &path);

signals:
    void changed();

private:
    void reload();
    void refreshRounding();

    QString m_directory;
    QHash<QString, QString> m_colors;
    QStringList m_palette;
    QFileSystemWatcher m_watcher;
    QTimer m_debounce;
    QString m_hyprctl;
    int m_radius = 0;
    bool m_dark = true;
    QProcess m_roundingProcess;
    QTimer m_roundingPoll, m_roundingTimeout;
};
