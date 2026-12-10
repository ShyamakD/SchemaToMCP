package com.schematomcp.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CliMainTest {

    @TempDir
    Path tempDir;

    @Test
    void helpReturnsZero() {
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        PrintStream originalOut = System.out;
        try {
            System.setOut(new PrintStream(sink, true, StandardCharsets.UTF_8));
            int code = CliMain.run(new String[]{"--cli", "--help"});
            assertThat(code).isZero();
            assertThat(sink.toString(StandardCharsets.UTF_8)).contains("--url").contains("--dry-run");
        } finally {
            System.setOut(originalOut);
        }
    }

    @Test
    void unknownFlagReturnsOne() {
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        PrintStream originalErr = System.err;
        try {
            System.setErr(new PrintStream(sink, true, StandardCharsets.UTF_8));
            int code = CliMain.run(new String[]{"--cli", "--bogus"});
            assertThat(code).isEqualTo(1);
        } finally {
            System.setErr(originalErr);
        }
    }

    @Test
    void missingUrlReturnsOne() {
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        PrintStream originalErr = System.err;
        try {
            System.setErr(new PrintStream(sink, true, StandardCharsets.UTF_8));
            int code = CliMain.run(
                    new String[]{"--cli", "--user", "shop", "--password-env", "CLI_TEST_PW"},
                    name -> "secret");
            assertThat(code).isEqualTo(1);
            assertThat(sink.toString(StandardCharsets.UTF_8)).contains("--url");
        } finally {
            System.setErr(originalErr);
        }
    }

    @Test
    void missingPasswordEnvironmentVariableReturnsOne() {
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        PrintStream originalErr = System.err;
        try {
            System.setErr(new PrintStream(sink, true, StandardCharsets.UTF_8));
            int code = CliMain.run(new String[]{
                    "--cli",
                    "--url", "jdbc:postgresql://127.0.0.1:1/shop",
                    "--user", "shop",
                    "--password-env", "CLI_TEST_MISSING"}, name -> null);
            assertThat(code).isEqualTo(1);
            assertThat(sink.toString(StandardCharsets.UTF_8)).contains("CLI_TEST_MISSING");
        } finally {
            System.setErr(originalErr);
        }
    }

    @Test
    void dryRunWithoutOutIsAcceptedByTheParser() {
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        PrintStream originalErr = System.err;
        try {
            System.setErr(new PrintStream(sink, true, StandardCharsets.UTF_8));
            int code = CliMain.run(new String[]{
                    "--cli",
                    "--dry-run",
                    "--url", "jdbc:postgresql://127.0.0.1:1/shop",
                    "--user", "shop",
                    "--password-env", "CLI_TEST_PW"}, name -> "secret");
            assertThat(code).isNotEqualTo(1);
        } finally {
            System.setErr(originalErr);
        }
    }

    @Test
    void twoModesTogetherReturnOne() {
        assertThat(runExpectingUserError("--cli", "--check", "--sync")).isEqualTo(1);
    }

    @Test
    void checkWithDryRunReturnsOne() {
        assertThat(runExpectingUserError("--cli", "--check", "--dry-run")).isEqualTo(1);
    }

    @Test
    void watchWithTooShortIntervalReturnsOne() {
        assertThat(runExpectingUserError("--cli", "--watch", "--interval", "3"))
                .isEqualTo(1);
    }

    @Test
    void intervalWithCheckReturnsOne() {
        assertThat(runExpectingUserError("--cli", "--check", "--interval", "30"))
                .isEqualTo(1);
    }

    @Test
    void checkWithPlanReturnsOne() {
        assertThat(runExpectingUserError("--cli", "--check", "--plan", "plan.json"))
                .isEqualTo(1);
    }

    @Test
    void checkWithoutOutReturnsOne() {
        assertThat(runExpectingUserError("--cli", "--check")).isEqualTo(1);
    }

    @Test
    void checkWithOutMissingPlanReturnsOne() {
        assertThat(runExpectingUserError("--cli", "--check", "--out", tempDir.toString()))
                .isEqualTo(1);
    }

    private static int runExpectingUserError(String... args) {
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        PrintStream originalErr = System.err;
        try {
            System.setErr(new PrintStream(sink, true, StandardCharsets.UTF_8));
            return CliMain.run(args, name -> "secret");
        } finally {
            System.setErr(originalErr);
        }
    }
}
