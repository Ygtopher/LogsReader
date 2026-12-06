package com.logsreader.ui;

import com.logsreader.model.AuthType;
import com.logsreader.model.ServerProfile;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.stage.FileChooser;
import javafx.stage.Window;

import java.io.File;

/**
 * Modal dialog for creating or editing a {@link ServerProfile}.
 */
public class ProfileDialog extends Dialog<ServerProfile> {

    public ProfileDialog(Window owner, ServerProfile existing) {
        initOwner(owner);
        setTitle(existing == null ? "New Server Profile" : "Edit Server Profile");
        setHeaderText(existing == null ? "Configure Linux SSH Connection" : "Update SSH Connection");

        ButtonType saveButtonType = new ButtonType("Save", ButtonBar.ButtonData.OK_DONE);
        getDialogPane().getButtonTypes().addAll(saveButtonType, ButtonType.CANCEL);

        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(10);
        grid.setPadding(new Insets(16));

        TextField nameField = new TextField(existing != null ? nullToEmpty(existing.getName()) : "");
        nameField.setPromptText("e.g. Production API");

        TextField hostField = new TextField(existing != null ? nullToEmpty(existing.getHost()) : "");
        hostField.setPromptText("192.168.1.50 or server.example.com");

        TextField portField = new TextField(existing != null ? String.valueOf(existing.getPort()) : "22");
        portField.setPrefWidth(80);

        TextField usernameField = new TextField(existing != null ? nullToEmpty(existing.getUsername()) : "ubuntu");
        usernameField.setPromptText("ubuntu / root / ec2-user");

        ComboBox<AuthType> authTypeBox = new ComboBox<>();
        authTypeBox.getItems().addAll(AuthType.PASSWORD, AuthType.SSH_KEY);
        authTypeBox.setValue(existing != null ? existing.getAuthType() : AuthType.PASSWORD);

        PasswordField passwordField = new PasswordField();
        passwordField.setText(existing != null ? existing.getPassword() : "");
        passwordField.setPromptText("SSH password");

        TextField keyPathField = new TextField(existing != null ? existing.getPrivateKeyPath() : "");
        keyPathField.setPromptText("~/.ssh/id_ed25519 or id_rsa");
        Button browseKeyBtn = new Button("Browse...");
        browseKeyBtn.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Select SSH Private Key");
            File sshDir = new File(System.getProperty("user.home"), ".ssh");
            if (sshDir.isDirectory()) {
                chooser.setInitialDirectory(sshDir);
            }
            File file = chooser.showOpenDialog(getDialogPane().getScene().getWindow());
            if (file != null) {
                keyPathField.setText(file.getAbsolutePath());
            }
        });
        HBox keyBox = new HBox(6, keyPathField, browseKeyBtn);
        HBox.setHgrow(keyPathField, Priority.ALWAYS);

        PasswordField passphraseField = new PasswordField();
        passphraseField.setText(existing != null ? existing.getPassphrase() : "");
        passphraseField.setPromptText("Optional key passphrase");

        TextField defaultDirField = new TextField(existing != null ? existing.getDefaultLogPath() : "/var/log");
        defaultDirField.setPromptText("/var/log");

        CheckBox rememberCheck = new CheckBox("Remember password/passphrase locally");
        rememberCheck.setSelected(existing != null && existing.isRememberCredentials());

        Label passwordLabel = new Label("Password:");
        Label keyLabel = new Label("Private Key:");
        Label passphraseLabel = new Label("Key Passphrase:");

        Runnable updateAuthVisibility = () -> {
            boolean isKey = authTypeBox.getValue() == AuthType.SSH_KEY;
            passwordLabel.setVisible(!isKey);
            passwordLabel.setManaged(!isKey);
            passwordField.setVisible(!isKey);
            passwordField.setManaged(!isKey);

            keyLabel.setVisible(isKey);
            keyLabel.setManaged(isKey);
            keyBox.setVisible(isKey);
            keyBox.setManaged(isKey);
            passphraseLabel.setVisible(isKey);
            passphraseLabel.setManaged(isKey);
            passphraseField.setVisible(isKey);
            passphraseField.setManaged(isKey);
        };
        authTypeBox.setOnAction(e -> updateAuthVisibility.run());
        updateAuthVisibility.run();

        int row = 0;
        grid.add(new Label("Profile Name:"), 0, row);
        grid.add(nameField, 1, row++);
        grid.add(new Label("Host / IP:"), 0, row);
        grid.add(hostField, 1, row++);
        grid.add(new Label("Port:"), 0, row);
        grid.add(portField, 1, row++);
        grid.add(new Label("Username:"), 0, row);
        grid.add(usernameField, 1, row++);
        grid.add(new Label("Auth Method:"), 0, row);
        grid.add(authTypeBox, 1, row++);
        grid.add(passwordLabel, 0, row);
        grid.add(passwordField, 1, row++);
        grid.add(keyLabel, 0, row);
        grid.add(keyBox, 1, row++);
        grid.add(passphraseLabel, 0, row);
        grid.add(passphraseField, 1, row++);
        grid.add(new Label("Default Log Dir:"), 0, row);
        grid.add(defaultDirField, 1, row++);
        grid.add(rememberCheck, 1, row);

        GridPane.setHgrow(nameField, Priority.ALWAYS);
        GridPane.setHgrow(hostField, Priority.ALWAYS);
        grid.setPrefWidth(460);

        getDialogPane().setContent(grid);

        Button saveBtn = (Button) getDialogPane().lookupButton(saveButtonType);
        saveBtn.disableProperty().bind(
                hostField.textProperty().isEmpty().or(usernameField.textProperty().isEmpty())
        );

        setResultConverter(buttonType -> {
            if (buttonType != saveButtonType) {
                return null;
            }
            ServerProfile profile = existing != null ? existing : new ServerProfile();
            profile.setName(nameField.getText().trim());
            profile.setHost(hostField.getText().trim());
            profile.setPort(parsePort(portField.getText().trim()));
            profile.setUsername(usernameField.getText().trim());
            profile.setAuthType(authTypeBox.getValue());
            profile.setPassword(passwordField.getText());
            profile.setPrivateKeyPath(keyPathField.getText().trim());
            profile.setPassphrase(passphraseField.getText());
            profile.setDefaultLogPath(defaultDirField.getText().trim());
            profile.setRememberCredentials(rememberCheck.isSelected());
            return profile;
        });
    }

    private static int parsePort(String raw) {
        try {
            int p = Integer.parseInt(raw);
            return (p > 0 && p <= 65535) ? p : 22;
        } catch (NumberFormatException ex) {
            return 22;
        }
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
