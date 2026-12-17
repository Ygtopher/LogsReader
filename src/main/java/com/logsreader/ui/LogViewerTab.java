package com.logsreader.ui;

import com.logsreader.model.LogLevel;
import com.logsreader.model.LogLine;
import com.logsreader.service.ErrorInboxService;
import com.logsreader.service.LogFilter;
import com.logsreader.service.NotificationService;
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
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.Tab;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Self-contained closable tab that streams, filters, pins, and exports logs from a file,
 * compressed {@code .gz} archive, {@code journalctl} unit, or Docker container.
 */
public class LogViewerTab extends Tab {
    private static final int DEFAULT_MAX_BUFFERED_LINES = 50_000;
    private static final int NORMAL_FLUSH_BATCH_LIMIT = 5_000;
    private static final String INFINITY_OPTION = "All (Infinity)";
    private static final long INITIAL_BURST_GRACE_MS = 1_800L;

    public enum StreamMode {
        FILE,
        JOURNALCTL,
        DOCKER
    }

    private final SshService sshService;
    private final NotificationService notificationService;
    private final ErrorInboxService errorInboxService;
    private final String connectionId;
    private final String serverLabel;
    private final StreamMode streamMode;
    private final String targetName;
    private final String baseTitle;
    private final LogFilter logFilter = new LogFilter();

    private final ObservableList<LogLine> allLogLines = FXCollections.observableArrayList();
    private final ObservableList<LogLine> storedErrors = FXCollections.observableArrayList();
    private final Set<Long> visibleLineNumbers = new HashSet<>();
    private final FilteredList<LogLine> filteredLogLines = new FilteredList<>(allLogLines, this::shouldShowLine);
    private final ConcurrentLinkedQueue<String> incomingQueue = new ConcurrentLinkedQueue<>();
    private final AtomicLong lineCounter = new AtomicLong(0);

    private SshService.TailHandle activeTail;
    private Timeline flushTimeline;
    private boolean tailPaused = false;
    private long tailStartedAtMillis = 0L;
    private int activeBufferLimit = DEFAULT_MAX_BUFFERED_LINES;
    private long clearedBeforeLineNumber = 0L;

    private long errorCount = 0;
    private long warnCount = 0;
    private long infoCount = 0;
    private long unreadErrors = 0;

    private ComboBox<String> initialLinesBox;
    private ComboBox<LogFilter.TimeRange> timeRangeBox;
    private CheckBox groupStackCheck;
    private ToggleButton pauseResumeBtn;
    private CheckBox autoScrollCheck;
    private ToggleButton notifyBtn;
    private ToggleButton storeErrorsBtn;
    private ToggleButton showErrorsPanelBtn;
    private VBox storedErrorsPane;
    private ListView<LogLine> storedErrorsListView;
    private ToggleButton pinBtn;
    private Button restoreBtn;
    private TextField searchField;
    private ToggleButton regexToggle;
    private ToggleButton caseToggle;
    private Label regexErrorLabel;
    private ListView<LogLine> logListView;
    private Label streamStateLabel;
    private Label lineStatsLabel;
    private Label levelStatsLabel;

    public LogViewerTab(
            SshService sshService,
            NotificationService notificationService,
            ErrorInboxService errorInboxService,
            String connectionId,
            String serverLabel,
            StreamMode streamMode,
            String targetName,
            boolean initiallyPinned,
            Consumer<Boolean> onPinToggled,
            Consumer<LogViewerTab> onMoveToSplit,
            Consumer<String> onEditFile
    ) {
        this.sshService = sshService;
        this.notificationService = notificationService;
        this.errorInboxService = errorInboxService;
        this.connectionId = connectionId;
        this.serverLabel = serverLabel;
        this.streamMode = streamMode;
        this.targetName = targetName;

        this.baseTitle = switch (streamMode) {
            case FILE -> {
                String name = new File(targetName).getName();
                yield name.isEmpty() ? targetName : name;
            }
            case JOURNALCTL -> "journal:" + targetName;
            case DOCKER -> "docker:" + targetName;
        };

        setText(baseTitle);
        setTooltip(new Tooltip(streamMode + ": " + targetName));
        setClosable(true);

        setContent(buildContent(initiallyPinned, onPinToggled, onMoveToSplit, onEditFile));
        selectedProperty().addListener((obs, wasSelected, isSelected) -> {
            if (isSelected && unreadErrors > 0) {
                unreadErrors = 0;
                updateTabTitle();
            }
        });

        startFlushTimer();
        setOnClosed(e -> dispose());
        startTailing();
    }

    public String getTargetKey() {
        return streamMode.name() + ":" + targetName;
    }

    public String getRemoteFilePath() {
        return targetName;
    }

    public void dispose() {
        if (flushTimeline != null) {
            flushTimeline.stop();
        }
        stopTail();
    }

    private VBox buildContent(
            boolean initiallyPinned,
            Consumer<Boolean> onPinToggled,
            Consumer<LogViewerTab> onMoveToSplit,
            Consumer<String> onEditFile
    ) {
        Label fileLabel = new Label(targetName);
        fileLabel.setStyle("-fx-font-weight: bold;");

        initialLinesBox = new ComboBox<>(FXCollections.observableArrayList(
                "100", "500", "1000", "5000", "10000", "50000", INFINITY_OPTION));
        initialLinesBox.setEditable(true);
        initialLinesBox.setValue("500");
        initialLinesBox.setPrefWidth(120);
        initialLinesBox.setTooltip(new Tooltip("Enter any number of lines or select 'All (Infinity)' and press Enter/Reload"));
        initialLinesBox.getEditor().setOnAction(e -> startTailing());

        Button reloadBtn = new Button("Reload");
        reloadBtn.setOnAction(e -> startTailing());

        pauseResumeBtn = new ToggleButton("Pause");
        pauseResumeBtn.setOnAction(e -> togglePause());

        autoScrollCheck = new CheckBox("Auto-scroll");
        autoScrollCheck.setSelected(true);

        boolean isArchive = streamMode == StreamMode.FILE && targetName.endsWith(".gz");
        notifyBtn = new ToggleButton("Notify");
        notifyBtn.setSelected(!isArchive);
        notifyBtn.setDisable(isArchive);
        notifyBtn.setTooltip(new Tooltip("Show Windows desktop notification when new ERROR lines arrive"));

        storeErrorsBtn = new ToggleButton("Store Errors");
        storeErrorsBtn.setSelected(true);
        storeErrorsBtn.setTooltip(new Tooltip("Record ERROR lines so you can jump directly to them"));

        showErrorsPanelBtn = new ToggleButton("Errors (0)");
        showErrorsPanelBtn.setTooltip(new Tooltip("Show or hide the Stored Errors list"));
        showErrorsPanelBtn.setOnAction(e -> {
            boolean show = showErrorsPanelBtn.isSelected();
            storedErrorsPane.setVisible(show);
            storedErrorsPane.setManaged(show);
        });

        pinBtn = new ToggleButton(initiallyPinned ? "Pinned" : "Pin");
        pinBtn.setSelected(initiallyPinned);
        pinBtn.setVisible(streamMode == StreamMode.FILE);
        pinBtn.setManaged(streamMode == StreamMode.FILE);
        pinBtn.setTooltip(new Tooltip("Pin favorite log to auto-open on connect"));
        pinBtn.setOnAction(e -> {
            boolean pinned = pinBtn.isSelected();
            pinBtn.setText(pinned ? "Pinned" : "Pin");
            if (onPinToggled != null) {
                onPinToggled.accept(pinned);
            }
        });

        Button splitBtn = new Button("Split");
        splitBtn.setTooltip(new Tooltip("Move tab between primary and side-by-side split pane"));
        splitBtn.setOnAction(e -> {
            if (onMoveToSplit != null) {
                onMoveToSplit.accept(this);
            }
        });

        Button clearBtn = new Button("Clear");
        clearBtn.setTooltip(new Tooltip("Clear the view without deleting buffered logs (use Restore to bring them back)"));
        clearBtn.setOnAction(e -> clearLogsView());

        restoreBtn = new Button("Restore");
        restoreBtn.setDisable(true);
        restoreBtn.setTooltip(new Tooltip("Restore previously cleared log lines"));
        restoreBtn.setOnAction(e -> restoreClearedLogs());

        Button copyBtn = new Button("Copy");
        copyBtn.setTooltip(new Tooltip("Copy selected log lines (or all visible if none selected) [Ctrl+C]"));
        copyBtn.setOnAction(e -> copyLogsToClipboard(false));

        Button exportBtn = new Button("Export");
        exportBtn.setOnAction(e -> exportFilteredLogs());

        Button editBtn = new Button("Edit");
        editBtn.setTooltip(new Tooltip("Open this file in a separate editor window"));
        boolean editableFile = streamMode == StreamMode.FILE && !isArchive && onEditFile != null;
        editBtn.setVisible(editableFile);
        editBtn.setManaged(editableFile);
        editBtn.setOnAction(e -> {
            if (onEditFile != null) {
                onEditFile.accept(targetName);
            }
        });

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox topControls = new HBox(6,
                fileLabel,
                spacer,
                new Label("Lines:"),
                initialLinesBox,
                reloadBtn,
                pauseResumeBtn,
                autoScrollCheck,
                notifyBtn,
                storeErrorsBtn,
                showErrorsPanelBtn,
                pinBtn,
                splitBtn,
                clearBtn,
                restoreBtn,
                copyBtn,
                editBtn,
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

        timeRangeBox = new ComboBox<>(FXCollections.observableArrayList(LogFilter.TimeRange.values()));
        timeRangeBox.setValue(LogFilter.TimeRange.ALL);
        timeRangeBox.setTooltip(new Tooltip("Filter by timestamp window"));
        timeRangeBox.setOnAction(e -> {
            logFilter.setTimeRange(timeRangeBox.getValue());
            refreshFilteredView();
        });

        groupStackCheck = new CheckBox("Group Stack");
        groupStackCheck.setSelected(true);
        groupStackCheck.setTooltip(new Tooltip("Keep multi-line stack traces attached to parent ERROR line"));
        groupStackCheck.setOnAction(e -> {
            logFilter.setGroupStackTraces(groupStackCheck.isSelected());
            refreshFilteredView();
        });

        regexErrorLabel = new Label();
        regexErrorLabel.setStyle("-fx-text-fill: #f85149; -fx-font-size: 11px; -fx-padding: 0 10 0 10;");

        HBox searchRow = new HBox(6, searchField, regexToggle, caseToggle, timeRangeBox, groupStackCheck);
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
        logListView.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        logListView.setCellFactory(lv -> new LogLineCell());
        installLogSelectionAndCopy(logListView);
        VBox.setVgrow(logListView, Priority.ALWAYS);

        storedErrorsPane = buildStoredErrorsPane();

        streamStateLabel = new Label("IDLE");
        streamStateLabel.setStyle("-fx-font-weight: bold;");
        lineStatsLabel = new Label("Lines: 0 / 0");
        levelStatsLabel = new Label("ERR: 0 | WARN: 0 | INFO: 0");

        Region footerSpacer = new Region();
        HBox.setHgrow(footerSpacer, Priority.ALWAYS);

        HBox footer = new HBox(12, streamStateLabel, lineStatsLabel, footerSpacer, levelStatsLabel);
        footer.setAlignment(Pos.CENTER_LEFT);
        footer.getStyleClass().add("status-bar");

        return new VBox(topControls, searchRow, regexErrorLabel, storedErrorsPane, logListView, footer);
    }

    private VBox buildStoredErrorsPane() {
        Label header = new Label("STORED ERRORS (click an error to jump to it in the logs)");
        header.getStyleClass().add("section-header");

        Button clearStoredBtn = new Button("Clear Stored");
        clearStoredBtn.setOnAction(e -> {
            storedErrors.clear();
            updateStoredErrorsButton();
        });

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox headerRow = new HBox(8, header, spacer, clearStoredBtn);
        headerRow.setAlignment(Pos.CENTER_LEFT);
        headerRow.setPadding(new Insets(4, 10, 2, 10));

        storedErrorsListView = new ListView<>(storedErrors);
        storedErrorsListView.setPrefHeight(140);
        storedErrorsListView.getStyleClass().add("log-list");
        storedErrorsListView.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        storedErrorsListView.setCellFactory(lv -> new LogLineCell());
        installCopyShortcutAndMenu(storedErrorsListView);
        storedErrorsListView.setOnMouseClicked(e -> {
            LogLine selected = storedErrorsListView.getSelectionModel().getSelectedItem();
            if (selected != null) {
                jumpToLogLine(selected);
            }
        });

        VBox box = new VBox(headerRow, storedErrorsListView);
        box.setVisible(false);
        box.setManaged(false);
        return box;
    }

    public void jumpToLineNumber(long lineNumber) {
        for (LogLine line : allLogLines) {
            if (line.lineNumber() == lineNumber) {
                jumpToLogLine(line);
                return;
            }
        }
        showError("Line Not Buffered", "Line #" + lineNumber + " is not in the current 50,000-line buffer.");
    }

    private void jumpToLogLine(LogLine target) {
        autoScrollCheck.setSelected(false);

        int idx = indexOfLine(filteredLogLines, target.lineNumber());
        if (idx < 0) {
            // Restore cleared view if needed, ensure ERROR level is enabled, and clear query
            if (target.lineNumber() <= clearedBeforeLineNumber) {
                clearedBeforeLineNumber = 0L;
                updateRestoreButton();
            }
            logFilter.setLevelEnabled(target.level(), true);
            if (!searchField.getText().isEmpty()) {
                searchField.clear();
            }
            refreshFilteredView();
            idx = indexOfLine(filteredLogLines, target.lineNumber());
        }
        if (idx >= 0) {
            logListView.scrollTo(Math.max(0, idx - 3));
            logListView.getSelectionModel().select(idx);
            logListView.requestFocus();
        } else {
            showError("Line No Longer Buffered",
                    "Line #" + target.lineNumber() + " was trimmed from the 50,000-line in-memory buffer.");
        }
    }

    private static int indexOfLine(List<LogLine> lines, long lineNumber) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).lineNumber() == lineNumber) {
                return i;
            }
        }
        return -1;
    }

    private void updateStoredErrorsButton() {
        if (showErrorsPanelBtn != null) {
            showErrorsPanelBtn.setText("Errors (" + storedErrors.size() + ")");
        }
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
        drainIncomingLines(NORMAL_FLUSH_BATCH_LIMIT, false);
    }

    private void drainIncomingLines(int maxLines, boolean suppressNotifications) {
        if (incomingQueue.isEmpty()) {
            return;
        }
        List<LogLine> batch = new ArrayList<>();
        String raw;
        int count = 0;
        long newAlerts = 0;
        long latestAlertLineNum = -1;
        String latestAlertText = null;
        boolean pastInitialBurst = (System.currentTimeMillis() - tailStartedAtMillis) > INITIAL_BURST_GRACE_MS;
        while (count < maxLines && (raw = incomingQueue.poll()) != null) {
            LogLine parsed = LogLine.of(lineCounter.incrementAndGet(), raw);
            batch.add(parsed);
            switch (parsed.level()) {
                case ERROR -> errorCount++;
                case WARN -> warnCount++;
                case INFO -> infoCount++;
                default -> { }
            }
            boolean isAlert = notificationService != null
                    ? notificationService.getAlertConfig().matchesAlert(parsed)
                    : parsed.level() == LogLevel.ERROR;
            if (isAlert) {
                newAlerts++;
                latestAlertLineNum = parsed.lineNumber();
                latestAlertText = parsed.rawText();
                if (storeErrorsBtn != null && storeErrorsBtn.isSelected()) {
                    storedErrors.add(parsed);
                    if (storedErrors.size() > 2_000) {
                        storedErrors.remove(0);
                    }
                    if (errorInboxService != null && pastInitialBurst) {
                        errorInboxService.recordError(connectionId, serverLabel, getTargetKey(), baseTitle, parsed);
                    }
                }
            }
            count++;
        }
        if (batch.isEmpty()) {
            return;
        }
        recomputeVisibleSetForBatch(batch);
        allLogLines.addAll(batch);
        if (activeBufferLimit > 0 && allLogLines.size() > activeBufferLimit) {
            int excess = allLogLines.size() - activeBufferLimit;
            for (int i = 0; i < excess; i++) {
                visibleLineNumbers.remove(allLogLines.get(i).lineNumber());
            }
            allLogLines.remove(0, excess);
        }
        if (newAlerts > 0) {
            updateStoredErrorsButton();
            if (!isSelected()) {
                unreadErrors += newAlerts;
                updateTabTitle();
            }
            if (!suppressNotifications && pastInitialBurst && notificationService != null && notifyBtn.isSelected()) {
                Window w = getWindow();
                boolean focusedHere = isSelected() && w != null && w.isFocused();
                notificationService.notifyAlert(
                        connectionId,
                        getTargetKey(),
                        baseTitle,
                        latestAlertLineNum,
                        newAlerts,
                        latestAlertText,
                        focusedHere
                );
            }
        }
        updateStats();
        if (autoScrollCheck.isSelected() && !filteredLogLines.isEmpty()) {
            logListView.scrollTo(filteredLogLines.size() - 1);
        }
    }

    private boolean shouldShowLine(LogLine line) {
        return visibleLineNumbers.contains(line.lineNumber());
    }

    private void recomputeVisibleSetForBatch(List<LogLine> batch) {
        Instant now = Instant.now();
        boolean parentVisible = !allLogLines.isEmpty()
                && visibleLineNumbers.contains(allLogLines.get(allLogLines.size() - 1).lineNumber());
        for (LogLine line : batch) {
            boolean show = computeVisibility(line, parentVisible, now);
            if (show) {
                visibleLineNumbers.add(line.lineNumber());
            }
            parentVisible = show;
        }
    }

    private void recomputeAllVisible() {
        visibleLineNumbers.clear();
        Instant now = Instant.now();
        boolean parentVisible = false;
        for (LogLine line : allLogLines) {
            boolean show = computeVisibility(line, parentVisible, now);
            if (show) {
                visibleLineNumbers.add(line.lineNumber());
            }
            parentVisible = show;
        }
    }

    private boolean computeVisibility(LogLine line, boolean parentVisible, Instant now) {
        if (line.lineNumber() <= clearedBeforeLineNumber) {
            return false;
        }
        if (logFilter.isGroupStackTraces() && line.stackTraceContinuation() && parentVisible) {
            return true;
        }
        return logFilter.matches(line, now);
    }

    public void startTailing() {
        if (!sshService.isConnected()) {
            streamStateLabel.setText("DISCONNECTED");
            return;
        }
        stopTail();
        clearLogs();

        tailPaused = false;
        tailStartedAtMillis = System.currentTimeMillis();
        pauseResumeBtn.setSelected(false);
        pauseResumeBtn.setText("Pause");
        boolean isArchive = streamMode == StreamMode.FILE && targetName.endsWith(".gz");
        pauseResumeBtn.setDisable(isArchive);
        streamStateLabel.setText(isArchive ? "ARCHIVE (.gz)" : "LIVE");

        int initialLines = parseRequestedLines();
        activeBufferLimit = initialLines < 0 ? -1 : Math.max(DEFAULT_MAX_BUFFERED_LINES, initialLines + 10_000);
        try {
            activeTail = switch (streamMode) {
                case FILE -> sshService.startTail(
                        targetName,
                        initialLines,
                        incomingQueue::offer,
                        err -> Platform.runLater(() -> streamStateLabel.setText("ERROR: " + err.getMessage())),
                        () -> Platform.runLater(() -> {
                            if (!tailPaused && !isArchive) {
                                streamStateLabel.setText("ENDED");
                            }
                        })
                );
                case JOURNALCTL -> sshService.startJournalTail(
                        targetName,
                        initialLines,
                        incomingQueue::offer,
                        err -> Platform.runLater(() -> streamStateLabel.setText("ERROR: " + err.getMessage())),
                        () -> Platform.runLater(() -> {
                            if (!tailPaused) {
                                streamStateLabel.setText("ENDED");
                            }
                        })
                );
                case DOCKER -> sshService.startDockerTail(
                        targetName,
                        initialLines,
                        incomingQueue::offer,
                        err -> Platform.runLater(() -> streamStateLabel.setText("ERROR: " + err.getMessage())),
                        () -> Platform.runLater(() -> {
                            if (!tailPaused) {
                                streamStateLabel.setText("ENDED");
                            }
                        })
                );
            };
        } catch (Exception ex) {
            streamStateLabel.setText("ERROR");
            showError("Failed to Start Tail", ex.getMessage());
        }
    }

    private int parseRequestedLines() {
        String raw = initialLinesBox.isEditable()
                ? initialLinesBox.getEditor().getText()
                : initialLinesBox.getValue();
        if (raw == null || raw.isBlank()) {
            return 500;
        }
        String trimmed = raw.trim();
        if (INFINITY_OPTION.equalsIgnoreCase(trimmed)
                || "all".equalsIgnoreCase(trimmed)
                || "infinity".equalsIgnoreCase(trimmed)
                || "inf".equalsIgnoreCase(trimmed)) {
            return -1;
        }
        try {
            int parsed = Integer.parseInt(trimmed);
            return parsed < 0 ? -1 : parsed;
        } catch (NumberFormatException ex) {
            initialLinesBox.getEditor().setText("500");
            return 500;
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

    private void clearLogsView() {
        // Drain any already-received lines before capturing the clear watermark so
        // pre-clear lines or partial multi-line blocks cannot leak into the cleared view.
        drainIncomingLines(Integer.MAX_VALUE, true);
        clearedBeforeLineNumber = lineCounter.get();
        refreshFilteredView();
        updateRestoreButton();
    }

    private void restoreClearedLogs() {
        clearedBeforeLineNumber = 0L;
        refreshFilteredView();
        updateRestoreButton();
    }

    private void updateRestoreButton() {
        if (restoreBtn == null) {
            return;
        }
        if (clearedBeforeLineNumber > 0) {
            long hiddenCount = allLogLines.stream()
                    .filter(l -> l.lineNumber() <= clearedBeforeLineNumber)
                    .count();
            restoreBtn.setDisable(hiddenCount == 0);
            restoreBtn.setText(hiddenCount > 0 ? "Restore (" + hiddenCount + ")" : "Restore");
        } else {
            restoreBtn.setDisable(true);
            restoreBtn.setText("Restore");
        }
    }

    private void clearLogs() {
        incomingQueue.clear();
        visibleLineNumbers.clear();
        allLogLines.clear();
        storedErrors.clear();
        clearedBeforeLineNumber = 0L;
        lineCounter.set(0);
        errorCount = 0;
        warnCount = 0;
        infoCount = 0;
        unreadErrors = 0;
        updateRestoreButton();
        updateStoredErrorsButton();
        updateTabTitle();
        updateStats();
    }

    private void installLogSelectionAndCopy(ListView<LogLine> listView) {
        KeyCombination ctrlC = new KeyCodeCombination(KeyCode.C, KeyCombination.CONTROL_DOWN);
        KeyCombination ctrlA = new KeyCodeCombination(KeyCode.A, KeyCombination.CONTROL_DOWN);
        listView.setOnKeyPressed(e -> {
            if (ctrlC.match(e)) {
                copyLogsToClipboard(false);
                e.consume();
            } else if (ctrlA.match(e)) {
                listView.getSelectionModel().selectAll();
                e.consume();
            }
        });

        MenuItem copySelected = new MenuItem("Copy Selected (Ctrl+C)");
        copySelected.setOnAction(e -> copyLogsToClipboard(false));

        MenuItem copyWithLineNums = new MenuItem("Copy Selected with Line Numbers");
        copyWithLineNums.setOnAction(e -> copyLogsToClipboard(true));

        MenuItem copyAllVisible = new MenuItem("Copy All Visible Lines");
        copyAllVisible.setOnAction(e -> copyAllVisibleToClipboard());

        MenuItem selectAll = new MenuItem("Select All (Ctrl+A)");
        selectAll.setOnAction(e -> listView.getSelectionModel().selectAll());

        listView.setContextMenu(new ContextMenu(copySelected, copyWithLineNums, copyAllVisible, selectAll));
    }

    private void installCopyShortcutAndMenu(ListView<LogLine> listView) {
        KeyCombination ctrlC = new KeyCodeCombination(KeyCode.C, KeyCombination.CONTROL_DOWN);
        listView.setOnKeyPressed(e -> {
            if (ctrlC.match(e)) {
                copySelectedItemsFrom(listView, false);
                e.consume();
            }
        });
        MenuItem copyItem = new MenuItem("Copy Selected (Ctrl+C)");
        copyItem.setOnAction(e -> copySelectedItemsFrom(listView, false));
        listView.setContextMenu(new ContextMenu(copyItem));
    }

    private void copyLogsToClipboard(boolean includeLineNumbers) {
        List<LogLine> selected = logListView.getSelectionModel().getSelectedItems();
        if (selected == null || selected.isEmpty()) {
            copyAllVisibleToClipboard();
            return;
        }
        copyLinesToClipboard(selected, includeLineNumbers);
    }

    private void copySelectedItemsFrom(ListView<LogLine> listView, boolean includeLineNumbers) {
        List<LogLine> selected = listView.getSelectionModel().getSelectedItems();
        if (selected != null && !selected.isEmpty()) {
            copyLinesToClipboard(selected, includeLineNumbers);
        }
    }

    private void copyAllVisibleToClipboard() {
        if (!filteredLogLines.isEmpty()) {
            copyLinesToClipboard(filteredLogLines, false);
        }
    }

    private static void copyLinesToClipboard(List<LogLine> lines, boolean includeLineNumbers) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            LogLine line = lines.get(i);
            if (i > 0) {
                sb.append('\n');
            }
            if (includeLineNumbers) {
                sb.append(line.lineNumber()).append(": ");
            }
            sb.append(line.rawText());
        }
        ClipboardContent content = new ClipboardContent();
        content.putString(sb.toString());
        Clipboard.getSystemClipboard().setContent(content);
    }

    private void exportFilteredLogs() {
        if (filteredLogLines.isEmpty()) {
            showError("Nothing to Export", "There are no visible log lines to export.");
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Export Filtered Logs");
        chooser.setInitialFileName(baseTitle.replace(':', '_') + ".filtered.log");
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
        recomputeAllVisible();
        filteredLogLines.setPredicate(this::shouldShowLine);
        updateStats();
    }

    private void updateTabTitle() {
        if (unreadErrors > 0) {
            setText(baseTitle + " [" + unreadErrors + " ERR]");
        } else {
            setText(baseTitle);
        }
    }

    private void updateStats() {
        lineStatsLabel.setText("Lines: " + filteredLogLines.size() + " / " + allLogLines.size());
        levelStatsLabel.setText("ERR: " + errorCount + " | WARN: " + warnCount + " | INFO: " + infoCount);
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
