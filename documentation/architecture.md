# Architecture

SecurePay is a **modular monolith** (one Spring Boot application with clear internal modules) plus a separate
Python ML service. This keeps transactions simple (one database, one ACID transaction per operation) while
letting the ML side use the Python ecosystem.

```
React (Vite)  ──REST/JSON──▶  Spring Boot API  ──JDBC──▶  PostgreSQL
 customer + admin portals       │                          (H2 in dev)
                                └──HTTP (800 ms timeout)──▶ FastAPI ML service
```

## Backend modules (`backend/src/main/java/com/securepay`)

| Package | Responsibility |
|---|---|
| `security` | JWT issue/verify, auth filter, rate limiting, Spring Security rules (`/api/admin/**` needs ADMIN) |
| `controller` | REST endpoints only; no business logic |
| `service` | Use cases: auth, accounts, beneficiaries, transactions, alerts, audit, analytics, admin |
| `fraud` | `RiskEngine` (rules + behaviour + ML), `FraudRuleService` (DB-configurable rules), `MlClient` |
| `live` | `LiveChangeListener` (entity changes, sent after commit) and `LiveUpdates` (the open browser streams) |
| `ledger` | `LedgerService`: row locking and double-entry posting |
| `repository` | Spring Data JPA interfaces and JPQL queries |
| `model` | JPA entities |
| `dto` | Request/response records with Bean Validation |
| `exception` | `ApiException` and a global handler that returns consistent JSON errors |
| `config` | Typed properties, beans, demo data seeder |

## Transaction pipeline (`TransactionService.process`)

```
POST /api/transactions/transfer  (Idempotency-Key, X-Device-Id)
  1. Idempotency: key seen before for this user? → return the original result, move nothing
  2. Lock both accounts with SELECT … FOR UPDATE, always in ascending id order (prevents deadlocks)
  3. Mandatory checks — cannot be overridden by any score:
       source account ACTIVE · recipient not CLOSED · available balance · per-transaction limit · daily limit
     → on failure: store FAILED transaction, HTTP 422
  4. RiskEngine.assess
       rules & behaviour: large vs. own average, no-history large amount, velocity (10-min sliding window),
       new recipient, untrusted device, 00:00–05:00, recent failures, recent password change,
       balance drain, possible duplicate
       ML (optional): adds round(probability × ML_MODEL.points); can only raise the score
  5. Decision by score band:
       APPROVE → post ledger, COMPLETED
       VERIFY  → reserve funds (held_balance), OTP valid 5 min, 3 attempts
       HOLD    → reserve funds, wait for analyst
       DECLINE → DECLINED, critical alert
  6. Save risk assessment (score, level, reasons), idempotency record, alert, audit log
  All in one database transaction: if anything throws, nothing is saved and no money moves.
```

## Why these choices

- **Whole paise in BIGINT**: floating point cannot represent 0.10 exactly; integers can, and the database can check
  them (`CHECK` against negative balances, triggers that keep the ledger append-only).
- **Double-entry ledger**: each movement writes a DEBIT and a CREDIT of equal amount. The reconciliation
  endpoint proves that debits = credits, each balance equals its ledger history, and all balances sum to zero
  (the system cash account goes negative by exactly the amount of virtual money deposited).
- **Pessimistic locks** instead of optimistic retries: transfers on the same account queue up instead of failing.
  `@Version` is still present as a safety net.
- **Held balance**: OTP and review states reserve funds so the customer cannot spend the same money twice while
  a decision is pending.
- **Idempotency key per user** with a unique constraint: even two concurrent duplicates cannot both commit.
- **ML can only add points**: mandatory checks run before scoring, so a "safe" model output can never let a
  frozen or overdrawn account pay.
- **Fault tolerance**: `MlClient` has an 800 ms timeout and returns empty on any error; the decision then uses
  rules and behaviour only.
- **Server-Sent Events, not WebSocket**: updates only travel one way, and SSE is plain HTTP, so the same JWT filter,
  proxies and rate limits apply.
- **Live messages name what changed, not the new value**: the browser re-reads it through the normal API, so there is
  one place that decides who may see what. They are triggered by JPA entity listeners and sent after commit, so no
  payment path can forget to announce itself and a rolled-back payment is never announced.
- **Audit log**: written in the same transaction as the action (so it exists only if the action happened),
  mapped as `@Immutable`, and protected by a PostgreSQL trigger that rejects UPDATE/DELETE.

## Security

- BCrypt (cost 12) password hashes; strong-password policy enforced server-side.
- JWT (HS256, 15 min) kept in memory, plus a rotating refresh token in an HttpOnly cookie. Every request checks that
  its session is still active, so sign-out, password changes and disabling a user take effect at once.
- Lockout for 15 minutes after 5 failed logins, counted under a row lock; per-IP and per-customer rate limits.
- Phone numbers and TOTP secrets encrypted (AES-256-GCM); CSP and secure headers; audit log with IP addresses.
- Full list and OWASP self-audit: [SECURITY.md](../SECURITY.md).
- Ownership checks on every account and transaction lookup (other users' data returns 404).
- Recipients never see the sender's risk assessment.
- OTPs are stored only as SHA-256 hashes and compared in constant time; they never appear in logs.
- CSV statements neutralise spreadsheet formula injection.

## Known limitations / next steps

- One-time codes are shown on screen in demo mode instead of being emailed or texted.
- The system cash account is a single hot row for deposits/withdrawals; shard it if throughput matters.

## Several servers

- **Rate limits and live updates** are kept in memory, or shared through Redis when `REDIS_URL` is set (`SharedRedis`).
  Redis is never needed for a payment: a call waits at most 300 ms, then the server carries on alone and tries again later.
- **Timed jobs** take a lock row in the application's own database (ShedLock, `JobLockConfig`), so one server runs them.
- **Seeding** takes a PostgreSQL advisory lock, so servers may start at the same time on an empty database.
- Sessions, passkey challenges and one-time codes are already in the database. The short PIN cache is per server and
  bound to the stored hash, so a changed PIN is noticed everywhere.

## Background jobs (`BackgroundJobs`)

Every 30 seconds: run due scheduled payments (each through the normal pipeline, with idempotency key
`sched-{id}-{run}` so a crash and retry cannot pay twice, and catch-up runs collapsed into one), then release
funds held by OTP checks that expired without being completed.

## Fraud case lifecycle

HOLD and DECLINE decisions open a case automatically (priority from the risk level); customer disputes open
one from a support ticket. Approving or rejecting a held payment resolves its case as a false positive or
confirmed fraud. Those outcomes give the "hold precision" figure on the ML monitoring page: real analyst
feedback on the whole hybrid engine.
