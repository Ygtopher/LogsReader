package com.logsreader.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Saved connection profile for a remote Linux server.
 */
public class ServerProfile {
    private String id;
    private String name;
    private String host;
    private int port = 22;
    private String username;
    private AuthType authType = AuthType.PASSWORD;
    private String privateKeyPath = "";
    private String defaultLogPath = "/var/log";
    private boolean rememberCredentials = false;
    private String password = "";
    private String passphrase = "";
    private boolean useSudo = false;

    // Optional Bastion / Jump Host settings
    private boolean useBastion = false;
    private String bastionHost = "";
    private int bastionPort = 22;
    private String bastionUsername = "";
    private AuthType bastionAuthType = AuthType.PASSWORD;
    private String bastionPrivateKeyPath = "";
    private String bastionPassword = "";
    private String bastionPassphrase = "";

    // Navigation & organization metadata
    private String group = "";
    private boolean favorite = false;
    private long lastConnectedEpochMillis = 0L;

    // Favorite log paths auto-opened on connect
    private List<String> pinnedLogPaths = new ArrayList<>();

    // User-saved directory shortcut buttons shown in the Services / Shortcuts bar
    private List<SavedDirectory> savedDirectories = new ArrayList<>();

    /**
     * Named directory shortcut saved for quick navigation in the SFTP file browser.
     */
    public static class SavedDirectory {
        private String label = "";
        private String path = "";

        public SavedDirectory() {
        }

        public SavedDirectory(String label, String path) {
            this.label = label == null ? "" : label.trim();
            this.path = normalizePath(path);
        }

        public String getLabel() {
            return label == null ? "" : label;
        }

        public void setLabel(String label) {
            this.label = label == null ? "" : label.trim();
        }

        public String getPath() {
            return path == null ? "" : path;
        }

        public void setPath(String path) {
            this.path = normalizePath(path);
        }

        public String displayLabel() {
            if (label != null && !label.isBlank()) {
                return label;
            }
            String p = getPath();
            if ("/".equals(p) || p.isEmpty()) {
                return "/";
            }
            int slash = p.lastIndexOf('/');
            return slash >= 0 && slash < p.length() - 1 ? p.substring(slash + 1) : p;
        }

        public static String normalizePath(String raw) {
            if (raw == null) {
                return "";
            }
            String trimmed = raw.trim();
            while (trimmed.length() > 1 && trimmed.endsWith("/")) {
                trimmed = trimmed.substring(0, trimmed.length() - 1);
            }
            return trimmed;
        }
    }

    public ServerProfile() {
        this.id = UUID.randomUUID().toString();
    }

    public ServerProfile(String name, String host, int port, String username, AuthType authType) {
        this();
        this.name = name;
        this.host = host;
        this.port = port;
        this.username = username;
        this.authType = authType;
    }

    /**
     * Returns a copy safe to persist on disk (clears secrets unless rememberCredentials is true).
     */
    public ServerProfile copyForStorage() {
        ServerProfile copy = new ServerProfile();
        copy.id = this.id;
        copy.name = this.name;
        copy.host = this.host;
        copy.port = this.port;
        copy.username = this.username;
        copy.authType = this.authType;
        copy.privateKeyPath = this.privateKeyPath;
        copy.defaultLogPath = this.defaultLogPath;
        copy.rememberCredentials = this.rememberCredentials;
        copy.useSudo = this.useSudo;
        copy.useBastion = this.useBastion;
        copy.bastionHost = this.bastionHost;
        copy.bastionPort = this.bastionPort;
        copy.bastionUsername = this.bastionUsername;
        copy.bastionAuthType = this.bastionAuthType;
        copy.bastionPrivateKeyPath = this.bastionPrivateKeyPath;
        copy.group = this.group;
        copy.favorite = this.favorite;
        copy.lastConnectedEpochMillis = this.lastConnectedEpochMillis;
        copy.pinnedLogPaths = new ArrayList<>(this.getPinnedLogPaths());
        copy.savedDirectories = this.getSavedDirectories().stream()
                .map(d -> new SavedDirectory(d.getLabel(), d.getPath()))
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        if (this.rememberCredentials) {
            copy.password = this.password;
            copy.passphrase = this.passphrase;
            copy.bastionPassword = this.bastionPassword;
            copy.bastionPassphrase = this.bastionPassphrase;
        } else {
            copy.password = "";
            copy.passphrase = "";
            copy.bastionPassword = "";
            copy.bastionPassphrase = "";
        }
        return copy;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getHost() {
        return host;
    }

    public void setHost(String host) {
        this.host = host;
    }

    public int getPort() {
        return port;
    }

    public void setPort(int port) {
        this.port = port;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public AuthType getAuthType() {
        return authType == null ? AuthType.PASSWORD : authType;
    }

    public void setAuthType(AuthType authType) {
        this.authType = authType;
    }

    public String getPrivateKeyPath() {
        return privateKeyPath == null ? "" : privateKeyPath;
    }

    public void setPrivateKeyPath(String privateKeyPath) {
        this.privateKeyPath = privateKeyPath;
    }

    public String getDefaultLogPath() {
        return (defaultLogPath == null || defaultLogPath.isBlank()) ? "/var/log" : defaultLogPath;
    }

    public void setDefaultLogPath(String defaultLogPath) {
        this.defaultLogPath = defaultLogPath;
    }

    public boolean isRememberCredentials() {
        return rememberCredentials;
    }

    public void setRememberCredentials(boolean rememberCredentials) {
        this.rememberCredentials = rememberCredentials;
    }

    public String getPassword() {
        return password == null ? "" : password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getPassphrase() {
        return passphrase == null ? "" : passphrase;
    }

    public void setPassphrase(String passphrase) {
        this.passphrase = passphrase;
    }

    public boolean isUseSudo() {
        return useSudo;
    }

    public void setUseSudo(boolean useSudo) {
        this.useSudo = useSudo;
    }

    public boolean isUseBastion() {
        return useBastion;
    }

    public void setUseBastion(boolean useBastion) {
        this.useBastion = useBastion;
    }

    public String getBastionHost() {
        return bastionHost == null ? "" : bastionHost;
    }

    public void setBastionHost(String bastionHost) {
        this.bastionHost = bastionHost;
    }

    public int getBastionPort() {
        return bastionPort <= 0 ? 22 : bastionPort;
    }

    public void setBastionPort(int bastionPort) {
        this.bastionPort = bastionPort;
    }

    public String getBastionUsername() {
        return bastionUsername == null ? "" : bastionUsername;
    }

    public void setBastionUsername(String bastionUsername) {
        this.bastionUsername = bastionUsername;
    }

    public AuthType getBastionAuthType() {
        return bastionAuthType == null ? AuthType.PASSWORD : bastionAuthType;
    }

    public void setBastionAuthType(AuthType bastionAuthType) {
        this.bastionAuthType = bastionAuthType;
    }

    public String getBastionPrivateKeyPath() {
        return bastionPrivateKeyPath == null ? "" : bastionPrivateKeyPath;
    }

    public void setBastionPrivateKeyPath(String bastionPrivateKeyPath) {
        this.bastionPrivateKeyPath = bastionPrivateKeyPath;
    }

    public String getBastionPassword() {
        return bastionPassword == null ? "" : bastionPassword;
    }

    public void setBastionPassword(String bastionPassword) {
        this.bastionPassword = bastionPassword;
    }

    public String getBastionPassphrase() {
        return bastionPassphrase == null ? "" : bastionPassphrase;
    }

    public void setBastionPassphrase(String bastionPassphrase) {
        this.bastionPassphrase = bastionPassphrase;
    }

    public List<String> getPinnedLogPaths() {
        if (pinnedLogPaths == null) {
            pinnedLogPaths = new ArrayList<>();
        }
        return pinnedLogPaths;
    }

    public void setPinnedLogPaths(List<String> pinnedLogPaths) {
        this.pinnedLogPaths = pinnedLogPaths == null ? new ArrayList<>() : new ArrayList<>(pinnedLogPaths);
    }

    public List<SavedDirectory> getSavedDirectories() {
        if (savedDirectories == null) {
            savedDirectories = new ArrayList<>();
        }
        return savedDirectories;
    }

    public void setSavedDirectories(List<SavedDirectory> savedDirectories) {
        this.savedDirectories = savedDirectories == null ? new ArrayList<>() : new ArrayList<>(savedDirectories);
    }

    public String getGroup() {
        return group == null ? "" : group;
    }

    public void setGroup(String group) {
        this.group = group == null ? "" : group.trim();
    }

    public boolean isFavorite() {
        return favorite;
    }

    public void setFavorite(boolean favorite) {
        this.favorite = favorite;
    }

    public long getLastConnectedEpochMillis() {
        return lastConnectedEpochMillis;
    }

    public void setLastConnectedEpochMillis(long lastConnectedEpochMillis) {
        this.lastConnectedEpochMillis = lastConnectedEpochMillis;
    }

    @Override
    public String toString() {
        if (name != null && !name.isBlank()) {
            return name + " (" + username + "@" + host + ")";
        }
        return username + "@" + host + ":" + port;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ServerProfile that)) return false;
        return Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }
}
