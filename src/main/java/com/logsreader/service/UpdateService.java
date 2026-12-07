package com.logsreader.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.function.BiConsumer;

/**
 * Checks GitHub Releases for newer versions and performs fast, silent in-place Windows updates.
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
            String appZipUrl,
            String setupExeUrl,
            String portableZipUrl
    ) {
        public boolean hasDownloadableAsset() {
            return isNonBlank(appZipUrl) || isNonBlank(setupExeUrl) || isNonBlank(portableZipUrl);
        }

        private static boolean isNonBlank(String value) {
            return value != null && !value.isBlank();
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

        String appZipUrl = null;
        String setupUrl = null;
        String zipUrl = null;
        if (root.has("assets") && root.get("assets").isJsonArray()) {
            JsonArray assets = root.getAsJsonArray("assets");
            for (JsonElement el : assets) {
                JsonObject asset = el.getAsJsonObject();
                String name = asset.has("name") ? asset.get("name").getAsString() : "";
                String downloadUrl = asset.has("browser_download_url") ? asset.get("browser_download_url").getAsString() : "";
                if (name.endsWith("-app.zip")) {
                    appZipUrl = downloadUrl;
                } else if (name.endsWith(".exe") && name.contains("Setup")) {
                    setupUrl = downloadUrl;
                } else if (name.endsWith(".zip") && name.contains("win")) {
                    zipUrl = downloadUrl;
                }
            }
        }
        return new ReleaseInfo(version, body, htmlUrl, appZipUrl, setupUrl, zipUrl);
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
     * Downloads the smallest compatible update asset and applies it silently via {@code wscript.exe}
     * without opening a CMD window, then relaunches the app.
     */
    public void downloadAndApplyUpdate(
            ReleaseInfo release,
            BiConsumer<Long, Long> onProgress,
            Runnable onBeforeExit
    ) throws IOException, InterruptedException {
        Path updateDir = Files.createTempDirectory("linux-logs-reader-update-");
        String currentExe = ProcessHandle.current().info().command().orElse("");
        boolean isPackagedExe = currentExe.toLowerCase().endsWith("linuxlogsreader.exe");

        // 1. Fastest path (~8 MB): update only the app/ folder when running from an installed jpackage exe
        if (isPackagedExe && release.appZipUrl() != null && !release.appZipUrl().isBlank()) {
            Path appZipPath = updateDir.resolve("LinuxLogsReader-" + release.version() + "-app.zip");
            downloadFile(release.appZipUrl(), appZipPath, onProgress);

            Path appDir = Path.of(currentExe).getParent();
            String psCommand = "Expand-Archive -Path '" + appZipPath.toAbsolutePath()
                    + "' -DestinationPath '" + appDir.toAbsolutePath() + "' -Force";

            String vbs = waitForProcessExitVbs("LinuxLogsReader.exe")
                    + "Set shell = CreateObject(\"WScript.Shell\")\r\n"
                    + "shell.Run \"powershell.exe -NoProfile -WindowStyle Hidden -Command \"\"" + psCommand + "\"\"\", 0, True\r\n"
                    + "shell.Run \"\"\"" + currentExe + "\"\"\", 1, False\r\n";

            launchHiddenVbs(updateDir, vbs);
            onBeforeExit.run();
            return;
        }

        // 2. Fallback: full Inno Setup silent installer
        if (release.setupExeUrl() != null && !release.setupExeUrl().isBlank()) {
            Path installerPath = updateDir.resolve("LinuxLogsReader-Setup-" + release.version() + ".exe");
            downloadFile(release.setupExeUrl(), installerPath, onProgress);

            String relaunchExe = isPackagedExe
                    ? currentExe
                    : "%LOCALAPPDATA%\\Programs\\Linux Logs Reader\\LinuxLogsReader.exe";

            String vbs = waitForProcessExitVbs("LinuxLogsReader.exe")
                    + "Set shell = CreateObject(\"WScript.Shell\")\r\n"
                    + "shell.Run \"\"\"" + installerPath.toAbsolutePath() + "\"\" /VERYSILENT /SUPPRESSMSGBOXES /NORESTART /CLOSEAPPLICATIONS /FORCECLOSEAPPLICATIONS\", 0, True\r\n"
                    + "shell.Run \"\"\"" + relaunchExe + "\"\"\", 1, False\r\n";

            launchHiddenVbs(updateDir, vbs);
            onBeforeExit.run();
            return;
        }

        // 3. Fallback: full portable ZIP
        if (release.portableZipUrl() != null && !release.portableZipUrl().isBlank() && isPackagedExe) {
            Path zipPath = updateDir.resolve("LinuxLogsReader-" + release.version() + ".zip");
            downloadFile(release.portableZipUrl(), zipPath, onProgress);

            Path appDir = Path.of(currentExe).getParent();
            Path extractDir = updateDir.resolve("extracted");
            String psCommand = "Expand-Archive -Path '" + zipPath.toAbsolutePath()
                    + "' -DestinationPath '" + extractDir.toAbsolutePath() + "' -Force; "
                    + "Copy-Item -Path '" + extractDir.toAbsolutePath() + "\\LinuxLogsReader\\*' -Destination '"
                    + appDir.toAbsolutePath() + "' -Recurse -Force";

            String vbs = waitForProcessExitVbs("LinuxLogsReader.exe")
                    + "Set shell = CreateObject(\"WScript.Shell\")\r\n"
                    + "shell.Run \"powershell.exe -NoProfile -WindowStyle Hidden -Command \"\"" + psCommand + "\"\"\", 0, True\r\n"
                    + "shell.Run \"\"\"" + currentExe + "\"\"\", 1, False\r\n";

            launchHiddenVbs(updateDir, vbs);
            onBeforeExit.run();
            return;
        }

        throw new IOException("No compatible Windows update asset found in release v" + release.version());
    }

    private static String waitForProcessExitVbs(String processName) {
        return "Set wmi = GetObject(\"winmgmts://./root/cimv2\")\r\n"
                + "For i = 1 To 40\r\n"
                + "  Set procs = wmi.ExecQuery(\"SELECT ProcessId FROM Win32_Process WHERE Name = '" + processName + "'\")\r\n"
                + "  If procs.Count = 0 Then Exit For\r\n"
                + "  WScript.Sleep 250\r\n"
                + "Next\r\n";
    }

    private static void launchHiddenVbs(Path updateDir, String vbs) throws IOException {
        Path vbsFile = updateDir.resolve("apply-update.vbs");
        Files.writeString(vbsFile, vbs, StandardCharsets.UTF_8);
        new ProcessBuilder("wscript.exe", "//B", "//Nologo", vbsFile.toAbsolutePath().toString()).start();
    }

    private void downloadFile(String url, Path target, BiConsumer<Long, Long> onProgress) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMinutes(3))
                .header("User-Agent", "LinuxLogsReader/" + AppVersion.getCurrentVersion())
                .GET()
                .build();
        HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("Failed to download update (HTTP " + response.statusCode() + ")");
        }
        long totalBytes = response.headers().firstValueAsLong("Content-Length").orElse(-1L);
        long downloaded = 0L;
        long lastNotify = 0L;
        byte[] buffer = new byte[16_384];
        try (InputStream in = response.body(); OutputStream out = Files.newOutputStream(target)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                downloaded += read;
                long now = System.currentTimeMillis();
                if (onProgress != null && (now - lastNotify >= 150 || (totalBytes > 0 && downloaded == totalBytes))) {
                    onProgress.accept(downloaded, totalBytes);
                    lastNotify = now;
                }
            }
        }
    }
}
