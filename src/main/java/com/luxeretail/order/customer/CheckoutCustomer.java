package com.luxeretail.order.customer;
/** Outbound contract: User Service owns the customer and its availability. */
public interface CheckoutCustomer {
    void requireActive(String customerId);
}
