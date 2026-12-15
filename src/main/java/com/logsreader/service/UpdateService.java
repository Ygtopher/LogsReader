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
     * Queries GitHub Releases API and returns a {@link ReleaseInfo} if a newer version with downloadable assets is available.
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
        if (response.statusCode() == 403) {
            throw new IOException("GitHub API rate limit reached (HTTP 403). Please try again in a few minutes.");
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("GitHub API returned HTTP " + response.statusCode());
        }

        ReleaseInfo info = parseReleaseJson(response.body());
        if (info == null || !isNewerVersion(info.version(), currentVersion) || !info.hasDownloadableAsset()) {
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
     * + PowerShell without opening a CMD window, then relaunches the app.
     */
    public void downloadAndApplyUpdate(
            ReleaseInfo release,
            BiConsumer<Long, Long> onProgress,
            Runnable onBeforeExit
    ) throws IOException, InterruptedException {
        Path updateDir = Files.createTempDirectory("linux-logs-reader-update-");
        long currentPid = ProcessHandle.current().pid();
        String currentExe = ProcessHandle.current().info().command().orElse("");
        boolean isPackagedExe = currentExe.toLowerCase().endsWith("linuxlogsreader.exe");

        // 1. Fastest path (~8 MB): update only the app/ folder when running from an installed jpackage exe
        if (isPackagedExe && release.appZipUrl() != null && !release.appZipUrl().isBlank()) {
            Path appZipPath = updateDir.resolve("LinuxLogsReader-" + release.version() + "-app.zip");
            downloadFile(release.appZipUrl(), appZipPath, onProgress);

            Path appRoot = Path.of(currentExe).getParent();
            String psScript = "$ErrorActionPreference = 'Stop'\r\n"
                    + "Wait-Process -Id " + currentPid + " -Timeout 15 -ErrorAction SilentlyContinue\r\n"
                    + "Start-Sleep -Milliseconds 300\r\n"
                    + "Remove-Item -Path '" + escapePs(appRoot.resolve("app").toString()) + "\\linux-logs-reader-*.jar' -Force -ErrorAction SilentlyContinue\r\n"
                    + "Expand-Archive -Path '" + escapePs(appZipPath.toAbsolutePath().toString()) + "' -DestinationPath '" + escapePs(appRoot.toAbsolutePath().toString()) + "' -Force\r\n"
                    + "Start-Process -FilePath '" + escapePs(currentExe) + "'\r\n";

            launchHiddenPsUpdate(updateDir, psScript);
            onBeforeExit.run();
            return;
        }

        // 2. Fallback: full Inno Setup silent installer
        if (release.setupExeUrl() != null && !release.setupExeUrl().isBlank()) {
            Path installerPath = updateDir.resolve("LinuxLogsReader-Setup-" + release.version() + ".exe");
            downloadFile(release.setupExeUrl(), installerPath, onProgress);

            String relaunchExpr = isPackagedExe
                    ? "'" + escapePs(currentExe) + "'"
                    : "\"$env:LOCALAPPDATA\\Programs\\Linux Logs Reader\\LinuxLogsReader.exe\"";

            String psScript = "$ErrorActionPreference = 'Stop'\r\n"
                    + "Wait-Process -Id " + currentPid + " -Timeout 15 -ErrorAction SilentlyContinue\r\n"
                    + "Start-Sleep -Milliseconds 300\r\n"
                    + "Start-Process -FilePath '" + escapePs(installerPath.toAbsolutePath().toString()) + "' -ArgumentList '/VERYSILENT','/SUPPRESSMSGBOXES','/NORESTART','/CLOSEAPPLICATIONS','/FORCECLOSEAPPLICATIONS' -Wait\r\n"
                    + "$exe = " + relaunchExpr + "\r\n"
                    + "if (Test-Path $exe) { Start-Process -FilePath $exe }\r\n";

            launchHiddenPsUpdate(updateDir, psScript);
            onBeforeExit.run();
            return;
        }

        // 3. Fallback: full portable ZIP
        if (release.portableZipUrl() != null && !release.portableZipUrl().isBlank() && isPackagedExe) {
            Path zipPath = updateDir.resolve("LinuxLogsReader-" + release.version() + ".zip");
            downloadFile(release.portableZipUrl(), zipPath, onProgress);

            Path appRoot = Path.of(currentExe).getParent();
            Path extractDir = updateDir.resolve("extracted");
            String psScript = "$ErrorActionPreference = 'Stop'\r\n"
                    + "Wait-Process -Id " + currentPid + " -Timeout 15 -ErrorAction SilentlyContinue\r\n"
                    + "Start-Sleep -Milliseconds 300\r\n"
                    + "Expand-Archive -Path '" + escapePs(zipPath.toAbsolutePath().toString()) + "' -DestinationPath '" + escapePs(extractDir.toAbsolutePath().toString()) + "' -Force\r\n"
                    + "Copy-Item -Path '" + escapePs(extractDir.toAbsolutePath().toString()) + "\\LinuxLogsReader\\*' -Destination '" + escapePs(appRoot.toAbsolutePath().toString()) + "' -Recurse -Force\r\n"
                    + "Start-Process -FilePath '" + escapePs(currentExe) + "'\r\n";

            launchHiddenPsUpdate(updateDir, psScript);
            onBeforeExit.run();
            return;
        }

        throw new IOException("No compatible Windows update asset found in release v" + release.version());
    }

    private static String escapePs(String value) {
        return value.replace("'", "''");
    }

    private static void launchHiddenPsUpdate(Path updateDir, String psScript) throws IOException {
        Path psFile = updateDir.resolve("apply-update.ps1");
        Files.writeString(psFile, psScript, StandardCharsets.UTF_8);

        String vbs = "Set shell = CreateObject(\"WScript.Shell\")\r\n"
                + "shell.Run \"powershell.exe -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File \"\""
                + psFile.toAbsolutePath() + "\"\"\", 0, False\r\n";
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
