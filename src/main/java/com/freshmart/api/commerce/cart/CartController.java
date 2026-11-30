package com.freshmart.api.commerce.cart;

import com.freshmart.api.commerce.cart.CartDtos.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;

@RestController
@RequestMapping("/api/cart")
public class CartController {
    private final CartService cart;

    public CartController(CartService cart) { this.cart = cart; }

    @GetMapping
    public CartResponse get(Authentication auth) { return cart.get(owner(auth)); }

    @GetMapping("/count")
    public CartCount count(Authentication auth) { return cart.count(owner(auth)); }

    @PostMapping("/add")
    public CartResponse add(@Valid @RequestBody ProductRequest request, Authentication auth) {
        return cart.add(owner(auth), request.productId(), BigDecimal.ONE, false);
    }

    @PutMapping("/update")
    public CartResponse update(@Valid @RequestBody UpdateRequest request, Authentication auth) {
        return cart.update(owner(auth), request.productId(), request.quantity(), false);
    }

    @DeleteMapping("/remove")
    public CartResponse remove(@Valid @RequestBody ProductRequest request, Authentication auth) {
        return cart.remove(owner(auth), request.productId(), false);
    }

    @PostMapping("/merge")
    public CartResponse merge(@Valid @RequestBody ImportRequest request, Authentication auth) {
        return cart.importGuest(owner(auth), request);
    }

    @PostMapping("/items")
    public CartResponse addLegacy(@Valid @RequestBody AddItemRequest request, Authentication auth) {
        return cart.add(owner(auth), request.productId(), request.quantity(), true);
    }

    @PutMapping("/items/{id}")
    public CartResponse updateLegacy(@PathVariable Long id, @Valid @RequestBody QuantityRequest request, Authentication auth) {
        return cart.update(owner(auth), id, request.quantity(), true);
    }

    @DeleteMapping("/items/{id}")
    public CartResponse removeLegacy(@PathVariable Long id, Authentication auth) {
        return cart.remove(owner(auth), id, true);
    }

    private static Long owner(Authentication auth) {
        if (auth != null) {
            try { return Long.valueOf(auth.getName()); }
            catch (NumberFormatException ignored) { }
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
    }
}
