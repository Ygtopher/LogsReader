package com.logsreader.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LogLevelTest {

    @Test
    void detectsStandardLevels() {
        assertEquals(LogLevel.ERROR, LogLevel.detect("2026-12-06 ERROR Failed to bind port 8080"));
        assertEquals(LogLevel.ERROR, LogLevel.detect("CRITICAL: Out of memory"));
        assertEquals(LogLevel.WARN, LogLevel.detect("[WARN] Disk usage above 85%"));
        assertEquals(LogLevel.INFO, LogLevel.detect("INFO  Server started in 1.2s"));
        assertEquals(LogLevel.DEBUG, LogLevel.detect("DEBUG: Evaluating rule #4"));
        assertEquals(LogLevel.TRACE, LogLevel.detect("TRACE entering method process()"));
        assertEquals(LogLevel.OTHER, LogLevel.detect("Plain output without severity"));
    }

    @Test
    void handlesBlankOrNullLines() {
        assertEquals(LogLevel.OTHER, LogLevel.detect(null));
        assertEquals(LogLevel.OTHER, LogLevel.detect("   "));
    }
}
