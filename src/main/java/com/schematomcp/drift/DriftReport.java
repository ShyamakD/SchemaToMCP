package com.schematomcp.drift;

import java.util.ArrayList;
import java.util.List;

/**
 * Summary of schema differences compared to a baseline plan/snapshot.
 */
public record DriftReport(List<DriftItem> items, boolean fromSnapshot) {

    /**
     * Normalizes nullable list fields.
     */
    public DriftReport {
        items = items == null ? List.of() : List.copyOf(items);
    }

    /**
     * Returns {@code true} when any drift items exist.
     *
     * @return whether drift was detected
     */
    public boolean hasDrift() {
        return !items.isEmpty();
    }

    /**
     * Returns breaking items.
     *
     * @return breaking items
     */
    public List<DriftItem> breaking() {
        return filter(DriftKind.BREAKING);
    }

    /**
     * Returns additive items.
     *
     * @return additive items
     */
    public List<DriftItem> additive() {
        return filter(DriftKind.ADDITIVE);
    }

    /**
     * Returns minor items.
     *
     * @return minor items
     */
    public List<DriftItem> minor() {
        return filter(DriftKind.MINOR);
    }

    private List<DriftItem> filter(DriftKind kind) {
        List<DriftItem> out = new ArrayList<>();
        for (DriftItem item : items) {
            if (item.kind() == kind) {
                out.add(item);
            }
        }
        return out;
    }

    /**
     * Formats a readable multi-line report.
     *
     * @return report text
     */
    public String format() {
        if (items.isEmpty()) {
            StringBuilder sb = new StringBuilder("No schema drift.");
            if (!fromSnapshot) {
                sb.append("\n(no schema.json snapshot; compared against the tools "
                        + "in plan.json only)");
            }
            return sb.toString();
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Schema drift: ").append(breaking().size()).append(" breaking, ")
                .append(additive().size()).append(" additive, ")
                .append(minor().size()).append(" minor");
        if (!fromSnapshot) {
            sb.append("\n(no schema.json snapshot; compared against the tools "
                    + "in plan.json only)");
        }
        appendSection(sb, "BREAKING", breaking());
        appendSection(sb, "ADDITIVE", additive());
        appendSection(sb, "MINOR", minor());
        return sb.toString().trim();
    }

    private static void appendSection(StringBuilder sb, String title, List<DriftItem> list) {
        if (list.isEmpty()) {
            return;
        }
        sb.append('\n').append(title);
        for (DriftItem item : list) {
            sb.append('\n').append("  ");
            if (item.column() != null && !item.column().isBlank()) {
                sb.append(item.table()).append('.').append(item.column());
            } else {
                sb.append(item.table());
            }
            sb.append(": ").append(item.message());
            if (!item.affectedTools().isEmpty()) {
                sb.append(" (tools: ").append(String.join(", ", item.affectedTools())).append(')');
            }
        }
    }
}
