package org.cloudsimplus.examples.monolith;

import org.cloudsimplus.examples.common.MetricsCollector;
import org.cloudsimplus.examples.common.ScenarioConfig;
import org.cloudsimplus.examples.common.WorkloadGenerator;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MonolithScenarioTest {
    @Test
    void recordsOneRequestMetricForEachFinishedCloudlet() {
        final var arrivals = List.of(0.0, 2.0, 4.0);
        final var config = new ScenarioConfig(
            "monolith", "normal", 42, Map.of("monolith", 1), "round-robin", 10);
        final var metrics = new RecordingMetricsCollector();
        final WorkloadGenerator workloadGenerator = ignored -> arrivals;
        final var scenario = new MonolithScenario(
            config, workloadGenerator, metrics);

        scenario.setup();
        scenario.run();

        assertEquals(arrivals.size(), metrics.requests.size());
        assertEquals(
            arrivals,
            metrics.requests.stream().map(RequestMetric::arrivalTime).toList());
        assertEquals(
            metrics.requests.size(),
            metrics.requests.stream().map(RequestMetric::requestId).distinct().count());
        assertTrue(metrics.requests.stream().allMatch(
            request -> request.requestId() >= 0
                && "monolith".equals(request.architecture())
                && request.success()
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

    private static final class RecordingMetricsCollector
        implements MetricsCollector {
        private final List<RequestMetric> requests = new ArrayList<>();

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
        }

        @Override
        public void recordFault(
            final double time,
            final String entityId,
            final String service,
            final String event) {
        }
    }
}
