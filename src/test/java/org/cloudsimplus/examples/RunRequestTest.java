package org.cloudsimplus.examples;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RunRequestTest {
    @Test
    void appliesDefaults() {
        final var request = RunRequest.parse(new String[0]);
        final var config = request.config();

        assertEquals("monolith", config.architecture());
        assertEquals("normal", config.scenario());
        assertEquals(42L, config.seed());
        assertEquals(Map.of("monolith", 2), config.replicasPerService());
        assertEquals("round-robin", config.allocationPolicy());
        assertEquals(300.0, config.duration());
        assertEquals(1.0, config.samplingInterval());
        assertEquals(Path.of("results"), request.outputRoot());
    }

    @Test
    void parsesPositionalArgumentsForMicroservices() {
        final var request = RunRequest.parse(
            new String[] {"microservices", "peak", "7", "3", "50"});
        final var config = request.config();

        assertEquals("microservices", config.architecture());
        assertEquals("peak", config.scenario());
        assertEquals(7L, config.seed());
        assertEquals(
            Map.of("catalog", 3, "cart", 3, "orders", 3, "payment", 3,
                "notification", 3),
            config.replicasPerService());
        assertEquals(50.0, config.duration());
    }

    @Test
    void appliesNamedOptions() {
        final var request = RunRequest.parse(new String[] {
            "microservices", "normal", "1", "2",
            "--replicas-per-service", "catalog=4,payment=3",
            "--policy", "least-loaded",
            "--sampling", "0.5",
            "--output", "out"});
        final var config = request.config();

        assertEquals(
            Map.of("catalog", 4, "cart", 2, "orders", 2, "payment", 3,
                "notification", 2),
            config.replicasPerService());
        assertEquals("least-loaded", config.allocationPolicy());
        assertEquals(0.5, config.samplingInterval());
        assertEquals(Path.of("out"), request.outputRoot());
    }

    @Test
    void appliesMonolithReplicaOverride() {
        final var request = RunRequest.parse(new String[] {
            "monolith", "normal", "1", "2",
            "--replicas-per-service", "monolith=3"});

        assertEquals(
            Map.of("monolith", 3), request.config().replicasPerService());
    }

    @Test
    void rejectsInvalidArguments() {
        assertThrows(
            IllegalArgumentException.class,
            () -> RunRequest.parse(new String[] {
                "monolith", "normal", "1", "2", "10", "extra"}));
        assertThrows(
            IllegalArgumentException.class,
            () -> RunRequest.parse(new String[] {"--bogus", "1"}));
        assertThrows(
            IllegalArgumentException.class,
            () -> RunRequest.parse(new String[] {"docker", "normal", "1"}));
        assertThrows(
            IllegalArgumentException.class,
            () -> RunRequest.parse(new String[] {"monolith", "chaos"}));
        assertThrows(
            IllegalArgumentException.class,
            () -> RunRequest.parse(new String[] {"monolith", "normal", "x"}));
        assertThrows(
            IllegalArgumentException.class,
            () -> RunRequest.parse(new String[] {
                "monolith", "normal", "1", "0"}));
        assertThrows(
            IllegalArgumentException.class,
            () -> RunRequest.parse(new String[] {
                "monolith", "normal", "1", "2",
                "--replicas-per-service", "catalog=3"}));
        assertThrows(
            IllegalArgumentException.class,
            () -> RunRequest.parse(new String[] {
                "microservices", "normal", "1", "2",
                "--replicas-per-service", "catalog=3,catalog=4"}));
        assertThrows(
            IllegalArgumentException.class,
            () -> RunRequest.parse(new String[] {
                "microservices", "normal", "1", "2",
                "--replicas-per-service", "catalog"}));
        assertThrows(
            IllegalArgumentException.class,
            () -> RunRequest.parse(new String[] {
                "monolith", "normal", "1", "2",
                "--policy", "random"}));
        assertThrows(
            IllegalArgumentException.class,
            () -> RunRequest.parse(new String[] {
                "monolith", "normal", "1", "2", "-5"}));
        assertThrows(
            IllegalArgumentException.class,
            () -> RunRequest.parse(new String[] {
                "monolith", "normal", "1", "2", "10",
                "--output", " "}));
    }
}
