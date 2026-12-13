package com.luxeretail.order.publisher;

import com.luxeretail.order.inventory.HttpInventoryClient;
import com.luxeretail.order.inventory.InventoryProperties;
import tools.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.handler.DefaultTracingObservationHandler;
import io.micrometer.tracing.handler.PropagatingSenderTracingObservationHandler;
import io.micrometer.tracing.otel.bridge.OtelCurrentTraceContext;
import io.micrometer.tracing.otel.bridge.OtelPropagator;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.micrometer.tracing.propagation.Propagator;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SpanProcessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

/** One order must stay on one trace: request, inventory call and the event sent later. */
class OrderTracePropagationTest {
    private static final String RESPONSE = "{}";

    private final List<ReadableSpan> finished = new CopyOnWriteArrayList<>();
    private final SdkTracerProvider provider = SdkTracerProvider.builder().addSpanProcessor(new SpanProcessor() {
        @Override public void onStart(Context parent, ReadWriteSpan span) { }
        @Override public boolean isStartRequired() { return false; }
        @Override public void onEnd(ReadableSpan span) { finished.add(span); }
        @Override public boolean isEndRequired() { return true; }
    }).build();
    private final io.opentelemetry.api.trace.Tracer otel = provider.get("test");
    private final Tracer tracer = new OtelTracer(otel, new OtelCurrentTraceContext(), event -> { });
    private final Propagator propagator = new OtelPropagator(
            ContextPropagators.create(W3CTraceContextPropagator.getInstance()), otel);
    private final ObservationRegistry observations = ObservationRegistry.create();
    private final List<String> received = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private String baseUrl;

    @BeforeEach
    void start() throws Exception {
        observations.observationConfig().observationHandler(new ObservationHandler.FirstMatchingCompositeObservationHandler(
                new PropagatingSenderTracingObservationHandler<>(tracer, propagator),
                new DefaultTracingObservationHandler(tracer)));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            received.add(String.valueOf(exchange.getRequestHeaders().getFirst("traceparent")));
            byte[] body = RESPONSE.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        provider.close();
    }

    @Test
    void inventoryCallCarriesTheOrderRequestTrace() {
        var properties = new InventoryProperties();
        properties.setBaseUrl(baseUrl);
        var inventory = new HttpInventoryClient(properties, new ObjectMapper(), observations);

        var request = Observation.start("order request", observations);
        String traceId;
        try (var scope = request.openScope()) {
            traceId = tracer.currentSpan().context().traceId();
            inventory.release("rsv-1", "cancel");
        } finally {
            request.stop();
        }

        assertEquals(1, received.size());
        assertTrue(received.get(0).contains(traceId), received.get(0));
    }

    @Test
    void storedEventResumesTheRequestTraceWhenPublishedByTheScheduledTask() {
        var trace = new OrderEventTrace(tracer, propagator);
        Span request = tracer.nextSpan().name("order request").start();
        String stored;
        try (var scope = tracer.withSpan(request)) {
            stored = "{\"eventType\": \"OrderCreated\", \"traceparent\": \"" + trace.currentTraceparent() + "\"}";
        }
        request.end();

        var sent = new String[1];
        var task = Observation.start("task publishBatch", observations);
        try (var scope = task.openScope()) {
            trace.publish(stored, traceparent -> sent[0] = traceparent);
        } finally {
            task.stop();
        }

        assertTrue(sent[0].contains(request.context().traceId()), sent[0]);
        var producer = finished.stream().filter(span -> span.getName().equals("order-events publish")).findFirst().orElseThrow();
        assertEquals(request.context().spanId(), producer.getParentSpanContext().getSpanId());
        assertTrue(sent[0].contains(producer.getSpanContext().getSpanId()));
    }

    @Test
    void eventWithoutAStoredTraceIsStillSent() {
        var sent = new java.util.ArrayList<String>();
        new OrderEventTrace(tracer, propagator).publish("{\"eventType\": \"OrderCreated\"}", sent::add);

        assertEquals(java.util.Collections.singletonList(null), sent);
    }
}
