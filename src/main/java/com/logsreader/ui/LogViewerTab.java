package com.logsreader.ui;

import com.logsreader.model.LogLevel;
import com.logsreader.model.LogLine;
import com.logsreader.service.LogFilter;
import com.logsreader.service.SshService;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.Tab;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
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
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Self-contained closable tab that streams, filters, and exports a single remote log file.
 */
public class LogViewerTab extends Tab {
    private static final int MAX_BUFFERED_LINES = 50_000;

    private final SshService sshService;
    private final String remoteFilePath;
    private final LogFilter logFilter = new LogFilter();

    private final ObservableList<LogLine> allLogLines = FXCollections.observableArrayList();
    private final FilteredList<LogLine> filteredLogLines = new FilteredList<>(allLogLines, logFilter::matches);
    private final ConcurrentLinkedQueue<String> incomingQueue = new ConcurrentLinkedQueue<>();
    private final AtomicLong lineCounter = new AtomicLong(0);

    private SshService.TailHandle activeTail;
    private Timeline flushTimeline;
    private boolean tailPaused = false;

    private ComboBox<Integer> initialLinesBox;
    private ToggleButton pauseResumeBtn;
    private CheckBox autoScrollCheck;
    private TextField searchField;
    private ToggleButton regexToggle;
    private ToggleButton caseToggle;
    private Label regexErrorLabel;
    private ListView<LogLine> logListView;
    private Label streamStateLabel;
    private Label lineStatsLabel;

    public LogViewerTab(SshService sshService, String remoteFilePath) {
        this.sshService = sshService;
        this.remoteFilePath = remoteFilePath;

        String fileName = new File(remoteFilePath).getName();
        setText(fileName.isEmpty() ? remoteFilePath : fileName);
        setTooltip(new Tooltip(remoteFilePath));
        setClosable(true);

        setContent(buildContent());
        startFlushTimer();
        setOnClosed(e -> dispose());

        startTailing();
    }

    public String getRemoteFilePath() {
        return remoteFilePath;
    }

    public void dispose() {
        if (flushTimeline != null) {
            flushTimeline.stop();
        }
        stopTail();
    }

    private VBox buildContent() {
        Label fileLabel = new Label(remoteFilePath);
        fileLabel.setStyle("-fx-font-weight: bold;");

        initialLinesBox = new ComboBox<>(FXCollections.observableArrayList(100, 500, 1000, 5000));
        initialLinesBox.setValue(500);
        initialLinesBox.setTooltip(new Tooltip("Initial lines to load when tailing"));

        Button reloadBtn = new Button("Reload");
        reloadBtn.setOnAction(e -> startTailing());

        pauseResumeBtn = new ToggleButton("Pause");
        pauseResumeBtn.setOnAction(e -> togglePause());

        autoScrollCheck = new CheckBox("Auto-scroll");
        autoScrollCheck.setSelected(true);

        Button clearBtn = new Button("Clear");
        clearBtn.setOnAction(e -> clearLogs());

        Button exportBtn = new Button("Export Filtered");
        exportBtn.setOnAction(e -> exportFilteredLogs());

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox topControls = new HBox(8,
                fileLabel,
                spacer,
                new Label("Tail lines:"),
                initialLinesBox,
                reloadBtn,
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
        regexErrorLabel.setStyle("-fx-text-fill: #f85149; -fx-font-size: 11px; -fx-padding: 0 10 0 10;");

        HBox searchRow = new HBox(6, searchField, regexToggle, caseToggle);
        for (LogLevel level : LogLevel.values()) {
            ToggleButton chip = new ToggleButton(level.getLabel());
            chip.setSelected(true);
            chip.getStyleClass().add("level-chip");
            chip.setOnAction(e -> {
                logFilter.setLevelEnabled(level, chip.isSelected());
                refreshFilteredView();
            });
            searchRow.getChildren().add(chip);
        }
        searchRow.setAlignment(Pos.CENTER_LEFT);
        searchRow.setPadding(new Insets(4, 10, 6, 10));

        logListView = new ListView<>(filteredLogLines);
        logListView.getStyleClass().add("log-list");
        logListView.setCellFactory(lv -> new LogLineCell());
        VBox.setVgrow(logListView, Priority.ALWAYS);

        streamStateLabel = new Label("IDLE");
        streamStateLabel.setStyle("-fx-font-weight: bold;");
        lineStatsLabel = new Label("Lines: 0 / 0");

        HBox footer = new HBox(12, streamStateLabel, lineStatsLabel);
        footer.setAlignment(Pos.CENTER_LEFT);
        footer.getStyleClass().add("status-bar");

        return new VBox(topControls, searchRow, regexErrorLabel, logListView, footer);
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
            allLogLines.remove(0, allLogLines.size() - MAX_BUFFERED_LINES);
        }
        updateLineStats();
        if (autoScrollCheck.isSelected() && !filteredLogLines.isEmpty()) {
            logListView.scrollTo(filteredLogLines.size() - 1);
        }
    }

    public void startTailing() {
        if (!sshService.isConnected()) {
            streamStateLabel.setText("DISCONNECTED");
            return;
        }
        stopTail();
        clearLogs();

        tailPaused = false;
        pauseResumeBtn.setSelected(false);
        pauseResumeBtn.setText("Pause");
        pauseResumeBtn.setDisable(false);
        streamStateLabel.setText("LIVE");

        int initialLines = initialLinesBox.getValue() != null ? initialLinesBox.getValue() : 500;
        try {
            activeTail = sshService.startTail(
                    remoteFilePath,
                    initialLines,
                    incomingQueue::offer,
                    err -> Platform.runLater(() -> streamStateLabel.setText("ERROR: " + err.getMessage())),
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

    private void stopTail() {
        if (activeTail != null) {
            activeTail.stop();
            activeTail = null;
        }
        incomingQueue.clear();
        if (pauseResumeBtn != null) {
            pauseResumeBtn.setDisable(true);
        }
    }

    private void togglePause() {
        tailPaused = pauseResumeBtn.isSelected();
        pauseResumeBtn.setText(tailPaused ? "Resume" : "Pause");
        streamStateLabel.setText(tailPaused ? "PAUSED" : "LIVE");
    }

    private void clearLogs() {
        incomingQueue.clear();
        allLogLines.clear();
        lineCounter.set(0);
        updateLineStats();
    }

    private void exportFilteredLogs() {
        if (filteredLogLines.isEmpty()) {
            showError("Nothing to Export", "There are no visible log lines to export.");
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Export Filtered Logs");
        chooser.setInitialFileName(new File(remoteFilePath).getName() + ".filtered.log");
        File dest = chooser.showSaveDialog(getWindow());
        if (dest == null) {
            return;
        }
        List<String> lines = filteredLogLines.stream().map(LogLine::rawText).toList();
        try {
            Files.write(dest.toPath(), lines, StandardCharsets.UTF_8);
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

    private void updateLineStats() {
        lineStatsLabel.setText("Lines: " + filteredLogLines.size() + " / " + allLogLines.size());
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
