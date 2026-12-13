package com.luxeretail.order.customer;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class ServiceTokenProviderTest {
    HttpServer server;
    String url, authorization, form;
    String body = "{\"access_token\":\"first\",\"expires_in\":120,\"token_type\":\"Bearer\"}";
    int status = 200;
    AtomicInteger requests = new AtomicInteger();
    MutableClock clock = new MutableClock();

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/oauth2/token", exchange -> {
            requests.incrementAndGet();
            authorization = exchange.getRequestHeaders().getFirst("Authorization");
            form = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        url = "http://127.0.0.1:" + server.getAddress().getPort() + "/oauth2/token";
    }
    @AfterEach void stop() { server.stop(0); }

    @Test void cachesAndRefreshesBeforeExpiry() {
        var tokens = provider();
        assertEquals("first", tokens.token());
        assertEquals("first", tokens.token());
        assertEquals(1, requests.get());
        assertTrue(authorization.startsWith("Basic "));
        assertTrue(form.contains("grant_type=client_credentials"));
        assertTrue(form.contains("scope=users%2Fread"));
        clock.now = clock.now.plusSeconds(109);
        body = "{\"access_token\":\"second\",\"expires_in\":120,\"token_type\":\"Bearer\"}";
        assertEquals("second", tokens.token());
        assertEquals(2, requests.get());
    }

    @Test void failedRefreshNeverReturnsExpiredTokenOrLeaksResponse() {
        var tokens = provider();
        tokens.token();
        clock.now = clock.now.plusSeconds(121);
        status = 401;
        body = "{\"error\":\"sensitive-response\"}";
        var failure = assertThrows(ResponseStatusException.class, tokens::token);
        assertEquals(503, failure.getStatusCode().value());
        assertFalse(failure.toString().contains("sensitive-response"));
        assertNull(failure.getCause());
    }

    @Test void rejectsMalformedTokenAndMissingConfiguration() {
        body = "{\"access_token\":\"bad\",\"expires_in\":0,\"token_type\":\"Bearer\"}";
        assertThrows(ResponseStatusException.class, () -> provider().token());
        assertThrows(ResponseStatusException.class,
                () -> new ServiceTokenProvider("", "", "", "", "").token());
        assertEquals("local-token", new ServiceTokenProvider("local-token", "", "", "", "").token());
    }

    private ServiceTokenProvider provider() {
        return new ServiceTokenProvider("", url, "client", "secret", "users/read", clock);
    }
    static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return now; }
    }
}
