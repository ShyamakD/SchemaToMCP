package com.schematomcp.codegen;

import java.nio.file.Path;
import java.util.Objects;

/**
 * One generated file, ready to be written into a staging directory.
 *
 * @param relativePath path relative to the generated project root
 * @param content      complete UTF-8 file content
 */
public record RenderedFile(Path relativePath, String content) {

    /**
     * Creates an immutable rendered file.
     *
     * @throws NullPointerException if any argument is {@code null}
     */
    public RenderedFile {
        Objects.requireNonNull(relativePath, "relativePath");
        Objects.requireNonNull(content, "content");
    }
}
