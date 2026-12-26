package org.cloudsimplus.examples.common;

/**
 * Cloudlet lengths of the online shop workload, in million instructions (MI).
 *
 * <p>A critical request is the sum of Catalog, Cart, Orders and Payment. Once a
 * request succeeds, Notification is sent as an asynchronous, non-critical
 * follow-up.</p>
 */
public record ShopConfig(
    long catalogLength,
    long cartLength,
    long ordersLength,
    long paymentLength,
    long notificationLength) {

    public static final ShopConfig DEFAULT =
        new ShopConfig(200, 100, 300, 400, 100);

    public ShopConfig {
        requirePositive(catalogLength, "catalogLength");
        requirePositive(cartLength, "cartLength");
        requirePositive(ordersLength, "ordersLength");
        requirePositive(paymentLength, "paymentLength");
        requirePositive(notificationLength, "notificationLength");
    }

    /**
     * @return total length of a critical request, the sum of the four critical
     * services
     */
    public long criticalRequestLength() {
        return catalogLength + cartLength + ordersLength + paymentLength;
    }

    private static void requirePositive(final long value, final String field) {
        if (value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
    }
}
