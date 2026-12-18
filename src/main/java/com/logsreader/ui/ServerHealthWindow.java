package com.logsreader.ui;

import com.logsreader.service.ServerHealthService;
import com.logsreader.service.SshService;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ChoiceDialog;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;

/**
 * Separate window displaying live Linux server health metrics (CPU, RAM, swap, disk,
 * top processes, PostgreSQL queries, PHP/httpd status) and safe optimization actions.
 */
public class ServerHealthWindow extends Stage {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final SshService sshService;
    private final ExecutorService executor;
    private final String serverLabel;
    private final ServerHealthService healthService = new ServerHealthService();

    private Label cpuLabel;
    private Label ramLabel;
    private Label swapLabel;
    private Label webLabel;
    private TextArea recommendationsArea;
    private TextArea diskArea;
    private TextArea processesArea;
    private TextArea postgresArea;
    private Label statusLabel;
    private Button refreshBtn;

    public ServerHealthWindow(
            Window owner,
            SshService sshService,
            ExecutorService executor,
            String serverLabel
    ) {
        this.sshService = sshService;
        this.executor = executor;
        this.serverLabel = serverLabel;

        if (owner instanceof Stage ownerStage && !ownerStage.getIcons().isEmpty()) {
            getIcons().addAll(ownerStage.getIcons());
        }

        BorderPane root = buildUi();
        Scene scene = new Scene(root, 960, 680);
        if (owner != null && owner.getScene() != null) {
            scene.getStylesheets().addAll(owner.getScene().getStylesheets());
        }
        setScene(scene);
        setTitle("Server Health & Optimization - " + serverLabel);
    }

    public void openAndRefresh() {
        show();
        refreshAsync();
    }

    private BorderPane buildUi() {
        refreshBtn = new Button("Refresh");
        refreshBtn.getStyleClass().add("primary-button");
        refreshBtn.setOnAction(e -> refreshAsync());

        Button dropCacheBtn = new Button("Free RAM Cache");
        dropCacheBtn.setTooltip(new Tooltip("Drop Linux page/dentry/inode caches (sync && drop_caches)"));
        dropCacheBtn.setOnAction(e -> runOptimization(
                "Free Linux Page Cache",
                "Run 'sync && echo 3 > /proc/sys/vm/drop_caches' on " + serverLabel + "?",
                ServerHealthService.buildDropCachesCommand(sshService.sudoPrefix())
        ));

        Button vacuumJournalBtn = new Button("Vacuum Journal (>7d)");
        vacuumJournalBtn.setTooltip(new Tooltip("Reclaim disk space by removing systemd journal logs older than 7 days"));
        vacuumJournalBtn.setOnAction(e -> runOptimization(
                "Vacuum Systemd Journal",
                "Run 'journalctl --vacuum-time=7d' on " + serverLabel + "?",
                ServerHealthService.buildVacuumJournalCommand(sshService.sudoPrefix())
        ));

        Button pgVacuumBtn = new Button("PG VACUUM ANALYZE");
        pgVacuumBtn.setTooltip(new Tooltip("Run PostgreSQL VACUUM ANALYZE to reclaim dead tuples and update planner stats"));
        pgVacuumBtn.setOnAction(e -> runOptimization(
                "PostgreSQL VACUUM ANALYZE",
                "Run 'VACUUM ANALYZE;' on PostgreSQL on " + serverLabel + "?",
                ServerHealthService.buildPostgresVacuumCommand(sshService.sudoPrefix())
        ));

        Button restartSvcBtn = new Button("Restart Service...");
        restartSvcBtn.setTooltip(new Tooltip("Restart a service (httpd, php-fpm, postgresql, nginx, etc.)"));
        restartSvcBtn.setOnAction(e -> promptRestartService());

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox topBar = new HBox(8, refreshBtn, spacer, dropCacheBtn, vacuumJournalBtn, pgVacuumBtn, restartSvcBtn);
        topBar.setAlignment(Pos.CENTER_LEFT);
        topBar.getStyleClass().add("toolbar-bar");
        topBar.setPadding(new Insets(8, 12, 6, 12));

        cpuLabel = new Label("CPU / Uptime: Loading...");
        ramLabel = new Label("RAM: Loading...");
        swapLabel = new Label("Swap: Loading...");
        webLabel = new Label("Web / PHP: Loading...");
        cpuLabel.setStyle("-fx-font-weight: bold;");
        ramLabel.setStyle("-fx-font-weight: bold;");

        VBox summaryBox = new VBox(4, cpuLabel, ramLabel, swapLabel, webLabel);
        summaryBox.setPadding(new Insets(8, 12, 8, 12));

        recommendationsArea = createReadOnlyArea(100);
        diskArea = createReadOnlyArea(150);
        processesArea = createReadOnlyArea(320);
        postgresArea = createReadOnlyArea(320);

        TabPane tabs = new TabPane();
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);

        VBox overviewPane = new VBox(8,
                summaryBox,
                new Label("Recommendations:"), recommendationsArea,
                new Label("Disk Usage:"), diskArea);
        overviewPane.setPadding(new Insets(8, 12, 8, 12));
        VBox.setVgrow(diskArea, Priority.ALWAYS);

        Tab overviewTab = new Tab("Overview & Disk", overviewPane);
        Tab psTab = new Tab("Top Processes (CPU / RAM)", wrapArea(processesArea));
        Tab pgTab = new Tab("PostgreSQL Active Queries", wrapArea(postgresArea));
        tabs.getTabs().addAll(overviewTab, psTab, pgTab);

        statusLabel = new Label("Ready");
        HBox footer = new HBox(12, statusLabel);
        footer.setAlignment(Pos.CENTER_LEFT);
        footer.getStyleClass().add("status-bar");

        BorderPane root = new BorderPane();
        root.setTop(topBar);
        root.setCenter(tabs);
        root.setBottom(footer);
        return root;
    }

    private void refreshAsync() {
        if (!sshService.isConnected()) {
            statusLabel.setText("Disconnected");
            return;
        }
        refreshBtn.setDisable(true);
        statusLabel.setText("Collecting server health metrics...");
        executor.submit(() -> {
            try {
                ServerHealthService.HealthReport report = healthService.collect(sshService);
                Platform.runLater(() -> {
                    refreshBtn.setDisable(false);
                    applyReport(report);
                    statusLabel.setText("Updated at " + LocalTime.now().format(TIME_FMT));
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    refreshBtn.setDisable(false);
                    statusLabel.setText("Failed: " + ex.getMessage());
                });
            }
        });
    }

    private void applyReport(ServerHealthService.HealthReport r) {
        cpuLabel.setText("CPU (" + r.cpuCores() + " core(s)) | " + r.uptimeLine());
        long pct = r.memTotalMb() > 0 ? Math.round((r.memUsedMb() * 100.0) / r.memTotalMb()) : 0;
        ramLabel.setText("RAM: " + r.memUsedMb() + " MB used / " + r.memTotalMb() + " MB total ("
                + pct + "% used, " + r.memAvailableMb() + " MB available)");
        swapLabel.setText("Swap: " + r.swapUsedMb() + " MB used / " + r.swapTotalMb() + " MB total");
        webLabel.setText(r.webPhpStatus().replace('\n', ' '));

        recommendationsArea.setText(String.join("\n", r.recommendations()));
        diskArea.setText(r.diskOutput());
        processesArea.setText(r.topProcessesOutput());
        postgresArea.setText(r.postgresQueriesOutput());
    }

    private void runOptimization(String title, String question, String command) {
        if (!sshService.isConnected()) {
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION, question, ButtonType.OK, ButtonType.CANCEL);
        confirm.initOwner(this);
        confirm.setTitle(title);
        confirm.setHeaderText(title);
        Optional<ButtonType> choice = confirm.showAndWait();
        if (choice.isEmpty() || choice.get() != ButtonType.OK) {
            return;
        }

        statusLabel.setText("Running " + title + "...");
        executor.submit(() -> {
            try {
                String out = sshService.executeCommand(command);
                Platform.runLater(() -> {
                    statusLabel.setText(title + " completed");
                    if (out != null && !out.isBlank()) {
                        Alert info = new Alert(Alert.AlertType.INFORMATION);
                        info.initOwner(this);
                        info.setTitle(title + " Output");
                        info.setHeaderText(title + " completed");
                        TextArea area = createReadOnlyArea(220);
                        area.setText(out.trim());
                        info.getDialogPane().setContent(area);
                        info.showAndWait();
                    }
                    refreshAsync();
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    statusLabel.setText(title + " failed: " + ex.getMessage());
                    Alert err = new Alert(Alert.AlertType.ERROR, ex.getMessage(), ButtonType.OK);
                    err.initOwner(this);
                    err.setTitle(title + " Failed");
                    err.showAndWait();
                });
            }
        });
    }

    private void promptRestartService() {
        List<String> services = List.of("httpd", "php-fpm", "postgresql", "nginx", "mariadb", "redis", "docker");
        ChoiceDialog<String> dialog = new ChoiceDialog<>("httpd", services);
        dialog.initOwner(this);
        dialog.setTitle("Restart Service");
        dialog.setHeaderText("Select a service to restart on " + serverLabel);
        dialog.setContentText("Service:");
        dialog.showAndWait().ifPresent(svc -> runOptimization(
                "Restart " + svc,
                "Restart service '" + svc + "' on " + serverLabel + "?",
                ServerHealthService.buildRestartServiceCommand(svc, sshService.sudoPrefix())
        ));
    }

    private static TextArea createReadOnlyArea(double prefHeight) {
        TextArea area = new TextArea();
        area.setEditable(false);
        area.setPrefHeight(prefHeight);
        area.setStyle("-fx-font-family: 'Consolas', 'Courier New', monospace; -fx-font-size: 12px;");
        return area;
    }

    private static VBox wrapArea(TextArea area) {
        VBox box = new VBox(area);
        box.setPadding(new Insets(8, 12, 8, 12));
        VBox.setVgrow(area, Priority.ALWAYS);
        return box;
    }
}
