package com.logsreader.model;

import java.util.regex.Pattern;

/**
 * Standard log severity levels detected from raw log lines.
 */
public enum LogLevel {
    ERROR("ERROR"),
    WARN("WARN"),
    INFO("INFO"),
    DEBUG("DEBUG"),
    TRACE("TRACE"),
    OTHER("OTHER");

    private static final Pattern ERROR_PATTERN = Pattern.compile("\\b(ERROR|FATAL|SEVERE|CRITICAL|ERR|PANIC|EXCEPTION)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern WARN_PATTERN = Pattern.compile("\\b(WARN|WARNING)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern INFO_PATTERN = Pattern.compile("\\b(INFO|NOTICE)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern DEBUG_PATTERN = Pattern.compile("\\b(DEBUG)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern TRACE_PATTERN = Pattern.compile("\\b(TRACE|FINEST|FINER)\\b", Pattern.CASE_INSENSITIVE);

    private final String label;

    LogLevel(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    /**
     * Detects the most likely log level from a raw log line.
     */
    public static LogLevel detect(String line) {
        if (line == null || line.isBlank()) {
            return OTHER;
        }
        if (ERROR_PATTERN.matcher(line).find()) {
            return ERROR;
        }
        if (WARN_PATTERN.matcher(line).find()) {
            return WARN;
        }
        if (INFO_PATTERN.matcher(line).find()) {
            return INFO;
        }
        if (DEBUG_PATTERN.matcher(line).find()) {
            return DEBUG;
        }
        if (TRACE_PATTERN.matcher(line).find()) {
            return TRACE;
        }
        return OTHER;
    }
}
