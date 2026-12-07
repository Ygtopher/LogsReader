package com.logsreader.model;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * User-configurable alert and quiet-mode settings for log notifications.
 */
public class AlertConfig {
    private boolean doNotDisturb = false;
    private boolean skipWhenFocused = true;
    private boolean notifyOnWarn = false;
    private boolean playSound = true;
    private String customKeywords = "";

    public boolean isDoNotDisturb() {
        return doNotDisturb;
    }

    public void setDoNotDisturb(boolean doNotDisturb) {
        this.doNotDisturb = doNotDisturb;
    }

    public boolean isSkipWhenFocused() {
        return skipWhenFocused;
    }

    public void setSkipWhenFocused(boolean skipWhenFocused) {
        this.skipWhenFocused = skipWhenFocused;
    }

    public boolean isNotifyOnWarn() {
        return notifyOnWarn;
    }

    public void setNotifyOnWarn(boolean notifyOnWarn) {
        this.notifyOnWarn = notifyOnWarn;
    }

    public boolean isPlaySound() {
        return playSound;
    }

    public void setPlaySound(boolean playSound) {
        this.playSound = playSound;
    }

    public String getCustomKeywords() {
        return customKeywords == null ? "" : customKeywords;
    }

    public void setCustomKeywords(String customKeywords) {
        this.customKeywords = customKeywords == null ? "" : customKeywords.trim();
    }

    /**
     * Returns true if {@code line} should trigger an alert/store event under current rules.
     */
    public boolean matchesAlert(LogLine line) {
        if (line == null) {
            return false;
        }
        if (line.level() == LogLevel.ERROR) {
            return true;
        }
        if (notifyOnWarn && line.level() == LogLevel.WARN) {
            return true;
        }
        List<String> keywords = parsedKeywords();
        if (keywords.isEmpty()) {
            return false;
        }
        String lower = line.rawText().toLowerCase(Locale.ROOT);
        for (String kw : keywords) {
            if (lower.contains(kw)) {
                return true;
            }
        }
        return false;
    }

    public List<String> parsedKeywords() {
        if (customKeywords == null || customKeywords.isBlank()) {
            return List.of();
        }
        return Arrays.stream(customKeywords.split(","))
                .map(s -> s.trim().toLowerCase(Locale.ROOT))
                .filter(s -> !s.isEmpty())
                .toList();
    }
}
