package org.cloudsimplus.examples.monolith;

import org.cloudsimplus.examples.common.DegradationConfig;
import org.cloudsimplus.examples.common.FaultConfig;
import org.cloudsimplus.examples.common.MetricsCollector;
import org.cloudsimplus.examples.common.ScenarioConfig;
import org.cloudsimplus.examples.common.ShopConfig;
import org.cloudsimplus.examples.common.WorkloadGenerator;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MonolithScenarioTest {
    private static final FaultConfig NO_FAULTS =
        new FaultConfig(Map.of(), Map.of());
    private static final FaultConfig FAULTS =
        new FaultConfig(Map.of("monolith", 10.0), Map.of("monolith", 2.0));

    @Test
    void recordsOneRequestMetricForEachFinishedCloudlet() {
        final var arrivals = List.of(0.0, 2.0, 4.0);
        final var config = new ScenarioConfig(
            "monolith", "normal", 42, Map.of("monolith", 1), "round-robin",
            10, 1.0);
        final var metrics = new RecordingMetricsCollector();
        final WorkloadGenerator workloadGenerator = ignored -> arrivals;
        final var scenario = new MonolithScenario(
            config, workloadGenerator, metrics, NO_FAULTS, ShopConfig.DEFAULT);

        scenario.setup();
        scenario.run();

        assertEquals(arrivals.size(), metrics.requests.size());
        assertEquals(
            arrivals,
            metrics.requests.stream().map(RequestMetric::arrivalTime).toList());
        assertEquals(
            metrics.requests.size(),
            metrics.requests.stream().map(RequestMetric::requestId).distinct().count());
        assertTrue(metrics.faults.isEmpty());
        assertTrue(metrics.requests.stream().allMatch(
            request -> request.requestId() >= 0
                && "monolith".equals(request.architecture())
                && request.success()
                && request.finishTime() >= request.arrivalTime()),
            () -> "Unexpected request metrics: " + metrics.requests);
    }

    @Test
    void recordsHostFaultsAndFailsRequestsTheyAffect() {
        final var duration = 30.0;
        final var arrivals = everyTwoSeconds(duration);
        final var config = new ScenarioConfig(
            "monolith", "normal", 42, Map.of("monolith", 1), "round-robin",
            duration, 1.0);
        final var metrics = new RecordingMetricsCollector();
        final var scenario = new MonolithScenario(
            config, ignored -> arrivals, metrics, FAULTS, ShopConfig.DEFAULT);

        scenario.setup();
        scenario.run();

        final var faultsByEntity = faultsByEntity(metrics);
        assertEquals(1, faultsByEntity.size());
        assertAlternatingFaults(faultsByEntity, duration);

        assertAllRequestsRecorded(arrivals, metrics);
        assertTrue(
            metrics.requests.stream().anyMatch(request -> !request.success()),
            () -> "Expected failed requests during host faults: "
                + metrics.requests);
        assertTrue(
            metrics.requests.stream().anyMatch(RequestMetric::success),
            () -> "Expected successful requests between faults: "
                + metrics.requests);
    }

    @Test
    void notificationRunsAfterSuccessfulRequestAndConsumesCapacity() {
        final var arrivals = List.of(0.0, 3.0, 3.5);
        final var duration = 30.0;
        final var config = new ScenarioConfig(
            "monolith", "normal", 42, Map.of("monolith", 1), "round-robin",
            duration, 1.0);
        final var shopConfig = new ShopConfig(200, 100, 300, 400, 10_000);
        final var metrics = new RecordingMetricsCollector();
        final var scenario = new MonolithScenario(
            config, ignored -> arrivals, metrics, NO_FAULTS, shopConfig);

        scenario.setup();
        scenario.run();

        assertAllRequestsRecorded(arrivals, metrics);
        assertTrue(metrics.requests.stream().allMatch(RequestMetric::success));
        final var lastRequest = metrics.requests.get(metrics.requests.size() - 1);
        assertTrue(
            lastRequest.finishTime() > 6.0,
            () -> "Expected the long notification to slow later requests: "
                + metrics.requests);
    }

    @Test
    void twoReplicasFaultIndependentlyAndKeepServing() {
        final var duration = 30.0;
        final var arrivals = everyTwoSeconds(duration);
        final var config = new ScenarioConfig(
            "monolith", "normal", 42, Map.of("monolith", 2), "least-loaded",
            duration, 1.0);
        final var metrics = new RecordingMetricsCollector();
        final var scenario = new MonolithScenario(
            config, ignored -> arrivals, metrics, FAULTS, ShopConfig.DEFAULT);

        scenario.setup();
        scenario.run();

        final var faultsByEntity = faultsByEntity(metrics);
        assertEquals(2, faultsByEntity.size());
        assertAlternatingFaults(faultsByEntity, duration);

        assertAllRequestsRecorded(arrivals, metrics);
        assertTrue(
            metrics.requests.stream().anyMatch(RequestMetric::success),
            () -> "Expected successful requests: " + metrics.requests);
    }

    @Test
    void recordsPeriodicSamplesWithReplicaStateAndUtilization() {
        final var duration = 10.0;
        final var arrivals = everyTwoSeconds(duration);
        final var config = new ScenarioConfig(
            "monolith", "normal", 42, Map.of("monolith", 1), "round-robin",
            duration, 1.0);
        final var metrics = new RecordingMetricsCollector();
        final var scenario = new MonolithScenario(
            config, ignored -> arrivals, metrics, NO_FAULTS, ShopConfig.DEFAULT);

        scenario.setup();
        scenario.run();

        final var expectedTimes = new ArrayList<Double>();
        for (var time = 1.0; time <= duration; time += 1.0) {
            expectedTimes.add(time);
        }
        assertEquals(
            expectedTimes,
            metrics.samples.stream().map(SampleMetric::time).toList());
        assertTrue(metrics.samples.stream().allMatch(
            sample -> "monolith".equals(sample.service())
                && sample.vmsUp() == 1
                && sample.cpuUtilization() >= 0
                && sample.cpuUtilization() <= 1));
        assertTrue(
            metrics.samples.stream().anyMatch(
                sample -> sample.cpuUtilization() > 0),
            () -> "Expected nonzero utilization while requests run: "
                + metrics.samples);
    }

    @Test
    void samplesTrackReplicaOutagesConsistentlyWithFaults() {
        final var duration = 30.0;
        final var arrivals = everyTwoSeconds(duration);
        final var config = new ScenarioConfig(
            "monolith", "normal", 42, Map.of("monolith", 1), "round-robin",
            duration, 0.5);
        final var metrics = new RecordingMetricsCollector();
        final var scenario = new MonolithScenario(
            config, ignored -> arrivals, metrics, FAULTS, ShopConfig.DEFAULT);

        scenario.setup();
        scenario.run();

        assertEquals(60, metrics.samples.size());
        for (final var sample : metrics.samples) {
            assertEquals("monolith", sample.service());
            final var expectedUp =
                hostUpAt(metrics.faults, sample.time()) ? 1 : 0;
            assertEquals(
                expectedUp,
                sample.vmsUp(),
                () -> "Unexpected vmsUp at time " + sample.time());
            assertTrue(
                sample.cpuUtilization() >= 0 && sample.cpuUtilization() <= 1,
                () -> "Utilization out of range: " + sample);
            if (expectedUp == 0) {
                assertEquals(0.0, sample.cpuUtilization());
            }
        }
        assertTrue(
            metrics.samples.stream().anyMatch(sample -> sample.vmsUp() == 0),
            () -> "Expected samples during host downtime: " + metrics.samples);
        assertTrue(
            metrics.samples.stream().anyMatch(sample -> sample.vmsUp() == 1),
            () -> "Expected samples while the host is up: " + metrics.samples);
        assertTrue(
            metrics.samples.stream().anyMatch(
                sample -> sample.cpuUtilization() > 0),
            () -> "Expected nonzero utilization: " + metrics.samples);
    }

    @Test
    void requestSubmittedBeforeVmCreationFailsWhenHostDiesBeforeAck() {
        final var faults = new FaultConfig(
            Map.of("monolith", 5.0), Map.of("monolith", 1.0));
        final var arrivals = List.of(0.0, 5.5);
        final var duration = 8.0;
        final var config = new ScenarioConfig(
            "monolith", "normal", 42, Map.of("monolith", 1), "round-robin",
            duration, 1.0);
        final var metrics = new RecordingMetricsCollector();
        final var scenario = new MonolithScenario(
            config, ignored -> arrivals, metrics, faults, ShopConfig.DEFAULT);

        scenario.setup();
        scenario.run();

        assertAllRequestsRecorded(arrivals, metrics);
        final var first = metrics.requests.get(0);
        assertFalse(first.success());
        assertTrue(
            first.finishTime() < 0.1,
            () -> "Expected the waiting request to fail at the early host "
                + "failure, before the VM creation ack: " + first);
        assertTrue(
            metrics.requests.get(1).success(),
            () -> "Expected a request after recovery to succeed: "
                + metrics.requests);
    }

    @Test
    void degradedReplicaRunsSlowerThanHealthyOne() {
        final var arrivals = List.of(0.0);
        final var config = new ScenarioConfig(
            "monolith", "normal", 42, Map.of("monolith", 1), "round-robin",
            10.0, 1.0);
        final var healthyMetrics = new RecordingMetricsCollector();
        final var healthy = new MonolithScenario(
            config, ignored -> arrivals, healthyMetrics, NO_FAULTS,
            ShopConfig.DEFAULT);
        healthy.setup();
        healthy.run();

        final var degradedMetrics = new RecordingMetricsCollector();
        final var degraded = new MonolithScenario(
            config, ignored -> arrivals, degradedMetrics, NO_FAULTS,
            ShopConfig.DEFAULT, DegradationConfig.DEFAULT);
        degraded.setup();
        degraded.run();

        final var healthyRequest = healthyMetrics.requests.get(0);
        final var degradedRequest = degradedMetrics.requests.get(0);
        assertTrue(degradedRequest.success());
        final var healthyDuration =
            healthyRequest.finishTime() - healthyRequest.arrivalTime();
        final var degradedDuration =
            degradedRequest.finishTime() - degradedRequest.arrivalTime();
        assertTrue(
            degradedDuration > healthyDuration * 1.5,
            () -> "Expected the degraded replica to be slower: healthy="
                + healthyDuration + " degraded=" + degradedDuration);
    }

    @Test
    void leastLoadedPrefersHealthyReplicaOnTies() {
        final var arrivals = List.of(0.0);
        final var config = new ScenarioConfig(
            "monolith", "normal", 42, Map.of("monolith", 2), "least-loaded",
            10.0, 1.0);
        final var metrics = new RecordingMetricsCollector();
        final var scenario = new MonolithScenario(
            config, ignored -> arrivals, metrics, NO_FAULTS,
            ShopConfig.DEFAULT, DegradationConfig.DEFAULT);
        scenario.setup();
        scenario.run();

        final var request = metrics.requests.get(0);
        assertTrue(request.success());
        final var duration =
            request.finishTime() - request.arrivalTime();
        assertTrue(
            duration < 3.0,
            () -> "Expected the healthy replica to be chosen on ties: "
                + duration);
    }

    private static boolean hostUpAt(
        final List<FaultMetric> faults,
        final double time) {
        var up = true;
        for (final var fault : faults) {
            if (fault.time() < time) {
                up = "UP".equals(fault.event());
            }
        }
        return up;
    }

    private static List<Double> everyTwoSeconds(final double duration) {
        final var arrivals = new ArrayList<Double>();
        for (var time = 0.0; time < duration; time += 2.0) {
            arrivals.add(time);
        }
        return arrivals;
    }

    private static Map<String, List<FaultMetric>> faultsByEntity(
        final RecordingMetricsCollector metrics) {
        assertFalse(metrics.faults.isEmpty());
        return metrics.faults.stream()
            .collect(Collectors.groupingBy(
                FaultMetric::entityId,
                LinkedHashMap::new,
                Collectors.toList()));
    }

    private static void assertAlternatingFaults(
        final Map<String, List<FaultMetric>> faultsByEntity,
        final double duration) {
        for (final var entityFaults : faultsByEntity.values()) {
            for (var index = 0; index < entityFaults.size(); index++) {
                final var fault = entityFaults.get(index);
                assertEquals(index % 2 == 0 ? "DOWN" : "UP", fault.event());
                assertEquals("monolith", fault.service());
                assertTrue(fault.time() >= 0 && fault.time() <= duration);
                if (index > 0) {
                    assertTrue(
                        fault.time() > entityFaults.get(index - 1).time(),
                        () -> "Fault times must increase: " + entityFaults);
                }
            }
        }
    }

    private static void assertAllRequestsRecorded(
        final List<Double> arrivals,
        final RecordingMetricsCollector metrics) {
        assertEquals(arrivals.size(), metrics.requests.size());
        assertEquals(
            arrivals,
            metrics.requests.stream().map(RequestMetric::arrivalTime).toList());
        assertEquals(
            metrics.requests.size(),
            metrics.requests.stream().map(RequestMetric::requestId).distinct().count());
        assertTrue(metrics.requests.stream().allMatch(
            request -> "monolith".equals(request.architecture())
                && request.finishTime() >= request.arrivalTime()),
            () -> "Unexpected request metrics: " + metrics.requests);
    }

    private record RequestMetric(
        long requestId,
        String architecture,
        double arrivalTime,
        double finishTime,
        boolean success) {
    }

    private record FaultMetric(
        double time,
        String entityId,
        String service,
        String event) {
    }

    private record SampleMetric(
        double time,
        String service,
        int vmsUp,
        double cpuUtilization) {
    }

    private static final class RecordingMetricsCollector
        implements MetricsCollector {
        private final List<RequestMetric> requests = new ArrayList<>();
        private final List<FaultMetric> faults = new ArrayList<>();
        private final List<SampleMetric> samples = new ArrayList<>();

        @Override
        public void recordRequest(
            final long requestId,
            final String architecture,
            final double arrivalTime,
            final double finishTime,
            final boolean success) {
            requests.add(new RequestMetric(
                requestId, architecture, arrivalTime, finishTime, success));
        }

        @Override
        public void recordSample(
            final double time,
            final String service,
            final int vmsUp,
            final double cpuUtilization) {
            samples.add(new SampleMetric(
                time, service, vmsUp, cpuUtilization));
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
