package com.luxeretail.order.publisher;

import com.luxeretail.order.config.AwsSqsProperties;
import com.luxeretail.order.config.OutboxPublisherProperties;
import com.luxeretail.order.domain.OrderOutbox;
import com.luxeretail.order.repository.OrderOutboxRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.MessageAttributeValue;
import software.amazon.awssdk.services.sqs.model.QueueDoesNotExistException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Polls the transactional outbox and publishes un-published events to SQS.
 * <p>
 * This is the "relay" half of the Transactional Outbox pattern: the order write
 * and the event write happen atomically in the database, and this job makes sure
 * every committed event eventually reaches the queue (at-least-once delivery).
 */
@Component
public class OrderOutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OrderOutboxPublisher.class);

    private final OrderOutboxRepository outboxRepository;
    private final SqsClient sqsClient;
    private final AwsSqsProperties awsProperties;
    private final OutboxPublisherProperties publisherProperties;

    private final OrderEventTrace eventTrace;

    private volatile String cachedQueueUrl;
    private volatile boolean failureLogged;

    public OrderOutboxPublisher(OrderOutboxRepository outboxRepository,
                                SqsClient sqsClient,
                                AwsSqsProperties awsProperties,
                                OutboxPublisherProperties publisherProperties,
                                OrderEventTrace eventTrace) {
        this.eventTrace = eventTrace;
        this.outboxRepository = outboxRepository;
        this.sqsClient = sqsClient;
        this.awsProperties = awsProperties;
        this.publisherProperties = publisherProperties;
    }

    @Scheduled(fixedDelayString = "${app.outbox.publisher.fixed-delay-ms:2000}")
    public void publishBatch() {
        if (!publisherProperties.isEnabled()) {
            return;
        }

        List<OrderOutbox> batch = outboxRepository.findReady(Instant.now(), org.springframework.data.domain.PageRequest.of(0, 100));
        if (batch.isEmpty()) {
            return;
        }

        final String queueUrl;
        try {
            queueUrl = resolveQueueUrl();
            failureLogged = false;
        } catch (Exception ex) {
            for (OrderOutbox event : batch) { recordFailure(event, ex); }
            if (!failureLogged) {
                log.warn("Outbox publisher cannot reach SQS ({}): {}", awsProperties.getSqs().getEndpoint(), ex.getMessage());
                failureLogged = true;
            }
            return;
        }

        for (OrderOutbox event : batch) {
            publishOne(event, queueUrl);
        }
    }

    private void publishOne(OrderOutbox event, String queueUrl) {
        try {
            eventTrace.publish(event.getPayload(), traceparent -> {
                Map<String, MessageAttributeValue> attributes = messageAttributes(event);
                if (traceparent != null) {
                    attributes.put(OrderEventTrace.TRACEPARENT, stringAttribute(traceparent));
                }
                sqsClient.sendMessage(builder -> builder
                        .queueUrl(queueUrl)
                        .messageBody(event.getPayload())
                        .messageAttributes(attributes));
            });

            event.setPublishedAt(Instant.now());
            event.setLastError(null);
            event.setNextAttemptAt(null);
            outboxRepository.save(event);

            log.info("Published outbox event {} (type={}, order={})",
                    event.getEventId(), event.getEventType(), event.getOrderId());
        } catch (Exception ex) {
            recordFailure(event, ex);
            if (ex instanceof QueueDoesNotExistException) { cachedQueueUrl = null; }
            log.warn("Failed to publish outbox event {}: {}", event.getEventId(), ex.getMessage());
        }
    }

    private void recordFailure(OrderOutbox event, Exception failure) {
        event.setAttemptCount(event.getAttemptCount() + 1);
        long bound = Math.min(300L, 1L << Math.min(9, event.getAttemptCount()));
        long delay = java.util.concurrent.ThreadLocalRandom.current().nextLong(Math.max(1, bound / 2), bound + 1);
        event.setNextAttemptAt(Instant.now().plusSeconds(delay));
        event.setLastError(truncate(failure.getMessage()));
        if (event.getAttemptCount() >= 20) {
            event.setParkedAt(Instant.now());
            event.setNextAttemptAt(null);
            log.error("Outbox event {} parked after {} attempts; operator recovery required", event.getEventId(), event.getAttemptCount());
        }
        outboxRepository.save(event);
    }

    private Map<String, MessageAttributeValue> messageAttributes(OrderOutbox event) {
        Map<String, MessageAttributeValue> attributes = new LinkedHashMap<>();
        attributes.put("eventId", stringAttribute(event.getEventId().toString()));
        attributes.put("eventType", stringAttribute(event.getEventType()));
        attributes.put("orderId", stringAttribute(event.getOrderId().toString()));
        attributes.put("schemaVersion", stringAttribute(Integer.toString(event.getSchemaVersion())));
        attributes.put("correlationId", stringAttribute(event.getOrderId().toString()));
        return attributes;
    }

    private static MessageAttributeValue stringAttribute(String value) {
        return MessageAttributeValue.builder().dataType("String").stringValue(value).build();
    }

    private String resolveQueueUrl() {
        if (cachedQueueUrl != null) {
            return cachedQueueUrl;
        }
        synchronized (this) {
            if (cachedQueueUrl != null) {
                return cachedQueueUrl;
            }
            String queueName = awsProperties.getSqs().getQueueName();
            String url;
            try {
                url = sqsClient.getQueueUrl(builder -> builder.queueName(queueName)).queueUrl();
            } catch (QueueDoesNotExistException ex) {
                url = sqsClient.createQueue(builder -> builder.queueName(queueName)).queueUrl();
                log.info("Created SQS queue '{}' at {}", queueName, url);
            }
            cachedQueueUrl = url;
            return url;
        }
    }

    private static String truncate(String value) {
        if (value == null) {
            return null;
        }
        return value.length() <= 1000 ? value : value.substring(0, 1000);
    }
}
