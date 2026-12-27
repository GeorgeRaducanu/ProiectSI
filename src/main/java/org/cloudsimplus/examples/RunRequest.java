package org.cloudsimplus.examples;

import org.cloudsimplus.examples.common.ScenarioConfig;
import org.cloudsimplus.examples.common.ScenarioProfile;
import org.cloudsimplus.examples.monolith.MonolithScenario;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Parsed and validated arguments of one simulation run.
 *
 * @param config simulation configuration
 * @param outputRoot directory where results are written
 */
public record RunRequest(ScenarioConfig config, Path outputRoot) {
    private static final long DEFAULT_SEED = 42;
    private static final String DEFAULT_ARCHITECTURE =
        MonolithScenario.ARCHITECTURE;
    private static final String DEFAULT_SCENARIO = ScenarioProfile.NORMAL;
    private static final String DEFAULT_OUTPUT = "results";
    private static final Set<String> OPTIONS = Set.of(
        "replicas-per-service", "policy", "sampling", "output");

    public static final String USAGE = """
        Usage: Main [architecture] [scenario] [seed] [replicas] [duration] [options]
          architecture  monolith | microservices               (default: monolith)
          scenario      normal | peak | multifault | degraded  (default: normal)
          seed          random seed                            (default: 42)
          replicas      replicas per service/group             (default: 2)
          duration      simulated seconds                      (default: 300)
        Options:
          --replicas-per-service s=n[,s=n...]  per-service replica counts (overrides replicas)
          --policy      round-robin | least-loaded             (default: round-robin)
          --sampling    seconds between metric samples         (default: 1.0)
          --output      results root directory                 (default: results)
        """;

    /**
     * Parses command-line arguments.
     *
     * @param args command-line arguments
     * @return the parsed request
     */
    public static RunRequest parse(final String[] args) {
        final var cli = CommandLine.parse(args);
        cli.rejectUnknownOptions(OPTIONS);
        if (cli.positional().size() > 5) {
            throw new IllegalArgumentException(
                "too many positional arguments");
        }
        final var architecture = ExperimentRunner.normalizeArchitecture(
            cli.positional(0, DEFAULT_ARCHITECTURE));
        final var scenario = ScenarioProfile.forScenario(
            cli.positional(1, DEFAULT_SCENARIO)).scenario();
        final long seed = CommandLine.parseLong(
            "seed", cli.positional(2, Long.toString(DEFAULT_SEED)));
        final int replicas = CommandLine.parseInt(
            "replicas",
            cli.positional(
                3, Integer.toString(ExperimentRunner.DEFAULT_REPLICAS)));
        final double duration = CommandLine.parseDouble(
            "duration",
            cli.positional(
                4, Double.toString(ExperimentRunner.DEFAULT_DURATION)));
        final var policy = ExperimentRunner.normalizePolicy(
            cli.option("policy", ExperimentRunner.DEFAULT_POLICY));
        final double sampling = CommandLine.parseDouble(
            "sampling",
            cli.option(
                "sampling",
                Double.toString(ExperimentRunner.DEFAULT_SAMPLING_INTERVAL)));
        final var replicasPerService = parseReplicas(
            architecture, replicas, cli.option("replicas-per-service"));
        final var output = cli.option("output", DEFAULT_OUTPUT);
        if (output.isBlank()) {
            throw new IllegalArgumentException("output must not be blank");
        }
        final var config = new ScenarioConfig(
            architecture, scenario, seed, replicasPerService, policy,
            duration, sampling);
        return new RunRequest(config, Path.of(output));
    }

    /**
     * Builds the per-service replica counts, starting from the uniform replica
     * count and applying optional {@code service=count} overrides.
     *
     * @param architecture architecture whose services are configured
     * @param uniformReplicas default replicas for every service
     * @param perService comma-separated {@code service=count} overrides, or null
     * @return replicas per service
     */
    static Map<String, Integer> parseReplicas(
        final String architecture,
        final int uniformReplicas,
        final String perService) {
        final var replicas = new LinkedHashMap<>(
            ExperimentRunner.uniformReplicas(architecture, uniformReplicas));
        if (perService == null) {
            return replicas;
        }
        final var overridden = new LinkedHashSet<String>();
        for (final var token : perService.split(",", -1)) {
            final var entry = token.trim();
            if (entry.isEmpty()) {
                throw new IllegalArgumentException(
                    "replicas-per-service must be a comma-separated list of "
                        + "service=count pairs");
            }
            final var parts = entry.split("=", -1);
            if (parts.length != 2
                || parts[0].isBlank()
                || parts[1].isBlank()) {
                throw new IllegalArgumentException(
                    "invalid replicas-per-service entry '" + entry
                        + "' (expected service=count)");
            }
            final var service = parts[0].trim();
            if (!replicas.containsKey(service)) {
                throw new IllegalArgumentException(
                    "unknown service '" + service + "' for architecture "
                        + architecture + "; expected one of "
                        + replicas.keySet());
            }
            if (!overridden.add(service)) {
                throw new IllegalArgumentException(
                    "service '" + service
                        + "' was repeated in replicas-per-service");
            }
            final int count = CommandLine.parseInt(
                "replicas for " + service, parts[1].trim());
            if (count <= 0) {
                throw new IllegalArgumentException(
                    "replicas for " + service + " must be positive");
            }
            replicas.put(service, count);
        }
        return replicas;
    }
}
