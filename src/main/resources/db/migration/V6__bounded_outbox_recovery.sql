ALTER TABLE order_outbox ADD COLUMN parked_at TIMESTAMPTZ;
ALTER TABLE order_outbox ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
CREATE INDEX idx_order_outbox_ready ON order_outbox (next_attempt_at, occurred_at)
    WHERE published_at IS NULL AND parked_at IS NULL;
