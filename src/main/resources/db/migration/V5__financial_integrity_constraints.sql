-- Preserve all existing records. Invalid legacy data aborts this transaction;
-- operators must investigate and forward-correct it rather than silently rewrite it.
ALTER TABLE orders ADD CONSTRAINT chk_orders_nonnegative_amounts CHECK (
    subtotal_minor >= 0 AND discount_minor >= 0 AND shipping_minor >= 0
    AND tax_minor >= 0 AND total_minor >= 0
) NOT VALID;
ALTER TABLE order_items ADD CONSTRAINT chk_order_items_amounts CHECK (
    unit_price_minor >= 0 AND line_discount_minor >= 0 AND line_total_minor >= 0
    AND line_total_minor::numeric = unit_price_minor::numeric * quantity - line_discount_minor
) NOT VALID;
ALTER TABLE order_outbox ADD CONSTRAINT chk_outbox_attempts CHECK (attempt_count >= 0) NOT VALID;
ALTER TABLE orders VALIDATE CONSTRAINT chk_orders_nonnegative_amounts;
ALTER TABLE order_items VALIDATE CONSTRAINT chk_order_items_amounts;
ALTER TABLE order_outbox VALIDATE CONSTRAINT chk_outbox_attempts;
