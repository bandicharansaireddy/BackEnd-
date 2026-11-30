package com.freshmart.api.catalog;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.freshmart.api.user.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api")
public class CatalogController {
    private final CatalogService catalog;
    private final UserRepository users;

    public CatalogController(CatalogService catalog, UserRepository users) {
        this.catalog = catalog;
        this.users = users;
    }

    public record CustomerProducts(String username, @JsonUnwrapped PageResponse<ProductResponse> page) { }

    @GetMapping("/products")
    public CustomerProducts products(@ModelAttribute CatalogService.Search query, Authentication authentication) {
        var user = users.findByIdAndActiveTrue(Long.valueOf(authentication.getName()))
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required"));
        return new CustomerProducts(user.getUsername(), catalog.products(query));
    }

    @GetMapping("/public/products")
    public PageResponse<ProductResponse> publicProducts(@ModelAttribute CatalogService.Search query) {
        return catalog.products(query);
    }

    @GetMapping({"/products/{id}", "/public/products/{id}"})
    public ProductResponse product(@PathVariable Long id) { return catalog.product(id); }

    @GetMapping({"/categories", "/public/categories"})
    public List<CategoryResponse> categories() { return catalog.categories(); }

    @GetMapping({"/categories/{id}/products", "/public/categories/{id}/products"})
    public PageResponse<ProductResponse> categoryProducts(@PathVariable Long id, @RequestParam(defaultValue = "0") int page,
                                                            @RequestParam(defaultValue = "12") int size) {
        return catalog.categoryProducts(id, page, size);
    }
}
