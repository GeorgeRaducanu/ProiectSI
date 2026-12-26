package org.cloudsimplus.examples.common;

import org.cloudsimplus.core.CloudSimPlus;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PeriodicSamplerTest {
    @Test
    void emitsSamplesAtIntervalMultiplesUpToDuration() {
        final var simulation = new CloudSimPlus();
        final var sampledTimes = new ArrayList<Double>();
        final var clockAtSample = new ArrayList<Double>();
        new PeriodicSampler(
            simulation,
            2.0,
            7.0,
            time -> {
                sampledTimes.add(time);
                clockAtSample.add(simulation.clock());
            });

        simulation.start();

        assertEquals(List.of(2.0, 4.0, 6.0), sampledTimes);
        assertEquals(List.of(2.0, 4.0, 6.0), clockAtSample);
    }

    @Test
    void emitsNothingWhenIntervalExceedsDuration() {
        final var simulation = new CloudSimPlus();
        final var sampledTimes = new ArrayList<Double>();
        new PeriodicSampler(simulation, 10.0, 5.0, sampledTimes::add);

        simulation.start();

        assertEquals(List.of(), sampledTimes);
    }

    @Test
    void rejectsInvalidConfiguration() {
        final var simulation = new CloudSimPlus();
        assertThrows(
            IllegalArgumentException.class,
            () -> new PeriodicSampler(simulation, 0, 10, time -> { }));
        assertThrows(
            IllegalArgumentException.class,
            () -> new PeriodicSampler(simulation, -1, 10, time -> { }));
        assertThrows(
            IllegalArgumentException.class,
            () -> new PeriodicSampler(simulation, Double.NaN, 10, time -> { }));
        assertThrows(
            IllegalArgumentException.class,
            () -> new PeriodicSampler(simulation, 1, 0, time -> { }));
        assertThrows(
            IllegalArgumentException.class,
            () -> new PeriodicSampler(
                simulation, 1, Double.POSITIVE_INFINITY, time -> { }));
        assertThrows(
            NullPointerException.class,
            () -> new PeriodicSampler(simulation, 1, 10, null));
    }
}
