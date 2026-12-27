package org.cloudsimplus.examples;

import org.cloudsimplus.examples.common.FaultConfig;
import org.cloudsimplus.examples.common.ScenarioConfig;
import org.cloudsimplus.examples.common.ScenarioProfile;
import org.cloudsimplus.examples.common.ShopConfig;
import org.cloudsimplus.examples.microservices.HopOverhead;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Writes the configuration of a run as deterministic JSON next to its CSV
 * metrics, so the analysis scripts can compute theoretical values without
 * duplicating the experiment parameters.
 */
public final class RunMetadata {
    private RunMetadata() {
    }

    /**
     * Writes the metadata file for a run.
     *
     * @param file destination file
     * @param config run configuration
     * @param profile scenario profile
     * @param faultConfig fault parameters of the run
     * @param shopConfig shop cloudlet lengths
     * @param hopOverhead communication overhead configured for microservices
     * @param services services of the run's architecture
     */
    public static void write(
        final Path file,
        final ScenarioConfig config,
        final ScenarioProfile profile,
        final FaultConfig faultConfig,
        final ShopConfig shopConfig,
        final HopOverhead hopOverhead,
        final List<String> services) {
        Objects.requireNonNull(file, "file");
        final var json = toJson(
            config, profile, faultConfig, shopConfig, hopOverhead, services);
        try {
            Files.writeString(
                file, json + System.lineSeparator(), StandardCharsets.UTF_8);
        } catch (final IOException exception) {
            throw new UncheckedIOException(
                "Could not write run metadata to " + file, exception);
        }
    }

    static String toJson(
        final ScenarioConfig config,
        final ScenarioProfile profile,
        final FaultConfig faultConfig,
        final ShopConfig shopConfig,
        final HopOverhead hopOverhead,
        final List<String> services) {
        final var root = new LinkedHashMap<String, Object>();
        root.put("architecture", config.architecture());
        root.put("scenario", config.scenario());
        root.put("seed", config.seed());
        root.put("duration", config.duration());
        root.put("samplingInterval", config.samplingInterval());

        final var replicas = new LinkedHashMap<String, Object>();
        final var policies = new LinkedHashMap<String, Object>();
        final var faults = new LinkedHashMap<String, Object>();
        for (final var service : services) {
            replicas.put(service, Objects.requireNonNull(
                config.replicasPerService().get(service),
                "missing replicas for " + service));
            policies.put(service, config.allocationPolicyFor(service));
            final var serviceFaults = new LinkedHashMap<String, Object>();
            serviceFaults.put("mttf", Objects.requireNonNull(
                faultConfig.mttfByService().get(service),
                "missing MTTF for " + service));
            serviceFaults.put("mttr", Objects.requireNonNull(
                faultConfig.mttrByService().get(service),
                "missing MTTR for " + service));
            faults.put(service, serviceFaults);
        }
        root.put("replicasPerService", replicas);
        root.put("allocationPolicies", policies);
        root.put("faults", faults);

        final var degradation = new LinkedHashMap<String, Object>();
        degradation.put(
            "degradedReplicas", profile.degradation().degradedReplicas());
        degradation.put("mipsFactor", profile.degradation().mipsFactor());
        root.put("degradation", degradation);

        final var hop = new LinkedHashMap<String, Object>();
        hop.put("lengthFactor", hopOverhead.lengthFactor());
        hop.put("delaySeconds", hopOverhead.delaySeconds());
        root.put("hopOverhead", hop);

        final var shop = new LinkedHashMap<String, Object>();
        for (final var service : ShopConfig.SERVICES) {
            shop.put(service, shopConfig.lengthOf(service));
        }
        root.put("shop", shop);

        return render(root, 0);
    }

    private static String render(final Object value, final int depth) {
        if (value instanceof String text) {
            return quote(text);
        }
        if (value instanceof Boolean || value instanceof Integer
            || value instanceof Long) {
            return value.toString();
        }
        if (value instanceof Double number) {
            if (!Double.isFinite(number)) {
                throw new IllegalArgumentException(
                    "metadata numbers must be finite");
            }
            return number.toString();
        }
        if (value instanceof Map<?, ?> map) {
            return renderMap(map, depth);
        }
        if (value instanceof List<?> list) {
            return renderList(list, depth);
        }
        throw new IllegalArgumentException(
            "unsupported metadata value: " + value);
    }

    private static String renderMap(final Map<?, ?> map, final int depth) {
        if (map.isEmpty()) {
            return "{}";
        }
        final var out = new StringBuilder("{\n");
        var first = true;
        for (final var entry : map.entrySet()) {
            if (!first) {
                out.append(",\n");
            }
            first = false;
            out.append("  ".repeat(depth + 1))
                .append(quote((String) entry.getKey()))
                .append(": ")
                .append(render(entry.getValue(), depth + 1));
        }
        return out.append('\n')
            .append("  ".repeat(depth))
            .append('}')
            .toString();
    }

    private static String renderList(final List<?> list, final int depth) {
        if (list.isEmpty()) {
            return "[]";
        }
        final var out = new StringBuilder("[\n");
        for (var index = 0; index < list.size(); index++) {
            if (index > 0) {
                out.append(",\n");
            }
            out.append("  ".repeat(depth + 1))
                .append(render(list.get(index), depth + 1));
        }
        return out.append('\n')
            .append("  ".repeat(depth))
            .append(']')
            .toString();
    }

    private static String quote(final String text) {
        final var out = new StringBuilder("\"");
        for (var index = 0; index < text.length(); index++) {
            final char character = text.charAt(index);
            switch (character) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> out.append(character);
            }
        }
        return out.append('"').toString();
    }
}
