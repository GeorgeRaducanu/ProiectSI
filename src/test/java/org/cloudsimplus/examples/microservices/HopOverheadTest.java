package org.cloudsimplus.examples.microservices;

import org.cloudsimplus.examples.common.ShopConfig;
import org.junit.jupiter.api.Test;

import static org.cloudsimplus.examples.common.ShopConfig.CART;
import static org.cloudsimplus.examples.common.ShopConfig.CATALOG;
import static org.cloudsimplus.examples.common.ShopConfig.ORDERS;
import static org.cloudsimplus.examples.common.ShopConfig.PAYMENT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HopOverheadTest {
    @Test
    void defaultOverheadAddsFivePercentToEveryCriticalStep() {
        final var shop = ShopConfig.DEFAULT;
        assertEquals(
            210, HopOverhead.DEFAULT.applyLength(shop.lengthOf(CATALOG)));
        assertEquals(
            105, HopOverhead.DEFAULT.applyLength(shop.lengthOf(CART)));
        assertEquals(
            315, HopOverhead.DEFAULT.applyLength(shop.lengthOf(ORDERS)));
        assertEquals(
            420, HopOverhead.DEFAULT.applyLength(shop.lengthOf(PAYMENT)));
        assertEquals(1_000, shop.criticalRequestLength());
        assertEquals(0.0, HopOverhead.DEFAULT.delaySeconds());
    }

    @Test
    void noneKeepsBaseLength() {
        assertEquals(123, HopOverhead.NONE.applyLength(123));
        assertEquals(0.0, HopOverhead.NONE.lengthFactor());
        assertEquals(0.0, HopOverhead.NONE.delaySeconds());
    }

    @Test
    void rejectsInvalidValues() {
        assertThrows(
            IllegalArgumentException.class,
            () -> new HopOverhead(-0.01, 0.0));
        assertThrows(
            IllegalArgumentException.class,
            () -> new HopOverhead(Double.NaN, 0.0));
        assertThrows(
            IllegalArgumentException.class,
            () -> new HopOverhead(Double.POSITIVE_INFINITY, 0.0));
        assertThrows(
            IllegalArgumentException.class,
            () -> new HopOverhead(0.0, -1.0));
        assertThrows(
            IllegalArgumentException.class,
            () -> new HopOverhead(0.0, Double.NaN));
        assertThrows(
            IllegalArgumentException.class,
            () -> new HopOverhead(0.0, Double.POSITIVE_INFINITY));
    }
}
