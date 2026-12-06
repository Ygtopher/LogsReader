package com.logsreader.ui;

import com.logsreader.model.AuthType;
import com.logsreader.model.LogLevel;
import com.logsreader.model.LogLine;
import com.logsreader.model.RemoteFileItem;
import com.logsreader.model.ServerProfile;
import com.logsreader.service.LogFilter;
import com.logsreader.service.ProfileStore;
import com.logsreader.service.SshService;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.PasswordField;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;
import javafx.util.Duration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Main JavaFX view and controller for browsing remote Linux logs and streaming live tails.
 */
public class MainView {
    private static final int MAX_BUFFERED_LINES = 50_000;
    private static final String DARK_CSS = "/styles/dark-theme.css";
    private static final String LIGHT_CSS = "/styles/light-theme.css";

    private final BorderPane root = new BorderPane();
    private final SshService sshService = new SshService();
    private final ProfileStore profileStore = new ProfileStore();
    private final LogFilter logFilter = new LogFilter();
    private final ExecutorService executor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "logs-reader-worker");
        t.setDaemon(true);
        return t;
    });

    private final ObservableList<ServerProfile> profiles = FXCollections.observableArrayList();
    private final ObservableList<RemoteFileItem> remoteFiles = FXCollections.observableArrayList();
    private final ObservableList<LogLine> allLogLines = FXCollections.observableArrayList();
    private final FilteredList<LogLine> filteredLogLines = new FilteredList<>(allLogLines, logFilter::matches);

    private final ConcurrentLinkedQueue<String> incomingQueue = new ConcurrentLinkedQueue<>();
    private final AtomicLong lineCounter = new AtomicLong(0);

    private SshService.TailHandle activeTail;
    private boolean tailPaused = false;
    private boolean darkTheme = true;
    private String currentRemoteDir = "/var/log";
    private String activeLogFilePath = "";

    // Top bar controls
    private Label connectionBadge;
    private Button connectDisconnectBtn;
    private TextField pathField;
    private Button themeToggleBtn;

    // Sidebar controls
    private ListView<ServerProfile> profileListView;
    private ListView<RemoteFileItem> fileListView;

    // Log viewer controls
    private Label activeFileLabel;
    private ComboBox<Integer> initialLinesBox;
    private ToggleButton pauseResumeBtn;
    private CheckBox autoScrollCheck;
    private TextField searchField;
    private ToggleButton regexToggle;
    private ToggleButton caseToggle;
    private Label regexErrorLabel;
    private ListView<LogLine> logListView;
    private final Map<LogLevel, ToggleButton> levelButtons = new EnumMap<>(LogLevel.class);

    // Status bar
    private Label streamStateLabel;
    private Label lineStatsLabel;
    private Label messageLabel;

    private Timeline flushTimeline;

    public MainView() {
        buildUi();
        loadProfiles();
        startFlushTimer();
    }

    public Parent getRoot() {
        return root;
    }

    public void applyTheme(Scene scene) {
        scene.getStylesheets().clear();
        String css = darkTheme ? DARK_CSS : LIGHT_CSS;
        var resource = getClass().getResource(css);
        if (resource != null) {
            scene.getStylesheets().add(resource.toExternalForm());
        }
    }

    public void shutdown() {
        if (flushTimeline != null) {
            flushTimeline.stop();
        }
        stopActiveTail();
        sshService.close();
        executor.shutdownNow();
    }

    private void buildUi() {
        root.setTop(buildTopToolbar());
        root.setCenter(buildMainSplitPane());
        root.setBottom(buildStatusBar());
    }

    private HBox buildTopToolbar() {
        connectionBadge = new Label("Disconnected");
        connectionBadge.getStyleClass().add("status-badge-disconnected");

        connectDisconnectBtn = new Button("Connect");
        connectDisconnectBtn.getStyleClass().add("primary-button");
        connectDisconnectBtn.setOnAction(e -> {
            if (sshService.isConnected()) {
                disconnectFromServer();
            } else {
                connectSelectedProfile();
            }
        });

        Label dirLabel = new Label("Remote Path:");
        pathField = new TextField("/var/log");
        pathField.setPromptText("/var/log");
        pathField.setOnAction(e -> navigateToDirectory(pathField.getText().trim()));
        HBox.setHgrow(pathField, Priority.ALWAYS);

        Button upBtn = new Button("Up");
        upBtn.setOnAction(e -> navigateUp());

        Button goBtn = new Button("Go");
        goBtn.setOnAction(e -> navigateToDirectory(pathField.getText().trim()));

        Button refreshBtn = new Button("Refresh");
        refreshBtn.setOnAction(e -> navigateToDirectory(currentRemoteDir));

        themeToggleBtn = new Button("Light Mode");
        themeToggleBtn.setOnAction(e -> toggleTheme());

        HBox toolbar = new HBox(8,
                connectionBadge,
                connectDisconnectBtn,
                dirLabel,
                pathField,
                upBtn,
                goBtn,
                refreshBtn,
                themeToggleBtn
        );
        toolbar.setAlignment(Pos.CENTER_LEFT);
        toolbar.getStyleClass().add("toolbar-bar");
        return toolbar;
    }

    private SplitPane buildMainSplitPane() {
        VBox sidebar = buildSidebar();
        VBox logPane = buildLogViewerPane();

        SplitPane splitPane = new SplitPane(sidebar, logPane);
        splitPane.setOrientation(Orientation.HORIZONTAL);
        splitPane.setDividerPositions(0.28);
        return splitPane;
    }

    private VBox buildSidebar() {
        Label profilesHeader = new Label("SERVER PROFILES");
        profilesHeader.getStyleClass().add("section-header");

        profileListView = new ListView<>(profiles);
        profileListView.setPrefHeight(170);
        profileListView.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2 && profileListView.getSelectionModel().getSelectedItem() != null) {
                connectSelectedProfile();
            }
        });

        Button addProfileBtn = new Button("+ New");
        addProfileBtn.setOnAction(e -> addProfile());
        Button editProfileBtn = new Button("Edit");
        editProfileBtn.setOnAction(e -> editSelectedProfile());
        Button deleteProfileBtn = new Button("Delete");
        deleteProfileBtn.setOnAction(e -> deleteSelectedProfile());
        HBox profileActions = new HBox(6, addProfileBtn, editProfileBtn, deleteProfileBtn);
        profileActions.setPadding(new Insets(4, 8, 8, 8));

        Label filesHeader = new Label("REMOTE FILES (SFTP)");
        filesHeader.getStyleClass().add("section-header");

        fileListView = new ListView<>(remoteFiles);
        fileListView.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(RemoteFileItem item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setTooltip(null);
                } else {
                    String icon = item.directory() ? "[DIR] " : "      ";
                    setText(icon + item.name() + "   (" + item.formattedSize() + ")");
                    setTooltip(new Tooltip(item.fullPath() + " | " + item.permissions() + " | " + item.formattedModifiedTime()));
                }
            }
        });
        fileListView.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) {
                openSelectedRemoteItem();
            }
        });
        VBox.setVgrow(fileListView, Priority.ALWAYS);

        Button tailBtn = new Button("Tail Selected");
        tailBtn.getStyleClass().add("primary-button");
        tailBtn.setOnAction(e -> openSelectedRemoteItem());

        Button downloadBtn = new Button("Download");
        downloadBtn.setOnAction(e -> downloadSelectedFile());

        HBox fileActions = new HBox(6, tailBtn, downloadBtn);
        fileActions.setPadding(new Insets(6, 8, 8, 8));

        VBox sidebar = new VBox(profilesHeader, profileListView, profileActions, filesHeader, fileListView, fileActions);
        sidebar.getStyleClass().add("sidebar-pane");
        return sidebar;
    }

    private VBox buildLogViewerPane() {
        activeFileLabel = new Label("No log file open");
        activeFileLabel.setStyle("-fx-font-weight: bold;");

        initialLinesBox = new ComboBox<>(FXCollections.observableArrayList(100, 500, 1000, 5000));
        initialLinesBox.setValue(500);
        initialLinesBox.setTooltip(new Tooltip("Initial lines to load when tailing"));

        pauseResumeBtn = new ToggleButton("Pause");
        pauseResumeBtn.setDisable(true);
        pauseResumeBtn.setOnAction(e -> togglePauseTail());

        autoScrollCheck = new CheckBox("Auto-scroll");
        autoScrollCheck.setSelected(true);

        Button clearBtn = new Button("Clear");
        clearBtn.setOnAction(e -> clearLogs());

        Button exportBtn = new Button("Export Filtered");
        exportBtn.setOnAction(e -> exportFilteredLogs());

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox topControls = new HBox(8,
                activeFileLabel,
                spacer,
                new Label("Tail lines:"),
                initialLinesBox,
                pauseResumeBtn,
                autoScrollCheck,
                clearBtn,
                exportBtn
        );
        topControls.setAlignment(Pos.CENTER_LEFT);
        topControls.setPadding(new Insets(8, 10, 4, 10));

        searchField = new TextField();
        searchField.setPromptText("Filter logs (text or regex)...");
        searchField.textProperty().addListener((obs, oldV, newV) -> applyFilters());
        HBox.setHgrow(searchField, Priority.ALWAYS);

        regexToggle = new ToggleButton("Regex");
        regexToggle.setOnAction(e -> applyFilters());

        caseToggle = new ToggleButton("Aa");
        caseToggle.setTooltip(new Tooltip("Case sensitive"));
        caseToggle.setOnAction(e -> applyFilters());

        regexErrorLabel = new Label();
        regexErrorLabel.setStyle("-fx-text-fill: #f85149; -fx-font-size: 11px;");

        HBox searchRow = new HBox(6, searchField, regexToggle, caseToggle);
        for (LogLevel level : LogLevel.values()) {
            ToggleButton chip = new ToggleButton(level.getLabel());
            chip.setSelected(true);
            chip.getStyleClass().add("level-chip");
            chip.setOnAction(e -> {
                logFilter.setLevelEnabled(level, chip.isSelected());
                refreshFilteredView();
            });
            levelButtons.put(level, chip);
            searchRow.getChildren().add(chip);
        }
        searchRow.setAlignment(Pos.CENTER_LEFT);
        searchRow.setPadding(new Insets(4, 10, 6, 10));

        logListView = new ListView<>(filteredLogLines);
        logListView.getStyleClass().add("log-list");
        logListView.setCellFactory(lv -> new LogLineCell());
        VBox.setVgrow(logListView, Priority.ALWAYS);

        return new VBox(topControls, searchRow, regexErrorLabel, logListView);
    }

    private HBox buildStatusBar() {
        streamStateLabel = new Label("IDLE");
        streamStateLabel.setStyle("-fx-font-weight: bold;");

        lineStatsLabel = new Label("Lines: 0 / 0");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        messageLabel = new Label("Ready");

        HBox statusBar = new HBox(12, streamStateLabel, lineStatsLabel, spacer, messageLabel);
        statusBar.setAlignment(Pos.CENTER_LEFT);
        statusBar.getStyleClass().add("status-bar");
        return statusBar;
    }

    private void startFlushTimer() {
        flushTimeline = new Timeline(new KeyFrame(Duration.millis(80), e -> flushIncomingLines()));
        flushTimeline.setCycleCount(Timeline.INDEFINITE);
        flushTimeline.play();
    }

    private void flushIncomingLines() {
        if (tailPaused || incomingQueue.isEmpty()) {
            return;
        }
        List<LogLine> batch = new ArrayList<>();
        String raw;
        int count = 0;
        while (count < 500 && (raw = incomingQueue.poll()) != null) {
            batch.add(LogLine.of(lineCounter.incrementAndGet(), raw));
            count++;
        }
        if (batch.isEmpty()) {
            return;
        }
        allLogLines.addAll(batch);
        if (allLogLines.size() > MAX_BUFFERED_LINES) {
            int excess = allLogLines.size() - MAX_BUFFERED_LINES;
            allLogLines.remove(0, excess);
        }
        updateLineStats();
        if (autoScrollCheck.isSelected() && !filteredLogLines.isEmpty()) {
            logListView.scrollTo(filteredLogLines.size() - 1);
        }
    }

    private void loadProfiles() {
        try {
            profiles.setAll(profileStore.load());
        } catch (IOException ex) {
            setStatusMessage("Failed to load profiles: " + ex.getMessage());
        }
    }

    private void saveProfiles() {
        try {
            profileStore.save(profiles);
        } catch (IOException ex) {
            showError("Save Profiles Error", ex.getMessage());
        }
    }

    private void addProfile() {
        ProfileDialog dialog = new ProfileDialog(getWindow(), null);
        dialog.showAndWait().ifPresent(profile -> {
            profiles.add(profile);
            profileListView.getSelectionModel().select(profile);
            saveProfiles();
        });
    }

    private void editSelectedProfile() {
        ServerProfile selected = profileListView.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        ProfileDialog dialog = new ProfileDialog(getWindow(), selected);
        dialog.showAndWait().ifPresent(updated -> {
            profileListView.refresh();
            saveProfiles();
        });
    }

    private void deleteSelectedProfile() {
        ServerProfile selected = profileListView.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION,
                "Delete profile '" + selected + "'?", ButtonType.YES, ButtonType.NO);
        confirm.initOwner(getWindow());
        confirm.showAndWait().ifPresent(btn -> {
            if (btn == ButtonType.YES) {
                profiles.remove(selected);
                saveProfiles();
            }
        });
    }

    private void connectSelectedProfile() {
        ServerProfile selected = profileListView.getSelectionModel().getSelectedItem();
        if (selected == null) {
            showError("No Profile Selected", "Create or select a server profile first.");
            return;
        }
        if (!promptMissingSecretIfNeeded(selected)) {
            return;
        }

        setConnectionBadge("Connecting...", "status-badge-connecting");
        connectDisconnectBtn.setDisable(true);
        setStatusMessage("Connecting to " + selected.getHost() + "...");

        executor.submit(() -> {
            try {
                sshService.connect(selected);
                String startDir = selected.getDefaultLogPath();
                List<RemoteFileItem> items = sshService.listDirectory(startDir);
                Platform.runLater(() -> {
                    currentRemoteDir = startDir;
                    pathField.setText(startDir);
                    remoteFiles.setAll(items);
                    setConnectionBadge("Connected: " + selected.getUsername() + "@" + selected.getHost(), "status-badge-connected");
                    connectDisconnectBtn.setText("Disconnect");
                    connectDisconnectBtn.getStyleClass().setAll("button", "danger-button");
                    connectDisconnectBtn.setDisable(false);
                    setStatusMessage("Connected. Listed " + items.size() + " items in " + startDir);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    setConnectionBadge("Disconnected", "status-badge-disconnected");
                    connectDisconnectBtn.setText("Connect");
                    connectDisconnectBtn.getStyleClass().setAll("button", "primary-button");
                    connectDisconnectBtn.setDisable(false);
                    setStatusMessage("Connection failed.");
                    showError("SSH Connection Failed", ex.getMessage());
                });
            }
        });
    }

    private boolean promptMissingSecretIfNeeded(ServerProfile profile) {
        if (profile.getAuthType() == AuthType.PASSWORD && profile.getPassword().isEmpty()) {
            Optional<String> secret = promptSecret("SSH Password",
                    "Enter password for " + profile.getUsername() + "@" + profile.getHost());
            if (secret.isEmpty()) {
                return false;
            }
            profile.setPassword(secret.get());
        }
        return true;
    }

    private Optional<String> promptSecret(String title, String header) {
        javafx.scene.control.Dialog<String> dialog = new javafx.scene.control.Dialog<>();
        dialog.initOwner(getWindow());
        dialog.setTitle(title);
        dialog.setHeaderText(header);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);

        PasswordField pf = new PasswordField();
        pf.setPromptText("Enter password");
        VBox box = new VBox(8, pf);
        box.setPadding(new Insets(12));
        dialog.getDialogPane().setContent(box);
        Platform.runLater(pf::requestFocus);

        dialog.setResultConverter(btn -> btn == ButtonType.OK ? pf.getText() : null);
        return dialog.showAndWait();
    }

    private void disconnectFromServer() {
        stopActiveTail();
        sshService.disconnect();
        remoteFiles.clear();
        setConnectionBadge("Disconnected", "status-badge-disconnected");
        connectDisconnectBtn.setText("Connect");
        connectDisconnectBtn.getStyleClass().setAll("button", "primary-button");
        streamStateLabel.setText("IDLE");
        setStatusMessage("Disconnected.");
    }

    private void navigateToDirectory(String targetDir) {
        if (!sshService.isConnected()) {
            setStatusMessage("Connect to a server first.");
            return;
        }
        String cleanDir = (targetDir == null || targetDir.isBlank()) ? "/" : targetDir;
        setStatusMessage("Listing " + cleanDir + "...");
        executor.submit(() -> {
            try {
                List<RemoteFileItem> items = sshService.listDirectory(cleanDir);
                Platform.runLater(() -> {
                    currentRemoteDir = cleanDir;
                    pathField.setText(cleanDir);
                    remoteFiles.setAll(items);
                    setStatusMessage("Loaded " + items.size() + " items from " + cleanDir);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> showError("SFTP Error", ex.getMessage()));
            }
        });
    }

    private void navigateUp() {
        if ("/".equals(currentRemoteDir) || currentRemoteDir.isBlank()) {
            return;
        }
        String trimmed = currentRemoteDir.endsWith("/")
                ? currentRemoteDir.substring(0, currentRemoteDir.length() - 1)
                : currentRemoteDir;
        int idx = trimmed.lastIndexOf('/');
        String parent = idx <= 0 ? "/" : trimmed.substring(0, idx);
        navigateToDirectory(parent);
    }

    private void openSelectedRemoteItem() {
        RemoteFileItem item = fileListView.getSelectionModel().getSelectedItem();
        if (item == null) {
            return;
        }
        if (item.directory()) {
            navigateToDirectory(item.fullPath());
        } else {
            startTailingFile(item.fullPath());
        }
    }

    private void startTailingFile(String remoteFilePath) {
        if (!sshService.isConnected()) {
            return;
        }
        stopActiveTail();
        clearLogs();

        activeLogFilePath = remoteFilePath;
        activeFileLabel.setText(remoteFilePath);
        tailPaused = false;
        pauseResumeBtn.setSelected(false);
        pauseResumeBtn.setText("Pause");
        pauseResumeBtn.setDisable(false);
        streamStateLabel.setText("LIVE");

        int initialLines = initialLinesBox.getValue() != null ? initialLinesBox.getValue() : 500;
        setStatusMessage("Streaming " + remoteFilePath + "...");

        try {
            activeTail = sshService.startTail(
                    remoteFilePath,
                    initialLines,
                    incomingQueue::offer,
                    err -> Platform.runLater(() -> {
                        streamStateLabel.setText("ERROR");
                        setStatusMessage("Tail error: " + err.getMessage());
                    }),
                    () -> Platform.runLater(() -> {
                        if (!tailPaused) {
                            streamStateLabel.setText("ENDED");
                        }
                    })
            );
        } catch (Exception ex) {
            streamStateLabel.setText("ERROR");
            showError("Failed to Start Tail", ex.getMessage());
        }
    }

    private void stopActiveTail() {
        if (activeTail != null) {
            activeTail.stop();
            activeTail = null;
        }
        incomingQueue.clear();
        pauseResumeBtn.setDisable(true);
    }

    private void togglePauseTail() {
        tailPaused = pauseResumeBtn.isSelected();
        pauseResumeBtn.setText(tailPaused ? "Resume" : "Pause");
        streamStateLabel.setText(tailPaused ? "PAUSED" : "LIVE");
        setStatusMessage(tailPaused ? "Live tail paused (buffering incoming lines)." : "Live tail resumed.");
    }

    private void downloadSelectedFile() {
        RemoteFileItem item = fileListView.getSelectionModel().getSelectedItem();
        if (item == null || item.directory()) {
            showError("Select a File", "Please select a remote file (not a directory) to download.");
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Download Remote Log");
        chooser.setInitialFileName(item.name());
        File dest = chooser.showSaveDialog(getWindow());
        if (dest == null) {
            return;
        }
        setStatusMessage("Downloading " + item.name() + "...");
        executor.submit(() -> {
            try {
                sshService.downloadFile(item.fullPath(), dest.toPath());
                Platform.runLater(() -> setStatusMessage("Downloaded to " + dest.getAbsolutePath()));
            } catch (Exception ex) {
                Platform.runLater(() -> showError("Download Failed", ex.getMessage()));
            }
        });
    }

    private void exportFilteredLogs() {
        if (filteredLogLines.isEmpty()) {
            showError("Nothing to Export", "There are no visible log lines to export.");
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Export Filtered Logs");
        String baseName = activeLogFilePath.isEmpty() ? "filtered-logs.txt" : new File(activeLogFilePath).getName() + ".filtered.log";
        chooser.setInitialFileName(baseName);
        File dest = chooser.showSaveDialog(getWindow());
        if (dest == null) {
            return;
        }
        List<String> lines = filteredLogLines.stream().map(LogLine::rawText).toList();
        try {
            Files.write(dest.toPath(), lines, StandardCharsets.UTF_8);
            setStatusMessage("Exported " + lines.size() + " lines to " + dest.getAbsolutePath());
        } catch (IOException ex) {
            showError("Export Failed", ex.getMessage());
        }
    }

    private void applyFilters() {
        logFilter.setQuery(searchField.getText(), regexToggle.isSelected(), caseToggle.isSelected());
        String error = logFilter.getPatternError();
        if (error != null) {
            regexErrorLabel.setText("Invalid regex: " + error);
            if (!searchField.getStyleClass().contains("regex-error")) {
                searchField.getStyleClass().add("regex-error");
            }
        } else {
            regexErrorLabel.setText("");
            searchField.getStyleClass().remove("regex-error");
        }
        refreshFilteredView();
    }

    private void refreshFilteredView() {
        filteredLogLines.setPredicate(logFilter::matches);
        updateLineStats();
    }

    private void clearLogs() {
        incomingQueue.clear();
        allLogLines.clear();
        lineCounter.set(0);
        updateLineStats();
    }

    private void updateLineStats() {
        lineStatsLabel.setText("Lines: " + filteredLogLines.size() + " / " + allLogLines.size());
    }

    private void toggleTheme() {
        darkTheme = !darkTheme;
        themeToggleBtn.setText(darkTheme ? "Light Mode" : "Dark Mode");
        if (root.getScene() != null) {
            applyTheme(root.getScene());
        }
    }

    private void setConnectionBadge(String text, String styleClass) {
        connectionBadge.setText(text);
        connectionBadge.getStyleClass().setAll(styleClass);
    }

    private void setStatusMessage(String msg) {
        messageLabel.setText(msg);
    }

    private void showError(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.ERROR, message == null ? "Unknown error" : message, ButtonType.OK);
        alert.initOwner(getWindow());
        alert.setTitle(title);
        alert.setHeaderText(title);
        alert.showAndWait();
    }

    private Window getWindow() {
        return root.getScene() != null ? root.getScene().getWindow() : null;
    }

    /**
     * Virtualized cell rendering line number + color-coded log line.
     */
    private static final class LogLineCell extends ListCell<LogLine> {
        private final Label lineNumLabel = new Label();
        private final Label textLabel = new Label();
        private final HBox row = new HBox(10, lineNumLabel, textLabel);

        private LogLineCell() {
            lineNumLabel.getStyleClass().add("log-line-num");
            lineNumLabel.setMinWidth(52);
            lineNumLabel.setAlignment(Pos.CENTER_RIGHT);
            row.setAlignment(Pos.CENTER_LEFT);
        }

        @Override
        protected void updateItem(LogLine item, boolean empty) {
            super.updateItem(item, empty);
            if (empty || item == null) {
                setGraphic(null);
                setText(null);
            } else {
                lineNumLabel.setText(String.valueOf(item.lineNumber()));
                textLabel.setText(item.rawText());
                textLabel.getStyleClass().setAll(styleForLevel(item.level()));
                setGraphic(row);
            }
        }

        private static String styleForLevel(LogLevel level) {
            return switch (level) {
                case ERROR -> "log-error";
                case WARN -> "log-warn";
                case INFO -> "log-info";
                case DEBUG -> "log-debug";
                case TRACE -> "log-trace";
                case OTHER -> "log-other";
            };
        }
    }
}
