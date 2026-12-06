package com.logsreader.ui;

import com.logsreader.model.DetectedService;
import com.logsreader.model.RemoteFileItem;
import com.logsreader.model.ServerProfile;
import com.logsreader.service.ServiceLogScanner;
import com.logsreader.service.SshService;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;

import java.io.File;
import java.util.List;
import java.util.concurrent.ExecutorService;

/**
 * Represents one active SSH/SFTP connection with its own remote file browser and multiple {@link LogViewerTab}s.
 */
public class ConnectionTab extends Tab {
    private final ServerProfile profile;
    private final ExecutorService executor;
    private final SshService sshService = new SshService();
    private final ServiceLogScanner serviceScanner = new ServiceLogScanner();
    private final ObservableList<RemoteFileItem> remoteFiles = FXCollections.observableArrayList();

    private String currentRemoteDir;
    private Label statusBadge;
    private Button reconnectBtn;
    private Button scanServicesBtn;
    private HBox servicesBar;
    private TextField pathField;
    private ListView<RemoteFileItem> fileListView;
    private TabPane logsTabPane;
    private Label emptyLogsPlaceholder;
    private Label messageLabel;

    public ConnectionTab(ServerProfile profile, ExecutorService executor) {
        this.profile = profile;
        this.executor = executor;
        this.currentRemoteDir = profile.getDefaultLogPath();

        String title = (profile.getName() != null && !profile.getName().isBlank())
                ? profile.getName()
                : profile.getUsername() + "@" + profile.getHost();
        setText(title);
        setTooltip(new Tooltip(profile.getUsername() + "@" + profile.getHost() + ":" + profile.getPort()));
        setClosable(true);

        setContent(buildContent());
        setOnClosed(e -> dispose());

        connectAsync();
    }

    public void dispose() {
        if (logsTabPane != null) {
            for (Tab tab : List.copyOf(logsTabPane.getTabs())) {
                if (tab instanceof LogViewerTab logTab) {
                    logTab.dispose();
                }
            }
            logsTabPane.getTabs().clear();
        }
        sshService.disconnect();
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
        scanServicesBtn.setTooltip(new Tooltip("Detect PostgreSQL, httpd/Apache, and PHP versions & log directories"));
        scanServicesBtn.setOnAction(e -> scanServicesAsync());

        HBox topBar = new HBox(8, statusBadge, reconnectBtn, new Label("Path:"), pathField, upBtn, goBtn, refreshBtn, scanServicesBtn);
        topBar.setAlignment(Pos.CENTER_LEFT);
        topBar.getStyleClass().add("toolbar-bar");

        servicesBar = new HBox(8, new Label("Services: (connect to scan PostgreSQL, httpd, PHP)"));
        servicesBar.setAlignment(Pos.CENTER_LEFT);
        servicesBar.getStyleClass().add("toolbar-bar");
        servicesBar.setPadding(new Insets(4, 12, 6, 12));

        VBox headerBox = new VBox(topBar, servicesBar);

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

        Button openTabBtn = new Button("Open Log Tab");
        openTabBtn.getStyleClass().add("primary-button");
        openTabBtn.setOnAction(e -> openSelectedRemoteItem());

        Button downloadBtn = new Button("Download");
        downloadBtn.setOnAction(e -> downloadSelectedFile());

        HBox fileActions = new HBox(6, openTabBtn, downloadBtn);
        fileActions.setPadding(new Insets(6, 8, 8, 8));

        VBox filePane = new VBox(filesHeader, fileListView, fileActions);
        filePane.getStyleClass().add("sidebar-pane");

        logsTabPane = new TabPane();
        logsTabPane.setTabClosingPolicy(TabPane.TabClosingPolicy.ALL_TABS);

        emptyLogsPlaceholder = new Label("Double-click any log file on the left to open it in a new tab.\nYou can open multiple log files at once on this connection.");
        emptyLogsPlaceholder.setStyle("-fx-text-fill: #8b949e; -fx-text-alignment: center;");
        logsTabPane.getTabs().addListener((javafx.collections.ListChangeListener<Tab>) c ->
                emptyLogsPlaceholder.setVisible(logsTabPane.getTabs().isEmpty()));

        StackPane logsArea = new StackPane(logsTabPane, emptyLogsPlaceholder);

        SplitPane splitPane = new SplitPane(filePane, logsArea);
        splitPane.setOrientation(Orientation.HORIZONTAL);
        splitPane.setDividerPositions(0.28);

        messageLabel = new Label("Connecting to " + profile.getHost() + "...");
        HBox statusBar = new HBox(messageLabel);
        statusBar.getStyleClass().add("status-bar");

        BorderPane container = new BorderPane();
        container.setTop(headerBox);
        container.setCenter(splitPane);
        container.setBottom(statusBar);
        return container;
    }

    private void connectAsync() {
        setBadge("Connecting...", "status-badge-connecting");
        reconnectBtn.setDisable(true);
        messageLabel.setText("Connecting to " + profile.getHost() + "...");

        executor.submit(() -> {
            try {
                sshService.connect(profile);
                List<RemoteFileItem> items = sshService.listDirectory(currentRemoteDir);
                Platform.runLater(() -> {
                    pathField.setText(currentRemoteDir);
                    remoteFiles.setAll(items);
                    setBadge("Connected: " + profile.getUsername() + "@" + profile.getHost(), "status-badge-connected");
                    reconnectBtn.setText("Disconnect");
                    reconnectBtn.getStyleClass().setAll("button", "danger-button");
                    reconnectBtn.setDisable(false);
                    scanServicesBtn.setDisable(false);
                    messageLabel.setText("Connected. Listed " + items.size() + " items in " + currentRemoteDir);
                    scanServicesAsync();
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

    private void disconnect() {
        dispose();
        remoteFiles.clear();
        setBadge("Disconnected", "status-badge-disconnected");
        reconnectBtn.setText("Reconnect");
        reconnectBtn.getStyleClass().setAll("button", "primary-button");
        scanServicesBtn.setDisable(true);
        servicesBar.getChildren().setAll(new Label("Services: (disconnected)"));
        messageLabel.setText("Disconnected.");
    }

    private void scanServicesAsync() {
        if (!sshService.isConnected()) {
            return;
        }
        scanServicesBtn.setDisable(true);
        servicesBar.getChildren().setAll(new Label("Scanning PostgreSQL, httpd, PHP versions and log paths..."));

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
        servicesBar.getChildren().clear();
        servicesBar.getChildren().add(new Label("Detected Logs:"));
        for (DetectedService svc : detected) {
            Button chip = new Button(svc.summaryLabel());
            boolean hasDir = svc.logDirectory() != null && !svc.logDirectory().isBlank();
            chip.setDisable(!hasDir);
            if (hasDir) {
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

    private void openServiceLogs(DetectedService svc) {
        navigateToDirectory(svc.logDirectory());
        if ("/var/log".equals(svc.logDirectory()) && svc.logFiles().size() == 1) {
            openLogInTab(svc.logDirectory() + "/" + svc.logFiles().get(0));
        }
    }

    private void navigateToDirectory(String targetDir) {
        if (!sshService.isConnected()) {
            messageLabel.setText("Not connected.");
            return;
        }
        String cleanDir = (targetDir == null || targetDir.isBlank()) ? "/" : targetDir;
        messageLabel.setText("Listing " + cleanDir + "...");
        executor.submit(() -> {
            try {
                List<RemoteFileItem> items = sshService.listDirectory(cleanDir);
                Platform.runLater(() -> {
                    currentRemoteDir = cleanDir;
                    pathField.setText(cleanDir);
                    remoteFiles.setAll(items);
                    messageLabel.setText("Loaded " + items.size() + " items from " + cleanDir);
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
            openLogInTab(item.fullPath());
        }
    }

    private void openLogInTab(String remoteFilePath) {
        for (Tab tab : logsTabPane.getTabs()) {
            if (tab instanceof LogViewerTab logTab && remoteFilePath.equals(logTab.getRemoteFilePath())) {
                logsTabPane.getSelectionModel().select(logTab);
                return;
            }
        }
        LogViewerTab newTab = new LogViewerTab(sshService, remoteFilePath);
        logsTabPane.getTabs().add(newTab);
        logsTabPane.getSelectionModel().select(newTab);
        messageLabel.setText("Opened log tab: " + remoteFilePath);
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
