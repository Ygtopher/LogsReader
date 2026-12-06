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
}
