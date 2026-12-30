# Architecture & Design Decisions

## 1. Double-Entry Ledger Model

`payflow-ledger` maintains two synchronized views of funds inside PostgreSQL:

- **`accounts.balance`**: materialized current balance for O(1) reads and fast overdraft checks.
- **`ledger_entries`**: append-only immutable log of `DEBIT` and `CREDIT` rows linked by `transaction_id`.

For a transfer between account A and account B, a single ACID transaction:
1. Debits A and credits B.
2. Appends one `DEBIT` entry for A and one `CREDIT` entry for B with `balance_after` snapshots.
3. Inserts the `outbox_events` row.
4. Inserts the `idempotency_records` row.

If any step fails, PostgreSQL rolls back the entire unit of work.

A top-up follows the same rule. The counterparty is the internal **external funding** account (`account_kind = 'FUNDING'`, seeded by `V3__double_entry_funding.sql`):
1. Debits the funding account, which is allowed to go negative, and credits the customer account.
2. Appends one `DEBIT` entry for the funding account and one `CREDIT` entry for the customer, with the same `transaction_id`.

Every transaction therefore sums to zero, and the sum of all `accounts.balance` values stays zero. The funding account is internal: reading it, topping it up or using it in a transfer returns `404 Account not found`. Both accounts are flushed in ascending id order. The funding account is updated by every top-up, so under heavy top-up traffic it becomes a hot row handled by the optimistic retry loop.

## 2. Idempotency & Race Condition Handling

Clients must provide an `Idempotency-Key` header on mutating transfer endpoints.

- The service computes a canonical SHA-256 hash of the operation and payload (`operation|accounts|amount`).
- If the key already exists with the **same hash**, the previously committed response is replayed with `Idempotent-Replayed: true`.
- If the key already exists with a **different hash**, the API returns `409 Conflict` (`IDEMPOTENCY_CONFLICT`).
- **Concurrent duplicate requests**: if two identical requests pass the initial lookup simultaneously, the `UNIQUE (idempotency_key)` constraint rejects the second insert with `DataIntegrityViolationException`. The service catches this, opens a `REQUIRES_NEW` read transaction, and cleanly returns the winning request's stored response.

## 3. Optimistic Locking vs. Pessimistic Locking

`Account` uses a JPA `@Version` column. `LedgerTransferService` wraps transactions in a bounded retry loop (default: 3 attempts) on `ObjectOptimisticLockingFailureException`.

- **Why optimistic here?** Zero deadlock risk when concurrent opposite transfers (`A -> B` and `B -> A`) run simultaneously, and shorter lock hold times under normal traffic.
- **When to switch?** If a single hot account (e.g., a settlement or fee account) receives hundreds of writes per second, optimistic retries degrade throughput. At that scale, use `SELECT ... FOR UPDATE` ordered deterministically by `account.id ASC` (to prevent deadlocks) or batch into a sub-ledger.

## 4. Transactional Outbox & Kafka Delivery

Publishing to Kafka directly inside a `@Transactional` method introduces dual-write hazards (DB commits while Kafka fails, or Kafka publishes before a DB rollback).

Instead:
- Domain events are persisted to `outbox_events` in the same DB transaction as the ledger entries.
- `OutboxPublisher` polls `PENDING` events, publishes them to `ledger.events` keyed by `aggregate_id` (preserving per-aggregate partition ordering), and marks them `PUBLISHED`.
- Delivery semantics are **at-least-once**, so `LedgerEventConsumer` deduplicates by `eventId`.
- Failed consumer messages retry with exponential backoff via `@RetryableTopic` and route to `ledger.events-dlt` upon exhaustion.
