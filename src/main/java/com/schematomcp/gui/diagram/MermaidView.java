package com.schematomcp.gui.diagram;

import java.net.URL;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.concurrent.Worker;
import javafx.scene.layout.StackPane;
import javafx.scene.web.WebEngine;
import javafx.scene.web.WebView;
import netscape.javascript.JSObject;

/**
 * JavaFX wrapper around a {@link WebView} that renders Mermaid diagrams offline.
 *
 * <p>The view loads {@code /web/diagram.html} from the classpath. Calls to
 * {@link #render(String)} made before the page is ready are queued and executed once the page
 * finishes loading. Mermaid text is passed to JavaScript as a JSON string literal so it is never
 * concatenated raw into script source.
 */
public final class MermaidView extends StackPane {

    private final WebView webView;
    private final WebEngine engine;
    private final AtomicReference<String> pendingRender = new AtomicReference<>();
    private volatile boolean pageReady;
    private volatile Consumer<String> entityClickHandler;

    /**
     * Creates the view and begins loading the local Mermaid host page.
     */
    public MermaidView() {
        this.webView = new WebView();
        this.engine = webView.getEngine();
        this.engine.setJavaScriptEnabled(true);
        getChildren().add(webView);
        loadPage();
    }

    /**
     * Renders Mermaid source text. If the host page is not ready yet, the latest text is queued.
     *
     * @param mermaidText Mermaid diagram source; {@code null} renders an empty diagram
     */
    public void render(String mermaidText) {
        String text = mermaidText == null ? "" : mermaidText;
        if (!pageReady) {
            pendingRender.set(text);
            return;
        }
        runScript("render(" + toJsonString(text) + ")");
    }

    /** Zooms the diagram in. */
    public void zoomIn() {
        runScript("zoomIn()");
    }

    /** Zooms the diagram out. */
    public void zoomOut() {
        runScript("zoomOut()");
    }

    /** Fits the diagram to the available viewport. */
    public void fit() {
        runScript("fit()");
    }

    /**
     * Sets an optional handler notified when a rendered entity is clicked.
     *
     * <p>The bridge is best effort: when the host page does not expose clickable entities the
     * handler is simply never called.
     *
     * @param handler handler receiving the entity name, or {@code null} to clear
     */
    public void setOnEntityClicked(Consumer<String> handler) {
        this.entityClickHandler = handler;
    }

    private void loadPage() {
        URL resource = MermaidView.class.getResource("/web/diagram.html");
        engine.getLoadWorker().stateProperty().addListener((obs, oldState, newState) -> {
            if (newState == Worker.State.SUCCEEDED) {
                pageReady = true;
                installBridge();
                String pending = pendingRender.getAndSet(null);
                if (pending != null) {
                    runScript("render(" + toJsonString(pending) + ")");
                }
            } else if (newState == Worker.State.FAILED) {
                pageReady = false;
            }
        });
        if (resource == null) {
            engine.loadContent("<html><body style='font-family:sans-serif;padding:16px;color:#a33;'>"
                    + "Diagram resources not found (missing /web/diagram.html)." + "</body></html>");
            return;
        }
        engine.load(resource.toExternalForm());
    }

    private void installBridge() {
        try {
            Object window = engine.executeScript("window");
            if (window instanceof JSObject jsWindow) {
                jsWindow.setMember("javaBridge", new JavaBridge());
            }
        } catch (RuntimeException ignored) {
            // Bridge is optional; diagram rendering still works without it.
        }
    }

    private void runScript(String script) {
        Objects.requireNonNull(script, "script");
        Runnable action = () -> {
            if (!pageReady) {
                return;
            }
            try {
                engine.executeScript(script);
            } catch (RuntimeException ignored) {
                // Rendering failures are surfaced by the host page; do not crash the UI.
            }
        };
        if (Platform.isFxApplicationThread()) {
            action.run();
        } else {
            Platform.runLater(action);
        }
    }

    static String toJsonString(String value) {
        String s = value == null ? "" : value;
        StringBuilder out = new StringBuilder(s.length() + 16);
        out.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
        return out.toString();
    }

    /**
     * JS-visible bridge. Must be public so the WebView can invoke it.
     */
    public final class JavaBridge {

        /**
         * Called from JavaScript when an entity is clicked.
         *
         * @param name entity name
         */
        public void entityClicked(String name) {
            Consumer<String> handler = entityClickHandler;
            if (handler == null || name == null) {
                return;
            }
            if (Platform.isFxApplicationThread()) {
                handler.accept(name);
            } else {
                Platform.runLater(() -> handler.accept(name));
            }
        }
    }
}
