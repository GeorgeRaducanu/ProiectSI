package org.cloudsimplus.examples.common;

import org.cloudsimplus.core.CloudSimPlus;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DeferredActionsTest {
    @Test
    void runsCallbacksAtScheduledTimesInOrder() {
        final var simulation = new CloudSimPlus();
        final var events = new ArrayList<String>();
        final var deferred = new DeferredActions(simulation);
        deferred.scheduleAfter(
            2.0, () -> events.add("second@" + simulation.clock()));
        deferred.scheduleAfter(
            0.0, () -> events.add("zero@" + simulation.clock()));
        deferred.scheduleAfter(
            1.0, () -> events.add("first@" + simulation.clock()));

        simulation.start();

        assertEquals(
            List.of("zero@0.0", "first@1.0", "second@2.0"), events);
    }

    @Test
    void rejectsInvalidDelayAndNullAction() {
        final var simulation = new CloudSimPlus();
        final var deferred = new DeferredActions(simulation);

        assertThrows(
            IllegalArgumentException.class,
            () -> deferred.scheduleAfter(-1.0, () -> { }));
        assertThrows(
            IllegalArgumentException.class,
            () -> deferred.scheduleAfter(Double.NaN, () -> { }));
        assertThrows(
            IllegalArgumentException.class,
            () -> deferred.scheduleAfter(Double.POSITIVE_INFINITY, () -> { }));
        assertThrows(
            NullPointerException.class,
            () -> deferred.scheduleAfter(1.0, null));
    }
}
