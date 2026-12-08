package com.schematomcp.io;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DeleteTreeVisitorTest {

    @TempDir
    Path tempDir;

    @Test
    void deleteRecursivelyRemovesNestedTree() throws Exception {
        Path root = tempDir.resolve("root");
        Files.createDirectories(root.resolve("a/b"));
        Files.writeString(root.resolve("a/b/file.txt"), "hello");
        Files.writeString(root.resolve("a/other.txt"), "x");

        DeleteTreeVisitor.deleteRecursively(root);

        assertThat(root).doesNotExist();
    }

    @Test
    void deleteRecursivelyIsNoOpWhenMissing() {
        Path missing = tempDir.resolve("missing");

        assertThatCode(() -> DeleteTreeVisitor.deleteRecursively(missing)).doesNotThrowAnyException();
        assertThat(missing).doesNotExist();
    }

    @Test
    void deleteRecursivelyDeletesSymbolicLinkButNotTarget() throws Exception {
        Path target = tempDir.resolve("target.txt");
        Files.writeString(target, "keep");
        Path link = tempDir.resolve("link.txt");
        Files.createSymbolicLink(link, target);

        DeleteTreeVisitor.deleteRecursively(link);

        assertThat(link).doesNotExist();
        assertThat(target).exists();
        assertThat(Files.readString(target)).isEqualTo("keep");
    }
}
