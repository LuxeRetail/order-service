package com.luxeretail.order.service;

import com.luxeretail.order.domain.OrderStatus;
import com.luxeretail.order.product.OrderPricing;
import com.luxeretail.order.customer.CheckoutCustomer;
import com.luxeretail.order.dto.CreateOrderRequest;
import com.luxeretail.order.dto.OrderResponse;
import com.luxeretail.order.inventory.InventoryClient;
import com.luxeretail.order.inventory.InventoryReservationException;
import com.luxeretail.order.inventory.ReservationResult;
import com.luxeretail.order.inventory.ReserveLine;
import com.luxeretail.order.repository.OrderRepository;
import com.luxeretail.order.web.OrderNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

/**
 * Saga orchestrator for the order flow.
 *
 * <pre>
 *   create order (PENDING)  --tx-->  inventory.reserve()  --tx-->  RESERVED / FAILED
 * </pre>
 *
 * Each step is a separate local transaction; the inventory call happens with no
 * database transaction open. If inventory is temporarily unreachable the order
 * stays PENDING and the caller can retry with the same Idempotency-Key, or call
 * {@code POST /api/orders/{id}/reserve}.
 */
@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final OrderRepository orderRepository;
    private final OrderPersistence persistence;
    private final OrderMapper orderMapper;
    private final InventoryClient inventoryClient;
    private final OrderPricing pricing;
    private final CheckoutCustomer customers;

    public OrderService(OrderRepository orderRepository,
                        OrderPersistence persistence,
                        OrderMapper orderMapper,
                        // Only one client exists: app.inventory.mode selects http or stub.
                        InventoryClient inventoryClient, // NOSONAR java:S9352
                        OrderPricing pricing,
                        CheckoutCustomer customers) {
        this.orderRepository = orderRepository;
        this.persistence = persistence;
        this.orderMapper = orderMapper;
        this.inventoryClient = inventoryClient;
        this.pricing = pricing;
        this.customers = customers;
    }

    public CreatedOrder create(String customerId, String idempotencyKey, CreateOrderRequest request) {
        String normalizedKey = blankToNull(idempotencyKey);

        // Replay uses the stored snapshot even if Product/User is down or prices have changed.
        if (normalizedKey != null) {
            var existing = persistence.findByIdempotencyKey(customerId, normalizedKey);
            if (existing.isPresent()) { return reserveIfPending(new CreatedOrder(existing.get(), false)); }
        }
        // No SQL transaction is held open across these outbound calls.
        customers.requireActive(customerId);
        var priced = pricing.price(request);
        CreatedOrder created;
        try {
            created = persistence.createPending(customerId, normalizedKey, priced);
        } catch (org.springframework.dao.DataIntegrityViolationException conflict) {
            // The unique key can be won by another request after the initial lookup.
            // Read only after createPending's transaction has rolled back.
            if (normalizedKey == null) { throw conflict; }
            var winner = persistence.findByIdempotencyKey(customerId, normalizedKey);
            if (winner.isEmpty()) { throw conflict; }
            created = new CreatedOrder(winner.get(), false);
        }
        return reserveIfPending(created);
    }

    private CreatedOrder reserveIfPending(CreatedOrder created) {
        OrderResponse order = created.order();

        if (!OrderStatus.PENDING.name().equals(order.status())) {
            // Idempotent replay of an order that already reached RESERVED/FAILED.
            return created;
        }

        OrderResponse afterReservation = reserveStock(order);
        return new CreatedOrder(afterReservation, created.created());
    }

    @Transactional(readOnly = true)
    public OrderResponse get(UUID orderId) {
        return orderRepository.findById(orderId)
                .map(orderMapper::toResponse)
                .orElseThrow(() -> new OrderNotFoundException(orderId));
    }

    @Transactional(readOnly = true)
    public List<OrderResponse> list(String customerId) {
        var orders = (customerId == null || customerId.isBlank())
                ? orderRepository.findTop50ByOrderByCreatedAtDesc()
                : orderRepository.findByCustomerIdOrderByCreatedAtDesc(customerId);
        return orders.stream()
                .map(orderMapper::toResponse)
                .toList();
    }

    /**
     * Retry stock reservation for an order that is still PENDING
     * (for example after the inventory service was briefly down).
     */
    public OrderResponse retryReservation(UUID orderId) {
        var snapshot = persistence.findSnapshot(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));

        if (!OrderStatus.PENDING.name().equals(snapshot.order().status())) {
            return snapshot.order();
        }
        return reserveStock(snapshot.order());
    }

    /**
     * Cancel a PENDING/RESERVED order. If stock was reserved, release it first
     * (compensation). If release fails, keep the order unchanged so cancellation can be retried.
     */
    public OrderResponse cancel(UUID orderId, String reason) {
        var snapshot = persistence.findSnapshot(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));

        OrderResponse order = snapshot.order();
        if (OrderStatus.CANCELLED.name().equals(order.status())) {
            return order;
        }
        if (!OrderStatus.PENDING.name().equals(order.status())
                && !OrderStatus.RESERVED.name().equals(order.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "cannot cancel order in status " + order.status());
        }

        String cancelReason = reason == null || reason.isBlank()
                ? "order cancelled" : reason.trim();

        if (snapshot.reservationId() != null && !snapshot.reservationId().isBlank()) {
            inventoryClient.release(snapshot.reservationId(), cancelReason);
        } else {
            inventoryClient.cancelPending("order-" + order.orderId(), order.orderId().toString());
        }

        // The reason is typed by the caller: strip line breaks so it cannot forge log entries.
        log.info("Cancelled order {} (reason={})", order.orderNumber(), cancelReason.replaceAll("[\r\n]", " "));
        return persistence.markCancelled(orderId, cancelReason);
    }

    private OrderResponse reserveStock(OrderResponse order) {
        List<ReserveLine> lines = order.items().stream()
                .map(item -> new ReserveLine(item.sku(), item.quantity()))
                .toList();

        // The stable order key lets Inventory deduplicate retries.
        String reservationKey = "order-" + order.orderId();

        try {
            ReservationResult reservation = inventoryClient.reserve(
                    reservationKey, order.orderId().toString(), lines);
            log.info("Reserved stock for order {} (reservation={}, key={})",
                    order.orderNumber(), reservation.reservationId(), reservationKey);
            return persistence.markReserved(order.orderId(), reservation.reservationId());
        } catch (InventoryReservationException ex) {
            // Inventory said no (e.g. sold out): compensate by closing the order.
            log.warn("Inventory rejected order {}: {}", order.orderNumber(), ex.getMessage());
            persistence.markFailed(order.orderId(), ex.getMessage());
            throw ex;
        }
        // InventoryUnavailableException propagates: order stays PENDING, safe to retry.
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }
}
