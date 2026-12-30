# payflow-ledger

[![CI](https://github.com/Damianp99/payflow-ledger/actions/workflows/ci.yml/badge.svg)](https://github.com/Damianp99/payflow-ledger/actions/workflows/ci.yml)

An idempotent, double-entry mini ledger service built with **Java 21**, **Spring Boot 3.5**, **PostgreSQL**, **Flyway**, and **Apache Kafka**.

Designed as a pragmatic backend PoC demonstrating safe money movement, concurrency control via optimistic locking, atomic event publishing via the Transactional Outbox pattern, Kafka retry/DLT handling, and standardized RFC 9457 Problem Details error responses.

## Architecture at a Glance

```mermaid
flowchart LR
    Client -->|HTTP + Idempotency-Key| API[REST API<br/>Spring Boot 3.5]
    API --> Service[LedgerTransferService<br/>@Version Optimistic Lock]
    Service -->|Single TX| PG[(PostgreSQL 16<br/>accounts + ledger_entries<br/>idempotency_records + outbox_events)]
    Poller[OutboxPublisher<br/>Scheduled Poller] -->|Poll PENDING| PG
    Poller -->|Publish| Kafka[(Kafka<br/>ledger.events)]
    Kafka --> Consumer[LedgerEventConsumer<br/>@RetryableTopic]
    Consumer -->|Exhausted retries| DLT[(ledger.events-dlt)]
```

See [ARCHITECTURE.md](ARCHITECTURE.md) for detailed design notes and trade-offs.

## Key Capabilities

- **Double-entry accounting**: Every top-up and peer-to-peer transfer writes immutable `DEBIT` / `CREDIT` rows in `ledger_entries` alongside updated `accounts.balance` in a single ACID transaction. A top-up debits the internal external funding account and credits the customer account, so every transaction sums to zero.
- **Idempotency with payload verification**: Enforces `Idempotency-Key` uniqueness with SHA-256 request hashing. Replaying the same request returns the original transaction (`Idempotent-Replayed: true`); reusing a key with a different payload returns `409 Conflict`.
- **Optimistic locking with bounded retries**: Uses JPA `@Version` on `accounts` with up to 3 automatic retries on concurrent updates.
- **Transactional Outbox + Kafka DLT**: Persists domain events in `outbox_events` inside the ledger transaction and publishes asynchronously to `ledger.events`. Downstream consumption uses `@RetryableTopic` with exponential backoff and routes poison pills to `ledger.events-dlt`.
- **RFC 9457 Problem Details**: Uniform machine-readable error responses (`ACCOUNT_NOT_FOUND`, `INSUFFICIENT_FUNDS`, `IDEMPOTENCY_CONFLICT`, `VALIDATION_FAILED`).
- **OpenAPI / Swagger UI**: Interactive API documentation at `/swagger-ui.html` and OpenAPI 3 specification at `/v3/api-docs`.
- **Observability**: Spring Boot Actuator health checks (including custom `OutboxHealthIndicator`) and Prometheus-ready Micrometer metrics (`payflow.ledger.operations`, `payflow.idempotency.replays`, `payflow.outbox.published`, `payflow.kafka.dlt.messages`).

## Quickstart

### Option A: One-command full stack (Docker Compose)
```bash
docker compose up --build
```
This builds the service image and starts PostgreSQL 16, Apache Kafka, and `payflow-ledger` on `http://localhost:8080`.

### Option B: Run the service locally with Maven
```bash
docker compose up -d postgres kafka
mvn spring-boot:run
```

### Interactive API Docs
Once the service is running:
- Swagger UI: `http://localhost:8080/swagger-ui.html`
- OpenAPI JSON: `http://localhost:8080/v3/api-docs`

### Try the API
```bash
# Create two accounts
ALICE=$(curl -s -X POST http://localhost:8080/api/v1/accounts \
  -H "Content-Type: application/json" \
  -d '{"ownerName":"Alice","currency":"EUR"}' | jq -r .id)

BOB=$(curl -s -X POST http://localhost:8080/api/v1/accounts \
  -H "Content-Type: application/json" \
  -d '{"ownerName":"Bob","currency":"EUR"}' | jq -r .id)

# Top up Alice (100.00 EUR)
curl -s -X POST http://localhost:8080/api/v1/transfers/top-up \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: topup-001" \
  -d "{\"accountId\":\"$ALICE\",\"amount\":100.00,\"reference\":\"seed\"}" | jq

# Transfer 35.50 EUR from Alice to Bob
curl -s -X POST http://localhost:8080/api/v1/transfers \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: tx-001" \
  -d "{\"sourceAccountId\":\"$ALICE\",\"targetAccountId\":\"$BOB\",\"amount\":35.50,\"reference\":\"invoice-42\"}" | jq

# Inspect Alice's ledger entries
curl -s "http://localhost:8080/api/v1/accounts/$ALICE/entries" | jq

# Health & Prometheus metrics
curl -s http://localhost:8080/actuator/health | jq
curl -s http://localhost:8080/actuator/prometheus | grep payflow_
```

## Running Tests

```bash
mvn verify
```

- Unit tests and `LedgerIntegrationTest` (H2 PostgreSQL mode + `@EmbeddedKafka`) run everywhere with no external dependencies.
- `PostgresKafkaTestcontainersIT` spins up real PostgreSQL 16 and Apache Kafka containers automatically when Docker is available (and skips cleanly when Docker is absent).

## Known Limitations & PoC Trade-offs

Because this repository is intentionally scoped as a focused backend PoC:

1. **Polling Outbox instead of CDC**: Uses a scheduled DB poller (`OutboxPublisher`) rather than Debezium/Kafka Connect. This keeps local setup lightweight at the cost of up to ~1s publish latency and single-poller assumptions (in multi-instance deployments, a `FOR UPDATE SKIP LOCKED` native query or CDC connector should be used).
2. **Single-currency (`EUR`)**: Cross-currency transfers and FX rates are rejected rather than converted.
3. **No authentication layer**: Assumes upstream API gateway authentication/JWT validation; accounts are not scoped to authenticated principals.
4. **In-memory consumer deduplication**: `LedgerEventConsumer` tracks processed `eventId`s in a `ConcurrentHashMap` for simplicity; a production consumer would persist processed IDs in a deduplication table or Redis with TTL.
5. **No idempotency key TTL cleanup**: `idempotency_records` grows unbounded in this PoC; production systems should expire keys after 24 to 72 hours via a scheduled cleanup job or partitioned table.

## License

This project is licensed under the [MIT License](LICENSE).
