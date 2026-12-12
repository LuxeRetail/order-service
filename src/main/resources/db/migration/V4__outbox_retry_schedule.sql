-- Retry broker outages without discarding events or hammering the queue.
ALTER TABLE order_outbox ADD COLUMN next_attempt_at TIMESTAMPTZ;
CREATE INDEX idx_order_outbox_retry ON order_outbox (next_attempt_at, occurred_at)
    WHERE published_at IS NULL;
