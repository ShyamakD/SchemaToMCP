package com.schematomcp.validate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.schematomcp.core.ProgressListener;
import com.schematomcp.model.CompileReport;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CompileCheckerTest {

    @TempDir
    Path tempDir;

    @Test
    void validSourceCompilesAndClassesAppear() throws Exception {
        assumeTrue(CompileChecker.isCompilerAvailable(), "JDK compiler required");
        Path src = tempDir.resolve("src/main/java/com/example");
        Files.createDirectories(src);
        Files.writeString(src.resolve("Hello.java"), """
                package com.example;
                public class Hello {
                    public String hi() { return "hi"; }
                }
                """);

        CompileReport report = new CompileChecker().check(tempDir, ProgressListener.NOOP);

        assertThat(report.ok()).isTrue();
        assertThat(report.diagnostics()).isEmpty();
        assertThat(tempDir.resolve("target/classes/com/example/Hello.class")).exists();

        CompileChecker.deleteClasses(tempDir);
        assertThat(tempDir.resolve("target")).doesNotExist();
    }

    @Test
    void brokenSourceReportsFileNameAndLine() throws Exception {
        assumeTrue(CompileChecker.isCompilerAvailable(), "JDK compiler required");
        Path src = tempDir.resolve("src/main/java/com/example");
        Files.createDirectories(src);
        Files.writeString(src.resolve("Broken.java"), """
                package com.example;
                public class Broken {
                    public void bad() {
                        nope();
                    }
                }
                """);

        CompileReport report = new CompileChecker().check(tempDir, ProgressListener.NOOP);

        assertThat(report.ok()).isFalse();
        assertThat(report.diagnostics()).isNotEmpty();
        assertThat(report.diagnostics().get(0)).contains("Broken.java");
        assertThat(report.diagnostics().get(0)).contains(":4:");
    }
}
