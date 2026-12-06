package com.logsreader.model;

/**
 * Represents a single parsed log line with its 1-based line number and detected severity level.
 */
public record LogLine(long lineNumber, String rawText, LogLevel level) {
    public static LogLine of(long lineNumber, String rawText) {
        String safeText = rawText == null ? "" : rawText;
        return new LogLine(lineNumber, safeText, LogLevel.detect(safeText));
    }
}
