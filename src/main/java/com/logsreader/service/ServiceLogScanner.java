package com.logsreader.service;

import com.jcraft.jsch.JSchException;
import com.logsreader.model.DetectedService;
import com.logsreader.model.ServiceType;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Scans a remote Linux server for PostgreSQL, httpd/Apache, and PHP/PHP-FPM versions
 * and resolves their corresponding log directories and files.
 */
public class ServiceLogScanner {

    /**
     * Runs the service detection script over SSH and returns parsed {@link DetectedService} entries.
     */
    public List<DetectedService> scan(SshService sshService) throws JSchException, IOException {
        String output = sshService.executeCommand(buildScanScript());
        return parseScanOutput(output);
    }

    /**
     * Builds a POSIX shell script that detects PostgreSQL, httpd/Apache, and PHP versions and log paths.
     */
    public static String buildScanScript() {
        return """
                sh -c '
                # PostgreSQL
                PG_VER=""
                if command -v psql >/dev/null 2>&1; then
                  PG_VER=$(psql --version 2>/dev/null | head -n1 | grep -oE "[0-9]+(\\.[0-9]+)*" | head -n1)
                elif command -v postgres >/dev/null 2>&1; then
                  PG_VER=$(postgres --version 2>/dev/null | head -n1 | grep -oE "[0-9]+(\\.[0-9]+)*" | head -n1)
                fi
                PG_MAJOR=$(echo "$PG_VER" | cut -d. -f1)
                PG_DIR=""
                for d in "/var/log/postgresql" "/var/lib/pgsql/${PG_MAJOR}/data/log" "/var/lib/pgsql/data/log" "/var/log/pgsql"; do
                  if [ -n "$d" ] && [ -d "$d" ]; then PG_DIR="$d"; break; fi
                done
                PG_FILES=""
                if [ -n "$PG_DIR" ]; then
                  PG_FILES=$(ls -1 "$PG_DIR" 2>/dev/null | head -n 10 | tr "\\n" "," | sed "s/,$//")
                fi
                PG_INST="0"; if [ -n "$PG_VER" ] || [ -n "$PG_DIR" ]; then PG_INST="1"; fi
                echo "POSTGRESQL|${PG_INST}|${PG_VER}|${PG_DIR}|${PG_FILES}"

                # httpd / Apache
                HTTPD_VER=""
                for bin in httpd apache2 apachectl; do
                  if command -v "$bin" >/dev/null 2>&1; then
                    HTTPD_VER=$("$bin" -v 2>/dev/null | head -n1 | grep -oE "[0-9]+\\.[0-9]+(\\.[0-9]+)*" | head -n1)
                    break
                  fi
                done
                HTTPD_DIR=""
                for d in "/var/log/httpd" "/var/log/apache2" "/usr/local/apache2/logs"; do
                  if [ -d "$d" ]; then HTTPD_DIR="$d"; break; fi
                done
                HTTPD_FILES=""
                if [ -n "$HTTPD_DIR" ]; then
                  HTTPD_FILES=$(ls -1 "$HTTPD_DIR" 2>/dev/null | head -n 10 | tr "\\n" "," | sed "s/,$//")
                fi
                HTTPD_INST="0"; if [ -n "$HTTPD_VER" ] || [ -n "$HTTPD_DIR" ]; then HTTPD_INST="1"; fi
                echo "HTTPD|${HTTPD_INST}|${HTTPD_VER}|${HTTPD_DIR}|${HTTPD_FILES}"

                # PHP / PHP-FPM
                PHP_VER=""
                if command -v php >/dev/null 2>&1; then
                  PHP_VER=$(php -v 2>/dev/null | head -n1 | grep -oE "[0-9]+\\.[0-9]+(\\.[0-9]+)*" | head -n1)
                elif command -v php-fpm >/dev/null 2>&1; then
                  PHP_VER=$(php-fpm -v 2>/dev/null | head -n1 | grep -oE "[0-9]+\\.[0-9]+(\\.[0-9]+)*" | head -n1)
                fi
                PHP_MM=$(echo "$PHP_VER" | cut -d. -f1,2)
                PHP_DIR=""
                PHP_FILES=""
                if command -v php >/dev/null 2>&1; then
                  PHP_INI_LOG=$(php -r "echo ini_get(\\"error_log\\");" 2>/dev/null)
                  if [ -n "$PHP_INI_LOG" ] && [ "$PHP_INI_LOG" != "syslog" ] && [ -f "$PHP_INI_LOG" ]; then
                    PHP_DIR=$(dirname "$PHP_INI_LOG")
                    PHP_FILES=$(basename "$PHP_INI_LOG")
                  fi
                fi
                if [ -z "$PHP_DIR" ]; then
                  for d in "/var/log/php-fpm" "/var/log/php" "/var/log/php${PHP_MM}"; do
                    if [ -n "$d" ] && [ -d "$d" ]; then
                      PHP_DIR="$d"
                      PHP_FILES=$(ls -1 "$d" 2>/dev/null | head -n 10 | tr "\\n" "," | sed "s/,$//")
                      break
                    fi
                  done
                fi
                if [ -z "$PHP_DIR" ]; then
                  for f in "/var/log/php${PHP_MM}-fpm.log" "/var/log/php-fpm.log" "/var/log/php_errors.log"; do
                    if [ -f "$f" ]; then
                      PHP_DIR="/var/log"
                      PHP_FILES=$(basename "$f")
                      break
                    fi
                  done
                fi
                PHP_INST="0"; if [ -n "$PHP_VER" ] || [ -n "$PHP_DIR" ]; then PHP_INST="1"; fi
                echo "PHP|${PHP_INST}|${PHP_VER}|${PHP_DIR}|${PHP_FILES}"
                '
                """;
    }

    /**
     * Parses structured output lines from {@link #buildScanScript()}.
     */
    public static List<DetectedService> parseScanOutput(String output) {
        List<DetectedService> results = new ArrayList<>();
        if (output == null || output.isBlank()) {
            return results;
        }
        for (String line : output.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || !trimmed.contains("|")) {
                continue;
            }
            String[] parts = trimmed.split("\\|", -1);
            if (parts.length < 5) {
                continue;
            }
            ServiceType type = parseType(parts[0]);
            if (type == null) {
                continue;
            }
            boolean installed = "1".equals(parts[1].trim());
            String version = parts[2].trim();
            String logDir = parts[3].trim();
            List<String> files = parts[4].isBlank()
                    ? List.of()
                    : Arrays.stream(parts[4].split(","))
                            .map(String::trim)
                            .filter(s -> !s.isEmpty())
                            .toList();
            results.add(new DetectedService(type, installed, version, logDir, files));
        }
        return results;
    }

    private static ServiceType parseType(String token) {
        return switch (token.trim()) {
            case "POSTGRESQL" -> ServiceType.POSTGRESQL;
            case "HTTPD" -> ServiceType.HTTPD;
            case "PHP" -> ServiceType.PHP;
            default -> null;
        };
    }
}
