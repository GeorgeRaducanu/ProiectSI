package org.cloudsimplus.examples.common;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Random;

/**
 * Generates request arrivals according to a Poisson process.
 *
 * <p>For a Poisson process, inter-arrival times follow an exponential
 * distribution. When the configured scenario is {@code peak}, the arrival
 * rate is multiplied inside the configured peak interval.</p>
 */
public final class PoissonWorkloadGenerator implements WorkloadGenerator {
    private final double arrivalRate;
    private final double peakStart;
    private final double peakEnd;
    private final double peakMultiplier;

    /**
     * Creates a generator without a peak interval.
     *
     * @param arrivalRate average arrivals per simulated second
     */
    public PoissonWorkloadGenerator(final double arrivalRate) {
        this(arrivalRate, 0, 0, 1);
    }

    /**
     * Creates a generator with a configurable peak interval.
     *
     * @param arrivalRate average arrivals per simulated second outside the peak
     * @param peakStart start of the peak interval, in simulated seconds
     * @param peakEnd end of the peak interval, in simulated seconds
     * @param peakMultiplier factor applied during the peak
     */
    public PoissonWorkloadGenerator(
        final double arrivalRate,
        final double peakStart,
        final double peakEnd,
        final double peakMultiplier) {
        if (!Double.isFinite(arrivalRate) || arrivalRate <= 0) {
            throw new IllegalArgumentException("arrivalRate must be positive and finite");
        }
        if (!Double.isFinite(peakStart) || peakStart < 0) {
            throw new IllegalArgumentException("peakStart must be non-negative and finite");
        }
        if (!Double.isFinite(peakEnd) || peakEnd < peakStart) {
            throw new IllegalArgumentException("peakEnd must not be before peakStart");
        }
        if (!Double.isFinite(peakMultiplier) || peakMultiplier <= 0) {
            throw new IllegalArgumentException("peakMultiplier must be positive and finite");
        }
        final var effectivePeakRate = arrivalRate * peakMultiplier;
        if (!Double.isFinite(effectivePeakRate) || effectivePeakRate <= 0) {
            throw new IllegalArgumentException(
                "effective peak rate must be positive and finite");
        }
        this.arrivalRate = arrivalRate;
        this.peakStart = peakStart;
        this.peakEnd = peakEnd;
        this.peakMultiplier = peakMultiplier;
    }

    @Override
    public List<Double> generate(final ScenarioConfig config) {
        Objects.requireNonNull(config, "config");

        final var arrivals = new ArrayList<Double>();
        final var random = new Random(config.seed());
        var time = 0.0;

        while (time < config.duration()) {
            final var nextArrival = nextArrival(time, config, random);
            if (nextArrival >= config.duration()) {
                break;
            }
            arrivals.add(nextArrival);
            time = nextArrival;
        }

        return List.copyOf(arrivals);
    }

    private double nextArrival(
        double time,
        final ScenarioConfig config,
        final Random random) {
        while (true) {
            final var rate = rateAt(time, config.scenario());
            final var candidate = time + exponentialSample(random, rate);
            if (Double.isInfinite(candidate)) {
                return config.duration();
            }
            if (!Double.isFinite(candidate) || candidate <= time) {
                throw new IllegalStateException(
                    "workload rate is too high for simulated time precision");
            }
            final var boundary = nextRateBoundary(time, config.scenario());
            if (boundary >= 0 && candidate >= boundary) {
                time = boundary;
                continue;
            }
            return candidate;
        }
    }

    private double rateAt(final double time, final String scenario) {
        if (!"peak".equalsIgnoreCase(scenario)
            || time < peakStart
            || time >= peakEnd) {
            return arrivalRate;
        }
        return arrivalRate * peakMultiplier;
    }

    private double nextRateBoundary(final double time, final String scenario) {
        if (!"peak".equalsIgnoreCase(scenario) || peakEnd <= peakStart) {
            return -1;
        }
        if (time < peakStart) {
            return peakStart;
        }
        if (time < peakEnd) {
            return peakEnd;
        }
        return -1;
    }

    private static double exponentialSample(
        final Random random,
        final double rate) {
        if (!Double.isFinite(rate) || rate <= 0) {
            throw new IllegalStateException(
                "workload rate must be positive and finite");
        }
        var sample = random.nextDouble();
        if (sample <= 0) {
            sample = Math.nextUp(0.0);
        }
        final var interval = -Math.log1p(-sample) / rate;
        if (interval <= 0 || Double.isNaN(interval)) {
            throw new IllegalStateException(
                "workload interval cannot advance simulated time");
        }
        if (Double.isInfinite(interval)) {
            return Double.POSITIVE_INFINITY;
        }
        return interval;
    }
}
