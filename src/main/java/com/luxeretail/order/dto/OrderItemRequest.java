package com.luxeretail.order.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

public record OrderItemRequest(

        @NotBlank
        @jakarta.validation.constraints.Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
        String sku,

        String productId,

        String productName,

        String variantLabel,

        /** Ignored if sent: the price always comes from the catalog. */
        @PositiveOrZero
        Long unitPriceMinor,

        @Positive
        int quantity,

        /** Optional per-line discount in minor units (defaults to 0). */
        @PositiveOrZero
        Long lineDiscountMinor
) {
}
