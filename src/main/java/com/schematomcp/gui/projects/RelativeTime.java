package com.schematomcp.gui.projects;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;

/**
 * Formats ISO-8601 generation timestamps as short relative descriptions.
 */
final class RelativeTime {

    private RelativeTime() {
    }

    /**
     * Returns the relative time between the given instant and now.
     *
     * @param generatedAt ISO-8601 timestamp, may be {@code null} or malformed
     * @return a description such as {@code "3 days ago"}; malformed input is returned unchanged
     */
    static String format(String generatedAt) {
        if (generatedAt == null || generatedAt.isBlank()) {
            return "unknown";
        }
        Instant instant;
        try {
            instant = Instant.parse(generatedAt);
        } catch (DateTimeParseException e) {
            return generatedAt;
        }
        long seconds = Duration.between(instant, Instant.now()).getSeconds();
        if (seconds < 60) {
            return "just now";
        }
        long minutes = seconds / 60;
        if (minutes < 60) {
            return unit(minutes, "minute");
        }
        long hours = minutes / 60;
        if (hours < 24) {
            return unit(hours, "hour");
        }
        long days = hours / 24;
        if (days < 7) {
            return unit(days, "day");
        }
        long weeks = days / 7;
        if (days < 30) {
            return unit(weeks, "week");
        }
        long months = days / 30;
        if (days < 365) {
            return unit(months, "month");
        }
        return unit(days / 365, "year");
    }

    private static String unit(long count, String name) {
        long safe = Math.max(1, count);
        return safe + " " + name + (safe == 1 ? " ago" : "s ago");
    }
}
