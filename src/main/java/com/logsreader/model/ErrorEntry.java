package com.logsreader.model;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * Deduplicated, grouped error record persisted across sessions and shown in the Global Error Inbox.
 */
public class ErrorEntry {
    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    private String serverLabel;
    private String connectionId;
    private String sourceKey;
    private String sourceLabel;
    private String fingerprint;
    private String sampleMessage;
    private long latestLineNumber;
    private int count;
    private long firstSeenEpochMillis;
    private long lastSeenEpochMillis;

    public ErrorEntry() {
    }

    public ErrorEntry(
            String serverLabel,
            String connectionId,
            String sourceKey,
            String sourceLabel,
            String fingerprint,
            String sampleMessage,
            long latestLineNumber,
            long timestampMillis
    ) {
        this.serverLabel = serverLabel;
        this.connectionId = connectionId;
        this.sourceKey = sourceKey;
        this.sourceLabel = sourceLabel;
        this.fingerprint = fingerprint;
        this.sampleMessage = sampleMessage;
        this.latestLineNumber = latestLineNumber;
        this.count = 1;
        this.firstSeenEpochMillis = timestampMillis;
        this.lastSeenEpochMillis = timestampMillis;
    }

    public void recordOccurrence(String newSample, long lineNumber, long timestampMillis, String activeConnectionId) {
        this.count++;
        this.sampleMessage = newSample;
        this.latestLineNumber = lineNumber;
        this.lastSeenEpochMillis = timestampMillis;
        this.connectionId = activeConnectionId;
    }

    public String formattedLastSeen() {
        return lastSeenEpochMillis > 0 ? TIME_FMT.format(Instant.ofEpochMilli(lastSeenEpochMillis)) : "";
    }

    public String formattedFirstSeen() {
        return firstSeenEpochMillis > 0 ? TIME_FMT.format(Instant.ofEpochMilli(firstSeenEpochMillis)) : "";
    }

    public String getServerLabel() {
        return serverLabel == null ? "" : serverLabel;
    }

    public String getConnectionId() {
        return connectionId == null ? "" : connectionId;
    }

    public String getSourceKey() {
        return sourceKey == null ? "" : sourceKey;
    }

    public String getSourceLabel() {
        return sourceLabel == null ? "" : sourceLabel;
    }

    public String getFingerprint() {
        return fingerprint == null ? "" : fingerprint;
    }

    public String getSampleMessage() {
        return sampleMessage == null ? "" : sampleMessage;
    }

    public long getLatestLineNumber() {
        return latestLineNumber;
    }

    public int getCount() {
        return count;
    }

    public long getFirstSeenEpochMillis() {
        return firstSeenEpochMillis;
    }

    public long getLastSeenEpochMillis() {
        return lastSeenEpochMillis;
    }
}
