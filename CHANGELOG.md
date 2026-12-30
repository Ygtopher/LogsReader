# Changelog

All notable changes to **Linux Logs Reader** are documented in this file.

## [1.16.0] - 2026-12-30

### Added
- **2FA / Verification Code Support on SSH Connect**: Added `UIKeyboardInteractive` (`InteractiveUserInfo` and `InteractivePromptHandler`) in `SshService` and a **2FA / Verification Code** dialog in `ConnectionTab` so servers requiring TOTP/OTP or PAM `keyboard-interactive` authentication (direct or via bastion) prompt for the verification code during login.

## [1.15.0] - 2026-12-18

### Added
- **Server Health & Optimization Window**: Added `ServerHealthService` and `ServerHealthWindow` accessible via the **Server Health** toolbar button in `ConnectionTab`. Displays CPU load/cores, RAM/swap usage, disk space, top CPU/RAM processes, active PostgreSQL queries, PHP OPcache status, and automated recommendations, along with confirmation-guarded maintenance actions (**Free RAM Cache**, **Vacuum Journal (>7d)**, **PG VACUUM ANALYZE**, and **Restart Service...**).

## [1.14.0] - 2026-12-17

### Added
- **Global Saved Directory Shortcuts**: Added `SavedDirectoryStore` (`~/.logs-reader/saved-directories.json`) so saved directory buttons (`Dirs:`) appear on every server connection, sync live across all open connection tabs, and automatically migrate any previously saved per-profile directories on startup.

## [1.13.1] - 2026-12-17

### Fixed
- **Script Runner Sudo Default**: Changed **Run with sudo** in the `ScriptRunnerWindow` launch dialog to be untoggled by default.

## [1.13.0] - 2026-12-17

### Added
- **Searchable File Argument Picker & Remote Files Search Bar**: Made **Pick File Arg** in `ScriptRunnerWindow` both a live search bar and dropdown, and added a **Search files or folders...** bar with a **Clear** button to the Remote Files (SFTP) panel in `ConnectionTab`.

## [1.12.0] - 2026-12-17

### Added
- **Script Directory Execution, Shell Selector & File Argument Picker**: `SshService.buildScriptCommand` now changes into the script's parent directory before running (`cd <dir> && sh -- <script> <args>`) so relative file arguments work automatically, and `ScriptRunnerWindow` adds a `sh` / `bash` selector plus a **Pick File Arg** dropdown populated with files from the current remote folder.

## [1.11.0] - 2026-12-17

### Added
- **Interactive Input for `.sh` Script Runner**: Enabled PTY allocation and live `stdin` streaming in `SshService.startScriptExecution`, and added an **Input:** bar with **Send** and **Ctrl+D** (EOF) controls plus ANSI escape stripping in `ScriptRunnerWindow` so interactive shell prompts (`read -p`, confirmations, menus) can be answered directly.

## [1.10.0] - 2026-12-17

### Added
- **Remote `.sh` Script Runner Window**: Added `ScriptRunnerWindow` accessible from the **Run .sh** button / right-click **Run Script (.sh)** menu in the Remote Files (SFTP) panel and from the **Run .sh** button in `RemoteFileEditorWindow`. Prompts for optional arguments and `sudo` before running, streams `stdout` and `stderr` in real time, and provides **Stop**, **Run**, **Clear**, **Copy**, and exit code status reporting.

## [1.9.0] - 2026-12-17

### Added
- **Separate Remote File Editor Window**: Added `RemoteFileEditorWindow` accessible from the **Edit** button on file log tabs and from the Remote Files (SFTP) panel (**Edit** button / right-click **Edit File (New Window)**). Includes size guards, Find/Replace (`Ctrl+F`), `Ctrl+S` save, **View Diff** preview, optional `.bak` backups, SHA-256 conflict detection before overwriting, `sudo` write support preserving file permissions, and automatic tail refresh on save.

## [1.8.1] - 2026-12-16

### Fixed
- **Saved Directory Shortcut Persistence**: Updated `MainView.copyProfileForSession()` and `openProfileInNewTab()` to copy and sync `savedDirectories` so custom directory shortcut buttons persist across application restarts until explicitly removed.

## [1.8.0] - 2026-12-16

### Added
- **Custom Saved Directory Shortcut Buttons**: Added a `Dirs:` section with a `+ Save Dir` button in the `Services:` bar so users can save any remote directory path (such as `/usr/share/adbanking/web/`), jump to it in one click, and rename or remove saved buttons via right-click, persisted per server profile in `profiles.json`.

## [1.7.10] - 2026-12-15

### Fixed
- **Immediate Trailing Log Line Flush**: Replaced blocking `BufferedReader.readLine()` in `SshService` live tail streaming with `readStreamLines(...)`, flushing trailing lines without a terminating newline after 150 ms of stream inactivity so the final line of a log block appears immediately with its own logs instead of waiting for the next log entry.

## [1.7.9] - 2026-12-15

### Fixed
- **Complete Multi-Line Log Blocks After Clear**: Drained any already-queued incoming log lines in `LogViewerTab.clearLogsView()` before recording `clearedBeforeLineNumber`, and raised the per-tick flush batch limit to `5,000` lines so newly generated multi-line log blocks appear complete and in order without pre-clear fragments leaking into the cleared view.

## [1.7.8] - 2026-12-15

### Fixed
- **Updater Reliability**: Switched silent in-place updates to a dedicated `apply-update.ps1` script launched via `wscript.exe`, added exact PID wait and old-JAR cleanup, fixed `%LOCALAPPDATA%` relaunch path expansion, and cached detected release info on the **Update** button.

## [1.7.7] - 2026-12-15

### Added
- **Non-Destructive Clear & Restore**: Clicking **Clear** in `LogViewerTab` hides previous lines without deleting them from memory, and a **Restore (N)** button brings all hidden lines back in one click.

## [1.7.6] - 2026-12-08

### Added
- **Ctrl + Left Click Jump in Global Error Inbox**: Holding `Ctrl` and left-clicking any error row (including grouped `[xN]` entries) jumps directly to that error line in the logs, while a normal left click expands/collapses grouped occurrences.

## [1.7.5] - 2026-12-07

### Fixed
- **PostgreSQL 9.x Log Detection**: Updated `ServiceLogScanner` to check `major.minor` version folders (e.g., `/var/lib/pgsql/9.6/data/pg_log`) and both `log` and `pg_log` directories.

## [1.7.4] - 2026-12-07

### Added
- **Custom & Infinity Line Counts**: Made the `Lines:` box editable so any line count can be entered, and added `All (Infinity)` streaming (`tail -n +1 -F`, `journalctl --no-tail -f`, `docker logs -f`) with dynamic/unlimited buffering.
- **Expand All / Collapse All**: Added `Expand All` and `Collapse All` buttons in the Global Error Inbox header.

### Fixed
- **Legacy SSH Algorithm Negotiation**: Added `ssh-rsa` and `ssh-dss` fallback algorithms in `SshService` for older Linux servers.
- **Error Dropdown Disclosure Arrow**: Fixed double-toggle when clicking the `TreeView` disclosure arrow on grouped `[xN]` errors.

## [1.7.3] - 2026-12-07

### Improved
- **Expandable Error Occurrences Dropdown**: Clicking a repeated `[xN]` error in the Global Error Inbox now expands a dropdown listing every individual occurrence (line number, timestamp, and message); clicking any occurrence jumps directly to that exact line.

## [1.7.2] - 2026-12-07

### Added
- **Multi-Line Log Selection & Copy**: Enabled `Shift+Click` / `Ctrl+Click` / `Ctrl+A` multi-line selection, `Ctrl+C` clipboard copy, right-click context menu (Copy Selected, Copy with Line Numbers, Copy All Visible, Select All), and a **Copy** toolbar button in `LogViewerTab`.

## [1.7.1] - 2026-12-07

### Improved
- Styled active toggle buttons (`Notify`, `Store Errors`, `Errors`, `Pinned`, `Regex`, `Aa`, `Profiles`, `Files`, `Split View`, `DND`, `Full Screen`, `Starred`) in blue with white text in both Dark and Light themes.
- Moved the **Files** toggle button to the far left of the connection toolbar.
- Made the **Global Error Inbox** draggable/resizable vertically and added a **Full Screen / Restore** toggle button.

## [1.7.0] - 2026-12-07

### Added
- **Global Error Inbox & Persistence**: Aggregated **Errors (N)** drawer across all open servers and log tabs, persisted to `~/.logs-reader/error-history.json`, with Markdown **Export Report**.
- **Error Deduplication & Grouping**: Groups repeated identical errors into a single entry with `[xN]` occurrence counter and First/Last seen timestamps.
- **Click-to-Jump Notifications**: Clicking a Windows desktop toast notification brings the app to front and jumps straight to the matching server, log tab, and line.
- **Custom Alert Rules & Quiet Mode**: Added **DND** toggle and **Alerts** dialog for custom keywords, `WARN` alerts, sound chime, and suppressing toasts when already viewing the active log tab.

## [1.6.0] - 2026-12-07

### Added
- **Windows Desktop Error Notifications**: Real-time system-tray toast alerts and chime when new `ERROR` lines arrive in live logs (with per-tab `Notify` toggle, 8s rate-limiting per source, and initial-load grace window).
- **Stored Errors Drawer & Click-to-Jump**: `Store Errors` and `Errors (N)` panel toggles record `ERROR` lines per tab; clicking any stored error disables auto-scroll, scrolls directly to the line, and highlights it in the main log list.

## [1.5.5] - 2026-12-07

### Improved
- Added `<<` minimize buttons directly inside the **Server Profiles** and **Remote Files (SFTP)** panel headers (synced with the **Profiles** and **Files** toolbar toggles).

## [1.5.4] - 2026-12-07

### Added
- Added `< Back`, `Forward >`, and `Up` directory history navigation buttons plus a `..` parent directory entry in the Remote Files (SFTP) browser.

## [1.5.3] - 2026-12-07

### Fixed
- Fixed an unescaped single quote in `ServiceLogScanner` that broke the remote `sh -c` service scan script in `v1.5.2` and caused the Services bar to appear empty.

## [1.5.2] - 2026-12-07

### Added
- Added **Profiles** and **Files** toolbar toggle buttons to minimize and restore the Server Profiles and Remote Files sidebars for full-width log viewing.

### Improved
- Fast in-app updates via `LinuxLogsReader-<version>-app.zip` (~8 MB app-only payload instead of full 42 MB runtime installer), with real-time MB/percentage download progress and WMI process-exit detection.

### Fixed
- PHP log scanner now checks PHP-FPM pool configs (`/etc/php-fpm.d/*.conf`), Remi SCL paths (`/var/opt/remi/php*/log/php-fpm`), and falls back to Apache's log directory (`/var/log/httpd` or `/var/log/apache2`) for `mod_php` setups.

## [1.5.1] - 2026-12-07

### Fixed
- Added automatic `sudo` fallback (`sudo ls` / `sudo cat`) when SFTP directory listing or file download hits `Permission denied` on restricted directories such as `/var/log/httpd`, `/var/lib/pgsql/*/data/log`, and `/var/log/php-fpm`.
- Service scanner now runs with `sudo` when enabled on the server profile so restricted service log directories are detected.
- Widened the Server Profiles sidebar and prevented `+ New`, `Edit`, `Star`, and `Delete` button labels from truncating.

## [1.5.0] - 2026-12-06

### Added
- **Profile Search & Group Navigation**: Real-time search box (by name, host, user, or group), group filter dropdown, and Starred-only toggle.
- **Collapsible Profile Groups & Environment Badges**: Profiles organized in a collapsible tree with color-coded environment badges (`PROD`, `STAGING`, `DEV`).
- **Starred Favorites & Recent Sorting**: Pin favorite servers to the top and sort by most recently connected.
- **Keyboard Quick-Switcher (`Ctrl+K`)**: Fast command-palette style server switcher to connect in a new tab from the keyboard.

## [1.4.0] - 2026-12-06

### Added
- **systemd / journalctl Viewer**: List running systemd service units and stream `journalctl -u <unit> -f` directly in a log tab.
- **Compressed `.gz` Log Support**: Open rotated `.gz` log archives directly via `gzip -dc`.
- **sudo Mode**: Optional `sudo -n` support per server profile for reading restricted logs.
- **Time-Range Filter & Stack Trace Grouping**: Filter logs by `All Time`, `Last 15m`, `Last 1h`, or `Today`, and keep multi-line stack traces attached to their parent error line.
- **Live Severity Counters & Unread Error Badges**: Per-tab `ERR | WARN | INFO` counters and `[N ERR]` badges on inactive tabs.
- **SSH Jump Host (Bastion)**: Optional bastion/jump host configuration with local port forwarding in server profiles.
- **Pinned Favorite Logs & Side-by-Side Split View**: Pin favorite logs to auto-open on connect and view two log panes side-by-side.
- **Expanded Service Scanners**: Added Nginx, MySQL/MariaDB, Redis, and Docker container log detection alongside PostgreSQL, httpd, and PHP.

## [1.3.0] - 2026-12-06

### Added
- **Service Version & Log Scanner**: Automatically detects installed versions and log directories for PostgreSQL, httpd/Apache, and PHP/PHP-FPM upon connecting (and via the Scan Services button), with one-click navigation to each service's logs.

### Fixed
- Silent self-updater now runs via `wscript.exe` without opening or flashing a CMD window during update and relaunch.

## [1.2.2] - 2026-12-06

### Changed
- Moved `"Created by Nsengiyumva christophe"` attribution into the application window title bar (`Linux Logs Reader - Created by Nsengiyumva christophe`).
- Configured GitHub Release workflow to publish clean, emoji-free release notes from `CHANGELOG.md`.

## [1.2.1] - 2026-12-06

### Changed
- Added `"Created by Nsengiyumva christophe"` attribution to the application header toolbar.

## [1.2.0] - 2026-12-06

### Added
- **In-App Auto-Updater**: Checks GitHub Releases on startup and via the **Check Updates** toolbar button, downloads the latest release, applies it silently in the background, and relaunches the app automatically without manual installer clicks.

## [1.1.0] - 2026-12-06

### Added
- **Multi-Connection Support**: Open multiple simultaneous SSH/SFTP server connections in independent closable tabs (`ConnectionTab`).
- **Multi-Log Tabs**: Open and tail multiple remote log files simultaneously within each server connection (`LogViewerTab`), each with independent filters, pause/resume, and export.

## [1.0.1] - 2026-12-06

### Changed
- Added custom rounded-square app icon (`app-icon.png` / `app-icon.ico`) for the JavaFX window, `jpackage` executable, and Inno Setup installer.

## [1.0.0] - 2026-12-06

### Added
- SSH/SFTP connectivity using Password or SSH Private Key (Ed25519, RSA, ECDSA) with optional passphrase.
- Saved server connection profiles (`~/.logs-reader/profiles.json`) with optional credential persistence.
- Remote SFTP directory/file browser with directory navigation and raw file download.
- Live log tailing (`tail -n <N> -F`) with batched UI updates, Pause/Resume buffering, and Auto-scroll.
- Automatic log level detection (`ERROR`, `WARN`, `INFO`, `DEBUG`, `TRACE`, `OTHER`) with color-coded rendering.
- Real-time text/regex search filter, case-sensitivity toggle, level filter chips, and filtered log export.
- Dark and Light UI themes with one-click switching.
- Windows packaging via `jpackage` (`app-image` + portable ZIP) and Inno Setup 6 installer (`installer/LinuxLogsReader.iss`).
