package com.luxeretail.order.inventory;

import java.util.List;

public interface InventoryClient {

    /**
     * Reserve stock for an order. Must be idempotent on the inventory side for a
     * given {@code idempotencyKey} so retries never double-reserve.
     */
    ReservationResult reserve(String idempotencyKey, String orderId, List<ReserveLine> lines);

    /** Compensation: release a reservation when the order cannot be persisted. */
    void release(String reservationId, String reason);

    void cancelPending(String idempotencyKey, String orderId);
}
