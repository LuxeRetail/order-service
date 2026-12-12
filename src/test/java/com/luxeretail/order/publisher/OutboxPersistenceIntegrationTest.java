package com.luxeretail.order.publisher;

import com.luxeretail.order.domain.OrderOutbox;
import com.luxeretail.order.repository.OrderOutboxRepository;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {"app.outbox.publisher.enabled=false", "spring.main.web-application-type=none"})
@EnabledIfEnvironmentVariable(named = "LUXE_PG_TEST_URL", matches = ".+")
class OutboxPersistenceIntegrationTest {
    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("LUXE_PG_TEST_URL"));
    }
    @Autowired OrderOutboxRepository repository;

    @Test void staleRelayCannotOverwriteAnotherRelaysDurableOutcome() {
        var event = new OrderOutbox(); event.setOrderId(UUID.randomUUID());
        event.setEventType("TestRelayConcurrency"); event.setPayload("{}");
        repository.saveAndFlush(event);
        var first = repository.findById(event.getEventId()).orElseThrow();
        var stale = repository.findById(event.getEventId()).orElseThrow();
        first.setPublishedAt(Instant.now()); repository.saveAndFlush(first);
        stale.setAttemptCount(1);
        assertThrows(OptimisticLockingFailureException.class, () -> repository.saveAndFlush(stale));
        var stored = repository.findById(event.getEventId()).orElseThrow();
        assertNotNull(stored.getPublishedAt()); assertEquals(0, stored.getAttemptCount());
    }
}
