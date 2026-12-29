# Database design

Schema source of truth: [`backend/src/main/resources/db/migration/V1__init.sql`](../backend/src/main/resources/db/migration/V1__init.sql)
(Flyway). Hibernate never alters tables (`ddl-auto: none`).

## Tables

| Table | Purpose | Key columns / constraints |
|---|---|---|
| `users` | Customers and admins | `email` UNIQUE, `password_hash` (BCrypt), `role`, `failed_login_attempts`, `locked_until`, `password_changed_at` |
| `accounts` | Bank accounts | `account_number` UNIQUE, `balance`, `held_balance` (≥ 0), `status`, `system_account`, `version` |
| `transactions` | Every money movement attempt | `reference` UNIQUE, `amount` > 0, `type`, `category`, `status`, `risk_score`, `risk_level`, `otp_hash` |
| `ledger_entries` | Double-entry postings | `direction` DEBIT/CREDIT, `amount` > 0, `balance_after` |
| `risk_assessments` | Explainable score per transaction | `transaction_id` UNIQUE, `rule_score`, `ml_probability`, `final_score`, `decision`, `reasons`, `features` (what the model was asked, JSON) |
| `fraud_rules` | Admin-tunable rules | `code` UNIQUE, `kind` SCORING/LIMIT/THRESHOLD, `points`, `threshold`, `enabled` |
| `beneficiaries` | Saved recipients | UNIQUE (`user_id`, `account_number`) |
| `alerts` | In-app notifications | `severity`, `is_read`, optional `transaction_id` |
| `audit_logs` | Append-only security/money trail | trigger blocks UPDATE/DELETE on PostgreSQL |
| `idempotency_keys` | Duplicate-request protection | UNIQUE (`user_id`, `idem_key`) → `transaction_id` |
| `login_history` | Sign-in attempts | `success`, `ip_address`, `user_agent`, `device_id` |
| `trusted_devices` | Device recognition | UNIQUE (`user_id`, `device_id`), `trusted` |

Added in `V3__feature_expansion.sql`:

| Table | Purpose |
|---|---|
| `verification_codes` | Hashed one-time codes for 2FA sign-in, password reset and email verification, bound to a random challenge |
| `cards` | Virtual cards (last four digits only), status, switches and per-card limit |
| `scheduled_payments` | One-off and recurring transfers with next run time, run count and last result |
| `fraud_cases`, `fraud_case_notes` | Investigation cases (priority, status, assignment, resolution) and their notes |
| `support_tickets`, `ticket_messages` | Customer support threads, optionally linked to a transaction and a fraud case |
| `budgets`, `savings_goals` | Monthly category budgets and savings goals |

New columns: `users.token_version / two_factor_enabled / email_verified / phone / preferred_language`,
`accounts.per_txn_limit / daily_limit / monthly_limit / merchant_category`,
`transactions.card_id / scheduled_payment_id / reversal_of / merchant_reference`, `alerts.channels`.

Added in `V4__payment_app.sql`: `users.pay_id` (unique), `pin_hash`, `pin_failed_attempts`, `pin_locked_until`,
`primary_account_id`, a unique index on `users.phone`, and the tables `payment_requests` (money requests),
`blocked_contacts` and `payee_reports` (one report per reporter per payee; the count feeds the REPORTED_PAYEE
fraud rule).

Roles are stored as a column on `users` (CUSTOMER/ADMIN) rather than separate `roles`/`user_roles` tables,
because each user has exactly one role in this system. Split it out if users ever need several roles.

## Relationships

```
users 1─* accounts 1─* ledger_entries *─1 transactions 1─1 risk_assessments
users 1─* transactions (initiated_by)      transactions *─1 accounts (from / to)
users 1─* beneficiaries, alerts, login_history, trusted_devices, idempotency_keys
```

## Indexes

- `transactions (from_account_id, created_at)`, `(to_account_id, created_at)`: history and daily-limit sums
- `transactions (initiated_by, created_at)`: velocity windows and behaviour baseline
- `transactions (status)`: review queue
- `ledger_entries (account_id)`, `(transaction_id)`: reconciliation and detail views
- `alerts (user_id, created_at)`, `login_history (user_id, created_at)`, `audit_logs (created_at)`

## Invariants (checked by `GET /api/admin/reconciliation`)

1. `SUM(debits) = SUM(credits)` across `ledger_entries`.
2. For each account, `balance = SUM(credits) − SUM(debits)` of its entries.
3. `SUM(accounts.balance) = 0` (the system cash account mirrors all virtual money issued).
4. For customer accounts, `held_balance ≤ balance`.

Later migrations:

| Migration | Change |
|---|---|
| `V7__money_as_paise.sql` | Every amount becomes a `BIGINT` count of paise (`*_paise` columns); `CHECK` that customer balances never go below zero; idempotency keys store a request hash |
| `vendor/postgresql/V8__ledger_guards.sql` | Ledger append-only; at commit each balance must equal its newest ledger entry; `TRUNCATE` blocked |
| `V9__sessions_audit_ip_encryption.sql` | `user_sessions` (hashed rotating refresh tokens), `audit_logs.ip_address`, encrypted `users.phone` with a unique `phone_hash` |
| `V10__razorpay_topups.sql` | `topups` (unique Razorpay order and payment ids, status) and `webhook_events` (unique per provider event) |
| `V11__merchant_country.sql` | `accounts.merchant_country`: payments to a merchant outside India are international |
| `V12__schedule_day_of_month.sql` | `scheduled_payments.day_of_month`: the day a monthly payment was set up for |
| `V13__alert_channels_are_real.sql` | Clears email and SMS labels from alerts that were never sent that way |
| `V14__shedlock.sql` | `shedlock`: which server runs a timed job, and when a round last finished |
| `V15__passkeys.sql` | `passkeys` (public keys only) and `passkey_ceremonies` (one-time challenges, 5 minutes) |
| `V16__risk_features.sql` | `risk_assessments.features`, so that an analyst's decision can become a training example |

## Money

Whole paise as `BIGINT` in SQL and `long` in Java (`ledger/Money.java`). The API still speaks rupees with two
decimals; conversion happens once at the edge and rejects fractions of a paisa. Never `float`/`double`.
