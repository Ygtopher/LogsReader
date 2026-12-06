package com.logsreader.model;

/**
 * Authentication method used to connect to a Linux server over SSH.
 */
public enum AuthType {
    PASSWORD("Password"),
    SSH_KEY("SSH Private Key");

    private final String displayName;

    AuthType(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }

    @Override
    public String toString() {
        return displayName;
    }
}
