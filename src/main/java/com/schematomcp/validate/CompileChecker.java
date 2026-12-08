package com.schematomcp.validate;

import com.schematomcp.core.LogLevel;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.io.DeleteTreeVisitor;
import com.schematomcp.model.CompileReport;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Stream;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/**
 * Compiles rendered Java sources in-process using the system Java compiler.
 *
 * <p>Compilation uses the generator's runtime classpath and targets Java 21 bytecode semantics
 * via {@code --release 21}. Generated classes are written under {@code <stagingRoot>/target/classes}
 * and can be deleted before publish.</p>
 */
public final class CompileChecker {

    public CompileChecker() {
    }

    /**
     * Returns whether a system Java compiler is available in the current runtime.
     *
     * @return {@code true} when {@link ToolProvider#getSystemJavaCompiler()} is non-null
     */
    public static boolean isCompilerAvailable() {
        return ToolProvider.getSystemJavaCompiler() != null;
    }

    /**
     * Compiles every {@code .java} file under {@code <stagingRoot>/src/main/java}.
     *
     * <p>If no system compiler is available (for example a JRE-only runtime), the check is skipped
     * and reported as a successful compile report with a warning diagnostic.</p>
     *
     * @param stagingRoot rendered project root
     * @param listener    progress listener for log messages
     * @return compile report with success flag and diagnostics
     * @throws IOException when sources cannot be listed or the file manager fails
     */
    public CompileReport check(Path stagingRoot, ProgressListener listener) throws IOException {
        Objects.requireNonNull(stagingRoot, "stagingRoot must not be null");
        ProgressListener safeListener = listener == null ? ProgressListener.NOOP : listener;

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            String message = "SKIPPED: no system Java compiler (JRE only)";
            safeListener.log(LogLevel.WARN, message);
            return new CompileReport(true, List.of(message));
        }

        Path sourceRoot = stagingRoot.resolve("src").resolve("main").resolve("java");
        List<Path> sources = listJavaSources(sourceRoot);
        if (sources.isEmpty()) {
            safeListener.log(LogLevel.WARN, "No Java sources found under " + sourceRoot);
            return new CompileReport(true, List.of());
        }

        Path classesDir = stagingRoot.resolve("target").resolve("classes");
        Files.createDirectories(classesDir);

        List<String> options = new ArrayList<>();
        options.add("-proc:none");
        options.add("--release");
        options.add("21");
        options.add("-classpath");
        options.add(System.getProperty("java.class.path", ""));
        options.add("-d");
        options.add(classesDir.toString());

        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager fileManager =
                     compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            Iterable<? extends JavaFileObject> units =
                    fileManager.getJavaFileObjectsFromPaths(sources);
            StringWriter output = new StringWriter();
            Boolean ok = compiler.getTask(output, fileManager, diagnostics, options, null, units).call();
            List<String> messages = formatDiagnostics(sourceRoot, diagnostics);
            if (!Boolean.TRUE.equals(ok)) {
                for (String message : messages) {
                    safeListener.log(LogLevel.ERROR, message);
                }
                if (messages.isEmpty()) {
                    String fallback = "Compilation failed with no diagnostics";
                    safeListener.log(LogLevel.ERROR, fallback);
                    messages = List.of(fallback);
                }
                return new CompileReport(false, messages);
            }
            if (!messages.isEmpty()) {
                for (String message : messages) {
                    safeListener.log(LogLevel.WARN, message);
                }
            }
            safeListener.log(LogLevel.INFO, "Compiled " + sources.size() + " Java source file(s)");
            return new CompileReport(true, messages);
        }
    }

    /**
     * Deletes compiled classes under {@code <stagingRoot>/target}.
     *
     * @param stagingRoot rendered project root
     * @throws IOException when deletion fails
     */
    public static void deleteClasses(Path stagingRoot) throws IOException {
        Objects.requireNonNull(stagingRoot, "stagingRoot must not be null");
        DeleteTreeVisitor.deleteRecursively(stagingRoot.resolve("target"));
    }

    private static List<Path> listJavaSources(Path sourceRoot) throws IOException {
        if (!Files.isDirectory(sourceRoot)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.walk(sourceRoot)) {
            return stream.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".java"))
                    .sorted(Comparator.naturalOrder())
                    .toList();
        }
    }

    private static List<String> formatDiagnostics(Path sourceRoot, DiagnosticCollector<JavaFileObject> diagnostics) {
        List<String> messages = new ArrayList<>();
        for (Diagnostic<? extends JavaFileObject> diagnostic : diagnostics.getDiagnostics()) {
            if (diagnostic.getKind() != Diagnostic.Kind.ERROR) {
                continue;
            }
            String file = fileName(sourceRoot, diagnostic);
            long line = diagnostic.getLineNumber();
            String location = line > 0 ? String.valueOf(line) : "?";
            String message = diagnostic.getMessage(Locale.ROOT);
            messages.add(file + ":" + location + ": " + message);
        }
        return messages;
    }

    private static String fileName(Path sourceRoot, Diagnostic<? extends JavaFileObject> diagnostic) {
        JavaFileObject source = diagnostic.getSource();
        if (source == null) {
            return "<unknown>";
        }
        try {
            Path path = Path.of(source.toUri());
            if (path.isAbsolute() && path.startsWith(sourceRoot)) {
                return sourceRoot.relativize(path).toString().replace('\\', '/');
            }
            Path fileName = path.getFileName();
            return fileName == null ? path.toString() : fileName.toString();
        } catch (RuntimeException e) {
            String name = source.getName();
            int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
            return slash >= 0 ? name.substring(slash + 1) : name;
        }
    }
}
