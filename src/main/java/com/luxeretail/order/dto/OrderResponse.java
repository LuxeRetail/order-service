package com.luxeretail.order.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OrderResponse(
        UUID orderId,
        String orderNumber,
        String customerId,
        String status,
        String currency,
        long subtotalMinor,
        long discountMinor,
        long shippingMinor,
        long taxMinor,
        long totalMinor,
        Instant createdAt,
        List<OrderItemResponse> items,
        List<AddressResponse> addresses
) {
}
