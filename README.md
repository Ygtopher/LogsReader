# Linux Logs Reader (JavaFX)

A desktop JavaFX 21 application for browsing, tailing, filtering, and exporting logs from remote Linux servers over SSH and SFTP.

## Features

- **SSH & SFTP Connectivity**: Connect using either password authentication or SSH private keys (Ed25519, RSA, ECDSA) with optional passphrase.
- **Saved Server Profiles**: Store server connection profiles locally in `~/.logs-reader/profiles.json` (credentials are omitted unless "Remember password/passphrase" is checked).
- **Remote File Browser (SFTP)**: Navigate remote directories (e.g. `/var/log`), inspect file sizes/permissions, and double-click to tail or download files.
- **Live Log Tailing (`tail -F`)**: Stream real-time log updates with configurable initial line count, pause/resume buffering, and auto-scroll.
- **Log Level Highlighting & Filtering**: Automatic detection and color-coding for `ERROR`, `WARN`, `INFO`, `DEBUG`, `TRACE`, and `OTHER` lines, plus text and regex search (with case-sensitivity toggle).
- **Export & Download**: Export currently filtered log lines or download raw log files locally.
- **Dark & Light Themes**: Developer-friendly dark theme by default with one-click Light Mode toggle.

## Requirements

- **Java 21+**
- **Maven 3.9+**

## Running the Application

```bash
mvn javafx:run
```

## Running Tests

```bash
mvn test
```
