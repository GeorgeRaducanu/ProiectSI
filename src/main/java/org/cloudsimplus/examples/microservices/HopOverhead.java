package org.cloudsimplus.examples.microservices;

/**
 * Communication overhead of the critical microservice chain.
 *
 * <p>{@code lengthFactor} adds that fraction to the base length of each
 * critical step cloudlet (0.05 means +5%), so the chain performs that much
 * more CPU work than the monolith's single cloudlet. {@code delaySeconds} is
 * a fixed latency inserted before each of the three transitions between
 * consecutive critical services. The asynchronous notification is not
 * affected by either field.</p>
 *
 * @param lengthFactor fraction added to every critical cloudlet length
 * @param delaySeconds fixed delay in simulated seconds between critical steps
 */
public record HopOverhead(double lengthFactor, double delaySeconds) {
    public static final HopOverhead NONE = new HopOverhead(0.0, 0.0);
    public static final HopOverhead DEFAULT = new HopOverhead(0.05, 0.0);

    public HopOverhead {
        if (!Double.isFinite(lengthFactor) || lengthFactor < 0) {
            throw new IllegalArgumentException(
                "lengthFactor must be non-negative and finite");
        }
        if (!Double.isFinite(delaySeconds) || delaySeconds < 0) {
            throw new IllegalArgumentException(
                "delaySeconds must be non-negative and finite");
        }
    }

    /**
     * @param baseLength cloudlet length in MI, without overhead
     * @return the cloudlet length in MI with the length factor applied
     */
    public long applyLength(final long baseLength) {
        if (lengthFactor == 0) {
            return baseLength;
        }
        return Math.round(baseLength * (1.0 + lengthFactor));
    }
}
