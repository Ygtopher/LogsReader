package com.logsreader.service;

import com.logsreader.model.DetectedService;
import com.logsreader.model.ServiceType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServiceLogScannerTest {

    @Test
    void parsesDetectedServicesWithVersionsAndLogFiles() {
        String sampleOutput = """
                POSTGRESQL|1|16.4|/var/log/postgresql|postgresql-16-main.log
                HTTPD|1|2.4.58|/var/log/apache2|access.log,error.log
                PHP|1|8.3.6|/var/log|php8.3-fpm.log
                NGINX|1|1.24.0|/var/log/nginx|access.log,error.log
                MYSQL|1|8.0.39|/var/log/mysql|error.log
                REDIS|1|7.2.4|/var/log/redis|redis-server.log
                DOCKER|1|27.1.1||api-gateway,postgres-db
                """;

        List<DetectedService> services = ServiceLogScanner.parseScanOutput(sampleOutput);
        assertEquals(7, services.size());

        DetectedService pg = services.get(0);
        assertEquals(ServiceType.POSTGRESQL, pg.type());
        assertTrue(pg.installed());
        assertEquals("16.4", pg.version());
        assertEquals("/var/log/postgresql", pg.logDirectory());
        assertEquals(List.of("postgresql-16-main.log"), pg.logFiles());

        DetectedService httpd = services.get(1);
        assertEquals(ServiceType.HTTPD, httpd.type());
        assertEquals("2.4.58", httpd.version());
        assertEquals("/var/log/apache2", httpd.logDirectory());
        assertEquals(List.of("access.log", "error.log"), httpd.logFiles());

        DetectedService php = services.get(2);
        assertEquals(ServiceType.PHP, php.type());
        assertEquals("8.3.6", php.version());
        assertEquals("/var/log", php.logDirectory());
        assertEquals(List.of("php8.3-fpm.log"), php.logFiles());

        DetectedService docker = services.get(6);
        assertEquals(ServiceType.DOCKER, docker.type());
        assertEquals("27.1.1", docker.version());
        assertEquals(List.of("api-gateway", "postgres-db"), docker.logFiles());
    }

    @Test
    void handlesMissingServicesGracefully() {
        String sampleOutput = """
                POSTGRESQL|0|||
                HTTPD|0|||
                PHP|0|||
                """;

        List<DetectedService> services = ServiceLogScanner.parseScanOutput(sampleOutput);
        assertEquals(3, services.size());
        assertFalse(services.get(0).installed());
        assertEquals("", services.get(0).logDirectory());
        assertTrue(services.get(0).logFiles().isEmpty());
    }

    @Test
    void scanScriptHasNoEmbeddedSingleQuotes() {
        String script = ServiceLogScanner.buildScanScript().trim();
        long singleQuoteCount = script.chars().filter(ch -> ch == '\'').count();
        assertEquals(2, singleQuoteCount, "sh -c '...' must only contain opening and closing single quotes");
    }
}
