package com.freshmart.api.commerce.cart;

import com.freshmart.api.catalog.Product;
import com.freshmart.api.catalog.ProductImageRepository;
import com.freshmart.api.catalog.ProductRepository;
import com.freshmart.api.user.User;
import com.freshmart.api.user.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CartServiceQueryTest {
    private final CartRepository carts = mock(CartRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final ProductRepository products = mock(ProductRepository.class);
    private final ProductImageRepository images = mock(ProductImageRepository.class);
    private final EntityManager manager = mock(EntityManager.class);
    private final CartService service = new CartService(carts, users, products, images, manager);

    @Test
    void quantityUpdateUsesStockFromTheSingleLockingRefresh() {
        User owner = mock(User.class);
        Product product = mock(Product.class);
        when(users.findActiveForCartWrite(1L)).thenReturn(Optional.of(owner));
        when(product.getId()).thenReturn(2L);
        when(product.isActive()).thenReturn(true);
        when(product.getStockQuantity()).thenReturn(5);
        doAnswer(call -> {
            when(product.getStockQuantity()).thenReturn(1);
            return null;
        }).when(manager).refresh(product, LockModeType.PESSIMISTIC_WRITE);
        Cart basket = new Cart(owner);
        CartItem item = new CartItem(product, 1);
        basket.add(item);
        when(carts.findWithItemsByUserId(1L)).thenReturn(Optional.of(basket));

        assertThrows(ResponseStatusException.class, () -> service.update(1L, 2L, BigDecimal.valueOf(2), false));
        assertEquals(1, item.getQuantity());
        verify(manager).refresh(product, LockModeType.PESSIMISTIC_WRITE);
        verifyNoInteractions(products);
        verify(carts, never()).flush();
    }

    @Test
    void cartLoadUsesProjectionAndPreservesTotals() {
        var row = mock(CartRepository.BasketRow.class);
        when(row.getId()).thenReturn(3L);
        when(row.getProductId()).thenReturn(2L);
        when(row.getImageUrl()).thenReturn("primary.jpg");
        when(row.getQuantity()).thenReturn(2);
        when(row.getUnitPrice()).thenReturn(new BigDecimal("149.00"));
        when(carts.findBasketRows(1L)).thenReturn(List.of(row));

        var response = service.get(1L);

        assertEquals("primary.jpg", response.items().get(0).imageUrl());
        assertEquals(new BigDecimal("298.00"), response.summary().subtotalInr());
        assertEquals(new BigDecimal("338.00"), response.summary().totalInr());
        verify(carts).findBasketRows(1L);
        verifyNoMoreInteractions(carts);
        verifyNoInteractions(images);
    }
}
