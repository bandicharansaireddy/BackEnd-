package com.freshmart.api.commerce.order;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import java.util.Optional;
import org.springframework.data.repository.query.Param;
public interface OrderRepository extends JpaRepository<Order,Long>{
 @Query("select o.id from Order o where o.user.id=:owner and o.status='SUCCESS' and o.paymentStatus='PAID' order by o.createdAt desc, o.id desc")
 Page<Long> findPaidHistoryIds(@Param("owner") Long owner, Pageable pageable);

 @Query("select distinct o from Order o left join fetch o.items i left join fetch i.product where o.user.id=:owner and o.id in :ids and o.status='SUCCESS' and o.paymentStatus='PAID'")
 java.util.List<Order> findPaidHistoryWithItems(@Param("owner") Long owner, @Param("ids") java.util.Collection<Long> ids);
 @org.springframework.data.jpa.repository.Query("select distinct o from Order o left join fetch o.items i left join fetch i.product where o.id=:id") Optional<Order> findByIdWithItems(@org.springframework.data.repository.query.Param("id") Long id);
 @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
 @org.springframework.data.jpa.repository.Query("select distinct o from Order o left join fetch o.items i left join fetch i.product where o.id=:id") Optional<Order> findByIdForUpdateWithItems(@org.springframework.data.repository.query.Param("id") Long id);
 long countByStatus(String status);
}
