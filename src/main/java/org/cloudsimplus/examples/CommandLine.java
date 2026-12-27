package org.cloudsimplus.examples;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Minimal parser for positional arguments and {@code --name value} options.
 */
final class CommandLine {
    private final List<String> positional;
    private final Map<String, String> options;

    private CommandLine(
        final List<String> positional,
        final Map<String, String> options) {
        this.positional = List.copyOf(positional);
        this.options = Map.copyOf(options);
    }

    static CommandLine parse(final String[] args) {
        final var positional = new ArrayList<String>();
        final var options = new LinkedHashMap<String, String>();
        for (var index = 0; index < args.length; index++) {
            final var argument = args[index];
            if (!argument.startsWith("--")) {
                positional.add(argument);
                continue;
            }
            final var name = argument.substring(2);
            if (name.isBlank()) {
                throw new IllegalArgumentException("invalid empty option name");
            }
            if (index + 1 >= args.length) {
                throw new IllegalArgumentException(
                    "option --" + name + " requires a value");
            }
            final var value = args[++index];
            if (options.put(name, value) != null) {
                throw new IllegalArgumentException(
                    "option --" + name + " was given more than once");
            }
        }
        return new CommandLine(positional, options);
    }

    List<String> positional() {
        return positional;
    }

    String positional(final int index, final String defaultValue) {
        return index < positional.size()
            ? positional.get(index)
            : defaultValue;
    }

    String option(final String name) {
        return options.get(name);
    }

    String option(final String name, final String defaultValue) {
        return options.getOrDefault(name, defaultValue);
    }

    void rejectUnknownOptions(final Set<String> allowed) {
        final var unknown = options.keySet().stream()
            .filter(name -> !allowed.contains(name))
            .sorted()
            .map(name -> "--" + name)
            .toList();
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException(
                "unknown option(s): " + unknown);
        }
    }

    static int parseInt(final String field, final String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (final NumberFormatException exception) {
            throw new IllegalArgumentException(
                field + " must be an integer, got: '" + value + "'",
                exception);
        }
    }

    static long parseLong(final String field, final String value) {
        try {
            return Long.parseLong(value.trim());
        } catch (final NumberFormatException exception) {
            throw new IllegalArgumentException(
                field + " must be an integer, got: '" + value + "'",
                exception);
        }
    }

    static double parseDouble(final String field, final String value) {
        try {
            return Double.parseDouble(value.trim());
        } catch (final NumberFormatException exception) {
            throw new IllegalArgumentException(
                field + " must be a number, got: '" + value + "'",
                exception);
        }
    }
}
