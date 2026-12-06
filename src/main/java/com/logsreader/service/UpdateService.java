package com.logsreader.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Optional;

/**
 * Checks GitHub Releases for newer versions and performs silent in-place Windows updates.
 */
public class UpdateService {
    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    private final HttpClient httpClient;
    private final String repoSlug;

    public UpdateService() {
        this(AppVersion.getRepo());
    }

    public UpdateService(String repoSlug) {
        this.repoSlug = repoSlug;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public record ReleaseInfo(
            String version,
            String releaseNotes,
            String htmlUrl,
            String setupExeUrl,
            String portableZipUrl
    ) {
        public boolean hasDownloadableAsset() {
            return (setupExeUrl != null && !setupExeUrl.isBlank())
                    || (portableZipUrl != null && !portableZipUrl.isBlank());
        }
    }

    /**
     * Queries GitHub Releases API and returns a {@link ReleaseInfo} if a newer version is available.
     */
    public Optional<ReleaseInfo> checkForUpdate(String currentVersion) throws IOException, InterruptedException {
        URI uri = URI.create("https://api.github.com/repos/" + repoSlug + "/releases/latest");
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(TIMEOUT)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "LinuxLogsReader/" + currentVersion)
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() == 404) {
            return Optional.empty();
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("GitHub API returned HTTP " + response.statusCode());
        }

        ReleaseInfo info = parseReleaseJson(response.body());
        if (info == null || !isNewerVersion(info.version(), currentVersion)) {
            return Optional.empty();
        }
        return Optional.of(info);
    }

    /**
     * Parses a GitHub release JSON payload into {@link ReleaseInfo}.
     */
    public static ReleaseInfo parseReleaseJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        String tagName = root.has("tag_name") && !root.get("tag_name").isJsonNull()
                ? root.get("tag_name").getAsString()
                : "";
        String version = normalizeVersion(tagName);
        if (version.isEmpty()) {
            return null;
        }
        String body = root.has("body") && !root.get("body").isJsonNull()
                ? root.get("body").getAsString()
                : "";
        String htmlUrl = root.has("html_url") && !root.get("html_url").isJsonNull()
                ? root.get("html_url").getAsString()
                : "";

        String setupUrl = null;
        String zipUrl = null;
        if (root.has("assets") && root.get("assets").isJsonArray()) {
            JsonArray assets = root.getAsJsonArray("assets");
            for (JsonElement el : assets) {
                JsonObject asset = el.getAsJsonObject();
                String name = asset.has("name") ? asset.get("name").getAsString() : "";
                String downloadUrl = asset.has("browser_download_url") ? asset.get("browser_download_url").getAsString() : "";
                if (name.endsWith(".exe") && name.contains("Setup")) {
                    setupUrl = downloadUrl;
                } else if (name.endsWith(".zip") && name.contains("win")) {
                    zipUrl = downloadUrl;
                }
            }
        }
        return new ReleaseInfo(version, body, htmlUrl, setupUrl, zipUrl);
    }

    /**
     * Returns true if {@code candidate} is strictly newer than {@code current}.
     */
    public static boolean isNewerVersion(String candidate, String current) {
        int[] a = parseSemver(candidate);
        int[] b = parseSemver(current);
        for (int i = 0; i < 3; i++) {
            if (a[i] != b[i]) {
                return a[i] > b[i];
            }
        }
        return false;
    }

    private static int[] parseSemver(String raw) {
        String clean = normalizeVersion(raw);
        String[] parts = clean.split("\\.");
        int[] nums = new int[3];
        for (int i = 0; i < Math.min(3, parts.length); i++) {
            String digits = parts[i].replaceAll("[^0-9].*$", "");
            nums[i] = digits.isEmpty() ? 0 : Integer.parseInt(digits);
        }
        return nums;
    }

    public static String normalizeVersion(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        return (trimmed.startsWith("v") || trimmed.startsWith("V")) ? trimmed.substring(1) : trimmed;
    }

    /**
     * Downloads the update installer (or portable ZIP) and spawns a detached updater script
     * that silently updates the app and relaunches it.
     */
    public void downloadAndApplyUpdate(ReleaseInfo release, Runnable onBeforeExit) throws IOException, InterruptedException {
        Path updateDir = Files.createTempDirectory("linux-logs-reader-update-");
        String currentExe = ProcessHandle.current().info().command().orElse("");
        boolean isPackagedExe = currentExe.toLowerCase().endsWith("linuxlogsreader.exe");

        if (release.setupExeUrl() != null && !release.setupExeUrl().isBlank()) {
            Path installerPath = updateDir.resolve("LinuxLogsReader-Setup-" + release.version() + ".exe");
            downloadFile(release.setupExeUrl(), installerPath);

            String relaunchExe = isPackagedExe
                    ? currentExe
                    : "%LOCALAPPDATA%\\Programs\\Linux Logs Reader\\LinuxLogsReader.exe";

            String vbs = "WScript.Sleep 2000\r\n"
                    + "Set shell = CreateObject(\"WScript.Shell\")\r\n"
                    + "shell.Run \"\"\"" + installerPath.toAbsolutePath() + "\"\" /VERYSILENT /SUPPRESSMSGBOXES /NORESTART /CLOSEAPPLICATIONS /FORCECLOSEAPPLICATIONS\", 0, True\r\n"
                    + "shell.Run \"\"\"" + relaunchExe + "\"\"\", 1, False\r\n";

            Path vbsFile = updateDir.resolve("apply-update.vbs");
            Files.writeString(vbsFile, vbs, StandardCharsets.UTF_8);
            new ProcessBuilder("wscript.exe", "//B", "//Nologo", vbsFile.toAbsolutePath().toString()).start();
            onBeforeExit.run();
            return;
        }

        if (release.portableZipUrl() != null && !release.portableZipUrl().isBlank() && isPackagedExe) {
            Path zipPath = updateDir.resolve("LinuxLogsReader-" + release.version() + ".zip");
            downloadFile(release.portableZipUrl(), zipPath);

            Path appDir = Path.of(currentExe).getParent();
            Path extractDir = updateDir.resolve("extracted");
            String psCommand = "Expand-Archive -Path '" + zipPath.toAbsolutePath()
                    + "' -DestinationPath '" + extractDir.toAbsolutePath() + "' -Force; "
                    + "Copy-Item -Path '" + extractDir.toAbsolutePath() + "\\LinuxLogsReader\\*' -Destination '"
                    + appDir.toAbsolutePath() + "' -Recurse -Force";

            String vbs = "WScript.Sleep 2000\r\n"
                    + "Set shell = CreateObject(\"WScript.Shell\")\r\n"
                    + "shell.Run \"powershell.exe -NoProfile -WindowStyle Hidden -Command \"\"" + psCommand + "\"\"\", 0, True\r\n"
                    + "shell.Run \"\"\"" + currentExe + "\"\"\", 1, False\r\n";

            Path vbsFile = updateDir.resolve("apply-update.vbs");
            Files.writeString(vbsFile, vbs, StandardCharsets.UTF_8);
            new ProcessBuilder("wscript.exe", "//B", "//Nologo", vbsFile.toAbsolutePath().toString()).start();
            onBeforeExit.run();
            return;
        }

        throw new IOException("No compatible Windows update asset found in release v" + release.version());
    }

    private void downloadFile(String url, Path target) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMinutes(3))
                .header("User-Agent", "LinuxLogsReader/" + AppVersion.getCurrentVersion())
                .GET()
                .build();
        HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("Failed to download update (HTTP " + response.statusCode() + ")");
        }
        try (InputStream in = response.body()) {
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
