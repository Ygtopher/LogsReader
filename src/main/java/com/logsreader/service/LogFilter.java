package com.logsreader.service;

import com.logsreader.model.LogLevel;
import com.logsreader.model.LogLine;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Evaluates whether a {@link LogLine} matches active level toggles and text/regex queries.
 */
public class LogFilter {
    private final Set<LogLevel> enabledLevels;
    private String query = "";
    private boolean regexMode = false;
    private boolean caseSensitive = false;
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

    public String getPatternError() {
        return patternError;
    }

    public boolean matches(LogLine line) {
        if (line == null || !enabledLevels.contains(line.level())) {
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
