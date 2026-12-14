package com.luxeretail.order.inventory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * In-process fake inventory used for local development until the inventory-service
 * exposes the real reservation endpoints. Accepts reservations unless the
 * configured {@code app.inventory.stub.reject-sku} matches a line.
 */
@Component
@org.springframework.context.annotation.Profile("local")
@ConditionalOnProperty(prefix = "app.inventory", name = "mode", havingValue = "stub", matchIfMissing = false)
public class StubInventoryClient implements InventoryClient {

    private static final Logger log = LoggerFactory.getLogger(StubInventoryClient.class);

    private final InventoryProperties properties;

    public StubInventoryClient(InventoryProperties properties) {
        this.properties = properties;
    }

    @Override
    public ReservationResult reserve(String idempotencyKey, String orderId, List<ReserveLine> lines) {
        String rejectSku = properties.getStub().getRejectSku();
        if (rejectSku != null && !rejectSku.isBlank()) {
            String normalized = rejectSku.trim();
            boolean soldOut = lines.stream().anyMatch(line -> normalized.equalsIgnoreCase(line.sku()));
            if (soldOut) {
                log.info("STUB reserve rejected: order={} sku={} is sold out", orderId, normalized);
                throw new InventoryReservationException(
                        "insufficient stock for SKU " + normalized);
            }
        }

        String reservationId = "stub-" + UUID.randomUUID();
        log.info("STUB reserve: order={} key={} lines={} -> {}",
                orderId, idempotencyKey, lines, reservationId);
        return new ReservationResult(reservationId, "RESERVED");
    }

    @Override
    public void release(String reservationId, String reason) {
        log.info("STUB release: reservation={} reason={}", reservationId,
                reason == null ? null : reason.replaceAll("[\r\n]", " "));
    }

    public void cancelPending(String key, String orderId) {
        log.info("STUB cancelled pending reservation for order {}", orderId);
    }
}
