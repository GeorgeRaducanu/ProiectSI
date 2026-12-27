package org.cloudsimplus.examples;

import org.cloudsimplus.examples.common.ScenarioConfig;
import org.cloudsimplus.examples.common.ScenarioProfile;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Runs a batch of experiments: every requested architecture and scenario for
 * a list of seeds, writing results under the output root.
 */
public final class RunExperiments {
    private static final Set<String> OPTIONS = Set.of(
        "architectures", "scenarios", "seeds", "duration", "replicas",
        "replicas-per-service", "policy", "sampling", "output");
    private static final Pattern SEED_RANGE = Pattern.compile("(\\d+)-(\\d+)");
    private static final String DEFAULT_SEEDS = "1-10";

    public static final String USAGE = """
        Usage: RunExperiments [options]
          --architectures a[,a...]              (default: monolith,microservices)
          --scenarios s[,s...]                  (default: normal,peak,multifault,degraded)
          --seeds a-b | s[,s...]                (default: 1-10)
          --duration seconds                    (default: 300)
          --replicas n                          (default: 2)
          --replicas-per-service s=n[,s=n...]   requires a single architecture
          --policy round-robin | least-loaded   (default: round-robin)
          --sampling seconds                    (default: 1.0)
          --output directory                    (default: results)
        """;

    private RunExperiments() {
    }

    public static void main(final String[] args) {
        if (isHelp(args)) {
            System.out.println(USAGE);
            return;
        }
        try {
            run(args);
        } catch (final IllegalArgumentException exception) {
            System.err.println("error: " + exception.getMessage());
            System.err.println(USAGE);
            System.exit(1);
        }
    }

    private static void run(final String[] args) {
        final var cli = CommandLine.parse(args);
        cli.rejectUnknownOptions(OPTIONS);
        if (!cli.positional().isEmpty()) {
            throw new IllegalArgumentException(
                "RunExperiments takes no positional arguments");
        }
        final var architectures = parseArchitectures(
            cli.option("architectures"));
        final var scenarios = parseScenarios(cli.option("scenarios"));
        final var seeds = parseSeeds(cli.option("seeds"));
        final double duration = CommandLine.parseDouble(
            "duration",
            cli.option(
                "duration", Double.toString(ExperimentRunner.DEFAULT_DURATION)));
        if (!Double.isFinite(duration) || duration <= 0) {
            throw new IllegalArgumentException(
                "duration must be positive and finite");
        }
        final int replicas = CommandLine.parseInt(
            "replicas",
            cli.option(
                "replicas",
                Integer.toString(ExperimentRunner.DEFAULT_REPLICAS)));
        if (replicas <= 0) {
            throw new IllegalArgumentException("replicas must be positive");
        }
        final double sampling = CommandLine.parseDouble(
            "sampling",
            cli.option(
                "sampling",
                Double.toString(ExperimentRunner.DEFAULT_SAMPLING_INTERVAL)));
        if (!Double.isFinite(sampling) || sampling <= 0) {
            throw new IllegalArgumentException(
                "sampling must be positive and finite");
        }
        final var policy = ExperimentRunner.normalizePolicy(
            cli.option("policy", ExperimentRunner.DEFAULT_POLICY));
        final var perService = cli.option("replicas-per-service");
        if (perService != null && architectures.size() > 1) {
            throw new IllegalArgumentException(
                "replicas-per-service requires a single architecture");
        }
        final var output = cli.option("output", "results");
        if (output.isBlank()) {
            throw new IllegalArgumentException("output must not be blank");
        }
        final var outputRoot = Path.of(output).toAbsolutePath().normalize();

        final int total = architectures.size() * scenarios.size()
            * seeds.size();
        final long startNanos = System.nanoTime();
        var completed = 0;
        for (final var architecture : architectures) {
            final var replicasPerService = perService == null
                ? ExperimentRunner.uniformReplicas(architecture, replicas)
                : RunRequest.parseReplicas(
                    architecture, replicas, perService);
            for (final var scenario : scenarios) {
                for (final long seed : seeds) {
                    final var config = new ScenarioConfig(
                        architecture, scenario, seed, replicasPerService,
                        policy, duration, sampling);
                    final var directory =
                        ExperimentRunner.run(config, outputRoot);
                    completed++;
                    System.out.printf(
                        "[%3d/%d] %-13s %-10s seed %-4d -> %s%n",
                        completed, total, architecture, scenario, seed,
                        outputRoot.relativize(directory));
                }
            }
        }
        final double elapsedSeconds =
            (System.nanoTime() - startNanos) / 1_000_000_000.0;
        System.out.printf(
            "Completed %d run(s) in %.1f s -> %s%n",
            completed, elapsedSeconds, outputRoot);
    }

    private static List<String> parseArchitectures(final String option) {
        if (option == null) {
            return ExperimentRunner.ARCHITECTURES;
        }
        final var architectures = new ArrayList<String>();
        for (final var value : parseCsv(option, "architectures")) {
            final var architecture =
                ExperimentRunner.normalizeArchitecture(value);
            if (!architectures.contains(architecture)) {
                architectures.add(architecture);
            }
        }
        return architectures;
    }

    private static List<String> parseScenarios(final String option) {
        if (option == null) {
            return ScenarioProfile.SCENARIOS;
        }
        final var scenarios = new ArrayList<String>();
        for (final var value : parseCsv(option, "scenarios")) {
            final var scenario =
                ScenarioProfile.forScenario(value).scenario();
            if (!scenarios.contains(scenario)) {
                scenarios.add(scenario);
            }
        }
        return scenarios;
    }

    private static List<Long> parseSeeds(final String option) {
        final var spec = option == null ? DEFAULT_SEEDS : option.trim();
        if (spec.isEmpty()) {
            throw new IllegalArgumentException("seeds must not be blank");
        }
        final var seeds = new ArrayList<Long>();
        final var range = SEED_RANGE.matcher(spec);
        if (range.matches()) {
            final long first =
                CommandLine.parseLong("seeds", range.group(1));
            final long last =
                CommandLine.parseLong("seeds", range.group(2));
            if (first > last) {
                throw new IllegalArgumentException(
                    "seed range start must not exceed its end: " + spec);
            }
            if (last == Long.MAX_VALUE) {
                throw new IllegalArgumentException(
                    "seed range end must be less than " + Long.MAX_VALUE);
            }
            for (long seed = first; seed <= last; seed++) {
                seeds.add(seed);
            }
        } else {
            for (final var token : parseCsv(spec, "seeds")) {
                final long seed = CommandLine.parseLong("seeds", token);
                if (!seeds.contains(seed)) {
                    seeds.add(seed);
                }
            }
        }
        if (seeds.isEmpty()) {
            throw new IllegalArgumentException("seeds must not be empty");
        }
        return seeds;
    }

    private static List<String> parseCsv(
        final String value,
        final String field) {
        final var items = new ArrayList<String>();
        for (final var token : value.split(",", -1)) {
            final var item = token.trim();
            if (item.isEmpty()) {
                throw new IllegalArgumentException(
                    field + " must be a comma-separated list of non-empty "
                        + "values");
            }
            items.add(item);
        }
        return items;
    }

    private static boolean isHelp(final String[] args) {
        for (final var argument : args) {
            if ("--help".equals(argument) || "-h".equals(argument)) {
                return true;
            }
        }
        return false;
    }
}
