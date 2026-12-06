package com.logsreader.model;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Represents a single parsed log line with its 1-based line number, severity level,
 * optional parsed timestamp, and stack-trace continuation flag.
 */
public record LogLine(
        long lineNumber,
        String rawText,
        LogLevel level,
        Instant timestamp,
        boolean stackTraceContinuation
) {
    private static final Pattern ISO_TS = Pattern.compile("(\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}:\\d{2})");
    private static final Pattern SLASH_TS = Pattern.compile("(\\d{4}/\\d{2}/\\d{2} \\d{2}:\\d{2}:\\d{2})");
    private static final Pattern APACHE_TS = Pattern.compile("\\[(\\d{2}/[A-Za-z]{3}/\\d{4}:\\d{2}:\\d{2}:\\d{2})");
    private static final Pattern SYSLOG_TS = Pattern.compile("^([A-Za-z]{3}\\s+\\d{1,2} \\d{2}:\\d{2}:\\d{2})");

    private static final DateTimeFormatter ISO_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter SLASH_FMT = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss");
    private static final DateTimeFormatter APACHE_FMT = DateTimeFormatter.ofPattern("dd/MMM/yyyy:HH:mm:ss", Locale.ENGLISH);
    private static final DateTimeFormatter SYSLOG_FMT = DateTimeFormatter.ofPattern("yyyy MMM d HH:mm:ss", Locale.ENGLISH);

    private static final Pattern STACK_LINE = Pattern.compile("^(\\s+at\\s+|\\s+\\.\\.\\.\\s+\\d+\\s+more|Caused by:|Suppressed:|#\\d+\\s+|\\t+).*");

    public static LogLine of(long lineNumber, String rawText) {
        String safeText = rawText == null ? "" : rawText;
        return new LogLine(
                lineNumber,
                safeText,
                LogLevel.detect(safeText),
                parseTimestamp(safeText),
                isStackTraceLine(safeText)
        );
    }

    public static boolean isStackTraceLine(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        return STACK_LINE.matcher(text).matches();
    }

    public static Instant parseTimestamp(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            Matcher m = ISO_TS.matcher(text);
            if (m.find()) {
                LocalDateTime dt = LocalDateTime.parse(m.group(1).replace('T', ' '), ISO_FMT);
                return dt.atZone(ZoneId.systemDefault()).toInstant();
            }
            m = SLASH_TS.matcher(text);
            if (m.find()) {
                LocalDateTime dt = LocalDateTime.parse(m.group(1), SLASH_FMT);
                return dt.atZone(ZoneId.systemDefault()).toInstant();
            }
            m = APACHE_TS.matcher(text);
            if (m.find()) {
                LocalDateTime dt = LocalDateTime.parse(m.group(1), APACHE_FMT);
                return dt.atZone(ZoneId.systemDefault()).toInstant();
            }
            m = SYSLOG_TS.matcher(text);
            if (m.find()) {
                String normalized = LocalDate.now().getYear() + " " + m.group(1).replaceAll("\\s+", " ");
                LocalDateTime dt = LocalDateTime.parse(normalized, SYSLOG_FMT);
                return dt.atZone(ZoneId.systemDefault()).toInstant();
            }
        } catch (Exception ignored) {
        }
        return null;
    }
}
