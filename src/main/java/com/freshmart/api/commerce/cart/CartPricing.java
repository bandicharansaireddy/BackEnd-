package com.freshmart.api.commerce.cart;

import java.math.BigDecimal;

public final class CartPricing {
    static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final BigDecimal FREE_SHIPPING_THRESHOLD = new BigDecimal("499.00");
    private static final BigDecimal SHIPPING_FEE = new BigDecimal("40.00");

    private CartPricing() { }

    public static BigDecimal shipping(BigDecimal subtotal, long totalProducts) {
        return totalProducts == 0 || subtotal.compareTo(FREE_SHIPPING_THRESHOLD) >= 0 ? ZERO : SHIPPING_FEE;
    }
}
