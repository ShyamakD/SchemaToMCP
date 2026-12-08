package com.schematomcp.plan;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Deterministic naming helpers used by the planner.
 *
 * <p>All methods are pure and free of I/O so that planning the same schema twice yields the same
 * names.</p>
 */
public final class NamingStrategy {

    private static final Pattern VALID_TOOL_NAME = Pattern.compile("^[a-z][a-z0-9_]{0,63}$");
    private static final int MAX_TOOL_NAME_LENGTH = 64;
    private static final int HASHED_PREFIX_LENGTH = 59;

    private static final Set<String> JAVA_RESERVED_WORDS = Set.of(
            "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class",
            "const", "continue", "default", "do", "double", "else", "enum", "extends", "final",
            "finally", "float", "for", "goto", "if", "implements", "import", "instanceof", "int",
            "interface", "long", "native", "new", "package", "private", "protected", "public",
            "return", "short", "static", "strictfp", "super", "switch", "synchronized", "this",
            "throw", "throws", "transient", "try", "void", "volatile", "while", "true", "false",
            "null", "var", "record", "yield", "sealed", "permits");

    private NamingStrategy() {
    }

    /**
     * Converts a snake_case plural table name to its singular entity name.
     *
     * @param name table or entity name
     * @return the singular form; {@code null} when the input is {@code null}
     */
    public static String singularize(String name) {
        if (name == null || name.isEmpty()) {
            return name;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        int length = name.length();
        if (lower.endsWith("ies") && length > 3) {
            return name.substring(0, length - 3) + "y";
        }
        if (lower.endsWith("sses")) {
            return name.substring(0, length - 2);
        }
        if (lower.endsWith("xes") || lower.endsWith("ches") || lower.endsWith("shes")) {
            return name.substring(0, length - 2);
        }
        if (lower.endsWith("ss") || lower.endsWith("us") || lower.endsWith("is")) {
            return name;
        }
        if (lower.endsWith("s")) {
            return name.substring(0, length - 1);
        }
        return name;
    }

    /**
     * Returns the plural form used in list tool names: the raw table name when it already ends in
     * {@code s}, otherwise the singularized name plus {@code s}.
     *
     * @param table table name
     * @return the plural list name; {@code null} when the input is {@code null}
     */
    public static String listName(String table) {
        if (table == null || table.isEmpty()) {
            return table;
        }
        if (table.toLowerCase(Locale.ROOT).endsWith("s")) {
            return table;
        }
        return singularize(table) + "s";
    }

    /**
     * Converts an underscore-separated identifier to space-separated words.
     *
     * @param snake snake_case identifier
     * @return the words separated by single spaces; {@code null} when the input is {@code null}
     */
    public static String words(String snake) {
        return snake == null ? null : snake.replace('_', ' ');
    }

    /**
     * Normalizes an arbitrary candidate into a valid tool name.
     *
     * <p>The result is lowercased, characters outside {@code [a-z0-9_]} become underscores,
     * repeated underscores collapse, names not starting with a letter gain a {@code t_} prefix,
     * and names longer than 64 characters are truncated to 59 characters plus a 4-character hash
     * suffix.</p>
     *
     * @param raw raw candidate name
     * @return a valid tool name, or {@code null} when the input is {@code null}
     */
    public static String toToolName(String raw) {
        if (raw == null) {
            return null;
        }
        String lowered = raw.toLowerCase(Locale.ROOT);
        StringBuilder name = new StringBuilder(lowered.length());
        boolean previousUnderscore = false;
        for (int i = 0; i < lowered.length(); i++) {
            char c = lowered.charAt(i);
            char normalized;
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_') {
                normalized = c;
            } else {
                normalized = '_';
            }
            if (normalized == '_') {
                if (previousUnderscore) {
                    continue;
                }
                previousUnderscore = true;
            } else {
                previousUnderscore = false;
            }
            name.append(normalized);
        }
        String result = name.toString();
        if (result.isEmpty() || result.charAt(0) < 'a' || result.charAt(0) > 'z') {
            result = "t_" + result;
        }
        if (result.length() > MAX_TOOL_NAME_LENGTH) {
            result = result.substring(0, HASHED_PREFIX_LENGTH) + "_" + shortHash(raw);
        }
        return result;
    }

    private static String shortHash(String raw) {
        String hash = Integer.toHexString(raw.hashCode());
        if (hash.length() > 4) {
            return hash.substring(hash.length() - 4);
        }
        return "0".repeat(4 - hash.length()) + hash;
    }

    /**
     * Returns whether a name matches the tool-name grammar {@code ^[a-z][a-z0-9_]{0,63}$}.
     *
     * @param n candidate name
     * @return {@code true} when the name is valid; {@code false} for {@code null}
     */
    public static boolean isValidToolName(String n) {
        return n != null && VALID_TOOL_NAME.matcher(n).matches();
    }

    /**
     * Returns the first free name among {@code base}, {@code base_2}, {@code base_3}, ...
     *
     * @param base  preferred name
     * @param taken already used names; the set is not modified
     * @return the first name not present in {@code taken}
     */
    public static String uniqueName(String base, Set<String> taken) {
        Set<String> used = taken == null ? Set.of() : taken;
        if (!used.contains(base)) {
            return base;
        }
        int suffix = 2;
        while (used.contains(base + "_" + suffix)) {
            suffix++;
        }
        return base + "_" + suffix;
    }

    /**
     * Converts a snake_case identifier to PascalCase, prefixing reserved words with
     * {@code _} and names starting with a digit with {@code T}.
     *
     * @param snake snake_case identifier
     * @return the PascalCase name; {@code null} when the input is {@code null}
     */
    public static String pascalCase(String snake) {
        if (snake == null || snake.isEmpty()) {
            return snake;
        }
        StringBuilder result = new StringBuilder(snake.length());
        for (String part : snake.split("_", -1)) {
            if (part.isEmpty()) {
                continue;
            }
            result.append(Character.toUpperCase(part.charAt(0)));
            result.append(part.substring(1));
        }
        String pascal = result.toString();
        if (JAVA_RESERVED_WORDS.contains(snake.toLowerCase(Locale.ROOT))) {
            return "_" + pascal;
        }
        if (!pascal.isEmpty() && Character.isDigit(pascal.charAt(0))) {
            return "T" + pascal;
        }
        return pascal;
    }
}
