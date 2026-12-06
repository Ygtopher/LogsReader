package com.logsreader.service;

import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.SftpATTRS;
import com.jcraft.jsch.SftpException;
import com.logsreader.model.AuthType;
import com.logsreader.model.RemoteFileItem;
import com.logsreader.model.ServerProfile;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.Vector;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Manages SSH sessions, SFTP directory browsing/downloading, and live remote log tailing.
 */
public class SshService implements AutoCloseable {
    private static final int CONNECT_TIMEOUT_MS = 12_000;

    private Session session;
    private ServerProfile currentProfile;

    public synchronized void connect(ServerProfile profile) throws JSchException {
        disconnect();

        JSch jsch = new JSch();
        if (profile.getAuthType() == AuthType.SSH_KEY) {
            String keyPath = profile.getPrivateKeyPath().trim();
            if (keyPath.isEmpty()) {
                throw new JSchException("SSH private key path is required.");
            }
            if (!profile.getPassphrase().isEmpty()) {
                jsch.addIdentity(keyPath, profile.getPassphrase());
            } else {
                jsch.addIdentity(keyPath);
            }
        }

        Session newSession = jsch.getSession(profile.getUsername(), profile.getHost(), profile.getPort());
        if (profile.getAuthType() == AuthType.PASSWORD) {
            newSession.setPassword(profile.getPassword());
        }

        Properties config = new Properties();
        config.put("StrictHostKeyChecking", "no");
        config.put("PreferredAuthentications",
                profile.getAuthType() == AuthType.SSH_KEY
                        ? "publickey,keyboard-interactive,password"
                        : "password,keyboard-interactive,publickey");
        newSession.setConfig(config);
        newSession.setServerAliveInterval(15_000);
        newSession.setServerAliveCountMax(3);
        newSession.connect(CONNECT_TIMEOUT_MS);

        this.session = newSession;
        this.currentProfile = profile;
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
        currentProfile = null;
    }

    /**
     * Lists files and directories in the given remote directory via SFTP.
     */
    public List<RemoteFileItem> listDirectory(String remoteDir) throws JSchException, SftpException {
        Session activeSession = requireConnectedSession();
        ChannelSftp sftp = (ChannelSftp) activeSession.openChannel("sftp");
        sftp.connect(CONNECT_TIMEOUT_MS);
        try {
            String targetDir = (remoteDir == null || remoteDir.isBlank()) ? "/" : remoteDir;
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
        } finally {
            sftp.disconnect();
        }
    }

    /**
     * Downloads a remote file to a local path via SFTP.
     */
    public void downloadFile(String remotePath, Path localPath) throws JSchException, SftpException {
        Session activeSession = requireConnectedSession();
        ChannelSftp sftp = (ChannelSftp) activeSession.openChannel("sftp");
        sftp.connect(CONNECT_TIMEOUT_MS);
        try {
            sftp.get(remotePath, localPath.toString());
        } finally {
            sftp.disconnect();
        }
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
     * Starts streaming a remote log file using {@code tail -n <initialLines> -F}.
     */
    public TailHandle startTail(
            String remotePath,
            int initialLines,
            Consumer<String> onLine,
            Consumer<Throwable> onError,
            Runnable onComplete
    ) throws JSchException, IOException {
        Session activeSession = requireConnectedSession();
        ChannelExec channel = (ChannelExec) activeSession.openChannel("exec");
        String cmd = "tail -n " + Math.max(0, initialLines) + " -F -- " + shellQuote(remotePath);
        channel.setCommand(cmd);
        channel.setInputStream(null);

        InputStream stdout = channel.getInputStream();
        InputStream stderr = channel.getErrStream();
        channel.connect(CONNECT_TIMEOUT_MS);

        AtomicBoolean stopped = new AtomicBoolean(false);
        Thread readerThread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stdout, StandardCharsets.UTF_8));
                 BufferedReader errReader = new BufferedReader(new InputStreamReader(stderr, StandardCharsets.UTF_8))) {
                String line;
                while (!stopped.get() && (line = reader.readLine()) != null) {
                    onLine.accept(line);
                }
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

        return new TailHandle(channel, stopped, readerThread);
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

        private TailHandle(ChannelExec channel, AtomicBoolean stopped, Thread readerThread) {
            this.channel = channel;
            this.stopped = stopped;
            this.readerThread = readerThread;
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
