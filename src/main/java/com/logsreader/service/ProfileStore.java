package com.logsreader.service;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.logsreader.model.ServerProfile;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * Persists and loads {@link ServerProfile} entries as JSON on disk.
 */
public class ProfileStore {
    private static final Type PROFILE_LIST_TYPE = new TypeToken<List<ServerProfile>>() {}.getType();

    private final Path storagePath;
    private final Gson gson;

    public ProfileStore() {
        this(Paths.get(System.getProperty("user.home"), ".logs-reader", "profiles.json"));
    }

    public ProfileStore(Path storagePath) {
        this.storagePath = storagePath;
        this.gson = new GsonBuilder().setPrettyPrinting().create();
    }

    public List<ServerProfile> load() throws IOException {
        if (!Files.exists(storagePath)) {
            return new ArrayList<>();
        }
        String json = Files.readString(storagePath, StandardCharsets.UTF_8);
        if (json.isBlank()) {
            return new ArrayList<>();
        }
        List<ServerProfile> loaded = gson.fromJson(json, PROFILE_LIST_TYPE);
        return loaded != null ? new ArrayList<>(loaded) : new ArrayList<>();
    }

    public void save(List<ServerProfile> profiles) throws IOException {
        Path parent = storagePath.getParent();
        if (parent != null && !Files.exists(parent)) {
            Files.createDirectories(parent);
        }
        List<ServerProfile> sanitized = profiles.stream()
                .map(ServerProfile::copyForStorage)
                .toList();
        Files.writeString(storagePath, gson.toJson(sanitized), StandardCharsets.UTF_8);
    }

    public Path getStoragePath() {
        return storagePath;
    }
}
