package com.logsreader.service;

import com.logsreader.model.LogLevel;
import com.logsreader.model.LogLine;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Evaluates whether a {@link LogLine} matches active level toggles, time-range filter, and text/regex queries.
 */
public class LogFilter {

    public enum TimeRange {
        ALL("All Time"),
        LAST_15M("Last 15m"),
        LAST_1H("Last 1h"),
        TODAY("Today");

        private final String label;

        TimeRange(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private final Set<LogLevel> enabledLevels;
    private String query = "";
    private boolean regexMode = false;
    private boolean caseSensitive = false;
    private TimeRange timeRange = TimeRange.ALL;
    private boolean groupStackTraces = true;
    private Pattern compiledPattern;
    private String patternError;

    public LogFilter() {
        this.enabledLevels = EnumSet.allOf(LogLevel.class);
    }

    public void setLevelEnabled(LogLevel level, boolean enabled) {
        if (enabled) {
            enabledLevels.add(level);
        } else {
            enabledLevels.remove(level);
        }
    }

    public boolean isLevelEnabled(LogLevel level) {
        return enabledLevels.contains(level);
    }

    public void setQuery(String query, boolean regexMode, boolean caseSensitive) {
        this.query = query == null ? "" : query;
        this.regexMode = regexMode;
        this.caseSensitive = caseSensitive;
        recompile();
    }

    public void setTimeRange(TimeRange timeRange) {
        this.timeRange = timeRange == null ? TimeRange.ALL : timeRange;
    }

    public TimeRange getTimeRange() {
        return timeRange;
    }

    public void setGroupStackTraces(boolean groupStackTraces) {
        this.groupStackTraces = groupStackTraces;
    }

    public boolean isGroupStackTraces() {
        return groupStackTraces;
    }

    public String getPatternError() {
        return patternError;
    }

    public boolean matches(LogLine line) {
        return matches(line, Instant.now());
    }

    public boolean matches(LogLine line, Instant now) {
        if (line == null || !enabledLevels.contains(line.level())) {
            return false;
        }
        if (!matchesTimeRange(line, now)) {
            return false;
        }
        if (query.isEmpty()) {
            return true;
        }
        String text = line.rawText();
        if (regexMode) {
            if (patternError != null) {
                return false;
            }
            return compiledPattern != null && compiledPattern.matcher(text).find();
        }
        if (caseSensitive) {
            return text.contains(query);
        }
        return text.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT));
    }

    private boolean matchesTimeRange(LogLine line, Instant now) {
        if (timeRange == TimeRange.ALL || line.timestamp() == null) {
            return true;
        }
        Instant ts = line.timestamp();
        return switch (timeRange) {
            case ALL -> true;
            case LAST_15M -> !ts.isBefore(now.minus(Duration.ofMinutes(15)));
            case LAST_1H -> !ts.isBefore(now.minus(Duration.ofHours(1)));
            case TODAY -> {
                Instant startOfDay = LocalDate.now(ZoneId.systemDefault())
                        .atStartOfDay(ZoneId.systemDefault())
                        .toInstant();
                yield !ts.isBefore(startOfDay);
            }
        };
    }

    private void recompile() {
        patternError = null;
        compiledPattern = null;
        if (!regexMode || query.isEmpty()) {
            return;
        }
        try {
            int flags = caseSensitive ? 0 : Pattern.CASE_INSENSITIVE;
            compiledPattern = Pattern.compile(query, flags);
        } catch (PatternSyntaxException ex) {
            patternError = ex.getDescription();
        }
    }
}
