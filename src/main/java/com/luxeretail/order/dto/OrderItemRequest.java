package com.luxeretail.order.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

public record OrderItemRequest(

        @NotBlank
        String sku,

        String productId,

        @NotBlank
        String productName,

        String variantLabel,

        @PositiveOrZero
        long unitPriceMinor,

        @Positive
        int quantity,

        /** Optional per-line discount in minor units (defaults to 0). */
        @PositiveOrZero
        Long lineDiscountMinor
) {
}
