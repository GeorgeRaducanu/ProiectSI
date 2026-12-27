package org.cloudsimplus.examples;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CommandLineTest {
    @Test
    void parsesPositionalsAndOptionsInAnyOrder() {
        final var cli = CommandLine.parse(new String[] {
            "monolith", "--policy", "least-loaded", "peak", "7"});

        assertEquals(List.of("monolith", "peak", "7"), cli.positional());
        assertEquals("least-loaded", cli.option("policy"));
        assertNull(cli.option("missing"));
        assertEquals("fallback", cli.option("missing", "fallback"));
        assertEquals("monolith", cli.positional(0, "x"));
        assertEquals("x", cli.positional(5, "x"));
    }

    @Test
    void rejectsDuplicateAndValueLessOptions() {
        assertThrows(
            IllegalArgumentException.class,
            () -> CommandLine.parse(new String[] {"--policy"}));
        assertThrows(
            IllegalArgumentException.class,
            () -> CommandLine.parse(new String[] {"--", "value"}));
        assertThrows(
            IllegalArgumentException.class,
            () -> CommandLine.parse(new String[] {
                "--policy", "round-robin", "--policy", "least-loaded"}));
    }

    @Test
    void rejectsUnknownOptions() {
        final var cli = CommandLine.parse(
            new String[] {"--policy", "round-robin", "--bogus", "1"});

        final var exception = assertThrows(
            IllegalArgumentException.class,
            () -> cli.rejectUnknownOptions(Set.of("policy")));
        assertEquals("unknown option(s): [--bogus]", exception.getMessage());
        cli.rejectUnknownOptions(Set.of("policy", "bogus"));
    }

    @Test
    void parsesNumbersWithFriendlyErrors() {
        assertEquals(42, CommandLine.parseInt("seed", " 42 "));
        assertEquals(42L, CommandLine.parseLong("seed", "42"));
        assertEquals(0.5, CommandLine.parseDouble("sampling", "0.5"));

        assertThrows(
            IllegalArgumentException.class,
            () -> CommandLine.parseInt("seed", "abc"));
        assertThrows(
            IllegalArgumentException.class,
            () -> CommandLine.parseDouble("sampling", "abc"));
    }
}
