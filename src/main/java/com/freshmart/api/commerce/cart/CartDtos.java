package com.freshmart.api.commerce.cart;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public final class CartDtos {
    private CartDtos() { }

    public record ProductRequest(@NotNull @Positive Long productId) { }
    public record AddItemRequest(@NotNull @Positive Long productId, @NotNull @Min(1) @Max(99) BigDecimal quantity) { }
    public record QuantityRequest(@NotNull @Min(1) @Max(99) BigDecimal quantity) { }
    public record UpdateRequest(@NotNull @Positive Long productId, @NotNull @PositiveOrZero BigDecimal quantity) { }
    public record ImportLine(@NotNull @Positive Long productId, @NotNull @Positive BigDecimal quantity) { }
    public record ImportRequest(@NotNull UUID importId, @NotEmpty @Size(max = 100) List<@NotNull @Valid ImportLine> items) { }
    public record CartCount(long count) { }
    public record CartLine(Long id, Long productId, String name, String description, String imageUrl, String unit,
                           BigDecimal unitPriceInr, int stockQuantity, int quantity, BigDecimal lineTotalInr) { }
    public record Summary(BigDecimal subtotalInr, BigDecimal shippingInr, long totalProducts, BigDecimal totalInr) { }
    public record CartResponse(List<CartLine> items, BigDecimal subtotalInr, Summary summary) { }
}
