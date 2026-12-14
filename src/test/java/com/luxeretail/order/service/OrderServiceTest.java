package com.luxeretail.order.service;

import com.luxeretail.order.dto.AddressRequest;
import com.luxeretail.order.dto.CreateOrderRequest;
import com.luxeretail.order.dto.OrderItemRequest;
import com.luxeretail.order.dto.OrderItemResponse;
import com.luxeretail.order.dto.OrderResponse;
import com.luxeretail.order.inventory.InventoryClient;
import com.luxeretail.order.inventory.InventoryReservationException;
import com.luxeretail.order.inventory.InventoryUnavailableException;
import com.luxeretail.order.inventory.ReservationResult;
import com.luxeretail.order.repository.OrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    private static final UUID ORDER_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final String IDEMPOTENCY_KEY = "idem-test-1";

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private OrderPersistence persistence;

    @Mock
    private InventoryClient inventoryClient;

    @Mock private com.luxeretail.order.product.OrderPricing pricing;
    @Mock private com.luxeretail.order.customer.CheckoutCustomer customers;
    private OrderService orderService;
    private CreateOrderRequest request;

    @BeforeEach
    void setUp() {
        orderService = new OrderService(orderRepository, persistence, new OrderMapper(), inventoryClient, pricing, customers);
        request = new CreateOrderRequest(
                "USD",
                List.of(new OrderItemRequest("SKU1", null, "Item", null, 1000L, 2, null)),
                new AddressRequest("Nimal", null, null, "12 Galle Rd", null,
                        "Colombo", null, "00100", "LK"),
                null, null, null, null);
        org.mockito.Mockito.lenient().when(pricing.price(request)).thenReturn(request);
    }

    @Test
    void concurrentIdempotencyWinnerIsReplayedAfterLosingTransactionRollsBack() {
        when(persistence.findByIdempotencyKey("cust-1", IDEMPOTENCY_KEY))
                .thenReturn(Optional.empty(), Optional.of(order("RESERVED")));
        when(persistence.createPending("cust-1", IDEMPOTENCY_KEY, request))
                .thenThrow(new org.springframework.dao.DataIntegrityViolationException("unique key"));
        var result = orderService.create("cust-1", IDEMPOTENCY_KEY, request);
        assertFalse(result.created());
        assertEquals("RESERVED", result.order().status());
        verifyNoInteractions(inventoryClient);
    }

    @Test
    void failedReleaseDoesNotMarkOrderCancelled() {
        when(persistence.findSnapshot(ORDER_ID)).thenReturn(Optional.of(
                new OrderPersistence.OrderSnapshot(order("RESERVED"), IDEMPOTENCY_KEY, "rsv-1")));
        org.mockito.Mockito.doThrow(new InventoryUnavailableException("release failed"))
                .when(inventoryClient).release("rsv-1", "order cancelled");
        assertThrows(InventoryUnavailableException.class, () -> orderService.cancel(ORDER_ID, null));
        verify(persistence, never()).markCancelled(eq(ORDER_ID), anyString());
    }

    @Test
    void replayBypassesUnavailableCatalogAndCustomer() {
        when(persistence.findByIdempotencyKey("cust-1", IDEMPOTENCY_KEY)).thenReturn(Optional.of(order("RESERVED")));
        var result = orderService.create("cust-1", IDEMPOTENCY_KEY, request);
        assertFalse(result.created());
        verifyNoInteractions(pricing, customers, inventoryClient);
    }

    @Test
    void catalogFailureDoesNotWriteOrderOrReserveStock() {
        when(pricing.price(request)).thenThrow(new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "Product unavailable"));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> orderService.create("cust-1", IDEMPOTENCY_KEY, request));
        verify(persistence, never()).createPending(anyString(), anyString(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void createReservesStockAndReturnsReservedOrder() {
        OrderResponse pending = order("PENDING");
        OrderResponse reserved = order("RESERVED");
        when(persistence.createPending("cust-1", IDEMPOTENCY_KEY, request))
                .thenReturn(new CreatedOrder(pending, true));
        when(inventoryClient.reserve(eq("order-" + ORDER_ID), eq(ORDER_ID.toString()), anyList()))
                .thenReturn(new ReservationResult("rsv-1", "RESERVED"));
        when(persistence.markReserved(ORDER_ID, "rsv-1")).thenReturn(reserved);

        CreatedOrder result = orderService.create("cust-1", IDEMPOTENCY_KEY, request);

        assertEquals("RESERVED", result.order().status());
        assertTrue(result.created());
        verify(persistence).markReserved(ORDER_ID, "rsv-1");
        verify(inventoryClient).reserve(eq("order-" + ORDER_ID), eq(ORDER_ID.toString()), anyList());
    }

    @Test
    void replayOfAlreadyReservedOrderDoesNotCallInventory() {
        OrderResponse reserved = order("RESERVED");
        when(persistence.createPending("cust-1", IDEMPOTENCY_KEY, request))
                .thenReturn(new CreatedOrder(reserved, false));

        CreatedOrder result = orderService.create("cust-1", IDEMPOTENCY_KEY, request);

        assertEquals("RESERVED", result.order().status());
        assertFalse(result.created());
        verifyNoInteractions(inventoryClient);
    }

    @Test
    void inventoryRejectionMarksOrderFailedAndReturnsConflict() {
        when(persistence.createPending("cust-1", IDEMPOTENCY_KEY, request))
                .thenReturn(new CreatedOrder(order("PENDING"), true));
        when(inventoryClient.reserve(anyString(), anyString(), anyList()))
                .thenThrow(new InventoryReservationException("insufficient stock for SKU SKU1"));

        assertThrows(InventoryReservationException.class,
                () -> orderService.create("cust-1", IDEMPOTENCY_KEY, request));

        verify(persistence).markFailed(ORDER_ID, "insufficient stock for SKU SKU1");
    }

    @Test
    void inventoryOutageLeavesOrderPendingForRetry() {
        when(persistence.createPending("cust-1", IDEMPOTENCY_KEY, request))
                .thenReturn(new CreatedOrder(order("PENDING"), true));
        when(inventoryClient.reserve(anyString(), anyString(), anyList()))
                .thenThrow(new InventoryUnavailableException("inventory service unreachable"));

        assertThrows(InventoryUnavailableException.class,
                () -> orderService.create("cust-1", IDEMPOTENCY_KEY, request));

        // No compensation: the order stays PENDING and can be retried.
        verify(persistence, never()).markFailed(eq(ORDER_ID), anyString());
    }

    @Test
    void retryReservationOnPendingOrderReservesStock() {
        OrderResponse pending = order("PENDING");
        OrderResponse reserved = order("RESERVED");
        when(persistence.findSnapshot(ORDER_ID))
                .thenReturn(Optional.of(new OrderPersistence.OrderSnapshot(pending, IDEMPOTENCY_KEY, null)));
        when(inventoryClient.reserve(eq("order-" + ORDER_ID), eq(ORDER_ID.toString()), anyList()))
                .thenReturn(new ReservationResult("rsv-2", "RESERVED"));
        when(persistence.markReserved(ORDER_ID, "rsv-2")).thenReturn(reserved);

        OrderResponse result = orderService.retryReservation(ORDER_ID);

        assertEquals("RESERVED", result.status());
    }

    @Test
    void retryReservationOnFinishedOrderIsNoOp() {
        OrderResponse failed = order("FAILED");
        when(persistence.findSnapshot(ORDER_ID))
                .thenReturn(Optional.of(new OrderPersistence.OrderSnapshot(failed, IDEMPOTENCY_KEY, null)));

        OrderResponse result = orderService.retryReservation(ORDER_ID);

        assertSame(failed, result);
        verifyNoInteractions(inventoryClient);
    }

    @Test
    void cancelReservedOrderReleasesReservation() {
        OrderResponse reserved = order("RESERVED");
        OrderResponse cancelled = order("CANCELLED");
        when(persistence.findSnapshot(ORDER_ID))
                .thenReturn(Optional.of(new OrderPersistence.OrderSnapshot(reserved, IDEMPOTENCY_KEY, "rsv-7")));
        when(persistence.markCancelled(ORDER_ID, "changed my mind")).thenReturn(cancelled);

        OrderResponse result = orderService.cancel(ORDER_ID, "changed my mind");

        assertEquals("CANCELLED", result.status());
        verify(inventoryClient).release("rsv-7", "changed my mind");
        verify(persistence).markCancelled(ORDER_ID, "changed my mind");
    }

    @Test
    void cancelAlreadyCancelledOrderIsNoOp() {
        OrderResponse cancelled = order("CANCELLED");
        when(persistence.findSnapshot(ORDER_ID))
                .thenReturn(Optional.of(new OrderPersistence.OrderSnapshot(cancelled, IDEMPOTENCY_KEY, "rsv-7")));

        OrderResponse result = orderService.cancel(ORDER_ID, null);

        assertSame(cancelled, result);
        verifyNoInteractions(inventoryClient);
        verify(persistence, never()).markCancelled(eq(ORDER_ID), anyString());
    }

    @Test
    void cancelPaidOrderIsRejected() {
        when(persistence.findSnapshot(ORDER_ID))
                .thenReturn(Optional.of(new OrderPersistence.OrderSnapshot(order("PAID"), IDEMPOTENCY_KEY, "rsv-7")));

        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> orderService.cancel(ORDER_ID, null));

        verifyNoInteractions(inventoryClient);
    }

    private static OrderResponse order(String status) {
        return new OrderResponse(
                ORDER_ID,
                "LR-2026-001000",
                "cust-1",
                status,
                "USD",
                2000, 0, 0, 0, 2000,
                Instant.parse("2026-01-01T00:00:00Z"),
                List.of(new OrderItemResponse("SKU1", null, "Item", null, 1000, 2, 0, 2000)),
                List.of());
    }
}
