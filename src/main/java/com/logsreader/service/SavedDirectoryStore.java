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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Persists global custom directory shortcuts to {@code ~/.logs-reader/saved-directories.json}
 * so they appear on every server connection.
 */
public class SavedDirectoryStore {
    private static final Type DIR_LIST_TYPE = new TypeToken<List<ServerProfile.SavedDirectory>>() {}.getType();

    private final Path storagePath;
    private final Gson gson;

    public SavedDirectoryStore() {
        this(Paths.get(System.getProperty("user.home"), ".logs-reader", "saved-directories.json"));
    }

    public SavedDirectoryStore(Path storagePath) {
        this.storagePath = storagePath;
        this.gson = new GsonBuilder().setPrettyPrinting().create();
    }

    public List<ServerProfile.SavedDirectory> load() throws IOException {
        if (!Files.exists(storagePath)) {
            return new ArrayList<>();
        }
        String json = Files.readString(storagePath, StandardCharsets.UTF_8);
        if (json.isBlank()) {
            return new ArrayList<>();
        }
        List<ServerProfile.SavedDirectory> loaded = gson.fromJson(json, DIR_LIST_TYPE);
        return loaded != null ? deduplicate(loaded) : new ArrayList<>();
    }

    public void save(List<ServerProfile.SavedDirectory> dirs) throws IOException {
        Path parent = storagePath.getParent();
        if (parent != null && !Files.exists(parent)) {
            Files.createDirectories(parent);
        }
        Files.writeString(storagePath, gson.toJson(deduplicate(dirs)), StandardCharsets.UTF_8);
    }

    /**
     * Merges legacy per-profile saved directories into {@code globalDirs} without duplicating paths.
     * Returns {@code true} if any new entries were added.
     */
    public static boolean mergeMissingFromProfiles(
            List<ServerProfile.SavedDirectory> globalDirs,
            List<ServerProfile> profiles
    ) {
        if (profiles == null || profiles.isEmpty()) {
            return false;
        }
        Map<String, ServerProfile.SavedDirectory> byPath = new LinkedHashMap<>();
        for (ServerProfile.SavedDirectory d : globalDirs) {
            if (d != null && !d.getPath().isBlank()) {
                byPath.putIfAbsent(d.getPath(), d);
            }
        }
        boolean changed = false;
        for (ServerProfile p : profiles) {
            if (p == null) {
                continue;
            }
            for (ServerProfile.SavedDirectory d : p.getSavedDirectories()) {
                if (d != null && !d.getPath().isBlank() && !byPath.containsKey(d.getPath())) {
                    ServerProfile.SavedDirectory copy = new ServerProfile.SavedDirectory(d.getLabel(), d.getPath());
                    byPath.put(copy.getPath(), copy);
                    changed = true;
                }
            }
        }
        if (changed) {
            globalDirs.clear();
            globalDirs.addAll(byPath.values());
        }
        return changed;
    }

    private static List<ServerProfile.SavedDirectory> deduplicate(List<ServerProfile.SavedDirectory> input) {
        Map<String, ServerProfile.SavedDirectory> byPath = new LinkedHashMap<>();
        if (input != null) {
            for (ServerProfile.SavedDirectory d : input) {
                if (d != null && !d.getPath().isBlank()) {
                    byPath.put(d.getPath(), new ServerProfile.SavedDirectory(d.getLabel(), d.getPath()));
                }
            }
        }
        return new ArrayList<>(byPath.values());
    }
}
