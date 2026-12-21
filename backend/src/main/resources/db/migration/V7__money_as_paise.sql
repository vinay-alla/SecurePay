-- Money becomes whole paise in BIGINT columns: integers can't hold a fraction of a paisa or drift through rounding.
-- Every old value has exactly two decimals, so multiplying by 100 loses nothing.
-- (fraud_rules.threshold stays NUMERIC: it also holds hours, counts and ratios such as 0.9.)

ALTER TABLE accounts ADD COLUMN balance_paise BIGINT;
ALTER TABLE accounts ADD COLUMN held_balance_paise BIGINT;
ALTER TABLE accounts ADD COLUMN per_txn_limit_paise BIGINT;
ALTER TABLE accounts ADD COLUMN daily_limit_paise BIGINT;
ALTER TABLE accounts ADD COLUMN monthly_limit_paise BIGINT;
UPDATE accounts SET balance_paise = CAST(balance * 100 AS BIGINT), held_balance_paise = CAST(held_balance * 100 AS BIGINT),
    per_txn_limit_paise = CAST(per_txn_limit * 100 AS BIGINT), daily_limit_paise = CAST(daily_limit * 100 AS BIGINT),
    monthly_limit_paise = CAST(monthly_limit * 100 AS BIGINT);
ALTER TABLE accounts DROP CONSTRAINT chk_held_non_negative;
ALTER TABLE accounts DROP COLUMN balance;
ALTER TABLE accounts DROP COLUMN held_balance;
ALTER TABLE accounts DROP COLUMN per_txn_limit;
ALTER TABLE accounts DROP COLUMN daily_limit;
ALTER TABLE accounts DROP COLUMN monthly_limit;
ALTER TABLE accounts ALTER COLUMN balance_paise SET NOT NULL;
ALTER TABLE accounts ALTER COLUMN held_balance_paise SET NOT NULL;
-- The database itself refuses an overdrawn customer, whatever the application does.
ALTER TABLE accounts ADD CONSTRAINT chk_held_non_negative CHECK (held_balance_paise >= 0);
ALTER TABLE accounts ADD CONSTRAINT chk_never_overdrawn CHECK (system_account OR balance_paise >= held_balance_paise);

ALTER TABLE transactions ADD COLUMN amount_paise BIGINT;
UPDATE transactions SET amount_paise = CAST(amount * 100 AS BIGINT);
ALTER TABLE transactions DROP CONSTRAINT chk_amount_positive;
ALTER TABLE transactions DROP COLUMN amount;
ALTER TABLE transactions ALTER COLUMN amount_paise SET NOT NULL;
ALTER TABLE transactions ADD CONSTRAINT chk_amount_positive CHECK (amount_paise > 0);

ALTER TABLE ledger_entries ADD COLUMN amount_paise BIGINT;
ALTER TABLE ledger_entries ADD COLUMN balance_after_paise BIGINT;
UPDATE ledger_entries SET amount_paise = CAST(amount * 100 AS BIGINT), balance_after_paise = CAST(balance_after * 100 AS BIGINT);
ALTER TABLE ledger_entries DROP CONSTRAINT chk_entry_positive;
ALTER TABLE ledger_entries DROP COLUMN amount;
ALTER TABLE ledger_entries DROP COLUMN balance_after;
ALTER TABLE ledger_entries ALTER COLUMN amount_paise SET NOT NULL;
ALTER TABLE ledger_entries ALTER COLUMN balance_after_paise SET NOT NULL;
ALTER TABLE ledger_entries ADD CONSTRAINT chk_entry_positive CHECK (amount_paise > 0);
CREATE INDEX idx_ledger_account_latest ON ledger_entries (account_id, id);
CREATE INDEX idx_ledger_account_time ON ledger_entries (account_id, created_at);

ALTER TABLE cards ADD COLUMN per_txn_limit_paise BIGINT;
UPDATE cards SET per_txn_limit_paise = CAST(per_txn_limit * 100 AS BIGINT);
ALTER TABLE cards DROP COLUMN per_txn_limit;
ALTER TABLE cards ALTER COLUMN per_txn_limit_paise SET NOT NULL;

ALTER TABLE scheduled_payments ADD COLUMN amount_paise BIGINT;
UPDATE scheduled_payments SET amount_paise = CAST(amount * 100 AS BIGINT);
ALTER TABLE scheduled_payments DROP CONSTRAINT chk_sched_amount;
ALTER TABLE scheduled_payments DROP COLUMN amount;
ALTER TABLE scheduled_payments ALTER COLUMN amount_paise SET NOT NULL;
ALTER TABLE scheduled_payments ADD CONSTRAINT chk_sched_amount CHECK (amount_paise > 0);

ALTER TABLE payment_requests ADD COLUMN amount_paise BIGINT;
UPDATE payment_requests SET amount_paise = CAST(amount * 100 AS BIGINT);
ALTER TABLE payment_requests DROP CONSTRAINT chk_request_amount;
ALTER TABLE payment_requests DROP COLUMN amount;
ALTER TABLE payment_requests ALTER COLUMN amount_paise SET NOT NULL;
ALTER TABLE payment_requests ADD CONSTRAINT chk_request_amount CHECK (amount_paise > 0);

ALTER TABLE budgets ADD COLUMN monthly_limit_paise BIGINT;
UPDATE budgets SET monthly_limit_paise = CAST(monthly_limit * 100 AS BIGINT);
ALTER TABLE budgets DROP COLUMN monthly_limit;
ALTER TABLE budgets ALTER COLUMN monthly_limit_paise SET NOT NULL;

ALTER TABLE savings_goals ADD COLUMN target_amount_paise BIGINT;
ALTER TABLE savings_goals ADD COLUMN saved_amount_paise BIGINT;
UPDATE savings_goals SET target_amount_paise = CAST(target_amount * 100 AS BIGINT), saved_amount_paise = CAST(saved_amount * 100 AS BIGINT);
ALTER TABLE savings_goals DROP COLUMN target_amount;
ALTER TABLE savings_goals DROP COLUMN saved_amount;
ALTER TABLE savings_goals ALTER COLUMN target_amount_paise SET NOT NULL;
ALTER TABLE savings_goals ALTER COLUMN saved_amount_paise SET NOT NULL;

-- What a key was first used for, so reusing it for a different payment is refused instead of answered with the old one.
ALTER TABLE idempotency_keys ADD COLUMN request_hash VARCHAR(64);
-- New codes per payment are capped, because each one is a fresh set of guesses.
ALTER TABLE transactions ADD COLUMN otp_resends INT NOT NULL DEFAULT 0;
CREATE INDEX idx_requests_txn ON payment_requests (transaction_id);
