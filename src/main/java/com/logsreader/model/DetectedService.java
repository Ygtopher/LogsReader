package com.logsreader.model;

import java.util.List;

/**
 * Result of scanning a remote Linux server for a service's installed version and log location.
 */
public record DetectedService(
        ServiceType type,
        boolean installed,
        String version,
        String logDirectory,
        List<String> logFiles
) {
    public String summaryLabel() {
        if (!installed && (logDirectory == null || logDirectory.isBlank())) {
            return type.getDisplayName() + " (Not found)";
        }
        String ver = (version == null || version.isBlank()) ? "installed" : version;
        return type.getDisplayName() + " " + ver;
    }
}
