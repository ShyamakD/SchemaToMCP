package com.schematomcp.gui.screens;

import com.schematomcp.core.PlanFile;
import com.schematomcp.db.ConnectionConfig;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * Editable connection form embedded in the connect screen: controls, remember-me preferences and
 * inline result cards. The screen supplies the test and invalidation callbacks, so this helper
 * contains no probing or introspection logic.
 */
final class ConnectionForm {

    private static final String PREF_HOST = "host";
    private static final String PREF_PORT = "port";
    private static final String PREF_DATABASE = "database";
    private static final String PREF_USER = "user";
    private static final String PREF_SSL_MODE = "sslmode";

    private final TextField hostField = new TextField();
    private final TextField portField = new TextField("5432");
    private final TextField databaseField = new TextField();
    private final TextField usernameField = new TextField();
    private final PasswordField passwordField = new PasswordField();
    private final TextField urlField = new TextField();
    private final ComboBox<String> sslCombo = new ComboBox<>();
    private final ComboBox<String> schemaCombo = new ComboBox<>();
    private final CheckBox urlToggle = new CheckBox("Use a full JDBC URL");
    private final CheckBox rememberCheck = new CheckBox("Remember connection (without password)");
    private final Button testButton = new Button("Test connection");
    private final ProgressBar testProgress = new ProgressBar(ProgressBar.INDETERMINATE_PROGRESS);
    private final VBox resultBox = new VBox(12);
    private final VBox root = new VBox(12);
    private final ScrollPane scroll = new ScrollPane(root);
    private final Preferences preferences = Preferences.userNodeForPackage(ConnectionForm.class);

    private Runnable onTest = () -> {
    };
    private Runnable onInvalidate = () -> {
    };
    private long passwordRevision;

    ConnectionForm() {
        configureFields();
        configureLayout();
        configureActions();
        loadPreferences();
    }

    Node content() {
        return scroll;
    }

    void setOnTest(Runnable onTest) {
        this.onTest = Objects.requireNonNull(onTest, "onTest");
    }

    void setOnInvalidate(Runnable onInvalidate) {
        this.onInvalidate = Objects.requireNonNull(onInvalidate, "onInvalidate");
    }

    long passwordRevision() {
        return passwordRevision;
    }

    void setSchemaItems(ObservableList<String> items) {
        if (items != null && schemaCombo.getItems() != items) {
            schemaCombo.setItems(items);
        }
    }

    void setSchemas(List<String> schemas) {
        schemaCombo.getItems().setAll(schemas);
        if (schemas.contains("public")) schemaCombo.setValue("public");
        else if (!schemas.isEmpty()) schemaCombo.setValue(schemas.get(0));
        else schemaCombo.setValue(null);
    }

    String currentSchema() {
        String schema = schemaCombo.getValue();
        return schema == null || schema.isBlank() ? "public" : schema;
    }

    Snapshot snapshot() {
        return new Snapshot(urlToggle.isSelected(), trim(hostField.getText()),
                trim(portField.getText()), trim(databaseField.getText()),
                trim(usernameField.getText()), sslValue(), trim(urlField.getText()));
    }

    /** Applies a reopened plan's connection fields; the password is cleared, never restored. */
    void applyRestore(PlanFile saved) {
        if (saved == null) {
            return;
        }
        String url = trim(saved.jdbcUrl());
        if (!url.isEmpty()) {
            urlToggle.setSelected(true);
            urlField.setText(url);
        }
        String user = trim(saved.user());
        if (!user.isEmpty()) {
            usernameField.setText(user);
        }
        String schema = trim(saved.schema());
        if (!schema.isEmpty()) {
            schemaCombo.setValue(schema);
        }
        passwordField.setText("");
        passwordField.requestFocus();
    }

    void setPassword(String text) {
        passwordField.setText(text == null ? "" : text);
    }

    String describeTarget() {
        String user = trim(usernameField.getText());
        String url = trim(urlField.getText());
        String where = url.isEmpty()
                ? trim(hostField.getText()) + ":" + trim(portField.getText()) + "/" + trim(databaseField.getText())
                : url;
        return (user.isEmpty() ? "" : user + " @ ") + where;
    }

    javafx.scene.Node anchorNode() {
        return passwordField;
    }

    ConnectionConfig buildConfig() {
        char[] password = passwordField.getText().toCharArray();
        try {
            String user = trim(usernameField.getText());
            if (user.isEmpty()) throw new IllegalArgumentException("Username is required");
            if (urlToggle.isSelected()) {
                String url = trim(urlField.getText());
                if (url.isEmpty()) throw new IllegalArgumentException("JDBC URL is required");
                return ConnectionConfig.fromJdbcUrl(url, user, password, currentSchema());
            }
            String host = trim(hostField.getText());
            String database = trim(databaseField.getText());
            if (host.isEmpty()) throw new IllegalArgumentException("Host is required");
            if (database.isEmpty()) throw new IllegalArgumentException("Database is required");
            int port;
            try {
                port = Integer.parseInt(trim(portField.getText()));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Port must be a whole number");
            }
            return ConnectionConfig.of(host, port, database, user, password, sslValue(),
                    currentSchema());
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    void setProbing(boolean probing) {
        testButton.setDisable(probing);
        testProgress.setVisible(probing);
        testProgress.setManaged(probing);
    }

    void clearResult() {
        resultBox.getChildren().clear();
    }

    void showSuccess(String text) {
        resultBox.getChildren().add(card(text, "success"));
    }

    void showWarning(String text) {
        resultBox.getChildren().add(card(text, "warning"));
    }

    void showError(String text) {
        clearResult();
        resultBox.getChildren().add(card(text, "error"));
    }

    void savePreferences() {
        if (!rememberCheck.isSelected()) {
            try {
                preferences.clear();
            } catch (BackingStoreException ignored) {
                return;
            }
            return;
        }
        preferences.put(PREF_HOST, trim(hostField.getText())); preferences.put(PREF_PORT, trim(portField.getText()));
        preferences.put(PREF_DATABASE, trim(databaseField.getText())); preferences.put(PREF_USER, trim(usernameField.getText()));
        preferences.put(PREF_SSL_MODE, sslValue());
    }

    private void configureFields() {
        sslCombo.getItems().setAll("disable", "prefer", "require");
        sslCombo.setValue("prefer");
        schemaCombo.setItems(FXCollections.observableArrayList());
        hostField.setPromptText("localhost");
        databaseField.setPromptText("shop");
        usernameField.setPromptText("postgres");
        urlField.setPromptText("jdbc:postgresql://localhost:5432/shop");
        var selected = urlToggle.selectedProperty();
        urlField.visibleProperty().bind(selected);
        urlField.managedProperty().bind(selected);
        hostField.disableProperty().bind(selected);
        portField.disableProperty().bind(selected);
        databaseField.disableProperty().bind(selected);
        testProgress.setVisible(false); testProgress.setManaged(false);
        testProgress.setPrefWidth(120);
        resultBox.setFillWidth(true);
    }

    private void configureLayout() {
        testButton.getStyleClass().add("primary");

        GridPane form = new GridPane();
        form.setHgap(8); form.setVgap(12);
        Label urlLabel = fieldLabel("JDBC URL");
        urlLabel.visibleProperty().bind(urlField.visibleProperty());
        urlLabel.managedProperty().bind(urlField.managedProperty());
        form.addRow(0, urlLabel, urlField);
        form.addRow(1, fieldLabel("Host"), hostField);
        form.addRow(2, fieldLabel("Port"), portField);
        form.addRow(3, fieldLabel("Database"), databaseField);
        form.addRow(4, fieldLabel("Username"), usernameField);
        form.addRow(5, fieldLabel("Password"), passwordField);
        form.addRow(6, fieldLabel("SSL mode"), sslCombo);
        form.addRow(7, fieldLabel("Schema"), schemaCombo);
        GridPane.setHgrow(urlField, Priority.ALWAYS); GridPane.setHgrow(hostField, Priority.ALWAYS);
        GridPane.setHgrow(portField, Priority.ALWAYS);
        GridPane.setHgrow(databaseField, Priority.ALWAYS);
        GridPane.setHgrow(usernameField, Priority.ALWAYS);
        GridPane.setHgrow(passwordField, Priority.ALWAYS);
        GridPane.setHgrow(sslCombo, Priority.ALWAYS);
        GridPane.setHgrow(schemaCombo, Priority.ALWAYS);
        for (Region column : new Region[]{urlField, hostField, portField, databaseField,
                usernameField, passwordField, sslCombo, schemaCombo}) {
            column.setMaxWidth(Double.MAX_VALUE);
        }

        HBox testRow = new HBox(12, testButton, testProgress);
        testRow.setAlignment(Pos.CENTER_LEFT);
        root.setPadding(new Insets(0));
        root.setMaxWidth(640);
        root.getChildren().addAll(urlToggle, form, rememberCheck, testRow, resultBox);
        scroll.setFitToWidth(true);
    }

    private static Label fieldLabel(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("field-label");
        return label;
    }

    private void configureActions() {
        hostField.textProperty().addListener((observable, oldValue, newValue) -> onInvalidate.run());
        portField.textProperty().addListener((observable, oldValue, newValue) -> onInvalidate.run());
        databaseField.textProperty().addListener((observable, oldValue, newValue) -> onInvalidate.run());
        usernameField.textProperty().addListener((observable, oldValue, newValue) -> onInvalidate.run());
        urlField.textProperty().addListener((observable, oldValue, newValue) -> onInvalidate.run());
        sslCombo.valueProperty().addListener((observable, oldValue, newValue) -> onInvalidate.run());
        urlToggle.selectedProperty().addListener((observable, oldValue, newValue) -> onInvalidate.run());
        passwordField.textProperty().addListener((observable, oldValue, newValue) -> {
            passwordRevision++;
            onInvalidate.run();
        });
        testButton.setOnAction(event -> onTest.run());
    }

    private void loadPreferences() {
        String host = preferences.get(PREF_HOST, null);
        if (host == null) {
            return;
        }
        hostField.setText(host);
        portField.setText(preferences.get(PREF_PORT, "5432"));
        databaseField.setText(preferences.get(PREF_DATABASE, ""));
        usernameField.setText(preferences.get(PREF_USER, ""));
        String sslMode = preferences.get(PREF_SSL_MODE, "prefer");
        if (sslCombo.getItems().contains(sslMode)) {
            sslCombo.setValue(sslMode);
        }
        rememberCheck.setSelected(true);
    }

    private String sslValue() {
        String value = sslCombo.getValue();
        return value == null || value.isBlank() ? "prefer" : value;
    }

    private static Label card(String text, String kind) {
        Label label = new Label(text);
        label.setWrapText(true);
        label.setMaxWidth(Double.MAX_VALUE);
        label.setPadding(new Insets(10, 14, 10, 14));
        label.getStyleClass().addAll("card", "chip", switch (kind) {
            case "success" -> "chip-success";
            case "warning" -> "chip-warning";
            default -> "chip-danger";
        });
        return label;
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    record Snapshot(boolean urlMode, String host, String port, String database, String user,
                    String sslMode, String jdbcUrl) {
    }
}
