package com.logsreader.ui;

import com.logsreader.service.SshService;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.concurrent.ExecutorService;

/**
 * Separate window for safely editing a remote Linux file over SFTP/sudo with
 * SHA-256 conflict detection, optional {@code .bak} backups, find/replace, and diff preview.
 */
public class RemoteFileEditorWindow extends Stage {
    private static final long SOFT_WARN_BYTES = 5L * 1024 * 1024;
    private static final long HARD_MAX_BYTES = 15L * 1024 * 1024;
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final SshService sshService;
    private final ExecutorService executor;
    private final String serverLabel;
    private final String remotePath;
    private final Runnable onSavedCallback;

    private TextArea editorArea;
    private TextField findField;
    private TextField replaceField;
    private CheckBox backupCheck;
    private Button saveBtn;
    private Button reloadBtn;
    private Button diffBtn;
    private Label statusLabel;
    private Label metaLabel;

    private String originalContent = "";
    private String originalSha256 = "";
    private boolean originalCrlf = false;
    private boolean dirty = false;
    private boolean busy = false;
    private int lastFindIndex = 0;

    public RemoteFileEditorWindow(
            Window owner,
            SshService sshService,
            ExecutorService executor,
            String serverLabel,
            String remotePath,
            Runnable onSavedCallback
    ) {
        this.sshService = sshService;
        this.executor = executor;
        this.serverLabel = serverLabel;
        this.remotePath = remotePath;
        this.onSavedCallback = onSavedCallback;

        if (owner instanceof Stage ownerStage && !ownerStage.getIcons().isEmpty()) {
            getIcons().addAll(ownerStage.getIcons());
        }

        BorderPane root = buildUi();
        Scene scene = new Scene(root, 980, 680);
        if (owner != null && owner.getScene() != null) {
            scene.getStylesheets().addAll(owner.getScene().getStylesheets());
        }
        installShortcuts(scene);
        setScene(scene);
        updateWindowTitle();

        setOnCloseRequest(e -> {
            if (dirty && !confirmDiscardChanges("Close Editor", "You have unsaved changes in " + remotePath + ".")) {
                e.consume();
            }
        });
    }

    /**
     * Checks remote file size, loads content asynchronously, and shows this window once ready.
     */
    public void openAsync() {
        if (!sshService.isConnected()) {
            showAlert(Alert.AlertType.ERROR, "Not Connected", "Connect to the server before editing files.");
            return;
        }
        setBusy(true, "Checking remote file...");
        show();

        executor.submit(() -> {
            try {
                long sizeBytes = sshService.getRemoteFileSize(remotePath);
                if (sizeBytes > HARD_MAX_BYTES) {
                    Platform.runLater(() -> {
                        setBusy(false, "File too large to edit");
                        showAlert(Alert.AlertType.ERROR, "File Too Large",
                                "This file is " + formatBytes(sizeBytes) + ", which exceeds the 15 MB editor safety limit.");
                        close();
                    });
                    return;
                }
                if (sizeBytes > SOFT_WARN_BYTES) {
                    Platform.runLater(() -> {
                        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
                        confirm.initOwner(this);
                        confirm.setTitle("Large File Warning");
                        confirm.setHeaderText("This file is " + formatBytes(sizeBytes));
                        confirm.setContentText("Opening large files in the editor may take a few seconds. Continue?");
                        Optional<ButtonType> choice = confirm.showAndWait();
                        if (choice.isPresent() && choice.get() == ButtonType.OK) {
                            loadRemoteFileAsync();
                        } else {
                            setBusy(false, "Cancelled");
                            close();
                        }
                    });
                    return;
                }
                loadRemoteFileAsync();
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    setBusy(false, "Load failed");
                    showAlert(Alert.AlertType.ERROR, "Failed to Open File", ex.getMessage());
                    close();
                });
            }
        });
    }

    private BorderPane buildUi() {
        Label pathLabel = new Label(remotePath);
        pathLabel.setStyle("-fx-font-weight: bold;");

        saveBtn = new Button("Save (Ctrl+S)");
        saveBtn.getStyleClass().add("primary-button");
        saveBtn.setDisable(true);
        saveBtn.setOnAction(e -> saveAsync(false));

        reloadBtn = new Button("Reload");
        reloadBtn.setTooltip(new Tooltip("Reload file content from the server"));
        reloadBtn.setOnAction(e -> {
            if (!dirty || confirmDiscardChanges("Reload File", "Discard unsaved edits and reload from server?")) {
                loadRemoteFileAsync();
            }
        });

        diffBtn = new Button("View Diff");
        diffBtn.setTooltip(new Tooltip("Preview line-by-line changes before saving"));
        diffBtn.setOnAction(e -> showDiffDialog());

        backupCheck = new CheckBox("Create .bak");
        backupCheck.setSelected(true);
        backupCheck.setTooltip(new Tooltip("Save a .bak backup copy on the server before overwriting"));

        Button runScriptBtn = new Button("Run .sh");
        boolean isShellScript = remotePath != null && remotePath.endsWith(".sh");
        runScriptBtn.setVisible(isShellScript);
        runScriptBtn.setManaged(isShellScript);
        runScriptBtn.setTooltip(new Tooltip("Execute this .sh script on the server"));
        runScriptBtn.setOnAction(e -> ScriptRunnerWindow.promptAndRun(this, sshService, serverLabel, remotePath));

        Region topSpacer = new Region();
        HBox.setHgrow(topSpacer, Priority.ALWAYS);

        HBox topBar = new HBox(8, pathLabel, topSpacer, backupCheck, runScriptBtn, diffBtn, reloadBtn, saveBtn);
        topBar.setAlignment(Pos.CENTER_LEFT);
        topBar.getStyleClass().add("toolbar-bar");
        topBar.setPadding(new Insets(8, 12, 6, 12));

        findField = new TextField();
        findField.setPromptText("Find text...");
        findField.setPrefWidth(220);
        findField.setOnAction(e -> findNext());

        Button findNextBtn = new Button("Find Next");
        findNextBtn.setOnAction(e -> findNext());

        replaceField = new TextField();
        replaceField.setPromptText("Replace with...");
        replaceField.setPrefWidth(220);

        Button replaceBtn = new Button("Replace");
        replaceBtn.setOnAction(e -> replaceCurrent());

        Button replaceAllBtn = new Button("Replace All");
        replaceAllBtn.setOnAction(e -> replaceAll());

        HBox findBar = new HBox(6,
                new Label("Find:"), findField, findNextBtn,
                new Label("Replace:"), replaceField, replaceBtn, replaceAllBtn);
        findBar.setAlignment(Pos.CENTER_LEFT);
        findBar.setPadding(new Insets(4, 12, 6, 12));

        VBox header = new VBox(topBar, findBar);

        editorArea = new TextArea();
        editorArea.setStyle("-fx-font-family: 'Consolas', 'Courier New', monospace; -fx-font-size: 13px;");
        editorArea.textProperty().addListener((obs, oldText, newText) -> {
            dirty = !newText.equals(originalContent);
            updateWindowTitle();
            updateActionStates();
            updateMetaLabel();
        });

        statusLabel = new Label("Ready");
        metaLabel = new Label("0 lines");
        Region footerSpacer = new Region();
        HBox.setHgrow(footerSpacer, Priority.ALWAYS);
        HBox footer = new HBox(12, statusLabel, footerSpacer, metaLabel);
        footer.setAlignment(Pos.CENTER_LEFT);
        footer.getStyleClass().add("status-bar");

        BorderPane root = new BorderPane();
        root.setTop(header);
        root.setCenter(editorArea);
        root.setBottom(footer);
        return root;
    }

    private void installShortcuts(Scene scene) {
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.S, KeyCombination.CONTROL_DOWN), () -> {
            if (!busy && dirty) {
                saveAsync(false);
            }
        });
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.F, KeyCombination.CONTROL_DOWN), () -> {
            findField.requestFocus();
            findField.selectAll();
        });
    }

    private void loadRemoteFileAsync() {
        setBusy(true, "Loading " + remotePath + "...");
        executor.submit(() -> {
            try {
                SshService.RemoteFileContent loaded = sshService.readRemoteFile(remotePath, HARD_MAX_BYTES);
                Platform.runLater(() -> {
                    originalContent = loaded.content();
                    originalSha256 = loaded.sha256();
                    originalCrlf = loaded.crlf();
                    dirty = false;
                    editorArea.setText(originalContent);
                    editorArea.positionCaret(0);
                    lastFindIndex = 0;
                    setBusy(false, "Loaded (" + formatBytes(loaded.sizeBytes()) + ")");
                    updateWindowTitle();
                    updateMetaLabel();
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    setBusy(false, "Load failed");
                    showAlert(Alert.AlertType.ERROR, "Failed to Load File", ex.getMessage());
                });
            }
        });
    }

    private void saveAsync(boolean forceOverwrite) {
        if (!sshService.isConnected()) {
            showAlert(Alert.AlertType.ERROR, "Not Connected", "SSH connection is closed.");
            return;
        }
        String textToSave = editorArea.getText();
        boolean createBackup = backupCheck.isSelected();
        setBusy(true, "Saving " + remotePath + "...");

        executor.submit(() -> {
            try {
                if (!forceOverwrite && !originalSha256.isEmpty()) {
                    String currentRemoteSha = sshService.computeRemoteSha256(remotePath);
                    if (!currentRemoteSha.equals(originalSha256)) {
                        Platform.runLater(() -> handleConflictPrompt());
                        return;
                    }
                }
                sshService.writeRemoteFile(remotePath, textToSave, originalCrlf, createBackup);
                String newSha = sshService.sha256Hex(
                        (originalCrlf ? textToSave.replace("\r\n", "\n").replace("\n", "\r\n") : textToSave)
                                .getBytes(StandardCharsets.UTF_8)
                );
                Platform.runLater(() -> {
                    originalContent = textToSave;
                    originalSha256 = newSha;
                    dirty = false;
                    setBusy(false, "Saved at " + LocalTime.now().format(TIME_FMT));
                    updateWindowTitle();
                    updateMetaLabel();
                    if (onSavedCallback != null) {
                        onSavedCallback.run();
                    }
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    setBusy(false, "Save failed");
                    showAlert(Alert.AlertType.ERROR, "Failed to Save File", ex.getMessage());
                });
            }
        });
    }

    private void handleConflictPrompt() {
        setBusy(false, "Remote file changed on server");
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
        alert.initOwner(this);
        alert.setTitle("Remote File Modified");
        alert.setHeaderText("This file was modified on the server while you were editing it.");
        alert.setContentText("Choose how to proceed:");

        ButtonType overwriteBtn = new ButtonType("Overwrite Anyway", ButtonBar.ButtonData.OK_DONE);
        ButtonType reloadBtnChoice = new ButtonType("Reload Remote", ButtonBar.ButtonData.OTHER);
        ButtonType cancelBtn = new ButtonType("Cancel", ButtonBar.ButtonData.CANCEL_CLOSE);
        alert.getButtonTypes().setAll(overwriteBtn, reloadBtnChoice, cancelBtn);

        Optional<ButtonType> result = alert.showAndWait();
        if (result.isPresent() && result.get() == overwriteBtn) {
            saveAsync(true);
        } else if (result.isPresent() && result.get() == reloadBtnChoice) {
            loadRemoteFileAsync();
        }
    }

    private void findNext() {
        String query = findField.getText();
        if (query == null || query.isEmpty()) {
            return;
        }
        String text = editorArea.getText();
        int idx = text.indexOf(query, Math.min(lastFindIndex, text.length()));
        if (idx < 0 && lastFindIndex > 0) {
            idx = text.indexOf(query, 0);
        }
        if (idx >= 0) {
            editorArea.selectRange(idx, idx + query.length());
            lastFindIndex = idx + query.length();
            statusLabel.setText("Match found at offset " + idx);
        } else {
            statusLabel.setText("Not found: " + query);
        }
    }

    private void replaceCurrent() {
        String query = findField.getText();
        if (query == null || query.isEmpty()) {
            return;
        }
        String selected = editorArea.getSelectedText();
        String replacement = replaceField.getText() == null ? "" : replaceField.getText();
        if (query.equals(selected)) {
            int start = editorArea.getSelection().getStart();
            editorArea.replaceSelection(replacement);
            lastFindIndex = start + replacement.length();
        }
        findNext();
    }

    private void replaceAll() {
        String query = findField.getText();
        if (query == null || query.isEmpty()) {
            return;
        }
        String replacement = replaceField.getText() == null ? "" : replaceField.getText();
        String current = editorArea.getText();
        int count = countOccurrences(current, query);
        if (count == 0) {
            statusLabel.setText("No occurrences found");
            return;
        }
        editorArea.setText(current.replace(query, replacement));
        statusLabel.setText("Replaced " + count + " occurrence(s)");
    }

    private void showDiffDialog() {
        String diff = buildSimpleDiff(originalContent, editorArea.getText());
        Alert dialog = new Alert(Alert.AlertType.INFORMATION);
        dialog.initOwner(this);
        dialog.setTitle("Changes Preview");
        dialog.setHeaderText(dirty ? "Unsaved changes in " + remotePath : "No changes made");

        TextArea diffArea = new TextArea(diff);
        diffArea.setEditable(false);
        diffArea.setStyle("-fx-font-family: 'Consolas', 'Courier New', monospace; -fx-font-size: 12px;");
        diffArea.setPrefWidth(760);
        diffArea.setPrefHeight(420);
        dialog.getDialogPane().setContent(diffArea);
        dialog.showAndWait();
    }

    /**
     * Produces a readable line-by-line diff summary between {@code original} and {@code edited}.
     */
    public static String buildSimpleDiff(String original, String edited) {
        if (original.equals(edited)) {
            return "(No differences)";
        }
        String[] origLines = original.split("\n", -1);
        String[] editLines = edited.split("\n", -1);
        int max = Math.max(origLines.length, editLines.length);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < max; i++) {
            String o = i < origLines.length ? origLines[i] : null;
            String e = i < editLines.length ? editLines[i] : null;
            if (o != null && o.equals(e)) {
                continue;
            }
            if (o != null) {
                sb.append("- L").append(i + 1).append(": ").append(o).append('\n');
            }
            if (e != null) {
                sb.append("+ L").append(i + 1).append(": ").append(e).append('\n');
            }
        }
        return sb.toString();
    }

    private boolean confirmDiscardChanges(String title, String header) {
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
        confirm.initOwner(this);
        confirm.setTitle(title);
        confirm.setHeaderText(header);
        confirm.setContentText("Your unsaved changes will be lost.");
        Optional<ButtonType> result = confirm.showAndWait();
        return result.isPresent() && result.get() == ButtonType.OK;
    }

    private void setBusy(boolean busyState, String status) {
        this.busy = busyState;
        if (editorArea != null) {
            editorArea.setEditable(!busyState);
        }
        if (statusLabel != null) {
            statusLabel.setText(status);
        }
        updateActionStates();
    }

    private void updateActionStates() {
        if (saveBtn != null) {
            saveBtn.setDisable(busy || !dirty);
        }
        if (reloadBtn != null) {
            reloadBtn.setDisable(busy);
        }
        if (diffBtn != null) {
            diffBtn.setDisable(busy);
        }
    }

    private void updateWindowTitle() {
        String prefix = dirty ? "* " : "";
        setTitle(prefix + "Edit: " + remotePath + " (" + serverLabel + ")");
    }

    private void updateMetaLabel() {
        if (metaLabel == null || editorArea == null) {
            return;
        }
        String text = editorArea.getText();
        int lineCount = text.isEmpty() ? 0 : text.split("\n", -1).length;
        String eol = originalCrlf ? "CRLF" : "LF";
        metaLabel.setText(lineCount + " lines | UTF-8 | " + eol + (dirty ? " | Modified" : ""));
    }

    private void showAlert(Alert.AlertType type, String title, String message) {
        Alert alert = new Alert(type, message == null ? "Unknown error" : message, ButtonType.OK);
        alert.initOwner(this);
        alert.setTitle(title);
        alert.setHeaderText(title);
        alert.showAndWait();
    }

    private static int countOccurrences(String text, String sub) {
        int count = 0;
        int idx = 0;
        while ((idx = text.indexOf(sub, idx)) >= 0) {
            count++;
            idx += sub.length();
        }
        return count;
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format("%.1f KB", bytes / 1024.0);
        }
        return String.format("%.2f MB", bytes / (1024.0 * 1024.0));
    }
}
