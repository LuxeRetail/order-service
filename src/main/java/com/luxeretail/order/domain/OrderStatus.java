package com.luxeretail.order.domain;

/**
 * Lifecycle of an order during a flash-sale checkout saga.
 * PENDING -> RESERVED -> PAID -> CONFIRMED
 * any failure path -> FAILED / CANCELLED / EXPIRED
 */
public enum OrderStatus {
    PENDING,
    RESERVED,
    PAID,
    CONFIRMED,
    FAILED,
    CANCELLED,
    EXPIRED
}
