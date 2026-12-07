package com.logsreader.service;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.logsreader.model.ErrorEntry;
import com.logsreader.model.LogLine;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Central deduplicated error inbox persisted to disk ({@code ~/.logs-reader/error-history.json}).
 */
public class ErrorInboxService {
    private static final int MAX_ENTRIES = 500;
    private static final Type ENTRY_LIST_TYPE = new TypeToken<List<ErrorEntry>>() {}.getType();

    private static final Pattern TS_PREFIX = Pattern.compile(
            "^(\\[?\\d{4}[-/]\\d{2}[-/]\\d{2}[T ]\\d{2}:\\d{2}:\\d{2}(?:[.,]\\d+)?(?:Z|[+-]\\d{2}:?\\d{2})?\\]?\\s*)"
                    + "|^(\\[?[A-Za-z]{3}\\s+[A-Za-z]{3}\\s+\\d{1,2}\\s+\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?\\s+\\d{4}\\]?\\s*)"
                    + "|^([A-Za-z]{3}\\s+\\d{1,2}\\s+\\d{2}:\\d{2}:\\d{2}\\s*)"
    );
    private static final Pattern NUMBERS_AND_IDS = Pattern.compile("\\b\\d+\\b");

    private final Path storagePath;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private final ObservableList<ErrorEntry> entries = FXCollections.observableArrayList();

    public ErrorInboxService() {
        this(Paths.get(System.getProperty("user.home"), ".logs-reader", "error-history.json"));
    }

    public ErrorInboxService(Path storagePath) {
        this.storagePath = storagePath;
        loadFromDisk();
    }

    public ObservableList<ErrorEntry> getEntries() {
        return entries;
    }

    /**
     * Records an error line, deduplicating against existing entries with the same server, source, and fingerprint.
     */
    public synchronized ErrorEntry recordError(
            String connectionId,
            String serverLabel,
            String sourceKey,
            String sourceLabel,
            LogLine line
    ) {
        String fp = fingerprint(line.rawText());
        long now = System.currentTimeMillis();

        for (int i = 0; i < entries.size(); i++) {
            ErrorEntry existing = entries.get(i);
            if (existing.getServerLabel().equals(serverLabel)
                    && existing.getSourceKey().equals(sourceKey)
                    && existing.getFingerprint().equals(fp)) {
                existing.recordOccurrence(line.rawText(), line.lineNumber(), now, connectionId);
                // Move updated entry to top
                entries.remove(i);
                entries.add(0, existing);
                return existing;
            }
        }

        ErrorEntry created = new ErrorEntry(
                serverLabel,
                connectionId,
                sourceKey,
                sourceLabel,
                fp,
                line.rawText(),
                line.lineNumber(),
                now
        );
        entries.add(0, created);
        if (entries.size() > MAX_ENTRIES) {
            entries.remove(MAX_ENTRIES, entries.size());
        }
        return created;
    }

    /**
     * Normalizes a raw error line into a deduplication fingerprint by stripping leading timestamps and numeric IDs.
     */
    public static String fingerprint(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return "";
        }
        String stripped = TS_PREFIX.matcher(rawText.trim()).replaceFirst("");
        stripped = NUMBERS_AND_IDS.matcher(stripped).replaceAll("#");
        return stripped.trim();
    }

    public synchronized void clear() {
        entries.clear();
        saveToDisk();
    }

    public synchronized void saveToDisk() {
        try {
            Path parent = storagePath.getParent();
            if (parent != null && !Files.exists(parent)) {
                Files.createDirectories(parent);
            }
            Files.writeString(storagePath, gson.toJson(new ArrayList<>(entries)), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
        }
    }

    public synchronized void exportReport(Path destination) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("# Linux Logs Reader - Error Summary Report");
        lines.add("");
        for (ErrorEntry e : entries) {
            lines.add(String.format("- **[x%d]** `%s` | `%s` (line %d) | First: %s | Last: %s",
                    e.getCount(), e.getServerLabel(), e.getSourceLabel(), e.getLatestLineNumber(),
                    e.formattedFirstSeen(), e.formattedLastSeen()));
            lines.add("  `" + e.getSampleMessage() + "`");
        }
        Files.write(destination, lines, StandardCharsets.UTF_8);
    }

    private void loadFromDisk() {
        if (!Files.exists(storagePath)) {
            return;
        }
        try {
            String json = Files.readString(storagePath, StandardCharsets.UTF_8);
            if (json.isBlank()) {
                return;
            }
            List<ErrorEntry> loaded = gson.fromJson(json, ENTRY_LIST_TYPE);
            if (loaded != null) {
                entries.setAll(loaded);
            }
        } catch (Exception ignored) {
        }
    }
}
