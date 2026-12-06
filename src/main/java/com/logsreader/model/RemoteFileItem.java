package com.logsreader.model;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * Represents a remote file or directory returned by SFTP listing.
 */
public record RemoteFileItem(
        String name,
        String fullPath,
        boolean directory,
        long sizeBytes,
        long modifiedEpochSeconds,
        String permissions
) {
    private static final DateTimeFormatter DATE_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    public String formattedSize() {
        if (directory) {
            return "<DIR>";
        }
        if (sizeBytes < 1024) {
            return sizeBytes + " B";
        }
        double kb = sizeBytes / 1024.0;
        if (kb < 1024) {
            return String.format("%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024) {
            return String.format("%.1f MB", mb);
        }
        return String.format("%.2f GB", mb / 1024.0);
    }

    public String formattedModifiedTime() {
        if (modifiedEpochSeconds <= 0) {
            return "";
        }
        return DATE_FORMATTER.format(Instant.ofEpochSecond(modifiedEpochSeconds));
    }
}
