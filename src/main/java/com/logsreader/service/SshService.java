package com.logsreader.service;

import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.SftpATTRS;
import com.jcraft.jsch.SftpException;
import com.jcraft.jsch.UIKeyboardInteractive;
import com.jcraft.jsch.UserInfo;
import com.logsreader.model.AuthType;
import com.logsreader.model.RemoteFileItem;
import com.logsreader.model.ServerProfile;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.Vector;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.Locale;

/**
 * Manages SSH sessions, SFTP directory browsing/downloading, and live remote log tailing.
 */
public class SshService implements AutoCloseable {
    private static final int CONNECT_TIMEOUT_MS = 12_000;
    private static final long PARTIAL_LINE_IDLE_MS = 150L;

    private Session bastionSession;
    private Session session;
    private ServerProfile currentProfile;

    public synchronized void connect(ServerProfile profile) throws JSchException {
        connect(profile, null);
    }

    public synchronized void connect(ServerProfile profile, InteractivePromptHandler promptHandler) throws JSchException {
        disconnect();

        JSch jsch = new JSch();
        String targetHost = profile.getHost();
        int targetPort = profile.getPort();

        if (profile.isUseBastion() && !profile.getBastionHost().isBlank()) {
            bastionSession = openSession(
                    jsch,
                    profile.getBastionHost(),
                    profile.getBastionPort(),
                    profile.getBastionUsername(),
                    profile.getBastionAuthType(),
                    profile.getBastionPassword(),
                    profile.getBastionPrivateKeyPath(),
                    profile.getBastionPassphrase(),
                    promptHandler
            );
            int localPort = bastionSession.setPortForwardingL(0, targetHost, targetPort);
            targetHost = "127.0.0.1";
            targetPort = localPort;
        }

        Session newSession = openSession(
                jsch,
                targetHost,
                targetPort,
                profile.getUsername(),
                profile.getAuthType(),
                profile.getPassword(),
                profile.getPrivateKeyPath(),
                profile.getPassphrase(),
                promptHandler
        );

        this.session = newSession;
        this.currentProfile = profile;
    }

    private Session openSession(
            JSch jsch,
            String host,
            int port,
            String username,
            AuthType authType,
            String password,
            String privateKeyPath,
            String passphrase,
            InteractivePromptHandler promptHandler
    ) throws JSchException {
        if (authType == AuthType.SSH_KEY) {
            String keyPath = privateKeyPath == null ? "" : privateKeyPath.trim();
            if (keyPath.isEmpty()) {
                throw new JSchException("SSH private key path is required.");
            }
            if (passphrase != null && !passphrase.isEmpty()) {
                jsch.addIdentity(keyPath, passphrase);
            } else {
                jsch.addIdentity(keyPath);
            }
        }

        Session newSession = jsch.getSession(username, host, port);
        if (authType == AuthType.PASSWORD) {
            newSession.setPassword(password);
        }

        Properties config = new Properties();
        config.put("StrictHostKeyChecking", "no");
        config.put("server_host_key",
                "ssh-ed25519,ecdsa-sha2-nistp256,ecdsa-sha2-nistp384,ecdsa-sha2-nistp521,rsa-sha2-512,rsa-sha2-256,ssh-rsa,ssh-dss");
        config.put("PubkeyAcceptedAlgorithms",
                "ssh-ed25519,ecdsa-sha2-nistp256,ecdsa-sha2-nistp384,ecdsa-sha2-nistp521,rsa-sha2-512,rsa-sha2-256,ssh-rsa,ssh-dss");
        config.put("PreferredAuthentications",
                authType == AuthType.SSH_KEY
                        ? "publickey,keyboard-interactive,password"
                        : "password,keyboard-interactive,publickey");
        newSession.setConfig(config);
        newSession.setUserInfo(new InteractiveUserInfo(
                username + "@" + host, authType, password, passphrase, promptHandler));
        newSession.setServerAliveInterval(15_000);
        newSession.setServerAliveCountMax(3);
        newSession.connect(CONNECT_TIMEOUT_MS);
        return newSession;
    }

    @FunctionalInterface
    public interface InteractivePromptHandler {
        /**
         * Prompts the user for an interactive SSH authentication value (such as a 2FA/TOTP code).
         * Returns {@code null} if the user cancels.
         */
        String prompt(String targetLabel, String instruction, String promptText, boolean echo);
    }

    static final class InteractiveUserInfo implements UserInfo, UIKeyboardInteractive {
        private final String targetLabel;
        private final AuthType authType;
        private final String savedPassword;
        private final String savedPassphrase;
        private final InteractivePromptHandler handler;
        private boolean autoFilledPassword = false;

        InteractiveUserInfo(
                String targetLabel,
                AuthType authType,
                String savedPassword,
                String savedPassphrase,
                InteractivePromptHandler handler
        ) {
            this.targetLabel = targetLabel;
            this.authType = authType;
            this.savedPassword = savedPassword;
            this.savedPassphrase = savedPassphrase;
            this.handler = handler;
        }

        @Override
        public String getPassphrase() {
            return savedPassphrase;
        }

        @Override
        public String getPassword() {
            return savedPassword;
        }

        @Override
        public boolean promptPassword(String message) {
            return savedPassword != null && !savedPassword.isEmpty();
        }

        @Override
        public boolean promptPassphrase(String message) {
            return savedPassphrase != null && !savedPassphrase.isEmpty();
        }

        @Override
        public boolean promptYesNo(String message) {
            return true;
        }

        @Override
        public void showMessage(String message) {
        }

        @Override
        public String[] promptKeyboardInteractive(
                String destination,
                String name,
                String instruction,
                String[] prompt,
                boolean[] echo
        ) {
            if (prompt == null || prompt.length == 0) {
                return new String[0];
            }
            String[] responses = new String[prompt.length];
            for (int i = 0; i < prompt.length; i++) {
                String p = prompt[i] == null ? "" : prompt[i];
                if (!autoFilledPassword
                        && authType == AuthType.PASSWORD
                        && savedPassword != null && !savedPassword.isEmpty()
                        && isPasswordPrompt(p)) {
                    responses[i] = savedPassword;
                    autoFilledPassword = true;
                    continue;
                }
                if (handler == null) {
                    return null;
                }
                boolean showInput = echo != null && i < echo.length && echo[i];
                String answer = handler.prompt(targetLabel, instruction, p, showInput);
                if (answer == null) {
                    return null;
                }
                responses[i] = answer;
            }
            return responses;
        }

        static boolean isPasswordPrompt(String promptText) {
            String lower = promptText == null ? "" : promptText.toLowerCase(Locale.ROOT);
            if (!lower.contains("password")) {
                return false;
            }
            return !lower.contains("one-time")
                    && !lower.contains("otp")
                    && !lower.contains("verification")
                    && !lower.contains("token")
                    && !lower.contains("2fa")
                    && !lower.contains("code");
        }
    }

    public synchronized boolean isConnected() {
        return session != null && session.isConnected();
    }

    public synchronized ServerProfile getCurrentProfile() {
        return currentProfile;
    }

    public synchronized void disconnect() {
        if (session != null) {
            if (session.isConnected()) {
                session.disconnect();
            }
            session = null;
        }
        if (bastionSession != null) {
            if (bastionSession.isConnected()) {
                bastionSession.disconnect();
            }
            bastionSession = null;
        }
        currentProfile = null;
    }

    /**
     * Lists files and directories in the given remote directory via SFTP,
     * falling back to {@code sudo} over SSH exec when SFTP returns Permission Denied and {@code useSudo} is enabled.
     */
    public List<RemoteFileItem> listDirectory(String remoteDir) throws JSchException, SftpException, IOException {
        Session activeSession = requireConnectedSession();
        String targetDir = (remoteDir == null || remoteDir.isBlank()) ? "/" : remoteDir;
        ChannelSftp sftp = (ChannelSftp) activeSession.openChannel("sftp");
        sftp.connect(CONNECT_TIMEOUT_MS);
        try {
            @SuppressWarnings("unchecked")
            Vector<ChannelSftp.LsEntry> entries = sftp.ls(targetDir);
            List<RemoteFileItem> items = new ArrayList<>();
            String base = targetDir.endsWith("/") ? targetDir : targetDir + "/";

            for (ChannelSftp.LsEntry entry : entries) {
                String name = entry.getFilename();
                if (".".equals(name) || "..".equals(name)) {
                    continue;
                }
                SftpATTRS attrs = entry.getAttrs();
                boolean isDir = attrs.isDir();
                String fullPath = "/".equals(targetDir) ? "/" + name : base + name;
                items.add(new RemoteFileItem(
                        name,
                        fullPath,
                        isDir,
                        attrs.getSize(),
                        attrs.getMTime(),
                        attrs.getPermissionsString()
                ));
            }

            items.sort(Comparator
                    .comparing(RemoteFileItem::directory).reversed()
                    .thenComparing(RemoteFileItem::name, String.CASE_INSENSITIVE_ORDER));
            return items;
        } catch (SftpException ex) {
            if (ex.id == ChannelSftp.SSH_FX_PERMISSION_DENIED && isUseSudoEnabled()) {
                return listDirectoryWithSudo(targetDir);
            }
            throw ex;
        } finally {
            sftp.disconnect();
        }
    }

    private List<RemoteFileItem> listDirectoryWithSudo(String targetDir) throws JSchException, IOException {
        String cmd = sudoPrefix() + "ls -lAn --time-style=+%s -- " + shellQuote(targetDir)
                + " 2>/dev/null || " + sudoPrefix() + "ls -lAn -- " + shellQuote(targetDir);
        String output = executeCommand(cmd);
        return parseLsOutput(output, targetDir);
    }

    /**
     * Parses POSIX {@code ls -lAn} output into {@link RemoteFileItem} entries.
     */
    public static List<RemoteFileItem> parseLsOutput(String output, String targetDir) {
        List<RemoteFileItem> items = new ArrayList<>();
        if (output == null || output.isBlank()) {
            return items;
        }
        String base = "/".equals(targetDir) ? "/" : (targetDir.endsWith("/") ? targetDir : targetDir + "/");
        for (String line : output.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("total ")) {
                continue;
            }
            // Format: perms links owner group size epoch_or_date [time] name...
            String[] tokens = trimmed.split("\\s+", 7);
            if (tokens.length < 7) {
                continue;
            }
            String perms = tokens[0];
            boolean isDir = perms.startsWith("d");
            long size = 0;
            try {
                size = Long.parseLong(tokens[4]);
            } catch (NumberFormatException ignored) {
            }
            long mtime = 0;
            String name;
            try {
                mtime = Long.parseLong(tokens[5]);
                name = tokens[6];
            } catch (NumberFormatException ex) {
                // Fallback when --time-style=+%s is unsupported (e.g. BusyBox/BSD ls: "Dec 6 09:00 filename")
                String[] fallbackTokens = trimmed.split("\\s+", 9);
                if (fallbackTokens.length < 9) {
                    continue;
                }
                name = fallbackTokens[8];
            }
            if (".".equals(name) || "..".equals(name)) {
                continue;
            }
            int arrow = name.indexOf(" -> ");
            if (arrow > 0) {
                name = name.substring(0, arrow);
            }
            String fullPath = "/".equals(targetDir) ? "/" + name : base + name;
            items.add(new RemoteFileItem(name, fullPath, isDir, size, mtime, perms));
        }
        items.sort(Comparator
                .comparing(RemoteFileItem::directory).reversed()
                .thenComparing(RemoteFileItem::name, String.CASE_INSENSITIVE_ORDER));
        return items;
    }

    /**
     * Downloads a remote file to a local path via SFTP, falling back to {@code sudo cat} if permitted.
     */
    public void downloadFile(String remotePath, Path localPath) throws JSchException, SftpException, IOException {
        Session activeSession = requireConnectedSession();
        ChannelSftp sftp = (ChannelSftp) activeSession.openChannel("sftp");
        sftp.connect(CONNECT_TIMEOUT_MS);
        try {
            sftp.get(remotePath, localPath.toString());
        } catch (SftpException ex) {
            if (ex.id == ChannelSftp.SSH_FX_PERMISSION_DENIED && isUseSudoEnabled()) {
                ChannelExec exec = (ChannelExec) activeSession.openChannel("exec");
                exec.setCommand(sudoPrefix() + "cat -- " + shellQuote(remotePath));
                exec.setInputStream(null);
                InputStream in = exec.getInputStream();
                exec.connect(CONNECT_TIMEOUT_MS);
                try {
                    Files.copy(in, localPath, StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    exec.disconnect();
                }
                return;
            }
            throw ex;
        } finally {
            sftp.disconnect();
        }
    }

    /**
     * Snapshot of a remote file's UTF-8 content, SHA-256 fingerprint, byte size, and line-ending style.
     */
    public record RemoteFileContent(String path, String content, String sha256, long sizeBytes, boolean crlf) {
    }

    /**
     * Returns the remote file size in bytes (via SFTP lstat, or {@code sudo stat} when permitted).
     */
    public long getRemoteFileSize(String remotePath) throws JSchException, SftpException, IOException {
        Session activeSession = requireConnectedSession();
        ChannelSftp sftp = (ChannelSftp) activeSession.openChannel("sftp");
        sftp.connect(CONNECT_TIMEOUT_MS);
        try {
            return sftp.lstat(remotePath).getSize();
        } catch (SftpException ex) {
            if (ex.id == ChannelSftp.SSH_FX_PERMISSION_DENIED && isUseSudoEnabled()) {
                String out = executeCommand(sudoPrefix() + "stat -c %s -- " + shellQuote(remotePath)).trim();
                try {
                    return Long.parseLong(out);
                } catch (NumberFormatException ignored) {
                    return -1L;
                }
            }
            throw ex;
        } finally {
            sftp.disconnect();
        }
    }

    /**
     * Reads a remote UTF-8 text file into memory up to {@code maxBytes} (pass {@code <= 0} for no limit).
     */
    public RemoteFileContent readRemoteFile(String remotePath, long maxBytes)
            throws JSchException, SftpException, IOException {
        byte[] bytes = readRemoteBytes(remotePath, maxBytes);
        String rawText = new String(bytes, StandardCharsets.UTF_8);
        boolean crlf = rawText.contains("\r\n");
        String normalized = crlf ? rawText.replace("\r\n", "\n") : rawText;
        return new RemoteFileContent(remotePath, normalized, sha256Hex(bytes), bytes.length, crlf);
    }

    /**
     * Computes the SHA-256 hex digest of the current remote file contents.
     */
    public String computeRemoteSha256(String remotePath) throws JSchException, SftpException, IOException {
        byte[] bytes = readRemoteBytes(remotePath, -1L);
        return sha256Hex(bytes);
    }

    /**
     * Writes UTF-8 content back to {@code remotePath}, optionally creating a {@code .bak} copy
     * and preserving original CRLF line endings. Falls back to {@code sudo} if SFTP denies write access.
     */
    public void writeRemoteFile(String remotePath, String content, boolean restoreCrlf, boolean createBackup)
            throws JSchException, SftpException, IOException {
        Session activeSession = requireConnectedSession();
        String outputText = restoreCrlf ? content.replace("\r\n", "\n").replace("\n", "\r\n") : content;
        byte[] bytes = outputText.getBytes(StandardCharsets.UTF_8);

        if (createBackup) {
            String backupPath = remotePath + ".bak";
            String prefix = isUseSudoEnabled() ? sudoPrefix() : "";
            executeCommand(prefix + "cp -p -- " + shellQuote(remotePath) + " " + shellQuote(backupPath));
        }

        ChannelSftp sftp = (ChannelSftp) activeSession.openChannel("sftp");
        sftp.connect(CONNECT_TIMEOUT_MS);
        try {
            sftp.put(new ByteArrayInputStream(bytes), remotePath, ChannelSftp.OVERWRITE);
        } catch (SftpException ex) {
            if (ex.id == ChannelSftp.SSH_FX_PERMISSION_DENIED && isUseSudoEnabled()) {
                String tmpPath = "/tmp/.logsreader-edit-" + UUID.randomUUID();
                sftp.put(new ByteArrayInputStream(bytes), tmpPath, ChannelSftp.OVERWRITE);
                String copyCmd = "cat -- " + shellQuote(tmpPath) + " > " + shellQuote(remotePath)
                        + " && rm -f -- " + shellQuote(tmpPath);
                executeCommand(sudoPrefix() + "sh -c " + shellQuote(copyCmd));
                return;
            }
            throw ex;
        } finally {
            sftp.disconnect();
        }
    }

    private byte[] readRemoteBytes(String remotePath, long maxBytes)
            throws JSchException, SftpException, IOException {
        Session activeSession = requireConnectedSession();
        ChannelSftp sftp = (ChannelSftp) activeSession.openChannel("sftp");
        sftp.connect(CONNECT_TIMEOUT_MS);
        try {
            try (InputStream in = sftp.get(remotePath)) {
                return readBoundedBytes(in, maxBytes);
            }
        } catch (SftpException ex) {
            if (ex.id == ChannelSftp.SSH_FX_PERMISSION_DENIED && isUseSudoEnabled()) {
                ChannelExec exec = (ChannelExec) activeSession.openChannel("exec");
                exec.setCommand(sudoPrefix() + "cat -- " + shellQuote(remotePath));
                exec.setInputStream(null);
                InputStream in = exec.getInputStream();
                exec.connect(CONNECT_TIMEOUT_MS);
                try {
                    return readBoundedBytes(in, maxBytes);
                } finally {
                    exec.disconnect();
                }
            }
            throw ex;
        } finally {
            sftp.disconnect();
        }
    }

    private static byte[] readBoundedBytes(InputStream in, long maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        long total = 0;
        int n;
        while ((n = in.read(buf)) != -1) {
            total += n;
            if (maxBytes > 0 && total > maxBytes) {
                throw new IOException("File is larger than " + (maxBytes / (1024 * 1024))
                        + " MB editor limit (" + total + " bytes).");
            }
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 not available", ex);
        }
    }

    public boolean isUseSudoEnabled() {
        return currentProfile != null && currentProfile.isUseSudo();
    }

    public String sudoPrefix() {
        if (!isUseSudoEnabled()) {
            return "";
        }
        String pass = currentProfile.getPassword();
        if (pass != null && !pass.isEmpty()) {
            return "printf '%s\\n' " + shellQuote(pass) + " | sudo -S -p '' ";
        }
        return "sudo -n ";
    }

    /**
     * Executes a single remote shell command and returns its standard output.
     */
    public String executeCommand(String command) throws JSchException, IOException {
        Session activeSession = requireConnectedSession();
        ChannelExec channel = (ChannelExec) activeSession.openChannel("exec");
        channel.setCommand(command);
        channel.setInputStream(null);

        InputStream stdout = channel.getInputStream();
        channel.connect(CONNECT_TIMEOUT_MS);
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stdout, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append('\n');
            }
            return sb.toString();
        } finally {
            channel.disconnect();
        }
    }

    /**
     * Builds the remote shell command for tailing a file (handles {@code .gz} archives, optional {@code sudo},
     * and {@code initialLines < 0} for full-file / infinity streaming via {@code tail -n +1 -F}).
     */
    public static String buildTailCommand(String remotePath, int initialLines, boolean useSudo) {
        String prefix = useSudo ? "sudo -n " : "";
        if (remotePath != null && remotePath.endsWith(".gz")) {
            return prefix + "gzip -dc -- " + shellQuote(remotePath);
        }
        String linesArg = initialLines < 0 ? "+1" : String.valueOf(initialLines);
        return prefix + "tail -n " + linesArg + " -F -- " + shellQuote(remotePath);
    }

    /**
     * Starts streaming a remote log file using {@code tail -n <initialLines> -F} (or {@code gzip -dc} for {@code .gz}).
     */
    public TailHandle startTail(
            String remotePath,
            int initialLines,
            Consumer<String> onLine,
            Consumer<Throwable> onError,
            Runnable onComplete
    ) throws JSchException, IOException {
        String cmd = sudoPrefix() + buildTailCommand(remotePath, initialLines, false);
        return startCommandStream(cmd, onLine, onError, onComplete);
    }

    /**
     * Streams a systemd service unit via {@code journalctl -u <unit> -n <initialLines> -f --no-pager}.
     */
    public TailHandle startJournalTail(
            String unitName,
            int initialLines,
            Consumer<String> onLine,
            Consumer<Throwable> onError,
            Runnable onComplete
    ) throws JSchException, IOException {
        String linesFlag = initialLines < 0 ? "--no-tail" : "-n " + initialLines;
        String cmd = sudoPrefix() + "journalctl -u " + shellQuote(unitName) + " " + linesFlag + " -f --no-pager";
        return startCommandStream(cmd, onLine, onError, onComplete);
    }

    /**
     * Streams a Docker container's stdout/stderr via {@code docker logs -n <initialLines> -f}.
     */
    public TailHandle startDockerTail(
            String containerName,
            int initialLines,
            Consumer<String> onLine,
            Consumer<Throwable> onError,
            Runnable onComplete
    ) throws JSchException, IOException {
        String linesFlag = initialLines < 0 ? "" : "-n " + initialLines + " ";
        String cmd = sudoPrefix() + "docker logs " + linesFlag + "-f " + shellQuote(containerName);
        return startCommandStream(cmd, onLine, onError, onComplete);
    }

    /**
     * Lists running systemd service unit names on the remote host.
     */
    public List<String> listSystemdUnits() throws JSchException, IOException {
        String out = executeCommand(sudoPrefix() + "systemctl list-units --type=service --state=running --no-pager --no-legend 2>/dev/null | awk '{print $1}'");
        return out.lines().map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    /**
     * Lists running Docker container names on the remote host.
     */
    public List<String> listDockerContainers() throws JSchException, IOException {
        String out = executeCommand(sudoPrefix() + "docker ps --format '{{.Names}}' 2>/dev/null");
        return out.lines().map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    /**
     * Builds the remote shell command to run a {@code .sh} script with optional arguments and sudo prefix.
     */
    public static String buildScriptCommand(String remoteScriptPath, String rawArgs, String sudoPrefix) {
        return buildScriptCommand(remoteScriptPath, rawArgs, sudoPrefix, "bash");
    }

    /**
     * Builds the remote shell command to run a {@code .sh} script inside its parent directory
     * using the selected shell ({@code sh} or {@code bash}), optional arguments, and sudo prefix.
     */
    public static String buildScriptCommand(
            String remoteScriptPath,
            String rawArgs,
            String sudoPrefix,
            String shell
    ) {
        String prefix = sudoPrefix == null ? "" : sudoPrefix;
        String chosenShell = "sh".equalsIgnoreCase(shell) ? "sh" : "bash";
        int lastSlash = remoteScriptPath == null ? -1 : remoteScriptPath.lastIndexOf('/');
        String parentDir = lastSlash > 0
                ? remoteScriptPath.substring(0, lastSlash)
                : (lastSlash == 0 ? "/" : "");
        String scriptTarget = lastSlash >= 0
                ? remoteScriptPath.substring(lastSlash + 1)
                : remoteScriptPath;

        StringBuilder cmd = new StringBuilder();
        if (!parentDir.isEmpty()) {
            cmd.append("cd ").append(shellQuote(parentDir)).append(" && ");
        }
        cmd.append(prefix)
                .append(chosenShell)
                .append(" -- ")
                .append(shellQuote(scriptTarget));
        if (rawArgs != null && !rawArgs.isBlank()) {
            cmd.append(' ').append(rawArgs.trim());
        }
        return cmd.toString();
    }

    /**
     * Executes a remote {@code .sh} script via {@code bash} and streams both stdout and stderr
     * in real time, reporting the final exit code to {@code onExit}.
     */
    public TailHandle startScriptExecution(
            String remoteScriptPath,
            String rawArgs,
            boolean useSudo,
            String shell,
            Consumer<String> onStdoutLine,
            Consumer<String> onStderrLine,
            Consumer<Throwable> onError,
            IntConsumer onExit
    ) throws JSchException, IOException {
        Session activeSession = requireConnectedSession();
        String prefix = useSudo ? sudoPrefix() : "";
        String cmd = buildScriptCommand(remoteScriptPath, rawArgs, prefix, shell);

        ChannelExec channel = (ChannelExec) activeSession.openChannel("exec");
        channel.setPty(true);
        channel.setCommand(cmd);

        OutputStream stdin = channel.getOutputStream();
        InputStream stdout = channel.getInputStream();
        InputStream stderr = channel.getErrStream();
        channel.connect(CONNECT_TIMEOUT_MS);

        AtomicBoolean stopped = new AtomicBoolean(false);
        Thread errThread = new Thread(() -> {
            try (BufferedReader errReader = new BufferedReader(new InputStreamReader(stderr, StandardCharsets.UTF_8))) {
                readStreamLines(errReader, stopped, onStderrLine, PARTIAL_LINE_IDLE_MS);
            } catch (Exception ex) {
                if (!stopped.get() && onError != null) {
                    onError.accept(ex);
                }
            }
        }, "ssh-script-stderr");
        errThread.setDaemon(true);
        errThread.start();

        Thread outThread = new Thread(() -> {
            int exitCode = -1;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stdout, StandardCharsets.UTF_8))) {
                readStreamLines(reader, stopped, onStdoutLine, PARTIAL_LINE_IDLE_MS);
                errThread.join(1_500L);
                long waitDeadline = System.currentTimeMillis() + 1_500L;
                while (!stopped.get() && !channel.isClosed() && System.currentTimeMillis() < waitDeadline) {
                    Thread.sleep(25L);
                }
                exitCode = channel.getExitStatus();
            } catch (Exception ex) {
                if (!stopped.get() && onError != null) {
                    onError.accept(ex);
                }
            } finally {
                channel.disconnect();
                if (onExit != null) {
                    onExit.accept(stopped.get() ? -1 : exitCode);
                }
            }
        }, "ssh-script-stdout");
        outThread.setDaemon(true);
        outThread.start();

        return new TailHandle(channel, stopped, outThread, stdin);
    }

    private TailHandle startCommandStream(
            String cmd,
            Consumer<String> onLine,
            Consumer<Throwable> onError,
            Runnable onComplete
    ) throws JSchException, IOException {
        Session activeSession = requireConnectedSession();
        ChannelExec channel = (ChannelExec) activeSession.openChannel("exec");
        channel.setPty(true);
        channel.setCommand(cmd);

        OutputStream stdin = channel.getOutputStream();
        InputStream stdout = channel.getInputStream();
        InputStream stderr = channel.getErrStream();
        channel.connect(CONNECT_TIMEOUT_MS);

        AtomicBoolean stopped = new AtomicBoolean(false);
        Thread readerThread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stdout, StandardCharsets.UTF_8));
                 BufferedReader errReader = new BufferedReader(new InputStreamReader(stderr, StandardCharsets.UTF_8))) {
                readStreamLines(reader, stopped, onLine, PARTIAL_LINE_IDLE_MS);
                if (!stopped.get()) {
                    String errLine = errReader.readLine();
                    if (errLine != null && !errLine.isBlank()) {
                        onError.accept(new IOException("Remote tail error: " + errLine));
                    }
                }
            } catch (Exception ex) {
                if (!stopped.get()) {
                    onError.accept(ex);
                }
            } finally {
                channel.disconnect();
                if (!stopped.get() && onComplete != null) {
                    onComplete.run();
                }
            }
        }, "ssh-tail-reader");
        readerThread.setDaemon(true);
        readerThread.start();

        return new TailHandle(channel, stopped, readerThread, null);
    }

    /**
     * Reads lines from a live stream and flushes a trailing partial line (one without a
     * terminating newline) after {@code partialLineIdleMs} of inactivity so the final line
     * of a log block appears immediately instead of waiting for the next log entry.
     */
    static void readStreamLines(
            Reader reader,
            AtomicBoolean stopped,
            Consumer<String> onLine,
            long partialLineIdleMs
    ) throws IOException {
        StringBuilder currentLine = new StringBuilder();
        boolean skipNextLf = false;
        boolean awaitingTerminatorAfterPartialFlush = false;

        while (!stopped.get()) {
            if (currentLine.length() > 0 && !reader.ready()) {
                long deadline = System.currentTimeMillis() + partialLineIdleMs;
                while (!stopped.get() && !reader.ready() && System.currentTimeMillis() < deadline) {
                    try {
                        Thread.sleep(20L);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
                if (stopped.get()) {
                    break;
                }
                if (!reader.ready()) {
                    onLine.accept(currentLine.toString());
                    currentLine.setLength(0);
                    awaitingTerminatorAfterPartialFlush = true;
                    continue;
                }
            }

            int ch = reader.read();
            if (ch == -1) {
                break;
            }
            if (ch == '\r') {
                if (awaitingTerminatorAfterPartialFlush) {
                    awaitingTerminatorAfterPartialFlush = false;
                } else {
                    onLine.accept(currentLine.toString());
                    currentLine.setLength(0);
                }
                skipNextLf = true;
                continue;
            }
            if (ch == '\n') {
                if (skipNextLf) {
                    skipNextLf = false;
                } else if (awaitingTerminatorAfterPartialFlush) {
                    awaitingTerminatorAfterPartialFlush = false;
                } else {
                    onLine.accept(currentLine.toString());
                    currentLine.setLength(0);
                }
                continue;
            }
            skipNextLf = false;
            awaitingTerminatorAfterPartialFlush = false;
            currentLine.append((char) ch);
        }

        if (!stopped.get() && currentLine.length() > 0) {
            onLine.accept(currentLine.toString());
        }
    }

    private synchronized Session requireConnectedSession() throws JSchException {
        if (session == null || !session.isConnected()) {
            throw new JSchException("Not connected to any server.");
        }
        return session;
    }

    /**
     * Safely single-quotes a path for POSIX shells.
     */
    public static String shellQuote(String value) {
        return "'" + value.replace("'", "'\"'\"'") + "'";
    }

    @Override
    public void close() {
        disconnect();
    }

    /**
     * Handle for stopping an active remote tail stream.
     */
    public static final class TailHandle implements AutoCloseable {
        private final ChannelExec channel;
        private final AtomicBoolean stopped;
        private final Thread readerThread;
        private final OutputStream stdin;

        private TailHandle(ChannelExec channel, AtomicBoolean stopped, Thread readerThread, OutputStream stdin) {
            this.channel = channel;
            this.stopped = stopped;
            this.readerThread = readerThread;
            this.stdin = stdin;
        }

        /**
         * Sends text to the running process's standard input and flushes immediately.
         */
        public void sendInput(String text) throws IOException {
            if (stdin == null || stopped.get() || !channel.isConnected()) {
                return;
            }
            byte[] bytes = (text == null ? "" : text).getBytes(StandardCharsets.UTF_8);
            synchronized (stdin) {
                stdin.write(bytes);
                stdin.flush();
            }
        }

        /**
         * Sends Ctrl+D (EOT) / closes stdin so programs waiting on EOF can proceed.
         */
        public void sendEof() throws IOException {
            if (stdin == null || stopped.get() || !channel.isConnected()) {
                return;
            }
            synchronized (stdin) {
                stdin.write(4);
                stdin.flush();
                stdin.close();
            }
        }

        public void stop() {
            stopped.set(true);
            if (channel.isConnected()) {
                channel.disconnect();
            }
            readerThread.interrupt();
        }

        @Override
        public void close() {
            stop();
        }
    }
}
