package com.schematomcp.codegen;

import com.schematomcp.plan.NamingStrategy;
import java.util.Set;

/**
 * Helpers that turn arbitrary text into valid Java string literals and identifiers.
 */
public final class JavaNames {

    private static final Set<String> RESERVED_WORDS = Set.of(
            "_", "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char",
            "class", "const", "continue", "default", "do", "double", "else", "enum", "extends",
            "final", "finally", "float", "for", "goto", "if", "implements", "import",
            "instanceof", "int", "interface", "long", "native", "new", "package", "private",
            "protected", "public", "return", "short", "static", "strictfp", "super", "switch",
            "synchronized", "this", "throw", "throws", "transient", "try", "void", "volatile",
            "while", "true", "false", "null", "var", "record", "yield", "sealed", "permits");

    private JavaNames() {
    }

    /**
     * Returns a quoted Java string literal for the supplied text.
     *
     * <p>Backslashes, double quotes, newlines, carriage returns and tabs use their usual escape
     * sequences. Other control characters and non-ASCII characters are emitted as
     * {@code \\uXXXX} escapes.</p>
     *
     * @param s text to escape; {@code null} becomes an empty literal
     * @return the quoted and escaped literal, including the surrounding double quotes
     */
    public static String javaStringLiteral(String s) {
        if (s == null) {
            return "\"\"";
        }
        StringBuilder out = new StringBuilder(s.length() + 2);
        out.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '"' -> out.append("\\\"");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20 || c > 0x7e) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }

    /**
     * Converts arbitrary text into a valid Java identifier.
     *
     * <p>Invalid characters become underscores, a leading digit is prefixed with an underscore,
     * an empty input becomes {@code _}, and Java reserved words are prefixed with an
     * underscore.</p>
     *
     * @param raw source text
     * @return a valid Java identifier
     */
    public static String identifier(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "_";
        }
        StringBuilder out = new StringBuilder(raw.length() + 1);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (i == 0) {
                if (Character.isJavaIdentifierStart(c)) {
                    out.append(c);
                } else if (Character.isDigit(c)) {
                    out.append('_').append(c);
                } else {
                    out.append('_');
                }
            } else {
                out.append(Character.isJavaIdentifierPart(c) ? c : '_');
            }
        }
        String result = out.toString();
        if (result.isEmpty()) {
            result = "_";
        }
        return RESERVED_WORDS.contains(result) ? "_" + result : result;
    }

    /**
     * Converts a snake_case name to a PascalCase Java class name.
     *
     * @param snake snake_case name
     * @return the PascalCase name produced by {@link NamingStrategy#pascalCase(String)}
     */
    public static String className(String snake) {
        return NamingStrategy.pascalCase(snake);
    }
}
