package com.luxeretail.order.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class StorefrontOrderRequestTest {

    /** Exactly what the website sends: prices are resolved by the server, so none is included. */
    @Test
    void acceptsAnOrderThatLeavesPricingToTheServer() {
        var body = """
                {"items":[{"sku":"LR-FRG-009","quantity":1}],"currency":"LKR",
                 "shippingAddress":{"recipientName":"A Buyer","line1":"1 Road","city":"Colombo",
                                    "postalCode":"00100","countryCode":"LK"}}""";

        var request = new ObjectMapper().readValue(body, CreateOrderRequest.class);

        assertEquals(1, request.items().get(0).quantity());
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            assertTrue(factory.getValidator().validate(request).isEmpty());
        }
    }
}
