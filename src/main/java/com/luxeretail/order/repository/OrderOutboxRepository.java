package com.luxeretail.order.repository;

import com.luxeretail.order.domain.OrderOutbox;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface OrderOutboxRepository extends JpaRepository<OrderOutbox, UUID> {

    List<OrderOutbox> findTop100ByPublishedAtIsNullOrderByOccurredAtAsc();

    @org.springframework.data.jpa.repository.Query("select e from OrderOutbox e where e.publishedAt is null and (e.nextAttemptAt is null or e.nextAttemptAt <= :now) order by e.occurredAt")
    List<OrderOutbox> findReady(@org.springframework.data.repository.query.Param("now") java.time.Instant now,
                              org.springframework.data.domain.Pageable page);
}
