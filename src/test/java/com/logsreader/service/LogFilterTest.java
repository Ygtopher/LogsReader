package com.logsreader.service;

import com.logsreader.model.LogLevel;
import com.logsreader.model.LogLine;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogFilterTest {

    @Test
    void filtersByLogLevel() {
        LogFilter filter = new LogFilter();
        LogLine err = LogLine.of(1, "ERROR Connection refused");
        LogLine info = LogLine.of(2, "INFO Started");

        assertTrue(filter.matches(err));
        assertTrue(filter.matches(info));

        filter.setLevelEnabled(LogLevel.INFO, false);
        assertTrue(filter.matches(err));
        assertFalse(filter.matches(info));
    }

    @Test
    void filtersByTextAndCaseSensitivity() {
        LogFilter filter = new LogFilter();
        LogLine line = LogLine.of(1, "INFO User Alice logged in");

        filter.setQuery("alice", false, false);
        assertTrue(filter.matches(line));

        filter.setQuery("alice", false, true);
        assertFalse(filter.matches(line));

        filter.setQuery("Alice", false, true);
        assertTrue(filter.matches(line));
    }

    @Test
    void filtersByRegexAndReportsInvalidPattern() {
        LogFilter filter = new LogFilter();
        LogLine line = LogLine.of(1, "ERROR status=503 path=/api/v1/orders");

        filter.setQuery("status=5\\d{2}", true, false);
        assertNull(filter.getPatternError());
        assertTrue(filter.matches(line));

        filter.setQuery("[unclosed", true, false);
        assertNotNull(filter.getPatternError());
        assertFalse(filter.matches(line));
    }

    @Test
    void detectsStackTraceContinuationAndFiltersByTimeRange() {
        LogLine stack = LogLine.of(10, "\tat com.example.Service.run(Service.java:42)");
        assertTrue(stack.stackTraceContinuation());

        Instant now = Instant.now();
        String recentTs = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                .format(LocalDateTime.ofInstant(now.minusSeconds(120), ZoneId.systemDefault()));
        String oldTs = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                .format(LocalDateTime.ofInstant(now.minusSeconds(3600), ZoneId.systemDefault()));

        LogLine recentLine = LogLine.of(11, recentTs + " INFO Recent event");
        LogLine oldLine = LogLine.of(12, oldTs + " INFO Old event");

        LogFilter filter = new LogFilter();
        filter.setTimeRange(LogFilter.TimeRange.LAST_15M);
        assertTrue(filter.matches(recentLine, now));
        assertFalse(filter.matches(oldLine, now));
    }
}
