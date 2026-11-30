package com.freshmart.api.catalog;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import jakarta.persistence.LockModeType;
import org.springframework.data.repository.query.Param;
import java.math.BigDecimal;
public interface ProductRepository extends JpaRepository<Product,Long>{
 @EntityGraph(attributePaths = "category")
 @Query("select p from Product p join p.category c where p.active=true and (:category is null or c.slug=:category or lower(c.name)=lower(:category)) and (:categoryName is null or lower(c.name)=lower(:categoryName)) and (:search is null or lower(p.name) like lower(concat('%',:search,'%')) or lower(p.description) like lower(concat('%',:search,'%'))) and (:minPrice is null or p.priceInr>=:minPrice) and (:maxPrice is null or p.priceInr<=:maxPrice)")
 Page<Product> search(@Param("category") String category,@Param("categoryName") String categoryName,@Param("search") String search,@Param("minPrice") BigDecimal minPrice,@Param("maxPrice") BigDecimal maxPrice,Pageable pageable);
 @EntityGraph(attributePaths = "category")
 Page<Product> findByActiveTrueAndCategory_Slug(String slug,Pageable pageable);
 @EntityGraph(attributePaths = "category")
 java.util.Optional<Product> findByIdAndActiveTrue(Long id);
 @Lock(LockModeType.PESSIMISTIC_WRITE)
 @Query("select p from Product p where p.id = :id and p.active = true")
 java.util.Optional<Product> findActiveByIdForUpdate(@org.springframework.data.repository.query.Param("id") Long id);
 @Lock(LockModeType.PESSIMISTIC_WRITE)
 @Query("select p from Product p where p.id = :id")
 java.util.Optional<Product> findByIdForUpdate(@Param("id") Long id);
 @Query(value = """
     SELECT o.id FROM checkout_items i JOIN orders o ON o.id=i.order_id
     WHERE i.product_id=:id AND (o.checkout_owner IS NOT NULL OR o.status='PENDING'
       OR o.payment_status IN ('CREATING','CHECKOUT_READY','REVIEW','SIGNATURE_FAILED'))
     LIMIT 1 FOR SHARE
     """, nativeQuery = true)
 java.util.Optional<Long> findUnresolvedCheckout(@Param("id") Long id);

 @Modifying
 @Query(value = "DELETE FROM cart_items WHERE product_id=:id", nativeQuery = true)
 int removeFromCarts(@Param("id") Long id);
}
