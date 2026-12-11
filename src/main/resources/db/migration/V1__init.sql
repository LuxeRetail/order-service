-- Order Service schema (PostgreSQL / Amazon RDS in production)
-- Database-per-service: only order-service owns these tables.

-- Human-readable order numbers (LR-2026-001000, ...)
CREATE SEQUENCE order_number_seq START WITH 1000;

-- ---------------------------------------------------------------------------
-- orders
-- ---------------------------------------------------------------------------
CREATE TABLE orders (
    order_id         UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    order_number     VARCHAR(32)   NOT NULL UNIQUE,             -- human readable, e.g. LR-2026-000123
    customer_id      VARCHAR(64)   NOT NULL,                    -- reference to user-service (NO cross-service FK)
    status           VARCHAR(24)   NOT NULL,                    -- PENDING|RESERVED|PAID|CONFIRMED|FAILED|CANCELLED|EXPIRED
    currency         VARCHAR(3)    NOT NULL,
    subtotal_minor   BIGINT        NOT NULL DEFAULT 0,
    discount_minor   BIGINT        NOT NULL DEFAULT 0,
    shipping_minor   BIGINT        NOT NULL DEFAULT 0,
    tax_minor        BIGINT        NOT NULL DEFAULT 0,
    total_minor      BIGINT        NOT NULL DEFAULT 0,
    idempotency_key  VARCHAR(128)  UNIQUE,                      -- client-supplied, dedupes retries on flash sale
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT chk_orders_status   CHECK (status IN ('PENDING','RESERVED','PAID','CONFIRMED','FAILED','CANCELLED','EXPIRED')),
    CONSTRAINT chk_orders_currency CHECK (currency ~ '^[A-Z]{3}$')
);

CREATE INDEX idx_orders_customer ON orders (customer_id);
CREATE INDEX idx_orders_status   ON orders (status);
CREATE INDEX idx_orders_created  ON orders (created_at DESC);

-- ---------------------------------------------------------------------------
-- order_items
-- Snapshot of product data at purchase time (prices/names can change later).
-- ---------------------------------------------------------------------------
CREATE TABLE order_items (
    order_item_id    UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id         UUID          NOT NULL REFERENCES orders (order_id) ON DELETE CASCADE,
    line_no          INTEGER       NOT NULL,
    sku              VARCHAR(64)   NOT NULL,
    product_id       VARCHAR(64),
    product_name     VARCHAR(255)  NOT NULL,
    variant_label    VARCHAR(128),
    unit_price_minor BIGINT        NOT NULL,
    quantity         INTEGER       NOT NULL CHECK (quantity > 0),
    line_total_minor BIGINT        NOT NULL,
    CONSTRAINT uq_order_items_line UNIQUE (order_id, line_no)
);

CREATE INDEX idx_order_items_order ON order_items (order_id);

-- ---------------------------------------------------------------------------
-- order_addresses
-- Snapshot of shipping/billing address at purchase time.
-- ---------------------------------------------------------------------------
CREATE TABLE order_addresses (
    order_address_id UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id         UUID         NOT NULL REFERENCES orders (order_id) ON DELETE CASCADE,
    address_type     VARCHAR(16)  NOT NULL DEFAULT 'SHIPPING',  -- SHIPPING|BILLING
    recipient_name   VARCHAR(150) NOT NULL,
    email            VARCHAR(254),
    phone_e164       VARCHAR(20),
    line_1           VARCHAR(255) NOT NULL,
    line_2           VARCHAR(255),
    city             VARCHAR(120) NOT NULL,
    region           VARCHAR(120),
    postal_code      VARCHAR(20)  NOT NULL,
    country_code     VARCHAR(2)   NOT NULL,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT chk_order_address_type CHECK (address_type IN ('SHIPPING','BILLING')),
    CONSTRAINT uq_order_address_type  UNIQUE (order_id, address_type)
);

-- ---------------------------------------------------------------------------
-- order_status_history
-- Auditable state transitions (PENDING -> RESERVED -> PAID -> CONFIRMED ...).
-- ---------------------------------------------------------------------------
CREATE TABLE order_status_history (
    history_id   BIGSERIAL    PRIMARY KEY,
    order_id     UUID         NOT NULL REFERENCES orders (order_id) ON DELETE CASCADE,
    from_status  VARCHAR(24),
    to_status    VARCHAR(24)  NOT NULL,
    reason       VARCHAR(255),
    changed_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_order_status_history_order ON order_status_history (order_id, changed_at);

-- ---------------------------------------------------------------------------
-- order_outbox
-- Transactional Outbox: written in the SAME transaction as the order.
-- A relay/publisher polls unpublished rows and emits them to the queue (SQS).
-- ---------------------------------------------------------------------------
CREATE TABLE order_outbox (
    event_id       UUID         PRIMARY KEY,
    order_id       UUID         NOT NULL,
    aggregate_type VARCHAR(32)  NOT NULL DEFAULT 'ORDER',
    event_type     VARCHAR(64)  NOT NULL,                       -- OrderCreated|OrderConfirmed|OrderCancelled
    schema_version INTEGER      NOT NULL DEFAULT 1,
    payload        JSONB        NOT NULL,
    occurred_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    published_at   TIMESTAMPTZ,                                 -- NULL = not yet published
    attempt_count  INTEGER      NOT NULL DEFAULT 0,
    last_error     TEXT
);

-- Relay query index: only un-published rows.
CREATE INDEX idx_order_outbox_unpublished
    ON order_outbox (occurred_at)
    WHERE published_at IS NULL;
