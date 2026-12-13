package com.luxeretail.order.service;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import com.luxeretail.order.domain.AddressType;
import com.luxeretail.order.domain.Order;
import com.luxeretail.order.domain.OrderAddress;
import com.luxeretail.order.domain.OrderItem;
import com.luxeretail.order.domain.OrderOutbox;
import com.luxeretail.order.domain.OrderStatus;
import com.luxeretail.order.domain.OrderStatusHistory;
import com.luxeretail.order.dto.AddressRequest;
import com.luxeretail.order.dto.CreateOrderRequest;
import com.luxeretail.order.dto.OrderItemRequest;
import com.luxeretail.order.dto.OrderResponse;
import com.luxeretail.order.publisher.OrderEventTrace;
import com.luxeretail.order.repository.OrderOutboxRepository;
import com.luxeretail.order.repository.OrderRepository;
import com.luxeretail.order.web.OrderNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Year;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Owns every database write for the order aggregate.
 * <p>
 * Kept separate from {@link OrderService} (the saga orchestrator) on purpose:
 * a transaction must never stay open while we make a network call to the
 * inventory service. Each method here is a short, self-contained transaction.
 */
@Service
public class OrderPersistence {

    private final OrderRepository orderRepository;
    private final OrderOutboxRepository outboxRepository;
    private final OrderMapper orderMapper;
    private final ObjectMapper objectMapper;

    private final OrderEventTrace eventTrace;

    public OrderPersistence(OrderRepository orderRepository,
                            OrderOutboxRepository outboxRepository,
                            OrderMapper orderMapper,
                            ObjectMapper objectMapper,
                            OrderEventTrace eventTrace) {
        this.eventTrace = eventTrace;
        this.orderRepository = orderRepository;
        this.outboxRepository = outboxRepository;
        this.orderMapper = orderMapper;
        this.objectMapper = objectMapper;
    }

    /**
     * Persist a new order in PENDING state (plus its outbox event) in one transaction.
     * <p>
     * If an order already exists for the given idempotency key it is returned
     * unchanged with {@code created = false}, so retries never create duplicates.
     */
    @Transactional(readOnly = true)
    public Optional<OrderResponse> findByIdempotencyKey(String customerId, String key) {
        return orderRepository.findByIdempotencyKey(key).map(order -> {
            requireOwner(order, customerId);
            return orderMapper.toResponse(order);
        });
    }

    private static void requireOwner(Order order, String customerId) {
        if (!customerId.equals(order.getCustomerId())) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.CONFLICT, "Idempotency key belongs to another customer");
        }
    }

    @Transactional
    public CreatedOrder createPending(String customerId, String idempotencyKey, CreateOrderRequest request) {
        if (idempotencyKey != null) {
            Optional<Order> existing = orderRepository.findByIdempotencyKey(idempotencyKey);
            if (existing.isPresent()) {
                requireOwner(existing.get(), customerId);
                return new CreatedOrder(orderMapper.toResponse(existing.get()), false);
            }
        }

        Order order = new Order();
        order.setCustomerId(customerId);
        order.setCurrency(request.currency().toUpperCase(Locale.ROOT));
        order.setStatus(OrderStatus.PENDING);
        order.setIdempotencyKey(idempotencyKey);

        long subtotalMinor = 0L;
        long lineDiscountTotalMinor = 0L;
        int lineNo = 1;
        for (OrderItemRequest itemRequest : request.items()) {
            OrderItem item = new OrderItem();
            item.setLineNo(lineNo++);
            item.setSku(itemRequest.sku());
            item.setProductId(itemRequest.productId());
            item.setProductName(itemRequest.productName());
            item.setVariantLabel(itemRequest.variantLabel());
            item.setUnitPriceMinor(itemRequest.unitPriceMinor());
            item.setQuantity(itemRequest.quantity());

            long grossLine = Math.multiplyExact(itemRequest.unitPriceMinor(), (long) itemRequest.quantity());
            long lineDiscount = defaultZero(itemRequest.lineDiscountMinor());
            if (lineDiscount > grossLine) {
                throw new IllegalArgumentException(
                        "line discount cannot exceed the line amount for SKU " + itemRequest.sku());
            }
            long lineTotal = grossLine - lineDiscount;
            item.setLineDiscountMinor(lineDiscount);
            item.setLineTotalMinor(lineTotal);
            subtotalMinor = Math.addExact(subtotalMinor, grossLine);
            lineDiscountTotalMinor = Math.addExact(lineDiscountTotalMinor, lineDiscount);
            order.addItem(item);
        }

        long discountMinor = defaultZero(request.discountMinor());
        long shippingMinor = defaultZero(request.shippingMinor());
        long taxMinor = defaultZero(request.taxMinor());
        long totalMinor = Math.addExact(Math.addExact(
                Math.subtractExact(Math.subtractExact(subtotalMinor, lineDiscountTotalMinor), discountMinor),
                shippingMinor), taxMinor);
        if (totalMinor < 0) {
            throw new IllegalArgumentException("order total cannot be negative");
        }

        order.setSubtotalMinor(subtotalMinor);
        order.setDiscountMinor(discountMinor);
        order.setShippingMinor(shippingMinor);
        order.setTaxMinor(taxMinor);
        order.setTotalMinor(totalMinor);

        order.addAddress(toAddress(request.shippingAddress(), AddressType.SHIPPING));
        if (request.billingAddress() != null) {
            order.addAddress(toAddress(request.billingAddress(), AddressType.BILLING));
        } else {
            order.addAddress(toAddress(request.shippingAddress(), AddressType.BILLING));
        }

        addHistory(order, null, OrderStatus.PENDING, "Order created");

        order.setOrderNumber(nextOrderNumber());

        Order saved = orderRepository.saveAndFlush(order);
        appendEvent(saved, "OrderCreated", createdPayload(saved));

        return new CreatedOrder(orderMapper.toResponse(saved), true);
    }

    /** PENDING -> RESERVED. Idempotent: calling it twice leaves the status unchanged. */
    @Transactional
    public OrderResponse markReserved(UUID orderId, String reservationId) {
        Order order = orderRepository.findForUpdate(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));

        if (order.getStatus() == OrderStatus.CANCELLED) { return orderMapper.toResponse(order); }
        if (order.getStatus() == OrderStatus.RESERVED) {
            return orderMapper.toResponse(order);
        }
        if (order.getStatus() != OrderStatus.PENDING) {
            throw new IllegalStateException(
                    "cannot reserve order in status " + order.getStatus());
        }

        order.setReservationId(reservationId);
        order.setStatus(OrderStatus.RESERVED);
        addHistory(order, OrderStatus.PENDING, OrderStatus.RESERVED,
                "Stock reserved (" + reservationId + ")");

        Order saved = orderRepository.saveAndFlush(order);
        appendEvent(saved, "OrderReserved", statusPayload(saved, "OrderReserved",
                Map.of("reservationId", reservationId)));

        return orderMapper.toResponse(saved);
    }

    /** PENDING -> FAILED when inventory rejects the reservation. Idempotent. */
    @Transactional
    public OrderResponse markFailed(UUID orderId, String reason) {
        Order order = orderRepository.findForUpdate(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));

        if (order.getStatus() == OrderStatus.CANCELLED) { return orderMapper.toResponse(order); }
        if (order.getStatus() == OrderStatus.FAILED) {
            return orderMapper.toResponse(order);
        }
        if (order.getStatus() != OrderStatus.PENDING) {
            throw new IllegalStateException(
                    "cannot fail order in status " + order.getStatus());
        }

        order.setStatus(OrderStatus.FAILED);
        addHistory(order, OrderStatus.PENDING, OrderStatus.FAILED, truncateReason(reason));

        Order saved = orderRepository.saveAndFlush(order);
        appendEvent(saved, "OrderReservationFailed", statusPayload(saved, "OrderReservationFailed",
                Map.of("reason", reason == null ? "inventory rejection" : reason)));

        return orderMapper.toResponse(saved);
    }

    /** PENDING/RESERVED -> CANCELLED with an outbox event. Used by the compensation path. */
    @Transactional
    public OrderResponse markCancelled(UUID orderId, String reason) {
        Order order = orderRepository.findForUpdate(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));

        if (order.getStatus() == OrderStatus.CANCELLED) {
            return orderMapper.toResponse(order);
        }
        if (order.getStatus() != OrderStatus.PENDING && order.getStatus() != OrderStatus.RESERVED) {
            throw new IllegalStateException(
                    "cannot cancel order in status " + order.getStatus());
        }

        OrderStatus from = order.getStatus();
        order.setStatus(OrderStatus.CANCELLED);
        addHistory(order, from, OrderStatus.CANCELLED, truncateReason(reason));

        Order saved = orderRepository.saveAndFlush(order);
        appendEvent(saved, "OrderCancelled", statusPayload(saved, "OrderCancelled",
                Map.of("reason", reason == null ? "order cancelled" : reason)));

        return orderMapper.toResponse(saved);
    }

    /** Read-only snapshot used by the retry endpoint, taken before any network call. */
    @Transactional(readOnly = true)
    public Optional<OrderSnapshot> findSnapshot(UUID orderId) {
        return orderRepository.findById(orderId)
                .map(order -> new OrderSnapshot(
                        orderMapper.toResponse(order),
                        order.getIdempotencyKey(),
                        order.getReservationId()));
    }

    private OrderAddress toAddress(AddressRequest request, AddressType type) {
        OrderAddress address = new OrderAddress();
        address.setAddressType(type);
        address.setRecipientName(request.recipientName());
        address.setEmail(request.email());
        address.setPhoneE164(request.phoneE164());
        address.setLine1(request.line1());
        address.setLine2(request.line2());
        address.setCity(request.city());
        address.setRegion(request.region());
        address.setPostalCode(request.postalCode());
        address.setCountryCode(request.countryCode().toUpperCase(Locale.ROOT));
        return address;
    }

    private void addHistory(Order order, OrderStatus from, OrderStatus to, String reason) {
        OrderStatusHistory history = new OrderStatusHistory();
        history.setFromStatus(from);
        history.setToStatus(to);
        history.setReason(truncateReason(reason));
        order.addHistory(history);
    }

    private void appendEvent(Order order, String eventType, String payload) {
        OrderOutbox outbox = new OrderOutbox();
        outbox.setOrderId(order.getOrderId());
        outbox.setAggregateType("ORDER");
        outbox.setEventType(eventType);
        outbox.setSchemaVersion(1);
        try {
            var envelope = objectMapper.readValue(payload, new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
            envelope.put("eventId", outbox.getEventId().toString());
            envelope.put("schemaVersion", outbox.getSchemaVersion());
            envelope.put("occurredAt", outbox.getOccurredAt().toString());
            envelope.put("source", "order-service");
            envelope.put("correlationId", order.getOrderId().toString());
            String traceparent = eventTrace.currentTraceparent();
            if (traceparent != null) {
                envelope.put(OrderEventTrace.TRACEPARENT, traceparent);
            }
            outbox.setPayload(write(envelope));
        } catch (JacksonException invalid) {
            throw new IllegalStateException("Cannot create order event envelope", invalid);
        }
        outboxRepository.save(outbox);
    }

    private String createdPayload(Order order) {
        Map<String, Object> payload = basePayload(order, "OrderCreated");
        payload.put("totalMinor", order.getTotalMinor());
        payload.put("items", order.getItems().stream()
                .map(item -> Map.of(
                        "sku", item.getSku(),
                        "quantity", item.getQuantity(),
                        "unitPriceMinor", item.getUnitPriceMinor()))
                .toList());
        return write(payload);
    }

    private String statusPayload(Order order, String eventType, Map<String, Object> extra) {
        Map<String, Object> payload = basePayload(order, eventType);
        payload.put("status", order.getStatus().name());
        payload.putAll(extra);
        return write(payload);
    }

    private Map<String, Object> basePayload(Order order, String eventType) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", eventType);
        payload.put("orderId", order.getOrderId().toString());
        payload.put("orderNumber", order.getOrderNumber());
        payload.put("customerId", order.getCustomerId());
        payload.put("currency", order.getCurrency());
        return payload;
    }

    private String write(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JacksonException e) {
            throw new IllegalStateException("failed to serialize outbox payload", e);
        }
    }

    private String nextOrderNumber() {
        long sequence = orderRepository.nextOrderNumber();
        return "LR-%d-%06d".formatted(Year.now().getValue(), sequence);
    }

    private static String truncateReason(String reason) {
        if (reason == null) {
            return null;
        }
        return reason.length() <= 255 ? reason : reason.substring(0, 255);
    }

    private static long defaultZero(Long value) {
        return value == null ? 0L : value;
    }

    /** Detached, fully-materialised view of an order (safe outside a transaction). */
    public record OrderSnapshot(OrderResponse order, String idempotencyKey, String reservationId) {
    }
}
