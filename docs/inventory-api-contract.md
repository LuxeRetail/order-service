# Inventory reservation API contract (for the inventory-service owner)

The order-service calls these two endpoints when `INVENTORY_MODE=http`.
Both are internal service-to-service calls (not exposed through the public API gateway).

Base URL: `http://inventory-service:8083` (local Docker network)

## 1. Reserve stock

`POST /api/inventory/reservations`

Request:

```json
{
  "orderId": "fc466fc2-8da0-47e9-b62f-fb551de132a9",
  "idempotencyKey": "idem-001",
  "items": [
    { "sku": "SKU1", "quantity": 2 }
  ]
}
```

Success `201 Created` (or `200 OK` for an idempotent replay):

```json
{
  "reservationId": "rsv-9f1c...",
  "status": "RESERVED"
}
```

Errors:

| Status | Meaning | Order-service behaviour |
|---|---|---|
| `409 Conflict` | Not enough stock | Marks the order `FAILED`, returns 409 to the caller |
| `5xx` / timeout | Inventory unavailable | Order stays `PENDING`, returns 503 to the caller; retry allowed |

### Idempotency (important)

`idempotencyKey` is stable for a given order: it is the caller's `Idempotency-Key`
header when supplied, otherwise `order-<orderId>`. The inventory service **must**
dedupe on this value and return the original `reservationId` on a replay.
Otherwise a network retry can double-reserve stock.

## 2. Release (compensation)

`POST /api/inventory/reservations/{reservationId}/release`

Request:

```json
{ "reason": "order cancelled" }
```

Response: `204 No Content` (any 2xx works).

The order-service treats release as best-effort and only calls it when it has a
`reservationId`; reservations should also have a TTL (e.g. 15 minutes) as a safety net.

## Data the inventory service should keep

| Field | Notes |
|---|---|
| `reservation_id` | returned to the order-service |
| `idempotency_key` | unique, used for dedupe |
| `order_id` | for traceability |
| `items` | sku + quantity |
| `status` | `RESERVED`, `RELEASED`, `EXPIRED` |
| `expires_at` | reservation TTL |

If you use DynamoDB: partition key `pk = RESERVATION#<id>` with a GSI on
`idempotency_key`, or a separate item `IDEMPOTENCY#<key>` written in the same
`TransactWriteItems` call as the stock decrement (conditional update on
`available >= quantity`).
