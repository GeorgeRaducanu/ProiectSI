package org.cloudsimplus.examples.common;

/**
 * Common sink for request, periodic health, and fault metrics emitted by
 * simulation scenarios.
 */
public interface MetricsCollector extends AutoCloseable {
    void recordRequest(
        long requestId,
        String architecture,
        double arrivalTime,
        double finishTime,
        boolean success);

    void recordSample(
        double time,
        String service,
        int vmsUp,
        double cpuUtilization);

    void recordFault(
        double time,
        String entityId,
        String service,
        String event);

    /**
     * Releases collector resources. Stateless collectors need not override it.
     */
    @Override
    default void close() {
    }
}
