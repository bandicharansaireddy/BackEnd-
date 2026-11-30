package com.freshmart.api.commerce.cart;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.assertEquals;

class CartPricingTest {
    @ParameterizedTest
    @CsvSource({"0.00, 0, 0.00", "0.00, 1, 40.00", "498.99, 1, 40.00",
        "499.00, 1, 0.00", "499.01, 1, 0.00"})
    void calculatesShippingAtTheExactDecimalBoundary(String subtotal, long quantity, String expected) {
        assertEquals(new BigDecimal(expected), CartPricing.shipping(new BigDecimal(subtotal), quantity));
    }
}
