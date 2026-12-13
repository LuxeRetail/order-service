package com.luxeretail.order.inventory;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Calls the real inventory-service (mode=http).
 *
 * <pre>
 * POST /api/inventory/reservations
 *   { "orderId": "...", "idempotencyKey": "...", "items": [{"sku":"SKU1","quantity":2}] }
 *   -> 201 { "reservationId": "...", "status": "RESERVED" }
 *   -> 409 when there is not enough stock
 *
 * POST /api/inventory/reservations/{reservationId}/release
 *   { "reason": "..." }
 * </pre>
 */
@Component
@ConditionalOnProperty(prefix = "app.inventory", name = "mode", havingValue = "http", matchIfMissing = true)
public class HttpInventoryClient implements InventoryClient {

    private static final Logger log = LoggerFactory.getLogger(HttpInventoryClient.class);
    private static final int CONNECT_TIMEOUT_MS = 2_000;
    private static final int READ_TIMEOUT_MS = 5_000;

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    public HttpInventoryClient(InventoryProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, ObservationRegistry.NOOP);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public HttpInventoryClient(InventoryProperties properties, ObjectMapper objectMapper,
                               ObservationRegistry observations) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(CONNECT_TIMEOUT_MS);
        requestFactory.setReadTimeout(READ_TIMEOUT_MS);
        this.restClient = RestClient.builder()
                .baseUrl(properties.getBaseUrl())
                .requestFactory(requestFactory)
                .observationRegistry(observations)
                .build();
        this.objectMapper = objectMapper;
    }

    @Override
    public ReservationResult reserve(String idempotencyKey, String orderId, List<ReserveLine> lines) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("orderId", orderId);
        payload.put("idempotencyKey", idempotencyKey);
        payload.put("items", lines);

        try {
            ReservationResult result = restClient.post()
                    .uri("/api/inventory/reservations")
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(toJson(payload))
                    .retrieve()
                    .body(ReservationResult.class);

            if (result == null || result.reservationId() == null
                    || !result.reservationId().matches("rsv-[0-9a-f]{64}") || !"RESERVED".equals(result.status())) {
                throw new InventoryUnavailableException(
                        "inventory returned an empty reservation response");
            }
            return result;
        } catch (HttpClientErrorException.Conflict ex) {
            throw new InventoryReservationException(readError(ex, "insufficient stock"));
        } catch (RestClientResponseException ex) {
            if (java.util.Set.of(400, 404, 409, 422).contains(ex.getStatusCode().value())) {
                throw new InventoryReservationException(readError(ex, ex.getStatusText()));
            }
            throw new InventoryUnavailableException(
                    "inventory responded " + ex.getStatusCode() + ": " + ex.getStatusText());
        } catch (org.springframework.web.client.RestClientException ex) {
            throw new InventoryUnavailableException(
                    "inventory service unreachable: " + ex.getMessage());
        }
    }

    @Override
    public void release(String reservationId, String reason) {
        try {
            restClient.post()
                    .uri("/api/inventory/reservations/{reservationId}/release", reservationId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(toJson(Map.of("reason", reason == null ? "" : reason)))
                    .retrieve()
                    .toBodilessEntity();
            log.info("Released inventory reservation {}", reservationId);
        } catch (Exception ex) {
            // Keep Order RESERVED; a later cancel retries Inventory's idempotent release.
            throw new InventoryUnavailableException("Inventory release failed; retry cancellation");
        }
    }

    private byte[] toJson(Object payload) {
        try {
            // A byte[] body lets the HTTP client send Content-Length instead of chunked
            // encoding, which some simple/proxy servers handle poorly.
            return objectMapper.writeValueAsBytes(payload);
        } catch (JacksonException ex) {
            throw new InventoryUnavailableException("failed to serialize inventory request: " + ex.getMessage());
        }
    }

    @Override
    public void cancelPending(String key, String orderId) {
        try {
            restClient.post().uri("/api/inventory/reservations/cancel")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(toJson(Map.of("orderId", orderId, "idempotencyKey", key)))
                    .retrieve().toBodilessEntity();
        } catch (RestClientException exception) {
            throw new InventoryUnavailableException("Inventory pending cancellation failed; retry cancellation");
        }
    }

    private static String readError(RestClientResponseException ex, String fallback) {
        String body = ex.getResponseBodyAsString();
        if (body != null && !body.isBlank()) {
            return body.length() <= 255 ? body : body.substring(0, 255);
        }
        return fallback;
    }
}
