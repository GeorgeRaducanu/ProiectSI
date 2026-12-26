package org.cloudsimplus.examples.common;

import org.cloudsimplus.core.CloudSimEntity;
import org.cloudsimplus.core.CloudSimPlus;
import org.cloudsimplus.core.events.SimEvent;

import java.util.Objects;

/**
 * Runs callbacks after a delay, through the simulation event queue.
 *
 * <p>Each call schedules one event; the callback runs at the scheduled
 * simulation time and can safely submit cloudlets or schedule more
 * callbacks.</p>
 */
public final class DeferredActions extends CloudSimEntity {
    private static final int ACTION_EVENT_TAG = 303;

    /**
     * Creates and registers the dispatcher in the simulation.
     *
     * @param simulation simulation the dispatcher belongs to
     */
    public DeferredActions(final CloudSimPlus simulation) {
        super(Objects.requireNonNull(simulation, "simulation"));
    }

    /**
     * Schedules an action to run after the given delay.
     *
     * @param delay simulated seconds from the current time, non-negative and
     * finite
     * @param action callback invoked when the delay elapses
     */
    public void scheduleAfter(final double delay, final Runnable action) {
        if (!Double.isFinite(delay) || delay < 0) {
            throw new IllegalArgumentException(
                "delay must be non-negative and finite");
        }
        Objects.requireNonNull(action, "action");
        schedule(this, delay, ACTION_EVENT_TAG, action);
    }

    @Override
    protected void startInternal() {
    }

    @Override
    public void processEvent(final SimEvent evt) {
        if (evt.getTag() == ACTION_EVENT_TAG
            && evt.getData() instanceof Runnable action) {
            action.run();
        }
    }
}
