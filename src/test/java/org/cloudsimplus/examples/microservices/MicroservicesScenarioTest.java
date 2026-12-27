package org.cloudsimplus.examples.microservices;

import org.cloudsimplus.examples.common.DegradationConfig;
import org.cloudsimplus.examples.common.FaultConfig;
import org.cloudsimplus.examples.common.MetricsCollector;
import org.cloudsimplus.examples.common.ScenarioConfig;
import org.cloudsimplus.examples.common.ShopConfig;
import org.cloudsimplus.examples.common.WorkloadGenerator;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.cloudsimplus.examples.common.ShopConfig.CATALOG;
import static org.cloudsimplus.examples.common.ShopConfig.CART;
import static org.cloudsimplus.examples.common.ShopConfig.NOTIFICATION;
import static org.cloudsimplus.examples.common.ShopConfig.ORDERS;
import static org.cloudsimplus.examples.common.ShopConfig.PAYMENT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MicroservicesScenarioTest {
    private static final String ARCHITECTURE = "microservices";
    private static final long SEED = 42;
    private static final FaultConfig NO_FAULTS =
        new FaultConfig(Map.of(), Map.of());
    private static final Map<String, Integer> ONE_REPLICA = Map.of(
        CATALOG, 1, CART, 1, ORDERS, 1, PAYMENT, 1, NOTIFICATION, 1);
    private static final Map<String, Integer> TWO_REPLICAS = Map.of(
        CATALOG, 2, CART, 2, ORDERS, 2, PAYMENT, 2, NOTIFICATION, 2);

    @Test
    void chainRunsEveryCriticalStepAndRecordsOneSuccessPerRequest() {
        final var arrivals = List.of(0.0, 3.0);
        final var metrics = runScenario(
            config(ONE_REPLICA, "round-robin", 10.0, 1.0),
            arrivals, NO_FAULTS, ShopConfig.DEFAULT, HopOverhead.NONE);

        final var requests = byRequestId(metrics.requests);
        assertEquals(arrivals.size(), requests.size());
        assertEquals(
            arrivals,
            requests.stream().map(RequestMetric::arrivalTime).toList());
        assertTrue(requests.stream().allMatch(
            request -> request.id() >= 0
                && ARCHITECTURE.equals(request.architecture())
                && request.success()
                && request.finishTime() >= request.arrivalTime()));
        assertTrue(
            requests.get(0).finishTime() - requests.get(0).arrivalTime()
                >= 2.0 - 1e-6,
            () -> "Expected the critical steps to run serially: " + requests);

        assertEquals(50, metrics.samples.size());
        assertEquals(
            10,
            metrics.samples.stream()
                .map(SampleMetric::time)
                .distinct()
                .count());
        assertTrue(metrics.samples.stream().allMatch(
            sample -> ShopConfig.SERVICES.contains(sample.service())
                && sample.vmsUp() == 1
                && sample.cpuUtilization() >= 0
                && sample.cpuUtilization() <= 1));
        assertEquals(
            ShopConfig.SERVICES,
            metrics.samples.subList(0, 5).stream()
                .map(SampleMetric::service)
                .toList());
        assertTrue(metrics.samples.subList(0, 5).stream()
            .allMatch(sample -> sample.time() == 1.0));
        assertTrue(metrics.samples.stream()
            .anyMatch(sample -> sample.cpuUtilization() > 0));
    }

    @Test
    void requestWaitingBeforeVmCreationFailsWhenHostDiesBeforeAck() {
        final var catalogFaults = new FaultConfig(
            Map.of(CATALOG, 0.07), Map.of(CATALOG, 1_000.0));
        final var metrics = runScenario(
            config(ONE_REPLICA, "round-robin", 2.0, 1.0),
            List.of(0.0), catalogFaults, ShopConfig.DEFAULT,
            HopOverhead.NONE);

        assertEquals(1, metrics.requests.size());
        final var request = metrics.requests.get(0);
        assertFalse(request.success());
        assertEquals(0.0, request.arrivalTime());
        assertTrue(
            request.finishTime() < 0.1,
            () -> "Expected failure before the VM creation ack: " + request);
        final var firstFault = metrics.faults.get(0);
        assertEquals(CATALOG, firstFault.service());
        assertEquals("DOWN", firstFault.event());
        assertEquals(firstFault.time(), request.finishTime(), 1e-9);
    }

    @Test
    void requestFailsWhenNextServiceHasNoReplica() {
        final var paymentFaults = new FaultConfig(
            Map.of(PAYMENT, 0.001), Map.of(PAYMENT, 1_000_000_000.0));
        final var arrivals = List.of(1.0);
        final var metrics = runScenario(
            config(ONE_REPLICA, "round-robin", 5.0, 1.0),
            arrivals, paymentFaults, ShopConfig.DEFAULT, HopOverhead.NONE);

        assertEquals(1, metrics.requests.size());
        final var request = metrics.requests.get(0);
        assertFalse(request.success());
        assertEquals(arrivals.get(0), request.arrivalTime());
        assertTrue(
            request.finishTime() >= arrivals.get(0) + 1.1,
            () -> "Expected earlier critical steps to complete before the "
                + "payment failure: " + request);
        assertEquals(0, sampleAt(metrics.samples, 2.0, PAYMENT).vmsUp());
        assertEquals(
            0.0, sampleAt(metrics.samples, 2.0, PAYMENT).cpuUtilization());
        assertEquals(1, sampleAt(metrics.samples, 2.0, CATALOG).vmsUp());
    }

    @Test
    void hostFailureDuringAStepFailsRequestAtFailureTimeAndStopsChain() {
        final var cartFaults = new FaultConfig(
            Map.of(CART, 10.0), Map.of(CART, 2.0));
        final var shopConfig = new ShopConfig(200, 1_000, 300, 400, 100);
        final var arrivals = List.of(0.4);
        final var metrics = runScenario(
            config(ONE_REPLICA, "round-robin", 4.0, 0.5),
            arrivals, cartFaults, shopConfig, HopOverhead.NONE);

        assertEquals(1, metrics.requests.size());
        final var request = metrics.requests.get(0);
        assertFalse(request.success());
        assertEquals(arrivals.get(0), request.arrivalTime());
        final var cartDown = metrics.faults.stream()
            .filter(fault -> CART.equals(fault.service())
                && "DOWN".equals(fault.event()))
            .findFirst()
            .orElseThrow();
        assertEquals(cartDown.time(), request.finishTime(), 1e-9);
        assertTrue(metrics.samples.stream()
            .filter(sample -> CATALOG.equals(sample.service()))
            .anyMatch(sample -> sample.cpuUtilization() > 0));
        assertTrue(metrics.samples.stream()
            .filter(sample -> CART.equals(sample.service()))
            .anyMatch(sample -> sample.cpuUtilization() > 0));
        assertTrue(
            metrics.samples.stream()
                .filter(sample -> ORDERS.equals(sample.service())
                    || PAYMENT.equals(sample.service())
                    || NOTIFICATION.equals(sample.service()))
                .allMatch(sample -> sample.cpuUtilization() == 0.0),
            () -> "Expected the chain to stop at Cart: " + metrics.samples);
    }

    @Test
    void notificationFailureDoesNotAffectRequests() {
        final var notificationFaults = new FaultConfig(
            Map.of(NOTIFICATION, 0.001), Map.of(NOTIFICATION, 1_000_000_000.0));
        final var arrivals = List.of(1.0, 4.0);
        final var metrics = runScenario(
            config(ONE_REPLICA, "round-robin", 8.0, 1.0),
            arrivals, notificationFaults, ShopConfig.DEFAULT,
            HopOverhead.NONE);

        assertEquals(arrivals.size(), metrics.requests.size());
        assertTrue(
            metrics.requests.stream().allMatch(RequestMetric::success),
            () -> "Expected notification outages not to fail requests: "
                + metrics.requests);
        assertTrue(metrics.samples.stream()
            .filter(sample -> NOTIFICATION.equals(sample.service()))
            .allMatch(sample -> sample.vmsUp() == 0
                && sample.cpuUtilization() == 0.0));
        assertTrue(metrics.samples.stream()
            .filter(sample -> !NOTIFICATION.equals(sample.service()))
            .allMatch(sample -> sample.vmsUp() == 1));
        assertTrue(metrics.faults.stream().anyMatch(
            fault -> NOTIFICATION.equals(fault.service())));
    }

    @Test
    void notificationRunsAsynchronouslyOnItsOwnGroupAfterSuccess() {
        final var shopConfig = new ShopConfig(200, 100, 300, 400, 5_000);
        final var metrics = runScenario(
            config(ONE_REPLICA, "round-robin", 4.0, 0.5),
            List.of(0.0), NO_FAULTS, shopConfig, HopOverhead.NONE);

        assertEquals(1, metrics.requests.size());
        assertTrue(metrics.requests.get(0).success());
        assertEquals(
            0.0, sampleAt(metrics.samples, 1.0, NOTIFICATION).cpuUtilization());
        assertTrue(
            sampleAt(metrics.samples, 3.5, NOTIFICATION).cpuUtilization() > 0,
            () -> "Expected notification to use its own group after success: "
                + metrics.samples);
    }

    @Test
    void samplesArePerServiceAndConsistentWithFaults() {
        final var faults = new FaultConfig(
            Map.of(CATALOG, 10.0, CART, 10.0, ORDERS, 10.0,
                PAYMENT, 10.0, NOTIFICATION, 10.0),
            Map.of(CATALOG, 2.0, CART, 2.0, ORDERS, 2.0,
                PAYMENT, 2.0, NOTIFICATION, 2.0));
        final var arrivals = everyTwoSeconds(30.0);
        final var metrics = runScenario(
            config(TWO_REPLICAS, "round-robin", 30.0, 0.5),
            arrivals, faults, ShopConfig.DEFAULT, HopOverhead.NONE);

        assertEquals(300, metrics.samples.size());
        assertEquals(
            60,
            metrics.samples.stream()
                .map(SampleMetric::time)
                .distinct()
                .count());
        assertEquals(
            300,
            metrics.samples.stream()
                .map(sample -> sample.time() + "|" + sample.service())
                .distinct()
                .count());
        for (final var sample : metrics.samples) {
            final var expectedUp =
                2 - downsAt(metrics.faults, sample.service(), sample.time());
            assertEquals(
                expectedUp,
                sample.vmsUp(),
                () -> "Unexpected vmsUp: " + sample);
            assertTrue(
                sample.cpuUtilization() >= 0 && sample.cpuUtilization() <= 1,
                () -> "Utilization out of range: " + sample);
            if (expectedUp == 0) {
                assertEquals(0.0, sample.cpuUtilization());
            }
        }
        for (final var service : ShopConfig.SERVICES) {
            assertTrue(
                metrics.faults.stream()
                    .anyMatch(fault -> service.equals(fault.service())),
                () -> "Expected faults for " + service);
        }
        final var requests = byRequestId(metrics.requests);
        assertEquals(arrivals.size(), requests.size());
        assertEquals(
            arrivals,
            requests.stream().map(RequestMetric::arrivalTime).toList());
        assertTrue(requests.stream()
            .allMatch(request -> request.finishTime() >= request.arrivalTime()));
        assertTrue(requests.stream().anyMatch(RequestMetric::success));
        assertTrue(requests.stream().anyMatch(request -> !request.success()));
    }

    @Test
    void lengthOverheadIncreasesWorkOfCriticalSteps() {
        final var shopConfig = new ShopConfig(2_000, 1_000, 3_000, 4_000, 1_000);
        final var base = runScenario(
            config(ONE_REPLICA, "round-robin", 5.0, 1.0),
            List.of(0.0), NO_FAULTS, shopConfig, HopOverhead.NONE);
        final var withOverhead = runScenario(
            config(ONE_REPLICA, "round-robin", 5.0, 1.0),
            List.of(0.0), NO_FAULTS, shopConfig, HopOverhead.DEFAULT);

        assertTrue(base.requests.get(0).success());
        assertTrue(withOverhead.requests.get(0).success());
        assertTrue(
            withOverhead.requests.get(0).finishTime()
                > base.requests.get(0).finishTime(),
            () -> "Expected overhead to add CPU work: base="
                + base.requests + " overhead=" + withOverhead.requests);
    }

    @Test
    void fixedHopDelayAddsLatencyBetweenCriticalSteps() {
        final var base = runScenario(
            config(ONE_REPLICA, "round-robin", 15.0, 1.0),
            List.of(0.0), NO_FAULTS, ShopConfig.DEFAULT, HopOverhead.NONE);
        final var delayed = runScenario(
            config(ONE_REPLICA, "round-robin", 15.0, 1.0),
            List.of(0.0), NO_FAULTS, ShopConfig.DEFAULT,
            new HopOverhead(0.0, 3.0));

        assertTrue(base.requests.get(0).success());
        assertTrue(delayed.requests.get(0).success());
        assertTrue(
            delayed.requests.get(0).finishTime()
                - base.requests.get(0).finishTime() >= 8.0,
            () -> "Expected three 3s hops between critical steps: base="
                + base.requests + " delayed=" + delayed.requests);
    }

    @Test
    void runsWithPerServiceAllocationPolicyOverride() {
        final var config = new ScenarioConfig(
            ARCHITECTURE, "normal", SEED, ONE_REPLICA, "round-robin",
            5.0, 1.0, Map.of(CART, "least-loaded"));
        final var metrics = runScenario(
            config, List.of(0.0), NO_FAULTS, ShopConfig.DEFAULT,
            HopOverhead.NONE);

        assertEquals(1, metrics.requests.size());
        assertTrue(metrics.requests.get(0).success());
    }

    @Test
    void rejectsInvalidConfiguration() {
        final var metrics = new RecordingMetricsCollector();
        final WorkloadGenerator noArrivals = ignored -> List.of();

        assertThrows(
            IllegalArgumentException.class,
            () -> new MicroservicesScenario(
                new ScenarioConfig(
                    ARCHITECTURE, "normal", SEED, Map.of(CATALOG, 1),
                    "round-robin", 10.0, 1.0),
                noArrivals, metrics, NO_FAULTS, ShopConfig.DEFAULT,
                HopOverhead.NONE));

        final var withUnknown = new HashMap<String, Integer>(ONE_REPLICA);
        withUnknown.put("billing", 1);
        assertThrows(
            IllegalArgumentException.class,
            () -> new MicroservicesScenario(
                new ScenarioConfig(
                    ARCHITECTURE, "normal", SEED, withUnknown,
                    "round-robin", 10.0, 1.0),
                noArrivals, metrics, NO_FAULTS, ShopConfig.DEFAULT,
                HopOverhead.NONE));

        assertThrows(
            IllegalArgumentException.class,
            () -> new MicroservicesScenario(
                new ScenarioConfig(
                    ARCHITECTURE, "normal", SEED, ONE_REPLICA,
                    "round-robin", 10.0, 1.0, Map.of(CART, "random")),
                noArrivals, metrics, NO_FAULTS, ShopConfig.DEFAULT,
                HopOverhead.NONE));

        assertThrows(
            IllegalArgumentException.class,
            () -> new MicroservicesScenario(
                new ScenarioConfig(
                    "monolith", "normal", SEED, ONE_REPLICA,
                    "round-robin", 10.0, 1.0),
                noArrivals, metrics, NO_FAULTS, ShopConfig.DEFAULT,
                HopOverhead.NONE));
    }

    @Test
    void degradedReplicasSlowTheCriticalChain() {
        final var arrivals = List.of(0.0);
        final var config = config(ONE_REPLICA, "round-robin", 10.0, 1.0);
        final var healthy = runScenario(
            config, arrivals, NO_FAULTS, ShopConfig.DEFAULT, HopOverhead.NONE);
        final var degraded = runScenario(
            config, arrivals, NO_FAULTS, ShopConfig.DEFAULT, HopOverhead.NONE,
            DegradationConfig.DEFAULT);

        final var healthyRequest = healthy.requests.get(0);
        final var degradedRequest = degraded.requests.get(0);
        assertTrue(healthyRequest.success());
        assertTrue(degradedRequest.success());
        final var healthyDuration =
            healthyRequest.finishTime() - healthyRequest.arrivalTime();
        final var degradedDuration =
            degradedRequest.finishTime() - degradedRequest.arrivalTime();
        assertTrue(
            degradedDuration > healthyDuration * 1.5,
            () -> "Expected degraded replicas to slow the chain: healthy="
                + healthyDuration + " degraded=" + degradedDuration);
    }

    @Test
    void leastLoadedPrefersHealthyReplicasOnTiesInDegradedScenario() {
        final var arrivals = List.of(0.0);
        final var config = config(TWO_REPLICAS, "least-loaded", 10.0, 1.0);
        final var metrics = runScenario(
            config, arrivals, NO_FAULTS, ShopConfig.DEFAULT,
            HopOverhead.NONE, DegradationConfig.DEFAULT);

        final var request = metrics.requests.get(0);
        assertTrue(request.success());
        final var duration =
            request.finishTime() - request.arrivalTime();
        assertTrue(
            duration < 3.0,
            () -> "Expected healthy replicas to be chosen on ties: "
                + duration);
    }

    private static ScenarioConfig config(
        final Map<String, Integer> replicas,
        final String policy,
        final double duration,
        final double samplingInterval) {
        return new ScenarioConfig(
            ARCHITECTURE, "normal", SEED, replicas, policy,
            duration, samplingInterval);
    }

    private static RecordingMetricsCollector runScenario(
        final ScenarioConfig config,
        final List<Double> arrivals,
        final FaultConfig faults,
        final ShopConfig shopConfig,
        final HopOverhead overhead) {
        return runScenario(
            config, arrivals, faults, shopConfig, overhead,
            DegradationConfig.NONE);
    }

    private static RecordingMetricsCollector runScenario(
        final ScenarioConfig config,
        final List<Double> arrivals,
        final FaultConfig faults,
        final ShopConfig shopConfig,
        final HopOverhead overhead,
        final DegradationConfig degradation) {
        final var metrics = new RecordingMetricsCollector();
        final var scenario = new MicroservicesScenario(
            config, ignored -> arrivals, metrics, faults, shopConfig,
            overhead, degradation);
        scenario.setup();
        scenario.run();
        return metrics;
    }

    private static List<RequestMetric> byRequestId(
        final List<RequestMetric> requests) {
        return requests.stream()
            .sorted(Comparator.comparingLong(RequestMetric::id))
            .toList();
    }

    private static SampleMetric sampleAt(
        final List<SampleMetric> samples,
        final double time,
        final String service) {
        return samples.stream()
            .filter(sample -> sample.time() == time
                && sample.service().equals(service))
            .findFirst()
            .orElseThrow(() -> new AssertionError(
                "No sample for " + service + " at " + time));
    }

    private static int downsAt(
        final List<FaultMetric> faults,
        final String service,
        final double time) {
        final var hostUp = new HashMap<String, Boolean>();
        for (final var fault : faults) {
            if (fault.service().equals(service) && fault.time() < time) {
                hostUp.put(fault.entityId(), "UP".equals(fault.event()));
            }
        }
        return (int) hostUp.values().stream()
            .filter(up -> !up)
            .count();
    }

    private static List<Double> everyTwoSeconds(final double duration) {
        final var arrivals = new ArrayList<Double>();
        for (var time = 0.0; time < duration; time += 2.0) {
            arrivals.add(time);
        }
        return arrivals;
    }

    private record RequestMetric(
        long id,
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
