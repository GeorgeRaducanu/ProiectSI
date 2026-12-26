package org.cloudsimplus.examples;

import org.cloudsimplus.examples.common.CsvMetricsCollector;
import org.cloudsimplus.examples.common.FaultConfig;
import org.cloudsimplus.examples.common.PoissonWorkloadGenerator;
import org.cloudsimplus.examples.common.ScenarioConfig;
import org.cloudsimplus.examples.common.ShopConfig;
import org.cloudsimplus.examples.common.WorkloadGenerator;
import org.cloudsimplus.examples.microservices.HopOverhead;
import org.cloudsimplus.examples.microservices.MicroservicesScenario;
import org.cloudsimplus.examples.monolith.MonolithScenario;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Runs one simulation and writes its metrics under
 * {@code results/<architecture>/<scenario>/seed_<seed>}.
 *
 * <p>Usage: {@code Main [architecture] [scenario] [seed] [replicas] [duration]}
 * with defaults {@code monolith normal 42 2 100}.</p>
 */
public final class Main {
    private static final String USAGE =
        "Usage: Main [architecture] [scenario] [seed] [replicas] [duration]\n"
            + "  architecture: monolith | microservices (default: monolith)\n"
            + "  scenario: normal | peak (default: normal)\n"
            + "  seed: long (default: 42)\n"
            + "  replicas: replicas per service/group (default: 2)\n"
            + "  duration: simulated seconds (default: 100)";

    private static final String DEFAULT_ARCHITECTURE = "monolith";
    private static final String DEFAULT_SCENARIO = "normal";
    private static final long DEFAULT_SEED = 42;
    private static final int DEFAULT_REPLICAS = 2;
    private static final double DEFAULT_DURATION = 100.0;

    private static final double ARRIVAL_RATE = 0.1;
    private static final double PEAK_MULTIPLIER = 3.0;
    private static final double PEAK_START_FRACTION = 0.3;
    private static final double PEAK_END_FRACTION = 0.6;
    private static final double FAULT_MTTF = 60.0;
    private static final double FAULT_MTTR = 5.0;
    private static final String ALLOCATION_POLICY = "round-robin";
    private static final double SAMPLING_INTERVAL = 1.0;

    private static final String MONOLITH = "monolith";
    private static final String MICROSERVICES = "microservices";
    private static final Set<String> SUPPORTED_ARCHITECTURES =
        Set.of(MONOLITH, MICROSERVICES);
    private static final Set<String> SUPPORTED_SCENARIOS =
        Set.of("normal", "peak");

    private Main() {
    }

    public static void main(final String[] args) {
        if (args.length == 1
            && ("--help".equals(args[0]) || "-h".equals(args[0]))) {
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
        if (args.length > 5) {
            throw new IllegalArgumentException("too many arguments");
        }
        final var architecture =
            argOrDefault(args, 0, DEFAULT_ARCHITECTURE).toLowerCase(Locale.ROOT);
        final var scenario =
            argOrDefault(args, 1, DEFAULT_SCENARIO).toLowerCase(Locale.ROOT);
        final long seed = Long.parseLong(
            argOrDefault(args, 2, Long.toString(DEFAULT_SEED)));
        final int replicas = Integer.parseInt(
            argOrDefault(args, 3, Integer.toString(DEFAULT_REPLICAS)));
        final double duration = Double.parseDouble(
            argOrDefault(args, 4, Double.toString(DEFAULT_DURATION)));
        if (!SUPPORTED_ARCHITECTURES.contains(architecture)) {
            throw new IllegalArgumentException(
                "architecture must be one of " + SUPPORTED_ARCHITECTURES);
        }
        if (!SUPPORTED_SCENARIOS.contains(scenario)) {
            throw new IllegalArgumentException(
                "scenario must be one of " + SUPPORTED_SCENARIOS);
        }

        final var config = new ScenarioConfig(
            architecture,
            scenario,
            seed,
            replicasPerService(architecture, replicas),
            ALLOCATION_POLICY,
            duration,
            SAMPLING_INTERVAL);
        final WorkloadGenerator workloadGenerator = workloadGenerator(config);

        try (var metrics =
            new CsvMetricsCollector(Path.of("results"), config)) {
            final var simulation = switch (architecture) {
                case MONOLITH -> new MonolithScenario(
                    config, workloadGenerator, metrics,
                    faultConfig(List.of(MONOLITH)), ShopConfig.DEFAULT);
                default -> new MicroservicesScenario(
                    config, workloadGenerator, metrics,
                    faultConfig(ShopConfig.SERVICES), ShopConfig.DEFAULT,
                    HopOverhead.DEFAULT);
            };
            simulation.setup();
            simulation.run();
        }
    }

    private static Map<String, Integer> replicasPerService(
        final String architecture,
        final int replicas) {
        if (MONOLITH.equals(architecture)) {
            return Map.of(MONOLITH, replicas);
        }
        final var replicasPerService = new HashMap<String, Integer>();
        for (final var service : ShopConfig.SERVICES) {
            replicasPerService.put(service, replicas);
        }
        return replicasPerService;
    }

    private static FaultConfig faultConfig(final List<String> services) {
        final var mttf = new HashMap<String, Double>();
        final var mttr = new HashMap<String, Double>();
        for (final var service : services) {
            mttf.put(service, FAULT_MTTF);
            mttr.put(service, FAULT_MTTR);
        }
        return new FaultConfig(mttf, mttr);
    }

    private static WorkloadGenerator workloadGenerator(
        final ScenarioConfig config) {
        if ("peak".equals(config.scenario())) {
            return new PoissonWorkloadGenerator(
                ARRIVAL_RATE,
                config.duration() * PEAK_START_FRACTION,
                config.duration() * PEAK_END_FRACTION,
                PEAK_MULTIPLIER);
        }
        return new PoissonWorkloadGenerator(ARRIVAL_RATE);
    }

    private static String argOrDefault(
        final String[] args,
        final int index,
        final String defaultValue) {
        return index < args.length ? args[index] : defaultValue;
    }
}
