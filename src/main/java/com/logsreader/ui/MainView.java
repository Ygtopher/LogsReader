package com.logsreader.ui;

import com.logsreader.model.AuthType;
import com.logsreader.model.ServerProfile;
import com.logsreader.service.AppVersion;
import com.logsreader.service.ProfileStore;
import com.logsreader.service.UpdateService;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.PasswordField;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Top-level JavaFX view managing saved server profiles and multiple simultaneous {@link ConnectionTab}s.
 */
public class MainView {
    private static final String DARK_CSS = "/styles/dark-theme.css";
    private static final String LIGHT_CSS = "/styles/light-theme.css";

    private final BorderPane root = new BorderPane();
    private final ProfileStore profileStore = new ProfileStore();
    private final UpdateService updateService = new UpdateService();
    private final ExecutorService executor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "logs-reader-worker");
        t.setDaemon(true);
        return t;
    });

    private final ObservableList<ServerProfile> profiles = FXCollections.observableArrayList();
    private boolean darkTheme = true;

    private ListView<ServerProfile> profileListView;
    private TabPane connectionsTabPane;
    private Label emptyConnectionsLabel;
    private Button checkUpdateBtn;
    private Button themeToggleBtn;

    public MainView() {
        buildUi();
        loadProfiles();
        checkForUpdatesInBackground(false);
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
        if (connectionsTabPane != null) {
            for (Tab tab : List.copyOf(connectionsTabPane.getTabs())) {
                if (tab instanceof ConnectionTab connTab) {
                    connTab.dispose();
                }
            }
            connectionsTabPane.getTabs().clear();
        }
        executor.shutdownNow();
    }

    private void buildUi() {
        root.setTop(buildTopToolbar());
        root.setCenter(buildMainSplitPane());
    }

    private HBox buildTopToolbar() {
        Label appTitle = new Label("Linux Logs Reader v" + AppVersion.getCurrentVersion());
        appTitle.setStyle("-fx-font-size: 14px; -fx-font-weight: bold;");

        Button connectNewBtn = new Button("Connect (New Tab)");
        connectNewBtn.getStyleClass().add("primary-button");
        connectNewBtn.setOnAction(e -> openNewConnectionTab());

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        checkUpdateBtn = new Button("Check Updates");
        checkUpdateBtn.setOnAction(e -> checkForUpdatesInBackground(true));

        themeToggleBtn = new Button("Light Mode");
        themeToggleBtn.setOnAction(e -> toggleTheme());

        HBox toolbar = new HBox(10, appTitle, connectNewBtn, spacer, checkUpdateBtn, themeToggleBtn);
        toolbar.setAlignment(Pos.CENTER_LEFT);
        toolbar.getStyleClass().add("toolbar-bar");
        return toolbar;
    }

    private SplitPane buildMainSplitPane() {
        VBox sidebar = buildProfilesSidebar();

        connectionsTabPane = new TabPane();
        connectionsTabPane.setTabClosingPolicy(TabPane.TabClosingPolicy.ALL_TABS);

        emptyConnectionsLabel = new Label("No active connections.\nSelect or create a Server Profile on the left and double-click to connect.\nYou can open multiple servers at the same time.");
        emptyConnectionsLabel.setStyle("-fx-text-fill: #8b949e; -fx-text-alignment: center;");
        connectionsTabPane.getTabs().addListener((ListChangeListener<Tab>) c ->
                emptyConnectionsLabel.setVisible(connectionsTabPane.getTabs().isEmpty()));

        StackPane connectionsArea = new StackPane(connectionsTabPane, emptyConnectionsLabel);

        SplitPane splitPane = new SplitPane(sidebar, connectionsArea);
        splitPane.setOrientation(Orientation.HORIZONTAL);
        splitPane.setDividerPositions(0.22);
        return splitPane;
    }

    private VBox buildProfilesSidebar() {
        Label profilesHeader = new Label("SERVER PROFILES");
        profilesHeader.getStyleClass().add("section-header");

        profileListView = new ListView<>(profiles);
        profileListView.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2 && profileListView.getSelectionModel().getSelectedItem() != null) {
                openNewConnectionTab();
            }
        });
        VBox.setVgrow(profileListView, Priority.ALWAYS);

        Button addProfileBtn = new Button("+ New");
        addProfileBtn.setOnAction(e -> addProfile());

        Button editProfileBtn = new Button("Edit");
        editProfileBtn.setOnAction(e -> editSelectedProfile());

        Button deleteProfileBtn = new Button("Delete");
        deleteProfileBtn.setOnAction(e -> deleteSelectedProfile());

        HBox profileActions = new HBox(6, addProfileBtn, editProfileBtn, deleteProfileBtn);
        profileActions.setPadding(new Insets(6, 8, 8, 8));

        VBox sidebar = new VBox(profilesHeader, profileListView, profileActions);
        sidebar.getStyleClass().add("sidebar-pane");
        return sidebar;
    }

    private void loadProfiles() {
        try {
            profiles.setAll(profileStore.load());
        } catch (IOException ex) {
            showError("Load Profiles Error", ex.getMessage());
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

    private void openNewConnectionTab() {
        ServerProfile selected = profileListView.getSelectionModel().getSelectedItem();
        if (selected == null) {
            showError("No Profile Selected", "Create or select a server profile first.");
            return;
        }
        ServerProfile sessionProfile = copyProfileForSession(selected);
        if (!promptMissingSecretIfNeeded(sessionProfile)) {
            return;
        }
        ConnectionTab tab = new ConnectionTab(sessionProfile, executor, updated -> {
            selected.setPinnedLogPaths(updated.getPinnedLogPaths());
            saveProfiles();
        });
        connectionsTabPane.getTabs().add(tab);
        connectionsTabPane.getSelectionModel().select(tab);
    }

    private static ServerProfile copyProfileForSession(ServerProfile source) {
        ServerProfile copy = new ServerProfile(
                source.getName(),
                source.getHost(),
                source.getPort(),
                source.getUsername(),
                source.getAuthType()
        );
        copy.setPrivateKeyPath(source.getPrivateKeyPath());
        copy.setDefaultLogPath(source.getDefaultLogPath());
        copy.setRememberCredentials(source.isRememberCredentials());
        copy.setPassword(source.getPassword());
        copy.setPassphrase(source.getPassphrase());
        copy.setUseSudo(source.isUseSudo());
        copy.setUseBastion(source.isUseBastion());
        copy.setBastionHost(source.getBastionHost());
        copy.setBastionPort(source.getBastionPort());
        copy.setBastionUsername(source.getBastionUsername());
        copy.setBastionAuthType(source.getBastionAuthType());
        copy.setBastionPrivateKeyPath(source.getBastionPrivateKeyPath());
        copy.setBastionPassword(source.getBastionPassword());
        copy.setBastionPassphrase(source.getBastionPassphrase());
        copy.setPinnedLogPaths(source.getPinnedLogPaths());
        return copy;
    }

    private boolean promptMissingSecretIfNeeded(ServerProfile profile) {
        if (profile.isUseBastion()
                && profile.getBastionAuthType() == AuthType.PASSWORD
                && profile.getBastionPassword().isEmpty()) {
            Optional<String> bSecret = promptSecret("Bastion Password",
                    "Enter password for bastion " + profile.getBastionUsername() + "@" + profile.getBastionHost());
            if (bSecret.isEmpty()) {
                return false;
            }
            profile.setBastionPassword(bSecret.get());
        }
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
        Dialog<String> dialog = new Dialog<>();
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

    private void checkForUpdatesInBackground(boolean userInitiated) {
        if (userInitiated) {
            checkUpdateBtn.setDisable(true);
            checkUpdateBtn.setText("Checking...");
        }
        executor.submit(() -> {
            try {
                Optional<UpdateService.ReleaseInfo> maybeUpdate = updateService.checkForUpdate(AppVersion.getCurrentVersion());
                Platform.runLater(() -> {
                    checkUpdateBtn.setDisable(false);
                    if (maybeUpdate.isPresent()) {
                        UpdateService.ReleaseInfo release = maybeUpdate.get();
                        checkUpdateBtn.setText("Update to v" + release.version());
                        checkUpdateBtn.getStyleClass().setAll("button", "primary-button");
                        if (userInitiated) {
                            promptAndApplyUpdate(release);
                        }
                    } else {
                        checkUpdateBtn.setText("Check Updates");
                        if (userInitiated) {
                            Alert upToDate = new Alert(Alert.AlertType.INFORMATION,
                                    "You are running the latest version (v" + AppVersion.getCurrentVersion() + ").",
                                    ButtonType.OK);
                            upToDate.initOwner(getWindow());
                            upToDate.setTitle("Up to Date");
                            upToDate.setHeaderText("No Updates Available");
                            upToDate.showAndWait();
                        }
                    }
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    checkUpdateBtn.setDisable(false);
                    checkUpdateBtn.setText("Check Updates");
                    if (userInitiated) {
                        showError("Update Check Failed", ex.getMessage());
                    }
                });
            }
        });
    }

    private void promptAndApplyUpdate(UpdateService.ReleaseInfo release) {
        ButtonType updateNowBtn = new ButtonType("Update Now");
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION,
                "A new version v" + release.version() + " is available (current: v" + AppVersion.getCurrentVersion() + ").\n\n"
                        + (release.releaseNotes().isBlank() ? "" : release.releaseNotes() + "\n\n")
                        + "The app will download the update, install it silently, and restart automatically.",
                updateNowBtn, ButtonType.CANCEL);
        alert.initOwner(getWindow());
        alert.setTitle("Update Available");
        alert.setHeaderText("Update to v" + release.version());

        alert.showAndWait().ifPresent(choice -> {
            if (choice != updateNowBtn) {
                return;
            }
            checkUpdateBtn.setDisable(true);
            checkUpdateBtn.setText("Updating...");
            executor.submit(() -> {
                try {
                    updateService.downloadAndApplyUpdate(release, () -> Platform.runLater(() -> {
                        shutdown();
                        Platform.exit();
                    }));
                } catch (Exception ex) {
                    Platform.runLater(() -> {
                        checkUpdateBtn.setDisable(false);
                        checkUpdateBtn.setText("Update to v" + release.version());
                        showError("Update Failed", ex.getMessage());
                    });
                }
            });
        });
    }

    private void toggleTheme() {
        darkTheme = !darkTheme;
        themeToggleBtn.setText(darkTheme ? "Light Mode" : "Dark Mode");
        if (root.getScene() != null) {
            applyTheme(root.getScene());
        }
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
}
