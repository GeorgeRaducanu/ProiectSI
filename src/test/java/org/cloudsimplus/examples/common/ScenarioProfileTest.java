package org.cloudsimplus.examples.common;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScenarioProfileTest {
    @Test
    void definesEverySupportedScenario() {
        assertEquals(
            List.of("normal", "peak", "multifault", "degraded"),
            ScenarioProfile.SCENARIOS);

        final var normal = ScenarioProfile.forScenario("NORMAL");
        assertEquals("normal", normal.scenario());
        assertEquals(0.1, normal.arrivalRate());
        assertEquals(60.0, normal.mttfSeconds());
        assertEquals(5.0, normal.mttrSeconds());
        assertEquals(DegradationConfig.NONE, normal.degradation());

        final var peak = ScenarioProfile.forScenario("peak");
        assertEquals(0.3, peak.peakStartFraction());
        assertEquals(0.6, peak.peakEndFraction());
        assertEquals(3.0, peak.peakMultiplier());
        assertEquals(60.0, peak.mttfSeconds());

        final var multifault = ScenarioProfile.forScenario("multifault");
        assertEquals(20.0, multifault.mttfSeconds());
        assertEquals(10.0, multifault.mttrSeconds());
        assertEquals(DegradationConfig.NONE, multifault.degradation());

        final var degraded = ScenarioProfile.forScenario("degraded");
        assertEquals(DegradationConfig.DEFAULT, degraded.degradation());
        assertEquals(60.0, degraded.mttfSeconds());
    }

    @Test
    void rejectsUnknownScenario() {
        assertThrows(
            IllegalArgumentException.class,
            () -> ScenarioProfile.forScenario("chaos"));
    }

    @Test
    void peakProfileGeneratesMoreArrivalsInsideThePeakWindow() {
        final var peakConfig = new ScenarioConfig(
            "monolith", "peak", 42, Map.of("monolith", 1), "round-robin",
            300.0, 1.0);
        final var normalConfig = new ScenarioConfig(
            "monolith", "normal", 42, Map.of("monolith", 1), "round-robin",
            300.0, 1.0);
        final var peakArrivals = ScenarioProfile.forScenario("peak")
            .workloadGenerator(peakConfig).generate(peakConfig);
        final var normalArrivals = ScenarioProfile.forScenario("normal")
            .workloadGenerator(normalConfig).generate(normalConfig);

        final long peakInWindow = peakArrivals.stream()
            .filter(time -> time >= 90.0 && time < 180.0)
            .count();
        final long normalInWindow = normalArrivals.stream()
            .filter(time -> time >= 90.0 && time < 180.0)
            .count();
        assertTrue(
            peakInWindow > normalInWindow,
            () -> "Expected the peak window to hold more arrivals: "
                + peakInWindow + " vs " + normalInWindow);
    }

    @Test
    void faultConfigAppliesMttfAndMttrToEveryService() {
        final var faults = ScenarioProfile.forScenario("multifault")
            .faultConfig(List.of("catalog", "cart"));
        assertEquals(
            Map.of("catalog", 20.0, "cart", 20.0),
            faults.mttfByService());
        assertEquals(
            Map.of("catalog", 10.0, "cart", 10.0),
            faults.mttrByService());
    }

    @Test
    void rejectsInvalidValues() {
        assertThrows(
            IllegalArgumentException.class,
            () -> new ScenarioProfile(
                "bad", 0.0, 0.0, 0.0, 1.0, 60.0, 5.0,
                DegradationConfig.NONE));
        assertThrows(
            IllegalArgumentException.class,
            () -> new ScenarioProfile(
                "bad", 0.1, 0.6, 0.3, 1.0, 60.0, 5.0,
                DegradationConfig.NONE));
        assertThrows(
            IllegalArgumentException.class,
            () -> new ScenarioProfile(
                "bad", 0.1, 0.0, 1.2, 1.0, 60.0, 5.0,
                DegradationConfig.NONE));
        assertThrows(
            IllegalArgumentException.class,
            () -> new ScenarioProfile(
                "bad", 0.1, 0.0, 0.0, 1.0, -1.0, 5.0,
                DegradationConfig.NONE));
    }
}
