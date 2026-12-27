package org.cloudsimplus.examples;

/**
 * Runs one simulation and writes its metrics under
 * {@code results/<architecture>/<scenario>/seed_<seed>}.
 */
public final class Main {
    private Main() {
    }

    public static void main(final String[] args) {
        if (isHelp(args)) {
            System.out.println(RunRequest.USAGE);
            return;
        }
        try {
            final var request = RunRequest.parse(args);
            final var outputDirectory = ExperimentRunner.run(
                request.config(), request.outputRoot());
            System.out.println("Results written to " + outputDirectory);
        } catch (final IllegalArgumentException exception) {
            System.err.println("error: " + exception.getMessage());
            System.err.println(RunRequest.USAGE);
            System.exit(1);
        }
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
