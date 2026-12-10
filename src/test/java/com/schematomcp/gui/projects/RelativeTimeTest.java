package com.schematomcp.gui.projects;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link RelativeTime}: one case per formatting branch.
 */
class RelativeTimeTest {

    private static String ago(long seconds) {
        return Instant.now().minusSeconds(seconds).toString();
    }

    @Test
    void nullOrBlankIsUnknown() {
        assertThat(RelativeTime.format(null)).isEqualTo("unknown");
        assertThat(RelativeTime.format("")).isEqualTo("unknown");
        assertThat(RelativeTime.format("   ")).isEqualTo("unknown");
    }

    @Test
    void malformedTimestampIsReturnedUnchanged() {
        assertThat(RelativeTime.format("not-a-timestamp")).isEqualTo("not-a-timestamp");
        assertThat(RelativeTime.format("2026-13-01T00:00:00Z")).isEqualTo("2026-13-01T00:00:00Z");
    }

    @Test
    void lessThanAMinuteIsJustNow() {
        assertThat(RelativeTime.format(ago(0))).isEqualTo("just now");
        assertThat(RelativeTime.format(ago(55))).isEqualTo("just now");
    }

    @Test
    void futureTimestampIsJustNow() {
        assertThat(RelativeTime.format(Instant.now().plusSeconds(3600).toString()))
                .isEqualTo("just now");
    }

    @Test
    void minutesAreSingularAndPlural() {
        assertThat(RelativeTime.format(ago(65))).isEqualTo("1 minute ago");
        assertThat(RelativeTime.format(ago(3 * 60 + 5))).isEqualTo("3 minutes ago");
    }

    @Test
    void hoursAreSingularAndPlural() {
        assertThat(RelativeTime.format(ago(3600 + 5))).isEqualTo("1 hour ago");
        assertThat(RelativeTime.format(ago(5 * 3600))).isEqualTo("5 hours ago");
    }

    @Test
    void daysAreSingularAndPlural() {
        assertThat(RelativeTime.format(ago(24 * 3600))).isEqualTo("1 day ago");
        assertThat(RelativeTime.format(ago(3L * 24 * 3600))).isEqualTo("3 days ago");
    }

    @Test
    void weeksAreUsedUpToThirtyDays() {
        assertThat(RelativeTime.format(ago(10L * 24 * 3600))).isEqualTo("1 week ago");
        assertThat(RelativeTime.format(ago(21L * 24 * 3600))).isEqualTo("3 weeks ago");
    }

    @Test
    void monthsAreUsedUpToAYear() {
        assertThat(RelativeTime.format(ago(60L * 24 * 3600))).isEqualTo("2 months ago");
        assertThat(RelativeTime.format(ago(360L * 24 * 3600))).isEqualTo("12 months ago");
    }

    @Test
    void yearsAreUsedForOlderTimestamps() {
        assertThat(RelativeTime.format(ago(400L * 24 * 3600))).isEqualTo("1 year ago");
        assertThat(RelativeTime.format(ago(3 * 365L * 24 * 3600))).isEqualTo("3 years ago");
    }
}
