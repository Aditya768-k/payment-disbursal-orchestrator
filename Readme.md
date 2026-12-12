# Idempotent Payment & Disbursal Orchestrator

A fault-tolerant payment disbursal and ledger reconciliation service built with **Java 21** and **Spring Boot 3.4**. Designed to handle concurrent payout requests safely using distributed idempotency locks, row-level database locking, double-entry accounting, circuit-broken partner integrations, and HMAC-signed webhook reconciliation.

## Architecture

```text
Client ──▶ POST /api/v1/disbursals (Idempotency-Key)
             │
             ├─▶ [Redis SETNX Lock + SHA-256 Request Hash] ──▶ Replays cached response on retry
             │
             ├─▶ [PostgreSQL SELECT ... FOR UPDATE] ──▶ Debits Account & appends DEBIT LedgerEntry
             │
             ├─▶ [Resilience4j Retry + CircuitBreaker] ──▶ Dispatches to Partner Rail
             │     └─▶ Fallback on failure: credits Account & appends CREDIT reversal entry
             │
             └─▶ [Apache Kafka: disbursal.events] ──▶ Audit Consumer

Partner ──▶ POST /api/v1/webhooks/partner (X-Signature: sha256=...)
             └─▶ Constant-time HMAC-SHA256 verification ──▶ Reconciles COMPLETED / FAILED state
