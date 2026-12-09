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
    private final VBox resultBox = new VBox(8);
    private final VBox root = new VBox(16);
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
        GridPane form = new GridPane();
        form.setHgap(12); form.setVgap(10);
        form.addRow(0, new Label("JDBC URL"), urlField);
        form.addRow(1, new Label("Host"), hostField);
        form.addRow(2, new Label("Port"), portField);
        form.addRow(3, new Label("Database"), databaseField);
        form.addRow(4, new Label("Username"), usernameField);
        form.addRow(5, new Label("Password"), passwordField);
        form.addRow(6, new Label("SSL mode"), sslCombo);
        form.addRow(7, new Label("Schema"), schemaCombo);
        GridPane.setHgrow(urlField, Priority.ALWAYS); GridPane.setHgrow(hostField, Priority.ALWAYS);
        GridPane.setHgrow(databaseField, Priority.ALWAYS);
        GridPane.setHgrow(usernameField, Priority.ALWAYS);

        HBox testRow = new HBox(12, testButton, testProgress);
        testRow.setAlignment(Pos.CENTER_LEFT);
        root.setPadding(new Insets(20));
        root.getChildren().addAll(urlToggle, form, rememberCheck, testRow, resultBox);
        scroll.setFitToWidth(true);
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
        label.setWrapText(true); label.setMaxWidth(Double.MAX_VALUE);
        String colors = switch (kind) {
            case "success" -> "-fx-background-color:#e6f4ea;-fx-border-color:#34a853;-fx-text-fill:#1e4620;";
            case "warning" -> "-fx-background-color:#fff4e5;-fx-border-color:#f0a500;-fx-text-fill:#6b4a00;";
            default -> "-fx-background-color:#fdecea;-fx-border-color:#d93025;-fx-text-fill:#611a15;";
        };
        label.setStyle(colors + "-fx-padding:10 14;-fx-background-radius:6;-fx-border-radius:6;-fx-border-width:1;");
        return label;
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    record Snapshot(boolean urlMode, String host, String port, String database, String user,
                    String sslMode, String jdbcUrl) {
    }
}
