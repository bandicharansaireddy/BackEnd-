package com.freshmart.api.commerce.cart;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.util.Optional;
public interface CartRepository extends JpaRepository<Cart,Long>{
 @EntityGraph(attributePaths={"items","items.product","items.product.category"})
 @Query("select c from Cart c where c.user.id=:userId") Optional<Cart> findWithItemsByUserId(@Param("userId") Long userId);
 Optional<Cart> findByUser_Id(Long userId);

 @Query("select coalesce(sum(i.quantity), 0) from CartItem i where i.cart.user.id = :owner")
 long sumQuantities(@Param("owner") Long owner);

 @Query(value = "select count(*) from cart_imports where cart_id = :cartId and import_id = :key", nativeQuery = true)
 long hasImport(@Param("cartId") Long cartId, @Param("key") String key);

 @Modifying
 @Query(value = "insert into cart_imports (cart_id, import_id) values (:cartId, :key)", nativeQuery = true)
 void recordImport(@Param("cartId") Long cartId, @Param("key") String key);
}
