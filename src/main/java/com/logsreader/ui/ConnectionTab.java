package com.logsreader.ui;

import com.logsreader.model.DetectedService;
import com.logsreader.model.RemoteFileItem;
import com.logsreader.model.ServerProfile;
import com.logsreader.model.ServiceType;
import com.logsreader.service.ErrorInboxService;
import com.logsreader.service.NotificationService;
import com.logsreader.service.ServiceLogScanner;
import com.logsreader.service.SshService;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ChoiceDialog;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Separator;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

/**
 * Represents one active SSH/SFTP connection with its own remote file browser, service scanner,
 * systemd/Docker log pickers, pinned favorites, and side-by-side {@link LogViewerTab}s.
 */
public class ConnectionTab extends Tab {
    private final String connectionId = UUID.randomUUID().toString();
    private final String serverLabel;
    private final ServerProfile profile;
    private final ExecutorService executor;
    private final NotificationService notificationService;
    private final ErrorInboxService errorInboxService;
    private final Consumer<ServerProfile> onProfileChanged;
    private final ObservableList<ServerProfile.SavedDirectory> savedDirectories;
    private final Runnable onSavedDirectoriesChanged;
    private final ListChangeListener<ServerProfile.SavedDirectory> savedDirectoriesListener;
    private final SshService sshService = new SshService();
    private final ServiceLogScanner serviceScanner = new ServiceLogScanner();
    private final ObservableList<RemoteFileItem> remoteFiles = FXCollections.observableArrayList();
    private final FilteredList<RemoteFileItem> filteredRemoteFiles = new FilteredList<>(remoteFiles, item -> true);

    private String currentRemoteDir;
    private final Deque<String> backHistory = new ArrayDeque<>();
    private final Deque<String> forwardHistory = new ArrayDeque<>();
    private List<DetectedService> lastDetectedServices = List.of();
    private Label statusBadge;
    private Button reconnectBtn;
    private Button backBtn;
    private Button forwardBtn;
    private Button scanServicesBtn;
    private Button systemdBtn;
    private Button dockerBtn;
    private Button healthBtn;
    private ToggleButton filesPanelToggle;
    private ToggleButton splitViewToggle;
    private HBox servicesBar;
    private TextField pathField;
    private TextField fileSearchField;
    private SplitPane mainSplitPane;
    private VBox filePane;
    private ListView<RemoteFileItem> fileListView;
    private SplitPane logsSplitPane;
    private TabPane primaryLogsTabPane;
    private TabPane secondaryLogsTabPane;
    private Label emptyLogsPlaceholder;
    private Label messageLabel;

    public ConnectionTab(
            ServerProfile profile,
            ExecutorService executor,
            NotificationService notificationService,
            ErrorInboxService errorInboxService,
            Consumer<ServerProfile> onProfileChanged,
            ObservableList<ServerProfile.SavedDirectory> savedDirectories,
            Runnable onSavedDirectoriesChanged
    ) {
        this.profile = profile;
        this.executor = executor;
        this.notificationService = notificationService;
        this.errorInboxService = errorInboxService;
        this.onProfileChanged = onProfileChanged;
        this.savedDirectories = savedDirectories != null ? savedDirectories : FXCollections.observableArrayList();
        this.onSavedDirectoriesChanged = onSavedDirectoriesChanged;
        this.currentRemoteDir = profile.getDefaultLogPath();
        this.savedDirectoriesListener = c -> Platform.runLater(() -> renderServicesBar(null));
        this.savedDirectories.addListener(this.savedDirectoriesListener);

        String title = (profile.getName() != null && !profile.getName().isBlank())
                ? profile.getName()
                : profile.getUsername() + "@" + profile.getHost();
        this.serverLabel = title;
        setText(title);
        setTooltip(new Tooltip(profile.getUsername() + "@" + profile.getHost() + ":" + profile.getPort()));
        setClosable(true);

        setContent(buildContent());
        setOnClosed(e -> dispose());

        connectAsync();
    }

    public String getConnectionId() {
        return connectionId;
    }

    public boolean focusAndJumpToLine(String sourceKey, long lineNumber) {
        for (TabPane pane : List.of(primaryLogsTabPane, secondaryLogsTabPane)) {
            for (Tab tab : pane.getTabs()) {
                if (tab instanceof LogViewerTab logTab && sourceKey.equals(logTab.getTargetKey())) {
                    pane.getSelectionModel().select(logTab);
                    if (lineNumber > 0) {
                        logTab.jumpToLineNumber(lineNumber);
                    }
                    return true;
                }
            }
        }
        return false;
    }

    public void dispose() {
        savedDirectories.removeListener(savedDirectoriesListener);
        disposeTabPane(primaryLogsTabPane);
        disposeTabPane(secondaryLogsTabPane);
        sshService.disconnect();
    }

    private void disposeTabPane(TabPane pane) {
        if (pane != null) {
            for (Tab tab : List.copyOf(pane.getTabs())) {
                if (tab instanceof LogViewerTab logTab) {
                    logTab.dispose();
                }
            }
            pane.getTabs().clear();
        }
    }

    private BorderPane buildContent() {
        statusBadge = new Label("Connecting...");
        statusBadge.getStyleClass().add("status-badge-connecting");

        reconnectBtn = new Button("Disconnect");
        reconnectBtn.getStyleClass().add("danger-button");
        reconnectBtn.setOnAction(e -> {
            if (sshService.isConnected()) {
                disconnect();
            } else {
                connectAsync();
            }
        });

        pathField = new TextField(currentRemoteDir);
        pathField.setPromptText("/var/log");
        pathField.setOnAction(e -> navigateToDirectory(pathField.getText().trim()));
        HBox.setHgrow(pathField, Priority.ALWAYS);

        Button upBtn = new Button("Up");
        upBtn.setOnAction(e -> navigateUp());

        Button goBtn = new Button("Go");
        goBtn.setOnAction(e -> navigateToDirectory(pathField.getText().trim()));

        Button refreshBtn = new Button("Refresh");
        refreshBtn.setOnAction(e -> navigateToDirectory(currentRemoteDir));

        scanServicesBtn = new Button("Scan Services");
        scanServicesBtn.setDisable(true);
        scanServicesBtn.setTooltip(new Tooltip("Detect PostgreSQL, httpd, PHP, Nginx, MySQL, Redis, Docker"));
        scanServicesBtn.setOnAction(e -> scanServicesAsync());

        systemdBtn = new Button("systemd");
        systemdBtn.setDisable(true);
        systemdBtn.setTooltip(new Tooltip("Stream journalctl logs for a running systemd service"));
        systemdBtn.setOnAction(e -> pickAndOpenSystemdUnit());

        dockerBtn = new Button("Docker");
        dockerBtn.setDisable(true);
        dockerBtn.setTooltip(new Tooltip("Stream docker logs for a running container"));
        dockerBtn.setOnAction(e -> pickAndOpenDockerContainer());

        healthBtn = new Button("Server Health");
        healthBtn.setDisable(true);
        healthBtn.setTooltip(new Tooltip("Inspect CPU, RAM, disk, PostgreSQL queries, and run safe server optimizations"));
        healthBtn.setOnAction(e -> openServerHealthWindow());

        splitViewToggle = new ToggleButton("Split View");
        splitViewToggle.setTooltip(new Tooltip("Show two log tab panes side-by-side"));
        splitViewToggle.setOnAction(e -> updateSplitView());

        filesPanelToggle = new ToggleButton("Files");
        filesPanelToggle.setSelected(true);
        filesPanelToggle.setTooltip(new Tooltip("Show or minimize the Remote Files (SFTP) panel"));
        filesPanelToggle.setOnAction(e -> setFilesPanelVisible(filesPanelToggle.isSelected()));

        HBox topBar = new HBox(6, filesPanelToggle, statusBadge, reconnectBtn, new Label("Path:"), pathField,
                upBtn, goBtn, refreshBtn, scanServicesBtn, systemdBtn, dockerBtn, healthBtn, splitViewToggle);
        topBar.setAlignment(Pos.CENTER_LEFT);
        topBar.getStyleClass().add("toolbar-bar");

        servicesBar = new HBox(8);
        servicesBar.setAlignment(Pos.CENTER_LEFT);
        servicesBar.getStyleClass().add("toolbar-bar");
        servicesBar.setPadding(new Insets(4, 12, 6, 12));
        renderServicesBar("Services: (connect to scan PostgreSQL, httpd, PHP, Nginx, MySQL, Redis, Docker)");

        VBox headerBox = new VBox(topBar, servicesBar);

        Label filesHeader = new Label("REMOTE FILES (SFTP)");
        filesHeader.getStyleClass().add("section-header");

        Button hideFilesBtn = new Button("<<");
        hideFilesBtn.setTooltip(new Tooltip("Minimize Remote Files panel"));
        hideFilesBtn.setOnAction(e -> {
            filesPanelToggle.setSelected(false);
            setFilesPanelVisible(false);
        });

        javafx.scene.layout.Region filesHeaderSpacer = new javafx.scene.layout.Region();
        HBox.setHgrow(filesHeaderSpacer, Priority.ALWAYS);
        HBox filesHeaderRow = new HBox(6, filesHeader, filesHeaderSpacer, hideFilesBtn);
        filesHeaderRow.setAlignment(Pos.CENTER_LEFT);
        filesHeaderRow.setPadding(new Insets(4, 8, 2, 0));

        backBtn = new Button("< Back");
        backBtn.setDisable(true);
        backBtn.setTooltip(new Tooltip("Go back to previous directory"));
        backBtn.setOnAction(e -> navigateBack());

        forwardBtn = new Button("Forward >");
        forwardBtn.setDisable(true);
        forwardBtn.setTooltip(new Tooltip("Go forward to next directory"));
        forwardBtn.setOnAction(e -> navigateForward());

        Button filesUpBtn = new Button("Up");
        filesUpBtn.setTooltip(new Tooltip("Go to parent directory"));
        filesUpBtn.setOnAction(e -> navigateUp());

        HBox filesNavBar = new HBox(6, backBtn, forwardBtn, filesUpBtn);
        filesNavBar.setAlignment(Pos.CENTER_LEFT);
        filesNavBar.setPadding(new Insets(0, 8, 6, 8));

        fileSearchField = new TextField();
        fileSearchField.setPromptText("Search files or folders...");
        fileSearchField.textProperty().addListener((obs, oldV, newV) -> applyRemoteFileFilter(newV));
        HBox.setHgrow(fileSearchField, Priority.ALWAYS);

        Button clearFileSearchBtn = new Button("Clear");
        clearFileSearchBtn.setTooltip(new Tooltip("Clear file search filter"));
        clearFileSearchBtn.setOnAction(e -> fileSearchField.clear());

        HBox fileSearchRow = new HBox(6, fileSearchField, clearFileSearchBtn);
        fileSearchRow.setAlignment(Pos.CENTER_LEFT);
        fileSearchRow.setPadding(new Insets(0, 8, 6, 8));

        fileListView = new ListView<>(filteredRemoteFiles);
        fileListView.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(RemoteFileItem item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setTooltip(null);
                } else {
                    String icon = item.directory() ? "[DIR] " : (item.name().endsWith(".gz") ? "[GZ]  " : "      ");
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

        MenuItem openMenu = new MenuItem("Open Log Tab");
        openMenu.setOnAction(e -> openSelectedRemoteItem());
        MenuItem editMenu = new MenuItem("Edit File (New Window)");
        editMenu.setOnAction(e -> openSelectedRemoteFileInEditor());
        MenuItem runScriptMenu = new MenuItem("Run Script (.sh)");
        runScriptMenu.setOnAction(e -> runSelectedShellScript());
        MenuItem downloadMenu = new MenuItem("Download");
        downloadMenu.setOnAction(e -> downloadSelectedFile());
        ContextMenu fileContextMenu = new ContextMenu(openMenu, editMenu, runScriptMenu, downloadMenu);
        fileContextMenu.setOnShowing(e -> {
            RemoteFileItem sel = fileListView.getSelectionModel().getSelectedItem();
            boolean isSh = sel != null && !sel.directory() && sel.name().endsWith(".sh");
            runScriptMenu.setDisable(!isSh);
            editMenu.setDisable(sel == null || sel.directory() || sel.name().endsWith(".gz"));
        });
        fileListView.setContextMenu(fileContextMenu);

        VBox.setVgrow(fileListView, Priority.ALWAYS);

        Button openTabBtn = new Button("Open Log Tab");
        openTabBtn.getStyleClass().add("primary-button");
        openTabBtn.setOnAction(e -> openSelectedRemoteItem());

        Button editFileBtn = new Button("Edit");
        editFileBtn.setTooltip(new Tooltip("Edit selected remote file in a separate window"));
        editFileBtn.setOnAction(e -> openSelectedRemoteFileInEditor());

        Button runScriptBtn = new Button("Run .sh");
        runScriptBtn.setTooltip(new Tooltip("Execute selected .sh script over SSH"));
        runScriptBtn.setDisable(true);
        runScriptBtn.setOnAction(e -> runSelectedShellScript());

        fileListView.getSelectionModel().selectedItemProperty().addListener((obs, oldItem, newItem) -> {
            boolean isSh = newItem != null && !newItem.directory() && newItem.name().endsWith(".sh");
            runScriptBtn.setDisable(!isSh);
        });

        Button downloadBtn = new Button("Download");
        downloadBtn.setOnAction(e -> downloadSelectedFile());

        HBox fileActions = new HBox(6, openTabBtn, editFileBtn, runScriptBtn, downloadBtn);
        fileActions.setPadding(new Insets(6, 8, 8, 8));

        filePane = new VBox(filesHeaderRow, filesNavBar, fileSearchRow, fileListView, fileActions);
        filePane.getStyleClass().add("sidebar-pane");

        primaryLogsTabPane = new TabPane();
        primaryLogsTabPane.setTabClosingPolicy(TabPane.TabClosingPolicy.ALL_TABS);

        secondaryLogsTabPane = new TabPane();
        secondaryLogsTabPane.setTabClosingPolicy(TabPane.TabClosingPolicy.ALL_TABS);

        emptyLogsPlaceholder = new Label("Double-click any log file (including .gz) on the left, or use systemd / Docker above.");
        emptyLogsPlaceholder.setStyle("-fx-text-fill: #8b949e; -fx-text-alignment: center;");
        ListChangeListener<Tab> emptyListener = c -> updateEmptyPlaceholder();
        primaryLogsTabPane.getTabs().addListener(emptyListener);
        secondaryLogsTabPane.getTabs().addListener(emptyListener);

        logsSplitPane = new SplitPane(primaryLogsTabPane);
        logsSplitPane.setOrientation(Orientation.HORIZONTAL);

        StackPane logsArea = new StackPane(logsSplitPane, emptyLogsPlaceholder);

        mainSplitPane = new SplitPane(filePane, logsArea);
        mainSplitPane.setOrientation(Orientation.HORIZONTAL);
        mainSplitPane.setDividerPositions(0.25);

        messageLabel = new Label("Connecting to " + profile.getHost() + "...");
        HBox statusBar = new HBox(messageLabel);
        statusBar.getStyleClass().add("status-bar");

        BorderPane container = new BorderPane();
        container.setTop(headerBox);
        container.setCenter(mainSplitPane);
        container.setBottom(statusBar);
        return container;
    }

    private void setFilesPanelVisible(boolean visible) {
        if (visible) {
            if (!mainSplitPane.getItems().contains(filePane)) {
                mainSplitPane.getItems().add(0, filePane);
                mainSplitPane.setDividerPositions(0.25);
            }
        } else {
            mainSplitPane.getItems().remove(filePane);
        }
    }

    private void updateEmptyPlaceholder() {
        boolean empty = primaryLogsTabPane.getTabs().isEmpty() && secondaryLogsTabPane.getTabs().isEmpty();
        emptyLogsPlaceholder.setVisible(empty);
    }

    private void updateSplitView() {
        boolean split = splitViewToggle.isSelected();
        if (split) {
            if (!logsSplitPane.getItems().contains(secondaryLogsTabPane)) {
                logsSplitPane.getItems().add(secondaryLogsTabPane);
                logsSplitPane.setDividerPositions(0.5);
            }
        } else {
            List<Tab> moveBack = List.copyOf(secondaryLogsTabPane.getTabs());
            secondaryLogsTabPane.getTabs().clear();
            primaryLogsTabPane.getTabs().addAll(moveBack);
            logsSplitPane.getItems().remove(secondaryLogsTabPane);
        }
    }

    private void moveTabBetweenPanes(LogViewerTab tab) {
        if (primaryLogsTabPane.getTabs().contains(tab)) {
            if (!splitViewToggle.isSelected()) {
                splitViewToggle.setSelected(true);
                updateSplitView();
            }
            primaryLogsTabPane.getTabs().remove(tab);
            secondaryLogsTabPane.getTabs().add(tab);
            secondaryLogsTabPane.getSelectionModel().select(tab);
        } else if (secondaryLogsTabPane.getTabs().contains(tab)) {
            secondaryLogsTabPane.getTabs().remove(tab);
            primaryLogsTabPane.getTabs().add(tab);
            primaryLogsTabPane.getSelectionModel().select(tab);
        }
    }

    private void connectAsync() {
        setBadge("Connecting...", "status-badge-connecting");
        reconnectBtn.setDisable(true);
        messageLabel.setText("Connecting to " + profile.getHost() + "...");

        executor.submit(() -> {
            try {
                sshService.connect(profile, this::promptTwoFactorOnFxThread);
                List<RemoteFileItem> items = sshService.listDirectory(currentRemoteDir);
                Platform.runLater(() -> {
                    pathField.setText(currentRemoteDir);
                    updateRemoteFilesList(currentRemoteDir, items);
                    setBadge("Connected: " + profile.getUsername() + "@" + profile.getHost(), "status-badge-connected");
                    reconnectBtn.setText("Disconnect");
                    reconnectBtn.getStyleClass().setAll("button", "danger-button");
                    reconnectBtn.setDisable(false);
                    scanServicesBtn.setDisable(false);
                    systemdBtn.setDisable(false);
                    dockerBtn.setDisable(false);
                    healthBtn.setDisable(false);
                    messageLabel.setText("Connected. Listed " + items.size() + " items in " + currentRemoteDir);
                    scanServicesAsync();
                    openPinnedFavorites();
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    setBadge("Disconnected", "status-badge-disconnected");
                    reconnectBtn.setText("Reconnect");
                    reconnectBtn.getStyleClass().setAll("button", "primary-button");
                    reconnectBtn.setDisable(false);
                    messageLabel.setText("Connection failed: " + ex.getMessage());
                    showError("SSH Connection Failed", ex.getMessage());
                });
            }
        });
    }

    private String promptTwoFactorOnFxThread(String targetLabel, String instruction, String promptText, boolean echo) {
        CompletableFuture<String> future = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                Dialog<String> dialog = new Dialog<>();
                dialog.initOwner(getWindow());
                dialog.setTitle("2FA / Verification Code");
                dialog.setHeaderText("Authentication required for " + targetLabel);

                ButtonType connectType = new ButtonType("Submit", ButtonBar.ButtonData.OK_DONE);
                dialog.getDialogPane().getButtonTypes().addAll(connectType, ButtonType.CANCEL);

                boolean looksLike2fa = promptText != null && (promptText.toLowerCase().contains("code")
                        || promptText.toLowerCase().contains("otp")
                        || promptText.toLowerCase().contains("token")
                        || promptText.toLowerCase().contains("verification")
                        || promptText.toLowerCase().contains("2fa"));
                javafx.scene.control.TextInputControl inputField = (echo || looksLike2fa)
                        ? new TextField()
                        : new javafx.scene.control.PasswordField();
                inputField.setPromptText("Enter verification code...");
                inputField.setPrefWidth(280);

                GridPane grid = new GridPane();
                grid.setHgap(10);
                grid.setVgap(8);
                grid.setPadding(new Insets(12));
                int row = 0;
                if (instruction != null && !instruction.isBlank()) {
                    grid.add(new Label(instruction.trim()), 0, row++, 2, 1);
                }
                grid.add(new Label(promptText == null || promptText.isBlank() ? "Code:" : promptText.trim()), 0, row);
                grid.add(inputField, 1, row);
                dialog.getDialogPane().setContent(grid);

                dialog.setResultConverter(btn -> btn == connectType ? inputField.getText().trim() : null);
                Platform.runLater(inputField::requestFocus);
                future.complete(dialog.showAndWait().orElse(null));
            } catch (Exception ex) {
                future.completeExceptionally(ex);
            }
        });
        try {
            return future.get();
        } catch (Exception ex) {
            return null;
        }
    }

    private void openPinnedFavorites() {
        for (String pinnedPath : profile.getPinnedLogPaths()) {
            openStreamInTab(LogViewerTab.StreamMode.FILE, pinnedPath);
        }
    }

    private void disconnect() {
        dispose();
        remoteFiles.clear();
        setBadge("Disconnected", "status-badge-disconnected");
        reconnectBtn.setText("Reconnect");
        reconnectBtn.getStyleClass().setAll("button", "primary-button");
        scanServicesBtn.setDisable(true);
        systemdBtn.setDisable(true);
        dockerBtn.setDisable(true);
        healthBtn.setDisable(true);
        lastDetectedServices = List.of();
        renderServicesBar("Services: (disconnected)");
        messageLabel.setText("Disconnected.");
    }

    private void openServerHealthWindow() {
        if (!sshService.isConnected()) {
            showError("Not Connected", "Connect to the server first.");
            return;
        }
        new ServerHealthWindow(getWindow(), sshService, executor, serverLabel).openAndRefresh();
    }

    private void scanServicesAsync() {
        if (!sshService.isConnected()) {
            return;
        }
        scanServicesBtn.setDisable(true);
        servicesBar.getChildren().setAll(new Label("Scanning services and log paths..."));

        executor.submit(() -> {
            try {
                List<DetectedService> detected = serviceScanner.scan(sshService);
                Platform.runLater(() -> {
                    scanServicesBtn.setDisable(false);
                    renderDetectedServices(detected);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    scanServicesBtn.setDisable(false);
                    servicesBar.getChildren().setAll(new Label("Service scan failed: " + ex.getMessage()));
                });
            }
        });
    }

    private void renderDetectedServices(List<DetectedService> detected) {
        this.lastDetectedServices = detected == null ? List.of() : List.copyOf(detected);
        renderServicesBar(null);
    }

    private void renderServicesBar(String statusText) {
        servicesBar.getChildren().clear();
        if (lastDetectedServices.isEmpty()) {
            servicesBar.getChildren().add(new Label(statusText != null
                    ? statusText
                    : "Services: (connect to scan PostgreSQL, httpd, PHP, Nginx, MySQL, Redis, Docker)"));
        } else {
            servicesBar.getChildren().add(new Label("Services:"));
            for (DetectedService svc : lastDetectedServices) {
                Button chip = new Button(svc.summaryLabel());
                boolean isDocker = svc.type() == ServiceType.DOCKER && svc.installed();
                boolean hasDir = svc.logDirectory() != null && !svc.logDirectory().isBlank();
                chip.setDisable(!hasDir && !isDocker);
                if (isDocker) {
                    String hint = svc.logFiles().isEmpty()
                            ? "No running containers"
                            : "Containers: " + String.join(", ", svc.logFiles());
                    chip.setTooltip(new Tooltip("Click to pick a Docker container to stream\n" + hint));
                    chip.setOnAction(e -> pickAndOpenDockerContainer());
                } else if (hasDir) {
                    String filesHint = svc.logFiles().isEmpty()
                            ? "No log files listed yet"
                            : "Files: " + String.join(", ", svc.logFiles());
                    chip.setTooltip(new Tooltip("Click to open " + svc.logDirectory() + "\n" + filesHint));
                    chip.setOnAction(e -> openServiceLogs(svc));
                } else {
                    chip.setTooltip(new Tooltip("Service or log directory not found on this server"));
                }
                servicesBar.getChildren().add(chip);
            }
        }

        servicesBar.getChildren().add(new Separator(Orientation.VERTICAL));
        servicesBar.getChildren().add(new Label("Dirs:"));
        for (ServerProfile.SavedDirectory dir : savedDirectories) {
            Button dirBtn = new Button(dir.displayLabel());
            dirBtn.setTooltip(new Tooltip(dir.getPath() + "\nClick to open • Right-click to rename or remove"));
            dirBtn.setOnAction(e -> openSavedDirectory(dir));

            MenuItem openItem = new MenuItem("Open Directory");
            openItem.setOnAction(e -> openSavedDirectory(dir));

            MenuItem renameItem = new MenuItem("Rename Label...");
            renameItem.setOnAction(e -> renameSavedDirectory(dir));

            MenuItem removeItem = new MenuItem("Remove");
            removeItem.setOnAction(e -> removeSavedDirectory(dir));

            dirBtn.setContextMenu(new ContextMenu(openItem, renameItem, removeItem));
            servicesBar.getChildren().add(dirBtn);
        }

        Button addDirBtn = new Button("+ Save Dir");
        addDirBtn.setTooltip(new Tooltip("Save a custom directory shortcut button (e.g. /usr/share/adbanking/web/)"));
        addDirBtn.setOnAction(e -> promptAndSaveDirectory());
        servicesBar.getChildren().add(addDirBtn);
    }

    private void openSavedDirectory(ServerProfile.SavedDirectory dir) {
        if (!sshService.isConnected()) {
            showError("Not Connected", "Connect to the server first to open " + dir.getPath());
            return;
        }
        if (filesPanelToggle != null && !filesPanelToggle.isSelected()) {
            filesPanelToggle.setSelected(true);
            setFilesPanelVisible(true);
        }
        navigateToDirectory(dir.getPath());
    }

    private void promptAndSaveDirectory() {
        Dialog<ServerProfile.SavedDirectory> dialog = new Dialog<>();
        dialog.initOwner(getWindow());
        dialog.setTitle("Save Directory Shortcut");
        dialog.setHeaderText("Add a quick-access directory button (shared across all connections)");

        ButtonType saveType = new ButtonType("Save", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(saveType, ButtonType.CANCEL);

        String defaultPath = (pathField != null && !pathField.getText().isBlank())
                ? pathField.getText().trim()
                : (currentRemoteDir != null ? currentRemoteDir : "/var/log");
        TextField dirPathField = new TextField(defaultPath);
        dirPathField.setPromptText("/usr/share/adbanking/web/");
        dirPathField.setPrefWidth(340);

        TextField labelField = new TextField();
        labelField.setPromptText("Optional button name (auto from folder if blank)");

        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(10);
        grid.setPadding(new Insets(12));
        grid.add(new Label("Directory Path:"), 0, 0);
        grid.add(dirPathField, 1, 0);
        grid.add(new Label("Button Label:"), 0, 1);
        grid.add(labelField, 1, 1);
        dialog.getDialogPane().setContent(grid);

        dialog.setResultConverter(btn -> {
            if (btn == saveType) {
                String path = ServerProfile.SavedDirectory.normalizePath(dirPathField.getText());
                if (path.isBlank()) {
                    return null;
                }
                return new ServerProfile.SavedDirectory(labelField.getText(), path);
            }
            return null;
        });

        Platform.runLater(dirPathField::requestFocus);
        dialog.showAndWait().ifPresent(saved -> {
            savedDirectories.removeIf(existing -> existing.getPath().equals(saved.getPath()));
            savedDirectories.add(saved);
            persistSavedDirectories();
        });
    }

    private void renameSavedDirectory(ServerProfile.SavedDirectory dir) {
        TextInputDialog dialog = new TextInputDialog(dir.displayLabel());
        dialog.initOwner(getWindow());
        dialog.setTitle("Rename Directory Button");
        dialog.setHeaderText("Path: " + dir.getPath());
        dialog.setContentText("Button label:");
        dialog.showAndWait().ifPresent(newLabel -> {
            int idx = savedDirectories.indexOf(dir);
            if (idx >= 0) {
                savedDirectories.set(idx, new ServerProfile.SavedDirectory(newLabel, dir.getPath()));
            } else {
                dir.setLabel(newLabel);
                renderServicesBar(null);
            }
            persistSavedDirectories();
        });
    }

    private void removeSavedDirectory(ServerProfile.SavedDirectory dir) {
        savedDirectories.remove(dir);
        persistSavedDirectories();
    }

    private void persistSavedDirectories() {
        if (onSavedDirectoriesChanged != null) {
            onSavedDirectoriesChanged.run();
        }
    }

    private void openServiceLogs(DetectedService svc) {
        navigateToDirectory(svc.logDirectory());
        if ("/var/log".equals(svc.logDirectory()) && svc.logFiles().size() == 1) {
            openStreamInTab(LogViewerTab.StreamMode.FILE, svc.logDirectory() + "/" + svc.logFiles().get(0));
        }
    }

    private void pickAndOpenSystemdUnit() {
        if (!sshService.isConnected()) {
            return;
        }
        messageLabel.setText("Loading systemd units...");
        executor.submit(() -> {
            try {
                List<String> units = sshService.listSystemdUnits();
                Platform.runLater(() -> {
                    if (units.isEmpty()) {
                        showError("No systemd Units", "No running systemd service units found.");
                        return;
                    }
                    ChoiceDialog<String> dialog = new ChoiceDialog<>(units.get(0), units);
                    dialog.initOwner(getWindow());
                    dialog.setTitle("Stream systemd (journalctl) Logs");
                    dialog.setHeaderText("Select a running systemd service unit");
                    dialog.setContentText("Service unit:");
                    dialog.showAndWait().ifPresent(unit ->
                            openStreamInTab(LogViewerTab.StreamMode.JOURNALCTL, unit));
                });
            } catch (Exception ex) {
                Platform.runLater(() -> showError("systemd Error", ex.getMessage()));
            }
        });
    }

    private void pickAndOpenDockerContainer() {
        if (!sshService.isConnected()) {
            return;
        }
        messageLabel.setText("Loading Docker containers...");
        executor.submit(() -> {
            try {
                List<String> containers = sshService.listDockerContainers();
                Platform.runLater(() -> {
                    if (containers.isEmpty()) {
                        showError("No Docker Containers", "No running Docker containers found.");
                        return;
                    }
                    ChoiceDialog<String> dialog = new ChoiceDialog<>(containers.get(0), containers);
                    dialog.initOwner(getWindow());
                    dialog.setTitle("Stream Docker Container Logs");
                    dialog.setHeaderText("Select a running Docker container");
                    dialog.setContentText("Container:");
                    dialog.showAndWait().ifPresent(c ->
                            openStreamInTab(LogViewerTab.StreamMode.DOCKER, c));
                });
            } catch (Exception ex) {
                Platform.runLater(() -> showError("Docker Error", ex.getMessage()));
            }
        });
    }

    private void navigateToDirectory(String targetDir) {
        navigateToDirectory(targetDir, true);
    }

    private void navigateToDirectory(String targetDir, boolean recordHistory) {
        if (!sshService.isConnected()) {
            messageLabel.setText("Not connected.");
            return;
        }
        String cleanDir = (targetDir == null || targetDir.isBlank()) ? "/" : targetDir;
        String previousDir = currentRemoteDir;
        messageLabel.setText("Listing " + cleanDir + "...");
        executor.submit(() -> {
            try {
                List<RemoteFileItem> items = sshService.listDirectory(cleanDir);
                Platform.runLater(() -> {
                    if (recordHistory && previousDir != null && !previousDir.equals(cleanDir)) {
                        backHistory.push(previousDir);
                        forwardHistory.clear();
                    }
                    currentRemoteDir = cleanDir;
                    pathField.setText(cleanDir);
                    if (fileSearchField != null && previousDir != null && !previousDir.equals(cleanDir)) {
                        fileSearchField.clear();
                    }
                    updateRemoteFilesList(cleanDir, items);
                    updateHistoryButtons();
                    messageLabel.setText("Loaded " + items.size() + " items from " + cleanDir);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    String msg = ex.getMessage();
                    if (msg != null && msg.toLowerCase().contains("permission denied") && !profile.isUseSudo()) {
                        msg = "Permission denied for " + cleanDir + ".\nEnable 'Use sudo' in this server's profile (Edit profile) to browse restricted directories.";
                    }
                    showError("SFTP Error", msg);
                });
            }
        });
    }

    private void navigateBack() {
        if (backHistory.isEmpty()) {
            return;
        }
        String prev = backHistory.pop();
        if (currentRemoteDir != null) {
            forwardHistory.push(currentRemoteDir);
        }
        updateHistoryButtons();
        navigateToDirectory(prev, false);
    }

    private void navigateForward() {
        if (forwardHistory.isEmpty()) {
            return;
        }
        String next = forwardHistory.pop();
        if (currentRemoteDir != null) {
            backHistory.push(currentRemoteDir);
        }
        updateHistoryButtons();
        navigateToDirectory(next, false);
    }

    private void updateHistoryButtons() {
        if (backBtn != null) {
            backBtn.setDisable(backHistory.isEmpty());
        }
        if (forwardBtn != null) {
            forwardBtn.setDisable(forwardHistory.isEmpty());
        }
    }

    private void updateRemoteFilesList(String dir, List<RemoteFileItem> items) {
        List<RemoteFileItem> display = new ArrayList<>(items.size() + 1);
        if (!"/".equals(dir) && dir != null && !dir.isBlank()) {
            display.add(new RemoteFileItem("..", parentDirectoryOf(dir), true, 0, 0, ""));
        }
        display.addAll(items);
        remoteFiles.setAll(display);
    }

    private void applyRemoteFileFilter(String query) {
        String q = query == null ? "" : query.trim().toLowerCase();
        filteredRemoteFiles.setPredicate(item -> {
            if (item == null) {
                return false;
            }
            if ("..".equals(item.name()) || q.isEmpty()) {
                return true;
            }
            return item.name().toLowerCase().contains(q);
        });
    }

    private void navigateUp() {
        if ("/".equals(currentRemoteDir) || currentRemoteDir.isBlank()) {
            return;
        }
        navigateToDirectory(parentDirectoryOf(currentRemoteDir), true);
    }

    private static String parentDirectoryOf(String dir) {
        String trimmed = dir.endsWith("/") && dir.length() > 1
                ? dir.substring(0, dir.length() - 1)
                : dir;
        int idx = trimmed.lastIndexOf('/');
        return idx <= 0 ? "/" : trimmed.substring(0, idx);
    }

    private void openSelectedRemoteItem() {
        RemoteFileItem item = fileListView.getSelectionModel().getSelectedItem();
        if (item == null) {
            return;
        }
        if (item.directory()) {
            navigateToDirectory(item.fullPath());
        } else {
            openStreamInTab(LogViewerTab.StreamMode.FILE, item.fullPath());
        }
    }

    private void openStreamInTab(LogViewerTab.StreamMode mode, String target) {
        String key = mode.name() + ":" + target;
        for (TabPane pane : List.of(primaryLogsTabPane, secondaryLogsTabPane)) {
            for (Tab tab : pane.getTabs()) {
                if (tab instanceof LogViewerTab logTab && key.equals(logTab.getTargetKey())) {
                    pane.getSelectionModel().select(logTab);
                    return;
                }
            }
        }
        boolean pinned = mode == LogViewerTab.StreamMode.FILE && profile.getPinnedLogPaths().contains(target);
        LogViewerTab newTab = new LogViewerTab(
                sshService,
                notificationService,
                errorInboxService,
                connectionId,
                serverLabel,
                mode,
                target,
                pinned,
                isNowPinned -> togglePinnedLog(target, isNowPinned),
                this::moveTabBetweenPanes,
                this::openFileInEditor
        );
        primaryLogsTabPane.getTabs().add(newTab);
        primaryLogsTabPane.getSelectionModel().select(newTab);
        messageLabel.setText("Opened log tab: " + target);
    }

    private void runSelectedShellScript() {
        RemoteFileItem item = fileListView.getSelectionModel().getSelectedItem();
        if (item == null || item.directory() || !item.name().endsWith(".sh")) {
            showError("Select a .sh Script", "Select a .sh file to run.");
            return;
        }
        List<String> dirFiles = remoteFiles.stream()
                .filter(f -> !f.directory())
                .map(RemoteFileItem::name)
                .toList();
        ScriptRunnerWindow.promptAndRun(getWindow(), sshService, serverLabel, item.fullPath(), dirFiles);
    }

    private void openSelectedRemoteFileInEditor() {
        RemoteFileItem item = fileListView.getSelectionModel().getSelectedItem();
        if (item == null) {
            return;
        }
        if (item.directory()) {
            showError("Cannot Edit Directory", "Select a file (not a directory) to edit.");
            return;
        }
        openFileInEditor(item.fullPath());
    }

    private void openFileInEditor(String remotePath) {
        if (!sshService.isConnected()) {
            showError("Not Connected", "Connect to the server before editing " + remotePath);
            return;
        }
        if (remotePath != null && remotePath.endsWith(".gz")) {
            showError("Archive Not Editable", "Compressed .gz archives cannot be edited directly.");
            return;
        }
        RemoteFileEditorWindow editorWindow = new RemoteFileEditorWindow(
                getWindow(),
                sshService,
                executor,
                serverLabel,
                remotePath,
                () -> refreshOpenTabIfPresent(remotePath)
        );
        editorWindow.openAsync();
    }

    private void refreshOpenTabIfPresent(String remotePath) {
        String key = LogViewerTab.StreamMode.FILE.name() + ":" + remotePath;
        for (TabPane pane : List.of(primaryLogsTabPane, secondaryLogsTabPane)) {
            for (Tab tab : pane.getTabs()) {
                if (tab instanceof LogViewerTab logTab && key.equals(logTab.getTargetKey())) {
                    logTab.startTailing();
                }
            }
        }
        messageLabel.setText("Saved remote file: " + remotePath);
    }

    private void togglePinnedLog(String remotePath, boolean pinned) {
        List<String> pins = profile.getPinnedLogPaths();
        if (pinned) {
            if (!pins.contains(remotePath)) {
                pins.add(remotePath);
            }
        } else {
            pins.remove(remotePath);
        }
        if (onProfileChanged != null) {
            onProfileChanged.accept(profile);
        }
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
        messageLabel.setText("Downloading " + item.name() + "...");
        executor.submit(() -> {
            try {
                sshService.downloadFile(item.fullPath(), dest.toPath());
                Platform.runLater(() -> messageLabel.setText("Downloaded to " + dest.getAbsolutePath()));
            } catch (Exception ex) {
                Platform.runLater(() -> showError("Download Failed", ex.getMessage()));
            }
        });
    }

    private void setBadge(String text, String styleClass) {
        statusBadge.setText(text);
        statusBadge.getStyleClass().setAll(styleClass);
    }

    private void showError(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.ERROR, message == null ? "Unknown error" : message, ButtonType.OK);
        alert.initOwner(getWindow());
        alert.setTitle(title);
        alert.setHeaderText(title);
        alert.showAndWait();
    }

    private Window getWindow() {
        return getTabPane() != null && getTabPane().getScene() != null ? getTabPane().getScene().getWindow() : null;
    }
}
