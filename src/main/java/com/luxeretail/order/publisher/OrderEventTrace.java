package com.luxeretail.order.publisher;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Keeps an order event on the trace of the request that raised it. The event waits
 * in the outbox and is sent later by a scheduled task, so the W3C traceparent is
 * stored in the event envelope and resumed at publish time.
 */
@Component
public class OrderEventTrace {

    public static final String TRACEPARENT = "traceparent";

    private static final Pattern STORED = Pattern.compile(
            "\"traceparent\"\\s*:\\s*\"(00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2})\"");

    private final Tracer tracer;
    private final Propagator propagator;

    @Autowired
    public OrderEventTrace(ObjectProvider<Tracer> tracer, ObjectProvider<Propagator> propagator) {
        this(tracer.getIfAvailable(() -> Tracer.NOOP), propagator.getIfAvailable(() -> Propagator.NOOP));
    }

    OrderEventTrace(Tracer tracer, Propagator propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
    }

    /** The traceparent of the request in progress, or null when it is not traced. */
    public String currentTraceparent() {
        Span span = tracer.currentSpan();
        return span == null ? null : traceparentOf(span);
    }

    /** Sends a stored event, handing the sender the traceparent to put on the message. */
    void publish(String payload, Consumer<String> send) {
        var stored = payload == null ? null : STORED.matcher(payload);
        if (stored == null || !stored.find()) {
            send.accept(null);
            return;
        }
        Map<String, String> carrier = Map.of(TRACEPARENT, stored.group(1));
        Span span = propagator.extract(carrier, (map, key) -> map.get(key))
                .name("order-events publish")
                .kind(Span.Kind.PRODUCER)
                .start();
        try (var scope = tracer.withSpan(span)) {
            send.accept(traceparentOf(span));
        } catch (RuntimeException failure) {
            span.error(failure);
            throw failure;
        } finally {
            span.end();
        }
    }

    private String traceparentOf(Span span) {
        Map<String, String> carrier = new HashMap<>();
        propagator.inject(span.context(), carrier, Map::put);
        return carrier.get(TRACEPARENT);
    }
}
