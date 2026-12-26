package org.cloudsimplus.examples.common;

import java.util.Map;
import java.util.Objects;

/**
 * Configuration shared by every simulation architecture.
 */
public record ScenarioConfig(
    String architecture,
    String scenario,
    long seed,
    Map<String, Integer> replicasPerService,
    String allocationPolicy,
    double duration,
    double samplingInterval,
    Map<String, String> allocationPolicyByService) {

    public ScenarioConfig(
        final String architecture,
        final String scenario,
        final long seed,
        final Map<String, Integer> replicasPerService,
        final String allocationPolicy,
        final double duration,
        final double samplingInterval) {
        this(architecture, scenario, seed, replicasPerService, allocationPolicy,
            duration, samplingInterval, Map.of());
    }

    public ScenarioConfig {
        architecture = requireText(architecture, "architecture");
        scenario = requireText(scenario, "scenario");
        Objects.requireNonNull(replicasPerService, "replicasPerService")
            .forEach((service, replicas) -> {
                if (service == null || service.isBlank()) {
                    throw new IllegalArgumentException(
                        "replicasPerService contains a blank service");
                }
                if (replicas == null || replicas <= 0) {
                    throw new IllegalArgumentException(
                        "replicasPerService values must be positive");
                }
            });
        replicasPerService = Map.copyOf(replicasPerService);
        allocationPolicy = requireText(allocationPolicy, "allocationPolicy");
        if (!Double.isFinite(duration) || duration <= 0) {
            throw new IllegalArgumentException(
                "duration must be positive and finite");
        }
        if (!Double.isFinite(samplingInterval) || samplingInterval <= 0) {
            throw new IllegalArgumentException(
                "samplingInterval must be positive and finite");
        }
        Objects.requireNonNull(
            allocationPolicyByService, "allocationPolicyByService")
            .forEach((service, policy) -> {
                if (service == null || service.isBlank()) {
                    throw new IllegalArgumentException(
                        "allocationPolicyByService contains a blank service");
                }
                if (policy == null || policy.isBlank()) {
                    throw new IllegalArgumentException(
                        "allocationPolicyByService values must not be blank");
                }
            });
        allocationPolicyByService = Map.copyOf(allocationPolicyByService);
    }

    /**
     * Returns the allocation policy of a service: its per-service override
     * when configured, the default {@link #allocationPolicy()} otherwise.
     *
     * @param service service name
     * @return the allocation policy that applies to the service
     */
    public String allocationPolicyFor(final String service) {
        Objects.requireNonNull(service, "service");
        return allocationPolicyByService.getOrDefault(
            service, allocationPolicy);
    }

    private static String requireText(final String value, final String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }
}
