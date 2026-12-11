package com.luxeretail.order.repository;

import com.luxeretail.order.domain.OrderOutbox;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface OrderOutboxRepository extends JpaRepository<OrderOutbox, UUID> {

    List<OrderOutbox> findTop100ByPublishedAtIsNullOrderByOccurredAtAsc();
}
