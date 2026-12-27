package org.cloudsimplus.examples;

import org.cloudsimplus.examples.common.CsvMetricsCollector;
import org.cloudsimplus.examples.common.DegradationConfig;
import org.cloudsimplus.examples.common.FaultConfig;
import org.cloudsimplus.examples.common.MetricsCollector;
import org.cloudsimplus.examples.common.Scenario;
import org.cloudsimplus.examples.common.ScenarioConfig;
import org.cloudsimplus.examples.common.ScenarioProfile;
import org.cloudsimplus.examples.common.ShopConfig;
import org.cloudsimplus.examples.common.WorkloadGenerator;
import org.cloudsimplus.examples.microservices.HopOverhead;
import org.cloudsimplus.examples.microservices.MicroservicesScenario;
import org.cloudsimplus.examples.monolith.MonolithScenario;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Runs one simulation described by a configuration and writes its CSV metrics
 * and JSON metadata under
 * {@code <resultsRoot>/<architecture>/<scenario>/seed_<seed>}.
 */
public final class ExperimentRunner {
    public static final List<String> ARCHITECTURES =
        List.of(MonolithScenario.ARCHITECTURE,
            MicroservicesScenario.ARCHITECTURE);
    public static final int DEFAULT_REPLICAS = 2;
    public static final double DEFAULT_DURATION = 300.0;
    public static final double DEFAULT_SAMPLING_INTERVAL = 1.0;
    public static final String DEFAULT_POLICY = "round-robin";

    private static final List<String> POLICIES =
        List.of("round-robin", "least-loaded");
    private static final HopOverhead HOP_OVERHEAD = HopOverhead.DEFAULT;

    private ExperimentRunner() {
    }

    /**
     * Runs the simulation and writes its results.
     *
     * @param config simulation configuration
     * @param resultsRoot root directory for the results
     * @return the directory where this run's CSV files and metadata were written
     */
    public static Path run(
        final ScenarioConfig config,
        final Path resultsRoot) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(resultsRoot, "resultsRoot");
        final var architecture =
            normalizeArchitecture(config.architecture());
        final var profile = ScenarioProfile.forScenario(config.scenario());
        final var services = servicesFor(architecture);
        final var workloadGenerator = profile.workloadGenerator(config);
        final var faultConfig = profile.faultConfig(services);
        try (var metrics = new CsvMetricsCollector(resultsRoot, config)) {
            final var outputDirectory = metrics.outputDirectory();
            final var metadataFile = outputDirectory.resolve("metadata.json");
            // A failed run must not pair a stale metadata file with the
            // truncated CSV files created by the collector.
            deleteExistingMetadata(metadataFile);
            final var scenario = createScenario(
                architecture, config, workloadGenerator, metrics,
                faultConfig, profile.degradation());
            scenario.setup();
            scenario.run();
            RunMetadata.write(
                metadataFile,
                config, profile, faultConfig, ShopConfig.DEFAULT,
                HOP_OVERHEAD, services);
            return outputDirectory;
        }
    }

    private static void deleteExistingMetadata(final Path metadataFile) {
        try {
            Files.deleteIfExists(metadataFile);
        } catch (final IOException exception) {
            throw new UncheckedIOException(
                "Could not remove stale run metadata " + metadataFile,
                exception);
        }
    }

    /**
     * @param architecture architecture name, case-insensitive
     * @return the normalized architecture name
     */
    public static String normalizeArchitecture(final String architecture) {
        Objects.requireNonNull(architecture, "architecture");
        final var normalized = architecture.trim().toLowerCase(Locale.ROOT);
        if (!ARCHITECTURES.contains(normalized)) {
            throw new IllegalArgumentException(
                "architecture must be one of " + ARCHITECTURES
                    + ", got: " + architecture);
        }
        return normalized;
    }

    /**
     * @param policy allocation policy name, case-insensitive
     * @return the normalized policy name
     */
    public static String normalizePolicy(final String policy) {
        Objects.requireNonNull(policy, "policy");
        final var normalized = policy.trim().toLowerCase(Locale.ROOT);
        if (!POLICIES.contains(normalized)) {
            throw new IllegalArgumentException(
                "policy must be one of " + POLICIES + ", got: " + policy);
        }
        return normalized;
    }

    /**
     * @param architecture architecture name
     * @param replicas replicas for every service of the architecture
     * @return replicas per service
     */
    public static Map<String, Integer> uniformReplicas(
        final String architecture,
        final int replicas) {
        final var normalized = normalizeArchitecture(architecture);
        if (replicas <= 0) {
            throw new IllegalArgumentException("replicas must be positive");
        }
        final var result = new LinkedHashMap<String, Integer>();
        for (final var service : servicesFor(normalized)) {
            result.put(service, replicas);
        }
        return result;
    }

    /**
     * @param architecture architecture name
     * @return the services that run on the architecture
     */
    public static List<String> servicesFor(final String architecture) {
        return switch (normalizeArchitecture(architecture)) {
            case MonolithScenario.ARCHITECTURE ->
                List.of(MonolithScenario.SERVICE);
            case MicroservicesScenario.ARCHITECTURE ->
                ShopConfig.SERVICES;
            default -> throw new IllegalArgumentException(
                "unsupported architecture: " + architecture);
        };
    }

    private static Scenario createScenario(
        final String architecture,
        final ScenarioConfig config,
        final WorkloadGenerator workloadGenerator,
        final MetricsCollector metrics,
        final FaultConfig faultConfig,
        final DegradationConfig degradation) {
        return switch (architecture) {
            case MonolithScenario.ARCHITECTURE -> new MonolithScenario(
                config, workloadGenerator, metrics, faultConfig,
                ShopConfig.DEFAULT, degradation);
            case MicroservicesScenario.ARCHITECTURE -> new MicroservicesScenario(
                config, workloadGenerator, metrics, faultConfig,
                ShopConfig.DEFAULT, HOP_OVERHEAD, degradation);
            default -> throw new IllegalArgumentException(
                "unsupported architecture: " + architecture);
        };
    }
}
