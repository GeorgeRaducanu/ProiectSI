package org.cloudsimplus.examples.common;

import org.cloudsimplus.core.CloudSimEntity;
import org.cloudsimplus.core.CloudSimPlus;
import org.cloudsimplus.core.events.SimEvent;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Emits one simulation event per sample time, at a fixed interval, up to a
 * configured duration.
 *
 * <p>Samples occur at exact multiples of the interval, starting with the
 * interval itself, even when no other event happens at that time. Reading the
 * sampled state is delegated to the callback, so all architectures share the
 * same sample grid for a given configuration.</p>
 */
public final class PeriodicSampler extends CloudSimEntity {
    private static final int SAMPLE_EVENT_TAG = 302;

    private final double interval;
    private final double duration;
    private final Consumer<Double> onSample;
    private int nextSampleIndex = 1;

    /**
     * Creates and registers the sampler in the simulation.
     *
     * @param simulation simulation the sampler belongs to
     * @param interval time between samples, in simulated seconds
     * @param duration simulation time horizon, in seconds
     * @param onSample callback invoked at each sample time with that time
     */
    public PeriodicSampler(
        final CloudSimPlus simulation,
        final double interval,
        final double duration,
        final Consumer<Double> onSample) {
        super(Objects.requireNonNull(simulation, "simulation"));
        if (!Double.isFinite(interval) || interval <= 0) {
            throw new IllegalArgumentException(
                "interval must be positive and finite");
        }
        if (!Double.isFinite(duration) || duration <= 0) {
            throw new IllegalArgumentException(
                "duration must be positive and finite");
        }
        this.interval = interval;
        this.duration = duration;
        this.onSample = Objects.requireNonNull(onSample, "onSample");
    }

    @Override
    protected void startInternal() {
        nextSampleIndex = 1;
        scheduleNext();
    }

    @Override
    public void processEvent(final SimEvent evt) {
        if (evt.getTag() != SAMPLE_EVENT_TAG) {
            return;
        }
        onSample.accept(nextSampleIndex * interval);
        nextSampleIndex++;
        scheduleNext();
    }

    private void scheduleNext() {
        final double sampleTime = nextSampleIndex * interval;
        if (sampleTime <= duration) {
            schedule(
                this,
                sampleTime - getSimulation().clock(),
                SAMPLE_EVENT_TAG,
                null);
        }
    }
}
