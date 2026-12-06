package com.logsreader.model;

/**
 * Supported Linux server services whose versions and log directories can be scanned automatically.
 */
public enum ServiceType {
    POSTGRESQL("PostgreSQL"),
    HTTPD("httpd / Apache"),
    PHP("PHP / PHP-FPM"),
    NGINX("Nginx"),
    MYSQL("MySQL / MariaDB"),
    REDIS("Redis"),
    DOCKER("Docker");

    private final String displayName;

    ServiceType(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
