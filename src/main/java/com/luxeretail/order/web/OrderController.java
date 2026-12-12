package com.luxeretail.order.web;

import com.luxeretail.order.dto.CreateOrderRequest;
import com.luxeretail.order.dto.OrderResponse;
import com.luxeretail.order.service.CreatedOrder;
import com.luxeretail.order.service.OrderService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @PostMapping
    public ResponseEntity<OrderResponse> create(
            @RequestHeader(value = "X-Customer-Id", required = false) @jakarta.validation.constraints.Size(max = 64) String customerId,
            @RequestHeader(value = "Idempotency-Key", required = false) @jakarta.validation.constraints.Size(max = 128) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request) {

        if (customerId == null || customerId.isBlank()) {
            // In production this value comes from the JWT validated by the API gateway.
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "X-Customer-Id header is required");
        }

        CreatedOrder result = orderService.create(customerId.trim(), idempotencyKey, request);
        OrderResponse body = result.order();

        if (result.created()) {
            URI location = URI.create("/api/orders/" + body.orderId());
            return ResponseEntity.created(location).body(body);
        }
        return ResponseEntity.ok(body);
    }

    @GetMapping("/{orderId}")
    public OrderResponse get(@PathVariable UUID orderId) {
        return orderService.get(orderId);
    }

    @GetMapping
    public List<OrderResponse> list(
            @RequestParam(value = "customerId", required = false) String customerId) {
        return orderService.list(customerId);
    }

    /**
     * Retry stock reservation for an order that is still PENDING
     * (e.g. inventory was briefly unavailable during checkout).
     * Idempotent: orders that are already RESERVED/FAILED are returned unchanged.
     */
    @PostMapping("/{orderId}/reserve")
    public OrderResponse retryReservation(@PathVariable UUID orderId) {
        return orderService.retryReservation(orderId);
    }

    /** Cancel a PENDING/RESERVED order; releases its inventory reservation (compensation). */
    @PostMapping("/{orderId}/cancel")
    public OrderResponse cancel(
            @PathVariable UUID orderId,
            @RequestParam(value = "reason", required = false) String reason) {
        return orderService.cancel(orderId, reason);
    }
}
