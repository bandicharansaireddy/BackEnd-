package com.freshmart.api.commerce.cart;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
public interface CartRepository extends JpaRepository<Cart,Long>{
 @EntityGraph(attributePaths={"items","items.product"})
 @Query("select c from Cart c where c.user.id=:userId") Optional<Cart> findWithItemsByUserId(@Param("userId") Long userId);

 interface BasketRow {
     Long getId();
     Long getProductId();
     String getName();
     String getDescription();
     String getImageUrl();
     String getUnit();
     BigDecimal getUnitPrice();
     int getStock();
     int getQuantity();
 }

 @Query(value = """
     SELECT i.id, p.id AS productId, p.name, p.description, p.unit,
            p.price_inr AS unitPrice, p.stock_quantity AS stock, i.quantity,
            COALESCE((SELECT img.image_url FROM product_images img
                      WHERE img.product_id = p.id ORDER BY img.position LIMIT 1),
                     p.image_url) AS imageUrl
     FROM carts c
     JOIN cart_items i ON i.cart_id = c.id
     JOIN products p ON p.id = i.product_id
     WHERE c.user_id = :owner
     ORDER BY i.id
     """, nativeQuery = true)
 List<BasketRow> findBasketRows(@Param("owner") Long owner);
 Optional<Cart> findByUser_Id(Long userId);

 @Query("select coalesce(sum(i.quantity), 0) from CartItem i where i.cart.user.id = :owner")
 long sumQuantities(@Param("owner") Long owner);

 @Query(value = "select count(*) from cart_imports where cart_id = :cartId and import_id = :key", nativeQuery = true)
 long hasImport(@Param("cartId") Long cartId, @Param("key") String key);

 @Modifying
 @Query(value = "insert into cart_imports (cart_id, import_id) values (:cartId, :key)", nativeQuery = true)
 void recordImport(@Param("cartId") Long cartId, @Param("key") String key);
}
