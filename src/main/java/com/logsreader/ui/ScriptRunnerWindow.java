package com.logsreader.ui;

import com.logsreader.service.SshService;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.transformation.FilteredList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Separate window that executes a remote {@code .sh} script over SSH and streams
 * stdout/stderr output in real time with Stop, Re-run, Clear, and Copy controls.
 */
public class ScriptRunnerWindow extends Stage {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final SshService sshService;
    private final String serverLabel;
    private final String remoteScriptPath;

    private ComboBox<String> shellBox;
    private TextField argsField;
    private CheckBox sudoCheck;
    private Button runBtn;
    private Button stopBtn;
    private TextArea outputArea;
    private TextField inputField;
    private Button sendInputBtn;
    private Button eofBtn;
    private Label statusLabel;

    private SshService.TailHandle activeHandle;
    private boolean running = false;

    public ScriptRunnerWindow(
            Window owner,
            SshService sshService,
            String serverLabel,
            String remoteScriptPath,
            String initialShell,
            String initialArgs,
            boolean initialUseSudo
    ) {
        this.sshService = sshService;
        this.serverLabel = serverLabel;
        this.remoteScriptPath = remoteScriptPath;

        if (owner instanceof Stage ownerStage && !ownerStage.getIcons().isEmpty()) {
            getIcons().addAll(ownerStage.getIcons());
        }

        BorderPane root = buildUi(initialShell, initialArgs, initialUseSudo);
        Scene scene = new Scene(root, 900, 580);
        if (owner != null && owner.getScene() != null) {
            scene.getStylesheets().addAll(owner.getScene().getStylesheets());
        }
        setScene(scene);
        setTitle("Run Script: " + remoteScriptPath + " (" + serverLabel + ")");

        setOnCloseRequest(e -> stopExecution());
    }

    /**
     * Prompts the user for optional arguments and sudo confirmation before launching the runner window.
     */
    public static void promptAndRun(
            Window owner,
            SshService sshService,
            String serverLabel,
            String remoteScriptPath
    ) {
        promptAndRun(owner, sshService, serverLabel, remoteScriptPath, List.of());
    }

    /**
     * Prompts the user for shell ({@code sh}/{@code bash}), optional arguments (with quick file
     * picker from the current directory), and sudo confirmation before launching the runner window.
     */
    public static void promptAndRun(
            Window owner,
            SshService sshService,
            String serverLabel,
            String remoteScriptPath,
            List<String> directoryFileNames
    ) {
        if (!sshService.isConnected()) {
            Alert alert = new Alert(Alert.AlertType.ERROR, "Connect to the server first.", ButtonType.OK);
            alert.initOwner(owner);
            alert.setTitle("Not Connected");
            alert.showAndWait();
            return;
        }

        Dialog<RunConfig> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle("Run Shell Script");
        dialog.setHeaderText("Execute " + remoteScriptPath + " on " + serverLabel + "?");

        ButtonType runType = new ButtonType("Run Script", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(runType, ButtonType.CANCEL);

        ComboBox<String> shellInput = new ComboBox<>();
        shellInput.getItems().addAll("sh", "bash");
        shellInput.setValue("sh");

        TextField argsInput = new TextField();
        argsInput.setPromptText("Optional arguments (e.g. base_file.sql.gz)");
        argsInput.setPrefWidth(340);

        String scriptFileName = remoteScriptPath.contains("/")
                ? remoteScriptPath.substring(remoteScriptPath.lastIndexOf('/') + 1)
                : remoteScriptPath;
        List<String> allFileArgs = new ArrayList<>();
        if (directoryFileNames != null) {
            for (String name : directoryFileNames) {
                if (name != null && !name.isBlank() && !name.equals(scriptFileName)) {
                    allFileArgs.add(name);
                }
            }
        }
        FilteredList<String> filteredFileArgs = new FilteredList<>(
                FXCollections.observableArrayList(allFileArgs), s -> true);
        ComboBox<String> fileArgPicker = new ComboBox<>(filteredFileArgs);
        fileArgPicker.setEditable(true);
        fileArgPicker.setPromptText("Search or pick a file from this folder...");
        fileArgPicker.setPrefWidth(340);
        fileArgPicker.setDisable(allFileArgs.isEmpty());

        boolean[] updatingPicker = {false};
        fileArgPicker.getEditor().textProperty().addListener((obs, oldText, newText) -> {
            if (updatingPicker[0]) {
                return;
            }
            String q = newText == null ? "" : newText.trim().toLowerCase(Locale.ROOT);
            if (!q.isEmpty() && allFileArgs.contains(newText)) {
                return;
            }
            updatingPicker[0] = true;
            try {
                filteredFileArgs.setPredicate(item -> q.isEmpty() || item.toLowerCase(Locale.ROOT).contains(q));
                if (!filteredFileArgs.isEmpty() && fileArgPicker.isFocused() && !fileArgPicker.isShowing()) {
                    fileArgPicker.show();
                }
            } finally {
                updatingPicker[0] = false;
            }
        });

        fileArgPicker.setOnAction(e -> {
            if (updatingPicker[0]) {
                return;
            }
            String chosen = fileArgPicker.getValue();
            if (chosen == null || !allFileArgs.contains(chosen)) {
                return;
            }
            String formatted = formatArgumentToken(chosen);
            String current = argsInput.getText() == null ? "" : argsInput.getText().trim();
            argsInput.setText(current.isEmpty() ? formatted : current + " " + formatted);
            Platform.runLater(() -> {
                updatingPicker[0] = true;
                try {
                    fileArgPicker.setValue(null);
                    fileArgPicker.getEditor().clear();
                    filteredFileArgs.setPredicate(s -> true);
                } finally {
                    updatingPicker[0] = false;
                }
            });
        });

        CheckBox sudoInput = new CheckBox("Run with sudo");
        sudoInput.setSelected(sshService.isUseSudoEnabled());
        sudoInput.setDisable(!sshService.isUseSudoEnabled());

        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(10);
        grid.setPadding(new Insets(12));
        grid.add(new Label("Script:"), 0, 0);
        grid.add(new Label(remoteScriptPath), 1, 0);
        grid.add(new Label("Shell:"), 0, 1);
        grid.add(shellInput, 1, 1);
        grid.add(new Label("Pick File Arg:"), 0, 2);
        grid.add(fileArgPicker, 1, 2);
        grid.add(new Label("Arguments:"), 0, 3);
        grid.add(argsInput, 1, 3);
        grid.add(sudoInput, 1, 4);
        dialog.getDialogPane().setContent(grid);

        dialog.setResultConverter(btn -> btn == runType
                ? new RunConfig(shellInput.getValue(), argsInput.getText(), sudoInput.isSelected())
                : null);

        Optional<RunConfig> choice = dialog.showAndWait();
        choice.ifPresent(cfg -> {
            ScriptRunnerWindow window = new ScriptRunnerWindow(
                    owner, sshService, serverLabel, remoteScriptPath, cfg.shell(), cfg.args(), cfg.useSudo());
            window.show();
            window.startExecution();
        });
    }

    static String formatArgumentToken(String fileName) {
        if (fileName == null || fileName.isEmpty()) {
            return "";
        }
        return fileName.chars().anyMatch(Character::isWhitespace)
                ? SshService.shellQuote(fileName)
                : fileName;
    }

    private record RunConfig(String shell, String args, boolean useSudo) {
    }

    private BorderPane buildUi(String initialShell, String initialArgs, boolean initialUseSudo) {
        Label scriptLabel = new Label(remoteScriptPath);
        scriptLabel.setStyle("-fx-font-weight: bold;");

        shellBox = new ComboBox<>();
        shellBox.getItems().addAll("sh", "bash");
        shellBox.setValue("bash".equalsIgnoreCase(initialShell) ? "bash" : "sh");

        argsField = new TextField(initialArgs == null ? "" : initialArgs);
        argsField.setPromptText("Arguments...");
        HBox.setHgrow(argsField, Priority.ALWAYS);

        sudoCheck = new CheckBox("sudo");
        sudoCheck.setSelected(initialUseSudo);
        sudoCheck.setDisable(!sshService.isUseSudoEnabled());

        runBtn = new Button("Run");
        runBtn.getStyleClass().add("primary-button");
        runBtn.setOnAction(e -> startExecution());

        stopBtn = new Button("Stop");
        stopBtn.setDisable(true);
        stopBtn.setOnAction(e -> stopExecution());

        Button clearBtn = new Button("Clear");
        clearBtn.setOnAction(e -> outputArea.clear());

        Button copyBtn = new Button("Copy");
        copyBtn.setOnAction(e -> {
            ClipboardContent content = new ClipboardContent();
            content.putString(outputArea.getText());
            Clipboard.getSystemClipboard().setContent(content);
        });

        HBox topBar = new HBox(8,
                scriptLabel,
                shellBox,
                new Label("Args:"), argsField,
                sudoCheck, runBtn, stopBtn, clearBtn, copyBtn);
        topBar.setAlignment(Pos.CENTER_LEFT);
        topBar.getStyleClass().add("toolbar-bar");
        topBar.setPadding(new Insets(8, 12, 6, 12));

        outputArea = new TextArea();
        outputArea.setEditable(false);
        outputArea.setStyle("-fx-font-family: 'Consolas', 'Courier New', monospace; -fx-font-size: 13px;");

        inputField = new TextField();
        inputField.setPromptText("Type script input and press Enter (e.g. y, 1, or a value)...");
        inputField.setDisable(true);
        inputField.setOnAction(e -> sendCurrentInput());
        HBox.setHgrow(inputField, Priority.ALWAYS);

        sendInputBtn = new Button("Send");
        sendInputBtn.setDisable(true);
        sendInputBtn.setOnAction(e -> sendCurrentInput());

        eofBtn = new Button("Ctrl+D");
        eofBtn.setDisable(true);
        eofBtn.setOnAction(e -> sendEofSignal());

        HBox inputBar = new HBox(8, new Label("Input:"), inputField, sendInputBtn, eofBtn);
        inputBar.setAlignment(Pos.CENTER_LEFT);
        inputBar.setPadding(new Insets(6, 12, 6, 12));

        statusLabel = new Label("Ready");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox footer = new HBox(12, statusLabel, spacer, new Label(serverLabel));
        footer.setAlignment(Pos.CENTER_LEFT);
        footer.getStyleClass().add("status-bar");

        VBox bottomBox = new VBox(inputBar, footer);

        BorderPane root = new BorderPane();
        root.setTop(topBar);
        root.setCenter(outputArea);
        root.setBottom(bottomBox);
        return root;
    }

    public void startExecution() {
        if (running) {
            return;
        }
        if (!sshService.isConnected()) {
            statusLabel.setText("Disconnected");
            return;
        }
        running = true;
        setRunningControls(true);
        String shell = shellBox.getValue();
        String args = argsField.getText();
        boolean useSudo = sudoCheck.isSelected();
        String cmdPreview = SshService.buildScriptCommand(
                remoteScriptPath, args, useSudo ? "(sudo) " : "", shell);
        appendLine("=== [" + LocalTime.now().format(TIME_FMT) + "] Running: " + cmdPreview + " ===");
        statusLabel.setText("Running...");
        inputField.requestFocus();

        try {
            activeHandle = sshService.startScriptExecution(
                    remoteScriptPath,
                    args,
                    useSudo,
                    shell,
                    line -> Platform.runLater(() -> appendLine(stripAnsi(line))),
                    errLine -> Platform.runLater(() -> appendLine("[STDERR] " + stripAnsi(errLine))),
                    err -> Platform.runLater(() -> appendLine("[ERROR] " + err.getMessage())),
                    exitCode -> Platform.runLater(() -> {
                        running = false;
                        activeHandle = null;
                        setRunningControls(false);
                        if (exitCode == 0) {
                            statusLabel.setText("Finished (exit code 0)");
                            appendLine("=== Finished with exit code 0 ===");
                        } else if (exitCode < 0) {
                            statusLabel.setText("Stopped / terminated");
                            appendLine("=== Stopped ===");
                        } else {
                            statusLabel.setText("Failed (exit code " + exitCode + ")");
                            appendLine("=== Exited with code " + exitCode + " ===");
                        }
                    })
            );
        } catch (Exception ex) {
            running = false;
            setRunningControls(false);
            statusLabel.setText("Failed to start");
            appendLine("[ERROR] " + ex.getMessage());
        }
    }

    private void sendCurrentInput() {
        if (!running || activeHandle == null) {
            return;
        }
        String text = inputField.getText() == null ? "" : inputField.getText();
        inputField.clear();
        try {
            activeHandle.sendInput(text + "\n");
        } catch (Exception ex) {
            appendLine("[ERROR] Failed to send input: " + ex.getMessage());
        }
    }

    private void sendEofSignal() {
        if (!running || activeHandle == null) {
            return;
        }
        try {
            activeHandle.sendEof();
            appendLine("[EOF sent]");
        } catch (Exception ex) {
            appendLine("[ERROR] Failed to send EOF: " + ex.getMessage());
        }
    }

    private void setRunningControls(boolean isRunning) {
        runBtn.setDisable(isRunning);
        stopBtn.setDisable(!isRunning);
        inputField.setDisable(!isRunning);
        sendInputBtn.setDisable(!isRunning);
        eofBtn.setDisable(!isRunning);
    }

    private void stopExecution() {
        if (activeHandle != null) {
            activeHandle.stop();
            activeHandle = null;
        }
        running = false;
        setRunningControls(false);
        statusLabel.setText("Stopped");
    }

    static String stripAnsi(String text) {
        return text == null ? "" : text.replaceAll("\\u001B\\[[;\\d]*[A-Za-z]", "");
    }

    private void appendLine(String line) {
        outputArea.appendText(line + "\n");
    }
}
