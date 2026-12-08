package com.schematomcp.codegen;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Minimal Mustache-like template engine used to render generated project files.
 *
 * <p>Only three constructs are supported: {@code {{name}}} raw variable substitution (missing
 * keys render as an empty string), {@code {{#name}}...{{/name}}} list sections and
 * {@code {{^name}}...{{/name}}} inverted sections. List sections iterate a
 * {@code List<Map<String,Object>>}; each item map is layered over the outer model. A boolean
 * {@code true} renders a list section exactly once. Inverted sections render for a missing key,
 * {@code null}, {@code false} or an empty list. Sections may be nested. Values are inserted
 * without escaping.</p>
 */
public final class Template {

    private Template() {
    }

    /**
     * Renders a template against a model.
     *
     * @param template the template text
     * @param model    values available to the template; {@code null} behaves like an empty model
     * @return the rendered text
     * @throws NullPointerException     if {@code template} is {@code null}
     * @throws IllegalArgumentException if a tag or section is malformed or unbalanced
     */
    public static String render(String template, Map<String, Object> model) {
        Objects.requireNonNull(template, "template");
        return renderFragment(template, model == null ? Map.of() : model);
    }

    private static String renderFragment(String template, Map<String, Object> model) {
        StringBuilder out = new StringBuilder();
        int cursor = 0;
        while (true) {
            int open = template.indexOf("{{", cursor);
            if (open < 0) {
                out.append(template, cursor, template.length());
                return out.toString();
            }
            out.append(template, cursor, open);
            int close = template.indexOf("}}", open + 2);
            if (close < 0) {
                throw new IllegalArgumentException("Unclosed template tag at index " + open);
            }
            String tag = template.substring(open + 2, close).trim();
            if (tag.startsWith("#") || tag.startsWith("^")) {
                String name = tag.substring(1).trim();
                Section section = findSection(template, close + 2, name);
                Object value = model.get(name);
                if (tag.startsWith("#")) {
                    out.append(renderList(section.body(), value, model));
                } else if (isFalsy(value)) {
                    out.append(renderFragment(section.body(), model));
                }
                cursor = section.end();
            } else if (tag.startsWith("/")) {
                throw new IllegalArgumentException("Unexpected closing tag {{" + tag + "}}");
            } else {
                Object value = model.get(tag);
                if (value != null) {
                    out.append(value);
                }
                cursor = close + 2;
            }
        }
    }

    private static String renderList(String body, Object value, Map<String, Object> outer) {
        if (value instanceof Boolean booleanValue) {
            return booleanValue ? renderFragment(body, outer) : "";
        }
        if (!(value instanceof List<?> list) || list.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (Object item : list) {
            Map<String, Object> layered = outer;
            if (item instanceof Map<?, ?> itemMap) {
                Map<String, Object> copy = new LinkedHashMap<>(outer);
                for (Map.Entry<?, ?> entry : itemMap.entrySet()) {
                    copy.put(String.valueOf(entry.getKey()), entry.getValue());
                }
                layered = copy;
            }
            out.append(renderFragment(body, layered));
        }
        return out.toString();
    }

    private static Section findSection(String template, int from, String name) {
        int depth = 0;
        int cursor = from;
        while (true) {
            int open = template.indexOf("{{", cursor);
            if (open < 0) {
                throw new IllegalArgumentException("Missing closing tag for section '" + name + "'");
            }
            int close = template.indexOf("}}", open + 2);
            if (close < 0) {
                throw new IllegalArgumentException("Unclosed template tag at index " + open);
            }
            String tag = template.substring(open + 2, close).trim();
            if (tag.startsWith("#") || tag.startsWith("^")) {
                depth++;
            } else if (tag.startsWith("/")) {
                if (depth == 0) {
                    String closing = tag.substring(1).trim();
                    if (!closing.equals(name)) {
                        throw new IllegalArgumentException("Section '" + name
                                + "' closed by '" + closing + "'");
                    }
                    return new Section(template.substring(from, open), close + 2);
                }
                depth--;
            }
            cursor = close + 2;
        }
    }

    private static boolean isFalsy(Object value) {
        return value == null || Boolean.FALSE.equals(value)
                || (value instanceof List<?> list && list.isEmpty());
    }

    private record Section(String body, int end) {
    }
}
