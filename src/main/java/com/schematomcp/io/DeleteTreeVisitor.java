package com.schematomcp.io;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Objects;

/**
 * Recursively deletes a file tree without following symbolic links.
 *
 * <p>Directories are deleted after their contents. Missing roots are ignored so callers can use
 * this as a best-effort cleanup helper.</p>
 */
public final class DeleteTreeVisitor extends SimpleFileVisitor<Path> {

    private DeleteTreeVisitor() {
    }

    /**
     * Deletes {@code root} and everything below it.
     *
     * <p>If {@code root} does not exist, this method does nothing. Symbolic links are deleted as
     * links and are never followed.</p>
     *
     * @param root the file or directory to delete
     * @throws IOException when deletion fails
     */
    public static void deleteRecursively(Path root) throws IOException {
        Objects.requireNonNull(root, "root must not be null");
        if (Files.notExists(root) && !Files.isSymbolicLink(root)) {
            return;
        }
        Files.walkFileTree(root, new DeleteTreeVisitor());
    }

    @Override
    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
        Files.deleteIfExists(file);
        return FileVisitResult.CONTINUE;
    }

    @Override
    public FileVisitResult visitFileFailed(Path file, IOException exc) throws IOException {
        if (exc != null && Files.notExists(file)) {
            return FileVisitResult.CONTINUE;
        }
        throw exc;
    }

    @Override
    public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
        if (exc != null) {
            throw exc;
        }
        Files.deleteIfExists(dir);
        return FileVisitResult.CONTINUE;
    }
}
