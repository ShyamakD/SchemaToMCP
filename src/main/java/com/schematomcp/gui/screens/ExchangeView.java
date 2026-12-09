package com.schematomcp.gui.screens;

import com.fasterxml.jackson.databind.JsonNode;
import com.schematomcp.testclient.Exchange;
import com.schematomcp.testclient.McpTestClient;
import java.util.ArrayList;
import java.util.List;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * Presents one JSON-RPC exchange: the raw request and response side by side, the round-trip time,
 * and a table for any {@code structuredContent.rows} list.
 *
 * <p>All methods must be called on the JavaFX application thread.</p>
 */
final class ExchangeView extends VBox {

    private final TextArea requestArea = area();
    private final TextArea responseArea = area();
    private final Label responseHeader = new Label("Response");
    private final Label timeLabel = new Label();
    private final TableView<JsonNode> table = new TableView<>();
    private final VBox tableBox;

    ExchangeView() {
        super(12);
        Label requestHeader = new Label("Request");
        requestHeader.getStyleClass().add("section-title");

        VBox requestBox = new VBox(8, requestHeader, requestArea);
        VBox responseBox = new VBox(8, buildResponseHeader(), responseArea);
        VBox.setVgrow(requestArea, Priority.ALWAYS);
        VBox.setVgrow(responseArea, Priority.ALWAYS);
        HBox.setHgrow(requestBox, Priority.ALWAYS);
        HBox.setHgrow(responseBox, Priority.ALWAYS);
        HBox columns = new HBox(12, requestBox, responseBox);
        columns.setFillHeight(true);
        columns.setMinHeight(150);

        Label rowsTitle = new Label("Rows");
        rowsTitle.getStyleClass().add("section-title");
        table.setPlaceholder(new Label("No rows"));
        table.setPrefHeight(180);
        tableBox = new VBox(8, rowsTitle, table);
        tableBox.setVisible(false);
        tableBox.setManaged(false);

        getChildren().addAll(columns, tableBox);
        clear();
    }

    void clear() {
        requestArea.clear();
        responseArea.clear();
        responseHeader.setText("Response");
        setResponseHeaderStyle(false);
        timeLabel.setText("");
        table.getColumns().clear();
        table.getItems().clear();
        tableBox.setVisible(false);
        tableBox.setManaged(false);
    }

    void show(Exchange exchange) {
        if (exchange == null) {
            clear();
            return;
        }
        requestArea.setText(exchange.requestJson() == null
                ? "" : McpTestClient.pretty(exchange.requestJson()));
        responseArea.setText(exchange.responseJson() == null
                ? "" : McpTestClient.pretty(exchange.responseJson()));
        boolean error = McpTestClient.isError(exchange.response());
        responseHeader.setText(error ? "Response (error)" : "Response");
        setResponseHeaderStyle(error);
        timeLabel.setText(exchange.millis() + " ms  |  HTTP " + exchange.httpStatus());
        populateTable(exchange.response());
    }

    private void setResponseHeaderStyle(boolean error) {
        responseHeader.getStyleClass().removeAll("section-title", "error-label");
        responseHeader.getStyleClass().add(error ? "error-label" : "section-title");
    }

    private HBox buildResponseHeader() {
        setResponseHeaderStyle(false);
        timeLabel.getStyleClass().add("hint");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox header = new HBox(8, responseHeader, spacer, timeLabel);
        header.setMinHeight(18);
        return header;
    }

    private void populateTable(JsonNode response) {
        table.getColumns().clear();
        table.getItems().clear();
        JsonNode rows = response == null ? null
                : response.path("result").path("structuredContent").get("rows");
        if (rows == null || !rows.isArray() || rows.isEmpty() || !rows.get(0).isObject()) {
            tableBox.setVisible(false);
            tableBox.setManaged(false);
            return;
        }
        List<String> keys = new ArrayList<>();
        rows.get(0).fieldNames().forEachRemaining(keys::add);
        for (String key : keys) {
            table.getColumns().add(column(key));
        }
        List<JsonNode> items = new ArrayList<>();
        for (JsonNode row : rows) {
            items.add(row);
        }
        table.setItems(FXCollections.observableArrayList(items));
        tableBox.setVisible(true);
        tableBox.setManaged(true);
    }

    private static TableColumn<JsonNode, String> column(String key) {
        TableColumn<JsonNode, String> column = new TableColumn<>(key);
        column.setCellValueFactory(data -> {
            JsonNode row = data.getValue();
            JsonNode value = row == null ? null : row.get(key);
            return new ReadOnlyStringWrapper(value == null || value.isNull() ? "" : value.asText());
        });
        return column;
    }

    private static TextArea area() {
        TextArea area = new TextArea();
        area.setEditable(false);
        area.setWrapText(false);
        area.getStyleClass().add("mono-area");
        area.setPrefRowCount(7);
        return area;
    }
}
