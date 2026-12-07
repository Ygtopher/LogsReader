package com.logsreader.service;

import com.logsreader.model.AlertConfig;
import com.logsreader.model.ErrorEntry;
import com.logsreader.model.LogLine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ErrorInboxServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void deduplicatesRepeatedErrorsAndPersistsAcrossRestarts() throws IOException {
        Path storeFile = tempDir.resolve("error-history.json");
        ErrorInboxService inbox = new ErrorInboxService(storeFile);

        LogLine e1 = LogLine.of(10, "2026-12-07 10:00:01 ERROR [pid 101] Connection refused to 10.0.0.5");
        LogLine e2 = LogLine.of(25, "2026-12-07 10:01:15 ERROR [pid 999] Connection refused to 10.0.0.5");

        inbox.recordError("conn-1", "Prod-191", "FILE:/var/log/httpd/error_log", "error_log", e1);
        inbox.recordError("conn-1", "Prod-191", "FILE:/var/log/httpd/error_log", "error_log", e2);

        assertEquals(1, inbox.getEntries().size());
        ErrorEntry grouped = inbox.getEntries().get(0);
        assertEquals(2, grouped.getCount());
        assertEquals(25, grouped.getLatestLineNumber());
        assertEquals(2, grouped.getOccurrences().size());
        assertEquals(25, grouped.getOccurrences().get(0).lineNumber());
        assertEquals(10, grouped.getOccurrences().get(1).lineNumber());

        inbox.saveToDisk();

        ErrorInboxService reloaded = new ErrorInboxService(storeFile);
        assertEquals(1, reloaded.getEntries().size());
        assertEquals(2, reloaded.getEntries().get(0).getCount());

        Path report = tempDir.resolve("report.md");
        reloaded.exportReport(report);
        String md = Files.readString(report);
        assertTrue(md.contains("[x2]"));
        assertTrue(md.contains("Prod-191"));
    }

    @Test
    void matchesCustomKeywordsAndWarnSetting() {
        AlertConfig config = new AlertConfig();
        LogLine warn = LogLine.of(1, "WARN Slow query took 4200ms");
        LogLine gateway = LogLine.of(2, "INFO Upstream returned 502 Bad Gateway");

        assertFalse(config.matchesAlert(warn));
        assertFalse(config.matchesAlert(gateway));

        config.setNotifyOnWarn(true);
        config.setCustomKeywords("502 Bad Gateway, Deadlock");

        assertTrue(config.matchesAlert(warn));
        assertTrue(config.matchesAlert(gateway));
    }
}
