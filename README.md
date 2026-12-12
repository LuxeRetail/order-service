# order-service

Order Service for the **LuxeRetail Flash Sale** project (OUSL Cloud Computing — Case Study 4).

Spring Boot 3.5 · Java 17 · PostgreSQL · Flyway · JPA · AWS SDK v2 (SQS) · Transactional Outbox · Saga orchestration

## What it does

- Creates orders idempotently (`Idempotency-Key` header) so retries never double-charge or duplicate.
- Reserves stock in the inventory service (saga step) and moves the order
  `PENDING → RESERVED`, or `PENDING → FAILED` when stock is rejected.
- Writes **every** domain event to an outbox table in the same DB transaction as the
  order/status change; a scheduled publisher relays them to **SQS** (ElasticMQ locally)
  with at-least-once delivery.
- Returns consistent JSON errors for every failure (no whitelabel HTML pages).

```
POST /api/orders
   │
   ├─ TX #1: INSERT orders + order_items + outbox(OrderCreated)      ← atomic
   │
   ├─ HTTP → inventory-service: POST /api/inventory/reservations      ← no DB TX open
   │        ├─ success → TX #2: status=RESERVED + outbox(OrderReserved)
   │        ├─ 409     → TX #2: status=FAILED   + outbox(OrderReservationFailed) → API 409
   │        └─ 5xx/down→ order stays PENDING, API 503 (retry allowed)
   │
   ├─ cancel: POST /api/orders/{id}/cancel
   │        ├─ RESERVED → release reservation (compensation) → status=CANCELLED + outbox(OrderCancelled)
   │        └─ PENDING  → status=CANCELLED + outbox(OrderCancelled)
   │
   └─ @Scheduled outbox publisher → SQS `order-events` → published_at = now()
```

## API

| Method | Path | Notes |
|---|---|---|
| `POST` | `/api/orders` | Requires `X-Customer-Id`. Optional `Idempotency-Key`. `201` new / `200` replay |
| `GET` | `/api/orders/{orderId}` | Single order (`404` if missing) |
| `GET` | `/api/orders?customerId=...` | Customer's orders; without the param returns the 50 newest |
| `POST` | `/api/orders/{orderId}/reserve` | Retry stock reservation while the order is `PENDING`; no-op otherwise |
| `POST` | `/api/orders/{orderId}/cancel?reason=...` | Cancels `PENDING`/`RESERVED`, releases the reservation (compensation) |
| `GET` | `/actuator/health` | Health probe |

Statuses: `PENDING → RESERVED → PAID → CONFIRMED`, failure paths `FAILED / CANCELLED / EXPIRED`.

### Create order (PowerShell)

```powershell
$h = @{ "X-Customer-Id" = "cust-123"; "Idempotency-Key" = "idem-001" }
$b = '{"currency":"USD","items":[{"sku":"SKU1","productName":"Shoe","unitPriceMinor":1000,"quantity":2}],"shippingAddress":{"recipientName":"Nimal","line1":"12 Galle Rd","city":"Colombo","postalCode":"00100","countryCode":"LK"}}'
Invoke-RestMethod -Uri "http://localhost:8080/api/orders" -Method Post -Headers $h -ContentType "application/json" -Body $b | ConvertTo-Json -Depth 5
```

Expect `"status": "RESERVED"` (stub inventory) and an event in the queue.

## Configuration

| Env var | Default | Purpose |
|---|---|---|
| `SPRING_DATASOURCE_URL` | `jdbc:postgresql://localhost:5432/orders` | Postgres |
| `SPRING_DATASOURCE_USERNAME` / `PASSWORD` | `luxeretail` / `local-orders` | DB credentials |
| `AWS_REGION` | `us-east-1` | SQS region |
| `AWS_SQS_ENDPOINT` | `http://localhost:9324` | ElasticMQ locally; **empty on AWS** |
| `AWS_SQS_ORDER_QUEUE` | `order-events` | Outbox queue name |
| `OUTBOX_PUBLISHER_ENABLED` | `true` | Toggle the relay job |
| `INVENTORY_MODE` | `stub` | `stub` (fake) or `http` (real inventory-service) |
| `INVENTORY_BASE_URL` | `http://localhost:8083` | Inventory service base URL (may include an API Gateway stage) |
| `INVENTORY_SIGNING_ENABLED` | `false` | Sign inventory calls with AWS SigV4 (for the deployed execute-api URL) |
| `INVENTORY_SIGNING_REGION` | `ap-southeast-2` | SigV4 region |
| `INVENTORY_SIGNING_SERVICE` | `execute-api` | SigV4 service name |
| `AWS_ACCESS_KEY_ID` / `AWS_SECRET_ACCESS_KEY` / `AWS_SESSION_TOKEN` | *(empty)* | Optional static/temporary credentials; empty means the AWS default chain (task role) |
| `INVENTORY_STUB_REJECT_SKU` | *(empty)* | Simulate "sold out" for one SKU in stub mode |

Flyway owns the schema (`db/migration/V1__init.sql`, `V2__add_reservation_id.sql`);
Hibernate runs with `ddl-auto: validate`.

## Shared schema alignment

The group design lists the order schema as `orders`, `order_items`, `order_addresses` and
`order_outbox` in PostgreSQL. This service matches it, with these mappings/extras:

| Shared design | Here |
|---|---|
| `orders.request_id` | `orders.idempotency_key` (unique, from the `Idempotency-Key` header) |
| `orders.currency char(3)` | `varchar(3)` + `CHECK` (avoids CHAR padding surprises) |
| `order_items.line_discount_minor` | Added in `V3__add_line_discount.sql` |
| `order_addresses.phone` | `phone_e164` (+ optional `email`) |
| — | extras: `order_number`, `reservation_id`, `order_status_history`, outbox `aggregate_type` / `last_error` |

Money math: `line_total = unit_price × quantity − line_discount`;
`subtotal = Σ(unit_price × quantity)`;
`total = subtotal − Σ(line discounts) − order discount + shipping + tax` (never negative).

## Run locally

From `infrastructure-service/` (starts Postgres, ElasticMQ, gateway and all services):

```bat
docker compose up --build -d
docker compose logs -f order-service
```

Reset the database once if the postgres volume predates the current schema:

```bat
docker compose down -v
docker compose up --build -d
```

Inspect the outbox and the queue:

```bat
docker compose exec postgres psql -U luxeretail -d orders -c "select order_number, status, reservation_id from orders;"
docker compose exec postgres psql -U luxeretail -d orders -c "select order_number, event_type, published_at from order_outbox;"
python ..\infrastructure-service\tools\queue-peek.py
python ..\infrastructure-service\tools\queue-peek.py --drain
```

## Test with Postman (from your laptop)

Everything can be tested against the gateway on `http://localhost:8080` — no Java/Maven needed.

1. **Start the stack** (Docker Desktop must be running), in CMD:

   ```bat
   cd C:\Users\CHAMA COMPUTERS\Desktop\LuxeRetail\infrastructure-service
   docker compose up -d
   docker compose ps
   ```

   Wait until the containers are `Up` (postgres `healthy`). The first build takes a few minutes.

2. **Import into Postman** (File → Import) from the local workspace
   (the collection is kept **locally only** and is not committed to git):
   - `order-service/postman/OrderService.postman_collection.json`
   - `order-service/postman/OrderService.local.postman_environment.json`

   Then pick **"LuxeRetail Order Service - Local"** in the environment dropdown (top-right).

3. **Run in this order**:
   1. `Health (via gateway)` → `200 {"status":"UP"}`
   2. `Create order` → `201`, `RESERVED` (saves the order id automatically)
   3. `Replay same request` → `200`, **same order id** (idempotency)
   4. `Get order by id` → `200`
   5. `List my orders` → `200` array

   > The collection stores the created order in `currentOrderId` / `currentIdempotencyKey`
   > collection variables. Re-import the collection if you still have an older copy.

4. **Failure demos** (each request has its expected result in the description):
   - `Validation error` → `400 VALIDATION_FAILED`
   - `Missing X-Customer-Id` → `400`
   - `Unknown order` → `404 ORDER_NOT_FOUND`
   - `Sold out` → `409 INVENTORY_RESERVATION_REJECTED` (needs `SKU2` mode, below)
   - `Inventory down` → `503 INVENTORY_UNAVAILABLE` (needs `http` mode, below)
   - `Line discount too large` → `400 BAD_REQUEST`

5. **Lifecycle**: `Retry reservation` (only acts on PENDING) → `Cancel order` → `CANCELLED` → `Cancel again` → `200`.

### Automated check with Newman (optional, good viva evidence)

With the stack running, this runs the happy path + lifecycle and prints the assertions:

```bat
cd C:\Users\CHAMA COMPUTERS\Desktop\LuxeRetail\order-service\postman
npx --yes newman run OrderService.postman_collection.json -e OrderService.local.postman_environment.json --folder "1. Happy path" --folder "3. Lifecycle"
```

Expected tail: `requests: 8`, `assertions: 19`, `failed: 0`.

### Sold-out demo (CMD)

```bat
cd C:\Users\CHAMA COMPUTERS\Desktop\LuxeRetail\infrastructure-service
set INVENTORY_STUB_REJECT_SKU=SKU2
docker compose up -d --force-recreate order-service
```

Now `Sold out` returns `409` and the order is `FAILED`. Reset afterwards:

```bat
set INVENTORY_STUB_REJECT_SKU=
docker compose up -d --force-recreate order-service
```

### Inventory-down demo (CMD)

```bat
set INVENTORY_MODE=http
set INVENTORY_BASE_URL=http://127.0.0.1:59999
docker compose up -d --force-recreate order-service
```

Orders now return `503` and stay `PENDING` (retry with `Retry reservation` after restoring stub mode):

```bat
set INVENTORY_MODE=stub
docker compose up -d --force-recreate order-service
```

> The real inventory service does **not** implement this service's reservation contract yet, so keep
> `INVENTORY_MODE=stub` for demos. `baseUrl` can also be `http://localhost:8084` to bypass the gateway.

## Demo: failure + compensation

```bat
docker compose up -d --build order-service
```

1. Set `INVENTORY_STUB_REJECT_SKU=SKU2` for the order-service container.
2. Create an order with `"sku": "SKU2"` → API returns `409 INVENTORY_RESERVATION_REJECTED`,
   the order is `FAILED`, and `OrderReservationFailed` is published.
3. Remove the env var, rebuild, create an order with `SKU2` → `RESERVED`.

To go end-to-end with the real inventory service, set `INVENTORY_MODE=http`
(the contract it must implement is in [`docs/inventory-api-contract.md`](docs/inventory-api-contract.md)).

### Calling the deployed inventory (API Gateway + SigV4)

The inventory API in AWS is fronted by an HTTP API Gateway route with
`AuthorizationType: AWS_IAM`, so every request must be signed with SigV4
(`execute-api`, `ap-southeast-2`). Signing is off by default; enable it and point
the client at the deployed URL:

```bat
set INVENTORY_MODE=http
set INVENTORY_BASE_URL=https://<api-id>.execute-api.ap-southeast-2.amazonaws.com
set INVENTORY_SIGNING_ENABLED=true
set INVENTORY_SIGNING_REGION=ap-southeast-2
set INVENTORY_SIGNING_SERVICE=execute-api
```

`InventoryRequestSigner` uses the AWS SDK `Aws4Signer` with the default credential
chain, and signs the exact method, URL, headers and body bytes. `INVENTORY_BASE_URL`
may include a stage (`https://host/prod`); the stage is preserved when the contract
path is appended. The caller needs `execute-api:Invoke` on the inventory routes.

Temporary credentials for a local test (they expire, never commit them):

```bat
set AWS_ACCESS_KEY_ID=ASIA...
set AWS_SECRET_ACCESS_KEY=...
set AWS_SESSION_TOKEN=...
```

Then verify the signer alone against AWS:

```bat
set INVENTORY_LIVE_SMOKE=true
set INVENTORY_LIVE_URL=https://<api-id>.execute-api.ap-southeast-2.amazonaws.com
mvn -Dtest=LiveInventorySigningTest test
```

## Tests

```bat
docker build -t order-service-test .
```

The Docker build runs `mvn package`, which executes the unit tests
(`OrderServiceTest`: happy path, idempotent replay, 409 compensation, 503/retry, retry endpoint,
cancel + release, no-op cancel, invalid cancel; `InventoryRequestSignerTest`: SigV4 scope, signed
host, payload coverage, disabled mode; `HttpInventoryClientTest`: base URL/stage join).

`LiveInventorySigningTest` is skipped by default and only runs with
`INVENTORY_LIVE_SMOKE=true` plus real credentials, so CI never needs AWS access.

## AWS deployment notes

- Replace `AWS_SQS_ENDPOINT` with an empty value; the SDK then uses the regional endpoint and the
  task/instance IAM role (no static keys).
- Leave `AWS_ACCESS_KEY_ID`/`AWS_SECRET_ACCESS_KEY` empty on AWS: `SqsConfig` and
  `InventoryRequestSigner` then use the ECS task role through the default credential chain.
- Set `INVENTORY_MODE=http`, `INVENTORY_BASE_URL=<deployed execute-api URL>`,
  `INVENTORY_SIGNING_ENABLED=true`, `INVENTORY_SIGNING_REGION=ap-southeast-2`,
  `INVENTORY_SIGNING_SERVICE=execute-api`. The task role needs `execute-api:Invoke` on the inventory
  routes plus `sqs:GetQueueUrl`/`sqs:SendMessage` (and `sqs:CreateQueue` if the queue is not
  provisioned) on `order-events`.
- Use **RDS for PostgreSQL** (`orders` database) with the same Flyway migrations.
- Run the outbox publisher on every task; it is safe (at-least-once). For higher throughput switch the
  query to `SELECT ... FOR UPDATE SKIP LOCKED` per-batch.
- Put the service behind the API Gateway and validate JWTs there; `X-Customer-Id` is a local stand-in
  for the `sub` claim.
- Ship logs/metrics to CloudWatch; health probes use `/actuator/health`.

## Known limitations (honest list)

- Unit prices are still supplied by the client; production should resolve them via the Product service.
- Payment is not implemented yet (`PAID/CONFIRMED` statuses exist but nothing transitions to them).
- Concurrent requests with the same *new* idempotency key can race into a `409 CONFLICT`; the retry
  succeeds with `200` once the first request commits.
- The outbox payload is a String column mapped to `jsonb`; no schema registry/versioning beyond
  `schema_version = 1`.
- Inventory stub reservation IDs are random and not persisted on the inventory side.
