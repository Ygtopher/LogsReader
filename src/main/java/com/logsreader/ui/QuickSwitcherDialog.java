package com.logsreader.ui;

import com.logsreader.model.ServerProfile;
import com.logsreader.service.ProfileSearchHelper;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

import java.util.List;

/**
 * Keyboard-driven Quick Switcher (Ctrl+K) to jump to any server profile by name, host, user, or group.
 */
public class QuickSwitcherDialog extends Dialog<ServerProfile> {

    public QuickSwitcherDialog(Window owner, List<ServerProfile> allProfiles) {
        initOwner(owner);
        setTitle("Quick Switch Server");
        setHeaderText("Type a server name, host, user, or group and press Enter");

        ButtonType connectType = new ButtonType("Connect", ButtonBar.ButtonData.OK_DONE);
        getDialogPane().getButtonTypes().addAll(connectType, ButtonType.CANCEL);

        TextField searchField = new TextField();
        searchField.setPromptText("Search servers...");

        ObservableList<ServerProfile> filtered = FXCollections.observableArrayList();
        ListView<ServerProfile> listView = new ListView<>(filtered);
        listView.setPrefHeight(280);
        listView.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(ServerProfile item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    setText(null);
                } else {
                    String star = item.isFavorite() ? "* " : "";
                    Label nameLabel = new Label(star + item.toString());
                    nameLabel.setStyle("-fx-font-weight: bold;");
                    Region spacer = new Region();
                    HBox.setHgrow(spacer, Priority.ALWAYS);
                    Label groupLabel = new Label(ProfileSearchHelper.effectiveGroupName(item));
                    groupLabel.setStyle("-fx-opacity: 0.75; -fx-font-size: 11px;");
                    HBox row = new HBox(8, nameLabel, spacer, groupLabel);
                    row.setAlignment(Pos.CENTER_LEFT);
                    setGraphic(row);
                }
            }
        });

        Runnable refresh = () -> {
            List<ServerProfile> matches = allProfiles.stream()
                    .filter(p -> ProfileSearchHelper.matches(p, searchField.getText(), ProfileSearchHelper.ALL_GROUPS, false))
                    .sorted(ProfileSearchHelper.PROFILE_COMPARATOR)
                    .toList();
            filtered.setAll(matches);
            if (!filtered.isEmpty()) {
                listView.getSelectionModel().selectFirst();
            }
        };
        refresh.run();

        searchField.textProperty().addListener((obs, o, n) -> refresh.run());
        searchField.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.DOWN && !filtered.isEmpty()) {
                int idx = listView.getSelectionModel().getSelectedIndex();
                listView.getSelectionModel().select(Math.min(filtered.size() - 1, idx + 1));
                e.consume();
            } else if (e.getCode() == KeyCode.UP && !filtered.isEmpty()) {
                int idx = listView.getSelectionModel().getSelectedIndex();
                listView.getSelectionModel().select(Math.max(0, idx - 1));
                e.consume();
            } else if (e.getCode() == KeyCode.ENTER && listView.getSelectionModel().getSelectedItem() != null) {
                setResult(listView.getSelectionModel().getSelectedItem());
                close();
                e.consume();
            }
        });

        listView.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2 && listView.getSelectionModel().getSelectedItem() != null) {
                setResult(listView.getSelectionModel().getSelectedItem());
                close();
            }
        });

        VBox content = new VBox(8, searchField, listView);
        content.setPadding(new Insets(12));
        content.setPrefWidth(480);
        getDialogPane().setContent(content);

        Platform.runLater(searchField::requestFocus);

        setResultConverter(btn -> btn == connectType ? listView.getSelectionModel().getSelectedItem() : null);
    }
}
