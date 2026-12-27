package org.cloudsimplus.examples;

import org.cloudsimplus.examples.common.ScenarioConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExperimentRunnerTest {
    @TempDir
    Path tempDir;

    @Test
    void writesCsvMetricsAndMetadataForMicroservices() throws IOException {
        final var config = new ScenarioConfig(
            "microservices", "normal", 42,
            Map.of("catalog", 2, "cart", 2, "orders", 2, "payment", 2,
                "notification", 2),
            "round-robin", 20.0, 1.0);

        final var directory = ExperimentRunner.run(config, tempDir);

        assertTrue(Files.isRegularFile(directory.resolve("requests.csv")));
        assertTrue(Files.isRegularFile(directory.resolve("samples.csv")));
        assertTrue(Files.isRegularFile(directory.resolve("faults.csv")));
        assertEquals(
            20 * 5 + 1,
            Files.readAllLines(directory.resolve("samples.csv")).size());
        assertTrue(Files.readString(directory.resolve("requests.csv"))
            .contains(",microservices,"));
        final var metadata =
            Files.readString(directory.resolve("metadata.json"));
        assertTrue(metadata.contains(
            "\"architecture\": \"microservices\""));
        assertTrue(metadata.contains("\"scenario\": \"normal\""));
        assertTrue(metadata.contains("\"seed\": 42"));
        assertTrue(metadata.contains("\"duration\": 20.0"));
        assertTrue(metadata.contains("\"samplingInterval\": 1.0"));
        assertTrue(metadata.contains("\"catalog\": {"));
        assertTrue(metadata.contains("\"mttf\": 60.0"));
        assertTrue(metadata.contains("\"mttr\": 5.0"));
        assertTrue(metadata.contains("\"degradedReplicas\": 0"));
        assertTrue(metadata.contains("\"lengthFactor\": 0.05"));
        assertTrue(metadata.contains("\"notification\": 100"));
    }

    @Test
    void writesMetadataForDegradedMonolith() throws IOException {
        final var config = new ScenarioConfig(
            "monolith", "degraded", 42, Map.of("monolith", 1),
            "round-robin", 10.0, 1.0);

        final var directory = ExperimentRunner.run(config, tempDir);

        final var metadata =
            Files.readString(directory.resolve("metadata.json"));
        assertTrue(metadata.contains("\"architecture\": \"monolith\""));
        assertTrue(metadata.contains("\"scenario\": \"degraded\""));
        assertTrue(metadata.contains("\"monolith\": {"));
        assertTrue(metadata.contains("\"degradedReplicas\": 1"));
        assertTrue(metadata.contains("\"mipsFactor\": 0.5"));
    }

    @Test
    void invalidConfigurationRemovesStaleMetadata() throws IOException {
        final var valid = new ScenarioConfig(
            "microservices", "normal", 42,
            Map.of("catalog", 1, "cart", 1, "orders", 1, "payment", 1,
                "notification", 1),
            "round-robin", 5.0, 1.0);
        final var directory = ExperimentRunner.run(valid, tempDir);
        final var metadataFile = directory.resolve("metadata.json");
        assertTrue(Files.isRegularFile(metadataFile));

        final var invalid = new ScenarioConfig(
            "microservices", "normal", 42,
            Map.of("catalog", 1, "cart", 1, "orders", 1, "payment", 1),
            "round-robin", 5.0, 1.0);
        assertThrows(
            IllegalArgumentException.class,
            () -> ExperimentRunner.run(invalid, tempDir));
        assertFalse(Files.exists(metadataFile));
    }
}
