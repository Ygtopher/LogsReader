package com.logsreader.ui;

import com.logsreader.model.AlertConfig;
import javafx.geometry.Insets;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/**
 * Dialog for configuring custom alert keywords, WARN alerts, sound, and Quiet Mode.
 */
public class AlertRulesDialog extends Dialog<Void> {

    public AlertRulesDialog(Window owner, AlertConfig config) {
        initOwner(owner);
        setTitle("Alert & Notification Rules");
        setHeaderText("Configure when and how error notifications are triggered");
        getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);

        CheckBox dndCheck = new CheckBox("Do Not Disturb (mute all desktop notifications)");
        dndCheck.setSelected(config.isDoNotDisturb());

        CheckBox skipFocusedCheck = new CheckBox("Quiet Mode: skip toast when I am already viewing that log tab");
        skipFocusedCheck.setSelected(config.isSkipWhenFocused());

        CheckBox warnCheck = new CheckBox("Also notify and store WARN lines");
        warnCheck.setSelected(config.isNotifyOnWarn());

        CheckBox soundCheck = new CheckBox("Play alert sound chime");
        soundCheck.setSelected(config.isPlaySound());

        Label kwLabel = new Label("Custom alert keywords (comma-separated, case-insensitive):");
        TextField kwField = new TextField(config.getCustomKeywords());
        kwField.setPromptText("e.g. 502 Bad Gateway, Deadlock, OutOfMemory, SQLSTATE");

        VBox box = new VBox(10, dndCheck, skipFocusedCheck, warnCheck, soundCheck, kwLabel, kwField);
        box.setPadding(new Insets(14));
        box.setPrefWidth(480);
        getDialogPane().setContent(box);

        setResultConverter(btn -> {
            if (btn == ButtonType.OK) {
                config.setDoNotDisturb(dndCheck.isSelected());
                config.setSkipWhenFocused(skipFocusedCheck.isSelected());
                config.setNotifyOnWarn(warnCheck.isSelected());
                config.setPlaySound(soundCheck.isSelected());
                config.setCustomKeywords(kwField.getText());
            }
            return null;
        });
    }
}
