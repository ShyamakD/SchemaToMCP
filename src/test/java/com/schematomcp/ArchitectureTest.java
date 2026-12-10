package com.schematomcp;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArchitectureTest {

    private static final Path MAIN = Paths.get("src", "main", "java");
    private static final Set<String> ENGINE = Set.of("db", "model", "types", "plan", "ai",
            "validate", "codegen", "io", "testclient", "core");
    private static final Pattern JAVAFX_IMPORT =
            Pattern.compile("^\\s*import\\s+(static\\s+)?javafx\\.");
    private static final Pattern UI_IMPORT =
            Pattern.compile("^\\s*import\\s+(static\\s+)?com\\.schematomcp\\.(gui|app)\\.");
    private static final Pattern SECRET_URL =
            Pattern.compile("jdbc:postgresql://[^\"\\s]*password=");
    private static final Pattern TOP_LEVEL_TYPE =
            Pattern.compile("^public\\s+.*\\b(class|interface|enum|record)\\s+(\\w+)");

    private static List<Path> sources() throws IOException {
        try (Stream<Path> walk = Files.walk(MAIN)) {
            return walk.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".java"))
                    .sorted().toList();
        }
    }

    private static String relative(Path file) {
        return MAIN.relativize(file).toString().replace('\\', '/');
    }

    private static String text(Path file) {
        try { return Files.readString(file); }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }

    private static List<String> matchingLines(String rel, String content, Pattern pattern) {
        List<String> hits = new ArrayList<>();
        List<String> lines = content.lines().toList();
        for (int i = 0; i < lines.size(); i++) {
            if (pattern.matcher(lines.get(i)).find()) hits.add(rel + ":" + (i + 1));
        }
        return hits;
    }

    @Test
    void javafxImportsAreConfinedToGuiAndGuiMain() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path file : sources()) {
            String rel = relative(file);
            if (!rel.startsWith("com/schematomcp/gui/") && !rel.equals("com/schematomcp/app/GuiMain.java"))
                offenders.addAll(matchingLines(rel, text(file), JAVAFX_IMPORT));
        }
        assertTrue(offenders.isEmpty(), "javafx imports outside gui/ and app/GuiMain.java: " + offenders);
    }

    @Test
    void enginePackagesDoNotImportUiPackages() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path file : sources()) {
            String rel = relative(file);
            String pkg = rel.contains("/") ? rel.substring(0, rel.indexOf('/')) : "";
            if (ENGINE.contains(pkg)) offenders.addAll(matchingLines(rel, text(file), UI_IMPORT));
        }
        assertTrue(offenders.isEmpty(), "engine packages must not import gui/app: " + offenders);
    }

    @Test
    void noHardCodedJdbcUrlWithPassword() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path file : sources())
            if (SECRET_URL.matcher(text(file)).find()) offenders.add(relative(file));
        assertTrue(offenders.isEmpty(), "hard-coded JDBC URL with password in: " + offenders);
    }

    @Test
    void publicTopLevelTypesHaveJavadoc() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path file : sources()) {
            List<String> lines = text(file).lines().toList();
            for (int i = 0; i < lines.size(); i++) {
                Matcher m = TOP_LEVEL_TYPE.matcher(lines.get(i));
                if (m.find() && !hasJavadocAbove(lines, i))
                    offenders.add(relative(file) + ":" + (i + 1) + " " + m.group(2));
            }
        }
        assertTrue(offenders.isEmpty(), "public top-level types without Javadoc: " + offenders);
    }

    static boolean hasJavadocAbove(List<String> lines, int declaration) {
        int i = declaration - 1;
        while (i >= 0 && lines.get(i).strip().startsWith("@")) i--;
        if (i < 0 || !lines.get(i).strip().endsWith("*/")) return false;
        int end = i;
        while (i >= 0) {
            String line = lines.get(i);
            if (line.contains("/**")) return true;
            if (i < end && line.contains("*/")) return false;
            i--;
        }
        return false;
    }

    @Test
    void hasJavadocAboveRecognizesJavadocThroughAnnotations() {
        assertTrue(hasJavadocAbove(List.of(
                "/** Docs. */",
                "public record A(int x) {}"), 1), "Javadoc directly above");
        assertTrue(hasJavadocAbove(List.of(
                "/**",
                " * Docs.",
                " */",
                "@JsonInclude(JsonInclude.Include.NON_NULL)",
                "public record A(int x) {}"), 4), "Javadoc + one annotation");
        assertTrue(hasJavadocAbove(List.of(
                "/**",
                " * Docs.",
                " */",
                "@Deprecated",
                "@JsonInclude(JsonInclude.Include.NON_NULL)",
                "public record A(int x) {}"), 5), "Javadoc + two annotations");
        assertFalse(hasJavadocAbove(List.of(
                "// Docs.",
                "public record A(int x) {}"), 1), "plain // comment is not Javadoc");
        assertFalse(hasJavadocAbove(List.of(
                "/*",
                " * Not Javadoc.",
                " */",
                "public record A(int x) {}"), 3), "block comment is not Javadoc");
    }
}
