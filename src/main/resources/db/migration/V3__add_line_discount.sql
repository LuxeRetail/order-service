-- Align with the shared LuxeRetail database design:
-- each order line keeps its own discount snapshot alongside the line total.
ALTER TABLE order_items ADD COLUMN line_discount_minor BIGINT NOT NULL DEFAULT 0;

ALTER TABLE order_items
    ADD CONSTRAINT chk_order_items_line_discount CHECK (line_discount_minor >= 0),
    ADD CONSTRAINT chk_order_items_line_total    CHECK (line_total_minor >= 0);
