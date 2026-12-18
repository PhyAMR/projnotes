// Theme watching follows Omacut (MIT, David Heinemeier Hansson).
#include "theme.h"

#include <QColor>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonDocument>
#include <QJsonObject>
#include <QRegularExpression>
#include <QStandardPaths>
#include <algorithm>
#include <cmath>

namespace {
// Omarchy's default dark look, for a machine without Omarchy or a theme
// that leaves a colour out.
const QHash<QString, QString> fallbacks{
    {"accent", "#FFD60A"}, {"background", "#0e0e10"}, {"foreground", "#e6e6e6"},
    {"muted", "#6b6b72"},  {"selection", "#2a2a30"},
};
const QStringList paletteNames{"blue", "green", "magenta", "yellow", "cyan", "red"};
const QStringList paletteFallback{"#7aa2f7", "#9ece6a", "#bb9af7", "#e0af68", "#7dcfff", "#f7768e"};

// WCAG relative luminance and contrast ratio.
double luminance(const QColor &c) {
    auto linear = [](double v) { return v <= .04045 ? v / 12.92 : std::pow((v + .055) / 1.055, 2.4); };
    return .2126 * linear(c.redF()) + .7152 * linear(c.greenF()) + .0722 * linear(c.blueF());
}
double contrast(const QColor &a, const QColor &b) {
    const double x = luminance(a), y = luminance(b);
    return (std::max(x, y) + .05) / (std::min(x, y) + .05);
}

// The text colour mixed into the background just enough to stand 3:1 against
// it (WCAG's figure for lines and shapes): quieter than text, but it shows.
// A theme's muted colour is often fainter than that.
QString lineColour(const QColor &fg, const QColor &bg) {
    for (double t = .3; t < 1; t += .05) {
        const QColor c = QColor::fromRgbF(bg.redF() + t * (fg.redF() - bg.redF()),
                                          bg.greenF() + t * (fg.greenF() - bg.greenF()),
                                          bg.blueF() + t * (fg.blueF() - bg.blueF()));
        if (contrast(c, bg) >= 3)
            return c.name();
    }
    return fg.name();
}
}

Theme::Theme(const QString &directory, QObject *parent, const QString &hyprctl)
    : QObject(parent),
      m_directory(directory.isEmpty() ? QDir::homePath() + "/.local/state/omarchy/current" : directory) {
    m_debounce.setSingleShot(true);
    m_debounce.setInterval(80);
    connect(&m_watcher, &QFileSystemWatcher::directoryChanged, this, [this] { m_debounce.start(); });
    connect(&m_watcher, &QFileSystemWatcher::fileChanged, this, [this] { m_debounce.start(); });
    connect(&m_debounce, &QTimer::timeout, this, &Theme::reload);

    // Corners follow Hyprland's effective rounding, which themes and personal
    // overrides can both set, so ask hyprctl rather than reading its config.
    // Without Hyprland the corners stay sharp, like Omarchy's default.
    m_hyprctl = !hyprctl.isEmpty() ? hyprctl
              : directory.isEmpty() && !qEnvironmentVariableIsEmpty("HYPRLAND_INSTANCE_SIGNATURE")
                  ? QStandardPaths::findExecutable("hyprctl") : QString();
    m_roundingTimeout.setSingleShot(true);
    m_roundingTimeout.setInterval(500);
    connect(&m_roundingTimeout, &QTimer::timeout, &m_roundingProcess, &QProcess::kill);
    connect(&m_roundingProcess, &QProcess::errorOccurred, this, [this] { m_roundingTimeout.stop(); });
    connect(&m_roundingProcess, &QProcess::finished, this, [this](int code, QProcess::ExitStatus status) {
        m_roundingTimeout.stop();
        const auto value = QJsonDocument::fromJson(m_roundingProcess.readAllStandardOutput()).object().value("int");
        if (code != 0 || status != QProcess::NormalExit || !value.isDouble() || value.toInt(-1) < 0)
            return;
        if (value.toInt() != m_radius) {
            m_radius = value.toInt();
            emit changed();
        }
    });
    m_roundingPoll.setInterval(1000);
    connect(&m_roundingPoll, &QTimer::timeout, this, &Theme::refreshRounding);
    if (!m_hyprctl.isEmpty())
        m_roundingPoll.start();
    reload();
}

Theme::~Theme() {
    if (m_roundingProcess.state() != QProcess::NotRunning) {
        m_roundingProcess.kill();
        m_roundingProcess.waitForFinished(1000);
    }
}

void Theme::refreshRounding() {
    if (m_hyprctl.isEmpty() || m_roundingProcess.state() != QProcess::NotRunning)
        return;
    m_roundingProcess.start(m_hyprctl, {"-j", "getoption", "decoration:rounding"});
    m_roundingTimeout.start();
}

QHash<QString, QString> Theme::readColors(const QString &path) {
    QHash<QString, QString> colors;
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly))
        return colors;
    static const QRegularExpression line(R"re(^\s*([a-z_0-9]+)\s*=\s*["'](#[0-9a-fA-F]{6})["'])re",
                                         QRegularExpression::MultilineOption);
    auto it = line.globalMatch(QString::fromUtf8(file.readAll()));
    while (it.hasNext()) {
        const auto m = it.next();
        colors.insert(m.captured(1), m.captured(2));
    }
    return colors;
}

QString Theme::readAccent(const QString &path) {
    return readColors(path).value("accent", fallbacks.value("accent"));
}

// Black or white, whichever reads on the accent (WCAG relative luminance).
QString Theme::accentForeground() const {
    return luminance(QColor(accent())) > .179 ? "black" : "white";
}

void Theme::reload() {
    refreshRounding();
    const auto paths = m_watcher.files() + m_watcher.directories();
    if (!paths.isEmpty())
        m_watcher.removePaths(paths);

    // A theme switch replaces symlinks and files, so watch the parents too and
    // re-arm after every change. Watching the nearest existing ancestor means
    // installing Omarchy later works without restarting the app.
    QString ancestor = m_directory;
    while (!QFileInfo::exists(ancestor) && ancestor != "/")
        ancestor = QFileInfo(ancestor).absolutePath();
    QStringList candidates{ancestor, QFileInfo(ancestor).absolutePath(), m_directory,
                           m_directory + "/theme", m_directory + "/theme/colors.toml"};
    candidates.removeDuplicates();
    for (const auto &path : candidates)
        if (QFileInfo::exists(path))
            m_watcher.addPath(path);

    const auto read = readColors(m_directory + "/theme/colors.toml");
    QHash<QString, QString> colors;
    for (auto it = fallbacks.begin(); it != fallbacks.end(); ++it)
        colors.insert(it.key(), read.value(it.key(), it.value()));
    // Panels sit a step off the background: the theme's darker or lighter
    // background when it has one, else the background shaded a little.
    const QColor bg(colors.value("background"));
    colors.insert("surface", read.value("dark_background",
                                        (bg.lightness() < 128 ? bg.lighter(135) : bg.darker(108)).name()));
    colors.insert("line", lineColour(QColor(colors.value("foreground")), bg));
    QStringList palette;
    for (int i = 0; i < paletteNames.size(); ++i)
        palette << read.value(paletteNames[i], paletteFallback[i]);

    // Light or dark: the theme says (mode = "light"), else the background does.
    QFile file(m_directory + "/theme/colors.toml");
    const QString text = file.open(QIODevice::ReadOnly) ? QString::fromUtf8(file.readAll()) : QString();
    static const QRegularExpression modeLine(R"re(^\s*mode\s*=\s*["'](light|dark)["'])re", QRegularExpression::MultilineOption);
    const auto mode = modeLine.match(text);
    const bool dark = mode.hasMatch() ? mode.captured(1) == "dark" : bg.lightness() < 128;

    if (colors != m_colors || palette != m_palette || dark != m_dark) {
        m_colors = colors;
        m_palette = palette;
        m_dark = dark;
        emit changed();
    }
}
