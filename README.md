# Ledger Service

A double-entry ledger microservice: **money moves exactly once, never goes missing, and never goes negative — even under concurrent load.**

Built with Java 17, Spring Boot 3, PostgreSQL and Flyway. Tested against a real PostgreSQL with Testcontainers.

---

## The problem this solves

Moving money is the classic "easy until it isn't" backend problem. Three things go wrong in production:

1. **The client retries.** A request times out. The client cannot know whether the money moved, so it sends the request again. Naive services charge twice.
2. **Requests arrive at the same time.** Two withdrawals from the same account both read a balance of ₦100, both decide ₦80 is affordable, and the account ends up at −₦60.
3. **Something fails halfway.** The debit is written, the credit isn't, and money vanishes.

This service is built so none of the three can happen.

---

## Architecture

```mermaid
flowchart LR
    C[Client] -->|POST /transfers<br/>Idempotency-Key| API[LedgerController]
    API --> S[LedgerService]
    S -->|1. replay check| T[(transfer<br/>UNIQUE idempotency_key)]
    S -->|2. SELECT FOR UPDATE<br/>ordered by id| A[(account<br/>CHECK balance >= 0)]
    S -->|3. debit + credit| L[(ledger_entry<br/>append-only)]
    S --> API
```

**Three tables.** `account` holds the maintained balance. `transfer` is one row per request, keyed by the idempotency key. `ledger_entry` is the append-only audit trail — two rows per transfer, one `DEBIT` and one `CREDIT`.

---

## Design decisions

### 1. Exactly-once, via a database constraint — not application logic
Every transfer request carries an `Idempotency-Key` header. The service first checks whether that key already exists and, if so, returns the original transfer without touching a balance.

That check alone is **not sufficient** — two identical requests can both pass it before either commits. So the key also carries a `UNIQUE` constraint in PostgreSQL. The loser of that race gets a constraint violation, its transaction rolls back, and no money moves twice. **The database is the final arbiter, because it is the only component that sees all concurrent transactions.**

### 2. No double-spend, via ordered pessimistic locks
Both accounts are loaded with `SELECT ... FOR UPDATE` *before* any balance is read. Concurrent withdrawals from the same account are therefore serialised: the second transaction blocks until the first commits, then re-reads the balance the first one left behind.

Locks are always acquired in **ascending account id order**. Without that rule, a transfer A→B running concurrently with B→A would grab the two rows in opposite orders and deadlock. Deterministic lock ordering is what makes it safe.

*Why pessimistic and not optimistic locking?* Under contention on a hot account, optimistic locking degrades into a retry storm. For a ledger, where writes to the same row are expected and correctness is non-negotiable, taking the lock up front is both simpler and faster.

### 3. Money is conserved, via double-entry
A transfer writes exactly two ledger rows — a debit and a matching credit — in the **same transaction** as the balance updates. Either all of it commits or none of it does. The ledger is append-only: a correction is a new pair of entries, never an edit, so the history of every balance is fully reconstructible.

### 4. Defence in depth at the schema level
- `CHECK (balance >= 0)` — an account cannot go negative *even if the application has a bug*.
- `CHECK (amount > 0)` — no negative-amount transfers sneaking value backwards.
- `CHECK (source_id <> destination_id)` — no self-transfers.
- Schema is owned by **Flyway**; Hibernate runs with `ddl-auto: validate` and refuses to start if entities and schema have drifted.

### 5. `BigDecimal`, never `double`
Money is `NUMERIC(19,4)` in PostgreSQL and `BigDecimal` in Java. Binary floating point cannot represent decimal fractions exactly; using `double` for money loses fractions of a kobo on every operation, and those add up.

---

## Tests

The tests run against **real PostgreSQL in Docker** (Testcontainers), not H2 — correctness here depends on row-level locking and CHECK constraints, which an in-memory database emulates differently or not at all. A green H2 suite would prove nothing.

The suite proves the invariants directly:

| Test | What it proves |
|---|---|
| `concurrentWithdrawalsCannotDoubleSpend` | 100 threads race to withdraw ₦10 from an account holding ₦100. Exactly 10 succeed, 90 are rejected, the balance never goes negative, and source + destination still sum to ₦100. |
| `sameIdempotencyKeyIsAppliedOnce` | The same request sent twice moves the money once and returns the same transfer id. |
| `transferIsDoubleEntry` | Every transfer writes exactly one DEBIT and one matching CREDIT. |
| `insufficientFundsIsRejected` | An over-limit transfer is rejected and leaves both balances untouched. |

---

## Running it

```bash
# Start PostgreSQL
docker compose up -d postgres

# Run the service
mvn spring-boot:run

# Or run the whole thing in Docker
docker compose up --build
```

Swagger UI: http://localhost:8080/swagger-ui.html
Health: http://localhost:8080/actuator/health

### Try it

```bash
# Open two accounts
curl -X POST localhost:8080/api/v1/accounts -H 'Content-Type: application/json' \
  -d '{"ownerName":"Kingsley","currency":"NGN"}'
curl -X POST localhost:8080/api/v1/accounts -H 'Content-Type: application/json' \
  -d '{"ownerName":"Ada","currency":"NGN"}'

# Transfer (send it twice with the same key — the money moves once)
curl -X POST localhost:8080/api/v1/transfers \
  -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: 7c9e6679-7425-40de-944b-e07fc1f90ae7' \
  -d '{"sourceAccountId":1,"destinationAccountId":2,"amount":250.00,"currency":"NGN"}'

# Ledger history
curl localhost:8080/api/v1/accounts/1/transactions
```

---

## API

| Method | Path | Notes |
|---|---|---|
| `POST` | `/api/v1/accounts` | Open an account (zero balance) |
| `GET` | `/api/v1/accounts/{id}` | Account + current balance |
| `POST` | `/api/v1/transfers` | Transfer funds. Requires `Idempotency-Key` header |
| `GET` | `/api/v1/accounts/{id}/transactions` | Ledger history, newest first |

| Status | When |
|---|---|
| `201` | Transfer accepted |
| `404` | Account does not exist |
| `409` | Insufficient funds, or a duplicate request is in flight |
| `422` | Currency mismatch |

---

## What I'd add next

Honest scope notes, rather than pretending this is finished:

- **Outbox pattern** to publish `TransferCompleted` events without dual-write inconsistency.
- **Multi-currency transfers** with an explicit FX rate captured on the transfer row.
- **Partitioning `ledger_entry`** by month once it grows past a few hundred million rows.
- **Authentication** (currently none — this is a service behind a gateway, not an edge API).

---

Built by [Kingsley Okpara](https://github.com/kingsconsult) — Senior Backend Engineer (Java / Spring Boot).
