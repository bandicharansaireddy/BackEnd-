package com.freshmart.api.catalog;

import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.*;

@Service
@Transactional(readOnly = true)
public class CatalogService {
    private final ProductRepository products;
    private final CategoryRepository categories;
    private final ProductImageRepository images;

    public CatalogService(ProductRepository products, CategoryRepository categories, ProductImageRepository images) {
        this.products = products;
        this.categories = categories;
        this.images = images;
    }

    public record Search(String q, String category, String categoryName, BigDecimal minPrice, BigDecimal maxPrice,
                         Integer page, Integer size, String sort) { }

    public PageResponse<ProductResponse> products(Search query) {
        int page = query.page() == null ? 0 : query.page();
        int size = query.size() == null ? 12 : query.size();
        if (page < 0 || size < 1 || size > 100)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page size or number");
        if (negative(query.minPrice()) || negative(query.maxPrice()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Prices must be nonnegative");
        if (query.minPrice() != null && query.maxPrice() != null && query.minPrice().compareTo(query.maxPrice()) > 0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Minimum price must not exceed maximum price");
        String search = normalized(query.q());
        if (search != null && search.length() > 100)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Search must be at most 100 characters");
        Sort sort = switch (Objects.toString(query.sort(), "name")) {
            case "price-asc" -> Sort.by("priceInr").ascending();
            case "price-desc" -> Sort.by("priceInr").descending();
            case "newest" -> Sort.by("id").descending();
            case "featured" -> Sort.by("id").ascending();
            default -> Sort.by("name").ascending();
        };
        if (sort.getOrderFor("id") == null) sort = sort.and(Sort.by("id"));
        return page(products.search(normalized(query.category()), normalized(query.categoryName()), search,
            query.minPrice(), query.maxPrice(), PageRequest.of(page, size, sort)));
    }

    public List<CategoryResponse> categories() {
        return categories.findAll(Sort.by("name").and(Sort.by("id"))).stream().map(CategoryResponse::from).toList();
    }

    public ProductResponse product(Long id) {
        Product product = products.findByIdAndActiveTrue(id).orElseThrow(() -> missing("Product not found"));
        return ProductResponse.from(product, imageUrls(List.of(product)).getOrDefault(id, List.of()));
    }

    public PageResponse<ProductResponse> categoryProducts(Long id, int page, int size) {
        if (page < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page number");
        var category = categories.findById(id).orElseThrow(() -> missing("Category not found"));
        return page(products.findByActiveTrueAndCategory_Slug(category.getSlug(),
            PageRequest.of(page, Math.min(Math.max(size, 1), 100), Sort.by("id"))));
    }

    @Transactional
    public ProductResponse syncPrimaryImage(Product product) {
        var primary = images.findByProduct_IdAndPosition(product.getId(), 0);
        String url = normalized(product.getImageUrl());
        if (url == null) primary.ifPresent(images::delete);
        else if (primary.isPresent()) primary.get().updateUrl(url);
        else images.save(new ProductImage(product, url));
        return ProductResponse.from(product, imageUrls(List.of(product)).getOrDefault(product.getId(), List.of()));
    }

    private PageResponse<ProductResponse> page(Page<Product> page) {
        var urls = imageUrls(page.getContent());
        return PageResponse.from(page, product -> ProductResponse.from(product, urls.getOrDefault(product.getId(), List.of())));
    }

    private Map<Long, List<String>> imageUrls(List<Product> rows) {
        Map<Long, List<String>> result = new HashMap<>();
        if (!rows.isEmpty()) {
            for (var image : images.findOrdered(rows.stream().map(Product::getId).toList()))
                result.computeIfAbsent(image.getProductId(), ignored -> new ArrayList<>()).add(image.getUrl());
        }
        return result;
    }

    private static String normalized(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static boolean negative(BigDecimal value) { return value != null && value.signum() < 0; }

    private static ResponseStatusException missing(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }
}
