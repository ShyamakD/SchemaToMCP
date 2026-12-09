package com.schematomcp.gui;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.schematomcp.core.OutputOptions;
import com.schematomcp.db.ConnectionConfig;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.PlannerOptions;
import com.schematomcp.plan.Selection;
import com.schematomcp.plan.ShopFixture;
import com.schematomcp.plan.ToolPlanner;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.control.TableView;
import javafx.scene.image.PixelReader;
import javafx.scene.image.WritableImage;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.stage.WindowEvent;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/**
 * Optional visual check for the wizard. Nothing happens unless the system property
 * {@code schematomcp.screenshots} names an output directory. The test then drives the real
 * {@link MainWindow} on the JavaFX application thread and writes one PNG per wizard step.
 */
class GuiScreenshotsTest {

    private static final String OUTPUT_PROPERTY = "schematomcp.screenshots";
    private static final long FX_TIMEOUT_SECONDS = 60;
    private static final long DIAGRAM_PAUSE_MILLIS = 700;
    private static final List<String> STEP_FILES = List.of(
            "1-connect.png",
            "2-schema-map.png",
            "3-tool-map.png",
            "4-generate.png",
            "5-test.png");

    @Test
    void writesOneScreenshotPerWizardStep() throws Exception {
        String configured = System.getProperty(OUTPUT_PROPERTY);
        assumeTrue(configured != null && !configured.isBlank(),
                "Set -Dschematomcp.screenshots=<directory> to capture wizard screenshots");

        Path output = Path.of(configured);
        Files.createDirectories(output);
        startJavaFx();
        try {
            captureWizard(output);
        } finally {
            stopJavaFx();
        }
    }

    private static void startJavaFx() throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        try {
            Platform.startup(started::countDown);
        } catch (IllegalStateException alreadyRunning) {
            return;
        }
        if (!started.await(FX_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("JavaFX toolkit did not start in time");
        }
    }

    private static void stopJavaFx() {
        try {
            fx(() -> {
                for (Window window : List.copyOf(Window.getWindows())) {
                    window.hide();
                }
            });
        } catch (RuntimeException ignored) {
            // A failing capture may have closed the stage already; exit is still safe.
        }
        Platform.exit();
    }

    private static void captureWizard(Path output) throws Exception {
        AtomicReference<Stage> stageRef = new AtomicReference<>();
        AtomicReference<MainWindow> windowRef = new AtomicReference<>();
        fx(() -> {
            Stage stage = new Stage();
            stage.setWidth(1280);
            stage.setHeight(800);
            MainWindow window = new MainWindow(stage);
            stage.setWidth(1280);
            stage.setHeight(800);
            stage.show();
            fillState(window.state(), output);
            stageRef.set(stage);
            windowRef.set(window);
        });

        Stage stage = stageRef.get();
        MainWindow window = windowRef.get();
        Scene scene = stage.getScene();
        try {
            for (int i = 0; i < STEP_FILES.size(); i++) {
                int index = i;
                fx(() -> showStep(window, index));
                settle();
                writeScreenshot(scene, output.resolve(STEP_FILES.get(index)));
            }

            fx(() -> showStep(window, 2));
            settle();
            if (selectThreeTools(scene)) {
                settle();
                writeScreenshot(scene, output.resolve("6-tool-map-bulk.png"));
            }
        } finally {
            fx(() -> {
                window.state().executor().shutdownNow();
                stage.fireEvent(new WindowEvent(stage, WindowEvent.WINDOW_CLOSE_REQUEST));
            });
        }
    }

    private static void fillState(WizardState state, Path output) {
        SchemaModel model = ShopFixture.model();
        Selection selection = Selection.defaults(model);
        ToolPlan plan = ToolPlanner.plan(model, selection,
                new PlannerOptions("shop-mcp", "com.example.shopmcp"));

        state.schemas().setAll("public");
        state.schema().set("public");
        state.config().set(ConnectionConfig.of("localhost", 5433, "shop", "shop",
                "shop".toCharArray(), null, "public"));
        state.model().set(model);
        state.selection().set(selection);
        state.plan().set(plan);
        state.output().set(new OutputOptions(output.resolve("generated-server").toString(),
                "shop-mcp", "com.example.shopmcp", "com.example", false));
        // result() stays empty: GenerateScreen clears it each time that step is entered.
    }

    private static void showStep(MainWindow window, int index) {
        try {
            Method method;
            try {
                method = MainWindow.class.getMethod("showStep", int.class);
            } catch (NoSuchMethodException notYetPublic) {
                method = MainWindow.class.getDeclaredMethod("showScreen", int.class);
                method.setAccessible(true);
            }
            method.invoke(window, index);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("Could not show wizard step " + index, cause);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Could not locate a wizard step switch", e);
        }
    }

    private static void settle() throws InterruptedException {
        fx(() -> {
        });
        fx(() -> {
        });
        Thread.sleep(DIAGRAM_PAUSE_MILLIS);
    }

    private static boolean selectThreeTools(Scene scene) {
        AtomicBoolean selected = new AtomicBoolean();
        fx(() -> {
            for (Node node : scene.getRoot().lookupAll(".table-view")) {
                if (node instanceof TableView<?> table
                        && table.getItems().size() >= 3
                        && table.getItems().get(0) instanceof ToolDef) {
                    table.getSelectionModel().clearSelection();
                    for (int row = 0; row < 3; row++) {
                        table.getSelectionModel().select(row);
                    }
                    selected.set(true);
                    break;
                }
            }
        });
        return selected.get();
    }

    private static void writeScreenshot(Scene scene, Path target) throws IOException {
        AtomicReference<BufferedImage> pixels = new AtomicReference<>();
        fx(() -> {
            WritableImage image = scene.getRoot().snapshot(new SnapshotParameters(), null);
            pixels.set(toBufferedImage(image));
        });
        assertTrue(ImageIO.write(pixels.get(), "png", target.toFile()),
                "No PNG writer is available for " + target);
    }

    private static BufferedImage toBufferedImage(WritableImage image) {
        int width = (int) image.getWidth();
        int height = (int) image.getHeight();
        BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        PixelReader reader = image.getPixelReader();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                result.setRGB(x, y, reader.getArgb(x, y));
            }
        }
        return result;
    }

    private static void fx(Runnable action) {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> error = new AtomicReference<>();
        Platform.runLater(() -> {
            try {
                action.run();
            } catch (Throwable failure) {
                error.set(failure);
            } finally {
                done.countDown();
            }
        });
        try {
            if (!done.await(FX_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("JavaFX action did not finish in time");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for JavaFX", e);
        }
        Throwable failure = error.get();
        if (failure instanceof RuntimeException runtime) {
            throw runtime;
        }
        if (failure instanceof Error assertion) {
            throw assertion;
        }
        if (failure != null) {
            throw new IllegalStateException("JavaFX action failed", failure);
        }
    }
}
