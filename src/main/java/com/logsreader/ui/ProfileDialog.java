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
import javafx.scene.control.TitledPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;

import java.io.File;

/**
 * Modal dialog for creating or editing a {@link ServerProfile}, including sudo and Bastion/Jump Host options.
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
        grid.setVgap(8);
        grid.setPadding(new Insets(12));

        TextField nameField = new TextField(existing != null ? nullToEmpty(existing.getName()) : "");
        nameField.setPromptText("e.g. Production API");

        ComboBox<String> groupBox = new ComboBox<>();
        groupBox.setEditable(true);
        groupBox.getItems().addAll("Production", "Staging", "Development", "Databases");
        groupBox.getEditor().setText(existing != null ? existing.getGroup() : "");
        groupBox.setPromptText("Optional group (e.g. Production, Staging)");
        groupBox.setMaxWidth(Double.MAX_VALUE);

        CheckBox favoriteCheck = new CheckBox("Star / Favorite (pin to top)");
        favoriteCheck.setSelected(existing != null && existing.isFavorite());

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
        Button browseKeyBtn = createKeyBrowseButton(keyPathField);
        HBox keyBox = new HBox(6, keyPathField, browseKeyBtn);
        HBox.setHgrow(keyPathField, Priority.ALWAYS);

        PasswordField passphraseField = new PasswordField();
        passphraseField.setText(existing != null ? existing.getPassphrase() : "");
        passphraseField.setPromptText("Optional key passphrase");

        TextField defaultDirField = new TextField(existing != null ? existing.getDefaultLogPath() : "/var/log");
        defaultDirField.setPromptText("/var/log");

        CheckBox useSudoCheck = new CheckBox("Use sudo -n for restricted logs (/var/log/httpd, postgresql, journalctl)");
        useSudoCheck.setSelected(existing != null && existing.isUseSudo());

        CheckBox rememberCheck = new CheckBox("Remember password/passphrase locally");
        rememberCheck.setSelected(existing != null && existing.isRememberCredentials());

        Label passwordLabel = new Label("Password:");
        Label keyLabel = new Label("Private Key:");
        Label passphraseLabel = new Label("Key Passphrase:");

        Runnable updateAuthVisibility = () -> bindAuthVisibility(
                authTypeBox.getValue() == AuthType.SSH_KEY,
                passwordLabel, passwordField, keyLabel, keyBox, passphraseLabel, passphraseField
        );
        authTypeBox.setOnAction(e -> updateAuthVisibility.run());
        updateAuthVisibility.run();

        int row = 0;
        grid.add(new Label("Profile Name:"), 0, row);
        grid.add(nameField, 1, row++);
        grid.add(new Label("Group / Env:"), 0, row);
        grid.add(groupBox, 1, row++);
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
        grid.add(useSudoCheck, 1, row++);
        grid.add(favoriteCheck, 1, row++);
        grid.add(rememberCheck, 1, row);

        GridPane.setHgrow(nameField, Priority.ALWAYS);
        GridPane.setHgrow(hostField, Priority.ALWAYS);

        // Bastion / Jump Host section
        CheckBox useBastionCheck = new CheckBox("Connect via Bastion / Jump Host");
        useBastionCheck.setSelected(existing != null && existing.isUseBastion());

        TextField bastionHostField = new TextField(existing != null ? existing.getBastionHost() : "");
        bastionHostField.setPromptText("bastion.example.com");

        TextField bastionPortField = new TextField(existing != null ? String.valueOf(existing.getBastionPort()) : "22");
        bastionPortField.setPrefWidth(80);

        TextField bastionUserField = new TextField(existing != null ? existing.getBastionUsername() : "");
        bastionUserField.setPromptText("bastion user");

        ComboBox<AuthType> bastionAuthBox = new ComboBox<>();
        bastionAuthBox.getItems().addAll(AuthType.PASSWORD, AuthType.SSH_KEY);
        bastionAuthBox.setValue(existing != null ? existing.getBastionAuthType() : AuthType.PASSWORD);

        PasswordField bastionPassField = new PasswordField();
        bastionPassField.setText(existing != null ? existing.getBastionPassword() : "");

        TextField bastionKeyField = new TextField(existing != null ? existing.getBastionPrivateKeyPath() : "");
        Button browseBastionKeyBtn = createKeyBrowseButton(bastionKeyField);
        HBox bastionKeyBox = new HBox(6, bastionKeyField, browseBastionKeyBtn);
        HBox.setHgrow(bastionKeyField, Priority.ALWAYS);

        PasswordField bastionPassphraseField = new PasswordField();
        bastionPassphraseField.setText(existing != null ? existing.getBastionPassphrase() : "");

        Label bPassLabel = new Label("Bastion Password:");
        Label bKeyLabel = new Label("Bastion Key:");
        Label bPhraseLabel = new Label("Bastion Passphrase:");
        Runnable updateBastionAuth = () -> bindAuthVisibility(
                bastionAuthBox.getValue() == AuthType.SSH_KEY,
                bPassLabel, bastionPassField, bKeyLabel, bastionKeyBox, bPhraseLabel, bastionPassphraseField
        );
        bastionAuthBox.setOnAction(e -> updateBastionAuth.run());
        updateBastionAuth.run();

        GridPane bastionGrid = new GridPane();
        bastionGrid.setHgap(10);
        bastionGrid.setVgap(8);
        bastionGrid.setPadding(new Insets(10));
        int bRow = 0;
        bastionGrid.add(useBastionCheck, 1, bRow++);
        bastionGrid.add(new Label("Bastion Host:"), 0, bRow);
        bastionGrid.add(bastionHostField, 1, bRow++);
        bastionGrid.add(new Label("Bastion Port:"), 0, bRow);
        bastionGrid.add(bastionPortField, 1, bRow++);
        bastionGrid.add(new Label("Bastion User:"), 0, bRow);
        bastionGrid.add(bastionUserField, 1, bRow++);
        bastionGrid.add(new Label("Bastion Auth:"), 0, bRow);
        bastionGrid.add(bastionAuthBox, 1, bRow++);
        bastionGrid.add(bPassLabel, 0, bRow);
        bastionGrid.add(bastionPassField, 1, bRow++);
        bastionGrid.add(bKeyLabel, 0, bRow);
        bastionGrid.add(bastionKeyBox, 1, bRow++);
        bastionGrid.add(bPhraseLabel, 0, bRow);
        bastionGrid.add(bastionPassphraseField, 1, bRow);
        GridPane.setHgrow(bastionHostField, Priority.ALWAYS);

        TitledPane bastionPane = new TitledPane("Bastion / Jump Host (Optional)", bastionGrid);
        bastionPane.setExpanded(existing != null && existing.isUseBastion());

        VBox content = new VBox(10, grid, bastionPane);
        content.setPrefWidth(520);
        getDialogPane().setContent(content);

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
            profile.setGroup(groupBox.getEditor().getText().trim());
            profile.setFavorite(favoriteCheck.isSelected());
            profile.setHost(hostField.getText().trim());
            profile.setPort(parsePort(portField.getText().trim()));
            profile.setUsername(usernameField.getText().trim());
            profile.setAuthType(authTypeBox.getValue());
            profile.setPassword(passwordField.getText());
            profile.setPrivateKeyPath(keyPathField.getText().trim());
            profile.setPassphrase(passphraseField.getText());
            profile.setDefaultLogPath(defaultDirField.getText().trim());
            profile.setUseSudo(useSudoCheck.isSelected());
            profile.setRememberCredentials(rememberCheck.isSelected());

            profile.setUseBastion(useBastionCheck.isSelected());
            profile.setBastionHost(bastionHostField.getText().trim());
            profile.setBastionPort(parsePort(bastionPortField.getText().trim()));
            profile.setBastionUsername(bastionUserField.getText().trim());
            profile.setBastionAuthType(bastionAuthBox.getValue());
            profile.setBastionPassword(bastionPassField.getText());
            profile.setBastionPrivateKeyPath(bastionKeyField.getText().trim());
            profile.setBastionPassphrase(bastionPassphraseField.getText());
            return profile;
        });
    }

    private Button createKeyBrowseButton(TextField targetField) {
        Button btn = new Button("Browse...");
        btn.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Select SSH Private Key");
            File sshDir = new File(System.getProperty("user.home"), ".ssh");
            if (sshDir.isDirectory()) {
                chooser.setInitialDirectory(sshDir);
            }
            File file = chooser.showOpenDialog(getDialogPane().getScene().getWindow());
            if (file != null) {
                targetField.setText(file.getAbsolutePath());
            }
        });
        return btn;
    }

    private static void bindAuthVisibility(
            boolean isKey,
            Label passLabel,
            PasswordField passField,
            Label keyLabel,
            HBox keyBox,
            Label phraseLabel,
            PasswordField phraseField
    ) {
        passLabel.setVisible(!isKey);
        passLabel.setManaged(!isKey);
        passField.setVisible(!isKey);
        passField.setManaged(!isKey);

        keyLabel.setVisible(isKey);
        keyLabel.setManaged(isKey);
        keyBox.setVisible(isKey);
        keyBox.setManaged(isKey);
        phraseLabel.setVisible(isKey);
        phraseLabel.setManaged(isKey);
        phraseField.setVisible(isKey);
        phraseField.setManaged(isKey);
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
