package org.cloudsimplus.examples.common;

/**
 * CPU capacity degradation applied to some replicas of every replica group.
 *
 * <p>The first {@code degradedReplicas} replicas of each group (the monolith's
 * VM group or each microservice's group) get their per-core MIPS multiplied
 * by {@code mipsFactor}; the rest keep the full capacity.</p>
 *
 * @param degradedReplicas number of replicas per group with reduced capacity
 * @param mipsFactor multiplier applied to the per-core MIPS of degraded
 * replicas, in (0, 1]
 */
public record DegradationConfig(int degradedReplicas, double mipsFactor) {
    public static final DegradationConfig NONE = new DegradationConfig(0, 1.0);
    public static final DegradationConfig DEFAULT =
        new DegradationConfig(1, 0.5);

    public DegradationConfig {
        if (degradedReplicas < 0) {
            throw new IllegalArgumentException(
                "degradedReplicas must not be negative");
        }
        if (!Double.isFinite(mipsFactor)
            || mipsFactor <= 0
            || mipsFactor > 1) {
            throw new IllegalArgumentException(
                "mipsFactor must be in the range (0, 1]");
        }
    }

    /**
     * @param replicaIndex zero-based replica position within its group
     * @param baseCoreMips per-core MIPS of a healthy replica
     * @return the per-core MIPS of the replica
     */
    public long coreMips(final int replicaIndex, final long baseCoreMips) {
        if (replicaIndex < 0) {
            throw new IllegalArgumentException(
                "replicaIndex must not be negative");
        }
        if (baseCoreMips <= 0) {
            throw new IllegalArgumentException(
                "baseCoreMips must be positive");
        }
        if (replicaIndex >= degradedReplicas) {
            return baseCoreMips;
        }
        return Math.max(1, Math.round(baseCoreMips * mipsFactor));
    }
}
