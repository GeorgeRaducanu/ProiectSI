package org.cloudsimplus.examples.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DegradationConfigTest {
    @Test
    void noneKeepsBaseCapacity() {
        assertEquals(1_000, DegradationConfig.NONE.coreMips(0, 1_000));
        assertEquals(1_000, DegradationConfig.NONE.coreMips(5, 1_000));
    }

    @Test
    void defaultDegradesFirstReplicaOnly() {
        assertEquals(500, DegradationConfig.DEFAULT.coreMips(0, 1_000));
        assertEquals(1_000, DegradationConfig.DEFAULT.coreMips(1, 1_000));
    }

    @Test
    void appliesFactorToConfiguredReplicas() {
        final var degradation = new DegradationConfig(2, 0.25);
        assertEquals(250, degradation.coreMips(0, 1_000));
        assertEquals(250, degradation.coreMips(1, 1_000));
        assertEquals(1_000, degradation.coreMips(2, 1_000));
    }

    @Test
    void rejectsInvalidConfiguration() {
        assertThrows(
            IllegalArgumentException.class,
            () -> new DegradationConfig(-1, 1.0));
        assertThrows(
            IllegalArgumentException.class,
            () -> new DegradationConfig(0, 0.0));
        assertThrows(
            IllegalArgumentException.class,
            () -> new DegradationConfig(0, -0.5));
        assertThrows(
            IllegalArgumentException.class,
            () -> new DegradationConfig(0, 1.5));
        assertThrows(
            IllegalArgumentException.class,
            () -> new DegradationConfig(0, Double.NaN));
        assertThrows(
            IllegalArgumentException.class,
            () -> new DegradationConfig(0, Double.POSITIVE_INFINITY));
        assertThrows(
            IllegalArgumentException.class,
            () -> DegradationConfig.DEFAULT.coreMips(-1, 1_000));
        assertThrows(
            IllegalArgumentException.class,
            () -> DegradationConfig.DEFAULT.coreMips(0, 0));
    }
}
