package com.luxeretail.order.dto;

public record OrderItemResponse(
        String sku,
        String productId,
        String productName,
        String variantLabel,
        long unitPriceMinor,
        int quantity,
        long lineDiscountMinor,
        long lineTotalMinor
) {
}
