package com.freshmart.api.catalog;

import java.math.BigDecimal;
import java.util.List;

public record ProductResponse(Long id, String name, String description, BigDecimal priceInr, String unit,
                              int stockQuantity, String imageUrl, Long categoryId, String categoryName,
                              List<String> imageUrls) {
    public static ProductResponse from(Product product, List<String> images) {
        String primary = images.isEmpty() ? product.getImageUrl() : images.get(0);
        List<String> urls = images.isEmpty() && primary != null && !primary.isBlank() ? List.of(primary) : List.copyOf(images);
        return new ProductResponse(product.getId(), product.getName(), product.getDescription(), product.getPriceInr(),
            product.getUnit(), product.getStockQuantity(), urls.isEmpty() ? null : urls.get(0),
            product.getCategoryId(), product.getCategoryName(), urls);
    }
}
