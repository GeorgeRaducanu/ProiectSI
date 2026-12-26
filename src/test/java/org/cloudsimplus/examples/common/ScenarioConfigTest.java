package org.cloudsimplus.examples.common;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ScenarioConfigTest {
    @Test
    void allocationPolicyFallsBackToDefaultAndUsesOverride() {
        final var base = new ScenarioConfig(
            "microservices", "normal", 42, Map.of("catalog", 2),
            "round-robin", 10.0, 1.0);
        assertEquals("round-robin", base.allocationPolicyFor("catalog"));

        final var overridden = new ScenarioConfig(
            "microservices", "normal", 42, Map.of("catalog", 2),
            "round-robin", 10.0, 1.0, Map.of("catalog", "least-loaded"));
        assertEquals("least-loaded", overridden.allocationPolicyFor("catalog"));
        assertEquals("round-robin", overridden.allocationPolicyFor("cart"));
    }

    @Test
    void rejectsBlankAllocationPolicyOverride() {
        assertThrows(
            IllegalArgumentException.class,
            () -> new ScenarioConfig(
                "microservices", "normal", 42, Map.of("catalog", 2),
                "round-robin", 10.0, 1.0, Map.of(" ", "least-loaded")));
        assertThrows(
            IllegalArgumentException.class,
            () -> new ScenarioConfig(
                "microservices", "normal", 42, Map.of("catalog", 2),
                "round-robin", 10.0, 1.0, Map.of("catalog", " ")));
    }

    @Test
    void rejectsNonPositiveSamplingInterval() {
        assertThrows(
            IllegalArgumentException.class,
            () -> new ScenarioConfig(
                "monolith", "normal", 42, Map.of("monolith", 1),
                "round-robin", 10.0, 0.0));
    }
}
