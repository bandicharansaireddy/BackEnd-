package com.freshmart.api.catalog;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ProductImageRepository extends JpaRepository<ProductImage, Long> {
    interface ImageRow {
        Long getProductId();
        String getUrl();
    }

    @Query("""
        select i.product.id as productId, i.url as url from ProductImage i
        where i.product.id in :productIds order by i.product.id, i.position, i.id
        """)
    List<ImageRow> findOrdered(@Param("productIds") Collection<Long> productIds);

    Optional<ProductImage> findByProduct_IdAndPosition(Long productId, int position);
}
