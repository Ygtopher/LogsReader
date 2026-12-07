package com.logsreader.model;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Deduplicated, grouped error record persisted across sessions and shown in the Global Error Inbox.
 */
public class ErrorEntry {
    private static final int MAX_STORED_OCCURRENCES = 100;
    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    public record ErrorOccurrence(long lineNumber, long timestampMillis, String rawMessage) {
        public String formattedTime() {
            return timestampMillis > 0 ? TIME_FMT.format(Instant.ofEpochMilli(timestampMillis)) : "";
        }
    }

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
    private List<ErrorOccurrence> occurrences = new ArrayList<>();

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
        this.occurrences.add(new ErrorOccurrence(latestLineNumber, timestampMillis, sampleMessage));
    }

    public void recordOccurrence(String newSample, long lineNumber, long timestampMillis, String activeConnectionId) {
        this.count++;
        this.sampleMessage = newSample;
        this.latestLineNumber = lineNumber;
        this.lastSeenEpochMillis = timestampMillis;
        this.connectionId = activeConnectionId;
        if (this.occurrences == null) {
            this.occurrences = new ArrayList<>();
        }
        this.occurrences.add(0, new ErrorOccurrence(lineNumber, timestampMillis, newSample));
        if (this.occurrences.size() > MAX_STORED_OCCURRENCES) {
            this.occurrences.subList(MAX_STORED_OCCURRENCES, this.occurrences.size()).clear();
        }
    }

    public List<ErrorOccurrence> getOccurrences() {
        if (occurrences == null || occurrences.isEmpty()) {
            return List.of(new ErrorOccurrence(latestLineNumber, lastSeenEpochMillis, getSampleMessage()));
        }
        return occurrences;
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
