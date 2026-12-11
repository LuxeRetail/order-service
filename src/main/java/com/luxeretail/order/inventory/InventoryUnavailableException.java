package com.luxeretail.order.inventory;

/** Inventory service could not be reached / timed out. Maps to HTTP 503. */
public class InventoryUnavailableException extends RuntimeException {

    public InventoryUnavailableException(String message) {
        super(message);
    }
}
