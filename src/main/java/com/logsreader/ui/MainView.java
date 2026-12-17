package com.logsreader.ui;

import com.logsreader.model.AuthType;
import com.logsreader.model.ErrorEntry;
import com.logsreader.model.ServerProfile;
import com.logsreader.service.AppVersion;
import com.logsreader.service.ErrorInboxService;
import com.logsreader.service.NotificationService;
import com.logsreader.service.ProfileSearchHelper;
import com.logsreader.service.ProfileStore;
import com.logsreader.service.SavedDirectoryStore;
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
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.io.File;
import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Top-level JavaFX view managing saved server profiles (grouped, searchable, starred, Ctrl+K)
 * and multiple simultaneous {@link ConnectionTab}s.
 */
public class MainView {
    private static final String DARK_CSS = "/styles/dark-theme.css";
    private static final String LIGHT_CSS = "/styles/light-theme.css";

    private final BorderPane root = new BorderPane();
    private final ProfileStore profileStore = new ProfileStore();
    private final SavedDirectoryStore savedDirectoryStore = new SavedDirectoryStore();
    private final UpdateService updateService = new UpdateService();
    private final NotificationService notificationService = new NotificationService();
    private final ErrorInboxService errorInboxService = new ErrorInboxService();
    private final ExecutorService executor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "logs-reader-worker");
        t.setDaemon(true);
        return t;
    });

    private final ObservableList<ServerProfile> profiles = FXCollections.observableArrayList();
    private final ObservableList<ServerProfile.SavedDirectory> globalSavedDirectories = FXCollections.observableArrayList();
    private boolean darkTheme = true;

    private TextField profileSearchField;
    private ComboBox<String> groupFilterBox;
    private ToggleButton favoritesOnlyBtn;
    private TreeView<Object> profileTreeView;
    private SplitPane verticalSplitPane;
    private SplitPane mainSplitPane;
    private VBox profilesSidebar;
    private ToggleButton toggleProfilesBtn;
    private ToggleButton globalErrorsBtn;
    private ToggleButton maximizeErrorsBtn;
    private ToggleButton dndToggleBtn;
    private VBox globalErrorsPane;
    private TreeView<Object> globalErrorsTreeView;
    private TabPane connectionsTabPane;
    private Label emptyConnectionsLabel;
    private Button checkUpdateBtn;
    private UpdateService.ReleaseInfo cachedAvailableRelease;
    private Button themeToggleBtn;

    public MainView() {
        buildUi();
        loadProfiles();
        notificationService.setOnNotificationClick(target -> jumpToErrorTarget(target.connectionId(), target.sourceKey(), target.lineNumber()));
        errorInboxService.getEntries().addListener((ListChangeListener<ErrorEntry>) c -> {
            updateGlobalErrorsBadge();
            rebuildGlobalErrorsTree();
        });
        updateGlobalErrorsBadge();
        rebuildGlobalErrorsTree();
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
        scene.getAccelerators().put(
                new KeyCodeCombination(KeyCode.K, KeyCombination.CONTROL_DOWN),
                this::openQuickSwitcher
        );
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
        notificationService.dispose();
        errorInboxService.saveToDisk();
        executor.shutdownNow();
    }

    private void buildUi() {
        root.setTop(buildTopToolbar());
        globalErrorsPane = buildGlobalErrorsPane();
        verticalSplitPane = new SplitPane(buildMainSplitPane());
        verticalSplitPane.setOrientation(Orientation.VERTICAL);
        root.setCenter(verticalSplitPane);
    }

    private HBox buildTopToolbar() {
        Label appTitle = new Label("Linux Logs Reader v" + AppVersion.getCurrentVersion());
        appTitle.setStyle("-fx-font-size: 14px; -fx-font-weight: bold;");

        toggleProfilesBtn = new ToggleButton("Profiles");
        toggleProfilesBtn.setSelected(true);
        toggleProfilesBtn.setTooltip(new Tooltip("Show or minimize the Server Profiles sidebar"));
        toggleProfilesBtn.setOnAction(e -> setProfilesSidebarVisible(toggleProfilesBtn.isSelected()));

        Button connectNewBtn = new Button("Connect (New Tab)");
        connectNewBtn.getStyleClass().add("primary-button");
        connectNewBtn.setOnAction(e -> openSelectedProfileInNewTab());

        Button quickSwitchBtn = new Button("Quick Switch (Ctrl+K)");
        quickSwitchBtn.setOnAction(e -> openQuickSwitcher());

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        globalErrorsBtn = new ToggleButton("Errors (0)");
        globalErrorsBtn.setTooltip(new Tooltip("Open Global Error Inbox across all servers and sessions"));
        globalErrorsBtn.setOnAction(e -> setGlobalErrorsVisible(globalErrorsBtn.isSelected()));

        dndToggleBtn = new ToggleButton("DND");
        dndToggleBtn.setTooltip(new Tooltip("Do Not Disturb: mute desktop error notifications"));
        dndToggleBtn.setOnAction(e -> notificationService.getAlertConfig().setDoNotDisturb(dndToggleBtn.isSelected()));

        Button alertRulesBtn = new Button("Alerts");
        alertRulesBtn.setTooltip(new Tooltip("Configure custom alert keywords, WARN alerts, and quiet mode"));
        alertRulesBtn.setOnAction(e -> {
            AlertRulesDialog dialog = new AlertRulesDialog(getWindow(), notificationService.getAlertConfig());
            dialog.showAndWait();
            dndToggleBtn.setSelected(notificationService.getAlertConfig().isDoNotDisturb());
        });

        checkUpdateBtn = new Button("Check Updates");
        checkUpdateBtn.setOnAction(e -> {
            if (cachedAvailableRelease != null) {
                promptAndApplyUpdate(cachedAvailableRelease);
            } else {
                checkForUpdatesInBackground(true);
            }
        });

        themeToggleBtn = new Button("Light Mode");
        themeToggleBtn.setOnAction(e -> toggleTheme());

        HBox toolbar = new HBox(8, appTitle, toggleProfilesBtn, connectNewBtn, quickSwitchBtn,
                spacer, globalErrorsBtn, dndToggleBtn, alertRulesBtn, checkUpdateBtn, themeToggleBtn);
        toolbar.setAlignment(Pos.CENTER_LEFT);
        toolbar.getStyleClass().add("toolbar-bar");
        return toolbar;
    }

    private SplitPane buildMainSplitPane() {
        profilesSidebar = buildProfilesSidebar();

        connectionsTabPane = new TabPane();
        connectionsTabPane.setTabClosingPolicy(TabPane.TabClosingPolicy.ALL_TABS);

        emptyConnectionsLabel = new Label("No active connections.\nSelect or create a Server Profile on the left and double-click to connect.\nPress Ctrl+K anytime to quick-switch servers.");
        emptyConnectionsLabel.setStyle("-fx-text-fill: #8b949e; -fx-text-alignment: center;");
        connectionsTabPane.getTabs().addListener((ListChangeListener<Tab>) c ->
                emptyConnectionsLabel.setVisible(connectionsTabPane.getTabs().isEmpty()));

        StackPane connectionsArea = new StackPane(connectionsTabPane, emptyConnectionsLabel);

        mainSplitPane = new SplitPane(profilesSidebar, connectionsArea);
        mainSplitPane.setOrientation(Orientation.HORIZONTAL);
        mainSplitPane.setDividerPositions(0.27);
        return mainSplitPane;
    }

    private void setProfilesSidebarVisible(boolean visible) {
        if (visible) {
            if (!mainSplitPane.getItems().contains(profilesSidebar)) {
                mainSplitPane.getItems().add(0, profilesSidebar);
                mainSplitPane.setDividerPositions(0.27);
            }
        } else {
            mainSplitPane.getItems().remove(profilesSidebar);
        }
    }

    private VBox buildProfilesSidebar() {
        Label profilesHeader = new Label("SERVER PROFILES");
        profilesHeader.getStyleClass().add("section-header");

        Button hideProfilesBtn = new Button("<<");
        hideProfilesBtn.setTooltip(new Tooltip("Minimize Server Profiles panel"));
        hideProfilesBtn.setOnAction(e -> {
            toggleProfilesBtn.setSelected(false);
            setProfilesSidebarVisible(false);
        });

        Region headerSpacer = new Region();
        HBox.setHgrow(headerSpacer, Priority.ALWAYS);
        HBox headerRow = new HBox(6, profilesHeader, headerSpacer, hideProfilesBtn);
        headerRow.setAlignment(Pos.CENTER_LEFT);
        headerRow.setPadding(new Insets(4, 8, 2, 0));

        profileSearchField = new TextField();
        profileSearchField.setPromptText("Search name, host, user...");
        profileSearchField.textProperty().addListener((obs, o, n) -> rebuildProfileTree());

        groupFilterBox = new ComboBox<>();
        groupFilterBox.getItems().add(ProfileSearchHelper.ALL_GROUPS);
        groupFilterBox.setValue(ProfileSearchHelper.ALL_GROUPS);
        groupFilterBox.setMaxWidth(Double.MAX_VALUE);
        groupFilterBox.setOnAction(e -> rebuildProfileTree());
        HBox.setHgrow(groupFilterBox, Priority.ALWAYS);

        favoritesOnlyBtn = new ToggleButton("Starred");
        favoritesOnlyBtn.setTooltip(new Tooltip("Show starred favorites only"));
        favoritesOnlyBtn.setOnAction(e -> rebuildProfileTree());

        HBox filterRow = new HBox(6, groupFilterBox, favoritesOnlyBtn);
        filterRow.setAlignment(Pos.CENTER_LEFT);

        VBox searchBox = new VBox(6, profileSearchField, filterRow);
        searchBox.setPadding(new Insets(0, 8, 6, 8));

        profileTreeView = new TreeView<>();
        profileTreeView.setShowRoot(false);
        profileTreeView.setCellFactory(tv -> new ProfileTreeCell());
        profileTreeView.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2 && getSelectedProfile() != null) {
                openSelectedProfileInNewTab();
            }
        });
        profileTreeView.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER && getSelectedProfile() != null) {
                openSelectedProfileInNewTab();
            }
        });
        VBox.setVgrow(profileTreeView, Priority.ALWAYS);

        Button addProfileBtn = new Button("+ New");
        addProfileBtn.setMinWidth(Region.USE_PREF_SIZE);
        addProfileBtn.setOnAction(e -> addProfile());

        Button editProfileBtn = new Button("Edit");
        editProfileBtn.setMinWidth(Region.USE_PREF_SIZE);
        editProfileBtn.setOnAction(e -> editSelectedProfile());

        Button starBtn = new Button("Star");
        starBtn.setMinWidth(Region.USE_PREF_SIZE);
        starBtn.setTooltip(new Tooltip("Toggle favorite / pin to top"));
        starBtn.setOnAction(e -> toggleFavoriteSelected());

        Button deleteProfileBtn = new Button("Delete");
        deleteProfileBtn.setMinWidth(Region.USE_PREF_SIZE);
        deleteProfileBtn.setOnAction(e -> deleteSelectedProfile());

        HBox profileActions = new HBox(5, addProfileBtn, editProfileBtn, starBtn, deleteProfileBtn);
        profileActions.setPadding(new Insets(6, 8, 8, 8));

        VBox sidebar = new VBox(headerRow, searchBox, profileTreeView, profileActions);
        sidebar.setMinWidth(250);
        sidebar.getStyleClass().add("sidebar-pane");
        return sidebar;
    }

    private void loadProfiles() {
        try {
            profiles.setAll(profileStore.load());
            loadSavedDirectories();
            refreshGroupFilterChoices();
            rebuildProfileTree();
        } catch (IOException ex) {
            showError("Load Profiles Error", ex.getMessage());
        }
    }

    private void loadSavedDirectories() {
        try {
            List<ServerProfile.SavedDirectory> loaded = savedDirectoryStore.load();
            if (SavedDirectoryStore.mergeMissingFromProfiles(loaded, profiles)) {
                savedDirectoryStore.save(loaded);
            }
            globalSavedDirectories.setAll(loaded);
        } catch (IOException ex) {
            showError("Load Saved Directories Error", ex.getMessage());
        }
    }

    private void saveGlobalSavedDirectories() {
        try {
            savedDirectoryStore.save(globalSavedDirectories);
        } catch (IOException ex) {
            showError("Save Directories Error", ex.getMessage());
        }
    }

    private void saveProfiles() {
        try {
            profileStore.save(profiles);
        } catch (IOException ex) {
            showError("Save Profiles Error", ex.getMessage());
        }
    }

    private void refreshGroupFilterChoices() {
        String current = groupFilterBox.getValue();
        List<String> groups = ProfileSearchHelper.distinctGroups(profiles);
        groupFilterBox.getItems().setAll(ProfileSearchHelper.ALL_GROUPS);
        groupFilterBox.getItems().addAll(groups);
        if (current != null && groupFilterBox.getItems().contains(current)) {
            groupFilterBox.setValue(current);
        } else {
            groupFilterBox.setValue(ProfileSearchHelper.ALL_GROUPS);
        }
    }

    private void rebuildProfileTree() {
        String query = profileSearchField.getText();
        String groupFilter = groupFilterBox.getValue();
        boolean favOnly = favoritesOnlyBtn.isSelected();

        List<ServerProfile> matching = profiles.stream()
                .filter(p -> ProfileSearchHelper.matches(p, query, groupFilter, favOnly))
                .sorted(ProfileSearchHelper.PROFILE_COMPARATOR)
                .toList();

        TreeItem<Object> rootItem = new TreeItem<>("ROOT");

        List<ServerProfile> favorites = matching.stream().filter(ServerProfile::isFavorite).toList();
        if (!favorites.isEmpty()) {
            TreeItem<Object> favGroup = new TreeItem<>("Favorites (" + favorites.size() + ")");
            favGroup.setExpanded(true);
            for (ServerProfile p : favorites) {
                favGroup.getChildren().add(new TreeItem<>(p));
            }
            rootItem.getChildren().add(favGroup);
        }

        Map<String, List<ServerProfile>> grouped = new LinkedHashMap<>();
        for (ServerProfile p : matching) {
            String grp = ProfileSearchHelper.effectiveGroupName(p);
            grouped.computeIfAbsent(grp, k -> new java.util.ArrayList<>()).add(p);
        }

        for (Map.Entry<String, List<ServerProfile>> entry : grouped.entrySet()) {
            TreeItem<Object> groupNode = new TreeItem<>(entry.getKey() + " (" + entry.getValue().size() + ")");
            groupNode.setExpanded(true);
            for (ServerProfile p : entry.getValue()) {
                groupNode.getChildren().add(new TreeItem<>(p));
            }
            rootItem.getChildren().add(groupNode);
        }

        profileTreeView.setRoot(rootItem);
    }

    private ServerProfile getSelectedProfile() {
        TreeItem<Object> item = profileTreeView.getSelectionModel().getSelectedItem();
        if (item != null && item.getValue() instanceof ServerProfile profile) {
            return profile;
        }
        return null;
    }

    private void addProfile() {
        ProfileDialog dialog = new ProfileDialog(getWindow(), null);
        dialog.showAndWait().ifPresent(profile -> {
            profiles.add(profile);
            refreshGroupFilterChoices();
            rebuildProfileTree();
            saveProfiles();
        });
    }

    private void editSelectedProfile() {
        ServerProfile selected = getSelectedProfile();
        if (selected == null) {
            return;
        }
        ProfileDialog dialog = new ProfileDialog(getWindow(), selected);
        dialog.showAndWait().ifPresent(updated -> {
            refreshGroupFilterChoices();
            rebuildProfileTree();
            saveProfiles();
        });
    }

    private void toggleFavoriteSelected() {
        ServerProfile selected = getSelectedProfile();
        if (selected == null) {
            return;
        }
        selected.setFavorite(!selected.isFavorite());
        rebuildProfileTree();
        saveProfiles();
    }

    private void deleteSelectedProfile() {
        ServerProfile selected = getSelectedProfile();
        if (selected == null) {
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION,
                "Delete profile '" + selected + "'?", ButtonType.YES, ButtonType.NO);
        confirm.initOwner(getWindow());
        confirm.showAndWait().ifPresent(btn -> {
            if (btn == ButtonType.YES) {
                profiles.remove(selected);
                refreshGroupFilterChoices();
                rebuildProfileTree();
                saveProfiles();
            }
        });
    }

    private void openQuickSwitcher() {
        if (profiles.isEmpty()) {
            showError("No Profiles", "Create a server profile first.");
            return;
        }
        QuickSwitcherDialog dialog = new QuickSwitcherDialog(getWindow(), profiles);
        dialog.showAndWait().ifPresent(this::openProfileInNewTab);
    }

    private void openSelectedProfileInNewTab() {
        ServerProfile selected = getSelectedProfile();
        if (selected == null) {
            showError("No Profile Selected", "Create or select a server profile first.");
            return;
        }
        openProfileInNewTab(selected);
    }

    private void openProfileInNewTab(ServerProfile selected) {
        ServerProfile sessionProfile = copyProfileForSession(selected);
        if (!promptMissingSecretIfNeeded(sessionProfile)) {
            return;
        }
        selected.setLastConnectedEpochMillis(System.currentTimeMillis());
        rebuildProfileTree();
        saveProfiles();

        ConnectionTab tab = new ConnectionTab(
                sessionProfile,
                executor,
                notificationService,
                errorInboxService,
                updated -> {
                    selected.setPinnedLogPaths(updated.getPinnedLogPaths());
                    saveProfiles();
                },
                globalSavedDirectories,
                this::saveGlobalSavedDirectories
        );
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
        copy.setGroup(source.getGroup());
        copy.setFavorite(source.isFavorite());
        copy.setLastConnectedEpochMillis(source.getLastConnectedEpochMillis());
        copy.setPinnedLogPaths(source.getPinnedLogPaths());
        copy.setSavedDirectories(source.getSavedDirectories().stream()
                .map(d -> new ServerProfile.SavedDirectory(d.getLabel(), d.getPath()))
                .toList());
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
                        cachedAvailableRelease = release;
                        checkUpdateBtn.setText("Update to v" + release.version());
                        checkUpdateBtn.getStyleClass().setAll("button", "primary-button");
                        if (userInitiated) {
                            promptAndApplyUpdate(release);
                        }
                    } else {
                        cachedAvailableRelease = null;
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
            checkUpdateBtn.setText("Starting update...");
            executor.submit(() -> {
                try {
                    updateService.downloadAndApplyUpdate(
                            release,
                            (downloaded, total) -> Platform.runLater(() -> {
                                double mbDown = downloaded / (1024.0 * 1024.0);
                                if (total > 0) {
                                    double mbTotal = total / (1024.0 * 1024.0);
                                    int pct = (int) Math.min(100, (downloaded * 100) / total);
                                    checkUpdateBtn.setText(String.format("Updating %.1f/%.1f MB (%d%%)", mbDown, mbTotal, pct));
                                } else {
                                    checkUpdateBtn.setText(String.format("Updating %.1f MB...", mbDown));
                                }
                            }),
                            () -> Platform.runLater(() -> {
                                shutdown();
                                Platform.exit();
                            })
                    );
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

    private record OccurrenceNode(ErrorEntry parent, ErrorEntry.ErrorOccurrence occurrence) {
    }

    private VBox buildGlobalErrorsPane() {
        Label header = new Label("GLOBAL ERROR INBOX (click [xN] to expand, Ctrl+Click any error to jump to line)");
        header.getStyleClass().add("section-header");

        Button exportBtn = new Button("Export Report");
        exportBtn.setOnAction(e -> exportGlobalErrorReport());

        Button expandAllBtn = new Button("Expand All");
        expandAllBtn.setTooltip(new Tooltip("Expand all grouped [xN] error occurrences"));
        expandAllBtn.setOnAction(e -> setAllErrorGroupsExpanded(true));

        Button collapseAllBtn = new Button("Collapse All");
        collapseAllBtn.setTooltip(new Tooltip("Collapse all grouped error occurrences"));
        collapseAllBtn.setOnAction(e -> setAllErrorGroupsExpanded(false));

        Button clearBtn = new Button("Clear All");
        clearBtn.setOnAction(e -> errorInboxService.clear());

        maximizeErrorsBtn = new ToggleButton("Full Screen");
        maximizeErrorsBtn.setTooltip(new Tooltip("Expand Global Error Inbox to fill the window"));
        maximizeErrorsBtn.setOnAction(e -> setGlobalErrorsMaximized(maximizeErrorsBtn.isSelected()));

        Button closeBtn = new Button("Hide");
        closeBtn.setOnAction(e -> {
            globalErrorsBtn.setSelected(false);
            setGlobalErrorsVisible(false);
        });

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox headerRow = new HBox(8, header, spacer, expandAllBtn, collapseAllBtn, exportBtn, clearBtn, maximizeErrorsBtn, closeBtn);
        headerRow.setAlignment(Pos.CENTER_LEFT);
        headerRow.setPadding(new Insets(4, 12, 4, 12));

        globalErrorsTreeView = new TreeView<>();
        globalErrorsTreeView.setShowRoot(false);
        globalErrorsTreeView.setPrefHeight(170);
        globalErrorsTreeView.getStyleClass().add("log-list");
        VBox.setVgrow(globalErrorsTreeView, Priority.ALWAYS);
        globalErrorsTreeView.setCellFactory(tv -> new TreeCell<>() {
            @Override
            protected void updateItem(Object item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setGraphic(null);
                } else if (item instanceof ErrorEntry entry) {
                    String badgeText = entry.getCount() > 1 ? "[x" + entry.getCount() + "]" : "[1]";
                    Label countLbl = new Label(badgeText);
                    countLbl.getStyleClass().add("log-error");
                    countLbl.setStyle("-fx-font-weight: bold;");

                    Label metaLbl = new Label(entry.getServerLabel() + " | " + entry.getSourceLabel()
                            + " (latest line " + entry.getLatestLineNumber() + ") | " + entry.formattedLastSeen());
                    metaLbl.setStyle("-fx-opacity: 0.75;");

                    Label msgLbl = new Label(entry.getSampleMessage());
                    msgLbl.getStyleClass().add("log-error");

                    HBox row = new HBox(8, countLbl, metaLbl, msgLbl);
                    row.setAlignment(Pos.CENTER_LEFT);
                    setGraphic(row);
                    setText(null);
                } else if (item instanceof OccurrenceNode occNode) {
                    ErrorEntry.ErrorOccurrence occ = occNode.occurrence();
                    Label lineLbl = new Label("Line " + occ.lineNumber());
                    lineLbl.getStyleClass().add("log-line-num");
                    lineLbl.setStyle("-fx-font-weight: bold;");

                    Label timeLbl = new Label(occ.formattedTime());
                    timeLbl.setStyle("-fx-opacity: 0.75;");

                    Label msgLbl = new Label(occ.rawMessage());
                    msgLbl.getStyleClass().add("log-error");

                    HBox row = new HBox(8, lineLbl, timeLbl, msgLbl);
                    row.setAlignment(Pos.CENTER_LEFT);
                    setGraphic(row);
                    setText(null);
                }
            }
        });
        globalErrorsTreeView.setOnMouseClicked(e -> {
            if (e.getButton() != MouseButton.PRIMARY || isClickOnDisclosureArrow(e.getTarget())) {
                return;
            }
            TreeItem<Object> selectedItem = globalErrorsTreeView.getSelectionModel().getSelectedItem();
            if (selectedItem == null) {
                return;
            }
            Object val = selectedItem.getValue();
            if (val instanceof ErrorEntry entry) {
                if (e.isControlDown() || entry.getOccurrences().size() <= 1) {
                    jumpToErrorTarget(entry.getConnectionId(), entry.getSourceKey(), entry.getLatestLineNumber());
                } else {
                    selectedItem.setExpanded(!selectedItem.isExpanded());
                }
            } else if (val instanceof OccurrenceNode occNode) {
                ErrorEntry parent = occNode.parent();
                jumpToErrorTarget(parent.getConnectionId(), parent.getSourceKey(), occNode.occurrence().lineNumber());
            }
        });

        VBox box = new VBox(headerRow, globalErrorsTreeView);
        box.getStyleClass().add("status-bar");
        box.setPadding(new Insets(0));
        return box;
    }

    private void setAllErrorGroupsExpanded(boolean expanded) {
        if (globalErrorsTreeView == null || globalErrorsTreeView.getRoot() == null) {
            return;
        }
        for (TreeItem<Object> child : globalErrorsTreeView.getRoot().getChildren()) {
            if (!child.getChildren().isEmpty()) {
                child.setExpanded(expanded);
            }
        }
    }

    private static boolean isClickOnDisclosureArrow(Object target) {
        if (!(target instanceof javafx.scene.Node node)) {
            return false;
        }
        javafx.scene.Node cur = node;
        while (cur != null) {
            if (cur.getStyleClass().contains("tree-disclosure-node")) {
                return true;
            }
            cur = cur.getParent();
        }
        return false;
    }

    private void rebuildGlobalErrorsTree() {
        if (globalErrorsTreeView == null) {
            return;
        }
        Set<String> expandedKeys = new HashSet<>();
        if (globalErrorsTreeView.getRoot() != null) {
            for (TreeItem<Object> child : globalErrorsTreeView.getRoot().getChildren()) {
                if (child.isExpanded() && child.getValue() instanceof ErrorEntry e) {
                    expandedKeys.add(e.getServerLabel() + "|" + e.getSourceKey() + "|" + e.getFingerprint());
                }
            }
        }

        TreeItem<Object> rootItem = new TreeItem<>("ROOT");
        for (ErrorEntry entry : errorInboxService.getEntries()) {
            TreeItem<Object> entryNode = new TreeItem<>(entry);
            List<ErrorEntry.ErrorOccurrence> occs = entry.getOccurrences();
            if (occs.size() > 1) {
                for (ErrorEntry.ErrorOccurrence occ : occs) {
                    entryNode.getChildren().add(new TreeItem<>(new OccurrenceNode(entry, occ)));
                }
                String key = entry.getServerLabel() + "|" + entry.getSourceKey() + "|" + entry.getFingerprint();
                entryNode.setExpanded(expandedKeys.contains(key));
            }
            rootItem.getChildren().add(entryNode);
        }
        globalErrorsTreeView.setRoot(rootItem);
    }

    private void setGlobalErrorsVisible(boolean visible) {
        if (visible) {
            if (!verticalSplitPane.getItems().contains(globalErrorsPane)) {
                verticalSplitPane.getItems().add(globalErrorsPane);
                verticalSplitPane.setDividerPositions(0.70);
            }
        } else {
            if (maximizeErrorsBtn != null && maximizeErrorsBtn.isSelected()) {
                maximizeErrorsBtn.setSelected(false);
                maximizeErrorsBtn.setText("Full Screen");
            }
            if (!verticalSplitPane.getItems().contains(mainSplitPane)) {
                verticalSplitPane.getItems().add(0, mainSplitPane);
            }
            verticalSplitPane.getItems().remove(globalErrorsPane);
        }
    }

    private void setGlobalErrorsMaximized(boolean maximized) {
        maximizeErrorsBtn.setText(maximized ? "Restore" : "Full Screen");
        if (maximized) {
            if (!verticalSplitPane.getItems().contains(globalErrorsPane)) {
                verticalSplitPane.getItems().add(globalErrorsPane);
            }
            verticalSplitPane.getItems().remove(mainSplitPane);
        } else {
            if (!verticalSplitPane.getItems().contains(mainSplitPane)) {
                verticalSplitPane.getItems().add(0, mainSplitPane);
            }
            verticalSplitPane.setDividerPositions(0.70);
        }
    }

    private void updateGlobalErrorsBadge() {
        if (globalErrorsBtn != null) {
            globalErrorsBtn.setText("Errors (" + errorInboxService.getEntries().size() + ")");
        }
    }

    private void exportGlobalErrorReport() {
        if (errorInboxService.getEntries().isEmpty()) {
            showError("No Errors", "There are no stored errors to export.");
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Export Error Summary Report");
        chooser.setInitialFileName("error-summary-report.md");
        File dest = chooser.showSaveDialog(getWindow());
        if (dest == null) {
            return;
        }
        try {
            errorInboxService.exportReport(dest.toPath());
        } catch (IOException ex) {
            showError("Export Failed", ex.getMessage());
        }
    }

    private void jumpToErrorTarget(String connectionId, String sourceKey, long lineNumber) {
        if (maximizeErrorsBtn != null && maximizeErrorsBtn.isSelected()) {
            maximizeErrorsBtn.setSelected(false);
            setGlobalErrorsMaximized(false);
        }
        if (getWindow() instanceof Stage stage) {
            stage.setIconified(false);
            stage.toFront();
            stage.requestFocus();
        }
        for (Tab tab : connectionsTabPane.getTabs()) {
            if (tab instanceof ConnectionTab connTab && connTab.getConnectionId().equals(connectionId)) {
                connectionsTabPane.getSelectionModel().select(connTab);
                if (connTab.focusAndJumpToLine(sourceKey, lineNumber)) {
                    return;
                }
            }
        }
        // Fallback: try matching by sourceKey on any open connection
        for (Tab tab : connectionsTabPane.getTabs()) {
            if (tab instanceof ConnectionTab connTab && connTab.focusAndJumpToLine(sourceKey, lineNumber)) {
                connectionsTabPane.getSelectionModel().select(connTab);
                return;
            }
        }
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

    private static final class ProfileTreeCell extends TreeCell<Object> {
        @Override
        protected void updateItem(Object item, boolean empty) {
            super.updateItem(item, empty);
            if (empty || item == null) {
                setGraphic(null);
                setText(null);
            } else if (item instanceof String groupLabel) {
                Label lbl = new Label(groupLabel);
                lbl.setStyle("-fx-font-weight: bold; -fx-opacity: 0.85;");
                setGraphic(lbl);
                setText(null);
            } else if (item instanceof ServerProfile profile) {
                String star = profile.isFavorite() ? "* " : "";
                Label nameLbl = new Label(star + profile);
                Region spacer = new Region();
                HBox.setHgrow(spacer, Priority.ALWAYS);

                HBox row = new HBox(6, nameLbl, spacer);
                row.setAlignment(Pos.CENTER_LEFT);

                String grp = profile.getGroup();
                if (!grp.isEmpty()) {
                    Label badge = new Label(grp.toUpperCase(Locale.ROOT));
                    badge.setStyle(badgeStyle(grp));
                    row.getChildren().add(badge);
                }
                setGraphic(row);
                setText(null);
            }
        }

        private static String badgeStyle(String group) {
            String lower = group.toLowerCase(Locale.ROOT);
            String bg = "#30363d";
            String fg = "#e6edf3";
            if (lower.contains("prod")) {
                bg = "#6e1b1b";
                fg = "#ff7b72";
            } else if (lower.contains("stag")) {
                bg = "#4d3800";
                fg = "#e3b341";
            } else if (lower.contains("dev")) {
                bg = "#123456";
                fg = "#79c0ff";
            }
            return "-fx-background-color: " + bg + "; -fx-text-fill: " + fg
                    + "; -fx-font-size: 10px; -fx-font-weight: bold; -fx-padding: 1 6 1 6; -fx-background-radius: 8;";
        }
    }
}
