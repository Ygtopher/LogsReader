package com.logsreader.service;

import com.logsreader.model.AuthType;
import com.logsreader.model.ServerProfile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProfileStoreTest {

    @TempDir
    Path tempDir;

    @Test
    void savesAndLoadsProfilesAndStripsUnrememberedSecrets() throws IOException {
        Path file = tempDir.resolve("profiles.json");
        ProfileStore store = new ProfileStore(file);

        ServerProfile p1 = new ServerProfile("Prod", "10.0.0.1", 22, "ubuntu", AuthType.PASSWORD);
        p1.setPassword("secret-pass");
        p1.setRememberCredentials(false);

        ServerProfile p2 = new ServerProfile("Staging", "10.0.0.2", 2222, "deploy", AuthType.SSH_KEY);
        p2.setPrivateKeyPath("/home/user/.ssh/id_ed25519");
        p2.setPassphrase("key-pass");
        p2.setRememberCredentials(true);

        store.save(List.of(p1, p2));
        List<ServerProfile> loaded = store.load();

        assertEquals(2, loaded.size());
        assertEquals("", loaded.get(0).getPassword());
        assertEquals("key-pass", loaded.get(1).getPassphrase());
        assertEquals(2222, loaded.get(1).getPort());
    }

    @Test
    void returnsEmptyListWhenFileDoesNotExist() throws IOException {
        ProfileStore store = new ProfileStore(tempDir.resolve("missing.json"));
        assertTrue(store.load().isEmpty());
    }

    @Test
    void shellQuotesSingleQuotesSafely() {
        assertEquals("'/var/log/app'\"'\"'s.log'", SshService.shellQuote("/var/log/app's.log"));
    }

    @Test
    void buildsTailCommandsForSudoAndGzArchives() {
        assertEquals("tail -n 500 -F -- '/var/log/syslog'",
                SshService.buildTailCommand("/var/log/syslog", 500, false));
        assertEquals("sudo -n tail -n 100 -F -- '/var/log/httpd/error_log'",
                SshService.buildTailCommand("/var/log/httpd/error_log", 100, true));
        assertEquals("gzip -dc -- '/var/log/syslog.2.gz'",
                SshService.buildTailCommand("/var/log/syslog.2.gz", 500, false));
        assertEquals("sudo -n gzip -dc -- '/var/log/httpd/error_log.1.gz'",
                SshService.buildTailCommand("/var/log/httpd/error_log.1.gz", 500, true));
        assertEquals("tail -n +1 -F -- '/var/log/syslog'",
                SshService.buildTailCommand("/var/log/syslog", -1, false));
    }

    @Test
    void parsesSudoLsOutputIntoRemoteFileItems() {
        String lsOutput = """
                total 24
                drwx------ 2 root root 4096 1733500000 archive
                -rw-r--r-- 1 root root 12345 1733500100 error_log
                -rw-r--r-- 1 root root 6789 1733500200 access_log
                """;
        var items = SshService.parseLsOutput(lsOutput, "/var/log/httpd");
        assertEquals(3, items.size());
        assertTrue(items.get(0).directory());
        assertEquals("archive", items.get(0).name());
        assertEquals("/var/log/httpd/archive", items.get(0).fullPath());
        assertEquals("access_log", items.get(1).name());
        assertEquals(6789, items.get(1).sizeBytes());
    }

    @Test
    void savesAndLoadsCustomDirectoryShortcuts() throws IOException {
        Path file = tempDir.resolve("profiles-dirs.json");
        ProfileStore store = new ProfileStore(file);

        ServerProfile profile = new ServerProfile("App", "10.0.0.5", 22, "root", AuthType.PASSWORD);
        ServerProfile.SavedDirectory autoNamed = new ServerProfile.SavedDirectory("", "/usr/share/adbanking/web/");
        ServerProfile.SavedDirectory customNamed = new ServerProfile.SavedDirectory("ADBanking Logs", "/var/log/adbanking/");
        profile.setSavedDirectories(List.of(autoNamed, customNamed));

        store.save(List.of(profile));
        List<ServerProfile> loaded = store.load();

        assertEquals(1, loaded.size());
        List<ServerProfile.SavedDirectory> dirs = loaded.get(0).getSavedDirectories();
        assertEquals(2, dirs.size());
        assertEquals("/usr/share/adbanking/web", dirs.get(0).getPath());
        assertEquals("web", dirs.get(0).displayLabel());
        assertEquals("ADBanking Logs", dirs.get(1).displayLabel());
    }

    @Test
    void savesLoadsAndMergesGlobalSavedDirectories() throws IOException {
        Path file = tempDir.resolve("saved-directories.json");
        SavedDirectoryStore store = new SavedDirectoryStore(file);

        List<ServerProfile.SavedDirectory> global = new java.util.ArrayList<>();
        global.add(new ServerProfile.SavedDirectory("Web", "/usr/share/adbanking/web/"));

        ServerProfile p1 = new ServerProfile("191", "192.168.0.191", 22, "root", AuthType.PASSWORD);
        p1.setSavedDirectories(List.of(
                new ServerProfile.SavedDirectory("", "/usr/share/adbanking/web"),
                new ServerProfile.SavedDirectory("Scripts", "/root/scripts/")
        ));

        assertTrue(SavedDirectoryStore.mergeMissingFromProfiles(global, List.of(p1)));
        store.save(global);

        List<ServerProfile.SavedDirectory> reloaded = store.load();
        assertEquals(2, reloaded.size());
        assertEquals("/usr/share/adbanking/web", reloaded.get(0).getPath());
        assertEquals("/root/scripts", reloaded.get(1).getPath());
    }
}
