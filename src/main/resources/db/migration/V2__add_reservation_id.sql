-- Track the inventory reservation created for an order (saga).
ALTER TABLE orders ADD COLUMN reservation_id VARCHAR(128);
