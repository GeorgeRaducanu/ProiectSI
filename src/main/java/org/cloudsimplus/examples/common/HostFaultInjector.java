package org.cloudsimplus.examples.common;

import org.cloudsimplus.core.CloudSimEntity;
import org.cloudsimplus.core.CloudSimPlus;
import org.cloudsimplus.core.events.SimEvent;
import org.cloudsimplus.hosts.Host;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.function.Consumer;

/**
 * Injects independent up/down failures into a set of hosts.
 *
 * <p>Each target alternates between working and failed states. An exponential
 * time to failure with the configured MTTF starts a downtime, and an
 * exponential time to repair with the configured MTTR ends it. All times are
 * in simulated seconds, and the schedule is deterministic for a given seed.
 * Targets whose service has no entry in the {@link FaultConfig} never fail.</p>
 *
 * <p>The injector toggles the {@link Host} state and records every transition
 * in {@link MetricsCollector#recordFault}. Callers are notified through the
 * callbacks so they can adapt architecture-specific resources, such as VMs
 * and requests running on the failed host.</p>
 */
public final class HostFaultInjector extends CloudSimEntity {
    private static final int FAULT_EVENT_TAG = 301;

    private static final String DOWN = "DOWN";
    private static final String UP = "UP";

    /**
     * A host that can fail, along with the service whose MTTF/MTTR apply.
     *
     * @param host host subject to failure
     * @param service service name used to look up the fault parameters
     */
    public record Target(Host host, String service) {
        public Target {
            Objects.requireNonNull(host, "host");
            if (service == null || service.isBlank()) {
                throw new IllegalArgumentException("service must not be blank");
            }
        }
    }

    private enum EventType {
        DOWN,
        UP
    }

    private record ScheduledFault(int targetIndex, EventType type) {
    }

    private static final class TargetState {
        private final Target target;
        private final double mttf;
        private final double mttr;
        private final Random random;

        private TargetState(
            final Target target,
            final double mttf,
            final double mttr,
            final Random random) {
            this.target = target;
            this.mttf = mttf;
            this.mttr = mttr;
            this.random = random;
        }
    }

    private final List<TargetState> states;
    private final double duration;
    private final MetricsCollector metricsCollector;
    private final Consumer<Target> onDown;
    private final Consumer<Target> onUp;

    /**
     * Creates and registers the injector in the simulation.
     *
     * @param simulation simulation the injector belongs to
     * @param targets hosts that may fail
     * @param faultConfig MTTF/MTTR values per service, in simulated seconds
     * @param seed random seed that makes the fault schedule reproducible
     * @param duration simulated time horizon, in seconds
     * @param metricsCollector sink for fault records
     * @param onDown callback invoked after a host is taken down
     * @param onUp callback invoked after a host is recovered
     */
    public HostFaultInjector(
        final CloudSimPlus simulation,
        final List<Target> targets,
        final FaultConfig faultConfig,
        final long seed,
        final double duration,
        final MetricsCollector metricsCollector,
        final Consumer<Target> onDown,
        final Consumer<Target> onUp) {
        super(Objects.requireNonNull(simulation, "simulation"));
        Objects.requireNonNull(targets, "targets");
        Objects.requireNonNull(faultConfig, "faultConfig");
        this.metricsCollector = Objects.requireNonNull(
            metricsCollector, "metricsCollector");
        this.onDown = Objects.requireNonNull(onDown, "onDown");
        this.onUp = Objects.requireNonNull(onUp, "onUp");
        if (!Double.isFinite(duration) || duration <= 0) {
            throw new IllegalArgumentException(
                "duration must be positive and finite");
        }
        this.duration = duration;

        final var seedGenerator = new Random(seed);
        final var targetStates = new ArrayList<TargetState>(targets.size());
        for (final var target : targets) {
            Objects.requireNonNull(target, "target");
            final long targetSeed = seedGenerator.nextLong();
            final var mttf = faultConfig.mttfByService().get(target.service());
            final var mttr = faultConfig.mttrByService().get(target.service());
            if (mttf != null && mttr != null) {
                targetStates.add(new TargetState(
                    target, mttf, mttr, new Random(targetSeed)));
            }
        }
        this.states = List.copyOf(targetStates);
    }

    @Override
    protected void startInternal() {
        for (var index = 0; index < states.size(); index++) {
            scheduleNextFailure(index, states.get(index));
        }
    }

    @Override
    public void processEvent(final SimEvent evt) {
        if (evt.getTag() != FAULT_EVENT_TAG) {
            return;
        }
        final var fault = (ScheduledFault) evt.getData();
        final var state = states.get(fault.targetIndex());
        if (fault.type() == EventType.DOWN) {
            handleDown(fault.targetIndex(), state);
        } else {
            handleUp(fault.targetIndex(), state);
        }
    }

    private void handleDown(final int index, final TargetState state) {
        final var host = state.target.host();
        host.setActive(false);
        host.setFailed(true);
        record(state, DOWN);
        onDown.accept(state.target);

        final double delay = sampleExponential(state.random, state.mttr);
        if (getSimulation().clock() + delay <= duration) {
            schedule(
                this,
                delay,
                FAULT_EVENT_TAG,
                new ScheduledFault(index, EventType.UP));
        }
    }

    private void handleUp(final int index, final TargetState state) {
        final var host = state.target.host();
        host.setFailed(false);
        host.setActive(true);
        record(state, UP);
        onUp.accept(state.target);
        scheduleNextFailure(index, state);
    }

    private void scheduleNextFailure(final int index, final TargetState state) {
        final double delay = sampleExponential(state.random, state.mttf);
        if (getSimulation().clock() + delay <= duration) {
            schedule(
                this,
                delay,
                FAULT_EVENT_TAG,
                new ScheduledFault(index, EventType.DOWN));
        }
    }

    private void record(final TargetState state, final String event) {
        final var host = state.target.host();
        metricsCollector.recordFault(
            getSimulation().clock(),
            Long.toString(host.getId()),
            state.target.service(),
            event);
    }

    private static double sampleExponential(
        final Random random,
        final double mean) {
        var sample = random.nextDouble();
        if (sample <= 0) {
            sample = Math.nextUp(0.0);
        }
        return -Math.log1p(-sample) * mean;
    }
}
