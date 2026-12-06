package com.logsreader.model;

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
        if (this.rememberCredentials) {
            copy.password = this.password;
            copy.passphrase = this.passphrase;
        } else {
            copy.password = "";
            copy.passphrase = "";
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
