package com.luxeretail.order.repository;

import com.luxeretail.order.domain.Order;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    Optional<Order> findByIdempotencyKey(String idempotencyKey);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.orderId = :id")
    Optional<Order> findForUpdate(@org.springframework.data.repository.query.Param("id") UUID id);

    List<Order> findByCustomerIdOrderByCreatedAtDesc(String customerId);

    List<Order> findTop50ByOrderByCreatedAtDesc();

    @Query(value = "select nextval('order_number_seq')", nativeQuery = true)
    long nextOrderNumber();
}
