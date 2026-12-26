package org.cloudsimplus.examples.common;

import java.util.List;
import java.util.Objects;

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

    public static final String CATALOG = "catalog";
    public static final String CART = "cart";
    public static final String ORDERS = "orders";
    public static final String PAYMENT = "payment";
    public static final String NOTIFICATION = "notification";

    /** Critical services, in the order a request traverses them. */
    public static final List<String> CRITICAL_SERVICES =
        List.of(CATALOG, CART, ORDERS, PAYMENT);

    /** All shop services, critical ones first. */
    public static final List<String> SERVICES =
        List.of(CATALOG, CART, ORDERS, PAYMENT, NOTIFICATION);

    public ShopConfig {
        requirePositive(catalogLength, "catalogLength");
        requirePositive(cartLength, "cartLength");
        requirePositive(ordersLength, "ordersLength");
        requirePositive(paymentLength, "paymentLength");
        requirePositive(notificationLength, "notificationLength");
    }

    /**
     * @param service shop service name, one of the service constants
     * @return the base cloudlet length of the service, in MI
     */
    public long lengthOf(final String service) {
        Objects.requireNonNull(service, "service");
        return switch (service) {
            case CATALOG -> catalogLength;
            case CART -> cartLength;
            case ORDERS -> ordersLength;
            case PAYMENT -> paymentLength;
            case NOTIFICATION -> notificationLength;
            default -> throw new IllegalArgumentException(
                "Unknown shop service: " + service);
        };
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
