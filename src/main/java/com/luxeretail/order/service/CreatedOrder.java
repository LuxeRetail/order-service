package com.luxeretail.order.service;

import com.luxeretail.order.dto.OrderResponse;

/** Result wrapper so the controller can answer 201 (created) vs 200 (idempotent replay). */
public record CreatedOrder(OrderResponse order, boolean created) {
}
