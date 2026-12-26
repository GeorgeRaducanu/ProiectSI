package org.cloudsimplus.examples.common;

import org.cloudsimplus.core.CloudSimEntity;
import org.cloudsimplus.core.CloudSimPlus;
import org.cloudsimplus.core.events.SimEvent;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Emits one simulation event per workload arrival time, in ascending order.
 *
 * <p>The dispatcher owns the arrival clock only; deciding how a request is
 * handled (submitted or rejected) is delegated to the callback. This keeps
 * arrival handling outside the broker, which would otherwise postpone
 * requests arriving while every replica is unavailable instead of failing
 * them.</p>
 */
public final class ArrivalDispatcher extends CloudSimEntity {
    private static final int ARRIVAL_EVENT_TAG = 300;

    private final List<Double> arrivals;
    private final Consumer<Double> onArrival;
    private int nextIndex;

    /**
     * Creates and registers the dispatcher in the simulation.
     *
     * @param simulation simulation the dispatcher belongs to
     * @param arrivals non-negative arrival times, in ascending order, in simulated seconds
     * @param onArrival callback invoked at each arrival with its arrival time
     */
    public ArrivalDispatcher(
        final CloudSimPlus simulation,
        final List<Double> arrivals,
        final Consumer<Double> onArrival) {
        super(Objects.requireNonNull(simulation, "simulation"));
        this.arrivals = validateArrivals(arrivals);
        this.onArrival = Objects.requireNonNull(onArrival, "onArrival");
    }

    private static List<Double> validateArrivals(final List<Double> arrivals) {
        Objects.requireNonNull(arrivals, "arrivals");
        var previous = -1.0;
        for (final var arrival : arrivals) {
            if (arrival == null || !Double.isFinite(arrival) || arrival < 0) {
                throw new IllegalArgumentException(
                    "arrival times must be non-negative and finite");
            }
            if (arrival < previous) {
                throw new IllegalArgumentException(
                    "arrival times must be in ascending order");
            }
            previous = arrival;
        }
        return List.copyOf(arrivals);
    }

    @Override
    protected void startInternal() {
        scheduleNext();
    }

    @Override
    public void processEvent(final SimEvent evt) {
        if (evt.getTag() != ARRIVAL_EVENT_TAG) {
            return;
        }
        final double arrival = arrivals.get(nextIndex++);
        onArrival.accept(arrival);
        scheduleNext();
    }

    private void scheduleNext() {
        if (nextIndex >= arrivals.size()) {
            return;
        }
        final double delay = arrivals.get(nextIndex) - getSimulation().clock();
        schedule(this, delay, ARRIVAL_EVENT_TAG, null);
    }
}
