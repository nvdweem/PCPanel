package com.getpcpanel.alerts.platform.windows;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.alerts.NotificationWatch;
import com.getpcpanel.platform.WindowsBuild;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.PointerByReference;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.log4j.Log4j2;

/**
 * The toasts in the Windows notification center, read from its own database
 * ({@code %LOCALAPPDATA%\Microsoft\Windows\Notifications\wpndatabase.db}) with the SQLite built into Windows. Works
 * for any app, unlike the notification listener API, which is for Store apps. Each app is named by its handler id
 * ({@code com.squirrel.Discord.Discord}, {@code MSTeams_8wekyb3d8bbwe!MSTeams}), lower-cased.
 *
 * <p>The database is opened read-only for each look and closed again. Windows keeps it in WAL mode, where a reader
 * never blocks the writer; a look that finds it locked or unreadable keeps the previous answer rather than reporting
 * every notification gone.
 */
@Log4j2
@WindowsBuild
@ApplicationScoped
class WindowsNotificationWatch implements NotificationWatch {
    /** Per handler its newest arrival, its count and the payload of its newest (SQLite takes a bare column from the MAX row). */
    private static final String QUERY = "SELECT h.PrimaryId, MAX(n.ArrivalTime), COUNT(*), n.Payload FROM Notification n"
            + " JOIN NotificationHandler h ON n.HandlerId = h.RecordId WHERE n.Type = 'toast' GROUP BY h.PrimaryId";
    private static final Pattern ENTITY = Pattern.compile("&(lt|gt|amp|quot|apos|#[0-9]+|#[xX][0-9a-fA-F]+);");
    private static final Pattern TEXT = Pattern.compile("<text\\b[^>]*>(.*?)</text>", Pattern.DOTALL);
    private static final int BUSY_TIMEOUT_MS = 20;

    private Map<String, Info> last = Map.of();
    private final Set<String> seen = new LinkedHashSet<>();
    private boolean warned;

    @Override
    public synchronized Set<String> appsWithNotifications() {
        return newestNotifications().keySet();
    }

    @Override
    public synchronized Map<String, Long> newestNotifications() {
        var result = new HashMap<String, Long>();
        notifications().forEach((app, info) -> result.put(app, info.newest()));
        return result;
    }

    @Override
    public synchronized Map<String, Info> notifications() {
        database().flatMap(db -> read(db, QUERY)).ifPresent(read -> {
            last = read;
            seen.addAll(read.keySet());
        });
        return last;
    }

    /**
     * The apps seen with toasts in the notification center since the app started. Windows registers hundreds of
     * handlers (one per website that may notify, system components), so only those that showed something are listed.
     */
    @Override
    public synchronized Set<String> sources() {
        notifications();
        return Set.copyOf(seen);
    }

    private Optional<Path> database() {
        var base = System.getenv("LOCALAPPDATA");
        var path = base == null ? null : Path.of(base, "Microsoft", "Windows", "Notifications", "wpndatabase.db");
        if (path == null || !Files.isRegularFile(path)) {
            if (!warned) {
                warned = true;
                log.info("No Windows notification database at {}; notification lights for app notifications stay off", path);
            }
            return Optional.empty();
        }
        return Optional.of(path);
    }

    /**
     * The rows of {@code sql} (a handler id, its newest arrival, its count and its newest payload) by lower-case handler id,
     * two that meet merged; empty when the database could not be read.
     */
    static Optional<Map<String, Info>> read(Path database, String sql) {
        WinSqlite3 sqlite;
        try {
            sqlite = WinSqlite3.INSTANCE;
        } catch (Throwable e) {
            log.debug("winsqlite3.dll is not available: {}", e.toString());
            return Optional.empty();
        }
        var dbRef = new PointerByReference();
        var rc = sqlite.sqlite3_open_v2(utf8(database.toString()), dbRef, WinSqlite3.SQLITE_OPEN_READONLY, null);
        var db = dbRef.getValue();
        try {
            if (rc != WinSqlite3.SQLITE_OK || db == null) {
                log.debug("Unable to open {} (SQLite {})", database, rc);
                return Optional.empty();
            }
            sqlite.sqlite3_busy_timeout(db, BUSY_TIMEOUT_MS);
            return query(sqlite, db, sql);
        } finally {
            if (db != null) {
                sqlite.sqlite3_close(db);
            }
        }
    }

    private static Optional<Map<String, Info>> query(WinSqlite3 sqlite, Pointer db, String sql) {
        var stmtRef = new PointerByReference();
        var rc = sqlite.sqlite3_prepare_v2(db, utf8(sql), -1, stmtRef, null);
        var stmt = stmtRef.getValue();
        try {
            if (rc != WinSqlite3.SQLITE_OK || stmt == null) {
                log.debug("Unable to read the notification database (SQLite {})", rc);
                return Optional.empty();
            }
            var result = new HashMap<String, Info>();
            while ((rc = sqlite.sqlite3_step(stmt)) == WinSqlite3.SQLITE_ROW) {
                var handler = text(sqlite.sqlite3_column_text(stmt, 0));
                if (StringUtils.isNotBlank(handler)) {
                    var texts = texts(text(sqlite.sqlite3_column_text(stmt, 3)));
                    var info = new Info(sqlite.sqlite3_column_int64(stmt, 1), (int) sqlite.sqlite3_column_int64(stmt, 2),
                            texts.isEmpty() ? null : texts.getFirst(), texts.size() < 2 ? null : texts.get(1));
                    result.merge(handler.toLowerCase(Locale.ROOT), info, WindowsNotificationWatch::merge);
                }
            }
            if (rc != WinSqlite3.SQLITE_DONE) {
                log.debug("Reading the notification database stopped (SQLite {})", rc);
                return Optional.empty();
            }
            return Optional.of(result);
        } finally {
            if (stmt != null) {
                sqlite.sqlite3_finalize(stmt);
            }
        }
    }

    /** Two handlers that differ only in case: the counts add up, the newest tells the rest. */
    private static Info merge(Info a, Info b) {
        var newer = a.newest() >= b.newest() ? a : b;
        return new Info(newer.newest(), a.count() + b.count(), newer.title(), newer.text());
    }

    /** The non-blank {@code <text>} elements of a toast's XML, unescaped, in order. */
    static List<String> texts(@Nullable String payload) {
        if (payload == null) {
            return List.of();
        }
        var result = new ArrayList<String>();
        var matcher = TEXT.matcher(payload);
        while (matcher.find()) {
            var text = unescapeXml(matcher.group(1)).strip();
            if (!text.isEmpty()) {
                result.add(text);
            }
        }
        return result;
    }

    /** XML's five named entities and numeric character references as the characters they stand for. */
    static String unescapeXml(String xml) {
        var matcher = ENTITY.matcher(xml);
        var result = new StringBuilder();
        while (matcher.find()) {
            var entity = matcher.group(1);
            String replacement = switch (entity) {
                case "lt" -> "<";
                case "gt" -> ">";
                case "amp" -> "&";
                case "quot" -> "\"";
                case "apos" -> "'";
                default -> {
                    try {
                        var code = entity.startsWith("#x") || entity.startsWith("#X") ? Integer.parseInt(entity.substring(2), 16) : Integer.parseInt(entity.substring(1));
                        yield Character.isValidCodePoint(code) ? Character.toString(code) : matcher.group();
                    } catch (NumberFormatException e) {
                        yield matcher.group();
                    }
                }
            };
            matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    @Nullable
    private static String text(@Nullable Pointer utf8) {
        return utf8 == null ? null : utf8.getString(0, StandardCharsets.UTF_8.name());
    }

    private static byte[] utf8(String text) {
        var bytes = text.getBytes(StandardCharsets.UTF_8);
        var result = new byte[bytes.length + 1];
        System.arraycopy(bytes, 0, result, 0, bytes.length);
        return result;
    }
}
