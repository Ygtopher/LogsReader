package com.logsreader.service;

import com.logsreader.model.LogLevel;
import com.logsreader.model.LogLine;
import org.junit.jupiter.api.Test;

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
}
