package org.cloudsimplus.examples.common;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Parameters that define one experiment scenario for every architecture:
 * workload, host failures and optional capacity degradation.
 *
 * <p>The scenario name selects the profile, so both architectures run with
 * identical workload and fault parameters:</p>
 * <ul>
 *   <li>{@code normal}: Poisson arrivals at 0.1 requests/s, hosts fail with
 *       MTTF 60 s and recover with MTTR 5 s.</li>
 *   <li>{@code peak}: same faults, arrival rate x3 during 30%-60% of the
 *       simulated duration.</li>
 *   <li>{@code multifault}: arrivals at 0.1 requests/s and much shorter MTTF
 *       (20 s) with longer MTTR (10 s), so failures overlap across hosts.</li>
 *   <li>{@code degraded}: normal workload and faults, with the first replica
 *       of every group running at 50% CPU MIPS.</li>
 * </ul>
 *
 * @param scenario canonical scenario name
 * @param arrivalRate base Poisson arrival rate, in requests per simulated second
 * @param peakStartFraction start of the peak window as a fraction of duration
 * @param peakEndFraction end of the peak window as a fraction of duration
 * @param peakMultiplier arrival-rate multiplier inside the peak window
 * @param mttfSeconds mean time to failure of each host, in simulated seconds
 * @param mttrSeconds mean time to repair of each host, in simulated seconds
 * @param degradation CPU capacity degradation applied to the replica groups
 */
public record ScenarioProfile(
    String scenario,
    double arrivalRate,
    double peakStartFraction,
    double peakEndFraction,
    double peakMultiplier,
    double mttfSeconds,
    double mttrSeconds,
    DegradationConfig degradation) {

    public static final String NORMAL = "normal";
    public static final String PEAK = "peak";
    public static final String MULTIFAULT = "multifault";
    public static final String DEGRADED = "degraded";

    /** All supported scenarios, in reporting order. */
    public static final List<String> SCENARIOS =
        List.of(NORMAL, PEAK, MULTIFAULT, DEGRADED);

    private static final double BASELINE_ARRIVAL_RATE = 0.1;
    private static final double BASELINE_MTTF = 60.0;
    private static final double BASELINE_MTTR = 5.0;
    private static final double PEAK_START_FRACTION = 0.3;
    private static final double PEAK_END_FRACTION = 0.6;
    private static final double PEAK_MULTIPLIER = 3.0;
    private static final double MULTIFAULT_MTTF = 20.0;
    private static final double MULTIFAULT_MTTR = 10.0;

    public ScenarioProfile {
        if (scenario == null || scenario.isBlank()) {
            throw new IllegalArgumentException("scenario must not be blank");
        }
        requireFinitePositive(arrivalRate, "arrivalRate");
        if (!Double.isFinite(peakStartFraction) || peakStartFraction < 0) {
            throw new IllegalArgumentException(
                "peakStartFraction must be non-negative and finite");
        }
        if (!Double.isFinite(peakEndFraction)
            || peakEndFraction < peakStartFraction
            || peakEndFraction > 1) {
            throw new IllegalArgumentException(
                "peakEndFraction must be in [peakStartFraction, 1]");
        }
        requireFinitePositive(peakMultiplier, "peakMultiplier");
        requireFinitePositive(mttfSeconds, "mttfSeconds");
        requireFinitePositive(mttrSeconds, "mttrSeconds");
        Objects.requireNonNull(degradation, "degradation");
    }

    /**
     * @param scenario scenario name, case-insensitive
     * @return the profile of the scenario
     */
    public static ScenarioProfile forScenario(final String scenario) {
        Objects.requireNonNull(scenario, "scenario");
        return switch (scenario.toLowerCase(Locale.ROOT)) {
            case NORMAL -> new ScenarioProfile(
                NORMAL, BASELINE_ARRIVAL_RATE,
                0.0, 0.0, 1.0,
                BASELINE_MTTF, BASELINE_MTTR, DegradationConfig.NONE);
            case PEAK -> new ScenarioProfile(
                PEAK, BASELINE_ARRIVAL_RATE,
                PEAK_START_FRACTION, PEAK_END_FRACTION, PEAK_MULTIPLIER,
                BASELINE_MTTF, BASELINE_MTTR, DegradationConfig.NONE);
            case MULTIFAULT -> new ScenarioProfile(
                MULTIFAULT, BASELINE_ARRIVAL_RATE,
                0.0, 0.0, 1.0,
                MULTIFAULT_MTTF, MULTIFAULT_MTTR, DegradationConfig.NONE);
            case DEGRADED -> new ScenarioProfile(
                DEGRADED, BASELINE_ARRIVAL_RATE,
                0.0, 0.0, 1.0,
                BASELINE_MTTF, BASELINE_MTTR, DegradationConfig.DEFAULT);
            default -> throw new IllegalArgumentException(
                "scenario must be one of " + SCENARIOS + ", got: "
                    + scenario);
        };
    }

    /**
     * @param config run configuration providing the simulated duration
     * @return a workload generator configured for this scenario
     */
    public WorkloadGenerator workloadGenerator(final ScenarioConfig config) {
        Objects.requireNonNull(config, "config");
        return new PoissonWorkloadGenerator(
            arrivalRate,
            config.duration() * peakStartFraction,
            config.duration() * peakEndFraction,
            peakMultiplier);
    }

    /**
     * @param services service names that host faults are configured for
     * @return a fault configuration with this scenario's MTTF and MTTR for
     * every given service
     */
    public FaultConfig faultConfig(final List<String> services) {
        Objects.requireNonNull(services, "services");
        final var mttfByService = new HashMap<String, Double>();
        final var mttrByService = new HashMap<String, Double>();
        for (final var service : services) {
            mttfByService.put(service, mttfSeconds);
            mttrByService.put(service, mttrSeconds);
        }
        return new FaultConfig(mttfByService, mttrByService);
    }

    private static void requireFinitePositive(
        final double value,
        final String field) {
        if (!Double.isFinite(value) || value <= 0) {
            throw new IllegalArgumentException(
                field + " must be positive and finite");
        }
    }
}
