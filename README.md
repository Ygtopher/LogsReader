# Linux Logs Reader (JavaFX)

A desktop JavaFX 21 application for browsing, scanning, tailing, filtering, and exporting logs from remote Linux servers over SSH and SFTP.

Created by **Nsengiyumva christophe**.

## Features

- **Multiple Simultaneous Connections**: Connect to multiple Linux servers at the same time in independent closable connection tabs.
- **Multiple Log Tabs per Connection**: Open and tail multiple remote log files simultaneously within each server connection, each with independent filters and controls.
- **Service Version & Log Scanner**: Automatically detects installed versions and log directories for **PostgreSQL**, **httpd / Apache**, **PHP / PHP-FPM**, **Nginx**, **MySQL / MariaDB**, **Redis**, and **Docker** upon connecting (or via **Scan Services**), with one-click navigation.
- **systemd (`journalctl`) & Docker Logs**: Stream running `systemd` service units and Docker containers directly in log tabs.
- **Bastion / Jump Host & `sudo` Mode**: Connect through an SSH bastion host via local port forwarding and optionally read restricted logs with `sudo -n`.
- **Compressed `.gz` Archives, Time-Range Filter & Stack Trace Grouping**: Open `.gz` logs directly via `gzip -dc`, filter by `Last 15m` / `Last 1h` / `Today`, and keep multi-line stack traces grouped with their parent error.
- **Global Error Inbox & Smart Notifications**: Native Windows system-tray alerts (click toast to jump straight to the error), `DND` / Quiet Mode, custom alert keywords, deduplicated `[xN]` error grouping persisted to `~/.logs-reader/error-history.json`, and per-tab `Errors (N)` click-to-jump navigation.
- **SSH & SFTP Connectivity**: Connect using password authentication or SSH private keys (Ed25519, RSA, ECDSA) with optional passphrase.
- **Saved Server Profiles & Quick Navigation**: Store server profiles locally in `~/.logs-reader/profiles.json` with collapsible environment groups (`PROD`, `STAGING`, `DEV` badges), real-time search, starred favorites, recent-connection sorting, and a `Ctrl+K` keyboard quick-switcher.
- **Remote File Browser (SFTP)**: Navigate remote directories (e.g., `/var/log`), inspect file sizes/permissions, open log tabs, or download raw files.
- **Live Log Tailing (`tail -F`)**: Stream real-time log updates with configurable initial line count, pause/resume buffering, reload, and auto-scroll.
- **Log Level Highlighting & Filtering**: Automatic detection and color-coding for `ERROR`, `WARN`, `INFO`, `DEBUG`, `TRACE`, and `OTHER` lines, plus text/regex search, case-sensitivity toggle, and level filter chips.
- **Export & Download**: Export currently filtered log lines or download raw log files locally.
- **In-App Silent Auto-Updater**: Checks GitHub Releases on startup and via **Check Updates**; downloads and applies updates silently without opening a CMD window and relaunches automatically.
- **Dark & Light Themes**: Developer-friendly dark theme by default with a one-click Light Mode toggle.

## Installation (Windows)

Download the latest `LinuxLogsReader-Setup-<version>.exe` (or portable `LinuxLogsReader-<version>-win-x64.zip`) from the [GitHub Releases](https://github.com/Ygtopher/LogsReader/releases) page. No separate Java or JavaFX installation is required.

## Development & Running from Source

### Requirements
- **Java 21+**
- **Maven 3.9+**
- **Inno Setup 6** (optional, for compiling the Windows `.exe` setup locally)

### Run Locally
```bash
mvn javafx:run
```
Or on Windows after compiling:
```powershell
.\run.bat
```

### Run Unit Tests
```bash
mvn test
```

### Build Windows Self-Contained App & Installer
```powershell
.\scripts\package-windows.ps1 -Version "1.7.0"
```

## Versioning & Releases

See [VERSIONING.md](VERSIONING.md) for the Semantic Versioning strategy and [CHANGELOG.md](CHANGELOG.md) for release notes.
