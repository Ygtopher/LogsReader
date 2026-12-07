package com.logsreader.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpdateServiceTest {

    @Test
    void comparesSemanticVersionsCorrectly() {
        assertTrue(UpdateService.isNewerVersion("1.2.0", "1.1.0"));
        assertTrue(UpdateService.isNewerVersion("v1.2.1", "1.2.0"));
        assertTrue(UpdateService.isNewerVersion("2.0.0", "1.9.9"));

        assertFalse(UpdateService.isNewerVersion("1.2.0", "1.2.0"));
        assertFalse(UpdateService.isNewerVersion("1.1.0", "1.2.0"));
        assertFalse(UpdateService.isNewerVersion("1.0.9", "1.1.0"));
    }

    @Test
    void parsesGitHubReleaseJsonWithAssets() {
        String json = """
                {
                  "tag_name": "v1.2.0",
                  "body": "Added silent auto-updater",
                  "html_url": "https://github.com/Ygtopher/LogsReader/releases/tag/v1.2.0",
                  "assets": [
                    {
                      "name": "LinuxLogsReader-1.2.0-app.zip",
                      "browser_download_url": "https://example.com/LinuxLogsReader-1.2.0-app.zip"
                    },
                    {
                      "name": "LinuxLogsReader-1.2.0-win-x64.zip",
                      "browser_download_url": "https://example.com/LinuxLogsReader-1.2.0-win-x64.zip"
                    },
                    {
                      "name": "LinuxLogsReader-Setup-1.2.0.exe",
                      "browser_download_url": "https://example.com/LinuxLogsReader-Setup-1.2.0.exe"
                    }
                  ]
                }
                """;

        UpdateService.ReleaseInfo info = UpdateService.parseReleaseJson(json);
        assertNotNull(info);
        assertEquals("1.2.0", info.version());
        assertEquals("Added silent auto-updater", info.releaseNotes());
        assertEquals("https://example.com/LinuxLogsReader-1.2.0-app.zip", info.appZipUrl());
        assertEquals("https://example.com/LinuxLogsReader-Setup-1.2.0.exe", info.setupExeUrl());
        assertEquals("https://example.com/LinuxLogsReader-1.2.0-win-x64.zip", info.portableZipUrl());
        assertTrue(info.hasDownloadableAsset());
    }
}
