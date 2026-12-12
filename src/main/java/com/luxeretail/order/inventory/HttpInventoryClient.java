package com.luxeretail.order.inventory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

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
 *
 * POST /api/inventory/reservations/cancel
 *   { "orderId": "...", "idempotencyKey": "..." }
 * </pre>
 *
 * <p>When {@code app.inventory.signing.enabled=true} every request is signed with
 * SigV4 ({@link InventoryRequestSigner}) for the API Gateway inventory endpoint.
 * The same code path is used locally without signing.</p>
 */
@Component
@ConditionalOnProperty(prefix = "app.inventory", name = "mode", havingValue = "http", matchIfMissing = true)
public class HttpInventoryClient implements InventoryClient {

    private static final Logger log = LoggerFactory.getLogger(HttpInventoryClient.class);
    private static final int CONNECT_TIMEOUT_MS = 2_000;
    private static final int READ_TIMEOUT_MS = 5_000;
    private static final String RESERVATION_ID = "rsv-[0-9a-f]{64}";

    /** Headers the JDK HTTP client sets itself and refuses to let callers override. */
    private static final Set<String> JDK_MANAGED_HEADERS =
            Set.of("host", "connection", "content-length", "expect", "upgrade");

    /** Inventory answers that mean "your request/stock is the problem", not "retry later". */
    private static final Set<Integer> RESERVATION_REJECTIONS = Set.of(400, 404, 409, 422);

    private final HttpClient httpClient;
    private final URI baseUri;
    private final String basePath;
    private final ObjectMapper objectMapper;
    private final InventoryRequestSigner signer;
    private final com.luxeretail.order.customer.ServiceTokenProvider tokens;

    @Autowired
    public HttpInventoryClient(InventoryProperties properties,
                               ObjectMapper objectMapper,
                               InventoryRequestSigner signer,
                               com.luxeretail.order.customer.ServiceTokenProvider tokens) {
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(CONNECT_TIMEOUT_MS))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.baseUri = URI.create(properties.getBaseUrl());
        this.basePath = trimTrailingSlash(baseUri.getRawPath());
        this.objectMapper = objectMapper;
        this.signer = signer;
        this.tokens = tokens;

        log.info("Inventory HTTP client -> {} (sigv4={})", this.baseUri,
                signer.isEnabled() ? properties.getSigning().getRegion() + "/" + properties.getSigning().getService() : "off");
    }

    /** Convenience for tests and callers that do not exercise signing or authentication. */
    public HttpInventoryClient(InventoryProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, new InventoryRequestSigner(properties),
                com.luxeretail.order.customer.ServiceTokenProvider.fixed(""));
    }

    /** Convenience for tests that exercise signing with a fixed (usually empty) token. */
    public HttpInventoryClient(InventoryProperties properties, ObjectMapper objectMapper,
                               InventoryRequestSigner signer) {
        this(properties, objectMapper, signer, com.luxeretail.order.customer.ServiceTokenProvider.fixed(""));
    }

    @Override
    public ReservationResult reserve(String idempotencyKey, String orderId, List<ReserveLine> lines) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("orderId", orderId);
        payload.put("idempotencyKey", idempotencyKey);
        payload.put("items", lines);

        HttpResponse<String> response = exchange("POST", "/api/inventory/reservations", toJson(payload));
        int status = response.statusCode();

        if (status >= 200 && status < 300) {
            ReservationResult result;
            try {
                result = objectMapper.readValue(response.body(), ReservationResult.class);
            } catch (JsonProcessingException ex) {
                throw new InventoryUnavailableException("inventory returned an unreadable reservation response");
            }
            if (result == null || result.reservationId() == null
                    || !result.reservationId().matches(RESERVATION_ID)
                    || !"RESERVED".equals(result.status())) {
                throw new InventoryUnavailableException("inventory returned an empty reservation response");
            }
            return result;
        }

        if (RESERVATION_REJECTIONS.contains(status)) {
            throw new InventoryReservationException(readError(response, "insufficient stock"));
        }
        throw new InventoryUnavailableException("inventory responded " + status);
    }

    @Override
    public void release(String reservationId, String reason) {
        HttpResponse<String> response;
        try {
            response = exchange("POST",
                    "/api/inventory/reservations/" + reservationId + "/release",
                    toJson(Map.of("reason", reason == null ? "" : reason)));
        } catch (InventoryUnavailableException ex) {
            throw new InventoryUnavailableException("Inventory release failed; retry cancellation");
        }
        if (response.statusCode() >= 300) {
            log.warn("Release of reservation {} answered {}: {}",
                    reservationId, response.statusCode(), readError(response, "no detail"));
            // Keep Order RESERVED; a later cancel retries Inventory's idempotent release.
            throw new InventoryUnavailableException("Inventory release failed; retry cancellation");
        }
        log.info("Released inventory reservation {}", reservationId);
    }

    @Override
    public void cancelPending(String idempotencyKey, String orderId) {
        HttpResponse<String> response;
        try {
            response = exchange("POST", "/api/inventory/reservations/cancel",
                    toJson(Map.of("orderId", orderId, "idempotencyKey", idempotencyKey)));
        } catch (InventoryUnavailableException ex) {
            throw new InventoryUnavailableException("Inventory pending cancellation failed; retry cancellation");
        }
        if (response.statusCode() >= 300) {
            throw new InventoryUnavailableException("Inventory pending cancellation failed; retry cancellation");
        }
    }

    private HttpResponse<String> exchange(String method, String path, byte[] body) {
        URI uri = endpoint(path);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("Accept", "application/json");
        // Direct (non-SigV4) calls still need the service identity for inbound auth.
        if (!signer.isEnabled() && tokens.configured()) {
            try {
                headers.put("Authorization", "Bearer " + tokens.token());
            } catch (IllegalStateException unavailable) {
                throw new InventoryUnavailableException("inventory service authentication is unavailable");
            }
        }

        Map<String, String> signedHeaders;
        try {
            signedHeaders = signer.sign(method, uri, headers, body);
        } catch (RuntimeException ex) {
            // Never include header values or credentials in the message.
            throw new InventoryUnavailableException(
                    "failed to sign inventory request: " + ex.getClass().getSimpleName());
        }

        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMillis(READ_TIMEOUT_MS))
                .method(method, body.length == 0
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofByteArray(body));
        signedHeaders.forEach((name, value) -> {
            if (!JDK_MANAGED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                builder.header(name, value);
            }
        });

        try {
            return httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException ex) {
            throw new InventoryUnavailableException("inventory service unreachable: " + ex.getMessage());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new InventoryUnavailableException("inventory call interrupted");
        }
    }

    /**
     * Joins the configured base URL (which may carry an API Gateway stage, e.g.
     * {@code https://host/prod}) with the contract path, without dropping the stage.
     */
    URI endpoint(String path) {
        String authority = baseUri.getRawAuthority();
        if (authority == null || baseUri.getScheme() == null) {
            throw new InventoryUnavailableException("app.inventory.base-url is not an absolute URL");
        }
        return URI.create(baseUri.getScheme() + "://" + authority + basePath + path);
    }

    private byte[] toJson(Object payload) {
        try {
            // A byte[] body lets the client send Content-Length instead of chunked
            // encoding, and gives the signer the exact bytes it hashes.
            return objectMapper.writeValueAsBytes(payload);
        } catch (JsonProcessingException ex) {
            throw new InventoryUnavailableException("failed to serialize inventory request: " + ex.getMessage());
        }
    }

    private static String readError(HttpResponse<String> response, String fallback) {
        String body = response.body();
        if (body != null && !body.isBlank()) {
            return body.length() <= 255 ? body : body.substring(0, 255);
        }
        return fallback;
    }

    private static String trimTrailingSlash(String path) {
        if (path == null || path.isEmpty() || "/".equals(path)) {
            return "";
        }
        return path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
    }
}
