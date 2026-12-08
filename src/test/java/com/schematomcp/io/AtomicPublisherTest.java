package com.schematomcp.io;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.schematomcp.core.ProgressListener;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AtomicPublisherTest {

    @TempDir
    Path tempDir;

    @Test
    void targetAbsentMovesStagingIn() throws Exception {
        Path staging = tempDir.resolve(".out.staging-1");
        Path target = tempDir.resolve("out");
        Files.createDirectories(staging);
        Files.writeString(staging.resolve("file.txt"), "new");

        AtomicPublisher.PublishResult result = new AtomicPublisher(false).publish(staging, target, ProgressListener.NOOP);

        assertThat(result.target()).isEqualTo(target.toAbsolutePath().normalize());
        assertThat(result.backup()).isNull();
        assertThat(target.resolve("file.txt")).hasContent("new");
        assertThat(staging).doesNotExist();
    }

    @Test
    void nonEmptyTargetWithoutOverwriteThrowsAndLeavesTargetUntouched() throws Exception {
        Path staging = tempDir.resolve(".out.staging-2");
        Path target = tempDir.resolve("out");
        Files.createDirectories(staging);
        Files.writeString(staging.resolve("file.txt"), "new");
        Files.createDirectories(target);
        Files.writeString(target.resolve("file.txt"), "old");

        assertThatThrownBy(() -> new AtomicPublisher(false).publish(staging, target, ProgressListener.NOOP))
                .isInstanceOf(java.nio.file.DirectoryNotEmptyException.class);

        assertThat(target.resolve("file.txt")).hasContent("old");
        assertThat(staging).doesNotExist();
    }

    @Test
    void overwriteMovesTargetToBackupAndPublishesNewContent() throws Exception {
        Path staging = tempDir.resolve(".out.staging-3");
        Path target = tempDir.resolve("out");
        Files.createDirectories(staging);
        Files.writeString(staging.resolve("file.txt"), "new");
        Files.createDirectories(target);
        Files.writeString(target.resolve("file.txt"), "old");

        AtomicPublisher.PublishResult result = new AtomicPublisher(true).publish(staging, target, ProgressListener.NOOP);

        assertThat(target.resolve("file.txt")).hasContent("new");
        assertThat(result.backup()).isNotNull();
        assertThat(result.backup()).exists();
        assertThat(result.backup().resolve("file.txt")).hasContent("old");
        assertThat(staging).doesNotExist();
    }

    @Test
    void failureOnSecondMoveRestoresBackupAndDeletesStaging() throws Exception {
        Path staging = tempDir.resolve(".out.staging-4");
        Path target = tempDir.resolve("out");
        Files.createDirectories(staging);
        Files.writeString(staging.resolve("file.txt"), "new");
        Files.createDirectories(target);
        Files.writeString(target.resolve("file.txt"), "old");

        AtomicInteger moves = new AtomicInteger();
        AtomicPublisher.Mover mover = (source, destination, atomic) -> {
            int call = moves.incrementAndGet();
            if (call == 2) {
                throw new IOException("boom on second move");
            }
            if (atomic) {
                Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE);
            } else {
                Files.move(source, destination);
            }
        };

        assertThatThrownBy(() -> new AtomicPublisher(true, mover).publish(staging, target, ProgressListener.NOOP))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("boom");

        assertThat(target.resolve("file.txt")).hasContent("old");
        assertThat(staging).doesNotExist();
        Path parent = tempDir;
        try (var stream = Files.list(parent)) {
            assertThat(stream.noneMatch(p -> p.getFileName().toString().startsWith("out.bak-"))).isTrue();
        }
    }

    @Test
    void atomicMoveNotSupportedFallsBackToCopy() throws Exception {
        Path staging = tempDir.resolve(".out.staging-5");
        Path target = tempDir.resolve("out");
        Files.createDirectories(staging.resolve("nested"));
        Files.writeString(staging.resolve("nested/file.txt"), "copied");

        AtomicPublisher.Mover mover = (source, destination, atomic) -> {
            if (atomic) {
                throw new AtomicMoveNotSupportedException(source.toString(), destination.toString(), "nope");
            }
            Files.move(source, destination);
        };

        AtomicPublisher.PublishResult result = new AtomicPublisher(false, mover).publish(staging, target, ProgressListener.NOOP);

        assertThat(result.usedAtomicMove()).isFalse();
        assertThat(target.resolve("nested/file.txt")).hasContent("copied");
        assertThat(staging).doesNotExist();
    }

    @Test
    void findsStaleStagingDirectories() throws Exception {
        Path stale = tempDir.resolve(".out.staging-old");
        Files.createDirectories(stale);
        Files.createDirectories(tempDir.resolve("out"));
        Files.createDirectories(tempDir.resolve(".not-staging"));

        List<Path> found = AtomicPublisher.findStaleStaging(tempDir);

        assertThat(found).containsExactly(stale);
    }

    @Test
    void emptyTargetDirectoryIsReplaced() throws Exception {
        Path staging = tempDir.resolve(".out.staging-6");
        Path target = tempDir.resolve("out");
        Files.createDirectories(staging);
        Files.writeString(staging.resolve("file.txt"), "new");
        Files.createDirectories(target);

        new AtomicPublisher(false).publish(staging, target, ProgressListener.NOOP);

        assertThat(target.resolve("file.txt")).hasContent("new");
        assertThat(staging).doesNotExist();
    }
}
