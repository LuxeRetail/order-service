package com.luxeretail.order.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;

import java.util.List;

/**
 * Body for POST /api/orders.
 * Product identity, name and price are resolved server-side before persistence.
 */
public record CreateOrderRequest(

        @NotBlank
        @Pattern(regexp = "^[A-Za-z]{3}$", message = "currency must be a 3-letter ISO code")
        String currency,

        @NotEmpty(message = "order must contain at least one item")
        @jakarta.validation.constraints.Size(max = 99)
        @Valid
        List<@NotNull OrderItemRequest> items,

        @NotNull
        @Valid
        AddressRequest shippingAddress,

        @Valid
        AddressRequest billingAddress,

        @PositiveOrZero
        Long discountMinor,

        @PositiveOrZero
        Long shippingMinor,

        @PositiveOrZero
        Long taxMinor
) {
}
