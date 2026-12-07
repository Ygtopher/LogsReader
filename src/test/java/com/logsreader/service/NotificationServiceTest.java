package com.logsreader.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NotificationServiceTest {

    @Test
    void rateLimitsNotificationsPerSource() {
        NotificationService svc = new NotificationService(8_000L);
        assertTrue(svc.shouldNotify("FILE:/var/log/httpd/error_log", 10_000L));
        assertFalse(svc.shouldNotify("FILE:/var/log/httpd/error_log", 12_000L));
        assertTrue(svc.shouldNotify("FILE:/var/log/php-fpm/error.log", 12_000L));
        assertTrue(svc.shouldNotify("FILE:/var/log/httpd/error_log", 18_500L));
    }

    @Test
    void formatsAndTruncatesLongErrorMessages() {
        assertEquals("1 new ERROR detected:\nConnection refused",
                NotificationService.formatMessage(1, "Connection refused"));

        String longLine = "X".repeat(200);
        String formatted = NotificationService.formatMessage(3, longLine);
        assertTrue(formatted.startsWith("3 new ERROR lines detected:\n"));
        assertTrue(formatted.endsWith("..."));
    }
}
