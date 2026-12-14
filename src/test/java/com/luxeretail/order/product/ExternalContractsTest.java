package com.luxeretail.order.product;

import com.luxeretail.order.customer.HttpCheckoutCustomer;
import com.luxeretail.order.inventory.*;
import tools.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class ExternalContractsTest {
    private HttpServer server;
    private String baseUrl;
    private int code;
    private String response;
    private String authorization;
    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            authorization = exchange.getRequestHeaders().getFirst("Authorization");
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(code, code == 204 ? -1 : bytes.length);
            if (code != 204) { exchange.getResponseBody().write(bytes); }
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }
    @AfterEach void stop() { server.stop(0); }
    @Test void readsProductContractWithExtraFields() {
        code = 200; response = "{\"sku\":\"SKU1\",\"productId\":\"p\",\"productName\":\"Headphones\",\"unitPriceMinor\":4999,\"currency\":\"USD\",\"futureField\":true}";
        assertEquals(4999L, new HttpProductCatalog(baseUrl).findSellable("SKU1").unitPriceMinor());
    }
    @Test void unavailableSkuReturnsConflict() {
        code = 404; response = "{}";
        assertEquals(409, assertThrows(ResponseStatusException.class, () -> new HttpProductCatalog(baseUrl).findSellable("SKU1")).getStatusCode().value());
    }
    @Test void productServerFailureReturnsUnavailable() {
        code = 503; response = "{}";
        assertEquals(503, assertThrows(ResponseStatusException.class, () -> new HttpProductCatalog(baseUrl).findSellable("SKU1")).getStatusCode().value());
    }
    @Test void missingProductPriceDoesNotBecomeFreeProduct() {
        code = 200; response = "{\"sku\":\"SKU1\",\"productId\":\"p\",\"productName\":\"Name\",\"currency\":\"USD\"}";
        assertEquals(502, assertThrows(ResponseStatusException.class, () -> new HttpProductCatalog(baseUrl).findSellable("SKU1")).getStatusCode().value());
    }
    @Test void customerLookupUsesServiceBearerToken() {
        code = 200; response = "{\"customerId\":\"cust-1\",\"status\":\"ACTIVE\",\"firstName\":\"Test\"}";
        new HttpCheckoutCustomer(baseUrl, "local-test-token").requireActive("cust-1");
        assertEquals("Bearer local-test-token", authorization);
    }
    @Test void missingCustomerReturnsNotFound() {
        code = 404; response = "{}";
        assertEquals(404, assertThrows(ResponseStatusException.class, () -> new HttpCheckoutCustomer(baseUrl, "token").requireActive("missing")).getStatusCode().value());
    }
    @Test void inactiveCustomerIsRejected() {
        code = 200; response = "{\"customerId\":\"cust-1\",\"status\":\"INACTIVE\"}";
        assertEquals(409, assertThrows(ResponseStatusException.class, () -> new HttpCheckoutCustomer(baseUrl, "token").requireActive("cust-1")).getStatusCode().value());
    }
    @Test void inventoryReleaseFailureIsNotSilentlyIgnored() {
        code = 503; response = "{}";
        var properties = new InventoryProperties(); properties.setBaseUrl(baseUrl);
        assertThrows(InventoryUnavailableException.class, () -> new HttpInventoryClient(properties, new ObjectMapper()).release("rsv-1", "cancel"));
    }
    @Test void successfulInventoryReleaseAcceptsNoContent() {
        code = 204; response = "";
        var properties = new InventoryProperties(); properties.setBaseUrl(baseUrl);
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(
                () -> new HttpInventoryClient(properties, new ObjectMapper()).release("rsv-1", "cancel"));
    }
    @Test void inventoryAuthenticationAndRateLimitsDoNotBecomeBusinessRejections() {
        response = "{}";
        var properties = new InventoryProperties(); properties.setBaseUrl(baseUrl);
        for (int status : new int[] {401, 403, 429, 500, 503}) {
            code = status;
            assertThrows(InventoryUnavailableException.class, () -> new HttpInventoryClient(properties, new ObjectMapper())
                    .reserve("key", "order", java.util.List.of(new ReserveLine("SKU1", 1))));
        }
    }
    @Test void malformedOrUnreservedInventoryResponseCannotMarkOrderReserved() {
        code = 201; response = "{\"reservationId\":\"rsv-invalid\",\"status\":\"RELEASED\"}";
        var properties = new InventoryProperties(); properties.setBaseUrl(baseUrl);
        assertThrows(InventoryUnavailableException.class, () -> new HttpInventoryClient(properties, new ObjectMapper())
                .reserve("key", "order", java.util.List.of(new ReserveLine("SKU1", 1))));
    }
}
