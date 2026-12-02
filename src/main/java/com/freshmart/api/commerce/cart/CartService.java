package com.freshmart.api.commerce.cart;

import com.freshmart.api.catalog.Product;
import com.freshmart.api.catalog.ProductImageRepository;
import com.freshmart.api.catalog.ProductRepository;
import com.freshmart.api.commerce.cart.CartDtos.*;
import com.freshmart.api.user.User;
import com.freshmart.api.user.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.LockModeType;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.*;

@Service
public class CartService {
    private final CartRepository carts;
    private final UserRepository users;
    private final ProductRepository products;
    private final ProductImageRepository images;
    private final EntityManager entityManager;

    CartService(CartRepository carts, UserRepository users, ProductRepository products,
                ProductImageRepository images, EntityManager entityManager) {
        this.carts = carts;
        this.users = users;
        this.products = products;
        this.images = images;
        this.entityManager = entityManager;
    }

    @Transactional(readOnly = true)
    public CartResponse get(Long owner) {
        return summarize(carts.findBasketRows(owner).stream().map(row ->
            new CartLine(row.getId(), row.getProductId(), row.getName(), row.getDescription(),
                row.getImageUrl(), row.getUnit(), row.getUnitPrice(), row.getStock(),
                row.getQuantity(), row.getUnitPrice().multiply(BigDecimal.valueOf(row.getQuantity()))))
            .toList());
    }

    @Transactional(readOnly = true)
    public CartCount count(Long owner) { return new CartCount(carts.sumQuantities(owner)); }

    @Transactional
    public CartResponse add(Long owner, Long productId, BigDecimal quantity, boolean legacy) {
        int requested = integer(quantity);
        User user = lockOwner(owner);
        Cart cart = loadOrCreate(user);
        increase(cart, productId, requested, legacy ? HttpStatus.NOT_FOUND : HttpStatus.BAD_REQUEST);
        return saved(cart);
    }

    @Transactional
    public CartResponse importGuest(Long owner, ImportRequest request) {
        User user = lockOwner(owner);
        Cart cart = loadOrCreate(user);
        String key = request.importId().toString();
        if (carts.hasImport(cart.getId(), key) != 0) return response(cart.getItems());
        Set<Long> seen = new HashSet<>();
        for (var item : request.items().stream().sorted(Comparator.comparing(ImportLine::productId)).toList()) {
            if (!seen.add(item.productId())) throw error(HttpStatus.BAD_REQUEST, "Duplicate product in guest basket");
            increase(cart, item.productId(), integer(item.quantity()), HttpStatus.BAD_REQUEST);
        }
        carts.recordImport(cart.getId(), key);
        return saved(cart);
    }

    @Transactional
    public CartResponse update(Long owner, Long id, BigDecimal quantity, boolean legacy) {
        int target = integer(quantity);
        lockOwner(owner);
        Cart cart = existingCart(owner);
        CartItem item = find(cart, id, legacy).orElseThrow(CartService::missingItem);
        if (target == 0) cart.remove(item);
        else {
            validateStock(refreshAndLock(item.getProduct()), target);
            item.setQuantity(target);
        }
        return saved(cart);
    }

    @Transactional
    public CartResponse remove(Long owner, Long id, boolean legacy) {
        lockOwner(owner);
        Cart cart = existingCart(owner);
        cart.remove(find(cart, id, legacy).orElseThrow(CartService::missingItem));
        return saved(cart);
    }

    private User lockOwner(Long owner) {
        return users.findActiveForCartWrite(owner)
            .orElseThrow(() -> error(HttpStatus.UNAUTHORIZED, "Authentication required"));
    }

    private Cart loadOrCreate(User user) {
        return carts.findWithItemsByUserId(user.getId()).orElseGet(() -> carts.save(new Cart(user)));
    }

    private Cart existingCart(Long owner) {
        return carts.findWithItemsByUserId(owner).orElseThrow(CartService::missingItem);
    }

    private Product refreshAndLock(Product product) {
        // The basket read may have loaded this entity before a concurrent stock update committed.
        try {
            entityManager.refresh(product, LockModeType.PESSIMISTIC_WRITE);
        } catch (EntityNotFoundException ex) {
            throw error(HttpStatus.CONFLICT, "Product not found");
        }
        return product;
    }

    private void increase(Cart cart, Long productId, int amount, HttpStatus onMissing) {
        CartItem existing = find(cart, productId, false).orElse(null);
        Product product = existing == null
            ? products.findByIdForUpdate(productId)
                .orElseThrow(() -> error(onMissing, "Product not found"))
            : refreshAndLock(existing.getProduct());
        long target = (long) amount + (existing == null ? 0 : existing.getQuantity());
        validateStock(product, target);
        if (existing == null) cart.add(new CartItem(product, (int) target));
        else existing.setQuantity((int) target);
    }

    private static Optional<CartItem> find(Cart cart, Long id, boolean byItemId) {
        return cart.getItems().stream()
            .filter(item -> id.equals(byItemId ? item.getId() : item.getProduct().getId())).findFirst();
    }

    private static void validateStock(Product product, long quantity) {
        if (!product.isActive()) throw error(HttpStatus.CONFLICT, "Product is unavailable");
        if (quantity > product.getStockQuantity())
            throw error(HttpStatus.CONFLICT, "Requested quantity exceeds available stock");
    }

    private CartResponse saved(Cart cart) {
        carts.flush();
        return response(cart.getItems());
    }

    private CartResponse response(List<CartItem> items) {
        Map<Long, String> firstImages = new HashMap<>();
        if (!items.isEmpty()) {
            var productIds = items.stream().map(item -> item.getProduct().getId()).toList();
            images.findOrdered(productIds).forEach(row -> firstImages.putIfAbsent(row.getProductId(), row.getUrl()));
        }
        List<CartLine> lines = items.stream().sorted(Comparator.comparing(CartItem::getId)).map(item -> {
            Product product = item.getProduct();
            int quantity = item.getQuantity();
            BigDecimal total = product.getPriceInr().multiply(BigDecimal.valueOf(quantity));
            return new CartLine(item.getId(), product.getId(), product.getName(), product.getDescription(),
                firstImages.getOrDefault(product.getId(), product.getImageUrl()), product.getUnit(), product.getPriceInr(),
                product.getStockQuantity(), quantity, total);
        }).toList();
        return summarize(lines);
    }

    private static CartResponse summarize(List<CartLine> lines) {
        BigDecimal subtotal = lines.stream().map(CartLine::lineTotalInr).reduce(CartPricing.ZERO, BigDecimal::add);
        long totalProducts = lines.stream().mapToLong(CartLine::quantity).sum();
        BigDecimal shipping = CartPricing.shipping(subtotal, totalProducts);
        return new CartResponse(lines, subtotal, new Summary(subtotal, shipping, totalProducts, subtotal.add(shipping)));
    }

    private static int integer(BigDecimal value) {
        try { return value.intValueExact(); }
        catch (ArithmeticException e) { throw error(HttpStatus.BAD_REQUEST, "Quantity must be a whole number within range"); }
    }

    private static ResponseStatusException missingItem() { return error(HttpStatus.NOT_FOUND, "Cart item not found"); }
    private static ResponseStatusException error(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
