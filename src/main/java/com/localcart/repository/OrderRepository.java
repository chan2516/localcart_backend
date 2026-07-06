package com.localcart.repository;

import com.localcart.entity.Order;
import com.localcart.entity.enums.OrderStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface OrderRepository extends JpaRepository<Order, Long> {
    
    Optional<Order> findByOrderNumber(String orderNumber);
    
    List<Order> findByUserId(Long userId);
    
    Page<Order> findByUserId(Long userId, Pageable pageable);
    
    Page<Order> findByUserIdAndStatus(Long userId, OrderStatus status, Pageable pageable);
    
    List<Order> findByStatus(OrderStatus status);
    
    @Query("SELECT DISTINCT o FROM Order o JOIN o.items oi WHERE oi.vendor.id = :vendorId")
    Page<Order> findOrdersByVendorId(@Param("vendorId") Long vendorId, Pageable pageable);

    @Query("SELECT DISTINCT o FROM Order o JOIN o.items oi WHERE oi.vendor.id = :vendorId AND o.status = :status")
    Page<Order> findOrdersByVendorIdAndStatus(
            @Param("vendorId") Long vendorId,
            @Param("status") OrderStatus status,
            Pageable pageable);

    @Query("SELECT DISTINCT o FROM Order o JOIN o.items oi WHERE o.id = :orderId AND oi.vendor.id = :vendorId")
    Optional<Order> findByIdForVendor(@Param("orderId") Long orderId, @Param("vendorId") Long vendorId);
    
    @Query("SELECT o FROM Order o WHERE o.createdAt BETWEEN :startDate AND :endDate")
    List<Order> findOrdersByDateRange(@Param("startDate") LocalDateTime startDate, 
                                     @Param("endDate") LocalDateTime endDate);
    
    @Query("SELECT COUNT(o) FROM Order o WHERE o.user.id = :userId")
    Long countOrdersByUserId(@Param("userId") Long userId);

    Long countByStatus(OrderStatus status);

    Long countByCreatedAtBetween(LocalDateTime start, LocalDateTime end);

    @Query("SELECT COALESCE(SUM(o.total), 0) FROM Order o")
    java.math.BigDecimal sumTotal();

    @Query("SELECT COALESCE(SUM(o.total), 0) FROM Order o WHERE o.createdAt BETWEEN :start AND :end")
    java.math.BigDecimal sumTotalBetween(@Param("start") LocalDateTime start,
                                         @Param("end") LocalDateTime end);

    @Query("SELECT COALESCE(AVG(o.total), 0) FROM Order o")
    java.math.BigDecimal averageOrderValue();
    
    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.items " +
           "WHERE o.status = 'DELIVERED' " +
           "AND o.deliveredAt < :cutoffTime " +
           "AND o.id NOT IN (SELECT DISTINCT r.order.id FROM Review r WHERE r.order IS NOT NULL)")
    List<Order> findDeliveredOrdersNeedingReview(@Param("cutoffTime") LocalDateTime cutoffTime);
}
