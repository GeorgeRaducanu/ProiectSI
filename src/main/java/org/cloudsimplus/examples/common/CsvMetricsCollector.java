package org.cloudsimplus.examples.common;

import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Objects;

/**
 * Writes the common simulation metrics to the three CSV files required by the
 * project brief.
 *
 * <p>Rows are buffered and flushed when {@link #close()} is called. Existing
 * files for the same configuration path are truncated when the collector is
 * created.</p>
 */
public final class CsvMetricsCollector implements MetricsCollector, Closeable {
    private static final String REQUESTS_HEADER =
        "requestId,arch,arrivalTime,finishTime,success";
    private static final String SAMPLES_HEADER =
        "time,service,vmsUp,cpuUtil";
    private static final String FAULTS_HEADER =
        "time,entityId,service,event";

    private final BufferedWriter requestsWriter;
    private final BufferedWriter samplesWriter;
    private final BufferedWriter faultsWriter;
    private final String configuredArchitecture;
    private final Path outputDirectory;
    private boolean closed;
    private boolean resourcesClosed;

    /**
     * Creates a collector under
     * {@code results/<architecture>/<scenario>/seed_<seed>}.
     *
     * @param resultsRoot root directory for simulation results
     * @param config experiment configuration
     */
    public CsvMetricsCollector(
        final Path resultsRoot,
        final ScenarioConfig config) {
        Objects.requireNonNull(resultsRoot, "resultsRoot");
        Objects.requireNonNull(config, "config");

        final var root = resultsRoot.toAbsolutePath().normalize();
        requirePathSegment(config.architecture(), "architecture");
        requirePathSegment(config.scenario(), "scenario");
        final var outputDirectory = root
            .resolve(config.architecture())
            .resolve(config.scenario())
            .resolve("seed_" + config.seed());
        if (!outputDirectory.startsWith(root)) {
            throw new IllegalArgumentException("metrics output escapes resultsRoot");
        }
        BufferedWriter requests = null;
        BufferedWriter samples = null;
        BufferedWriter faults = null;
        try {
            Files.createDirectories(outputDirectory);
            final var realRoot = root.toRealPath();
            final var realOutput = outputDirectory.toRealPath();
            if (!realOutput.startsWith(realRoot)) {
                throw new IllegalArgumentException(
                    "metrics output escapes resultsRoot");
            }
            validateOutputFile(realRoot, outputDirectory.resolve("requests.csv"));
            validateOutputFile(realRoot, outputDirectory.resolve("samples.csv"));
            validateOutputFile(realRoot, outputDirectory.resolve("faults.csv"));
            requests = open(outputDirectory.resolve("requests.csv"));
            samples = open(outputDirectory.resolve("samples.csv"));
            faults = open(outputDirectory.resolve("faults.csv"));
            writeHeader(requests, REQUESTS_HEADER);
            writeHeader(samples, SAMPLES_HEADER);
            writeHeader(faults, FAULTS_HEADER);
            requestsWriter = requests;
            samplesWriter = samples;
            faultsWriter = faults;
            configuredArchitecture = config.architecture();
            this.outputDirectory = realOutput;
        } catch (final IOException exception) {
            closeIfInitialized(faults, exception);
            closeIfInitialized(samples, exception);
            closeIfInitialized(requests, exception);
            throw new IllegalStateException(
                "Could not initialize metrics output in " + outputDirectory,
                exception);
        }
    }

    /**
     * @return the directory where this collector writes its CSV files
     */
    public Path outputDirectory() {
        return outputDirectory;
    }

    @Override
    public void recordRequest(
        final long requestId,
        final String architecture,
        final double arrivalTime,
        final double finishTime,
        final boolean success) {
        ensureOpen();
        requireText(architecture, "architecture");
        if (!configuredArchitecture.equals(architecture)) {
            throw new IllegalArgumentException(
                "architecture must match the configured architecture");
        }
        requireFinite(arrivalTime, "arrivalTime");
        requireFinite(finishTime, "finishTime");
        requireNonNegative(arrivalTime, "arrivalTime");
        requireNonNegative(finishTime, "finishTime");
        if (finishTime < arrivalTime) {
            throw new IllegalArgumentException(
                "finishTime must not be before arrivalTime");
        }
        write(requestsWriter, String.join(
            ",",
            Long.toString(requestId),
            csv(architecture),
            Double.toString(arrivalTime),
            Double.toString(finishTime),
            Boolean.toString(success)));
    }

    @Override
    public void recordSample(
        final double time,
        final String service,
        final int vmsUp,
        final double cpuUtilization) {
        ensureOpen();
        requireFinite(time, "time");
        requireNonNegative(time, "time");
        requireText(service, "service");
        if (vmsUp < 0) {
            throw new IllegalArgumentException("vmsUp must not be negative");
        }
        requireFinite(cpuUtilization, "cpuUtilization");
        if (cpuUtilization < 0 || cpuUtilization > 1) {
            throw new IllegalArgumentException(
                "cpuUtilization must be in the range [0, 1]");
        }
        write(samplesWriter, String.join(
            ",",
            Double.toString(time),
            csv(service),
            Integer.toString(vmsUp),
            Double.toString(cpuUtilization)));
    }

    @Override
    public void recordFault(
        final double time,
        final String entityId,
        final String service,
        final String event) {
        ensureOpen();
        requireFinite(time, "time");
        requireNonNegative(time, "time");
        requireText(entityId, "entityId");
        requireText(service, "service");
        requireText(event, "event");
        write(faultsWriter, String.join(
            ",",
            Double.toString(time),
            csv(entityId),
            csv(service),
            csv(event)));
    }

    @Override
    public void close() {
        if (resourcesClosed) {
            return;
        }
        closed = true;
        IOException failure = null;
        failure = close(faultsWriter, failure);
        failure = close(samplesWriter, failure);
        failure = close(requestsWriter, failure);
        if (failure != null) {
            throw new IllegalStateException("Could not close metrics files", failure);
        }
        resourcesClosed = true;
    }

    private static BufferedWriter open(final Path file) throws IOException {
        final var writer = Files.newBufferedWriter(
            file,
            StandardCharsets.UTF_8,
            StandardOpenOption.CREATE,
            StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE);
        return writer;
    }

    private static void writeHeader(
        final BufferedWriter writer,
        final String header) throws IOException {
        writer.write(header);
        writer.newLine();
        writer.flush();
    }

    private static IOException close(
        final BufferedWriter writer,
        IOException failure) {
        try {
            writer.close();
        } catch (final IOException exception) {
            if (failure == null) {
                failure = exception;
            } else {
                failure.addSuppressed(exception);
            }
        }
        return failure;
    }

    private void write(final BufferedWriter writer, final String row) {
        try {
            writer.write(row);
            writer.newLine();
        } catch (final IOException exception) {
            throw new IllegalStateException("Could not write metrics row", exception);
        }
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("Metrics collector is closed");
        }
    }

    private static void requireFinite(final double value, final String field) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(field + " must be finite");
        }
    }

    private static void requireNonNegative(
        final double value,
        final String field) {
        if (value < 0) {
            throw new IllegalArgumentException(field + " must not be negative");
        }
    }

    private static void requirePathSegment(
        final String value,
        final String field) {
        if (".".equals(value) || "..".equals(value)
            || value.indexOf('/') >= 0
            || value.indexOf('\\') >= 0
            || Path.of(value).isAbsolute()) {
            throw new IllegalArgumentException(
                field + " must be a single path segment");
        }
    }

    private static void validateOutputFile(
        final Path realRoot,
        final Path file) throws IOException {
        final var normalized = file.toAbsolutePath().normalize();
        if (!normalized.startsWith(realRoot)) {
            throw new IllegalArgumentException("metrics output escapes resultsRoot");
        }
        if (Files.isSymbolicLink(file)) {
            throw new IllegalArgumentException(
                "metrics output files must not be symbolic links");
        }
        if (Files.exists(file) && !file.toRealPath().startsWith(realRoot)) {
            throw new IllegalArgumentException("metrics output escapes resultsRoot");
        }
    }

    private static void requireText(final String value, final String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
    }

    private static String csv(final String value) {
        if (value.indexOf(',') < 0
            && value.indexOf('"') < 0
            && value.indexOf('\n') < 0
            && value.indexOf('\r') < 0) {
            return value;
        }
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private static void closeIfInitialized(
        final BufferedWriter writer,
        final IOException failure) {
        if (writer != null) {
            try {
                writer.close();
            } catch (final IOException exception) {
                failure.addSuppressed(exception);
            }
        }
    }
}
