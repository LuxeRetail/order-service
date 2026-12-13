package com.luxeretail.order.publisher;

import com.luxeretail.order.config.*;
import com.luxeretail.order.domain.OrderOutbox;
import com.luxeretail.order.repository.OrderOutboxRepository;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class OutboxPublisherTest {
    @Test void exhaustedEventIsRetainedForExplicitRecovery() {
        var repository = mock(OrderOutboxRepository.class); var sqs = mock(SqsClient.class);
        var event = new OrderOutbox(); event.setAttemptCount(19);
        when(repository.findReady(any(), any())).thenReturn(List.of(event));
        when(sqs.getQueueUrl(any(Consumer.class))).thenThrow(SqsException.builder().statusCode(503).build());
        new OrderOutboxPublisher(repository, sqs, new AwsSqsProperties(), new OutboxPublisherProperties(),
                new OrderEventTrace(io.micrometer.tracing.Tracer.NOOP, io.micrometer.tracing.propagation.Propagator.NOOP)).publishBatch();
        assertEquals(20, event.getAttemptCount()); assertNotNull(event.getParkedAt());
        assertNull(event.getPublishedAt()); assertNull(event.getNextAttemptAt());
        verify(repository).save(event);
    }
    @Test void queueLookupFailureAlsoPersistsRetrySchedule() {
        var repository = mock(OrderOutboxRepository.class); var sqs = mock(SqsClient.class);
        var event = new OrderOutbox();
        when(repository.findReady(any(), any())).thenReturn(List.of(event));
        when(sqs.getQueueUrl(any(Consumer.class))).thenThrow(SqsException.builder().statusCode(503).build());
        new OrderOutboxPublisher(repository, sqs, new AwsSqsProperties(), new OutboxPublisherProperties(),
                new OrderEventTrace(io.micrometer.tracing.Tracer.NOOP, io.micrometer.tracing.propagation.Propagator.NOOP)).publishBatch();
        assertNull(event.getPublishedAt());
        assertEquals(1, event.getAttemptCount());
        assertTrue(event.getNextAttemptAt().isAfter(Instant.now()));
        verify(repository).save(event);
        verify(sqs, never()).sendMessage(any(Consumer.class));
    }
    @Test void brokerFailureKeepsUnpublishedEventWithRetryScheduleThenRecovers() {
        var repository = mock(OrderOutboxRepository.class); var sqs = mock(SqsClient.class);
        var event = new OrderOutbox(); event.setOrderId(UUID.randomUUID()); event.setEventType("OrderCreated"); event.setPayload("{}");
        when(repository.findReady(any(), any())).thenReturn(List.of(event));
        when(sqs.getQueueUrl(any(Consumer.class))).thenReturn(GetQueueUrlResponse.builder().queueUrl("http://queue").build());
        when(sqs.sendMessage(any(Consumer.class))).thenThrow(SqsException.builder().statusCode(503).message("unavailable").build());
        var publisher = new OrderOutboxPublisher(repository, sqs, new AwsSqsProperties(), new OutboxPublisherProperties(),
                new OrderEventTrace(io.micrometer.tracing.Tracer.NOOP, io.micrometer.tracing.propagation.Propagator.NOOP));
        publisher.publishBatch();
        assertNull(event.getPublishedAt()); assertEquals(1, event.getAttemptCount());
        assertTrue(event.getNextAttemptAt().isAfter(Instant.now())); assertNotNull(event.getLastError());
        when(sqs.sendMessage(any(Consumer.class))).thenReturn(SendMessageResponse.builder().messageId("sent").build());
        publisher.publishBatch();
        assertNotNull(event.getPublishedAt()); assertNull(event.getNextAttemptAt()); assertNull(event.getLastError());
        verify(repository, times(2)).save(event);
    }
}
