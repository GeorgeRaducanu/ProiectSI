package org.cloudsimplus.examples;

import org.cloudsimplus.examples.common.CsvMetricsCollector;
import org.cloudsimplus.examples.common.FaultConfig;
import org.cloudsimplus.examples.common.PoissonWorkloadGenerator;
import org.cloudsimplus.examples.common.ScenarioConfig;
import org.cloudsimplus.examples.common.ShopConfig;
import org.cloudsimplus.examples.common.WorkloadGenerator;
import org.cloudsimplus.examples.monolith.MonolithScenario;

import java.nio.file.Path;
import java.util.Map;

/**
 * Runs the first minimal monolithic simulation slice.
 */
public final class Main {
    private Main() {
    }

    public static void main(final String[] args) {
        final var config = new ScenarioConfig(
            "monolith",
            "normal",
            42,
            Map.of("monolith", 2),
            "round-robin",
            100,
            1.0);
        final var faultConfig = new FaultConfig(
            Map.of("monolith", 60.0),
            Map.of("monolith", 5.0));
        final WorkloadGenerator workloadGenerator =
            new PoissonWorkloadGenerator(0.1);

        try (var metrics = new CsvMetricsCollector(Path.of("results"), config)) {
            final var scenario = new MonolithScenario(
                config, workloadGenerator, metrics, faultConfig,
                ShopConfig.DEFAULT);
            scenario.setup();
            scenario.run();
        }
    }
}
