package com.logsreader.service;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/**
 * Provides the running application version and GitHub repository slug from filtered resources.
 */
public final class AppVersion {
    private static final String VERSION;
    private static final String REPO;

    static {
        Properties props = new Properties();
        try (InputStream in = AppVersion.class.getResourceAsStream("/app.properties")) {
            if (in != null) {
                props.load(in);
            }
        } catch (IOException ignored) {
        }
        String v = props.getProperty("app.version", "1.2.0").trim();
        VERSION = v.startsWith("${") ? "1.2.0" : v;
        REPO = props.getProperty("app.repo", "Ygtopher/LogsReader").trim();
    }

    private AppVersion() {
    }

    public static String getCurrentVersion() {
        return VERSION;
    }

    public static String getRepo() {
        return REPO;
    }
}
