package com.schematomcp.io;

import com.schematomcp.core.LogLevel;
import com.schematomcp.core.ProgressListener;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.stream.Stream;

/**
 * Publishes a fully prepared staging directory into a target output directory atomically where
 * possible, with rollback on failure.
 *
 * <p>Staging directories are created as siblings of the target so that {@code ATOMIC_MOVE} can be
 * used on the same filesystem. On failure the staging directory is deleted and the existing target
 * is left unchanged.</p>
 */
public final class AtomicPublisher {

    private static final DateTimeFormatter BACKUP_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final ConcurrentMap<Path, Boolean> STAGING_DIRS = new ConcurrentHashMap<>();
    private static final Thread SHUTDOWN_HOOK = new Thread(AtomicPublisher::cleanupRegisteredStagingDirs,
            "schematomcp-staging-cleanup");

    static {
        Runtime.getRuntime().addShutdownHook(SHUTDOWN_HOOK);
    }

    private final boolean overwrite;
    private final Mover mover;

    /**
     * Creates a publisher that uses the real filesystem mover.
     *
     * @param overwrite whether an existing non-empty target may be replaced
     */
    public AtomicPublisher(boolean overwrite) {
        this(overwrite, defaultMover());
    }

    /**
     * Creates a publisher with a custom mover. Intended for tests.
     *
     * @param overwrite whether an existing non-empty target may be replaced
     * @param mover     move implementation to use
     */
    public AtomicPublisher(boolean overwrite, Mover mover) {
        this.overwrite = overwrite;
        this.mover = Objects.requireNonNull(mover, "mover must not be null");
    }

    /**
     * Moves one path to another.
     */
    @FunctionalInterface
    public interface Mover {
        /**
         * Moves {@code source} to {@code destination}.
         *
         * @param source      source path
         * @param destination destination path
         * @param atomic      whether to request an atomic move
         * @throws IOException when the move fails
         */
        void move(Path source, Path destination, boolean atomic) throws IOException;
    }

    /**
     * Result of a successful publish operation.
     *
     * @param target         final output directory
     * @param backup         backup directory created when an existing target was replaced, otherwise {@code null}
     * @param usedAtomicMove whether the final publish used an atomic move rather than copy fallback
     */
    public record PublishResult(Path target, Path backup, boolean usedAtomicMove) { }

    /**
     * Computes a sibling staging directory name for a target directory.
     *
     * <p>The returned path is not created.</p>
     *
     * @param target final output directory
     * @return a staging directory path in the same parent directory
     */
    public static Path stagingDirFor(Path target) {
        Objects.requireNonNull(target, "target must not be null");
        Path absolute = target.toAbsolutePath().normalize();
        Path parent = absolute.getParent();
        if (parent == null) {
            throw new IllegalArgumentException("target must have a parent: " + target);
        }
        String name = absolute.getFileName().toString();
        return parent.resolve("." + name + ".staging-" + UUID.randomUUID());
    }

    /**
     * Publishes {@code staging} into {@code target}.
     *
     * <p>Behavior follows spec 8.8: absent target is moved in atomically (with copy fallback when
     * atomic move is unsupported); an existing non-empty target requires overwrite and is moved to
     * a timestamped backup before the staged content is moved in; on failure the staging directory
     * is deleted and the original target is restored.</p>
     *
     * @param staging  prepared staging directory
     * @param target   final output directory
     * @param listener progress listener for warnings
     * @return publish result
     * @throws IOException when publishing fails
     */
    public PublishResult publish(Path staging, Path target, ProgressListener listener) throws IOException {
        Objects.requireNonNull(staging, "staging must not be null");
        Objects.requireNonNull(target, "target must not be null");
        ProgressListener safeListener = listener == null ? ProgressListener.NOOP : listener;
        Path absStaging = staging.toAbsolutePath().normalize();
        Path absTarget = target.toAbsolutePath().normalize();
        registerStagingCleanup(absStaging);
        try {
            if (!Files.exists(absTarget)) {
                boolean atomic = moveWithFallback(absStaging, absTarget, safeListener);
                unregisterStagingCleanup(absStaging);
                return new PublishResult(absTarget, null, atomic);
            }

            if (!Files.isDirectory(absTarget)) {
                if (!overwrite) {
                    throw new java.nio.file.DirectoryNotEmptyException(absTarget.toString());
                }
                Path backup = backupPath(absTarget);
                move(absTarget, backup, true);
                try {
                    boolean atomic = moveWithFallback(absStaging, absTarget, safeListener);
                    unregisterStagingCleanup(absStaging);
                    return new PublishResult(absTarget, backup, atomic);
                } catch (Throwable t) {
                    rollback(absTarget, backup, absStaging);
                    throw t;
                }
            }

            if (!isEmptyDirectory(absTarget)) {
                if (!overwrite) {
                    throw new java.nio.file.DirectoryNotEmptyException(absTarget.toString());
                }
                Path backup = backupPath(absTarget);
                move(absTarget, backup, true);
                try {
                    boolean atomic = moveWithFallback(absStaging, absTarget, safeListener);
                    unregisterStagingCleanup(absStaging);
                    return new PublishResult(absTarget, backup, atomic);
                } catch (Throwable t) {
                    rollback(absTarget, backup, absStaging);
                    throw t;
                }
            }

            // Existing but empty directory: replace it.
            DeleteTreeVisitor.deleteRecursively(absTarget);
            try {
                boolean atomic = moveWithFallback(absStaging, absTarget, safeListener);
                unregisterStagingCleanup(absStaging);
                return new PublishResult(absTarget, null, atomic);
            } catch (Throwable t) {
                if (!Files.exists(absTarget)) {
                    try {
                        Files.createDirectories(absTarget);
                    } catch (IOException ignored) {
                        // Best effort: preserve original empty-directory state.
                    }
                }
                throw t;
            }
        } catch (Throwable t) {
            deleteQuietly(absStaging);
            if (t instanceof IOException io) {
                throw io;
            }
            if (t instanceof RuntimeException re) {
                throw re;
            }
            throw new IOException("Publish failed: " + t.getMessage(), t);
        }
    }

    /**
     * Registers a staging directory to be deleted by the JVM shutdown hook.
     *
     * @param staging staging directory to clean on JVM exit
     */
    public static void registerStagingCleanup(Path staging) {
        if (staging != null) {
            STAGING_DIRS.put(staging.toAbsolutePath().normalize(), Boolean.TRUE);
        }
    }

    /**
     * Removes a staging directory from shutdown cleanup.
     *
     * @param staging staging directory to unregister
     */
    public static void unregisterStagingCleanup(Path staging) {
        if (staging != null) {
            STAGING_DIRS.remove(staging.toAbsolutePath().normalize());
        }
    }

    /**
     * Finds stale staging directories left behind in {@code parent}.
     *
     * @param parent directory to scan
     * @return matching stale staging directories, sorted by path
     * @throws IOException when the directory cannot be listed
     */
    public static List<Path> findStaleStaging(Path parent) throws IOException {
        Objects.requireNonNull(parent, "parent must not be null");
        if (!Files.isDirectory(parent)) {
            return List.of();
        }
        List<Path> result = new ArrayList<>();
        try (Stream<Path> stream = Files.list(parent)) {
            stream.filter(Files::isDirectory)
                    .filter(path -> isStagingName(path.getFileName().toString()))
                    .forEach(result::add);
        }
        result.sort(Comparator.naturalOrder());
        return List.copyOf(result);
    }

    private void rollback(Path target, Path backup, Path staging) throws IOException {
        IOException failure = null;
        try {
            deleteQuietly(staging);
        } catch (RuntimeException e) {
            failure = new IOException("Failed to delete staging during rollback: " + staging, e);
        }
        if (Files.exists(target)) {
            try {
                DeleteTreeVisitor.deleteRecursively(target);
            } catch (IOException e) {
                failure = addSuppressed(failure, e);
            }
        }
        if (backup != null && Files.exists(backup) && !Files.exists(target)) {
            try {
                move(backup, target, true);
            } catch (IOException e) {
                failure = addSuppressed(failure, e);
                try {
                    move(backup, target, false);
                } catch (IOException copyBack) {
                    failure = addSuppressed(failure, copyBack);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    private static IOException addSuppressed(IOException primary, IOException secondary) {
        if (primary == null) {
            return secondary;
        }
        primary.addSuppressed(secondary);
        return primary;
    }

    private boolean moveWithFallback(Path staging, Path target, ProgressListener listener) throws IOException {
        try {
            move(staging, target, true);
            return true;
        } catch (AtomicMoveNotSupportedException e) {
            listener.log(LogLevel.WARN,
                    "Atomic move not supported for " + target + "; falling back to copy: " + e.getMessage());
            copyDirectory(staging, target);
            DeleteTreeVisitor.deleteRecursively(staging);
            return false;
        }
    }

    private void move(Path source, Path destination, boolean atomic) throws IOException {
        mover.move(source, destination, atomic);
    }

    private static Mover defaultMover() {
        return (source, destination, atomic) -> {
            if (atomic) {
                Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE);
            } else {
                Files.move(source, destination);
            }
        };
    }

    private static void copyDirectory(Path source, Path target) throws IOException {
        Files.walkFileTree(source, new CopyingFileVisitor(source, target));
    }

    private static boolean isEmptyDirectory(Path dir) throws IOException {
        try (Stream<Path> entries = Files.list(dir)) {
            return entries.findAny().isEmpty();
        }
    }

    private static Path backupPath(Path target) {
        Path parent = target.getParent();
        String base = target.getFileName().toString() + ".bak-" + LocalDateTime.now().format(BACKUP_FORMAT);
        Path candidate = parent.resolve(base);
        int suffix = 1;
        while (Files.exists(candidate)) {
            candidate = parent.resolve(base + "-" + suffix);
            suffix++;
        }
        return candidate;
    }

    private static boolean isStagingName(String name) {
        return name.startsWith(".") && name.contains(".staging-");
    }

    private static void deleteQuietly(Path path) {
        try {
            DeleteTreeVisitor.deleteRecursively(path);
        } catch (Exception ignored) {
            // Best effort: shutdown hook / failure cleanup must not throw.
        }
    }

    private static void cleanupRegisteredStagingDirs() {
        for (Path path : STAGING_DIRS.keySet()) {
            deleteQuietly(path);
            STAGING_DIRS.remove(path);
        }
    }

    private static final class CopyingFileVisitor extends java.nio.file.SimpleFileVisitor<Path> {
        private final Path source;
        private final Path target;

        private CopyingFileVisitor(Path source, Path target) {
            this.source = source;
            this.target = target;
        }

        @Override
        public java.nio.file.FileVisitResult preVisitDirectory(Path dir, java.nio.file.attribute.BasicFileAttributes attrs)
                throws IOException {
            Path relative = source.relativize(dir);
            Files.createDirectories(target.resolve(relative));
            return java.nio.file.FileVisitResult.CONTINUE;
        }

        @Override
        public java.nio.file.FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes attrs)
                throws IOException {
            Path relative = source.relativize(file);
            Path dest = target.resolve(relative);
            Path parent = dest.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.copy(file, dest, StandardCopyOption.COPY_ATTRIBUTES);
            return java.nio.file.FileVisitResult.CONTINUE;
        }
    }
}
