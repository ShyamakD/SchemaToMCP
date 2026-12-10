package com.schematomcp.io;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ManifestTest {

    @TempDir
    Path tempDir;

    @Test
    void concurrentWriteAndRecordProducesCorrectHashes() throws Exception {
        Manifest manifest = new Manifest();
        int count = 40;
        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                final int index = i;
                tasks.add(() -> {
                    String content = "content-" + index + "\n";
                    manifest.writeAndRecord(tempDir, Path.of("dir/file-" + index + ".txt"), content);
                    return null;
                });
            }
            List<Future<Void>> futures = executor.invokeAll(tasks);
            for (Future<Void> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }

        manifest.write(tempDir);

        for (int i = 0; i < count; i++) {
            Path file = tempDir.resolve("dir/file-" + i + ".txt");
            String content = "content-" + i + "\n";
            assertThat(file).exists();
            assertThat(Files.readString(file)).isEqualTo(content);
        }
        assertThat(manifest.size()).isEqualTo(count);
        assertThat(Manifest.verify(tempDir)).isEmpty();

        String json = Files.readString(tempDir.resolve(".schematomcp/manifest.json"));
        assertThat(json).contains("\"path\" : \"dir/file-0.txt\"");
        assertThat(json).contains("\"sha256\" : \"" + sha256("content-0\n") + "\"");
        assertThat(json.indexOf("file-0.txt")).isLessThan(json.indexOf("file-1.txt"));
    }

    @Test
    void verifyDetectsTamperedFile() throws Exception {
        Manifest manifest = new Manifest();
        manifest.writeAndRecord(tempDir, Path.of("README.md"), "hello");
        manifest.write(tempDir);

        Files.writeString(tempDir.resolve("README.md"), "tampered");

        List<String> problems = Manifest.verify(tempDir);
        assertThat(problems).hasSize(1);
        assertThat(problems.get(0)).contains("README.md");
        assertThat(problems.get(0)).contains("Hash/size mismatch");
    }

    @Test
    void verifyReportsModifiedFileWithSameSize() throws Exception {
        Manifest manifest = new Manifest();
        manifest.writeAndRecord(tempDir, Path.of("same-size.txt"), "abc");
        manifest.write(tempDir);

        Files.writeString(tempDir.resolve("same-size.txt"), "xyz");

        List<String> problems = Manifest.verify(tempDir);
        assertThat(problems).hasSize(1);
        assertThat(problems.get(0)).contains("same-size.txt");
    }

    @Test
    void manifestFileIsNotListedInItself() throws Exception {
        Manifest manifest = new Manifest();
        manifest.writeAndRecord(tempDir, Path.of("a.txt"), "A");
        manifest.recordExisting(tempDir, Path.of("a.txt"));
        manifest.write(tempDir);

        String json = Files.readString(tempDir.resolve(".schematomcp/manifest.json"));
        assertThat(json).doesNotContain("manifest.json");
        assertThat(Manifest.verify(tempDir)).isEmpty();
        assertThat(manifest.size()).isEqualTo(1);
    }

    private static String sha256(String value) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        digest.update(value.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest.digest());
    }
}
