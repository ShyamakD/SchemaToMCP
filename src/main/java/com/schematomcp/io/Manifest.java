package com.schematomcp.io;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Records SHA-256 hashes and sizes for files written into a staging/output directory.
 *
 * <p>The manifest itself is stored at {@code .schematomcp/manifest.json} and is intentionally not
 * listed as an entry. Writes are thread-safe so multiple files can be rendered in parallel.</p>
 */
public final class Manifest {

    private static final String MANIFEST_DIR = ".schematomcp";
    private static final String MANIFEST_FILE = "manifest.json";
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    private static final TypeReference<List<Map<String, Object>>> LIST_TYPE = new TypeReference<>() { };

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    /**
     * Writes UTF-8 content to {@code relativePath} under {@code root}, computes its SHA-256 while
     * writing, and records the result.
     *
     * <p>Parent directories are created as needed. The file is created with {@code CREATE_NEW} and
     * must not already exist.</p>
     *
     * @param root         staging/output root directory
     * @param relativePath path relative to {@code root}
     * @param content      UTF-8 text content to write
     * @throws IOException when writing or hashing fails
     */
    public void writeAndRecord(Path root, Path relativePath, String content) throws IOException {
        Objects.requireNonNull(root, "root must not be null");
        Objects.requireNonNull(relativePath, "relativePath must not be null");
        Objects.requireNonNull(content, "content must not be null");
        Path target = resolve(root, relativePath);
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        MessageDigest digest = sha256();
        long size;
        try (OutputStream out = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
             DigestOutputStream digestOut = new DigestOutputStream(out, digest)) {
            byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
            digestOut.write(bytes);
            size = bytes.length;
        }
        entries.put(normalize(relativePath), new Entry(normalize(relativePath), size, hex(digest)));
    }

    /**
     * Hashes an existing file under {@code root} and records its path, size and SHA-256.
     *
     * @param root         staging/output root directory
     * @param relativePath path relative to {@code root}
     * @throws IOException when reading or hashing fails
     */
    public void recordExisting(Path root, Path relativePath) throws IOException {
        Objects.requireNonNull(root, "root must not be null");
        Objects.requireNonNull(relativePath, "relativePath must not be null");
        Path target = resolve(root, relativePath);
        MessageDigest digest = sha256();
        long size = 0L;
        try (InputStream in = Files.newInputStream(target);
             DigestInputStream digestIn = new DigestInputStream(in, digest)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = digestIn.read(buffer)) != -1) {
                size += read;
            }
        }
        entries.put(normalize(relativePath), new Entry(normalize(relativePath), size, hex(digest)));
    }

    /**
     * Writes the manifest JSON to {@code <root>/.schematomcp/manifest.json}.
     *
     * <p>Entries are sorted by path and contain {@code path}, {@code size}, and {@code sha256}.</p>
     *
     * @param root staging/output root directory
     * @throws IOException when the manifest cannot be written
     */
    public void write(Path root) throws IOException {
        Objects.requireNonNull(root, "root must not be null");
        Path dir = root.resolve(MANIFEST_DIR);
        Files.createDirectories(dir);
        Path manifest = dir.resolve(MANIFEST_FILE);
        List<Map<String, Object>> payload = new ArrayList<>();
        for (Entry entry : sortedEntries()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("path", entry.path());
            item.put("size", entry.size());
            item.put("sha256", entry.sha256());
            payload.add(item);
        }
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(manifest.toFile(), payload);
    }

    /**
     * Verifies the files listed in {@code <root>/.schematomcp/manifest.json}.
     *
     * <p>Returns one message per missing or mismatching file. An empty list means every listed
     * file exists and matches the recorded size and SHA-256. The manifest file itself is not part
     * of the manifest and is not verified as an entry.</p>
     *
     * @param root staging/output root directory
     * @return verification errors; empty when all listed files are intact
     * @throws IOException when the manifest cannot be read
     */
    public static List<String> verify(Path root) throws IOException {
        Objects.requireNonNull(root, "root must not be null");
        Path manifest = root.resolve(MANIFEST_DIR).resolve(MANIFEST_FILE);
        List<Map<String, Object>> payload = MAPPER.readValue(manifest.toFile(), LIST_TYPE);
        List<String> problems = new ArrayList<>();
        for (Map<String, Object> item : payload) {
            String path = String.valueOf(item.get("path"));
            long expectedSize = ((Number) item.get("size")).longValue();
            String expectedSha = String.valueOf(item.get("sha256"));
            Path file = root.resolve(path);
            if (Files.notExists(file)) {
                problems.add("Missing file: " + path);
                continue;
            }
            long actualSize = Files.size(file);
            String actualSha = sha256Hex(file);
            if (actualSize != expectedSize || !expectedSha.equalsIgnoreCase(expectedSha)) {
                problems.add("Hash/size mismatch: " + path
                        + " (expected size=" + expectedSize + " sha256=" + expectedSha
                        + ", actual size=" + actualSize + " sha256=" + actualSha + ")");
            }
        }
        return problems;
    }

    /**
     * Returns the number of recorded file entries.
     *
     * @return entry count
     */
    public int size() {
        return entries.size();
    }

    private List<Entry> sortedEntries() {
        List<Entry> list = new ArrayList<>(entries.values());
        list.sort(Comparator.comparing(Entry::path));
        return list;
    }

    private static Path resolve(Path root, Path relativePath) {
        if (relativePath.isAbsolute()) {
            throw new IllegalArgumentException("relativePath must be relative: " + relativePath);
        }
        Path normalized = relativePath.normalize();
        if (normalized.getNameCount() == 0 || normalized.startsWith("..")) {
            throw new IllegalArgumentException("relativePath escapes root: " + relativePath);
        }
        return root.resolve(normalized).normalize();
    }

    private static String normalize(Path relativePath) {
        Path normalized = relativePath.normalize();
        if (normalized.isAbsolute() || normalized.getNameCount() == 0 || normalized.startsWith("..")) {
            throw new IllegalArgumentException("relativePath must stay within root: " + relativePath);
        }
        return normalized.toString().replace('\\', '/');
    }

    private static String sha256Hex(Path file) throws IOException {
        MessageDigest digest = sha256();
        try (InputStream in = Files.newInputStream(file);
             DigestInputStream digestIn = new DigestInputStream(in, digest)) {
            byte[] buffer = new byte[8192];
            while (digestIn.read(buffer) != -1) {
                // read fully to update digest
            }
        }
        return hex(digest);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private static String hex(MessageDigest digest) {
        return HexFormat.of().formatHex(digest.digest());
    }

    private record Entry(String path, long size, String sha256) { }
}
