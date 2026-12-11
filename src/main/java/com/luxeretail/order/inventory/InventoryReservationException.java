package com.luxeretail.order.inventory;

/** Inventory rejected the reservation (e.g. insufficient stock). Maps to HTTP 409. */
public class InventoryReservationException extends RuntimeException {

    public InventoryReservationException(String message) {
        super(message);
    }
}
