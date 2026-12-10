package com.schematomcp.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.schematomcp.core.Stage;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class TextProgressListenerTest {

    @Test
    void unknownTotalPrintsRunningCountWithoutBar() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        TextProgressListener listener =
                new TextProgressListener(new PrintStream(out, true, StandardCharsets.UTF_8));

        listener.stageStarted(Stage.RENDER, 0);
        listener.unitCompleted(Stage.RENDER, "A.java");

        String text = out.toString(StandardCharsets.UTF_8);
        assertThat(text).contains("[RENDER] started" + System.lineSeparator())
                .contains("[RENDER] 1 A.java")
                .doesNotContain("0 units").doesNotContain("/0").doesNotContain("%");
    }

    @Test
    void knownTotalPrintsCountAndBar() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        TextProgressListener listener =
                new TextProgressListener(new PrintStream(out, true, StandardCharsets.UTF_8));

        listener.stageStarted(Stage.VALIDATE, 2);
        listener.unitCompleted(Stage.VALIDATE, "list_orders");

        String text = out.toString(StandardCharsets.UTF_8);
        assertThat(text).contains("[VALIDATE] started (2 units)")
                .contains("[VALIDATE] 1/2 list_orders").contains("50%");
    }
}
