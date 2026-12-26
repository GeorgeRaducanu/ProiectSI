package org.cloudsimplus.examples.common;

import org.cloudsimplus.core.CloudSimPlus;
import org.cloudsimplus.datacenters.DatacenterSimple;
import org.cloudsimplus.hosts.Host;
import org.cloudsimplus.hosts.HostSimple;
import org.cloudsimplus.resources.CoreCapacity;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class HostFaultInjectorTest {
    private static final long SEED = 42;
    private static final double DURATION = 25.0;
    private static final FaultConfig FAULTS = new FaultConfig(
        Map.of("alpha", 10.0, "beta", 4.0),
        Map.of("alpha", 2.0, "beta", 1.0));

    @Test
    void faultStreamDependsOnlyOnSeedServiceAndReplicaIndex() {
        final var base = runInjector(SEED, List.of(
            new TargetSpec(10, "alpha"),
            new TargetSpec(20, "beta")));
        final var other = runInjector(SEED, List.of(
            new TargetSpec(30, "beta"),
            new TargetSpec(10, "alpha"),
            new TargetSpec(11, "alpha")));

        assertFalse(faultsOf(base, "10").isEmpty());
        assertFalse(faultsOf(base, "20").isEmpty());
        assertEquals(faultsOf(base, "10"), faultsOf(other, "10"));
        assertEquals(timeline(base, "20"), timeline(other, "30"));
        assertNotEquals(timeline(base, "10"), timeline(base, "20"));
    }

    @Test
    void addingReplicasKeepsEarlierReplicaStreamUnchanged() {
        final var oneReplica = runInjector(SEED, List.of(
            new TargetSpec(10, "alpha")));
        final var twoReplicas = runInjector(SEED, List.of(
            new TargetSpec(10, "alpha"),
            new TargetSpec(11, "alpha")));

        assertFalse(faultsOf(oneReplica, "10").isEmpty());
        assertEquals(
            faultsOf(oneReplica, "10"),
            faultsOf(twoReplicas, "10"));
    }

    @Test
    void sameInputsProduceSameFaultSchedule() {
        final var specs = List.of(
            new TargetSpec(10, "alpha"),
            new TargetSpec(11, "alpha"),
            new TargetSpec(20, "beta"));

        assertEquals(runInjector(SEED, specs), runInjector(SEED, specs));
    }

    private static List<FaultMetric> runInjector(
        final long seed,
        final List<TargetSpec> specs) {
        final var simulation = new CloudSimPlus();
        final var metrics = new FaultRecorder();
        final var hosts = new ArrayList<Host>();
        final var targets = new ArrayList<HostFaultInjector.Target>();
        for (final var spec : specs) {
            final var host = HostSimple.of(
                4_096, 10_000, 10_000, new CoreCapacity(2, 1_000));
            host.setId(spec.id());
            hosts.add(host);
            targets.add(new HostFaultInjector.Target(host, spec.service()));
        }
        DatacenterSimple.of(simulation, hosts);
        new HostFaultInjector(
            simulation,
            targets,
            FAULTS,
            seed,
            DURATION,
            metrics,
            target -> { },
            target -> { });
        simulation.start();
        return metrics.faults;
    }

    private static List<FaultMetric> faultsOf(
        final List<FaultMetric> faults,
        final String entityId) {
        return faults.stream()
            .filter(fault -> fault.entityId().equals(entityId))
            .toList();
    }

    private static List<TimelinePoint> timeline(
        final List<FaultMetric> faults,
        final String entityId) {
        return faultsOf(faults, entityId).stream()
            .map(fault -> new TimelinePoint(fault.time(), fault.event()))
            .toList();
    }

    private record TargetSpec(long id, String service) {
    }

    private record TimelinePoint(double time, String event) {
    }

    private record FaultMetric(
        double time,
        String entityId,
        String service,
        String event) {
    }

    private static final class FaultRecorder implements MetricsCollector {
        private final List<FaultMetric> faults = new ArrayList<>();

        @Override
        public void recordRequest(
            final long requestId,
            final String architecture,
            final double arrivalTime,
            final double finishTime,
            final boolean success) {
        }

        @Override
        public void recordSample(
            final double time,
            final String service,
            final int vmsUp,
            final double cpuUtilization) {
        }

        @Override
        public void recordFault(
            final double time,
            final String entityId,
            final String service,
            final String event) {
            faults.add(new FaultMetric(time, entityId, service, event));
        }
    }
}
